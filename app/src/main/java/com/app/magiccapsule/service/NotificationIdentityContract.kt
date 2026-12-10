package com.app.magiccapsule.service

import android.app.Notification
import android.app.NotificationManager
import android.media.session.MediaSession
import android.os.Build
import android.service.notification.StatusBarNotification

/**
 * 基于 Android Developers 官方规范的「通知 ID、分组、模板与媒体会话身份」统一契约中心：
 * - 参考 developer.android.com/reference/android/app/Notification
 * - 参考 developer.android.com/reference/android/service/notification/StatusBarNotification
 * - 参考 developer.android.com/develop/ui/views/notifications/group
 *
 * 职责：
 * 1. 统一管理本应用全部 Notification ID 与虚拟胶囊槽位 Key，消除跨文件硬编码冲突
 * 2. 基于官方 EXTRA_TEMPLATE / CATEGORY_* / EXTRA_MEDIA_SESSION / FLAG_GROUP_SUMMARY 对外部通知做标准化分类
 * 3. 提供基于 (packageName, id, tag) 与 MediaSession.Token 的稳定身份标识与多消息分组计数辅助
 */
object NotificationIdentityContract {

    // ===== 本应用自身 Notification ID 注册表（严格互不冲突） =====
    const val NOTIFY_ID_CAPSULE_LIVE = 10086
    const val NOTIFY_ID_RESIDENT_GUARD = 10087
    const val NOTIFY_ID_PILL_LOCK = 10089

    // ===== 本应用虚拟胶囊 Key 规范 =====
    const val KEY_SYSTEM_STATUS = "sys_status_snapshot"
    const val KEY_IDLE_WEATHER = "idle_weather_capsule"
    const val KEY_WEB_NAV = "magic_capsule_web_nav"
    const val MEDIA_SESSION_KEY_PREFIX = "media_session:"

    fun mediaSessionKey(packageName: String): String = "$MEDIA_SESSION_KEY_PREFIX$packageName"

    fun isMediaSessionKey(key: String?): Boolean = !key.isNullOrBlank() && key.startsWith(MEDIA_SESSION_KEY_PREFIX)

    fun isSyntheticCapsuleKey(key: String?): Boolean =
        key == KEY_SYSTEM_STATUS || key == KEY_IDLE_WEATHER || key == KEY_WEB_NAV

    /**
     * 基于 Android 官方 Notification.Style / Category / MediaSession 定义的标准语义类别
     */
    enum class SemanticKind {
        MEDIA,          // MediaStyle / DecoratedMediaCustomViewStyle / EXTRA_MEDIA_SESSION / CATEGORY_TRANSPORT
        CALL,           // CallStyle / CATEGORY_CALL
        CONVERSATION,   // MessagingStyle / EXTRA_MESSAGES / CarExtender / CATEGORY_MESSAGE
        PROGRESS,       // ProgressStyle / EXTRA_PROGRESS_MAX > 0 / CATEGORY_PROGRESS
        SYSTEM_SERVICE, // CATEGORY_SERVICE / STATUS / SYSTEM / FLAG_ONGOING / FLAG_NO_CLEAR
        GENERAL         // 普通业务通知
    }

    data class NotificationIdentity(
        val key: String,
        val packageName: String,
        val notificationId: Int,
        val tag: String,
        val groupKey: String,
        val isGroupSummary: Boolean,
        val templateSimpleName: String,
        val category: String,
        val mediaToken: MediaSession.Token?,
        val semanticKind: SemanticKind,
        val hasProgress: Boolean,
        val isOngoingOrNoClear: Boolean
    ) {
        /** 稳定 (packageName, id, tag) 复合身份串，用于跨更新去重与生命周期追踪 */
        val stableIdTagKey: String
            get() = "$packageName|$notificationId|$tag"
    }

    @Suppress("DEPRECATION")
    fun extractMediaToken(notification: Notification?): MediaSession.Token? {
        val extras = notification?.extras ?: return null
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
            } else {
                extras.getParcelable(Notification.EXTRA_MEDIA_SESSION)
            }
        }.getOrNull()
    }

    fun inspect(sbn: StatusBarNotification, isCallHeuristic: Boolean = false): NotificationIdentity {
        val n = sbn.notification
        val extras = n?.extras
        val flags = n?.flags ?: 0
        val tplFull = extras?.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val tplSimple = tplFull.substringAfterLast('.')
        val category = n?.category.orEmpty()
        val mediaToken = extractMediaToken(n)
        val progMax = extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0
        val progIndet = extras?.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false) == true
        val hasProgress = progMax > 0 && !progIndet
        val isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val isOngoingOrNoClear = sbn.isOngoing ||
            (flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0 ||
            (flags and Notification.FLAG_NO_CLEAR) != 0

        val hasMessagingBundle = extras?.containsKey(Notification.EXTRA_MESSAGES) == true
        val semanticKind = when {
            isCallHeuristic || tplSimple == "CallStyle" || category == Notification.CATEGORY_CALL ->
                SemanticKind.CALL
            mediaToken != null || tplSimple == "MediaStyle" || tplSimple == "DecoratedMediaCustomViewStyle" || category == Notification.CATEGORY_TRANSPORT ->
                SemanticKind.MEDIA
            tplSimple == "MessagingStyle" || hasMessagingBundle || category == Notification.CATEGORY_MESSAGE ->
                SemanticKind.CONVERSATION
            hasProgress || tplSimple == "ProgressStyle" || category == Notification.CATEGORY_PROGRESS ->
                SemanticKind.PROGRESS
            isOngoingOrNoClear || category == Notification.CATEGORY_SERVICE || category == Notification.CATEGORY_STATUS || category == Notification.CATEGORY_SYSTEM ->
                SemanticKind.SYSTEM_SERVICE
            else -> SemanticKind.GENERAL
        }

        return NotificationIdentity(
            key = sbn.key.orEmpty(),
            packageName = sbn.packageName.orEmpty(),
            notificationId = sbn.id,
            tag = sbn.tag.orEmpty(),
            groupKey = sbn.groupKey.orEmpty(),
            isGroupSummary = isGroupSummary,
            templateSimpleName = tplSimple.ifBlank { "none" },
            category = category.ifBlank { "none" },
            mediaToken = mediaToken,
            semanticKind = semanticKind,
            hasProgress = hasProgress,
            isOngoingOrNoClear = isOngoingOrNoClear
        )
    }

    /**
     * 判断该通知是否应写入本地「消息记录（防撤回）」：
     * 仅放行真实对话/普通消息，拦截系统服务、常驻进程、进度条、静默状态与网速遥测。
     */
    fun shouldRecordInMessageLog(
        identity: NotificationIdentity,
        importance: Int,
        isSilent: Boolean,
        cleanText: String
    ): Boolean {
        if (identity.isGroupSummary || identity.isOngoingOrNoClear) return false
        if (identity.semanticKind == SemanticKind.SYSTEM_SERVICE ||
            identity.semanticKind == SemanticKind.PROGRESS ||
            identity.semanticKind == SemanticKind.MEDIA
        ) return false
        if (isSilent || importance <= NotificationManager.IMPORTANCE_LOW) return false
        val looksLikeTrafficSpeed = (cleanText.contains("↑") && cleanText.contains("↓")) ||
            Regex("\\d+(\\.\\d+)?\\s*(B/s|KB/s|MB/s|GB/s|K/s|M/s|bps|kbps|Mbps)", RegexOption.IGNORE_CASE)
                .containsMatchIn(cleanText)
        return !looksLikeTrafficSpeed
    }

    /**
     * 根据 Android 官方 Notification Group 规范统计同一 groupKey 下活跃子通知数量（排除 FLAG_GROUP_SUMMARY）。
     */
    fun countActiveGroupSiblings(
        target: StatusBarNotification,
        activeNotifications: Array<StatusBarNotification>?
    ): Int {
        val gk = target.groupKey
        if (gk.isNullOrBlank() || activeNotifications.isNullOrEmpty()) return 1
        var count = 0
        for (sbn in activeNotifications) {
            if (sbn.packageName != target.packageName) continue
            if (sbn.groupKey != gk) continue
            val flags = sbn.notification?.flags ?: 0
            if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) continue
            count++
        }
        return count.coerceAtLeast(1)
    }
}
