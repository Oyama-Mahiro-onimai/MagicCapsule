package com.app.magiccapsule.service.overlay

import android.graphics.Color
import android.os.SystemClock
import com.app.magiccapsule.model.CapsuleConfig

/**
 * 通用悬浮层服务中断优先级与分等级展示仲裁器：
 * - 优先级栈：来电/持续提醒 (400) > 运行中导航 (300) > 系统状态插播 (200) > 普通/重要通知 (150) > 媒体播控 (100)。
 * - 支持按通知重要等级（紧急/高重要、普通、低重要/静默、系统状态）分别决定：
 *   1) expanded：展开大横幅中断当前活跃服务，结束后无缝恢复
 *   2) mini_pill：直接在迷你悬浮窗胶囊内平滑展示通知（带专属重要等级强调色），结束后无缝恢复
 *   3) ignore：不打断当前活跃胶囊服务
 */
object BannerInterruptArbiter {

    enum class Priority(val level: Int) {
        IDLE_WEATHER(50),
        MEDIA(100),
        NOTIFICATION(150),
        SYSTEM_INTERRUPT(200),
        URGENT_NOTIFICATION(250),
        NAVIGATION(300),
        CALL_PERSISTENT(400)
    }

    enum class NotificationTier(val key: String, val label: String) {
        URGENT("urgent", "紧急 / 高重要"),
        NORMAL("normal", "普通通知"),
        LOW("low", "低重要 / 静默"),
        SYSTEM("system", "系统状态")
    }

    enum class InterruptDisplayMode(val key: String, val label: String) {
        EXPANDED("expanded", "展开大横幅"),
        MINI_PILL("mini_pill", "迷你胶囊直显"),
        IGNORE("ignore", "不打断服务");

        companion object {
            fun fromKey(raw: String?): InterruptDisplayMode = when (raw) {
                MINI_PILL.key -> MINI_PILL
                IGNORE.key -> IGNORE
                else -> EXPANDED
            }
        }
    }

    private val urgentKeywordRegex = Regex(
        "验证码|校验码|动态码|取件码|取餐码|取茶码|取饮码|取货码|提货码|撤回|电量低|警报|警告|告警|快递|外卖|送达|到达|订单|来电|未接|付款|扣款|到账|航班|检票|登机|紧急"
    )

    private val lowNoiseKeywordRegex = Regex(
        "正在运行|后台运行|已连接|已同步|更新完成|下载完成|推荐|活动|优惠|签到|广告|热搜|头条|精选"
    )

    fun resolvePriority(
        isMedia: Boolean,
        isNavigation: Boolean,
        isSystemInterrupt: Boolean,
        isPersistent: Boolean,
        tier: NotificationTier = NotificationTier.NORMAL
    ): Priority = when {
        isPersistent && !isMedia && !isNavigation -> Priority.CALL_PERSISTENT
        isNavigation -> Priority.NAVIGATION
        !isMedia && tier == NotificationTier.URGENT -> Priority.URGENT_NOTIFICATION
        isSystemInterrupt || (!isMedia && tier == NotificationTier.SYSTEM) -> Priority.SYSTEM_INTERRUPT
        !isMedia -> Priority.NOTIFICATION
        else -> Priority.MEDIA
    }

    fun canPreempt(incoming: Priority, current: Priority): Boolean = incoming.level >= current.level

    /**
     * 基于通知元数据、白名单与关键词自动识别重要等级（供分等级中断与迷你胶囊直显策略使用）。
     */
    fun classifyNotificationTier(
        isCall: Boolean,
        packageName: String,
        title: String,
        text: String,
        hasActions: Boolean,
        isLowPriorityHint: Boolean,
        config: CapsuleConfig
    ): NotificationTier {
        if (isCall) return NotificationTier.URGENT
        val combined = "$title $text"
        if (packageName in config.autoWhitelistPackages || urgentKeywordRegex.containsMatchIn(combined)) {
            return NotificationTier.URGENT
        }
        if (isLowPriorityHint || (!hasActions && lowNoiseKeywordRegex.containsMatchIn(combined))) {
            return NotificationTier.LOW
        }
        return NotificationTier.NORMAL
    }

    fun resolveDisplayMode(tier: NotificationTier, config: CapsuleConfig): InterruptDisplayMode {
        val raw = when (tier) {
            NotificationTier.URGENT -> config.urgentNotifInterruptMode
            NotificationTier.NORMAL -> config.normalNotifInterruptMode
            NotificationTier.LOW -> config.lowNotifInterruptMode
            NotificationTier.SYSTEM -> config.systemStatusInterruptMode
        }
        return InterruptDisplayMode.fromKey(raw)
    }

    fun resolveMiniPillDurationMs(tier: NotificationTier, config: CapsuleConfig): Long {
        val sec = when (tier) {
            NotificationTier.URGENT -> config.urgentMiniPillDurationSec.coerceIn(2, 15)
            NotificationTier.NORMAL -> config.normalMiniPillDurationSec.coerceIn(2, 12)
            NotificationTier.LOW -> config.lowMiniPillDurationSec.coerceIn(1, 10)
            NotificationTier.SYSTEM -> config.systemStatusMiniPillDurationSec.coerceIn(2, 12)
        }
        return sec * 1000L
    }

    fun resolveTierAccentColor(tier: NotificationTier, config: CapsuleConfig): Int {
        if (!config.miniPillShowTierAccentBorder) {
            return config.resolveMiniPillAccentColor()
        }
        return when (tier) {
            NotificationTier.URGENT -> Color.parseColor("#FFFF5252")
            NotificationTier.NORMAL -> config.resolveMiniPillAccentColor()
            NotificationTier.LOW -> Color.parseColor("#FF94A3B8")
            NotificationTier.SYSTEM -> Color.parseColor("#FF2DD4BF")
        }
    }

    fun resolveTierPrefixTag(tier: NotificationTier): String = when (tier) {
        NotificationTier.URGENT -> "● "
        NotificationTier.SYSTEM -> "◈ "
        else -> ""
    }

    /**
     * 判断新到达的媒体更新是否应该让位给当前更高优先级的服务（例如导航、来电或系统状态插播）。
     */
    fun shouldMediaYield(
        navActive: Boolean,
        sysInterruptActive: Boolean,
        currentIsPersistentCall: Boolean,
        transientNotifActive: Boolean = false
    ): Boolean = navActive || sysInterruptActive || currentIsPersistentCall || transientNotifActive

    /**
     * 判断某个已保存断点是否处于安全有效期内（避免极端异常下恢复数小时前的陈旧快照）。
     */
    fun isCheckpointFresh(savedAtElapsedMs: Long, maxAgeMs: Long = 4 * 60 * 60 * 1000L): Boolean {
        val now = SystemClock.elapsedRealtime()
        return savedAtElapsedMs > 0L && (now - savedAtElapsedMs) in 0L..maxAgeMs
    }
}
