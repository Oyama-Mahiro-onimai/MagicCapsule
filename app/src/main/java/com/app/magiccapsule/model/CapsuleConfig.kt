package com.app.magiccapsule.model

import android.app.NotificationManager
import android.graphics.Color
import androidx.compose.runtime.Immutable
import kotlin.math.roundToInt

@Immutable
data class CardStylePreset(
    val id: String,
    val label: String,
    val cardBgHex: String,
    val titleColorHex: String,
    val detailColorHex: String,
    val btnBgHex: String,
    val accentColorHex: String
)

@Immutable
data class CapsuleConfig(
    val businessName: String = "通知",
    val mainText: String = "等待新通知",
    val subText: String = "点击卡片返回应用",
    val template: String = TEMPLATE_IMAGE_TEXT,
    val brandColor: Int = 1,
    val enableTimer: Boolean = false,
    val timerMinutes: Int = 5,
    val refreshIntervalSec: Int = 30,
    // 灵动胶囊独立总开关（与顶层横幅完全解耦，可单独启停）
    val enableCapsuleEngine: Boolean = true,
    val autoMirrorNotifications: Boolean = true,
    val ignoreOngoingInAutoMode: Boolean = true,
    val autoThrottleIntervalSec: Int = 5,
    val whitelistOnlyInAutoMode: Boolean = false,
    val autoWhitelistPackages: Set<String> = emptySet(),
    // 复用横幅链路：胶囊即弹出即销毁与保持时间（秒，仅自动模式生效；手动锁定保持常驻）
    val capsuleAutoDismiss: Boolean = true,
    val capsuleHoldDurationSec: Int = 8,
    // 手动胶囊图标预设（app_icon / notif / shield / palette / tune / custom_image / none）
    val manualIconPreset: String = ICON_APP,
    // 有通知时直接引用横幅通知配色样式，并替换手动文案与手动图标
    val capsuleFollowBannerStyle: Boolean = true,
    // 胶囊通知获取方式（unified_banner / direct_listener / manual_pin_only）
    val capsuleAcquireMode: String = ACQUIRE_UNIFIED_BANNER,
    // 胶囊拉起与渠道策略（direct_notify / foreground_service / media_style）
    val capsuleDeliveryMode: String = DELIVERY_DIRECT_NOTIFY,
    // 按系统通知渠道重要性过滤（IMPORTANCE_HIGH=4 / IMPORTANCE_DEFAULT=3 / IMPORTANCE_LOW=2）
    val minChannelImportance: Int = NotificationManager.IMPORTANCE_DEFAULT,
    // 微信/QQ等语音视频来电时自动拉起通话界面（防止屏蔽系统横幅后无法接听）
    val autoLaunchCallFullScreen: Boolean = true,
    // 开启自定义顶层横幅时，胶囊通知走 IMPORTANCE_DEFAULT 静默通道且不附加系统 HeadsUp 视图，彻底杜绝横幅下方出现同名重复通知
    val capsuleQuietChannelWhenBannerOn: Boolean = true,
    // 方案一：无障碍 TYPE_ACCESSIBILITY_OVERLAY 顶层横幅接管、上下 px 与独立配色
    val enableOverlayBanner: Boolean = false,
    // 顶层横幅独立忽略高频常驻通知
    val bannerIgnoreOngoing: Boolean = true,
    val suppressSystemHeadsUp: Boolean = false,
    val overlayBannerDurationSec: Int = 6,
    /** 重要通知横幅（白名单/消息/验证码/来电/提醒等）超时后自动收起为顶部提醒胶囊，不直接消失防错过 */
    val pinImportantBannerToPill: Boolean = true,
    /** 双源共存时按前台应用自动切换：前台为视频应用切视频，前台为音乐或非视频应用切音乐 */
    val autoSwitchDualMediaByForeground: Boolean = true,
    /** 是否启用自定义 LRC 歌词词库筛选（关闭则按网络测速全词库智能路由） */
    val customLrcSourceEnabled: Boolean = false,
    /** 自定义启用的 LRC 歌词词库集合（KuGou / NetEase / QQMusic / LrcApi / LRCLIB） */
    val selectedLrcSources: Set<String> = setOf("KuGou", "NetEase", "QQMusic", "LrcApi", "LRCLIB"),
    val overlayBannerOffsetXPx: Int = 0,
    val overlayBannerOffsetYPx: Int = 0,
    val overlayBannerPaddingVPx: Int = 36,
    // 横屏顶层横幅独立适配参数（宽度占比、左右偏移 px、顶部距离 px、紧凑上下内边距 px）
    val landscapeBannerWidthPercent: Int = 46,
    val landscapeBannerOffsetXPx: Int = 0,
    val landscapeBannerOffsetYPx: Int = 32,
    val landscapeBannerPaddingVPx: Int = 14,
    // 竖屏 / 横屏展开胶囊内容位置自定义（左右/上下微调 px）
    val portraitCapsuleOffsetXPx: Int = 0,
    val portraitCapsuleOffsetYPx: Int = 0,
    val landscapeCapsuleOffsetXPx: Int = 0,
    val landscapeCapsuleOffsetYPx: Int = 0,
    val overlayBannerBgHex: String = "#FF101816",
    val overlayBannerTitleColorHex: String = "#FFFFFFFF",
    val overlayBannerDetailColorHex: String = "#FFB8D8CC",
    val overlayBannerAlphaPercent: Int = 92,
    // 默认即「森林翡翠 + 紧凑单行」固定尺寸效果
    val cardLayoutStyle: String = LAYOUT_COMPACT_ROW,
    val cardBgHex: String = "#FF0D1F18",
    val cardBgAlphaPercent: Int = 100,
    val cardBgGrayscalePercent: Int = 0,
    val compactBgFollowSystemGlass: Boolean = false,
    val titleColorHex: String = "#FFECFDF5",
    val detailColorHex: String = "#FF6EE7B7",
    val btnBgHex: String = "#FF065F46",
    val accentColorHex: String = "#FF34D399",
    val titleSizeSp: Float = 15f,
    val detailSizeSp: Float = 12f,
    val btnSizeSp: Float = 12f,
    // 横幅歌词文本像素大小（px，20–72，默认 36px）
    val bannerLyricTextSizePx: Float = 36f,
    // 胶囊/收起态迷你胶囊歌词文本像素大小（px，16–56，默认 30px）
    val capsuleLyricTextSizePx: Float = 30f,
    val showAccentBar: Boolean = false,
    val showTimestamp: Boolean = false,
    val showActions: Boolean = true,
    // 是否渲染本应用自带按钮（打开/关闭、刷新/停止）；关闭时仅渲染原通知透传的真实按钮，点击通知或透传按钮直接跳转
    val renderOwnNotificationButtons: Boolean = false,
    // 横幅通知按钮高度大小（dp，26–56）
    val bannerBtnSizeDp: Int = 34,
    // 胶囊卡片按钮高度大小（dp，24–48）
    val capsuleBtnSizeDp: Int = 40,
    // 监听系统状态变化（充放电/响铃模式）并自动推送到灵动胶囊
    val enableSystemStatusMonitor: Boolean = false,
    // 是否已完成首次启动引导与权限须知确认
    val onboardingCompleted: Boolean = false,
    // 已确认的免费与防倒卖声明版本号
    val antiResaleNoticeAckVersion: Int = 0,
    // 已同意的用户协议与隐私政策版本号（协议更新后自动提示复核）
    val acceptedPolicyVersion: Int = 0,
    // 以后冷启动是否展示品牌开屏（true = 方案 A 显示品牌开屏；false = 方案 B 直达主页；首次打开强制走方案 A）
    val showLaunchSplash: Boolean = true,
    // Shizuku / 系统状态自定义触发与常时监控配置
    val sysContinuousMonitor: Boolean = false,
    val sysMonitorIntervalSec: Int = 10,
    val sysCapsuleTitlePrefix: String = "设备监控",
    val sysTriggerPowerChange: Boolean = true,
    val sysTriggerLowBattery: Boolean = true,
    val sysLowBatteryThreshold: Int = 20,
    val sysTriggerThermalAlert: Boolean = true,
    val sysThermalTempThresholdC: Int = 42,
    val sysTriggerRingerChange: Boolean = true,
    val sysTriggerNetworkChange: Boolean = false,
    val sysTriggerRefreshRateChange: Boolean = false,
    val sysTriggerHighRam: Boolean = false,
    val sysHighRamThresholdPercent: Int = 85,
    val sysTriggerDozeChange: Boolean = false,
    // 监听全量系统状态广播（蓝牙/Wi-Fi/飞行/省电/NFC/耳机/勿扰/定位/深色模式/存储/应用安装等）并弹胶囊
    val sysTriggerAllBroadcasts: Boolean = true,
    val sysTriggerBluetooth: Boolean = true,
    val sysTriggerWifiAirplane: Boolean = true,
    val sysTriggerHotspot: Boolean = true,
    val downloadProgressTitlePrefix: Boolean = true,
    val sysTriggerPowerSave: Boolean = true,
    val sysTriggerDnd: Boolean = true,
    val sysTriggerHeadsetAudio: Boolean = true,
    val sysTriggerSystemToggles: Boolean = true,
    val sysTriggerAppStorage: Boolean = true,
    // 自定义胶囊中展示的系统指标字段
    val sysShowBatteryCurrent: Boolean = true,
    val sysShowTempThermal: Boolean = true,
    val sysShowRam: Boolean = true,
    val sysShowRefreshRate: Boolean = true,
    val sysShowNetwork: Boolean = false,
    val sysShowDoze: Boolean = false,
    // 收起态状态栏胶囊：调用 CapsuleData.setMainContentRemoteViews 注入紧凑小字号以显示更多字符
    val useCompactPillRemoteViews: Boolean = true,
    val pillTextSizeSp: Float = 10f,
    // 竖屏收起态胶囊文本最大视觉宽度单位（中文=2单位，英文/数字=1单位；12–48，默认 30）
    val portraitPillMaxUnits: Int = 30,
    // 设备监控胶囊自动切换为荣耀原生 image_text_text 双文案轮播模板（主文案：电量/电流，副文案：温度/刷新率）
    val sysMonitorDualTextCarousel: Boolean = true,
    // 设备监控胶囊独立配色（与普通胶囊、顶层横幅完全分离）
    val sysCapsuleBgHex: String = "#FF0F172A",
    val sysCapsuleTitleColorHex: String = "#FFF8FAFC",
    val sysCapsuleDetailColorHex: String = "#FF38BDF8",
    val sysCapsuleAlphaPercent: Int = 95,
    val sysCapsuleBrandColor: Int = 2,
    // 媒体播放与录音机自动拦截到胶囊
    val enableMediaRecorderCapsule: Boolean = true,
    val interceptMediaPlayback: Boolean = true,
    val interceptRecorder: Boolean = true,
    val mediaCapsuleAutoHideOnPause: Boolean = false,
    // 媒体胶囊使用系统原生 MediaStyle 卡片（60fps 连续可拖动进度条，零 2.5s 轮询省电）
    val useNativeSystemMediaCard: Boolean = false,
    // 在胶囊副标题显示播放器写入的实时单句歌词（android.media.metadata.LYRIC）
    val showMediaMetadataLyricInCapsule: Boolean = false,
    // 多地图 Web API 胶囊导航配置（amap / tencent / baidu / osrm）
    val navProvider: String = "amap",
    val navMode: String = "driving",
    val navAmapKey: String = "",
    val navTencentKey: String = "",
    val navBaiduKey: String = "",
    val navLastDestination: String = "",
    val enableUniversalBannerMode: Boolean = false,
    // 通用迷你悬浮胶囊屏幕位置适配（top_left / top_center / top_right / below_notch）
    val universalPillAnchor: String = "below_notch",
    val universalPillOffsetXPx: Int = 0,
    val universalPillOffsetYPx: Int = 0,
    // 独立静默后台防杀守护前台服务（防 MagicOS / OriginOS / HyperOS 杀后台）
    val enableBackgroundKeepAlive: Boolean = true,
    // 横幅与悬浮胶囊动画曲线：nonlinear_spring（非线性弹簧阻尼）/ nonlinear_smooth（非线性缓出）/ linear（标准线性匀速）
    val bannerAnimationCurve: String = ANIM_CURVE_NONLINEAR_SPRING,
    // 迷你悬浮胶囊是否显示实时歌词（关闭后仅显示歌名/应用名等基础信息）
    val showLyricInUniversalMiniPill: Boolean = true,
    // 导航 TTS 播报音频焦点策略：duck（压低媒体音量）/ pause（暂停媒体播完续播）/ mix（混音不压低）
    val navTtsAudioMode: String = TTS_AUDIO_DUCK,
    // 在本地运行日志中记录非音频/非常驻通知的完整消息内容（本地防撤回查看）
    val recordNotificationContentInLog: Boolean = true,
    // 锁定迷你悬浮胶囊/小圆点位置（开启后禁止拖拽移动防误触，长按菜单可解锁或恢复默认位置）
    val lockUniversalPillPosition: Boolean = false,
    // 迷你胶囊锁定模式：none(未锁) / guard(防误触锁：屏蔽点击拖拽，长按650ms原地秒解锁) / passthrough(系统级触摸穿透，下拉通知栏解锁)
    val pillLockMode: String = PILL_LOCK_NONE,
    // 全局全场景视觉外观风格：md3_expressive / liquid_glass / classic_clean / hyper_neon
    val appVisualStyle: String = VISUAL_STYLE_MD3_EXPRESSIVE,
    // 液态玻璃高度自定义光学参数：透明度 (20~98%)、边缘折射倒角宽度 (4~28dp)、菲涅尔高光强度 (0~180%)
    val liquidGlassOpacityPercent: Int = 78,
    val liquidGlassBevelDp: Int = 14,
    val liquidGlassSpecularPercent: Int = 100,
    // 迷你悬浮窗胶囊独立配色分区（可独立调节，也可一键跟随顶层悬浮横幅）
    val miniPillFollowOverlayColors: Boolean = false,
    val miniPillBgHex: String = "#FF101816",
    val miniPillTextColorHex: String = "#FFFFFFFF",
    val miniPillLyricColorHex: String = "#FF6EE7B7",
    val miniPillAccentColorHex: String = "#FF34D399",
    val miniPillAlphaPercent: Int = 92,
    // 顶层悬浮横幅独立按钮与强调色（彻底与原生胶囊解偶）
    val overlayBannerBtnBgHex: String = "#FF065F46",
    val overlayBannerBtnTextHex: String = "#FFFFFFFF",
    val overlayBannerAccentHex: String = "#FF34D399",
    // 液态玻璃按钮独立定制区（确保收起/关闭/播控按钮在液态玻璃下高对比度清晰可见）
    val liquidGlassBtnBgHex: String = "#FF1E293B",
    val liquidGlassBtnTextHex: String = "#FFFFFFFF",
    val liquidGlassBtnBorderHex: String = "#FFFFFFFF",
    val liquidGlassBtnAlphaPercent: Int = 78,
    val liquidGlassBtnBorderAlphaPercent: Int = 48,
    // 无障碍自定义美化音量条配置（默认关闭，开启后接管物理音量键并联动全局视觉风格）
    val enableCustomVolumePanel: Boolean = false,
    val volumePanelSide: String = "right",
    val volumePanelOffsetYPercent: Int = 42,
    val volumePanelWidthDp: Int = 34,
    val volumePanelLabelMode: String = "auto",
    val enableIdleWeatherCapsule: Boolean = false,
    val weatherRefreshIntervalMin: Int = 15,
    val weatherAutoLocation: Boolean = true,
    val weatherManualLatLon: String = "",
    val weatherCaiyunToken: String = "",
    val weatherHideInLandscape: Boolean = true,
    val weatherRainInterruptAlert: Boolean = true,
    val weatherAlertRepeatIntervalMin: Int = 60,
    val weatherAlertSingleDurationSec: Int = 5,
    val weatherAlertMultiGapSec: Int = 1,
    // 液态玻璃低透明度下为底部导航栏开启防重叠不透明保护（保留液滴折射与色散，同时确保底栏文字清晰可读）
    val liquidGlassSolidNavBar: Boolean = false,
    // 液态玻璃背景硬件模糊半径 (0~60dp) 与边缘色散/折射总强度 (0~250%)
    val liquidGlassBlurRadiusDp: Int = 32,
    val liquidGlassDispersionPercent: Int = 135,
    // 曲面侧边双击唤出 + 滑动调音热区配置（类 Mate 40 Pro 瀑布屏侧边音量）
    val enableEdgeSideVolume: Boolean = false,
    val edgeSideVolumeSide: String = "right",
    val edgeSideVolumeOffsetYPercent: Int = 30,
    val edgeSideVolumeWidthDp: Int = 36,
    val edgeSideVolumeHeightDp: Int = 240,
    val edgeSideVolumeInsetDp: Int = 0,
    val edgeSideVolumeHoldWake: Boolean = false,
    val edgeSideVolumeDisableInLandscape: Boolean = true,
    val edgeSideVolumeShowHint: Boolean = false,
    val edgeSideVolumeRequireSlideToWake: Boolean = false,
    val edgeSideVolumeSlideThresholdDp: Int = 14,
    // 自定义悬浮窗胶囊「服务中断与迷你胶囊直显策略」（分重要等级：expanded / mini_pill / ignore）
    val urgentNotifInterruptMode: String = "expanded",
    val normalNotifInterruptMode: String = "expanded",
    val lowNotifInterruptMode: String = "mini_pill",
    val systemStatusInterruptMode: String = "expanded",
    val urgentMiniPillDurationSec: Int = 6,
    val normalMiniPillDurationSec: Int = 4,
    val lowMiniPillDurationSec: Int = 3,
    val systemStatusMiniPillDurationSec: Int = 4,
    val miniPillShowTierAccentBorder: Boolean = true,
    val miniPillAllowClickExpand: Boolean = true,
    // 悬浮窗胶囊收起态单击直接跳转对应应用（开启后无论媒体/常驻/通知，单击迷你胶囊直接打开源应用；长按仍可呼出快捷菜单/展开）
    val miniPillClickDirectOpenApp: Boolean = false,
    // 无障碍防掉线硬核自愈守护（具备 WRITE_SECURE_SETTINGS 或 Shizuku 时，掉线/僵尸自动无损复活）
    val enableAccessibilityAutoHeal: Boolean = true,
    // 64×64 专辑封面/通知图标伪实时环境折射 AGSL（零抓屏、零权限）+ 可选关闭每帧硬件背景模糊超省电模式
    val liquidGlassAmbientRefraction: Boolean = true,
    val liquidGlassLowPowerNoHwBlur: Boolean = false,
    // 迷你悬浮胶囊长按上/解锁与锁定态点击的 Toast 提示（默认开启，熟悉后可关闭）
    val showPillLockToastHint: Boolean = true,
    // 迷你悬浮胶囊长按上/解锁触发时长（500~4000ms，默认 1200ms=1.2秒，调高可避免点击/拖拽前手势冲突）
    val pillLongPressLockMs: Int = 1200,
    // 迷你悬浮胶囊双击呼出快捷菜单最大间隔（120~500ms，默认 250ms，调低单击更跟手、调高更易触发双击）
    val pillDoubleTapWindowMs: Int = 250,
    // 纯本地智能提码胶囊（验证码 / 取件码 / 取餐码，全文提取防截断 + 去 106 长号 + 一键复制）
    val enableSmartCodeCapsule: Boolean = true,
    val smartCodeAutoCopyOtp: Boolean = false,
    val smartCodePinPickupPill: Boolean = true,
    // 胶囊导航首次启动安全警示确认标记
    val navSafetyAcknowledged: Boolean = false,
    // 通用悬浮胶囊启用无障碍顶层窗口 TYPE_ACCESSIBILITY_OVERLAY（允许覆盖状态栏、控制中心与通知中心）
    val universalUseA11yTopOverlay: Boolean = false,
    // 曲面侧边音量热区双击最大间隔时间（150~550ms，越小单击透传越跟手，越大双击越宽松）
    val edgeSideVolumeDoubleTapMs: Int = 300,
    // 热区单击零延迟即时透传（默认开启：抬手 0ms 立刻透传给下方 App，不再苦等双击超时）
    val edgeSideVolumeInstantTapPassthrough: Boolean = true,
    // 热区双击有效区间下限（0~240ms，低于此极小间隔直接忽略双击并执行透传）
    val edgeSideVolumeDoubleTapMinMs: Int = 50,
    // 迷你悬浮胶囊长文本自适应模式："horizontal"=横向自适应单行，"vertical_expand"=横向自适应+竖向多行展开自适应
    val miniPillLongTextMode: String = "horizontal",
    // 热区长按自动隐身让路时长（3~15秒，默认 6 秒，方便短视频原生 2x 倍速长按）
    val edgeSideVolumeLongPressYieldSec: Int = 6,
    // 侧边音量热区前台自动避让 App 包名名单（切入名单内 App 时自动隐身穿透，切出即恢复）
    val edgeSideVolumeBypassPackages: Set<String> = emptySet()
) {
    fun hasAnyDisplayEngine(): Boolean =
        enableCapsuleEngine || enableOverlayBanner || enableUniversalBannerMode

    fun resolveCardBgColor(): Int {
        val base = parseColorSafe(cardBgHex, Color.parseColor("#FF0D1F18"))
        return applyGrayscaleAndAlpha(base, cardBgGrayscalePercent, cardBgAlphaPercent)
    }

    fun resolveOverlayBannerBgColor(): Int {
        val base = parseColorSafe(overlayBannerBgHex, Color.parseColor("#FF101816"))
        return applyGrayscaleAndAlpha(base, 0, overlayBannerAlphaPercent.coerceIn(20, 100))
    }

    fun resolveMiniPillBgColor(): Int {
        if (miniPillFollowOverlayColors) return resolveOverlayBannerBgColor()
        val base = parseColorSafe(miniPillBgHex, Color.parseColor("#FF101816"))
        return applyGrayscaleAndAlpha(base, 0, miniPillAlphaPercent.coerceIn(20, 100))
    }

    fun resolveMiniPillTextColor(): Int {
        if (miniPillFollowOverlayColors) {
            return parseColorSafe(overlayBannerTitleColorHex, Color.WHITE)
        }
        return parseColorSafe(miniPillTextColorHex, Color.WHITE)
    }

    fun resolveOverlayBannerBtnBgColor(): Int =
        parseColorSafe(overlayBannerBtnBgHex, Color.parseColor("#FF065F46"))

    fun resolveOverlayBannerBtnTextColor(): Int =
        parseColorSafe(overlayBannerBtnTextHex, Color.WHITE)

    fun resolveOverlayBannerAccentColor(): Int =
        parseColorSafe(overlayBannerAccentHex, Color.parseColor("#FF34D399"))

    fun resolveMiniPillLyricColor(): Int {
        if (miniPillFollowOverlayColors) {
            return parseColorSafe(overlayBannerDetailColorHex, Color.parseColor("#FFB8D8CC"))
        }
        return parseColorSafe(miniPillLyricColorHex, Color.parseColor("#FF6EE7B7"))
    }

    fun resolveMiniPillAccentColor(): Int {
        if (miniPillFollowOverlayColors) {
            return resolveOverlayBannerAccentColor()
        }
        return parseColorSafe(miniPillAccentColorHex, Color.parseColor("#FF34D399"))
    }

    fun resolveLiquidGlassBtnBgColor(): Int {
        val base = parseColorSafe(liquidGlassBtnBgHex, Color.parseColor("#FF1E293B"))
        return applyGrayscaleAndAlpha(base, 0, liquidGlassBtnAlphaPercent.coerceIn(25, 100))
    }

    fun resolveLiquidGlassBtnTextColor(): Int =
        parseColorSafe(liquidGlassBtnTextHex, Color.WHITE)

    fun resolveLiquidGlassBtnBorderColor(): Int {
        val base = parseColorSafe(liquidGlassBtnBorderHex, Color.WHITE)
        val a = (liquidGlassBtnBorderAlphaPercent.coerceIn(0, 100) * 255 / 100).coerceIn(0, 255)
        return Color.argb(a, Color.red(base), Color.green(base), Color.blue(base))
    }

    fun resolveSysCapsuleBgColor(): Int {
        val base = parseColorSafe(sysCapsuleBgHex, Color.parseColor("#FF0F172A"))
        return applyGrayscaleAndAlpha(base, 0, sysCapsuleAlphaPercent.coerceIn(20, 100))
    }

    companion object {
        const val CURRENT_POLICY_VERSION = 3
        const val CURRENT_ANTI_RESALE_NOTICE_VERSION = 1
        const val GITHUB_REPO_URL = "https://github.com/Oyama-Mahiro-onimai/MagicCapsule"
        const val TEMPLATE_IMAGE_IMAGE = "image_image"
        const val TEMPLATE_IMAGE_TEXT = "image_text"
        const val TEMPLATE_IMAGE_TEXT_TEXT = "image_text_text"
        const val TEMPLATE_IMAGE_TIMER = "image_timer"
        const val TEMPLATE_IMAGE_TEXT_TIMER = "image_text_timer"

        const val LAYOUT_COMPACT_ROW = "compact_row"
        const val LAYOUT_STANDARD = "standard"
        const val LAYOUT_HERO = "centered_hero"
        const val LAYOUT_MINIMAL = "minimal_info"

        const val ANIM_CURVE_NONLINEAR_SPRING = "nonlinear_spring"
        const val ANIM_CURVE_NONLINEAR_SMOOTH = "nonlinear_smooth"
        const val ANIM_CURVE_LINEAR = "linear"

        const val TTS_AUDIO_DUCK = "duck"
        const val TTS_AUDIO_PAUSE = "pause"
        const val TTS_AUDIO_MIX = "mix"

        const val PILL_LOCK_NONE = "none"
        const val PILL_LOCK_GUARD = "guard"
        const val PILL_LOCK_PASSTHROUGH = "passthrough"

        const val VISUAL_STYLE_MD3_EXPRESSIVE = "md3_expressive"
        const val VISUAL_STYLE_LIQUID_GLASS = "liquid_glass"
        const val VISUAL_STYLE_CLASSIC_CLEAN = "classic_clean"
        const val VISUAL_STYLE_HYPER_NEON = "hyper_neon"

        val ALL_VISUAL_STYLES = listOf(
            Triple(VISUAL_STYLE_MD3_EXPRESSIVE, "MD3 Expressive", "灵动大圆角 · 动态取色 · 悬浮药丸"),
            Triple(VISUAL_STYLE_LIQUID_GLASS, "液态玻璃", "半透晶雾渐变 · 高光微边框"),
            Triple(VISUAL_STYLE_CLASSIC_CLEAN, "经典简洁", "克制圆角 · 传统贴底导航栏"),
            Triple(VISUAL_STYLE_HYPER_NEON, "极客霓虹", "OLED 深邃暗底 · 锐利霓虹描边")
        )

        val ALL_TTS_AUDIO_MODES = listOf(
            TTS_AUDIO_DUCK to "压低音量",
            TTS_AUDIO_PAUSE to "暂停媒体",
            TTS_AUDIO_MIX to "混音播报"
        )

        val ALL_ANIMATION_CURVES = listOf(
            ANIM_CURVE_NONLINEAR_SPRING to "非线性弹簧",
            ANIM_CURVE_NONLINEAR_SMOOTH to "非线性缓出",
            ANIM_CURVE_LINEAR to "线性匀速"
        )

        const val ICON_APP = "app_icon"
        const val ICON_NOTIF = "notif"
        const val ICON_SHIELD = "shield"
        const val ICON_PALETTE = "palette"
        const val ICON_TUNE = "tune"
        const val ICON_CUSTOM_IMAGE = "custom_image"
        const val ICON_NONE = "none"

        const val ACQUIRE_UNIFIED_BANNER = "unified_banner"
        const val ACQUIRE_DIRECT_LISTENER = "direct_listener"
        const val ACQUIRE_MANUAL_PIN_ONLY = "manual_pin_only"

        val ALL_ACQUIRE_MODES = listOf(
            ACQUIRE_UNIFIED_BANNER to "复用横幅链路",
            ACQUIRE_DIRECT_LISTENER to "独立监听获取",
            ACQUIRE_MANUAL_PIN_ONLY to "仅手动/锁定"
        )

        const val DELIVERY_DIRECT_NOTIFY = "direct_notify"
        const val DELIVERY_FOREGROUND_SERVICE = "foreground_service"
        const val DELIVERY_MEDIA_STYLE = "media_style"

        val ALL_IMPORTANCE_LEVELS = listOf(
            NotificationManager.IMPORTANCE_HIGH to "仅重要/横幅",
            NotificationManager.IMPORTANCE_DEFAULT to "过滤静默（推荐）",
            NotificationManager.IMPORTANCE_LOW to "全部（含静默）"
        )

        fun importanceFilterDesc(level: Int): String = when {
            level >= NotificationManager.IMPORTANCE_HIGH ->
                "仅系统渠道为「紧急/重要（横幅）」的通知和来电会弹出横幅与胶囊，其余普通及静默通知仅留在列表。"
            level <= NotificationManager.IMPORTANCE_LOW ->
                "所有渠道的通知（含静默通知）均允许触发；来电始终最高优先级直通。"
            else ->
                "自动过滤系统「静默/低重要性」渠道通知，保留普通、重要横幅与来电通知（白名单应用不受限）。"
        }

        val ALL_DELIVERY_MODES = listOf(
            DELIVERY_DIRECT_NOTIFY to "直接推送（推荐）",
            DELIVERY_FOREGROUND_SERVICE to "前台服务替换",
            DELIVERY_MEDIA_STYLE to "仿媒体强推"
        )

        fun acquireModeLabel(mode: String): String =
            ALL_ACQUIRE_MODES.firstOrNull { it.first == mode }?.second ?: "复用横幅链路"

        fun acquireModeDesc(mode: String): String = when (mode) {
            ACQUIRE_DIRECT_LISTENER ->
                "直接从系统通知监听独立抓取新通知，不受横幅防重与冷却间隔限制，仅按白名单与常驻开关过滤。"
            ACQUIRE_MANUAL_PIN_ONLY ->
                "关闭自动抓取后台新通知，仅在你手动启动自定义胶囊或在下方通知列表点击锁定时展示。"
            else ->
                "与顶层横幅共用同一套监听、白名单、防重与频率过滤链路，收到新通知即同步触发胶囊。"
        }

        fun deliveryModeLabel(mode: String): String =
            ALL_DELIVERY_MODES.firstOrNull { it.first == mode }?.second ?: "直接推送（推荐）"

        fun deliveryModeDesc(mode: String): String = when (mode) {
            DELIVERY_FOREGROUND_SERVICE ->
                "通过前台保活服务原地替换手动胶囊的文案与图标（若后台启动被系统拦截，自动回退直接推送）。"
            DELIVERY_MEDIA_STYLE ->
                "使用仿媒体播放器渠道（IMPORTANCE_MAX + 空 MediaSession），适用于对普通服务渠道强校验的系统版本。"
            else ->
                "直接通过 NotificationManager 弹出并定时销毁（magic_capsule_live_channel），彻底避开后台启动限制。"
        }

        val MANUAL_ICON_PRESETS = listOf(
            ICON_APP to "胶囊图标",
            ICON_NOTIF to "铃铛",
            ICON_SHIELD to "护盾",
            ICON_PALETTE to "调色板",
            ICON_TUNE to "设置",
            ICON_CUSTOM_IMAGE to "相册自选",
            ICON_NONE to "不显示"
        )

        val ALL_TEMPLATES = listOf(
            TEMPLATE_IMAGE_IMAGE to "双图（原生音乐）",
            TEMPLATE_IMAGE_TEXT to "图文",
            TEMPLATE_IMAGE_TEXT_TEXT to "双文案轮播",
            TEMPLATE_IMAGE_TIMER to "图标+计时",
            TEMPLATE_IMAGE_TEXT_TIMER to "图文+计时"
        )

        val ALL_LAYOUT_STYLES = listOf(
            LAYOUT_COMPACT_ROW to "紧凑单行（推荐）",
            LAYOUT_STANDARD to "上下双按钮",
            LAYOUT_HERO to "居中大字",
            LAYOUT_MINIMAL to "极简纯信息"
        )

        val STYLE_PRESETS = listOf(
            CardStylePreset("forest", "森林翡翠", "#FF0D1F18", "#FFECFDF5", "#FF6EE7B7", "#FF065F46", "#FF34D399"),
            CardStylePreset("dark", "暗夜极黑", "#FF1C1C1E", "#FFFFFFFF", "#FFB8B8C0", "#FF2C2C30", "#FF60A5FA"),
            CardStylePreset("light", "极简纯白", "#FFFFFFFF", "#FF111111", "#FF555555", "#FFE8EAED", "#FF1A73E8"),
            CardStylePreset("ocean", "深海蓝调", "#FF0F172A", "#FFF8FAFC", "#FF94A3B8", "#FF1E3A8A", "#FF38BDF8"),
            CardStylePreset("cyber", "霓虹紫夜", "#FF181024", "#FFFDF4FF", "#FFD8B4FE", "#FF4C1D95", "#FFE879F9")
        )

        val QUICK_SWATCHES = listOf(
            "#FF0D1F18", "#FF065F46", "#FF34D399", "#FF6EE7B7",
            "#FF1C1C1E", "#FF000000", "#FFFFFFFF", "#FFF2F4F7",
            "#FF0F172A", "#FF181024", "#FF60A5FA", "#FFFBBF24", "#FFFF6B6B"
        )

        fun parseColorSafe(hex: String, fallback: Int): Int {
            val cleaned = hex.trim().let { if (it.startsWith("#")) it else "#$it" }
            return runCatching { Color.parseColor(cleaned) }.getOrDefault(fallback)
        }

        fun toArgbHex(colorInt: Int): String = String.format("#%08X", colorInt)

        fun applyGrayscaleAndAlpha(colorInt: Int, grayscalePercent: Int, alphaPercent: Int): Int {
            val gFactor = grayscalePercent.coerceIn(0, 100) / 100f
            val aFactor = alphaPercent.coerceIn(0, 100) / 100f
            val r = Color.red(colorInt)
            val g = Color.green(colorInt)
            val b = Color.blue(colorInt)
            val baseAlpha = Color.alpha(colorInt)

            val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val outR = (r + (luma - r) * gFactor).roundToInt().coerceIn(0, 255)
            val outG = (g + (luma - g) * gFactor).roundToInt().coerceIn(0, 255)
            val outB = (b + (luma - b) * gFactor).roundToInt().coerceIn(0, 255)
            val outA = (baseAlpha * aFactor).roundToInt().coerceIn(0, 255)
            return Color.argb(outA, outR, outG, outB)
        }
    }
}
