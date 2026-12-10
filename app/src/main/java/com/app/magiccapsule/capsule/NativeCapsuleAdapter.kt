package com.app.magiccapsule.capsule

import android.content.Context
import android.os.SystemClock
import com.app.magiccapsule.crash.AppLogger
import com.app.magiccapsule.data.CapsulePrefs
import com.app.magiccapsule.model.CapsuleConfig
import com.app.magiccapsule.service.ActiveMirroredPayload
import com.app.magiccapsule.service.CapsuleNavigationEngine
import com.app.magiccapsule.service.CapsuleNotificationListener
import com.app.magiccapsule.service.CapsuleOverlayAccessibilityService
import com.app.magiccapsule.service.MediaContentType
import com.app.magiccapsule.service.NotificationIconStore
import com.app.magiccapsule.service.UniversalBannerHost
import java.util.concurrent.ConcurrentHashMap

/**
 * 原生胶囊（华为实况窗 HuaweiLiveCapsuleBridge / 荣耀灵动胶囊 MagicCapsuleBridge）统一适配、仲裁、防刷屏节流与双引擎隔离中枢：
 *
 * 1. 数据与渲染解耦：复用业务引擎原始 ActiveMirroredPayload，映射为结构化 NativeCapsuleRenderModel
 *    （收起态精简短文本、展开态主副标题、进度条百分比、场景标签、双源媒体切换入口）。
 * 2. 优先级仲裁：事件插播 (60) > 导航 (50) > 媒体 (40) > 系统监控 (30) > 空闲天气 (20) > 手动胶囊 (10)。
 * 3. 防刷屏节流：内容签名变化比对（无变化直接丢弃）+ 分级最小刷新间隔保护（防触发系统实况窗限流）。
 * 4. 双引擎状态隔离（严格遵循 v335）：原生胶囊生效时自动静默通用悬浮胶囊与媒体横幅；仅在原生不可用或关闭时无缝回退。
 */
object NativeCapsuleAdapter {

    const val KEY_WEATHER_IDLE = "idle_weather_capsule"
    const val KEY_WEATHER_ALERT = "weather_alert_interrupt"
    const val KEY_SYS_MONITOR = "sys_status_snapshot"
    const val KEY_NAV = "magic_capsule_web_nav"

    enum class CapsulePriorityTier(
        val priority: Int,
        val minRefreshIntervalMs: Long,
        val defaultScene: String
    ) {
        MANUAL(10, 800L, "COMMON"),
        IDLE_WEATHER(20, 5000L, "WEATHER"),
        SYSTEM_MONITOR(30, 1500L, "SYS_MONITOR"),
        MEDIA(40, 450L, "MEDIA"),
        NAVIGATION(50, 400L, "NAVIGATION"),
        EVENT_INTERRUPT(60, 250L, "EVENT_INTERRUPT")
    }

    data class NativeCapsuleRenderModel(
        val tier: CapsulePriorityTier,
        val sceneTag: String,
        val collapsedTitle: String,
        val collapsedSubText: String,
        val expandedTitle: String,
        val expandedDetail: String,
        val progressPercent: Int,
        val secondaryMediaLabel: String?,
        val secondaryMediaKey: String?
    )

    sealed class ThrottleDecision {
        object AllowNow : ThrottleDecision()
        object DropDuplicate : ThrottleDecision()
        data class Defer(val delayMs: Long) : ThrottleDecision()
    }

    private data class CachedMediaEntry(
        val payload: ActiveMirroredPayload,
        val updatedAtElapsedMs: Long
    )

    private const val DUAL_MEDIA_TTL_MS = 20 * 60_000L

    private val dualMediaCache = ConcurrentHashMap<MediaContentType, CachedMediaEntry>()

    @Volatile private var lastPublishedSignature: String = ""
    @Volatile private var lastPublishedKey: String = ""
    @Volatile private var lastPublishedTier: CapsulePriorityTier? = null
    @Volatile private var lastPublishedElapsedMs: Long = 0L

    // ==================== 1. 双引擎状态隔离（严格遵循 v335 开关优先级） ====================

    /**
     * 原生胶囊是否真正处于生效态：用户开启了「灵动胶囊引擎总开关」且当前设备原生胶囊通道就绪。
     */
    fun isNativeCapsuleActive(context: Context, config: CapsuleConfig): Boolean =
        config.enableCapsuleEngine && DeviceBrandRouter.isNativeCapsuleReady(context)

    /**
     * 判断当前是否允许使用通用悬浮胶囊 / 媒体横幅：
     * - 原生胶囊生效时：自动静默通用悬浮胶囊与媒体横幅（返回 false），杜绝双胶囊叠影。
     * - 原生胶囊不可用或被关闭时：无缝回退到通用悬浮胶囊；媒体类仍严格遵守 v335（通用模式关闭时不弹媒体横幅）。
     */
    fun shouldAllowUniversalOverlay(
        context: Context,
        config: CapsuleConfig,
        isMedia: Boolean = false
    ): Boolean {
        if (isNativeCapsuleActive(context, config)) {
            return false
        }
        return if (isMedia) {
            config.enableUniversalBannerMode
        } else {
            config.enableUniversalBannerMode ||
                config.enableOverlayBanner ||
                !DeviceBrandRouter.isNativeCapsuleReady(context)
        }
    }

    /**
     * 当原生胶囊生效时，主动静默残留的通用悬浮胶囊（避免切换开关或模式后残留双层叠影）。
     */
    fun silenceUniversalOverlayIfNativeActive(context: Context, config: CapsuleConfig, keyFilter: String? = null) {
        if (!isNativeCapsuleActive(context, config)) return
        if (keyFilter != null) {
            UniversalBannerHost.dismissIfKey(keyFilter)
        } else if (UniversalBannerHost.isOverlayActive()) {
            UniversalBannerHost.dismiss()
        }
        if (CapsuleOverlayAccessibilityService.isBannerVisible() && !config.enableOverlayBanner) {
            CapsuleOverlayAccessibilityService.dismissBanner()
        }
    }

    // ==================== 2. 音乐/视频双源缓存与一键切换 ====================

    fun recordMediaPayload(payload: ActiveMirroredPayload) {
        if (!payload.isMedia) return
        if (payload.mediaContentType != MediaContentType.MUSIC &&
            payload.mediaContentType != MediaContentType.VIDEO
        ) return
        dualMediaCache[payload.mediaContentType] = CachedMediaEntry(
            payload = payload,
            updatedAtElapsedMs = SystemClock.elapsedRealtime()
        )
    }

    fun removeMediaPayload(key: String) {
        if (key.isBlank()) return
        dualMediaCache.entries.removeIf { it.value.payload.key == key }
    }

    fun resolveSecondaryMedia(current: ActiveMirroredPayload?): ActiveMirroredPayload? {
        if (current == null || !current.isMedia) return null
        val targetType = when (current.mediaContentType) {
            MediaContentType.MUSIC -> MediaContentType.VIDEO
            MediaContentType.VIDEO -> MediaContentType.MUSIC
            else -> return null
        }
        val entry = dualMediaCache[targetType] ?: return null
        if (SystemClock.elapsedRealtime() - entry.updatedAtElapsedMs > DUAL_MEDIA_TTL_MS) {
            dualMediaCache.remove(targetType)
            return null
        }
        if (entry.payload.key == current.key || entry.payload.packageName == current.packageName) {
            return null
        }
        return entry.payload
    }

    fun switchToSecondaryMedia(context: Context): Boolean {
        val ctx = context.applicationContext
        val current = NotificationIconStore.currentActivePayload ?: return false
        val secondary = resolveSecondaryMedia(current) ?: return false
        val cfg = runCatching { CapsulePrefs(ctx).load() }.getOrElse { CapsuleConfig() }
        if (!cfg.enableCapsuleEngine) return false
        NotificationIconStore.putPayload(secondary)
        NotificationIconStore.currentActivePayload = secondary
        AppLogger.i(
            "Capsule",
            "原生胶囊双源切换：${current.mediaContentType}(${current.appName}) -> ${secondary.mediaContentType}(${secondary.appName})"
        )
        CapsulePublisher.publishMirrored(
            context = ctx,
            baseConfig = cfg,
            payload = secondary,
            isPinned = true,
            forceImmediate = true
        )
        return true
    }

    // ==================== 3. 优先级仲裁与字段映射适配器 ====================

    fun resolveTier(payload: ActiveMirroredPayload?, isPinned: Boolean): CapsulePriorityTier {
        if (payload == null) return CapsulePriorityTier.MANUAL
        if (payload.key == KEY_WEATHER_ALERT) return CapsulePriorityTier.EVENT_INTERRUPT
        if (payload.key == KEY_SYS_MONITOR && CapsulePublisher.isSysEventPreempting()) {
            return CapsulePriorityTier.EVENT_INTERRUPT
        }
        if (payload.key == KEY_NAV) return CapsulePriorityTier.NAVIGATION
        if (payload.isMedia || payload.isRecorder) return CapsulePriorityTier.MEDIA
        if (payload.key == KEY_SYS_MONITOR) return CapsulePriorityTier.SYSTEM_MONITOR
        if (payload.key == KEY_WEATHER_IDLE) return CapsulePriorityTier.IDLE_WEATHER
        return if (!isPinned) CapsulePriorityTier.EVENT_INTERRUPT else CapsulePriorityTier.MANUAL
    }

    /**
     * 严格仲裁检查：低优先级常驻数据（空闲天气 / 持续监控）绝不抢占高优先级活跃业务（事件插播 > 导航 > 媒体）。
     */
    fun canPreemptCurrent(incomingTier: CapsulePriorityTier): Boolean {
        if (incomingTier == CapsulePriorityTier.EVENT_INTERRUPT) return true
        if (CapsulePublisher.isSysEventPreempting() && incomingTier.priority < CapsulePriorityTier.EVENT_INTERRUPT.priority) {
            return false
        }
        if (CapsuleNavigationEngine.isRunning() && incomingTier.priority < CapsulePriorityTier.NAVIGATION.priority) {
            return false
        }
        if (CapsuleNotificationListener.isMediaOrRecorderActive() && incomingTier.priority < CapsulePriorityTier.MEDIA.priority) {
            return false
        }
        return true
    }

    fun mapToRenderModel(
        config: CapsuleConfig,
        payload: ActiveMirroredPayload?,
        isPinned: Boolean
    ): NativeCapsuleRenderModel {
        val tier = resolveTier(payload, isPinned)
        if (payload == null) {
            val main = compactSingleLine(config.mainText.ifBlank { config.businessName.ifBlank { "灵动胶囊" } }, 40)
            val sub = compactSingleLine(config.subText, 80)
            return NativeCapsuleRenderModel(
                tier = tier,
                sceneTag = "COMMON",
                collapsedTitle = main,
                collapsedSubText = sub,
                expandedTitle = "${config.businessName.ifBlank { "灵动胶囊" }} · $main",
                expandedDetail = sub.ifBlank { main },
                progressPercent = -1,
                secondaryMediaLabel = null,
                secondaryMediaKey = null
            )
        }

        if (payload.isMedia) {
            recordMediaPayload(payload)
        }
        val secondary = if (payload.isMedia) resolveSecondaryMedia(payload) else null
        val secondaryLabel = secondary?.let {
            if (it.mediaContentType == MediaContentType.VIDEO) "切视频" else "切音乐"
        }

        val useLiveLyricOnPill = config.showMediaMetadataLyricInCapsule &&
            payload.isMedia &&
            payload.liveLyricLine.isNotBlank()

        val collapsedTitle = when (tier) {
            CapsulePriorityTier.EVENT_INTERRUPT -> {
                compactSingleLine(payload.livePillText.ifBlank { payload.title }, 28)
            }
            CapsulePriorityTier.NAVIGATION -> {
                compactSingleLine(payload.livePillText.ifBlank { payload.title }, 32)
            }
            CapsulePriorityTier.MEDIA -> {
                val raw = when {
                    useLiveLyricOnPill -> payload.liveLyricLine
                    payload.livePillText.isNotBlank() -> payload.livePillText
                    else -> payload.title.ifBlank { payload.appName }
                }
                compactSingleLine(raw, 48)
            }
            CapsulePriorityTier.SYSTEM_MONITOR -> {
                compactSingleLine(payload.livePillText.ifBlank { payload.title }, 24)
            }
            CapsulePriorityTier.IDLE_WEATHER -> {
                compactSingleLine(payload.livePillText.ifBlank { payload.title }, 26)
            }
            CapsulePriorityTier.MANUAL -> {
                compactSingleLine(payload.livePillText.ifBlank { payload.title.ifBlank { config.mainText } }, 36)
            }
        }

        val collapsedSubText = when (tier) {
            CapsulePriorityTier.MEDIA -> {
                if (useLiveLyricOnPill) {
                    compactSingleLine(payload.title.ifBlank { payload.text }, 36)
                } else {
                    compactSingleLine(payload.text, 36)
                }
            }
            CapsulePriorityTier.SYSTEM_MONITOR -> compactSingleLine(payload.text, 32)
            CapsulePriorityTier.IDLE_WEATHER -> compactSingleLine(payload.text, 36)
            else -> compactSingleLine(payload.text, 48)
        }

        val biz = payload.appName.ifBlank { config.businessName.ifBlank { "灵动胶囊" } }
        val expandedTitle = when (tier) {
            CapsulePriorityTier.MEDIA -> {
                val baseTitle = payload.title.ifBlank { biz }
                if (baseTitle.startsWith(biz)) baseTitle else "$biz · $baseTitle"
            }
            else -> {
                val t = payload.title.ifBlank { collapsedTitle }
                if (t.startsWith(biz)) t else "$biz · $t"
            }
        }
        val expandedDetail = when {
            useLiveLyricOnPill -> payload.liveLyricLine
            payload.text.isNotBlank() -> payload.text
            else -> collapsedSubText.ifBlank { collapsedTitle }
        }

        val progressPercent = when {
            payload.isMedia && payload.mediaDurationMs > 0L -> {
                ((payload.mediaPositionMs.coerceAtLeast(0L) * 100L) / payload.mediaDurationMs)
                    .toInt()
                    .coerceIn(0, 100)
            }
            else -> -1
        }

        val sceneTag = when {
            payload.key == KEY_WEATHER_ALERT -> "WEATHER_ALERT"
            payload.key == KEY_WEATHER_IDLE -> "WEATHER"
            payload.key == KEY_SYS_MONITOR -> "SYS_MONITOR"
            payload.key == KEY_NAV -> "NAVIGATION"
            payload.isRecorder -> "RECORDER"
            payload.isMedia -> "MEDIA"
            else -> tier.defaultScene
        }

        return NativeCapsuleRenderModel(
            tier = tier,
            sceneTag = sceneTag,
            collapsedTitle = collapsedTitle,
            collapsedSubText = collapsedSubText,
            expandedTitle = expandedTitle,
            expandedDetail = expandedDetail,
            progressPercent = progressPercent,
            secondaryMediaLabel = secondaryLabel,
            secondaryMediaKey = secondary?.key
        )
    }

    // ==================== 4. 防刷屏变化比对与最小刷新间隔节流 ====================

    fun buildContentSignature(
        model: NativeCapsuleRenderModel,
        config: CapsuleConfig,
        payload: ActiveMirroredPayload?
    ): String {
        val iconHash = NotificationIconStore.bitmapFingerprint(payload?.iconBitmap)
        val actionsSig = payload?.actions?.joinToString(",") { it.title }.orEmpty()
        return buildString(160) {
            append(payload?.key ?: "manual").append('|')
            append(model.tier.name).append('|')
            append(model.sceneTag).append('|')
            append(model.collapsedTitle).append('|')
            append(model.collapsedSubText).append('|')
            append(model.expandedTitle).append('|')
            append(model.expandedDetail).append('|')
            append(model.progressPercent).append('|')
            append(model.secondaryMediaLabel.orEmpty()).append('|')
            append(payload?.mediaPlaying == true).append('|')
            append(iconHash).append('|')
            append(actionsSig).append('|')
            append(config.template).append('|')
            append(config.cardBgHex).append('|')
            append(config.accentColorHex)
        }
    }

    @Synchronized
    fun evaluateThrottle(
        signature: String,
        tier: CapsulePriorityTier,
        key: String,
        forceImmediate: Boolean
    ): ThrottleDecision {
        val now = SystemClock.elapsedRealtime()
        if (!forceImmediate && signature == lastPublishedSignature) {
            return ThrottleDecision.DropDuplicate
        }
        val tierOrKeyChanged = lastPublishedTier != tier || lastPublishedKey != key
        val elapsed = now - lastPublishedElapsedMs
        val minGap = tier.minRefreshIntervalMs
        if (!forceImmediate && !tierOrKeyChanged && elapsed in 0L until minGap) {
            return ThrottleDecision.Defer((minGap - elapsed).coerceAtLeast(60L))
        }
        return ThrottleDecision.AllowNow
    }

    @Synchronized
    fun recordPublished(signature: String, tier: CapsulePriorityTier, key: String) {
        lastPublishedSignature = signature
        lastPublishedTier = tier
        lastPublishedKey = key
        lastPublishedElapsedMs = SystemClock.elapsedRealtime()
    }

    @Synchronized
    fun resetThrottleState() {
        lastPublishedSignature = ""
        lastPublishedKey = ""
        lastPublishedTier = null
        lastPublishedElapsedMs = 0L
    }

    private fun compactSingleLine(raw: String, maxChars: Int): String {
        val clean = raw.replace('\r', ' ').replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        return if (clean.length > maxChars) clean.take(maxChars - 1) + "…" else clean
    }
}
