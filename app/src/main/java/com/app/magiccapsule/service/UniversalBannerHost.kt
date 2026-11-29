package com.app.magiccapsule.service

import android.app.ActivityOptions
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.transition.ChangeBounds
import android.transition.TransitionManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.app.magiccapsule.R
import com.app.magiccapsule.crash.AppLogger
import com.app.magiccapsule.model.CapsuleConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot

/**
 * 全品牌通用悬浮横幅 / 迷你悬浮胶囊宿主（TYPE_APPLICATION_OVERLAY）：
 * - 只需授予 SYSTEM_ALERT_WINDOW（系统悬浮窗权限或 ADB appops 授权），无需依赖无障碍服务，
 *   彻底解决小米/HyperOS/OPPO/vivo/三星等非荣耀机型在应用外无法弹出横幅的问题
 * - 复刻荣耀灵动胶囊交互逻辑：媒体播放/录音/设备监控常驻时自动展开卡片，超时后自动收起为顶部迷你悬浮胶囊，
 *   点击迷你胶囊随时重新展开，左右滑动即可关闭
 * - 内置与胶囊一致的同步媒体进度条 + 等宽读秒 + 按媒体类型与能力位自适应播控按钮
 */
object UniversalBannerHost {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val _lastStatus = MutableStateFlow("通用悬浮横幅待命中")
    val lastStatus: StateFlow<String> = _lastStatus.asStateFlow()

    private val _lastAddViewError = MutableStateFlow("")
    val lastAddViewError: StateFlow<String> = _lastAddViewError.asStateFlow()

    data class OverlayPermissionDiagnostic(
        val settingsCanDraw: Boolean,
        val appOpsMode: Int,
        val appOpsLabel: String,
        val miuiBgPopupAllowed: Boolean?,
        val liveAddViewOk: Boolean,
        val liveAddViewError: String,
        val romFixHint: String
    ) {
        val isActuallyUsable: Boolean
            get() = liveAddViewOk && (settingsCanDraw || appOpsMode == AppOpsManager.MODE_ALLOWED)
    }

    private data class BannerState(
        val appName: String,
        val packageName: String,
        val title: String,
        val text: String,
        val contentIntent: PendingIntent?,
        val iconBitmap: Bitmap?,
        val actions: List<BannerAction>,
        val config: CapsuleConfig,
        val notificationKey: String?,
        val isPersistent: Boolean,
        val collapsibleToPill: Boolean,
        val isMedia: Boolean,
        val mediaDurationMs: Long,
        val mediaPositionMs: Long,
        val mediaPlaying: Boolean,
        val mediaContentType: MediaContentType,
        val mediaSupportsSeek: Boolean,
        val liveLyricLine: String = ""
    )

    private var hostAppContext: Context? = null
    private var currentView: View? = null
    private var currentKey: String? = null
    private var currentTrackToken: String = ""
    private var currentState: BannerState? = null
    private var isCollapsedPill: Boolean = false
    private var isDotMode: Boolean = false
    private var edgeDockSide: Int = 0 // -1=左边缘停靠, 0=悬浮圆点, +1=右边缘停靠
    private var lastDotY: Int = -1
    private var currentDotIconView: ImageView? = null
    private var currentDurationMs: Long = 4500L
    // 记忆当前媒体会话的收起偏好：防止被「系统管家/哔哩哔哩」等普通临时通知顶替后，下一秒媒体刷新自动弹出大卡片
    @Volatile private var mediaCollapsedPackage: String? = null
    @Volatile private var mediaPreferCollapsedPill: Boolean = false
    @Volatile private var mediaPreferDotMode: Boolean = false
    @Volatile private var mediaPreferEdgeDockSide: Int = 0
    // 双源独立媒体槽：分别记录最近活跃的音乐源与视频源，支持同屏双控与 0ms 切换
    @Volatile private var cachedMusicMediaState: BannerState? = null
    @Volatile private var cachedVideoMediaState: BannerState? = null
    // 用户手动切换焦点锁：点击「切至音乐/切至视频」后锁定 18 秒，屏蔽另一路媒体的后台高频刷新反抢，杜绝反复横跳
    @Volatile private var userPinnedMediaPackage: String? = null
    @Volatile private var userPinnedMediaUntilElapsedMs: Long = 0L
    private const val USER_PIN_MEDIA_LOCK_MS = 18_000L
    @Volatile private var lastObservedFgPkg: String? = null
    private const val FG_WATCH_INTERVAL_MS = 1200L
    // 拖拽性能隔离：拖拽期间冻结歌词过渡/进度条动画，提升为硬件图层并节流 WindowManager 同步
    @Volatile private var isUserDraggingOverlay: Boolean = false
    @Volatile private var pendingLyricDuringDrag: Pair<String, String>? = null
    private var pillDragLockedTextWidthPx: Int = 0
    private var pillDragSavedMaxWidthPx: Int = Int.MAX_VALUE
    private const val DRAG_IPC_THROTTLE_MS = 10L
    private const val PILL_LONG_PRESS_LOCK_MS = 550L
    private const val PILL_DOUBLE_TAP_WINDOW_MS = 250L
    private const val NOTIFY_ID_PILL_LOCK = 10089
    private const val CHANNEL_ID_PILL_LOCK = "magic_capsule_pill_lock_channel"
    private var quickMenuView: View? = null
    private val quickMenuAutoDismissRunnable = Runnable { dismissQuickMenu() }

    private var currentIconView: ImageView? = null
    private var currentTitleView: TextView? = null
    private var currentDetailView: TextView? = null
    private var currentPlayPauseBtn: TextView? = null
    private var currentLyricBtn: TextView? = null
    private var currentProgressBar: ProgressBar? = null
    private var seekBarResetAnimator: android.animation.Animator? = null
    private var currentTimeText: TextView? = null
    private var currentPillIconView: ImageView? = null
    private var currentPillText: TextView? = null
    private var mediaDurMs: Long = 0L
    private var mediaPosMs: Long = 0L
    private var mediaAnchorElapsedMs: Long = 0L
    private var mediaPlaying: Boolean = false
    private var mediaSpeed: Float = 1f

    // 媒体播放期间的「设备状态中断/插播断点服务」：保存被中断的媒体横幅快照，状态展示完毕后从精确断点恢复歌词、读秒与进度条
    private data class InterruptedMediaCheckpoint(
        val state: BannerState,
        val wasCollapsedPill: Boolean,
        val wasDotMode: Boolean = false,
        val wasEdgeDockSide: Int = 0,
        val savedAtElapsedMs: Long
    )
    @Volatile
    private var interruptedMediaCheckpoint: InterruptedMediaCheckpoint? = null
    @Volatile
    private var isSysInterruptActive: Boolean = false

    fun isMediaBannerActive(): Boolean {
        val st = currentState
        return (currentView != null && st?.isMedia == true) || interruptedMediaCheckpoint != null
    }

    private fun finishCurrentBannerOrResumeInterrupt() {
        val ctx = hostAppContext
        if (isSysInterruptActive && interruptedMediaCheckpoint != null && ctx != null) {
            resumeInterruptedMediaFromCheckpoint(ctx)
            return
        }
        isSysInterruptActive = false
        val st = currentState
        if (st != null && ctx != null && st.collapsibleToPill && !isCollapsedPill) {
            renderCollapsedPill(ctx, st)
        } else {
            removeViewImmediate()
        }
    }

    private val autoCollapseOrDismissRunnable = Runnable {
        finishCurrentBannerOrResumeInterrupt()
    }

    /**
     * 双源前台应用感知切换器：
     * - 仅在音乐源与视频源同时存在且亮屏时运行（单源或息屏自动停机，零额外耗电）
     * - 前台切到视频应用 -> 自动切回视频源；前台切到音乐应用或桌面/聊天等非视频应用 -> 自动切回音乐源
     * - 保持原有迷你胶囊/小圆点/展开态不变，绝不强行弹开大卡片，且尊重用户在同一前台下的手动切换
     */
    private val foregroundSwitchWatcher: Runnable = object : Runnable {
        override fun run() {
            val ctx = hostAppContext ?: return
            val cur = currentState
            val musicSt = cachedMusicMediaState
            val videoSt = cachedVideoMediaState
            if (currentView == null || cur == null || !cur.isMedia || musicSt == null || videoSt == null) {
                return
            }
            if (!cur.config.autoSwitchDualMediaByForeground) {
                mainHandler.postDelayed(this, 3000L)
                return
            }
            val isScreenOn = runCatching {
                ctx.getSystemService(PowerManager::class.java)?.isInteractive != false
            }.getOrDefault(true)
            if (!isScreenOn) {
                mainHandler.postDelayed(this, 4000L)
                return
            }
            if (!isUserDraggingOverlay && ForegroundAppDetector.hasUsageStatsPermission(ctx)) {
                val fgPkg = ForegroundAppDetector.queryForegroundPackage(ctx)
                if (!fgPkg.isNullOrBlank() && fgPkg != lastObservedFgPkg) {
                    lastObservedFgPkg = fgPkg
                    val isFgVideo = fgPkg == videoSt.packageName ||
                        MediaRecorderInterceptor.detectMediaContentType(fgPkg, "", isRecorder = false) == MediaContentType.VIDEO
                    val desiredState = if (isFgVideo) videoSt else musicSt
                    if (cur.packageName != desiredState.packageName) {
                        // 前台应用发生变化时，按规则自动切换主源并解除旧的手动锁
                        userPinnedMediaPackage = desiredState.packageName
                        userPinnedMediaUntilElapsedMs = SystemClock.elapsedRealtime() + 6_000L
                        currentState = desiredState
                        currentKey = desiredState.notificationKey
                        syncMediaAnchor(
                            desiredState.mediaPositionMs,
                            desiredState.mediaDurationMs,
                            desiredState.mediaPlaying,
                            1f
                        )
                        when {
                            isDotMode -> renderFloatingDot(ctx, desiredState, dockSide = edgeDockSide)
                            isCollapsedPill -> renderCollapsedPill(ctx, desiredState)
                            else -> renderExpandedBanner(ctx, desiredState)
                        }
                        if (desiredState.mediaContentType == MediaContentType.MUSIC) {
                            LrcCapsuleLyricEngine.resyncTimeline()
                            BannerLrcLyricEngine.resyncTimeline()
                        }
                        AppLogger.d("Banner", "前台应用感知切换双源 fg=$fgPkg -> ${desiredState.mediaContentType}(${desiredState.appName})")
                    }
                }
            }
            mainHandler.postDelayed(this, FG_WATCH_INTERVAL_MS)
        }
    }

    private fun ensureForegroundSwitchWatcher() {
        mainHandler.removeCallbacks(foregroundSwitchWatcher)
        if (currentView != null && cachedMusicMediaState != null && cachedVideoMediaState != null) {
            mainHandler.postDelayed(foregroundSwitchWatcher, FG_WATCH_INTERVAL_MS)
        }
    }

    /**
     * 设备监控状态/变化事件复用通用悬浮横幅时的中断服务入口：
     * - 若当前正在展示媒体横幅或迷你胶囊，自动保存断点并暂停横幅读秒/进度条动画
     * - 弹出设备监控状态横幅并保持 holdDurationMs
     * - 展示到期（或用户提前滑走）后，自动从实时断点无缝恢复媒体横幅并同步最新歌词、读秒与进度条
     */
    fun showInterruptBanner(
        context: Context,
        appName: String,
        title: String,
        text: String,
        iconBitmap: Bitmap?,
        config: CapsuleConfig,
        holdDurationMs: Long = 4500L,
        collapsibleToPill: Boolean = false
    ): Boolean {
        val appCtx = context.applicationContext
        if (!canDrawOverlay(appCtx)) return false
        val clampedHoldMs = holdDurationMs.coerceIn(2000L, 12_000L)
        mainHandler.post {
            hostAppContext = appCtx
            // 若当前正在展示媒体横幅/迷你胶囊且尚未处于中断态，保存断点快照
            val cur = currentState
            if (!isSysInterruptActive && currentView != null && cur != null && cur.isMedia) {
                interruptedMediaCheckpoint = InterruptedMediaCheckpoint(
                    state = cur,
                    wasCollapsedPill = isCollapsedPill,
                    wasDotMode = isDotMode,
                    wasEdgeDockSide = edgeDockSide,
                    savedAtElapsedMs = SystemClock.elapsedRealtime()
                )
                mainHandler.removeCallbacks(mediaTicker)
                seekBarResetAnimator?.cancel()
                seekBarResetAnimator = null
                AppLogger.i("Banner", "媒体横幅已挂起保存断点，插播设备状态(${clampedHoldMs}ms)：$title")
            }
            val hasCheckpoint = interruptedMediaCheckpoint != null
            isSysInterruptActive = hasCheckpoint
            val interruptState = BannerState(
                appName = appName,
                packageName = appCtx.packageName,
                title = title,
                text = text,
                contentIntent = null,
                iconBitmap = iconBitmap ?: NotificationIconStore.resolveManualIconBitmap(appCtx, config),
                actions = emptyList(),
                config = config,
                notificationKey = "sys_status_snapshot",
                isPersistent = false,
                collapsibleToPill = if (hasCheckpoint) false else collapsibleToPill,
                isMedia = false,
                mediaDurationMs = 0L,
                mediaPositionMs = 0L,
                mediaPlaying = false,
                mediaContentType = MediaContentType.MUSIC,
                mediaSupportsSeek = false,
                liveLyricLine = ""
            )
            currentState = interruptState
            currentKey = "sys_status_snapshot"
            renderExpandedBanner(appCtx, interruptState, overrideDurationMs = clampedHoldMs)
        }
        return true
    }

    /**
     * 设备监控状态展示完毕后，从实时断点恢复被中断的媒体横幅：
     * 1. 合并最新 MediaProgressSyncEngine 毫秒级进度快照（零漂移）
     * 2. 合并最新 LrcCapsuleLyricEngine 实时歌词流与 NotificationIconStore 载荷（兼容插播期间切歌）
     * 3. 恢复原展开/收起形态，并立即重建 60fps 进度条动画、秒级读秒与 LRC 时间轴对齐
     */
    private fun resumeInterruptedMediaFromCheckpoint(ctx: Context) {
        val cp = interruptedMediaCheckpoint ?: run {
            isSysInterruptActive = false
            removeViewImmediate()
            return
        }
        interruptedMediaCheckpoint = null
        isSysInterruptActive = false

        val saved = cp.state
        val latestPayload = saved.notificationKey?.let { NotificationIconStore.getPayload(it) }
            ?: NotificationIconStore.currentActivePayload?.takeIf { it.isMedia && it.packageName == saved.packageName }
        val snap = MediaProgressSyncEngine.currentSnapshot()
        val livePosMs = if (snap.durationMs > 0L) snap.positionMs else (latestPayload?.mediaPositionMs ?: saved.mediaPositionMs)
        val liveDurMs = if (snap.durationMs > 0L) snap.durationMs else (latestPayload?.mediaDurationMs ?: saved.mediaDurationMs)
        val livePlaying = if (snap.durationMs > 0L) snap.isActivelyPlaying else (latestPayload?.mediaPlaying ?: saved.mediaPlaying)
        val liveSpeed = if (snap.playbackSpeed > 0f) snap.playbackSpeed else 1f

        val lrcEvent = LrcCapsuleLyricEngine.liveLyric.value
        val freshLyric = when {
            lrcEvent.line.isNotBlank() && (lrcEvent.notifKey == saved.notificationKey || lrcEvent.notifKey == latestPayload?.key) ->
                LrcCapsuleLyricEngine.formatLyricForDisplay(lrcEvent.line, maxCharsPerLine = 30, maxLines = 3)
            !latestPayload?.liveLyricLine.isNullOrBlank() ->
                LrcCapsuleLyricEngine.formatLyricForDisplay(latestPayload!!.liveLyricLine, maxCharsPerLine = 30, maxLines = 3)
            else -> saved.liveLyricLine
        }

        val resumedState = saved.copy(
            title = latestPayload?.title?.ifBlank { saved.title } ?: saved.title,
            text = freshLyric.ifBlank { latestPayload?.text?.ifBlank { saved.text } ?: saved.text },
            iconBitmap = latestPayload?.iconBitmap ?: saved.iconBitmap,
            mediaDurationMs = liveDurMs,
            mediaPositionMs = livePosMs,
            mediaPlaying = livePlaying,
            liveLyricLine = freshLyric
        )
        currentState = resumedState
        currentKey = resumedState.notificationKey

        if (cp.wasDotMode) {
            renderFloatingDot(ctx, resumedState, dockSide = cp.wasEdgeDockSide)
            syncMediaAnchor(livePosMs, liveDurMs, livePlaying, liveSpeed)
        } else if (cp.wasCollapsedPill) {
            renderCollapsedPill(ctx, resumedState)
            syncMediaAnchor(livePosMs, liveDurMs, livePlaying, liveSpeed)
        } else {
            renderExpandedBanner(ctx, resumedState)
            syncMediaAnchor(livePosMs, liveDurMs, livePlaying, liveSpeed)
            if (liveDurMs > 0L) {
                seekBarResetAnimator = NativeMediaSeekBarObserver.startSmoothLinearProgress(
                    currentProgressBar,
                    livePosMs,
                    liveDurMs,
                    livePlaying,
                    liveSpeed,
                    seekBarResetAnimator
                )
                currentTimeText?.text = "${NativeMediaSeekBarObserver.formatElapsedTime(livePosMs)} / ${NativeMediaSeekBarObserver.formatElapsedTime(liveDurMs)}"
            }
        }
        // 触发歌词引擎按最新进度立即重新对齐时间轴
        LrcCapsuleLyricEngine.resyncTimeline()
        AppLogger.i("Banner", "设备状态插播结束，已从断点恢复媒体横幅 title=${resumedState.title} pos=${livePosMs}ms/${liveDurMs}ms playing=$livePlaying pill=${cp.wasCollapsedPill}")
    }

    private val mediaTicker: Runnable = object : Runnable {
        override fun run() {
            if (isUserDraggingOverlay) {
                mainHandler.postDelayed(this, 120L)
                return
            }
            if (currentView == null || isCollapsedPill || isDotMode || !mediaPlaying || mediaSpeed <= 0f || mediaDurMs <= 0L) return
            val isScreenOn = runCatching {
                hostAppContext?.getSystemService(PowerManager::class.java)?.isInteractive != false
            }.getOrDefault(true)
            if (!isScreenOn) {
                mainHandler.postDelayed(this, 5000L)
                return
            }
            val elapsed = (SystemClock.elapsedRealtime() - mediaAnchorElapsedMs).coerceAtLeast(0L)
            val livePos = (mediaPosMs + (elapsed * mediaSpeed).toLong()).coerceIn(0L, mediaDurMs)
            // 进度条已由 60fps LinearInterpolator 动画连续推进，此处仅刷新秒级时间文案
            if (seekBarResetAnimator?.isRunning != true) {
                val permille = ((livePos * 1000L) / mediaDurMs).toInt().coerceIn(0, 1000)
                currentProgressBar?.progress = permille
            }
            currentTimeText?.text = "${NativeMediaSeekBarObserver.formatElapsedTime(livePos)} / ${NativeMediaSeekBarObserver.formatElapsedTime(mediaDurMs)}"
            mainHandler.postDelayed(this, 1000L)
        }
    }

    /**
     * 增强版悬浮窗权限检查：
     * 兼容部分 Android 12–15 机型刚在系统设置授权后 Settings.canDrawOverlays() 缓存延迟返回 false 的问题，
     * 同时结合 AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW 实测状态（不依赖 Shizuku）。
     */
    fun canDrawOverlay(context: Context): Boolean {
        val settingsOk = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
        if (settingsOk) return true
        val appOpsOk = runCatching {
            val aom = context.getSystemService(AppOpsManager::class.java) ?: return@runCatching false
            val mode = aom.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                Process.myUid(),
                context.packageName
            )
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
        return appOpsOk
    }

    /**
     * 实际悬浮窗权限深度探针（无 Shizuku 实测）：
     * 1. 读取 Settings.canDrawOverlays
     * 2. 读取 AppOpsManager OPSTR_SYSTEM_ALERT_WINDOW 真实模式
     * 3. 小米/红米机型额外探测 MIUI/HyperOS「后台弹出界面」(op=10021)
     * 4. 在主线程真实挂载并立即销毁 1x1 透明不可触摸 TYPE_APPLICATION_OVERLAY 探针窗口，
     *    捕获 ROM 静默拦截或 BadTokenException / SecurityException。
     */
    fun probeOverlayPermission(context: Context, runLiveWindowProbe: Boolean = true): OverlayPermissionDiagnostic {
        val appCtx = context.applicationContext
        val settingsOk = runCatching { Settings.canDrawOverlays(appCtx) }.getOrDefault(false)
        val appOpsMode = runCatching {
            val aom = appCtx.getSystemService(AppOpsManager::class.java)
            aom?.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                Process.myUid(),
                appCtx.packageName
            ) ?: -1
        }.getOrDefault(-1)
        val appOpsLabel = when (appOpsMode) {
            AppOpsManager.MODE_ALLOWED -> "MODE_ALLOWED (已允许)"
            AppOpsManager.MODE_IGNORED -> "MODE_IGNORED (已忽略/静默拒绝)"
            AppOpsManager.MODE_ERRORED -> "MODE_ERRORED (已拒绝)"
            AppOpsManager.MODE_DEFAULT -> "MODE_DEFAULT (默认未授权)"
            else -> "UNKNOWN($appOpsMode)"
        }

        // 小米/HyperOS 额外检测「后台弹出界面」权限 (OP_BACKGROUND_START_ACTIVITY = 10021)
        val brandLower = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
        val miuiBgPopupAllowed: Boolean? = if (
            brandLower.contains("xiaomi") || brandLower.contains("redmi") || brandLower.contains("poco")
        ) {
            runCatching {
                val aom = appCtx.getSystemService(AppOpsManager::class.java) ?: return@runCatching null
                val m = AppOpsManager::class.java.getMethod(
                    "checkOpNoThrow",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    String::class.java
                )
                val res = m.invoke(aom, 10021, Process.myUid(), appCtx.packageName) as? Int
                res == AppOpsManager.MODE_ALLOWED
            }.getOrNull()
        } else null

        var liveOk = false
        var liveErr = ""
        if (runLiveWindowProbe) {
            val probeAction = {
                val wm = appCtx.getSystemService(WindowManager::class.java)
                if (wm == null) {
                    liveOk = false
                    liveErr = "WindowManager 服务不可用"
                } else {
                    val probeView = View(appCtx).apply { alpha = 0f }
                    val lp = WindowManager.LayoutParams(
                        1,
                        1,
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                        PixelFormat.TRANSLUCENT
                    ).apply {
                        gravity = Gravity.TOP or Gravity.START
                        x = 0
                        y = 0
                    }
                    try {
                        wm.addView(probeView, lp)
                        liveOk = true
                        runCatching { wm.removeViewImmediate(probeView) }
                    } catch (t: Throwable) {
                        liveOk = false
                        liveErr = "${t.javaClass.simpleName}: ${t.message ?: "无详细信息"}"
                        AppLogger.e("Banner", "实际悬浮窗探针 addView 失败(无Shizuku场景)", t)
                        runCatching { if (probeView.isAttachedToWindow) wm.removeViewImmediate(probeView) }
                    }
                }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                probeAction()
            } else {
                val latch = CountDownLatch(1)
                mainHandler.post {
                    try {
                        probeAction()
                    } finally {
                        latch.countDown()
                    }
                }
                if (!latch.await(1500L, TimeUnit.MILLISECONDS)) {
                    liveOk = false
                    liveErr = "主线程悬浮窗探针超时 (1500ms)"
                }
            }
        } else {
            liveOk = settingsOk || appOpsMode == AppOpsManager.MODE_ALLOWED
        }

        val romHint = when {
            brandLower.contains("xiaomi") || brandLower.contains("redmi") || brandLower.contains("poco") ->
                "小米/HyperOS 请在「应用信息 -> 权限管理」同时开启「显示悬浮窗」与「后台弹出界面」，并允许自启动。"
            brandLower.contains("vivo") || brandLower.contains("iqoo") ->
                "vivo/OriginOS 请在「应用信息 -> 权限」同时开启「悬浮窗」与「后台弹出界面」，并在电池中设为允许高耗电。"
            brandLower.contains("oppo") || brandLower.contains("oneplus") || brandLower.contains("realme") ->
                "OPPO/一加/真我 请在「应用管理 -> 权限」开启「悬浮窗」，并在「耗电管理」中允许完全后台行为与自启动。"
            brandLower.contains("huawei") || brandLower.contains("honor") ->
                "华为/荣耀 请在「应用信息 -> 权限」开启「悬浮窗」，并在「应用启动管理」关闭自动管理、勾选允许后台活动。"
            else ->
                "请在系统「应用信息 -> 显示在其他应用上层 (SYSTEM_ALERT_WINDOW)」中开启悬浮窗权限，无需 Shizuku。"
        }

        return OverlayPermissionDiagnostic(
            settingsCanDraw = settingsOk,
            appOpsMode = appOpsMode,
            appOpsLabel = appOpsLabel,
            miuiBgPopupAllowed = miuiBgPopupAllowed,
            liveAddViewOk = liveOk,
            liveAddViewError = liveErr,
            romFixHint = romHint
        )
    }

    private fun cacheMediaStateByType(st: BannerState) {
        if (!st.isMedia) return
        when (st.mediaContentType) {
            MediaContentType.MUSIC -> cachedMusicMediaState = st
            MediaContentType.VIDEO -> cachedVideoMediaState = st
            else -> Unit
        }
        ensureForegroundSwitchWatcher()
    }

    private fun resolveSecondaryMediaState(primary: BannerState?): BannerState? {
        if (primary == null || !primary.isMedia) return null
        val other = when (primary.mediaContentType) {
            MediaContentType.MUSIC -> cachedVideoMediaState
            MediaContentType.VIDEO -> cachedMusicMediaState
            else -> null
        } ?: return null
        if (other.packageName == primary.packageName) return null
        return other
    }

    fun updateSecondaryMediaSource(
        context: Context,
        appName: String,
        packageName: String,
        title: String,
        text: String,
        contentIntent: PendingIntent?,
        iconBitmap: Bitmap?,
        actions: List<BannerAction>,
        config: CapsuleConfig,
        notificationKey: String?,
        mediaDurationMs: Long,
        mediaPositionMs: Long,
        mediaPlaying: Boolean,
        mediaContentType: MediaContentType,
        mediaSupportsSeek: Boolean
    ) {
        val secState = BannerState(
            appName = appName,
            packageName = packageName,
            title = title,
            text = text,
            contentIntent = contentIntent,
            iconBitmap = iconBitmap,
            actions = actions,
            config = config,
            notificationKey = notificationKey,
            isPersistent = false,
            collapsibleToPill = true,
            isMedia = true,
            mediaDurationMs = mediaDurationMs,
            mediaPositionMs = mediaPositionMs,
            mediaPlaying = mediaPlaying,
            mediaContentType = mediaContentType,
            mediaSupportsSeek = mediaSupportsSeek,
            liveLyricLine = ""
        )
        mainHandler.post {
            val prevSec = when (secState.mediaContentType) {
                MediaContentType.MUSIC -> cachedMusicMediaState
                MediaContentType.VIDEO -> cachedVideoMediaState
                else -> null
            }
            val safeSec = if (secState.mediaDurationMs <= 0L &&
                prevSec != null &&
                prevSec.packageName == secState.packageName &&
                prevSec.title.trim() == secState.title.trim() &&
                prevSec.mediaDurationMs > 0L
            ) {
                secState.copy(mediaDurationMs = prevSec.mediaDurationMs)
            } else {
                secState
            }
            cacheMediaStateByType(safeSec)
            // 若当前大卡片正处于展开态且此前尚未显示双源条，副源一就绪立即原地刷新展开卡片，0ms 弹出双源双控条！
            val cur = currentState
            val newlyAppeared = prevSec == null || prevSec.packageName != safeSec.packageName || prevSec.mediaPlaying != safeSec.mediaPlaying
            if (newlyAppeared && currentView != null && !isCollapsedPill && !isDotMode &&
                cur != null && cur.isMedia && cur.packageName != safeSec.packageName
            ) {
                hostAppContext?.let { renderExpandedBanner(it, cur) }
            }
        }
    }

    fun clearSecondaryMediaSource(keepType: MediaContentType) {
        mainHandler.post {
            when (keepType) {
                MediaContentType.MUSIC -> cachedVideoMediaState = null
                MediaContentType.VIDEO -> cachedMusicMediaState = null
                else -> Unit
            }
        }
    }

    fun showBanner(
        context: Context,
        appName: String,
        packageName: String,
        title: String,
        text: String,
        contentIntent: PendingIntent?,
        iconBitmap: Bitmap?,
        actions: List<BannerAction> = emptyList(),
        config: CapsuleConfig,
        notificationKey: String? = null,
        isPersistent: Boolean = false,
        collapsibleToPill: Boolean = false,
        isMedia: Boolean = false,
        mediaDurationMs: Long = 0L,
        mediaPositionMs: Long = 0L,
        mediaPlaying: Boolean = false,
        mediaContentType: MediaContentType = MediaContentType.MUSIC,
        mediaSupportsSeek: Boolean = false,
        liveLyricLine: String = ""
    ): Boolean {
        val appCtx = context.applicationContext
        if (!canDrawOverlay(appCtx)) {
            _lastStatus.value = "未授予悬浮窗权限 (SYSTEM_ALERT_WINDOW)"
            AppLogger.w("Banner", "通用悬浮横幅跳过：未授予 SYSTEM_ALERT_WINDOW 权限")
            return false
        }
        val state = BannerState(
            appName = appName,
            packageName = packageName,
            title = title,
            text = text,
            contentIntent = contentIntent,
            iconBitmap = iconBitmap ?: NotificationIconStore.resolveAppIconBitmap(appCtx, packageName),
            actions = actions,
            config = config,
            notificationKey = notificationKey,
            isPersistent = isPersistent,
            collapsibleToPill = collapsibleToPill,
            isMedia = isMedia,
            mediaDurationMs = mediaDurationMs,
            mediaPositionMs = mediaPositionMs,
            mediaPlaying = mediaPlaying,
            mediaContentType = mediaContentType,
            mediaSupportsSeek = mediaSupportsSeek,
            liveLyricLine = liveLyricLine
        )
        mainHandler.post {
            hostAppContext = appCtx
            val pinnedPkgNow = userPinnedMediaPackage
            if (state.isMedia && pinnedPkgNow != null) {
                val nowPin = SystemClock.elapsedRealtime()
                if (nowPin < userPinnedMediaUntilElapsedMs) {
                    if (state.packageName != pinnedPkgNow) {
                        // 用户已手动切至另一媒体源：静默更新当前源缓存槽，绝不反抢主卡片/迷你胶囊，彻底杜绝反复横跳
                        val prevSlot = when (state.mediaContentType) {
                            MediaContentType.MUSIC -> cachedMusicMediaState
                            MediaContentType.VIDEO -> cachedVideoMediaState
                            else -> null
                        }
                        val safeSlot = if (state.mediaDurationMs <= 0L &&
                            prevSlot != null &&
                            prevSlot.packageName == state.packageName &&
                            prevSlot.title.trim() == state.title.trim() &&
                            prevSlot.mediaDurationMs > 0L
                        ) state.copy(mediaDurationMs = prevSlot.mediaDurationMs) else state
                        cacheMediaStateByType(safeSlot)
                        val curPrimary = currentState
                        val secChanged = prevSlot == null ||
                            prevSlot.mediaPlaying != safeSlot.mediaPlaying ||
                            prevSlot.title != safeSlot.title
                        if (secChanged && currentView != null && !isCollapsedPill && !isDotMode &&
                            curPrimary != null && curPrimary.isMedia && curPrimary.packageName == pinnedPkgNow
                        ) {
                            renderExpandedBanner(appCtx, curPrimary)
                        }
                        return@post
                    }
                } else {
                    userPinnedMediaPackage = null
                    userPinnedMediaUntilElapsedMs = 0L
                }
            }
            if (isSysInterruptActive && state.isMedia) {
                // 设备监控状态插播展示期间，静默更新媒体断点快照（兼容插播中切歌/换封面），不打断当前状态展示
                val oldCp = interruptedMediaCheckpoint
                interruptedMediaCheckpoint = InterruptedMediaCheckpoint(
                    state = state,
                    wasCollapsedPill = oldCp?.wasCollapsedPill ?: false,
                    wasDotMode = oldCp?.wasDotMode ?: false,
                    wasEdgeDockSide = oldCp?.wasEdgeDockSide ?: 0,
                    savedAtElapsedMs = SystemClock.elapsedRealtime()
                )
                return@post
            }
            if (!state.isMedia && state.notificationKey != "sys_status_snapshot") {
                isSysInterruptActive = false
            }
            val prev = currentState
            val sameAppOrKey = currentView != null && prev != null && (
                (!notificationKey.isNullOrBlank() && currentKey == notificationKey) ||
                    (prev.packageName == state.packageName && (prev.isMedia || state.isMedia))
            )
            // 1. 保留已有的可收起属性，防止同一媒体的普通通知刷新携带 collapsibleToPill=false 打破收起态
            // 2. 总时长兜底：如果当前曲目/视频标题未变且新回调 duration <= 0，保留上一次的有效总时长，绝不归零覆盖
            val preservedDurMs = if (state.isMedia && state.mediaDurationMs <= 0L) {
                val cachedSame = when (state.mediaContentType) {
                    MediaContentType.MUSIC -> cachedMusicMediaState
                    MediaContentType.VIDEO -> cachedVideoMediaState
                    else -> null
                }
                when {
                    prev != null && prev.isMedia && prev.packageName == state.packageName &&
                        prev.title.trim() == state.title.trim() && prev.mediaDurationMs > 0L -> prev.mediaDurationMs
                    cachedSame != null && cachedSame.packageName == state.packageName &&
                        cachedSame.title.trim() == state.title.trim() && cachedSame.mediaDurationMs > 0L -> cachedSame.mediaDurationMs
                    else -> 0L
                }
            } else {
                state.mediaDurationMs
            }
            val effectiveState = state.copy(
                collapsibleToPill = if (sameAppOrKey && prev != null && prev.collapsibleToPill) true else state.collapsibleToPill,
                mediaDurationMs = preservedDurMs
            )
            currentState = effectiveState
            currentKey = notificationKey
            cacheMediaStateByType(effectiveState)
            val stayCollapsedForMedia = currentView != null && (sameAppOrKey || (prev?.isMedia == true && effectiveState.isMedia))
            if (stayCollapsedForMedia && isDotMode) {
                // 已上滑收起为小圆点或停靠屏幕边缘时，跨视频/音乐源切换也仅静默同步锚点与图标，绝不自动展开
                syncMediaAnchor(effectiveState.mediaPositionMs, effectiveState.mediaDurationMs, effectiveState.mediaPlaying, 1f)
                if (effectiveState.iconBitmap != null && !effectiveState.iconBitmap.isRecycled) {
                    currentDotIconView?.setImageBitmap(effectiveState.iconBitmap)
                }
                return@post
            }
            if (stayCollapsedForMedia && isCollapsedPill) {
                // 已收起为迷你胶囊时，无论视频结束切回音乐、音乐切视频或双源同播，一律原地更新且同步窗口宽度，绝不自动展开打扰
                syncMediaAnchor(effectiveState.mediaPositionMs, effectiveState.mediaDurationMs, effectiveState.mediaPlaying, 1f)
                if (effectiveState.iconBitmap != null && !effectiveState.iconBitmap.isRecycled) {
                    currentPillIconView?.setImageBitmap(effectiveState.iconBitmap)
                }
                val newPillTitle = buildPillTitle(effectiveState)
                if (currentPillText?.text?.toString() != newPillTitle) {
                    currentPillText?.text = newPillTitle
                    if (!isUserDraggingOverlay) {
                        currentPillText?.requestLayout()
                        val rootGroup = currentView
                        rootGroup?.requestLayout()
                        Choreographer.getInstance().postFrameCallback {
                            val wm = hostAppContext?.getSystemService(WindowManager::class.java)
                            val lpNow = rootGroup?.layoutParams
                            if (wm != null && lpNow != null && rootGroup.isAttachedToWindow && !isUserDraggingOverlay) {
                                runCatching { wm.updateViewLayout(rootGroup, lpNow) }
                            }
                        }
                    }
                }
                return@post
            }
            val canUpdateInPlace = sameAppOrKey && !isCollapsedPill && prev != null &&
                prev.isMedia == state.isMedia &&
                prev.mediaContentType == state.mediaContentType &&
                prev.mediaSupportsSeek == state.mediaSupportsSeek &&
                (prev.mediaDurationMs > 0L) == (state.mediaDurationMs > 0L)
            if (canUpdateInPlace) {
                // 同一媒体/通知已处于展开态：原地更新零窗口重建；导航高频刷新直接静音赋值杜绝闪回
                if (state.iconBitmap != null && !state.iconBitmap.isRecycled) {
                    currentIconView?.setImageBitmap(state.iconBitmap)
                }
                val newTitle = if (state.title == state.appName) state.appName else "${state.appName} · ${state.title}"
                if (state.notificationKey == "magic_capsule_web_nav") {
                    if (currentTitleView?.text?.toString() != newTitle) currentTitleView?.text = newTitle
                    if (currentDetailView?.text?.toString() != state.text) currentDetailView?.text = state.text
                } else {
                    setTextSmooth(currentTitleView, newTitle)
                    setTextSmooth(currentDetailView, state.text)
                }
                currentPlayPauseBtn?.text = if (state.mediaPlaying) "暂停" else "播放"
                if (effectiveState.isMedia && effectiveState.mediaDurationMs > 0L) {
                    syncMediaAnchor(effectiveState.mediaPositionMs, effectiveState.mediaDurationMs, effectiveState.mediaPlaying, 1f)
                    val permille = ((mediaPosMs * 1000L) / mediaDurMs).toInt().coerceIn(0, 1000)
                    currentProgressBar?.progress = permille
                    currentTimeText?.text = "${formatMediaMs(mediaPosMs)} / ${formatMediaMs(mediaDurMs)}"
                }
                return@post
            }
            // 核心防误弹：若该媒体此前已被收起为迷你胶囊或小圆点（中途只是被系统管家/普通通知临时顶掉），
            // 媒体再次刷新时直接静默恢复为迷你胶囊或小圆点，绝不在用户未点击的情况下自动展开大卡片！
            if (effectiveState.isMedia &&
                (mediaPreferDotMode || mediaPreferCollapsedPill)
            ) {
                syncMediaAnchor(effectiveState.mediaPositionMs, effectiveState.mediaDurationMs, effectiveState.mediaPlaying, 1f)
                if (mediaPreferDotMode) {
                    renderFloatingDot(appCtx, effectiveState, dockSide = mediaPreferEdgeDockSide)
                } else {
                    renderCollapsedPill(appCtx, effectiveState)
                }
                return@post
            }
            renderExpandedBanner(appCtx, effectiveState)
        }
        return true
    }

    fun updateMediaProgress(
        key: String?,
        positionMs: Long,
        durationMs: Long,
        playing: Boolean,
        speed: Float = 1f
    ) {
        if (key.isNullOrBlank()) return
        mainHandler.post {
            if (isSysInterruptActive) {
                val cp = interruptedMediaCheckpoint
                if (cp != null && cp.state.notificationKey == key && durationMs > 0L) {
                    interruptedMediaCheckpoint = cp.copy(
                        state = cp.state.copy(
                            mediaPositionMs = positionMs,
                            mediaDurationMs = durationMs,
                            mediaPlaying = playing
                        )
                    )
                }
                return@post
            }
            if (currentView == null || currentKey != key) return@post
            currentPlayPauseBtn?.text = if (playing) "暂停" else "播放"
            currentState = currentState?.copy(
                mediaPlaying = playing,
                mediaPositionMs = positionMs,
                mediaDurationMs = if (durationMs > 0L) durationMs else (currentState?.mediaDurationMs ?: 0L)
            )
            if (durationMs <= 0L) return@post
            syncMediaAnchor(positionMs, durationMs, playing, speed)
            val lowPower = hostAppContext?.let { RenderPowerGovernor.isSystemPowerSaveMode(it) } ?: false
            seekBarResetAnimator = NativeMediaSeekBarObserver.startSmoothLinearProgress(
                currentProgressBar,
                mediaPosMs,
                durationMs,
                playing,
                if (speed > 0f) speed else 1f,
                seekBarResetAnimator,
                lowPowerStepMode = lowPower
            )
            currentTimeText?.text = "${NativeMediaSeekBarObserver.formatElapsedTime(mediaPosMs)} / ${NativeMediaSeekBarObserver.formatElapsedTime(durationMs)}"
        }
    }

    fun refreshLyricLabel(packageName: String, label: String) {
        mainHandler.post {
            if (currentState?.packageName == packageName) {
                currentLyricBtn?.text = label
            }
        }
    }

    /**
     * 复用胶囊歌词引擎（LRC 5源 / 蓝牙 / 状态栏）的实时歌词行，原地平滑刷新悬浮横幅副标题或迷你胶囊文案（零重建）。
     */
    /**
     * 切歌瞬间立即清空上一首旧封面与旧歌名/歌词，置为默认占位图与「加载中...」，并打上当前曲目 Tag 防异步错图。
     */
    fun onTrackSwitchingPlaceholder(
        context: Context,
        key: String?,
        packageName: String,
        appName: String,
        newTitle: String,
        trackToken: String
    ) {
        if (key.isNullOrBlank()) return
        val appCtx = context.applicationContext
        val placeholderBmp = NotificationIconStore.resolveAppIconBitmap(appCtx, packageName)
        mainHandler.post {
            if (isSysInterruptActive) {
                val cp = interruptedMediaCheckpoint
                if (cp != null && (cp.state.notificationKey == key || cp.state.packageName == packageName)) {
                    interruptedMediaCheckpoint = cp.copy(
                        state = cp.state.copy(
                            title = newTitle.ifBlank { "加载中..." },
                            text = "加载中...",
                            iconBitmap = placeholderBmp,
                            liveLyricLine = "",
                            mediaPositionMs = 0L
                        )
                    )
                }
                return@post
            }
            val st = currentState ?: return@post
            if (currentView == null || !st.isMedia) return@post
            if (currentKey != key && st.packageName != packageName) return@post
            currentTrackToken = trackToken
            val displayTitle = newTitle.ifBlank { "加载中..." }
            val updated = st.copy(
                title = displayTitle,
                text = "加载中...",
                iconBitmap = placeholderBmp,
                liveLyricLine = "",
                mediaPositionMs = 0L
            )
            currentState = updated
            currentIconView?.tag = trackToken
            currentPillIconView?.tag = trackToken
            if (placeholderBmp != null && !placeholderBmp.isRecycled) {
                currentIconView?.setImageBitmap(placeholderBmp)
                currentPillIconView?.setImageBitmap(placeholderBmp)
            }
            if (isCollapsedPill) {
                setTextSmooth(currentPillText, buildPillTitle(updated))
            } else {
                val fullTitle = if (displayTitle == appName) appName else "$appName · $displayTitle"
                setTextSmooth(currentTitleView, fullTitle)
                setTextSmooth(currentDetailView, "加载中...")
                currentProgressBar?.progress = 0
                currentTimeText?.text = "00:00 / ${formatMediaMs(st.mediaDurationMs)}"
            }
        }
    }

    /**
     * 异步封面加载完成后带 View Tag 校验写入：若加载期间用户已再次切歌（Tag 不匹配），直接废弃旧图绝不错乱。
     */
    fun applyTaggedCoverBitmap(key: String?, trackToken: String, bmp: Bitmap?) {
        if (key.isNullOrBlank() || bmp == null || bmp.isRecycled) return
        mainHandler.post {
            if (currentView == null || currentKey != key) return@post
            if (currentTrackToken.isNotBlank() && currentTrackToken != trackToken) return@post
            val iv = currentIconView
            if (iv != null && (iv.tag == null || iv.tag == trackToken)) {
                iv.tag = trackToken
                iv.setImageBitmap(bmp)
            }
            val piv = currentPillIconView
            if (piv != null && (piv.tag == null || piv.tag == trackToken)) {
                piv.tag = trackToken
                piv.setImageBitmap(bmp)
            }
            val div = currentDotIconView
            if (div != null && (div.tag == null || div.tag == trackToken)) {
                div.tag = trackToken
                div.setImageBitmap(bmp)
            }
            currentState = currentState?.copy(iconBitmap = bmp)
        }
    }

    fun updateLiveLyric(key: String?, lyricLine: String) {
        if (key.isNullOrBlank() || lyricLine.isBlank()) return
        val formatted = LrcCapsuleLyricEngine.formatLyricForDisplay(lyricLine, maxCharsPerLine = 30, maxLines = 3)
        if (formatted.isBlank()) return
        mainHandler.post {
            if (isSysInterruptActive) {
                val cp = interruptedMediaCheckpoint
                if (cp != null && cp.state.notificationKey == key) {
                    interruptedMediaCheckpoint = cp.copy(
                        state = cp.state.copy(text = formatted, liveLyricLine = formatted)
                    )
                }
                return@post
            }
            val st = currentState ?: return@post
            val rootGroup = currentView as? ViewGroup ?: return@post
            if (!st.isMedia || st.mediaContentType != MediaContentType.MUSIC) return@post
            if (currentKey != key) return@post
            if (st.liveLyricLine == formatted) return@post
            val updated = st.copy(text = formatted, liveLyricLine = formatted)
            currentState = updated
            if (isDotMode) return@post
            if (isUserDraggingOverlay) {
                // 拖拽/惯性滑行期间：迷你胶囊 TextView 已锁定精确像素宽，直接赋值仅刷新 RenderNode 字形（~0.15ms），
                // 0 requestLayout、0 WindowManager IPC、0 Surface 重分配，实现「拖拽中歌词实时刷新 + 120fps 0卡顿」；
                // 松手稳态后再自动解锁宽度自适应新歌词长度
                pendingLyricDuringDrag = key to formatted
                if (isCollapsedPill) {
                    val pillTitle = buildPillTitle(updated)
                    if (currentPillText?.text?.toString() != pillTitle) {
                        currentPillText?.text = pillTitle
                    }
                } else {
                    currentDetailView?.text = formatted
                }
                return@post
            }
            // 性能审计修复：不跑 TransitionManager(ChangeBounds)，直接更新 Text 后在下一 VSync 帧轻量同步一次
            // WindowManager 尺寸，彻底杜绝歌词错位、裁切与延迟，同时保持 120fps 零抖动
            if (isCollapsedPill) {
                val pillTitle = buildPillTitle(updated)
                if (currentPillText?.text?.toString() != pillTitle) {
                    currentPillText?.text = pillTitle
                    currentPillText?.requestLayout()
                    rootGroup.requestLayout()
                    Choreographer.getInstance().postFrameCallback {
                        val wm = hostAppContext?.getSystemService(WindowManager::class.java)
                        val lpNow = rootGroup.layoutParams
                        if (wm != null && lpNow != null && rootGroup.isAttachedToWindow && !isUserDraggingOverlay) {
                            runCatching { wm.updateViewLayout(rootGroup, lpNow) }
                        }
                    }
                }
            } else {
                setTextSmooth(currentDetailView, formatted)
            }
        }
    }

    /**
     * 导航指南针/GPS 高频刷新专用：仅当当前悬浮窗正显示该导航通知（展开态或迷你胶囊态）时原地更新，
     * 绝不重新弹窗、绝不重建窗口、绝不抢占其他通知，彻底消除通用模式导航横幅闪回与重复弹出重绘。
     */
    fun updateNavBannerInPlace(
        key: String,
        title: String,
        text: String,
        iconBitmap: Bitmap?,
        pillText: String = ""
    ) {
        mainHandler.post {
            val st = currentState ?: return@post
            if (currentView == null || currentKey != key) return@post
            val updated = st.copy(
                title = title,
                text = text,
                iconBitmap = if (iconBitmap != null && !iconBitmap.isRecycled) iconBitmap else st.iconBitmap,
                liveLyricLine = pillText.ifBlank { st.liveLyricLine }
            )
            currentState = updated
            if (isDotMode) {
                if (iconBitmap != null && !iconBitmap.isRecycled) {
                    currentDotIconView?.setImageBitmap(iconBitmap)
                }
                return@post
            }
            if (isCollapsedPill) {
                if (iconBitmap != null && !iconBitmap.isRecycled) {
                    currentPillIconView?.setImageBitmap(iconBitmap)
                }
                val pillDisplay = pillText.ifBlank { buildPillTitle(updated) }
                if (currentPillText?.text?.toString() != pillDisplay) {
                    currentPillText?.text = pillDisplay
                }
            } else {
                if (iconBitmap != null && !iconBitmap.isRecycled) {
                    currentIconView?.setImageBitmap(iconBitmap)
                }
                val fullTitle = if (title == st.appName) st.appName else "${st.appName} · $title"
                if (currentTitleView?.text?.toString() != fullTitle) {
                    currentTitleView?.text = fullTitle
                }
                if (currentDetailView?.text?.toString() != text) {
                    currentDetailView?.text = text
                }
            }
        }
    }

    fun dismiss() {
        mainHandler.post { removeViewImmediate() }
    }

    fun dismissIfKey(key: String?) {
        if (key.isNullOrBlank()) return
        mainHandler.post {
            if (interruptedMediaCheckpoint?.state?.notificationKey == key) {
                interruptedMediaCheckpoint = null
            }
            if (currentKey == key) {
                removeViewImmediate()
            }
        }
    }

    private val smoothTextInterpolator = DecelerateInterpolator()

    private fun setTextSmooth(tv: TextView?, newText: CharSequence) {
        if (tv == null) return
        val next = newText.toString()
        if (tv.text?.toString() == next) return
        tv.text = next
        tv.animate().cancel()
        val ctx = hostAppContext
        val animMs = ctx?.let { SystemPropertyProfile.scaledAnimDurationMs(it, 180L) } ?: 180L
        if (animMs <= 0L) {
            tv.alpha = 1f
            return
        }
        // 收起态或静止省电时采用量化步进节能插值器，降低 VSync CPU 唤醒；仅展开媒体态走全帧平滑曲线
        val interp = if (isCollapsedPill || currentState?.isMedia != true) {
            RenderPowerGovernor.powerSavingLyricInterpolator
        } else {
            RenderPowerGovernor.fullRateSmoothInterpolator
        }
        tv.alpha = 0.68f
        tv.animate()
            .alpha(1f)
            .setDuration(animMs)
            .setInterpolator(interp)
            .start()
    }

    private fun syncMediaAnchor(positionMs: Long, durationMs: Long, playing: Boolean, speed: Float) {
        mediaDurMs = durationMs.coerceAtLeast(0L)
        mediaPosMs = if (mediaDurMs > 0L) positionMs.coerceIn(0L, mediaDurMs) else positionMs.coerceAtLeast(0L)
        mediaAnchorElapsedMs = SystemClock.elapsedRealtime()
        mediaPlaying = playing
        mediaSpeed = if (playing && speed > 0f) speed else 0f
        mainHandler.removeCallbacks(mediaTicker)
        if (playing && mediaSpeed > 0f && mediaDurMs > 0L && !isCollapsedPill) {
            mainHandler.postDelayed(mediaTicker, 1000L)
        }
    }

    private fun renderExpandedBanner(ctx: Context, st: BannerState, overrideDurationMs: Long? = null) {
        mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
        removeViewOnly()
        isCollapsedPill = false
        isDotMode = false
        currentDotIconView = null

        val wm = ctx.getSystemService(WindowManager::class.java) ?: return
        val bounds = wm.currentWindowMetrics.bounds
        val screenW = bounds.width()
        val screenH = bounds.height()
        val isLandscape = screenW > screenH || ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val bannerWidth = if (isLandscape) {
            val pct = st.config.landscapeBannerWidthPercent.coerceIn(32, 75) / 100f
            (screenW * pct).toInt().coerceIn(dp(ctx, 240f), (screenW - dp(ctx, 32f)).coerceAtLeast(dp(ctx, 240f)))
        } else {
            (screenW - dp(ctx, 20f)).coerceAtLeast(dp(ctx, 260f))
        }
        val offsetX = if (isLandscape) st.config.landscapeBannerOffsetXPx.coerceIn(-400, 400)
        else st.config.overlayBannerOffsetXPx.coerceIn(-240, 240)
        val safeTopPx = getSafeTopOffsetPx(ctx, wm)
        val topY = if (isLandscape) {
            maxOf(safeTopPx, dp(ctx, 8f) + st.config.landscapeBannerOffsetYPx.coerceIn(0, 240))
        } else {
            maxOf(safeTopPx, safeTopPx + st.config.overlayBannerOffsetYPx.coerceIn(0, 320))
        }
        currentDurationMs = overrideDurationMs ?: if (st.isPersistent) 60_000L else st.config.overlayBannerDurationSec.coerceIn(2, 30) * 1000L

        val view = buildExpandedView(ctx, st, isLandscape)
        val lp = WindowManager.LayoutParams(
            bannerWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = offsetX
            y = topY
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            val initLod = if (st.isMedia) RenderPowerGovernor.RenderLod.HIGH_FPS else RenderPowerGovernor.RenderLod.IDLE_LOW_POWER
            RenderPowerGovernor.applyOverlayParamsLod(this, ctx, initLod)
        }

        runCatching {
            val curve = st.config.bannerAnimationCurve
            val linearCurve = RenderPowerGovernor.isLinearCurve(curve)
            view.alpha = 0f
            view.translationX = 0f
            view.translationY = -dp(ctx, if (linearCurve) 20f else 26f).toFloat()
            view.scaleX = if (linearCurve) 1f else 0.92f
            view.scaleY = if (linearCurve) 1f else 0.92f
            wm.addView(view, lp)
            _lastAddViewError.value = ""
            currentView = view
            val enterMs = SystemPropertyProfile.scaledAnimDurationMs(ctx, if (linearCurve) 180L else 240L)
            if (enterMs > 0L) {
                view.animate().withLayer()
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(enterMs)
                    .setInterpolator(RenderPowerGovernor.resolveEnterInterpolator(curve))
                    .withEndAction {
                        // 入场动画结束后自动降档：媒体播放态回落至 BALANCED (60Hz)，非媒体静态横幅回落至 IDLE_LOW_POWER
                        val steadyLod = if (st.isMedia && st.mediaPlaying) {
                            RenderPowerGovernor.RenderLod.BALANCED
                        } else {
                            RenderPowerGovernor.RenderLod.IDLE_LOW_POWER
                        }
                        // 严格校验仍是同一个已挂载视图，防止 190ms 内已收起/销毁导致误改新视图 LOD
                        if (currentView === view && view.isAttachedToWindow) {
                            val lpNow = view.layoutParams as? WindowManager.LayoutParams
                            if (lpNow != null) {
                                RenderPowerGovernor.applyOverlayParamsLod(lpNow, ctx, steadyLod)
                                runCatching { wm.updateViewLayout(view, lpNow) }
                            }
                        }
                    }.start()
            } else {
                view.translationY = 0f
                view.scaleX = 1f
                view.scaleY = 1f
                view.alpha = 1f
            }
            mainHandler.postDelayed(autoCollapseOrDismissRunnable, currentDurationMs)
            if (st.isMedia && st.mediaDurationMs > 0L) {
                syncMediaAnchor(st.mediaPositionMs, st.mediaDurationMs, st.mediaPlaying, 1f)
            }
            val now = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            _lastStatus.value = "$now 通用悬浮横幅已弹出：${st.appName} · ${st.title}"
            val typeTag = if (st.isMedia) st.mediaContentType.name else "NORMAL"
            AppLogger.i("Banner", "通用悬浮横幅弹出(TYPE_APPLICATION_OVERLAY) app=${st.appName} isMedia=${st.isMedia} type=$typeTag acts=${st.actions.size} pill=${st.collapsibleToPill}")
        }.onFailure { e ->
            val errMsg = "${e.javaClass.simpleName}: ${e.message ?: "addView 被系统拦截"}"
            _lastAddViewError.value = errMsg
            _lastStatus.value = "通用悬浮横幅异常：$errMsg"
            AppLogger.e("Banner", "通用悬浮横幅 addView 失败(尝试无障碍兜底)", e)
            // 若系统在无 Shizuku 下拦截 TYPE_APPLICATION_OVERLAY，自动无缝回退无障碍顶层横幅
            if (CapsuleOverlayAccessibilityService.connected.value) {
                CapsuleOverlayAccessibilityService.showBanner(
                    appName = st.appName,
                    packageName = st.packageName,
                    title = st.title,
                    text = st.text,
                    contentIntent = st.contentIntent,
                    iconBitmap = st.iconBitmap,
                    actions = st.actions,
                    config = st.config,
                    notificationKey = st.notificationKey,
                    isPersistent = st.isPersistent,
                    isMedia = st.isMedia,
                    mediaDurationMs = st.mediaDurationMs,
                    mediaPositionMs = st.mediaPositionMs,
                    mediaPlaying = st.mediaPlaying,
                    mediaContentType = st.mediaContentType,
                    mediaSupportsSeek = st.mediaSupportsSeek
                )
            }
        }
    }

    private fun renderCollapsedPill(ctx: Context, st: BannerState) {
        mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
        mainHandler.removeCallbacks(mediaTicker)
        removeViewOnly()
        isCollapsedPill = true
        isDotMode = false
        edgeDockSide = 0
        currentDotIconView = null
        if (st.isMedia) {
            mediaCollapsedPackage = st.packageName
            mediaPreferCollapsedPill = true
            mediaPreferDotMode = false
            mediaPreferEdgeDockSide = 0
        hostAppContext?.let { syncLockUnlockNotification(it, false) }
        }
        currentIconView = null
        currentTitleView = null
        currentDetailView = null
        currentPlayPauseBtn = null
        currentLyricBtn = null
        seekBarResetAnimator?.cancel()
        seekBarResetAnimator = null
        currentProgressBar = null
        currentTimeText = null

        val wm = ctx.getSystemService(WindowManager::class.java) ?: return

        val bgInt = if (st.notificationKey == "sys_status_snapshot") {
            st.config.resolveSysCapsuleBgColor()
        } else {
            st.config.resolveOverlayBannerBgColor()
        }
        val titleColor = if (st.notificationKey == "sys_status_snapshot") {
            CapsuleConfig.parseColorSafe(st.config.sysCapsuleTitleColorHex, Color.WHITE)
        } else {
            CapsuleConfig.parseColorSafe(st.config.overlayBannerTitleColorHex, Color.WHITE)
        }
        val accentColor = CapsuleConfig.parseColorSafe(st.config.accentColorHex, Color.parseColor("#FF34D399"))

        val pill = SwipeableOverlayLayout(ctx, isPill = true).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 10f), dp(ctx, 6f), dp(ctx, 12f), dp(ctx, 6f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 20f).toFloat()
                setColor(bgInt)
                setStroke(dp(ctx, 1f), Color.argb(95, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
            }
            elevation = dp(ctx, 8f).toFloat()
            setOnClickListener {
                currentState?.let {
                    mediaPreferCollapsedPill = false
                    mediaPreferDotMode = false
                    renderExpandedBanner(ctx, it)
                }
            }
        }

        if (st.iconBitmap != null && !st.iconBitmap.isRecycled) {
            val iv = ImageView(ctx).apply {
                val sz = dp(ctx, 20f)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(ctx, 6f) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(st.iconBitmap)
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: Outline) {
                        o.setOval(0, 0, v.width, v.height)
                    }
                }
            }
            currentPillIconView = iv
            pill.addView(iv)
        }

        val screenW = wm.currentWindowMetrics.bounds.width()
        // 废除固定 162dp/42% 窄宽限制：竖屏与横屏均按实际可用屏幕宽度自适应伸展，空间足够时尽量显示完整歌词
        val adaptivePillTextMaxW = (screenW - dp(ctx, 48f)).coerceAtLeast(dp(ctx, 200f))
        // 统一由 TransitionManager.beginDelayedTransition 驱动弹性缩放，移除重复的 LayoutTransition 杜绝双动画器竞态
        val tv = TextView(ctx).apply {
            text = buildPillTitle(st)
            setTextColor(titleColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, st.config.capsuleLyricTextSizePx.coerceIn(16f, 56f))
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            maxWidth = adaptivePillTextMaxW
            ellipsize = TextUtils.TruncateAt.END
        }
        currentPillText = tv
        pill.addView(tv)

        val lp = buildPillLayoutParams(ctx, wm, st.config)

        runCatching {
            when (st.config.pillLockMode) {
                CapsuleConfig.PILL_LOCK_PASSTHROUGH -> {
                    pill.alpha = 0.72f
                    syncLockUnlockNotification(ctx, true)
                }
                CapsuleConfig.PILL_LOCK_GUARD -> {
                    pill.alpha = 0.85f
                    syncLockUnlockNotification(ctx, false)
                }
            }
            wm.addView(pill, lp)
            currentView = pill
            AppLogger.d("Banner", "通用悬浮胶囊已收起为迷你态 app=${st.appName}")
        }.onFailure { e ->
            AppLogger.w("Banner", "迷你悬浮胶囊创建失败：${e.message}")
        }
    }

    /**
     * 渲染小圆点 / 屏幕边缘停靠贴边圆点态：
     * - dockSide = 0：展开卡片上滑收起后的顶部悬浮小圆点（点击或下拉滑出展开）
     * - dockSide = -1 / +1：迷你胶囊或小圆点拖拽至左/右边缘后的半隐藏贴边停靠态（点击或向内侧滑出展开）
     * - 保持媒体拦截会话 100% 存活，后台静默更新封面与进度，绝不与媒体拦截冲突
     */
    private fun renderFloatingDot(
        ctx: Context,
        st: BannerState,
        dockSide: Int = 0,
        customY: Int = -1
    ) {
        mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
        mainHandler.removeCallbacks(mediaTicker)
        removeViewOnly()
        isCollapsedPill = false
        isDotMode = true
        edgeDockSide = dockSide
        if (st.isMedia) {
            mediaCollapsedPackage = st.packageName
            mediaPreferCollapsedPill = false
            mediaPreferDotMode = true
            mediaPreferEdgeDockSide = dockSide
        }
        currentIconView = null
        currentTitleView = null
        currentDetailView = null
        currentPlayPauseBtn = null
        currentLyricBtn = null
        currentPillIconView = null
        currentPillText = null
        seekBarResetAnimator?.cancel()
        seekBarResetAnimator = null
        currentProgressBar = null
        currentTimeText = null

        val wm = ctx.getSystemService(WindowManager::class.java) ?: return
        val bounds = wm.currentWindowMetrics.bounds
        val safeTop = getSafeTopOffsetPx(ctx, wm)
        val bgInt = if (st.notificationKey == "sys_status_snapshot") {
            st.config.resolveSysCapsuleBgColor()
        } else {
            st.config.resolveOverlayBannerBgColor()
        }
        val accentColor = CapsuleConfig.parseColorSafe(st.config.accentColorHex, Color.parseColor("#FF34D399"))
        val strokeColor = Color.argb(140, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))

        val isEdgeDocked = dockSide != 0
        val dotW = dp(ctx, if (isEdgeDocked) 32f else 38f)
        val dotH = dp(ctx, if (isEdgeDocked) 44f else 38f)
        val rFull = dp(ctx, 20f).toFloat()
        val rZero = 0f

        val dotView = SwipeableOverlayLayout(ctx, isPill = false, isDot = true).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = when (dockSide) {
                    -1 -> floatArrayOf(rZero, rZero, rFull, rFull, rFull, rFull, rZero, rZero)
                    1 -> floatArrayOf(rFull, rFull, rZero, rZero, rZero, rZero, rFull, rFull)
                    else -> floatArrayOf(rFull, rFull, rFull, rFull, rFull, rFull, rFull, rFull)
                }
                setColor(bgInt)
                setStroke(dp(ctx, 1.5f), strokeColor)
            }
            elevation = dp(ctx, 8f).toFloat()
            setOnClickListener {
                currentState?.let {
                    mediaPreferCollapsedPill = false
                    mediaPreferDotMode = false
                    renderExpandedBanner(ctx, it)
                }
            }
        }

        val iconSz = dp(ctx, if (isEdgeDocked) 20f else 24f)
        val iv = ImageView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(iconSz, iconSz)
            scaleType = ImageView.ScaleType.CENTER_CROP
            if (st.iconBitmap != null && !st.iconBitmap.isRecycled) {
                setImageBitmap(st.iconBitmap)
            } else {
                setImageResource(R.drawable.ic_px_notifications)
                imageTintList = ColorStateList.valueOf(accentColor)
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) {
                    o.setOval(0, 0, v.width, v.height)
                }
            }
        }
        currentDotIconView = iv
        dotView.addView(iv)

        val resolvedY = when {
            customY >= 0 -> customY.coerceIn(safeTop, (bounds.height() - dotH - dp(ctx, 36f)).coerceAtLeast(safeTop))
            lastDotY >= 0 && isEdgeDocked -> lastDotY.coerceIn(safeTop, (bounds.height() - dotH - dp(ctx, 36f)).coerceAtLeast(safeTop))
            isEdgeDocked -> (bounds.height() / 3).coerceIn(safeTop, (bounds.height() - dotH - dp(ctx, 36f)).coerceAtLeast(safeTop))
            else -> safeTop + dp(ctx, 4f)
        }
        lastDotY = resolvedY

        val lp = WindowManager.LayoutParams(
            dotW,
            dotH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            (WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) or
                (if (st.config.pillLockMode == CapsuleConfig.PILL_LOCK_PASSTHROUGH) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = when (dockSide) {
                -1 -> Gravity.TOP or Gravity.START
                1 -> Gravity.TOP or Gravity.END
                else -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
            }
            x = 0
            y = resolvedY
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            RenderPowerGovernor.applyOverlayParamsLod(this, ctx, RenderPowerGovernor.RenderLod.IDLE_LOW_POWER)
        }

        runCatching {
            val curve = st.config.bannerAnimationCurve
            val linearCurve = RenderPowerGovernor.isLinearCurve(curve)
            dotView.alpha = 0f
            if (!linearCurve) {
                dotView.scaleX = 0.65f
                dotView.scaleY = 0.65f
            }
            wm.addView(dotView, lp)
            currentView = dotView
            val animMs = SystemPropertyProfile.scaledAnimDurationMs(ctx, if (linearCurve) 140L else 210L)
            if (animMs > 0L) {
                dotView.animate().withLayer()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(if (isEdgeDocked) 0.88f else 0.96f)
                    .setDuration(animMs)
                    .setInterpolator(RenderPowerGovernor.resolveEnterInterpolator(curve))
                    .start()
            } else {
                dotView.scaleX = 1f
                dotView.scaleY = 1f
                dotView.alpha = if (isEdgeDocked) 0.88f else 0.96f
            }
            val modeLabel = when (dockSide) {
                -1 -> "左边缘停靠圆点"
                1 -> "右边缘停靠圆点"
                else -> "顶部悬浮小圆点"
            }
            AppLogger.d("Banner", "通用悬浮窗已切换至$modeLabel app=${st.appName}")
        }.onFailure { e ->
            AppLogger.e("Banner", "悬浮小圆点 addView 失败", e)
        }
    }

    private fun buildPillLayoutParams(
        ctx: Context,
        wm: WindowManager,
        cfg: CapsuleConfig
    ): WindowManager.LayoutParams {
        val offX = cfg.universalPillOffsetXPx.coerceIn(-360, 360)
        val offY = cfg.universalPillOffsetYPx.coerceIn(0, 240)
        val (grav, baseX, baseY) = when (cfg.universalPillAnchor) {
            "top_left" -> Triple(Gravity.TOP or Gravity.START, dp(ctx, 12f) + offX, dp(ctx, 6f) + offY)
            "top_right" -> Triple(Gravity.TOP or Gravity.END, dp(ctx, 12f) - offX, dp(ctx, 6f) + offY)
            "below_notch" -> Triple(Gravity.TOP or Gravity.CENTER_HORIZONTAL, offX, getSafeTopOffsetPx(ctx, wm) + offY)
            else -> Triple(Gravity.TOP or Gravity.CENTER_HORIZONTAL, offX, dp(ctx, 6f) + offY)
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            (WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) or
                (if (cfg.pillLockMode == CapsuleConfig.PILL_LOCK_PASSTHROUGH) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = grav
            x = baseX
            y = baseY.coerceAtLeast(0)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            // 收起态迷你胶囊默认锁定低功耗 LOD 刷新率，杜绝后台常驻拉高屏显帧率
            RenderPowerGovernor.applyOverlayParamsLod(this, ctx, RenderPowerGovernor.RenderLod.IDLE_LOW_POWER)
        }
    }

    fun showPositionPreviewPill(context: Context, config: CapsuleConfig): Boolean {
        val appCtx = context.applicationContext
        if (!canDrawOverlay(appCtx)) return false
        val previewState = BannerState(
            appName = "灵动胶囊",
            packageName = appCtx.packageName,
            title = "位置预览 · 拖动滑块对齐",
            text = "点击展开预览，左右滑动关闭",
            contentIntent = null,
            iconBitmap = NotificationIconStore.resolveManualIconBitmap(appCtx, config),
            actions = emptyList(),
            config = config,
            notificationKey = "__pill_position_preview__",
            isPersistent = false,
            collapsibleToPill = true,
            isMedia = false,
            mediaDurationMs = 0L,
            mediaPositionMs = 0L,
            mediaPlaying = false,
            mediaContentType = MediaContentType.MUSIC,
            mediaSupportsSeek = false
        )
        mainHandler.post {
            hostAppContext = appCtx
            currentState = previewState
            currentKey = previewState.notificationKey
            renderCollapsedPill(appCtx, previewState)
        }
        return true
    }

    /**
     * 桌面歌词同款「完全触摸穿透锁定 (FLAG_NOT_TOUCHABLE)」：
     * - locked = true：给迷你胶囊 / 小圆点窗口加上 FLAG_NOT_TOUCHABLE，手指点击/滑动直接穿透到底层游戏或应用，100% 零误触；
     *   同时在通知栏发送一条静默「点击解锁悬浮胶囊」快捷通知（下拉通知栏点一下即可秒解锁）。
     * - locked = false：立即移除 FLAG_NOT_TOUCHABLE 恢复交互，并自动撤销解锁通知。
     */
    fun setPillTouchLocked(context: Context, locked: Boolean) {
        setPillLockMode(
            context,
            if (locked) CapsuleConfig.PILL_LOCK_PASSTHROUGH else CapsuleConfig.PILL_LOCK_NONE
        )
    }

    /**
     * 双档锁定控制：
     * - PILL_LOCK_GUARD（防误触锁）：屏蔽单击展开、滑动与拖拽，直接在胶囊上长按 650ms 震动即可原地秒解锁（无需下拉通知栏）
     * - PILL_LOCK_PASSTHROUGH（穿透锁）：加上 FLAG_NOT_TOUCHABLE 完全触摸穿透底层游戏，下拉通知栏一键解锁
     * - PILL_LOCK_NONE（解锁）：恢复正常点击、长按菜单与拖拽
     */
    fun setPillLockMode(context: Context, mode: String) {
        val appCtx = context.applicationContext
        val isPassthrough = mode == CapsuleConfig.PILL_LOCK_PASSTHROUGH
        val isAnyLocked = mode != CapsuleConfig.PILL_LOCK_NONE
        val updatedCfg = runCatching {
            val prefs = com.app.magiccapsule.data.CapsulePrefs(appCtx)
            prefs.load().copy(
                lockUniversalPillPosition = isAnyLocked,
                pillLockMode = mode
            ).also { prefs.save(it) }
        }.getOrNull()
        syncLockUnlockNotification(appCtx, isPassthrough)
        mainHandler.post {
            hostAppContext = appCtx
            if (updatedCfg != null) {
                currentState = currentState?.copy(config = updatedCfg)
            }
            val view = currentView
            val wm = appCtx.getSystemService(WindowManager::class.java)
            val lp = view?.layoutParams as? WindowManager.LayoutParams
            if (view != null && wm != null && lp != null && view.isAttachedToWindow && (isCollapsedPill || isDotMode)) {
                lp.flags = if (isPassthrough) {
                    lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                } else {
                    lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                }
                view.animate().cancel()
                view.scaleX = 1f
                view.scaleY = 1f
                view.translationX = 0f
                view.translationY = 0f
                view.alpha = when {
                    isPassthrough -> 0.72f
                    mode == CapsuleConfig.PILL_LOCK_GUARD -> 0.85f
                    isDotMode && edgeDockSide != 0 -> 0.88f
                    else -> 1f
                }
                view.requestLayout()
                runCatching { wm.updateViewLayout(view, lp) }
            }
            val logMsg = when (mode) {
                CapsuleConfig.PILL_LOCK_GUARD -> "悬浮胶囊已开启「防误触锁」（屏蔽点击与拖拽，长按胶囊 0.65s 原地秒解锁）"
                CapsuleConfig.PILL_LOCK_PASSTHROUGH -> "悬浮胶囊已开启「触摸穿透锁」（FLAG_NOT_TOUCHABLE，下拉通知栏一键解锁）"
                else -> "悬浮胶囊已解锁，恢复交互与拖拽"
            }
            AppLogger.i("Banner", logMsg)
        }
    }

    private fun syncLockUnlockNotification(ctx: Context, locked: Boolean) {
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            if (!locked) {
                nm.cancel(NOTIFY_ID_PILL_LOCK)
                return
            }
            if (nm.getNotificationChannel(CHANNEL_ID_PILL_LOCK) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID_PILL_LOCK,
                    "悬浮胶囊解锁快捷栏",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "悬浮胶囊处于触摸穿透锁定时，下拉通知栏点击即可一键解锁"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
            val unlockPi = PendingIntent.getBroadcast(
                ctx,
                10089,
                Intent(ctx, MediaControlReceiver::class.java).setAction(MediaControlReceiver.ACTION_UNLOCK_PILL),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = Notification.Builder(ctx, CHANNEL_ID_PILL_LOCK)
                .setSmallIcon(R.drawable.ic_px_shield)
                .setContentTitle("悬浮胶囊已锁定（触摸穿透防误触）")
                .setContentText("点击此处一键解锁，恢复点击与拖拽")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(unlockPi)
                .addAction(Notification.Action.Builder(null, "解锁悬浮胶囊", unlockPi).build())
                .build()
            nm.notify(NOTIFY_ID_PILL_LOCK, notif)
        }
    }

    fun refreshMiniPillLyricPreference(config: CapsuleConfig) {
        mainHandler.post {
            val st = currentState ?: return@post
            val updated = st.copy(config = config)
            currentState = updated
            if (isCollapsedPill && currentView != null) {
                setTextSmooth(currentPillText, buildPillTitle(updated))
            }
        }
    }

    fun updatePillPositionLive(context: Context, config: CapsuleConfig) {
        val appCtx = context.applicationContext
        mainHandler.post {
            val view = currentView ?: return@post
            val wm = appCtx.getSystemService(WindowManager::class.java) ?: return@post
            currentState = currentState?.copy(config = config)
            if (isCollapsedPill) {
                val lp = buildPillLayoutParams(appCtx, wm, config)
                runCatching { wm.updateViewLayout(view, lp) }
            }
        }
    }

    private fun buildPillTitle(st: BannerState): String {
        if (st.isMedia && !st.config.showLyricInUniversalMiniPill) {
            return st.title.ifBlank { st.appName }
        }
        val raw = when {
            st.isMedia && st.mediaContentType == MediaContentType.MUSIC && st.liveLyricLine.isNotBlank() -> st.liveLyricLine.trim()
            st.title.isNotBlank() && st.title != st.appName -> st.title
            else -> st.appName
        }
        // 废除 16 字符硬截断，保留完整单行文本交由屏幕可用空间自然自适应展示
        return raw.replace('\n', ' ').replace('\r', ' ').replace(Regex("\\s+"), " ").trim()
    }

    private fun buildExpandedView(ctx: Context, st: BannerState, isLandscape: Boolean): View {
        val isSys = st.notificationKey == "sys_status_snapshot"
        val bgInt = if (isSys) st.config.resolveSysCapsuleBgColor() else st.config.resolveOverlayBannerBgColor()
        val titleColor = if (isSys) {
            CapsuleConfig.parseColorSafe(st.config.sysCapsuleTitleColorHex, Color.WHITE)
        } else {
            CapsuleConfig.parseColorSafe(st.config.overlayBannerTitleColorHex, Color.WHITE)
        }
        val detailColor = if (isSys) {
            CapsuleConfig.parseColorSafe(st.config.sysCapsuleDetailColorHex, Color.parseColor("#FF38BDF8"))
        } else {
            CapsuleConfig.parseColorSafe(st.config.overlayBannerDetailColorHex, Color.parseColor("#FFB8D8CC"))
        }
        val btnBg = CapsuleConfig.parseColorSafe(st.config.btnBgHex, Color.parseColor("#FF065F46"))
        val accentColor = CapsuleConfig.parseColorSafe(st.config.accentColorHex, Color.parseColor("#FF34D399"))
        val borderColor = Color.argb(80, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))

        val padV = if (isLandscape) st.config.landscapeBannerPaddingVPx.coerceIn(6, 60)
        else st.config.overlayBannerPaddingVPx.coerceIn(8, 120)
        val padH = if (isLandscape) dp(ctx, 12f) else dp(ctx, 16f)

        val root = SwipeableOverlayLayout(ctx, isPill = false).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, if (isLandscape) 18f else 24f).toFloat()
                setColor(bgInt)
                setStroke(dp(ctx, 1f), borderColor)
            }
            elevation = dp(ctx, 10f).toFloat()
            setOnClickListener {
                openSourceApp(ctx, st.contentIntent, st.packageName)
                if (st.collapsibleToPill) renderCollapsedPill(ctx, st) else removeViewImmediate()
            }
        }

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        if (st.iconBitmap != null && !st.iconBitmap.isRecycled) {
            val iconSz = dp(ctx, if (isLandscape) 30f else 40f)
            val cornerR = dp(ctx, if (isLandscape) 8f else 11f).toFloat()
            val iv = ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(iconSz, iconSz).apply { marginEnd = dp(ctx, 12f) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(st.iconBitmap)
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: Outline) {
                        o.setRoundRect(0, 0, v.width, v.height, cornerR)
                    }
                }
            }
            currentIconView = iv
            row.addView(iv)
        }

        val textCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(ctx, 8f)
            }
        }
        val tvTitle = TextView(ctx).apply {
            text = if (st.title == st.appName) st.appName else "${st.appName} · ${st.title}"
            setTextColor(titleColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, st.config.titleSizeSp)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val formattedDetail = if (st.isMedia) {
            LrcCapsuleLyricEngine.formatLyricForDisplay(st.text, maxCharsPerLine = 30, maxLines = if (isLandscape) 2 else 3)
        } else {
            st.text
        }
        val tvDetail = TextView(ctx).apply {
            text = formattedDetail
            setTextColor(detailColor)
            if (st.isMedia) {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, st.config.bannerLyricTextSizePx.coerceIn(20f, 72f))
            } else {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLandscape) (st.config.detailSizeSp - 0.5f).coerceAtLeast(9f) else st.config.detailSizeSp)
            }
            maxLines = if (isLandscape) 2 else 3
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(ctx, 2f).toFloat(), 1.0f)
            setPadding(0, dp(ctx, if (isLandscape) 1f else 3f), 0, 0)
        }
        currentTitleView = tvTitle
        currentDetailView = tvDetail
        textCol.addView(tvTitle)
        textCol.addView(tvDetail)
        row.addView(textCol)

        // 常驻悬浮胶囊卡片右上角提供「收起」快捷按钮
        if (st.collapsibleToPill) {
            val btnMin = makePillButton(ctx, "收起", Color.parseColor("#E6E6E6"), Color.argb(42, 255, 255, 255), 11.5f, 30, padHDp = 12f) {
                renderCollapsedPill(ctx, st)
            }
            row.addView(btnMin)
        }
        val secondaryMedia = if (st.isMedia) resolveSecondaryMediaState(st) else null
        if (secondaryMedia != null) {
            val switcherRow = LinearLayout(ctx).apply {
                isClickable = true
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(ctx, 6f) }
            }
            val primaryTag = if (st.mediaContentType == MediaContentType.VIDEO) "视频 · ${st.appName}" else "音乐 · ${st.appName}"
            val secondaryTag = if (secondaryMedia.mediaContentType == MediaContentType.VIDEO) "视频 · ${secondaryMedia.appName}" else "音乐 · ${secondaryMedia.appName}"
            val activeChip = makePillButton(
                ctx, primaryTag, Color.WHITE, accentColor, 11f, 26, padHDp = 10f
            ) {}.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(ctx, 6f)
                }
            }
            val switchChip = makePillButton(
                ctx, "切至$secondaryTag", detailColor, Color.argb(42, 255, 255, 255), 11f, 26, padHDp = 10f
            ) {
                userPinnedMediaPackage = secondaryMedia.packageName
                userPinnedMediaUntilElapsedMs = SystemClock.elapsedRealtime() + USER_PIN_MEDIA_LOCK_MS
                currentState = secondaryMedia
                currentKey = secondaryMedia.notificationKey
                syncMediaAnchor(secondaryMedia.mediaPositionMs, secondaryMedia.mediaDurationMs, secondaryMedia.mediaPlaying, 1f)
                renderExpandedBanner(ctx, secondaryMedia)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            switcherRow.addView(activeChip)
            switcherRow.addView(switchChip)
            root.addView(switcherRow)
        }
        root.addView(row)

        if (st.isMedia && st.mediaDurationMs > 0L) {
            val dur = st.mediaDurationMs.coerceAtLeast(1L)
            val pos = st.mediaPositionMs.coerceIn(0L, dur)
            val progressRow = LinearLayout(ctx).apply {
                isClickable = true
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(ctx, if (isLandscape) 6f else 8f) }
            }
            val pb = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(ctx, 5f), 1f).apply { marginEnd = dp(ctx, 8f) }
                max = 1000
                progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
                ContextCompat.getDrawable(ctx, R.drawable.bg_media_progress)?.let { progressDrawable = it }
                progressTintList = ColorStateList.valueOf(accentColor)
            }
            val tvTime = TextView(ctx).apply {
                text = "${formatMediaMs(pos)} / ${formatMediaMs(dur)}"
                setTextColor(detailColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                fontFeatureSettings = "tnum"
                maxLines = 1
            }
            currentProgressBar = pb
            currentTimeText = tvTime
            progressRow.addView(pb)
            progressRow.addView(tvTime)
            root.addView(progressRow)
        }

        val displayActions: List<BannerAction> = if (st.isMedia) {
            val playLabel = if (st.mediaPlaying) "暂停" else "播放"
            val list = mutableListOf<BannerAction>()
            when (st.mediaContentType) {
                MediaContentType.VIDEO, MediaContentType.RECORDER -> {
                    val hasSeekAct = st.mediaSupportsSeek || st.actions.any {
                        val t = it.title.lowercase(Locale.ROOT)
                        t.contains("rewind") || t.contains("forward") || t.contains("快退") || t.contains("快进")
                    }
                    if (hasSeekAct) list.add(BannerAction("快退", null))
                    list.add(BannerAction(playLabel, null))
                    if (hasSeekAct) list.add(BannerAction("快进", null))
                }
                MediaContentType.MUSIC -> {
                    list.add(BannerAction("上一曲", null))
                    if (st.mediaSupportsSeek) list.add(BannerAction("快退", null))
                    list.add(BannerAction(playLabel, null))
                    if (st.mediaSupportsSeek) list.add(BannerAction("快进", null))
                    list.add(BannerAction("下一曲", null))
                    if (CapsuleNotificationListener.shouldShowLyricButton(st.packageName, st.actions)) {
                        val lyricLabel = CapsuleNotificationListener.getLyricButtonLabel(st.packageName)
                        val rawAct = st.actions.firstOrNull { it.title.contains("词") || it.title.contains("解锁") }
                        list.add(BannerAction(lyricLabel, rawAct?.intent))
                    }
                }
            }
            list
        } else {
            st.actions
        }

        if (displayActions.isNotEmpty()) {
            val btnHeightDp = if (isLandscape) (st.config.bannerBtnSizeDp - 2).coerceIn(32, 46) else st.config.bannerBtnSizeDp.coerceIn(38, 56)
            val effectiveTextSp = if (displayActions.size >= 5) (st.config.btnSizeSp - 0.5f).coerceAtLeast(11f) else st.config.btnSizeSp.coerceAtLeast(12.5f)
            val singleAction = displayActions.size == 1
            val actionRow = LinearLayout(ctx).apply {
                isClickable = true // 防误触盾：按钮间隙吞噬点击，绝不穿透误跳原应用
                orientation = LinearLayout.HORIZONTAL
                gravity = if (singleAction) Gravity.END or Gravity.CENTER_VERTICAL else Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(ctx, if (isLandscape) 8f else 10f) }
            }
            displayActions.take(6).forEachIndexed { idx, act ->
                val pillBg = when {
                    act.isPositive -> Color.parseColor("#FF15803D")
                    act.isDestructive -> Color.parseColor("#52EF4444") // 精致半透酒红底，告别刺眼通栏大红条
                    else -> btnBg
                }
                val pillFg = when {
                    act.isPositive -> Color.WHITE
                    act.isDestructive -> Color.parseColor("#FFFCA5A5")
                    else -> accentColor
                }
                val compactRow = displayActions.size >= 5
                val btn = makePillButton(
                    ctx,
                    act.title,
                    pillFg,
                    pillBg,
                    effectiveTextSp,
                    btnHeightDp,
                    padHDp = if (singleAction) 20f else if (compactRow) 4f else 12f
                ) {
                    executeAction(ctx, act, currentState ?: st)
                    if (st.isMedia && (act.title in setOf("快退", "快进", "暂停", "播放", "播放/暂停", "上一曲", "下一曲", "歌词", "锁词", "关词") || act.title.contains("词"))) {
                        mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
                        mainHandler.postDelayed(autoCollapseOrDismissRunnable, currentDurationMs)
                    } else if (!st.collapsibleToPill) {
                        removeViewImmediate()
                    }
                }.apply {
                    layoutParams = if (singleAction) {
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                    } else {
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx > 0) marginStart = dp(ctx, if (compactRow) 5f else 8f)
                        }
                    }
                    if (singleAction) minWidth = dp(ctx, 96f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                if (st.isMedia && (act.title == "暂停" || act.title == "播放")) {
                    currentPlayPauseBtn = btn
                }
                if (st.isMedia && (act.title == "歌词" || act.title == "锁词" || act.title == "关词" || act.title.contains("词"))) {
                    currentLyricBtn = btn
                }
                actionRow.addView(btn)
            }
            root.addView(actionRow)
        }

        // 双源同屏独立控制条：主源控制下方直接给出副源（音乐/视频）快捷播控，无需切换即可同时独立控制两个源
        if (secondaryMedia != null) {
            val secRow = LinearLayout(ctx).apply {
                isClickable = true
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(ctx, 8f), dp(ctx, 6f), dp(ctx, 8f), dp(ctx, 6f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(ctx, 14f).toFloat()
                    setColor(Color.argb(36, 255, 255, 255))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(ctx, 8f) }
            }
            val secLabel = if (secondaryMedia.mediaContentType == MediaContentType.VIDEO) "视频" else "音乐"
            val secTitleTv = TextView(ctx).apply {
                text = "[$secLabel] ${secondaryMedia.title.ifBlank { secondaryMedia.appName }}"
                setTextColor(detailColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(ctx, 6f)
                }
            }
            secRow.addView(secTitleTv)
            var secPlayingNow = secondaryMedia.mediaPlaying
            val secPlayLabel = if (secPlayingNow) "暂停" else "播放"
            val secButtons = if (secondaryMedia.mediaContentType == MediaContentType.VIDEO) {
                listOf("快退", secPlayLabel, "快进")
            } else {
                listOf("上一曲", secPlayLabel, "下一曲")
            }
            var secPlayBtnRef: TextView? = null
            secButtons.forEachIndexed { idx, label ->
                val isPlayBtn = (label == "暂停" || label == "播放")
                val secBtn = makePillButton(
                    ctx, label,
                    if (isPlayBtn) Color.WHITE else accentColor,
                    btnBg, 11f, 30, padHDp = 8f
                ) {
                    // 操作副源按钮时顺手锁定当前主源 18 秒，防止副源状态回推把主卡片抢走
                    userPinnedMediaPackage = st.packageName
                    userPinnedMediaUntilElapsedMs = SystemClock.elapsedRealtime() + USER_PIN_MEDIA_LOCK_MS
                    val cmdTitle = if (isPlayBtn) "播放/暂停" else label
                    executeAction(ctx, BannerAction(cmdTitle, null), secondaryMedia)
                    if (isPlayBtn) {
                        secPlayingNow = !secPlayingNow
                        cacheMediaStateByType(secondaryMedia.copy(mediaPlaying = secPlayingNow))
                        secPlayBtnRef?.text = if (secPlayingNow) "暂停" else "播放"
                    }
                    mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
                    mainHandler.postDelayed(autoCollapseOrDismissRunnable, currentDurationMs)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (idx > 0) marginStart = dp(ctx, 4f)
                    }
                }
                if (isPlayBtn) secPlayBtnRef = secBtn
                secRow.addView(secBtn)
            }
            root.addView(secRow)
        }

        return root
    }

    private fun executeAction(ctx: Context, act: BannerAction, st: BannerState) {
        val mediaCmd = when (act.title) {
            "上一曲" -> CapsuleKeepAliveService.ACTION_MEDIA_PREV to KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "下一曲" -> CapsuleKeepAliveService.ACTION_MEDIA_NEXT to KeyEvent.KEYCODE_MEDIA_NEXT
            "暂停", "播放", "播放/暂停" -> CapsuleKeepAliveService.ACTION_MEDIA_PLAY_PAUSE to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "快退" -> CapsuleKeepAliveService.ACTION_MEDIA_REWIND to KeyEvent.KEYCODE_MEDIA_REWIND
            "快进" -> CapsuleKeepAliveService.ACTION_MEDIA_FAST_FORWARD to KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
            else -> null
        }
        if (mediaCmd != null) {
            val handled = CapsuleNotificationListener.dispatchPinnedMediaCommand(ctx, mediaCmd.first, st.packageName)
            if (handled) {
                if ((act.title == "快退" || act.title == "快进") && currentState?.packageName == st.packageName && mediaDurMs > 0L) {
                    val delta = if (act.title == "快退") -10_000L else 10_000L
                    val elapsed = if (mediaPlaying && mediaSpeed > 0f) {
                        ((SystemClock.elapsedRealtime() - mediaAnchorElapsedMs) * mediaSpeed).toLong().coerceAtLeast(0L)
                    } else 0L
                    val nextPos = (mediaPosMs + elapsed + delta).coerceIn(0L, mediaDurMs)
                    syncMediaAnchor(nextPos, mediaDurMs, mediaPlaying, if (mediaSpeed > 0f) mediaSpeed else 1f)
                    val permille = ((nextPos * 1000L) / mediaDurMs).toInt().coerceIn(0, 1000)
                    currentProgressBar?.progress = permille
                    currentTimeText?.text = "${formatMediaMs(nextPos)} / ${formatMediaMs(mediaDurMs)}"
                }
                CapsuleNotificationListener.scheduleImmediateMediaResync()
                return
            }
            if (act.title == "快退" || act.title == "快进") {
                // 兜底：若 MediaSession 暂未响应快进/快退，尝试触发通知栏原生的 rewind/forward 按钮（如哔哩哔哩后台播控）
                val fallbackNames = if (act.title == "快退") listOf("rewind", "快退", "后退") else listOf("forward", "快进", "前进")
                for (name in fallbackNames) {
                    if (CapsuleNotificationListener.triggerFreshNotificationAction(ctx, st.notificationKey, st.packageName, name)) {
                        CapsuleNotificationListener.scheduleImmediateMediaResync()
                        return
                    }
                }
                val matchedNotifAct = st.actions.firstOrNull { a ->
                    fallbackNames.any { kw -> a.title.contains(kw, ignoreCase = true) }
                }
                if (matchedNotifAct != null && sendPendingIntentCompat(ctx, matchedNotifAct.intent)) {
                    CapsuleNotificationListener.scheduleImmediateMediaResync()
                    return
                }
                return
            }
            if (sendPendingIntentCompat(ctx, act.intent)) {
                CapsuleNotificationListener.scheduleImmediateMediaResync()
                return
            }
            runCatching {
                val am = ctx.getSystemService(AudioManager::class.java)
                am?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, mediaCmd.second))
                am?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, mediaCmd.second))
            }
            return
        }
        if (act.title == "歌词" || act.title == "锁词" || act.title == "关词" || act.title == "解锁歌词" || act.title.contains("词")) {
            CapsuleNotificationListener.triggerLyricCycleAction(ctx, st.notificationKey, st.packageName)
            return
        }
        if (act.title == "结束导航") {
            CapsuleNavigationEngine.stopNavigation(ctx)
            return
        }
        if (act.title == "喜欢" || act.title == "已赞" || act.title == "取消喜欢") {
            if (CapsuleNotificationListener.triggerNativeFavoriteAction(ctx, st.notificationKey, st.packageName)) return
        }
        if (CapsuleNotificationListener.triggerFreshNotificationAction(ctx, st.notificationKey, st.packageName, act.title)) {
            return
        }
        if (!act.hasRemoteInput && sendPendingIntentCompat(ctx, act.intent)) return
        val isNonJump = act.title.contains("词") || act.title == "标为已读" || act.title == "喜欢" ||
            act.title.contains("暂停") || act.title.contains("继续") || act.title.contains("停止")
        if (!isNonJump) {
            openSourceApp(ctx, st.contentIntent, st.packageName)
        }
    }

    private fun makePillButton(
        ctx: Context,
        label: String,
        textColor: Int,
        bgColor: Int,
        textSp: Float,
        heightDp: Int,
        padHDp: Float = 10f,
        onClick: () -> Unit
    ): TextView {
        return TextView(ctx).apply {
            tag = "banner_action_btn"
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp.coerceIn(10f, 16f))
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(ctx, heightDp.toFloat())
            setPadding(dp(ctx, padHDp), dp(ctx, 4f), dp(ctx, padHDp), dp(ctx, 4f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, (heightDp / 2f).coerceAtLeast(12f)).toFloat()
                setColor(bgColor)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun sendPendingIntentCompat(ctx: Context, pi: PendingIntent?): Boolean {
        if (pi == null) return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && pi.isActivity) {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                pi.send(ctx, 0, null, null, null, null, opts.toBundle())
            } else {
                pi.send()
            }
            true
        }.getOrDefault(false)
    }

    private fun openSourceApp(ctx: Context, contentIntent: PendingIntent?, packageName: String) {
        if (sendPendingIntentCompat(ctx, contentIntent)) return
        runCatching {
            val launch = ctx.packageManager.getLaunchIntentForPackage(packageName)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(launch)
            }
        }
    }

    private fun removeViewOnly() {
        dismissQuickMenu()
        mainHandler.removeCallbacks(mediaTicker)
        seekBarResetAnimator?.cancel()
        seekBarResetAnimator = null
        isUserDraggingOverlay = false
        pendingLyricDuringDrag = null
        pillDragLockedTextWidthPx = 0
        val v = currentView ?: return
        currentView = null
        runCatching { if (v.layerType != View.LAYER_TYPE_NONE) v.setLayerType(View.LAYER_TYPE_NONE, null) }
        val wm = hostAppContext?.getSystemService(WindowManager::class.java)
        runCatching { wm?.removeViewImmediate(v) }
    }

    private fun removeViewImmediate() {
        mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
        mainHandler.removeCallbacks(mediaTicker)
        mainHandler.removeCallbacks(foregroundSwitchWatcher)
        removeViewOnly()
        userPinnedMediaPackage = null
        userPinnedMediaUntilElapsedMs = 0L
        currentKey = null
        currentState = null
        isCollapsedPill = false
        isDotMode = false
        edgeDockSide = 0
        currentDotIconView = null
        // 保留用户的 mediaPreferCollapsedPill / mediaPreferDotMode 收起偏好：
        // 防止刷短视频切换间隙旧视频短暂停止触发 dismiss 后，下一个视频自动弹出大卡片打扰；
        // 仅在用户主动点击/滑出展开时才重置为 false。
        currentIconView = null
        currentTitleView = null
        currentDetailView = null
        currentPlayPauseBtn = null
        currentLyricBtn = null
        seekBarResetAnimator?.cancel()
        seekBarResetAnimator = null
        currentProgressBar = null
        currentTimeText = null
        currentPillIconView = null
        currentPillText = null
        mediaDurMs = 0L
        mediaPlaying = false
    }

    private fun getSafeTopOffsetPx(ctx: Context, wm: WindowManager): Int {
        val metrics = wm.currentWindowMetrics
        val cutoutTop = metrics.windowInsets.displayCutout?.safeInsetTop ?: 0
        val statusBarTop = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
        val hwNotchTop = SystemPropertyProfile.notchHeightPxFromProp
        val base = maxOf(cutoutTop, statusBarTop, hwNotchTop)
        return (if (base > 0) base else dp(ctx, 32f)) + dp(ctx, 4f)
    }

    private fun dp(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density).toInt()

    private fun formatMediaMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    private fun dismissQuickMenu() {
        mainHandler.removeCallbacks(quickMenuAutoDismissRunnable)
        val qv = quickMenuView ?: return
        quickMenuView = null
        val wm = hostAppContext?.getSystemService(WindowManager::class.java)
        runCatching { wm?.removeViewImmediate(qv) }
    }

    /**
     * 迷你悬浮胶囊 / 小圆点长按跟随式快捷操作栏：
     * 自动紧贴当前胶囊所在坐标弹出（下方空间不足时自动翻转至上方），
     * 让用户单手原地即可完成播控、展开、贴边圆点、打开应用或关闭，无需伸手去摸屏幕顶部。
     */
    private fun showPillQuickMenu(
        ctx: Context,
        st: BannerState,
        anchorCenterX: Int,
        anchorTopY: Int,
        anchorBottomY: Int
    ) {
        dismissQuickMenu()
        val wm = ctx.getSystemService(WindowManager::class.java) ?: return
        val bounds = wm.currentWindowMetrics.bounds
        val screenW = bounds.width()
        val screenH = bounds.height()
        val safeTop = getSafeTopOffsetPx(ctx, wm)

        val bgInt = if (st.notificationKey == "sys_status_snapshot") {
            st.config.resolveSysCapsuleBgColor()
        } else {
            st.config.resolveOverlayBannerBgColor()
        }
        val btnBg = CapsuleConfig.parseColorSafe(st.config.btnBgHex, Color.parseColor("#FF065F46"))
        val accentColor = CapsuleConfig.parseColorSafe(st.config.accentColorHex, Color.parseColor("#FF34D399"))
        val borderColor = Color.argb(120, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))

        val menuRoot = object : LinearLayout(ctx) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    dismissQuickMenu()
                    return true
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 10f), dp(ctx, 8f), dp(ctx, 10f), dp(ctx, 8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 18f).toFloat()
                setColor(bgInt)
                setStroke(dp(ctx, 1f), borderColor)
            }
            elevation = dp(ctx, 12f).toFloat()
        }

        fun resetAutoClose() {
            mainHandler.removeCallbacks(quickMenuAutoDismissRunnable)
            mainHandler.postDelayed(quickMenuAutoDismissRunnable, 4500L)
        }

        fun makeQuickRow(items: List<Triple<String, Int, () -> Unit>>): LinearLayout {
            return LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                items.forEachIndexed { idx, (label, fgColor, action) ->
                    val b = makePillButton(
                        ctx = ctx,
                        label = label,
                        textColor = fgColor,
                        bgColor = if (fgColor == Color.parseColor("#FFFCA5A5")) Color.parseColor("#52EF4444") else btnBg,
                        textSp = 12f,
                        heightDp = 34,
                        padHDp = 10f
                    ) {
                        action()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            if (idx > 0) marginStart = dp(ctx, 6f)
                        }
                    }
                    addView(b)
                }
            }
        }

        // 第一行：如果是媒体胶囊，提供原地播控按钮（点击不关闭菜单，方便连点切歌）
        if (st.isMedia) {
            val playLabel = if (st.mediaPlaying) "暂停" else "播放"
            val mediaItems = when (st.mediaContentType) {
                MediaContentType.VIDEO, MediaContentType.RECORDER -> listOf(
                    Triple("快退", accentColor) {
                        executeAction(ctx, BannerAction("快退", null), currentState ?: st)
                        resetAutoClose()
                    },
                    Triple(playLabel, Color.WHITE) {
                        executeAction(ctx, BannerAction(playLabel, null), currentState ?: st)
                        resetAutoClose()
                    },
                    Triple("快进", accentColor) {
                        executeAction(ctx, BannerAction("快进", null), currentState ?: st)
                        resetAutoClose()
                    }
                )
                MediaContentType.MUSIC -> listOf(
                    Triple("上一曲", accentColor) {
                        executeAction(ctx, BannerAction("上一曲", null), currentState ?: st)
                        resetAutoClose()
                    },
                    Triple(playLabel, Color.WHITE) {
                        executeAction(ctx, BannerAction(playLabel, null), currentState ?: st)
                        resetAutoClose()
                    },
                    Triple("下一曲", accentColor) {
                        executeAction(ctx, BannerAction("下一曲", null), currentState ?: st)
                        resetAutoClose()
                    }
                )
            }
            menuRoot.addView(makeQuickRow(mediaItems))
            val secQuick = resolveSecondaryMediaState(currentState ?: st)
            if (secQuick != null) {
                val secTag = if (secQuick.mediaContentType == MediaContentType.VIDEO) "切视频" else "切音乐"
                val secPlay = if (secQuick.mediaPlaying) "副暂停" else "副播放"
                val secRowItems = when (secQuick.mediaContentType) {
                    MediaContentType.VIDEO -> listOf(
                        Triple(secTag, Color.WHITE) {
                            userPinnedMediaPackage = secQuick.packageName
                            userPinnedMediaUntilElapsedMs = SystemClock.elapsedRealtime() + USER_PIN_MEDIA_LOCK_MS
                            currentState = secQuick
                            currentKey = secQuick.notificationKey
                            dismissQuickMenu()
                            renderCollapsedPill(ctx, secQuick)
                        },
                        Triple("快退", accentColor) {
                            executeAction(ctx, BannerAction("快退", null), secQuick)
                            resetAutoClose()
                        },
                        Triple(secPlay, Color.WHITE) {
                            executeAction(ctx, BannerAction("播放/暂停", null), secQuick)
                            cacheMediaStateByType(secQuick.copy(mediaPlaying = !secQuick.mediaPlaying))
                            resetAutoClose()
                        },
                        Triple("快进", accentColor) {
                            executeAction(ctx, BannerAction("快进", null), secQuick)
                            resetAutoClose()
                        }
                    )
                    else -> listOf(
                        Triple(secTag, Color.WHITE) {
                            userPinnedMediaPackage = secQuick.packageName
                            userPinnedMediaUntilElapsedMs = SystemClock.elapsedRealtime() + USER_PIN_MEDIA_LOCK_MS
                            currentState = secQuick
                            currentKey = secQuick.notificationKey
                            dismissQuickMenu()
                            renderCollapsedPill(ctx, secQuick)
                        },
                        Triple("上一曲", accentColor) {
                            executeAction(ctx, BannerAction("上一曲", null), secQuick)
                            resetAutoClose()
                        },
                        Triple(secPlay, Color.WHITE) {
                            executeAction(ctx, BannerAction("播放/暂停", null), secQuick)
                            cacheMediaStateByType(secQuick.copy(mediaPlaying = !secQuick.mediaPlaying))
                            resetAutoClose()
                        },
                        Triple("下一曲", accentColor) {
                            executeAction(ctx, BannerAction("下一曲", null), secQuick)
                            resetAutoClose()
                        }
                    )
                }
                menuRoot.addView(makeQuickRow(secRowItems).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(ctx, 6f) }
                })
            }
        }

        // 第二行（或单行）：快捷调整按钮（展开 / 贴边圆点 / 打开 / 关闭）
        val dockLabel = if (isDotMode) "迷你条" else "贴边"
        val controlItems = listOf(
            Triple("展开", Color.WHITE) {
                dismissQuickMenu()
                val cur = currentState
                if (cur != null) renderExpandedBanner(ctx, cur)
            },
            Triple(dockLabel, accentColor) {
                dismissQuickMenu()
                val cur = currentState ?: st
                if (isDotMode) {
                    renderCollapsedPill(ctx, cur)
                } else {
                    val side = if (anchorCenterX < screenW / 2) -1 else 1
                    renderFloatingDot(ctx, cur, dockSide = side, customY = anchorTopY)
                }
            },
            Triple("打开", Color.WHITE) {
                dismissQuickMenu()
                openSourceApp(ctx, st.contentIntent, st.packageName)
            },
            Triple("关闭", Color.parseColor("#FFFCA5A5")) {
                dismissQuickMenu()
                removeViewImmediate()
            }
        )
        val ctrlRow = makeQuickRow(controlItems).apply {
            if (st.isMedia) {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(ctx, 6f) }
            }
        }
        menuRoot.addView(ctrlRow)

        // 第三行：位置控制（锁定/解锁位置 防误触 + 一键恢复默认位置）
        val curLockMode = (currentState?.config ?: st.config).pillLockMode
        val posItems = listOf(
            Triple(
                if (curLockMode == CapsuleConfig.PILL_LOCK_GUARD) "解除防误触" else "长按锁",
                if (curLockMode == CapsuleConfig.PILL_LOCK_GUARD) Color.parseColor("#FFFCD34D") else accentColor
            ) {
                dismissQuickMenu()
                setPillLockMode(
                    ctx,
                    if (curLockMode == CapsuleConfig.PILL_LOCK_GUARD) CapsuleConfig.PILL_LOCK_NONE else CapsuleConfig.PILL_LOCK_GUARD
                )
            },
            Triple("穿透锁", Color.parseColor("#FF93C5FD")) {
                dismissQuickMenu()
                setPillLockMode(ctx, CapsuleConfig.PILL_LOCK_PASSTHROUGH)
            },
            Triple("恢复位置", Color.WHITE) {
                dismissQuickMenu()
                val cur = currentState ?: st
                lastDotY = -1
                edgeDockSide = 0
                mediaPreferEdgeDockSide = 0
                val updatedCfg = runCatching {
                    val prefs = com.app.magiccapsule.data.CapsulePrefs(ctx)
                    prefs.load().copy(
                        universalPillAnchor = "below_notch",
                        universalPillOffsetXPx = 0,
                        universalPillOffsetYPx = 0,
                        lockUniversalPillPosition = false,
                        pillLockMode = CapsuleConfig.PILL_LOCK_NONE
                    ).also { prefs.save(it) }
                }.getOrDefault(
                    cur.config.copy(
                        universalPillAnchor = "below_notch",
                        universalPillOffsetXPx = 0,
                        universalPillOffsetYPx = 0,
                        lockUniversalPillPosition = false,
                        pillLockMode = CapsuleConfig.PILL_LOCK_NONE
                    )
                )
                val resetState = cur.copy(config = updatedCfg)
                currentState = resetState
                renderCollapsedPill(ctx, resetState)
                AppLogger.i("Banner", "已一键恢复迷你悬浮胶囊至默认安全位置")
            }
        )
        val posRow = makeQuickRow(posItems).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(ctx, 6f) }
        }
        menuRoot.addView(posRow)

        // 预先测量菜单尺寸，智能跟随胶囊当前位置（下方放不下自动翻转至胶囊上方）
        menuRoot.measure(
            View.MeasureSpec.makeMeasureSpec(screenW - dp(ctx, 24f), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(screenH / 2, View.MeasureSpec.AT_MOST)
        )
        val menuW = menuRoot.measuredWidth.coerceAtLeast(dp(ctx, 180f))
        val menuH = menuRoot.measuredHeight.coerceAtLeast(dp(ctx, 48f))
        val gap = dp(ctx, 8f)
        val marginH = dp(ctx, 12f)

        val placeAbove = (anchorBottomY + gap + menuH) > (screenH - dp(ctx, 32f))
        val targetY = if (placeAbove) {
            (anchorTopY - gap - menuH).coerceAtLeast(safeTop)
        } else {
            (anchorBottomY + gap).coerceAtLeast(safeTop)
        }
        val targetX = (anchorCenterX - menuW / 2).coerceIn(marginH, (screenW - menuW - marginH).coerceAtLeast(marginH))

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = targetX
            y = targetY
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            RenderPowerGovernor.applyOverlayParamsLod(this, ctx, RenderPowerGovernor.RenderLod.BALANCED)
        }

        runCatching {
            val curve = st.config.bannerAnimationCurve
            val linearCurve = RenderPowerGovernor.isLinearCurve(curve)
            menuRoot.alpha = 0f
            if (!linearCurve) {
                menuRoot.scaleX = 0.88f
                menuRoot.scaleY = 0.88f
                menuRoot.translationY = if (placeAbove) dp(ctx, 10f).toFloat() else -dp(ctx, 10f).toFloat()
            }
            wm.addView(menuRoot, lp)
            quickMenuView = menuRoot
            val animMs = SystemPropertyProfile.scaledAnimDurationMs(ctx, if (linearCurve) 130L else 190L)
            if (animMs > 0L) {
                menuRoot.animate().withLayer()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .setDuration(animMs)
                    .setInterpolator(RenderPowerGovernor.resolveEnterInterpolator(curve))
                    .start()
            } else {
                menuRoot.alpha = 1f
                menuRoot.scaleX = 1f
                menuRoot.scaleY = 1f
                menuRoot.translationY = 0f
            }
            resetAutoClose()
            AppLogger.d("Banner", "长按弹出跟随式快捷按钮栏 x=$targetX y=$targetY above=$placeAbove isMedia=${st.isMedia}")
        }.onFailure { e ->
            AppLogger.e("Banner", "跟随式快捷按钮栏 addView 失败", e)
        }
    }

    private fun beginOverlayDrag(view: View) {
        dismissQuickMenu()
        if (!isUserDraggingOverlay) {
            isUserDraggingOverlay = true
            pendingLyricDuringDrag = null
            seekBarResetAnimator?.cancel()
            // 1. 不再强制 LAYER_TYPE_HARDWARE（避免歌词更新时销毁重建离屏 FBO 纹理导致卡顿），依赖 Android 12+ 原生 GPU RenderNode
            // 2. 迷你态锁定当前 TextView 精确像素宽度，让拖拽期间歌词实时刷新走零 relayout / 零 Surface 重分配快路径
            runCatching {
                if (isCollapsedPill) {
                    currentPillText?.let { tv ->
                        val wNow = tv.width
                        if (wNow > 0 && pillDragLockedTextWidthPx == 0) {
                            pillDragLockedTextWidthPx = wNow
                            pillDragSavedMaxWidthPx = tv.maxWidth
                            tv.minWidth = wNow
                            tv.maxWidth = wNow
                            val tvLp = tv.layoutParams
                            if (tvLp != null && tvLp.width != wNow) {
                                tvLp.width = wNow
                                tv.layoutParams = tvLp
                            }
                        }
                    }
                }
                val ctxNow = hostAppContext
                val wm = ctxNow?.getSystemService(WindowManager::class.java)
                val lpNow = view.layoutParams as? WindowManager.LayoutParams
                if (ctxNow != null && wm != null && lpNow != null && view.isAttachedToWindow) {
                    RenderPowerGovernor.applyOverlayParamsLod(lpNow, ctxNow, RenderPowerGovernor.RenderLod.HIGH_FPS)
                    wm.updateViewLayout(view, lpNow)
                }
            }
        }
    }

    private fun endOverlayDrag(view: View) {
        if (isUserDraggingOverlay) {
            isUserDraggingOverlay = false
            val unlockedPillWidth = pillDragLockedTextWidthPx > 0
            if (unlockedPillWidth) {
                pillDragLockedTextWidthPx = 0
                runCatching {
                    currentPillText?.let { tv ->
                        tv.minWidth = 0
                        tv.maxWidth = pillDragSavedMaxWidthPx
                        val tvLp = tv.layoutParams
                        if (tvLp != null && tvLp.width != ViewGroup.LayoutParams.WRAP_CONTENT) {
                            tvLp.width = ViewGroup.LayoutParams.WRAP_CONTENT
                            tv.layoutParams = tvLp
                        }
                        tv.requestLayout()
                    }
                }
            }
            val pending = pendingLyricDuringDrag
            pendingLyricDuringDrag = null
            val stNow = currentState
            if (pending != null && stNow != null && !isDotMode && currentView != null && currentKey == pending.first) {
                if (isCollapsedPill) {
                    currentPillText?.text = buildPillTitle(stNow)
                } else {
                    currentDetailView?.text = pending.second
                }
            }
            // 拖拽与惯性滑行结束后：交还系统 LTPO 刷新率（preferredRefreshRate = 0f）并合并一帧 VSync 同步最新宽度
            runCatching {
                val ctxNow = hostAppContext
                val wm = ctxNow?.getSystemService(WindowManager::class.java)
                val lpNow = view.layoutParams as? WindowManager.LayoutParams
                if (ctxNow != null && wm != null && lpNow != null && view.isAttachedToWindow) {
                    RenderPowerGovernor.applyOverlayParamsLod(lpNow, ctxNow, RenderPowerGovernor.RenderLod.IDLE_LOW_POWER)
                    if (unlockedPillWidth || pending != null) {
                        view.requestLayout()
                        Choreographer.getInstance().postFrameCallback {
                            if (view.isAttachedToWindow && !isUserDraggingOverlay) {
                                runCatching { wm.updateViewLayout(view, lpNow) }
                            }
                        }
                    } else {
                        wm.updateViewLayout(view, lpNow)
                    }
                }
            }
        }
    }

    private class SwipeableOverlayLayout(
        private val ctx: Context,
        private val isPill: Boolean,
        private val isDot: Boolean = false
    ) : LinearLayout(ctx) {
        private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop
        private val swipeThresholdPx = maxOf(touchSlop * 1.8f, dp(ctx, 18f).toFloat())
        private val buttonSwipeThresholdPx = maxOf(touchSlop * 3.0f, dp(ctx, 34f).toFloat())
        private var downRawX = 0f
        private var downRawY = 0f
        private var initLpX = 0
        private var initLpY = 0
        // 0 = none, 1 = horizontal swipe, 2 = vertical (upward->dot/dismiss), 3 = pill/dot free drag, 4 = edge-dot slide-out
        private var dragMode = 0
        private var movedBeyondSlop = false
        private var startedOnBtn = false
        private var lastDragIpcElapsedMs = 0L
        private var pendingDragX = 0
        private var pendingDragY = 0
        private var hasPendingDragFrame = false
        private var vsyncDragScheduled = false
        private var cachedWm: WindowManager? = null
        private var dragScreenW = 1080
        private var dragScreenH = 2400
        private var dragMinTopY = 0
        private var dragMaxTopY = 1800
        private var dragMaxOffsetX = 480
        private var velocityTracker: VelocityTracker? = null
        private var isInertialGliding = false
        private var glideX = 0f
        private var glideY = 0f
        private var glideVx = 0f
        private var glideVy = 0f
        private var glideLastFrameNs = 0L

        private val vsyncDragCallback = Choreographer.FrameCallback {
            vsyncDragScheduled = false
            if (!hasPendingDragFrame || !isAttachedToWindow) return@FrameCallback
            hasPendingDragFrame = false
            val wm = cachedWm ?: ctx.getSystemService(WindowManager::class.java) ?: return@FrameCallback
            val lp = layoutParams as? WindowManager.LayoutParams ?: return@FrameCallback
            if (lp.x != pendingDragX || lp.y != pendingDragY) {
                lp.x = pendingDragX
                lp.y = pendingDragY
                runCatching { wm.updateViewLayout(this, lp) }
            }
        }

        private val inertialGlideCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!isInertialGliding || !isAttachedToWindow) {
                    isInertialGliding = false
                    return
                }
                val wm = cachedWm ?: ctx.getSystemService(WindowManager::class.java)
                val lp = layoutParams as? WindowManager.LayoutParams
                if (wm == null || lp == null) {
                    isInertialGliding = false
                    endOverlayDrag(this@SwipeableOverlayLayout)
                    return
                }
                val dt = if (glideLastFrameNs == 0L) 0.008f else ((frameTimeNanos - glideLastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.033f)
                glideLastFrameNs = frameTimeNanos

                // 苹果风指数阻尼惯性滑行：高初速丝滑延展，触边柔和收束，120Hz 满帧跟手
                val decay = exp(-dt * 8.2f)
                glideVx *= decay
                glideVy *= decay

                var nextX = glideX + glideVx * dt
                var nextY = glideY + glideVy * dt

                if (isDot && edgeDockSide != 0) {
                    nextX = lp.x.toFloat()
                    glideVx = 0f
                } else {
                    val minX = -dragMaxOffsetX.toFloat()
                    val maxX = dragMaxOffsetX.toFloat()
                    if (nextX <= minX) {
                        nextX = minX
                        glideVx = 0f
                    } else if (nextX >= maxX) {
                        nextX = maxX
                        glideVx = 0f
                    }
                }
                val minY = dragMinTopY.toFloat()
                val maxY = dragMaxTopY.toFloat()
                if (nextY <= minY) {
                    nextY = minY
                    glideVy = 0f
                } else if (nextY >= maxY) {
                    nextY = maxY
                    glideVy = 0f
                }

                glideX = nextX
                glideY = nextY
                val ix = nextX.toInt()
                val iy = nextY.toInt()
                if (lp.x != ix || lp.y != iy) {
                    lp.x = ix
                    lp.y = iy
                    if (isDot && edgeDockSide != 0) lastDotY = iy
                    runCatching { wm.updateViewLayout(this@SwipeableOverlayLayout, lp) }
                }

                if (hypot(glideVx.toDouble(), glideVy.toDouble()) < 32.0) {
                    isInertialGliding = false
                    finishPillDragSettle(wm, lp)
                } else {
                    Choreographer.getInstance().postFrameCallback(this)
                }
            }
        }

        private fun cancelInertialGlide() {
            if (isInertialGliding) {
                isInertialGliding = false
                runCatching { Choreographer.getInstance().removeFrameCallback(inertialGlideCallback) }
            }
        }

        private fun startInertialGlide(startX: Float, startY: Float, vx: Float, vy: Float) {
            cancelInertialGlide()
            isInertialGliding = true
            glideX = startX
            glideY = startY
            glideVx = vx
            glideVy = vy
            glideLastFrameNs = 0L
            Choreographer.getInstance().postFrameCallback(inertialGlideCallback)
        }

        private fun finishPillDragSettle(wm: WindowManager, lp: WindowManager.LayoutParams) {
            val stNow = currentState
            val curve = activeCurve()
            val linearCurve = RenderPowerGovernor.isLinearCurve(curve)
            val snapMs = SystemPropertyProfile.scaledAnimDurationMs(ctx, if (linearCurve) 150L else 210L)
            endOverlayDrag(this)
            if (stNow == null || !isAttachedToWindow) return
            val edgeMargin = dp(ctx, 34f)
            if (isDot && edgeDockSide != 0) {
                lastDotY = lp.y
                animate().scaleX(1f).scaleY(1f).alpha(0.88f)
                    .setDuration(snapMs.coerceAtLeast(1L))
                    .setInterpolator(RenderPowerGovernor.resolveSnapBackInterpolator(curve))
                    .start()
                return
            }
            val centerX = dragScreenW / 2 + lp.x
            val leftEdgeDist = centerX - width / 2
            val rightEdgeDist = dragScreenW - (centerX + width / 2)
            when {
                leftEdgeDist <= edgeMargin -> {
                    renderFloatingDot(ctx, stNow, dockSide = -1, customY = lp.y)
                }
                rightEdgeDist <= edgeMargin -> {
                    renderFloatingDot(ctx, stNow, dockSide = 1, customY = lp.y)
                }
                else -> {
                    val deltaY = (lp.y - dragMinTopY).coerceIn(-120, 600)
                    val deltaX = lp.x.coerceIn(-480, 480)
                    if (isPill) {
                        val updatedCfg = stNow.config.copy(
                            universalPillOffsetXPx = deltaX,
                            universalPillOffsetYPx = deltaY
                        )
                        currentState = currentState?.copy(config = updatedCfg)
                        // 异步落盘，彻底消除松手瞬间主线程 SharedPreferences 写入卡顿
                        val appCtx = ctx.applicationContext
                        SoCThreadPools.monitorIoExecutor.execute {
                            runCatching {
                                val prefs = com.app.magiccapsule.data.CapsulePrefs(appCtx)
                                prefs.save(
                                    prefs.load().copy(
                                        universalPillOffsetXPx = deltaX,
                                        universalPillOffsetYPx = deltaY
                                    )
                                )
                            }
                        }
                    }
                    animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(snapMs.coerceAtLeast(1L))
                        .setInterpolator(RenderPowerGovernor.resolveSnapBackInterpolator(curve))
                        .start()
                }
            }
        }

        private fun recycleVelocityTracker() {
            velocityTracker?.recycle()
            velocityTracker = null
        }

        override fun onDetachedFromWindow() {
            cancelInertialGlide()
            if (vsyncDragScheduled) {
                vsyncDragScheduled = false
                runCatching { Choreographer.getInstance().removeFrameCallback(vsyncDragCallback) }
            }
            recycleVelocityTracker()
            super.onDetachedFromWindow()
        }

        private fun scheduleVsyncDragCommit() {
            if (!vsyncDragScheduled) {
                vsyncDragScheduled = true
                Choreographer.getInstance().postFrameCallback(vsyncDragCallback)
            }
        }
        private var longPressTriggered = false
        private fun isGuardLocked(): Boolean =
            currentState?.config?.pillLockMode == CapsuleConfig.PILL_LOCK_GUARD

        private var tapCount = 0
        private var lastTapUpElapsedMs = 0L
        private val singleTapCommitRunnable = Runnable {
            tapCount = 0
            if (isAttachedToWindow && !isGuardLocked() && !longPressTriggered) {
                performClick()
            }
        }

        private val pillLongPressRunnable = Runnable {
            if ((isPill || isDot) && !movedBeyondSlop && dragMode == 0 && isAttachedToWindow) {
                longPressTriggered = true
                tapCount = 0
                mainHandler.removeCallbacks(singleTapCommitRunnable)
                runCatching { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
                if (isGuardLocked()) {
                    // 长按 550ms 一键解锁（不修改 scaleX/scaleY，防止 SurfaceFlinger 缓存偏移导致歌词错位）
                    setPillLockMode(ctx, CapsuleConfig.PILL_LOCK_NONE)
                } else {
                    // 长按 550ms 一键上防误触锁（不再与快捷菜单冲突）
                    dismissQuickMenu()
                    setPillLockMode(ctx, CapsuleConfig.PILL_LOCK_GUARD)
                }
            }
        }

        private fun activeCurve(): String =
            currentState?.config?.bannerAnimationCurve ?: CapsuleConfig.ANIM_CURVE_NONLINEAR_SPRING

        private fun isInsideBtn(v: View, rawX: Float, rawY: Float): Boolean {
            if (v.tag == "banner_action_btn" && v.visibility == View.VISIBLE) {
                val loc = IntArray(2)
                v.getLocationOnScreen(loc)
                return rawX >= loc[0] && rawX <= loc[0] + v.width && rawY >= loc[1] && rawY <= loc[1] + v.height
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (isInsideBtn(v.getChildAt(i), rawX, rawY)) return true
                }
            }
            return false
        }

        private fun captureInitialLayoutCoords() {
            val lp = layoutParams as? WindowManager.LayoutParams
            initLpX = lp?.x ?: 0
            initLpY = lp?.y ?: 0
            val wm = cachedWm ?: ctx.getSystemService(WindowManager::class.java)?.also { cachedWm = it }
            if (wm != null) {
                val bounds = wm.currentWindowMetrics.bounds
                dragScreenW = bounds.width().coerceAtLeast(320)
                dragScreenH = bounds.height().coerceAtLeast(480)
                dragMinTopY = getSafeTopOffsetPx(ctx, wm)
                dragMaxTopY = (dragScreenH - height - dp(ctx, 24f)).coerceAtLeast(dragMinTopY)
                dragMaxOffsetX = (dragScreenW / 2 - width / 2).coerceAtLeast(60)
            }
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelInertialGlide()
                    recycleVelocityTracker()
                    velocityTracker = VelocityTracker.obtain().apply {
                        val copy = MotionEvent.obtain(ev)
                        copy.setLocation(ev.rawX, ev.rawY)
                        addMovement(copy)
                        copy.recycle()
                    }
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    dragMode = 0
                    movedBeyondSlop = false
                    startedOnBtn = isInsideBtn(this, ev.rawX, ev.rawY)
                    captureInitialLayoutCoords()
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.let { vt ->
                        val copy = MotionEvent.obtain(ev)
                        copy.setLocation(ev.rawX, ev.rawY)
                        vt.addMovement(copy)
                        copy.recycle()
                    }
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        movedBeyondSlop = true
                        mainHandler.removeCallbacks(pillLongPressRunnable)
                    }
                    val th = if (startedOnBtn) buttonSwipeThresholdPx else swipeThresholdPx
                    if (isDot || isPill) {
                        if (abs(dx) > touchSlop * 1.3f || abs(dy) > touchSlop * 1.3f) {
                            val nextMode = resolveCompactDragMode(dx, dy)
                            if (nextMode != 0) {
                                dragMode = nextMode
                                mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
                                return true
                            }
                        }
                    } else {
                        if (abs(dx) > th && abs(dx) >= abs(dy) * 1.25f) {
                            dragMode = 1
                            mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
                            return true
                        }
                        if (abs(dy) > th && abs(dy) > abs(dx) * 1.15f) {
                            dragMode = 2
                            mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragMode = 0
                    startedOnBtn = false
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        private fun isPositionLocked(): Boolean =
            currentState?.config?.lockUniversalPillPosition == true

        private fun resolveCompactDragMode(dx: Float, dy: Float): Int {
            if (isGuardLocked()) return 0
            if (isDot) {
                // 边缘停靠小圆点：向屏幕内侧横向滑出 -> 直接展开；上下拖动 -> 沿边缘移动
                if (edgeDockSide == -1 && dx > touchSlop * 2.0f && abs(dx) > abs(dy) * 1.6f) return 4
                if (edgeDockSide == 1 && dx < -touchSlop * 2.0f && abs(dx) > abs(dy) * 1.6f) return 4
                // 顶部悬浮小圆点：明显下拉 -> 展开卡片
                if (edgeDockSide == 0 && dy > touchSlop * 1.8f && abs(dy) > abs(dx) * 1.4f) return 4
            }
            if (isPositionLocked()) return 0
            return 3
        }

        override fun performClick(): Boolean = super.performClick()

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val curve = activeCurve()
            val linearCurve = RenderPowerGovernor.isLinearCurve(curve)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    dragMode = 0
                    movedBeyondSlop = false
                    longPressTriggered = false
                    mainHandler.removeCallbacks(pillLongPressRunnable)
                    if (isPill || isDot) {
                        mainHandler.postDelayed(pillLongPressRunnable, PILL_LONG_PRESS_LOCK_MS)
                    }
                    captureInitialLayoutCoords()
                    if (!linearCurve && !isGuardLocked()) {
                        animate().scaleX(0.96f).scaleY(0.96f).setDuration(80L).start()
                    }
                    if (!isGuardLocked()) alpha = 0.94f
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        movedBeyondSlop = true
                        mainHandler.removeCallbacks(pillLongPressRunnable)
                    }
                    if (dragMode == 0) {
                        if (isDot || isPill) {
                            if (abs(dx) > touchSlop * 1.3f || abs(dy) > touchSlop * 1.3f) {
                                dragMode = resolveCompactDragMode(dx, dy)
                                mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
                            }
                        } else {
                            if (abs(dx) > swipeThresholdPx && abs(dx) >= abs(dy) * 1.25f) {
                                dragMode = 1
                                mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
                            } else if (abs(dy) > swipeThresholdPx && abs(dy) > abs(dx) * 1.15f) {
                                dragMode = 2
                                mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
                            }
                        }
                    }
                    when (dragMode) {
                        1 -> {
                            beginOverlayDrag(this)
                            translationX = dx
                            val w = width.coerceAtLeast(1).toFloat()
                            alpha = (1f - abs(dx) / (w * 0.85f)).coerceIn(0.15f, 1f)
                            return true
                        }
                        2 -> {
                            beginOverlayDrag(this)
                            if (dy < 0f) {
                                translationY = dy
                                val h = height.coerceAtLeast(dp(ctx, 72f)).toFloat()
                                val ratio = (abs(dy) / (h * 1.15f)).coerceIn(0f, 1f)
                                alpha = (1f - ratio * 0.65f).coerceIn(0.28f, 1f)
                                if (!linearCurve) {
                                    val sc = (1f - ratio * 0.14f).coerceIn(0.84f, 1f)
                                    scaleX = sc
                                    scaleY = sc
                                }
                            } else {
                                translationY = dy * 0.22f
                            }
                            return true
                        }
                        4 -> {
                            beginOverlayDrag(this)
                            // 边缘小圆点向内侧滑出 / 顶部圆点下拉跟手预览
                            if (edgeDockSide == -1) translationX = dx.coerceIn(0f, dp(ctx, 64f).toFloat())
                            else if (edgeDockSide == 1) translationX = dx.coerceIn(-dp(ctx, 64f).toFloat(), 0f)
                            else translationY = dy.coerceIn(0f, dp(ctx, 56f).toFloat())
                            alpha = 1f
                            return true
                        }
                        3 -> {
                            beginOverlayDrag(this)
                            val lp = layoutParams as? WindowManager.LayoutParams
                            if (lp != null && isAttachedToWindow) {
                                if (isDot && edgeDockSide != 0) {
                                    pendingDragX = lp.x
                                    pendingDragY = (initLpY + dy.toInt()).coerceIn(dragMinTopY, dragMaxTopY)
                                    lastDotY = pendingDragY
                                } else {
                                    pendingDragX = (initLpX + dx.toInt()).coerceIn(-dragMaxOffsetX, dragMaxOffsetX)
                                    pendingDragY = (initLpY + dy.toInt()).coerceIn(dragMinTopY, dragMaxTopY)
                                }
                                hasPendingDragFrame = true
                                scheduleVsyncDragCommit()
                            }
                            return true
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(pillLongPressRunnable)
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    var releaseVx = 0f
                    var releaseVy = 0f
                    velocityTracker?.let { vt ->
                        val copy = MotionEvent.obtain(ev)
                        copy.setLocation(ev.rawX, ev.rawY)
                        vt.addMovement(copy)
                        copy.recycle()
                        vt.computeCurrentVelocity(1000, 4800f)
                        releaseVx = vt.xVelocity
                        releaseVy = vt.yVelocity
                    }
                    recycleVelocityTracker()
                    if (dragMode == 3) {
                        val wmUp = cachedWm ?: ctx.getSystemService(WindowManager::class.java)
                        val lpUp = layoutParams as? WindowManager.LayoutParams
                        if (wmUp != null && lpUp != null && isAttachedToWindow) {
                            if (isDot && edgeDockSide != 0) {
                                lpUp.y = (initLpY + dy.toInt()).coerceIn(dragMinTopY, dragMaxTopY)
                                lastDotY = lpUp.y
                            } else {
                                lpUp.x = (initLpX + dx.toInt()).coerceIn(-dragMaxOffsetX, dragMaxOffsetX)
                                lpUp.y = (initLpY + dy.toInt()).coerceIn(dragMinTopY, dragMaxTopY)
                            }
                            runCatching { wmUp.updateViewLayout(this, lpUp) }
                            val effVx = if (isDot && edgeDockSide != 0) 0f else releaseVx
                            val effVy = releaseVy
                            val speed = hypot(effVx.toDouble(), effVy.toDouble())
                            if (!linearCurve && speed > 220.0) {
                                // 进入 120Hz 苹果风指数阻尼惯性滑行（期间保持高刷与锁定宽度，歌词照常刷新 0 卡顿）
                                dragMode = 0
                                startInertialGlide(lpUp.x.toFloat(), lpUp.y.toFloat(), effVx, effVy)
                                return true
                            }
                            dragMode = 0
                            finishPillDragSettle(wmUp, lpUp)
                            return true
                        }
                    }
                    endOverlayDrag(this)
                    val exitMs = SystemPropertyProfile.scaledAnimDurationMs(ctx, if (linearCurve) 150L else 185L)
                    val snapMs = SystemPropertyProfile.scaledAnimDurationMs(ctx, if (linearCurve) 160L else 230L)
                    when (dragMode) {
                        1 -> {
                            val w = width.coerceAtLeast(1).toFloat()
                            if (abs(dx) > w * 0.26f) {
                                val targetX = if (dx > 0f) w * 1.15f else -w * 1.15f
                                animate().translationX(targetX).alpha(0f)
                                    .setDuration(exitMs.coerceAtLeast(1L))
                                    .setInterpolator(RenderPowerGovernor.resolveExitInterpolator(curve))
                                    .withEndAction { finishCurrentBannerOrResumeInterrupt() }.start()
                            } else {
                                snapBack(snapMs, curve)
                            }
                            dragMode = 0
                            return true
                        }
                        2 -> {
                            val h = height.coerceAtLeast(dp(ctx, 72f)).toFloat()
                            val dismissThreshold = maxOf(h * 0.26f, dp(ctx, 32f).toFloat())
                            val stNow = currentState
                            if (dy < -dismissThreshold) {
                                val shrinkToDot = stNow != null && (stNow.isMedia || stNow.collapsibleToPill)
                                val targetY = if (shrinkToDot) -dp(ctx, 28f).toFloat() else -(h + dp(ctx, 44f).toFloat())
                                val anim = animate().translationY(targetY).alpha(0f)
                                    .setDuration(exitMs.coerceAtLeast(1L))
                                    .setInterpolator(RenderPowerGovernor.resolveExitInterpolator(curve))
                                if (!linearCurve) {
                                    anim.scaleX(if (shrinkToDot) 0.55f else 0.92f)
                                        .scaleY(if (shrinkToDot) 0.55f else 0.92f)
                                }
                                anim.withEndAction {
                                    if (shrinkToDot && stNow != null) {
                                        // 上滑收起为悬浮小圆点，彻底避免销毁媒体拦截或反复弹窗冲突
                                        renderFloatingDot(ctx, stNow, dockSide = 0)
                                    } else {
                                        finishCurrentBannerOrResumeInterrupt()
                                    }
                                }.start()
                            } else {
                                snapBack(snapMs, curve)
                            }
                            dragMode = 0
                            return true
                        }
                        4 -> {
                            // 边缘小圆点向内滑出 / 顶部圆点下拉 -> 展开卡片
                            val slideOutOk = when (edgeDockSide) {
                                -1 -> dx > dp(ctx, 38f)
                                1 -> dx < -dp(ctx, 38f)
                                else -> dy > dp(ctx, 34f)
                            }
                            if (slideOutOk) {
                                currentState?.let {
                    mediaPreferCollapsedPill = false
                    mediaPreferDotMode = false
                    renderExpandedBanner(ctx, it)
                }
                            } else {
                                snapBack(snapMs, curve)
                            }
                            dragMode = 0
                            return true
                        }
                        3 -> {
                            val lp = layoutParams as? WindowManager.LayoutParams
                            val wm = ctx.getSystemService(WindowManager::class.java)
                            val stNow = currentState
                            if (lp != null && wm != null && stNow != null) {
                                val bounds = wm.currentWindowMetrics.bounds
                                val screenW = bounds.width()
                                val edgeMargin = dp(ctx, 34f)
                                if (isDot && edgeDockSide != 0) {
                                    // 贴边小圆点已记忆最新垂直高度，轻弹回位
                                    lastDotY = lp.y
                                    animate().scaleX(1f).scaleY(1f).alpha(0.88f)
                                        .setDuration(snapMs.coerceAtLeast(1L))
                                        .setInterpolator(RenderPowerGovernor.resolveSnapBackInterpolator(curve))
                                        .start()
                                } else {
                                    val centerX = screenW / 2 + lp.x
                                    val leftEdgeDist = centerX - width / 2
                                    val rightEdgeDist = screenW - (centerX + width / 2)
                                    when {
                                        leftEdgeDist <= edgeMargin -> {
                                            // 拖到左边缘：自动吸附停靠为左侧贴边小圆点
                                            renderFloatingDot(ctx, stNow, dockSide = -1, customY = lp.y)
                                        }
                                        rightEdgeDist <= edgeMargin -> {
                                            // 拖到右边缘：自动吸附停靠为右侧贴边小圆点
                                            renderFloatingDot(ctx, stNow, dockSide = 1, customY = lp.y)
                                        }
                                        else -> {
                                            val safeTop = getSafeTopOffsetPx(ctx, wm)
                                            val deltaY = (lp.y - safeTop).coerceIn(-120, 600)
                                            val deltaX = lp.x.coerceIn(-480, 480)
                                            if (isPill) {
                                                runCatching {
                                                    val prefs = com.app.magiccapsule.data.CapsulePrefs(ctx)
                                                    val updatedCfg = prefs.load().copy(
                                                        universalPillOffsetXPx = deltaX,
                                                        universalPillOffsetYPx = deltaY
                                                    )
                                                    prefs.save(updatedCfg)
                                                    currentState = currentState?.copy(config = updatedCfg)
                                                }
                                            }
                                            animate().scaleX(1f).scaleY(1f).alpha(1f)
                                                .setDuration(snapMs.coerceAtLeast(1L))
                                                .setInterpolator(RenderPowerGovernor.resolveSnapBackInterpolator(curve))
                                                .start()
                                        }
                                    }
                                }
                            }
                            dragMode = 0
                            return true
                        }
                        else -> {
                            mainHandler.removeCallbacks(pillLongPressRunnable)
                            alpha = if (isDot && edgeDockSide != 0) 0.88f else 1f
                            animate().scaleX(1f).scaleY(1f).setDuration(90L).start()
                            if (!movedBeyondSlop && !longPressTriggered && !isGuardLocked()) {
                                if (isPill || isDot) {
                                    val nowTap = SystemClock.elapsedRealtime()
                                    if (tapCount >= 1 && (nowTap - lastTapUpElapsedMs) <= PILL_DOUBLE_TAP_WINDOW_MS) {
                                        // 连续点击（双击）：唤出跟随式快捷菜单，彻底与长按上/解锁解耦
                                        mainHandler.removeCallbacks(singleTapCommitRunnable)
                                        tapCount = 0
                                        lastTapUpElapsedMs = 0L
                                        runCatching { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
                                        val loc = IntArray(2)
                                        getLocationOnScreen(loc)
                                        val centerX = loc[0] + width / 2
                                        val topY = loc[1]
                                        val bottomY = loc[1] + height
                                        currentState?.let { st ->
                                            showPillQuickMenu(ctx, st, centerX, topY, bottomY)
                                        }
                                    } else {
                                        tapCount = 1
                                        lastTapUpElapsedMs = nowTap
                                        mainHandler.removeCallbacks(singleTapCommitRunnable)
                                        mainHandler.postDelayed(singleTapCommitRunnable, PILL_DOUBLE_TAP_WINDOW_MS)
                                    }
                                } else {
                                    performClick()
                                }
                            }
                            longPressTriggered = false
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    cancelInertialGlide()
                    recycleVelocityTracker()
                    mainHandler.removeCallbacks(pillLongPressRunnable)
                    mainHandler.removeCallbacks(singleTapCommitRunnable)
                    tapCount = 0
                    longPressTriggered = false
                    endOverlayDrag(this)
                    val snapMs = SystemPropertyProfile.scaledAnimDurationMs(ctx, if (linearCurve) 150L else 210L)
                    snapBack(snapMs, curve)
                    dragMode = 0
                    movedBeyondSlop = false
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }

        private fun snapBack(durationMs: Long, curve: String) {
            animate()
                .translationX(0f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(if (isDot && edgeDockSide != 0) 0.88f else 1f)
                .setDuration(durationMs.coerceAtLeast(1L))
                .setInterpolator(RenderPowerGovernor.resolveSnapBackInterpolator(curve))
                .start()
            if (!isPill && !isDot) {
                mainHandler.removeCallbacks(autoCollapseOrDismissRunnable)
                mainHandler.postDelayed(autoCollapseOrDismissRunnable, currentDurationMs)
            }
        }
    }
}
