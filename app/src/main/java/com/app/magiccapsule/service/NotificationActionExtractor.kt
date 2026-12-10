package com.app.magiccapsule.service

import android.app.Notification
import android.app.PendingIntent
import android.service.notification.StatusBarNotification

/**
 * 模块化通知动作提取与加权来电状态机引擎（v244 重构）：
 * - 预编译 HashMap 实现 O(1) 英文按钮汉化（PlayOrPause / PREV / NEXT / MINILYRIC 等）
 * - 严格结构化来电状态机（NOT_A_CALL / INCOMING_CALL / ONGOING_CALL）：
 *   1. 优先校验系统权威元数据（CATEGORY_CALL、CallStyle 模板、answerIntent/declineIntent/hangUpIntent/callPerson/callIsVideo 等标签、布尔值与字段）
 *   2. 强负向一票否决（CATEGORY_MESSAGE/SOCIAL/ALARM、MessagingStyle/InboxStyle、含 RemoteInput 快捷回复、普通消息渠道 ID、未接/已取消/已挂断历史文本），彻底杜绝 QQ/微信聊天文本含“通话”被误判为来电
 *   3. 精确词边界渠道 ID 校验（杜绝 "ring" 误匹配 sharing/monitoring、"call" 误匹配 recall/callback）
 *   4. 加权打分（>= 65 且必须具备至少一项系统结构化信号，纯文本永不单独触发来电）
 */
object NotificationActionExtractor {

    enum class CallState {
        NOT_A_CALL,
        INCOMING_CALL,
        ONGOING_CALL
    }

    data class CallClassification(
        val state: CallState,
        val score: Int,
        val reason: String
    ) {
        val isCall: Boolean get() = state != CallState.NOT_A_CALL
    }

    private val LOCALIZED_LABELS: Map<String, String> = hashMapOf(
        "PREV" to "上一曲",
        "PRE" to "上一曲",
        "PREVIOUS" to "上一曲",
        "SKIPTOPREVIOUS" to "上一曲",
        "SKIPPREVIOUS" to "上一曲",
        "LAST" to "上一曲",
        "NEXT" to "下一曲",
        "SKIPTONEXT" to "下一曲",
        "SKIPNEXT" to "下一曲",
        "PLAY" to "播放",
        "PAUSE" to "暂停",
        "PLAY/PAUSE" to "播放/暂停",
        "PLAYPAUSE" to "播放/暂停",
        "PLAYORPAUSE" to "播放/暂停",
        "TOGGLEPLAY" to "播放/暂停",
        "TOGGLE" to "播放/暂停",
        "MINILYRIC" to "歌词",
        "LYRIC" to "歌词",
        "LYRICS" to "歌词",
        "DESKTOPLYRIC" to "歌词",
        "LRC" to "歌词",
        "SHOWLYRIC" to "歌词",
        "LOCKLYRIC" to "锁词",
        "LYRICLOCK" to "锁词",
        "UNLOCKLYRIC" to "解锁歌词",
        "LYRICUNLOCK" to "解锁歌词",
        "UNLOCK" to "解锁歌词",
        "CLOSELYRIC" to "关词",
        "HIDELYRIC" to "关词",
        "CLOSE" to "关闭",
        "DISMISS" to "关闭",
        "STOP" to "关闭",
        "EXIT" to "关闭",
        "LIKE" to "喜欢",
        "FAVORITE" to "喜欢",
        "FAV" to "喜欢",
        "LOVE" to "喜欢",
        "UNLIKE" to "取消喜欢",
        "UNFAVORITE" to "取消喜欢",
        "UNFAV" to "取消喜欢",
        "REPLY" to "回复",
        "QUICKREPLY" to "回复",
        "MARKASREAD" to "标为已读",
        "READ" to "标为已读",
        "MARKREAD" to "标为已读",
        "ANSWER" to "接听",
        "ACCEPT" to "接听",
        "DECLINE" to "挂断",
        "REJECT" to "挂断",
        "HANGUP" to "挂断",
        "OPEN" to "打开",
        "VIEW" to "打开",
        "COPY" to "复制",
        "DELETE" to "删除",
        "REMOVE" to "删除",
        "CANCEL" to "取消",
        "MUTE" to "静音"
    )

    // 精确词边界正则：匹配真正的通话渠道 ID（杜绝 "ring" 误匹配 sharing/monitoring、"call" 误匹配 recall/callback）
    private val CALL_CHANNEL_REGEX = Regex(
        "(^|[._\\-/])(voip|av_?call|video_?call|voice_?call|audio_?call|incoming_?call|call_?channel|call_?ring|ringing|telephony|phone_?call)($|[._\\-/0-9])",
        RegexOption.IGNORE_CASE
    )

    // 普通聊天/消息/推送渠道 ID 负向特征
    private val CHAT_MESSAGE_CHANNEL_REGEX = Regex(
        "(^|[._\\-/])(msg|message|messages|chat|group|im|social|badge|push|recall|new_?msg|new_?message|notify_?msg)($|[._\\-/0-9])",
        RegexOption.IGNORE_CASE
    )

    // 已结束/未接/撤回的历史通话文本（绝非实时来电，绝不能弹出接听按钮）
    private val ENDED_OR_MISSED_CALL_REGEX = Regex(
        "未接|已取消|已挂断|已结束|已拒绝|对方已取消|通话时长|通话结束|missed\\s*call|call\\s*ended|cancelled",
        RegexOption.IGNORE_CASE
    )

    // 仅在具备结构化信号时才参与加分的精确 VoIP 呼叫文案（普通“通话”二字绝不触发）
    private val LIVE_VOIP_PHRASE_REGEX = Regex(
        "邀请你进行?(语音|视频)通话|正在呼叫|等待对方接听|来电中|incoming\\s*(voice|video)?\\s*call",
        RegexOption.IGNORE_CASE
    )

    fun localizeLabel(raw: String): String {
        if (raw.isBlank()) return ""
        val trimmed = raw.trim()
        val norm = buildString(trimmed.length) {
            for (ch in trimmed) {
                if (ch != ' ' && ch != '_' && ch != '-') append(ch.uppercaseChar())
            }
        }
        return LOCALIZED_LABELS[norm] ?: trimmed
    }

    /**
     * 仅匹配明确的通话接听动词，不再把好友验证/群邀请的「同意/接受」误判为接听电话。
     */
    fun isPositiveCallLabel(label: String): Boolean {
        val l = label.trim().lowercase()
        return l == "接听" || l == "接通" || l == "语音接听" || l == "视频接听" ||
            l == "answer" || l == "accept call" || l == "answer call"
    }

    /**
     * 仅匹配明确的通话挂断/拒接动词，不再把普通「拒绝」误判为挂断电话。
     */
    fun isDestructiveCallLabel(label: String): Boolean {
        val l = label.trim().lowercase()
        return l == "挂断" || l == "拒接" || l == "拒绝接听" || l == "结束通话" ||
            l == "decline" || l == "hang up" || l == "hangup" || l == "reject call"
    }

    @Suppress("DEPRECATION")
    fun classifyCall(
        sbn: StatusBarNotification,
        title: String,
        text: String,
        isOngoing: Boolean
    ): CallClassification {
        val n = sbn.notification ?: return CallClassification(CallState.NOT_A_CALL, 0, "null_notification")
        val extras = n.extras
        val category = n.category.orEmpty()
        val template = extras?.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val channelId = n.channelId.orEmpty()
        val combined = "$title $text"

        // ==================== 第 1 层：权威系统 CallStyle / CATEGORY_CALL 硬判定 ====================
        val hasAnswerPi = extras?.getParcelable<PendingIntent>("android.answerIntent") != null
        val hasDeclinePi = extras?.getParcelable<PendingIntent>("android.declineIntent") != null
        val hasHangUpPi = extras?.getParcelable<PendingIntent>("android.hangUpIntent") != null
        val hasCallPerson = extras?.containsKey("android.callPerson") == true
        val hasCallTypeInt = extras != null && extras.containsKey("android.callType") && extras.getInt("android.callType", 0) != 0
        val isCallVideoBool = extras?.getBoolean("android.callIsVideo", false) == true
        val isCallStyleTemplate = template.contains("CallStyle", ignoreCase = true)
        val isCategoryCall = category == Notification.CATEGORY_CALL
        val hasExplicitCallAction = n.actions?.any { act ->
            val raw = act.title?.toString()?.trim().orEmpty()
            val loc = localizeLabel(raw)
            isPositiveCallLabel(loc) || isDestructiveCallLabel(loc)
        } == true

        val isAuthoritativeCall = isCategoryCall || isCallStyleTemplate ||
            hasAnswerPi || hasDeclinePi || hasHangUpPi || hasCallPerson ||
            hasCallTypeInt || isCallVideoBool || hasExplicitCallAction

        if (isAuthoritativeCall) {
            // 即使带有通话元信息，若是已结束/未接记录且无接听/挂断 Intent，仍判定为非通话
            if (ENDED_OR_MISSED_CALL_REGEX.containsMatchIn(combined) &&
                !hasAnswerPi && !hasHangUpPi && !isOngoing && n.fullScreenIntent == null
            ) {
                return CallClassification(CallState.NOT_A_CALL, -100, "ended_or_missed_call_text")
            }
            val state = when {
                hasAnswerPi || hasDeclinePi || n.fullScreenIntent != null ||
                    (n.flags and Notification.FLAG_INSISTENT) != 0 -> CallState.INCOMING_CALL
                hasHangUpPi || isOngoing -> CallState.ONGOING_CALL
                else -> CallState.INCOMING_CALL
            }
            return CallClassification(state, 100, "authoritative_call_metadata")
        }

        // ==================== 第 2 层：强负向一票否决（彻底拦截 QQ/微信普通聊天消息误判） ====================
        if (category == Notification.CATEGORY_MESSAGE ||
            category == Notification.CATEGORY_SOCIAL ||
            category == Notification.CATEGORY_EMAIL ||
            category == Notification.CATEGORY_PROMO ||
            category == Notification.CATEGORY_ALARM ||
            category == Notification.CATEGORY_REMINDER ||
            category == Notification.CATEGORY_PROGRESS ||
            category == Notification.CATEGORY_TRANSPORT
        ) {
            return CallClassification(CallState.NOT_A_CALL, -100, "veto_category:$category")
        }

        if (template.contains("MessagingStyle", ignoreCase = true) ||
            template.contains("InboxStyle", ignoreCase = true) ||
            template.contains("MediaStyle", ignoreCase = true)
        ) {
            return CallClassification(CallState.NOT_A_CALL, -100, "veto_template:$template")
        }

        val hasRemoteInputReply = n.actions?.any { !it.remoteInputs.isNullOrEmpty() } == true
        val hasCarUnreadChat = runCatching { Notification.CarExtender(n).unreadConversation != null }.getOrDefault(false)
        if (hasRemoteInputReply || hasCarUnreadChat) {
            return CallClassification(CallState.NOT_A_CALL, -100, "veto_chat_reply_or_car_extender")
        }

        if (ENDED_OR_MISSED_CALL_REGEX.containsMatchIn(combined)) {
            return CallClassification(CallState.NOT_A_CALL, -100, "veto_missed_or_ended_text")
        }

        val isCallChannel = CALL_CHANNEL_REGEX.containsMatchIn(channelId)
        val isChatChannel = CHAT_MESSAGE_CHANNEL_REGEX.containsMatchIn(channelId)
        if (isChatChannel && !isCallChannel) {
            return CallClassification(CallState.NOT_A_CALL, -100, "veto_chat_channel:$channelId")
        }

        // ==================== 第 3 层：面向无 CallStyle 旧版 VoIP 的加权结构化状态机 ====================
        var score = 0
        var structuralSignals = 0

        if (isCallChannel) {
            score += 50
            structuralSignals++
        }
        if (n.fullScreenIntent != null) {
            score += 45
            structuralSignals++
        }
        val isInsistent = (n.flags and Notification.FLAG_INSISTENT) != 0
        if (isInsistent) {
            score += 40
            structuralSignals++
        }
        if (isOngoing) {
            score += 25
            structuralSignals++
        }
        if ((n.flags and Notification.FLAG_NO_CLEAR) != 0) {
            score += 15
        }
        if (LIVE_VOIP_PHRASE_REGEX.containsMatchIn(combined)) {
            score += 25
        }

        // 硬门槛：必须 >= 65 分，且至少具备 1 项系统结构化信号（纯聊天文本含“通话”永远 0 结构分，绝不会误判！）
        if (score >= 65 && structuralSignals >= 1) {
            val state = if (n.fullScreenIntent != null || isInsistent) {
                CallState.INCOMING_CALL
            } else {
                CallState.ONGOING_CALL
            }
            return CallClassification(state, score, "weighted_voip_score=$score,ch=$channelId")
        }

        return CallClassification(CallState.NOT_A_CALL, score, "below_threshold:$score")
    }

    fun detectIsCall(sbn: StatusBarNotification, title: String, text: String, isOngoing: Boolean): Boolean =
        classifyCall(sbn, title, text, isOngoing).isCall

    @Suppress("DEPRECATION")
    fun extractActions(sbn: StatusBarNotification, isCall: Boolean = false): List<BannerAction> {
        val n = sbn.notification ?: return emptyList()
        val result = ArrayList<BannerAction>(5)
        val seenTitles = HashSet<String>(6)

        val extras = n.extras
        if (extras != null) {
            val answerPi = extras.getParcelable<PendingIntent>("android.answerIntent")
            if (answerPi != null && seenTitles.add("接听")) {
                result.add(BannerAction("接听", answerPi, hasRemoteInput = false, isPositive = true))
            }
            val declinePi = extras.getParcelable<PendingIntent>("android.declineIntent")
            if (declinePi != null && seenTitles.add("挂断")) {
                result.add(BannerAction("挂断", declinePi, hasRemoteInput = false, isDestructive = true))
            }
            val hangUpPi = extras.getParcelable<PendingIntent>("android.hangUpIntent")
            if (hangUpPi != null && seenTitles.add("挂断")) {
                result.add(BannerAction("挂断", hangUpPi, hasRemoteInput = false, isDestructive = true))
            }
        }

        n.actions?.forEach { act ->
            val rawLabel = act.title?.toString()?.trim().orEmpty()
            val label = localizeLabel(rawLabel)
            if (label.isNotBlank() && seenTitles.add(label)) {
                result.add(
                    BannerAction(
                        title = label,
                        intent = act.actionIntent,
                        hasRemoteInput = !act.remoteInputs.isNullOrEmpty(),
                        isPositive = isCall && isPositiveCallLabel(label),
                        isDestructive = isCall && isDestructiveCallLabel(label)
                    )
                )
            }
        }

        if (!isCall) {
            val readPi = runCatching { Notification.CarExtender(n).unreadConversation?.readPendingIntent }.getOrNull()
            if (readPi != null && seenTitles.add("标为已读")) {
                result.add(BannerAction("标为已读", readPi, hasRemoteInput = false))
            }
        }

        if (isCall && result.isEmpty()) {
            val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = (extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras?.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
            val ongoing = (n.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
                (n.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
            val classification = classifyCall(sbn, title, text, ongoing)
            when (classification.state) {
                CallState.INCOMING_CALL -> {
                    result.add(BannerAction("接听 / 进入通话", n.fullScreenIntent ?: n.contentIntent, hasRemoteInput = false, isPositive = true))
                }
                CallState.ONGOING_CALL -> {
                    result.add(BannerAction("返回通话", n.contentIntent ?: n.fullScreenIntent, hasRemoteInput = false, isPositive = true))
                }
                CallState.NOT_A_CALL -> Unit
            }
        }

        return result.take(5)
    }
}
