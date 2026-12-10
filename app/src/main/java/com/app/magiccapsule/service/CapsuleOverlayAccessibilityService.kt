package com.app.magiccapsule.service

import android.accessibilityservice.AccessibilityService
import android.app.ActivityOptions
import android.app.PendingIntent
import android.os.Build
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.media.AudioManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.AccelerateInterpolator
import android.transition.ChangeBounds
import android.transition.TransitionManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.content.res.ColorStateList
import android.os.SystemClock
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.app.magiccapsule.R
import com.app.magiccapsule.crash.AppLogger
import com.app.magiccapsule.data.CapsulePrefs
import com.app.magiccapsule.model.CapsuleConfig
import com.app.magiccapsule.service.media.MediaCommandRouter
import com.app.magiccapsule.service.overlay.LiquidGlassOpticalEngine
import android.os.PowerManager
import com.app.magiccapsule.service.overlay.OverlaySurfaceStyleRenderer
import com.app.magiccapsule.service.overlay.CurvedEdgeVolumeTriggerController
import com.app.magiccapsule.service.overlay.VolumeOverlayController
import com.app.magiccapsule.service.overlay.PendingIntentLauncher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class BannerAction(
    val title: String,
    val intent: PendingIntent?,
    val hasRemoteInput: Boolean = false,
    val isPositive: Boolean = false,
    val isDestructive: Boolean = false
)

/**
 * 方案一：极简无障碍置顶层服务（TYPE_ACCESSIBILITY_OVERLAY）
 * - 支持左右滑动顺滑滑掉横幅（使用 onInterceptTouchEvent + scaledTouchSlop，不与内部按钮点击冲突）
 * - 自动读取并渲染通知自带的交互按钮（Notification.actions），点击直接执行原通知 PendingIntent
 * - 支持用户自定义上下偏移 (px)、上下内边距 (px)、独立横幅颜色、不透明度与左侧通知/应用图标
 */
class CapsuleOverlayAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        private var instance: CapsuleOverlayAccessibilityService? = null

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()

        private val _lastOverlayStatus = MutableStateFlow("尚未触发顶层横幅")
        val lastOverlayStatus: StateFlow<String> = _lastOverlayStatus.asStateFlow()

        fun performBackAction(): Boolean {
            return runCatching {
                instance?.performGlobalAction(GLOBAL_ACTION_BACK) == true
            }.getOrDefault(false)
        }

        /**
         * 通过无障碍手势在精确屏幕坐标重放一次 12ms 点击，用于曲面侧边热区单击穿透下方 App 控件。
         */
        fun performTapAt(x: Float, y: Float, onComplete: (() -> Unit)? = null): Boolean {
            val svc = instance
            if (svc == null) {
                AppLogger.w("EdgeVol", "performTapAt 失败：无障碍服务未连接(instance=null)")
                return false
            }
            if (x < 0f || y < 0f) return false
            val caps = svc.serviceInfo?.capabilities ?: 0
            val canGesture = (caps and android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0
            return runCatching {
                // MagicOS/部分 Android 14 ROM 会忽略零长度单点 moveTo Path，补 0.5px 微位移 + 25ms 点击确保 100% 识别
                val path = android.graphics.Path().apply {
                    moveTo(x, y)
                    lineTo(x + 0.5f, y + 0.5f)
                }
                // 40ms 模拟真实手指按压时长，避免输入框/软键盘(IME)防误触逻辑吞掉首击
                val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, 40L)
                val gesture = android.accessibilityservice.GestureDescription.Builder()
                    .addStroke(stroke)
                    .build()
                val cb = object : android.accessibilityservice.AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                        AppLogger.i("EdgeVol", "performTapAt(${x.toInt()},${y.toInt()}) 手势完成")
                        onComplete?.invoke()
                    }
                    override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                        AppLogger.w("EdgeVol", "performTapAt(${x.toInt()},${y.toInt()}) 手势被系统取消")
                        onComplete?.invoke()
                    }
                }
                val ok = svc.dispatchGesture(gesture, cb, null)
                AppLogger.i("EdgeVol", "performTapAt(${x.toInt()},${y.toInt()}) canGesture=$canGesture dispatched=$ok")
                ok
            }.onFailure { e ->
                AppLogger.e("EdgeVol", "performTapAt 异常：${e.message}", e)
            }.getOrDefault(false)
        }

        private val holdHandler = Handler(Looper.getMainLooper())
        private var holdActive: Boolean = false
        private var holdStroke: android.accessibilityservice.GestureDescription.StrokeDescription? = null
        private var holdX: Float = 0f
        private var holdY: Float = 0f
        private var holdStartedAtMs: Long = 0L
        private var holdOnFinished: (() -> Unit)? = null

        /**
         * 实时长按透传（用于 B 站/抖音等短视频右边缘长按倍速）：
         * 通过 API 26+ StrokeDescription(willContinue=true) + continueStroke 链式保持按压，
         * 手指不松开就一直保持倍速，松手瞬间立即派发 willContinue=false 抬起结束。
         */
        fun startLongPressHoldAt(x: Float, y: Float, onFinished: (() -> Unit)? = null): Boolean {
            val svc = instance ?: return false
            if (x < 0f || y < 0f) return false
            holdHandler.post {
                endLongPressHoldInternal(notify = false)
                holdActive = true
                holdX = x
                holdY = y
                holdStartedAtMs = SystemClock.elapsedRealtime()
                holdOnFinished = onFinished
                dispatchNextHoldSegment(svc, isFirst = true)
            }
            return true
        }

        fun endLongPressHold() {
            holdHandler.post {
                endLongPressHoldInternal(notify = true)
            }
        }

        private fun dispatchNextHoldSegment(svc: CapsuleOverlayAccessibilityService, isFirst: Boolean) {
            if (!holdActive) return
            // 安全兜底：最长连续按压 60 秒自动释放，防止极端异常卡死指针
            if (SystemClock.elapsedRealtime() - holdStartedAtMs > 60_000L) {
                endLongPressHoldInternal(notify = true)
                return
            }
            runCatching {
                val path = android.graphics.Path().apply {
                    moveTo(holdX, holdY)
                    lineTo(holdX + 0.5f, holdY + 0.5f)
                }
                val segDur = 360L
                val nextStroke = if (isFirst || holdStroke == null) {
                    android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, segDur, true)
                } else {
                    holdStroke!!.continueStroke(path, 0L, segDur, true)
                }
                holdStroke = nextStroke
                val gesture = android.accessibilityservice.GestureDescription.Builder()
                    .addStroke(nextStroke)
                    .build()
                val cb = object : android.accessibilityservice.AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                        if (holdActive) {
                            val liveSvc = instance
                            if (liveSvc != null) {
                                dispatchNextHoldSegment(liveSvc, isFirst = false)
                            } else {
                                endLongPressHoldInternal(notify = true)
                            }
                        }
                    }
                    override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                        AppLogger.w("EdgeVol", "长按透传链被系统取消")
                        holdActive = false
                        holdStroke = null
                        val fin = holdOnFinished
                        holdOnFinished = null
                        fin?.invoke()
                    }
                }
                val ok = svc.dispatchGesture(gesture, cb, null)
                if (isFirst) {
                    AppLogger.i("EdgeVol", "启动长按倍速透传(${holdX.toInt()},${holdY.toInt()}) dispatched=$ok")
                }
                if (!ok) {
                    holdActive = false
                    holdStroke = null
                    val fin = holdOnFinished
                    holdOnFinished = null
                    fin?.invoke()
                }
            }.onFailure { e ->
                AppLogger.e("EdgeVol", "长按透传异常：${e.message}", e)
                holdActive = false
                holdStroke = null
                val fin = holdOnFinished
                holdOnFinished = null
                fin?.invoke()
            }
        }

        private fun endLongPressHoldInternal(notify: Boolean) {
            val wasActive = holdActive
            val lastStroke = holdStroke
            val fin = holdOnFinished
            holdActive = false
            holdStroke = null
            holdOnFinished = null
            if (wasActive && lastStroke != null) {
                val svc = instance
                if (svc != null) {
                    runCatching {
                        val path = android.graphics.Path().apply {
                            moveTo(holdX, holdY)
                            lineTo(holdX + 0.5f, holdY + 0.5f)
                        }
                        val endStroke = lastStroke.continueStroke(path, 0L, 20L, false)
                        val gesture = android.accessibilityservice.GestureDescription.Builder()
                            .addStroke(endStroke)
                            .build()
                        val cb = object : android.accessibilityservice.AccessibilityService.GestureResultCallback() {
                            override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                                if (notify) fin?.invoke()
                            }
                            override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                                if (notify) fin?.invoke()
                            }
                        }
                        if (!svc.dispatchGesture(gesture, cb, null) && notify) {
                            fin?.invoke()
                        }
                        AppLogger.i("EdgeVol", "结束长按透传(${holdX.toInt()},${holdY.toInt()})")
                        return
                    }
                }
            }
            if (notify) fin?.invoke()
        }

        fun isServiceEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val target = ComponentName(context, CapsuleOverlayAccessibilityService::class.java)
            return enabled.contains(target.flattenToString()) ||
                enabled.contains(target.flattenToShortString())
        }

        fun showBanner(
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
            isMedia: Boolean = false,
            mediaDurationMs: Long = 0L,
            mediaPositionMs: Long = 0L,
            mediaPlaying: Boolean = false,
            mediaContentType: MediaContentType = MediaContentType.MUSIC,
            mediaSupportsSeek: Boolean = false,
            allowPopup: Boolean = true
        ): Boolean {
            val ctxCheck = instance?.applicationContext
            if (isMedia && (if (ctxCheck != null) !com.app.magiccapsule.capsule.NativeCapsuleAdapter.shouldAllowUniversalOverlay(ctxCheck, config, isMedia = true) else !config.enableUniversalBannerMode)) {
                AppLogger.d("Banner", "通用模式与系统胶囊均关闭，无障碍横幅跳过媒体弹窗 pkg=$packageName")
                return false
            }
            val svc = instance
            if (svc == null) {
                _lastOverlayStatus.value = "触发失败：无障碍服务未绑定"
                return false
            }
            svc.postShowBanner(
                appName, packageName, title, text, contentIntent,
                iconBitmap, actions, config, notificationKey, isPersistent,
                isMedia, mediaDurationMs, mediaPositionMs, mediaPlaying, mediaContentType, mediaSupportsSeek,
                allowPopup
            )
            return true
        }

        fun updateBannerMediaProgress(
            key: String?,
            positionMs: Long,
            durationMs: Long,
            playing: Boolean,
            speed: Float = 1f
        ) {
            if (key.isNullOrBlank()) return
            instance?.postUpdateBannerMediaProgress(key, positionMs, durationMs, playing, speed)
        }

        fun refreshLyricLabel(packageName: String, label: String) {
            instance?.postRefreshLyricLabel(packageName, label)
        }

        fun onTrackSwitchingPlaceholder(
            context: Context,
            key: String?,
            packageName: String,
            appName: String,
            newTitle: String,
            trackToken: String
        ) {
            if (key.isNullOrBlank()) return
            instance?.postTrackSwitchingPlaceholder(context.applicationContext, key, packageName, appName, newTitle, trackToken)
        }

        fun applyTaggedCoverBitmap(key: String?, trackToken: String, bmp: Bitmap?) {
            if (key.isNullOrBlank() || bmp == null || bmp.isRecycled) return
            instance?.postApplyTaggedCoverBitmap(key, trackToken, bmp)
        }

        fun updateLiveLyric(key: String?, lyricLine: String) {
            if (key.isNullOrBlank() || lyricLine.isBlank()) return
            instance?.postUpdateLiveLyric(key, lyricLine)
        }

        fun getActiveService(): CapsuleOverlayAccessibilityService? = instance

        fun isBannerVisible(): Boolean = instance?.currentOverlayView != null

        fun getWindowManagerOrNull(): WindowManager? =
            instance?.getSystemService(WindowManager::class.java)

        fun dismissBanner() {
            instance?.postDismissBanner()
        }

        fun dismissBannerIfKey(key: String?) {
            if (key.isNullOrBlank()) return
            instance?.postDismissBannerIfKey(key)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentOverlayView: View? = null
    private var currentBannerKey: String? = null
    private var currentDurationMs: Long = 4000L
    private var currentBannerIsMedia: Boolean = false
    private var currentBannerIsPersistent: Boolean = false
    private var currentBannerMediaTrackSig: String = ""
    private var lastDismissedMediaTrackSig: String = ""
    private val autoDismissRunnable = Runnable {
        if (currentBannerIsMedia && currentBannerMediaTrackSig.isNotBlank()) {
            lastDismissedMediaTrackSig = currentBannerMediaTrackSig
        }
        removeViewImmediate()
    }
    private var currentBannerProgressBar: ProgressBar? = null
    private var bannerSeekBarResetAnimator: android.animation.Animator? = null
    private var currentBannerTimeText: TextView? = null
    private var currentBannerLyricBtn: TextView? = null
    private var currentBannerPlayPauseBtn: TextView? = null
    private var currentBannerDetailView: TextView? = null
    private var currentBannerTitleView: TextView? = null
    private var currentBannerIconView: ImageView? = null
    private var currentBannerTrackToken: String = ""
    private var currentBannerPackageName: String? = null
    private var currentBannerAnimCurve: String = CapsuleConfig.ANIM_CURVE_NONLINEAR_SPRING
    private var currentBannerMediaDurMs: Long = 0L
    private var currentBannerMediaPosMs: Long = 0L
    private var currentBannerMediaAnchorElapsedMs: Long = 0L
    private var currentBannerMediaPlaying: Boolean = false
    private var currentBannerMediaSpeed: Float = 1f

    private val bannerMediaTicker: Runnable = object : Runnable {
        override fun run() {
            if (currentOverlayView == null || !currentBannerMediaPlaying || currentBannerMediaSpeed <= 0f || currentBannerMediaDurMs <= 0L) {
                return
            }
            val elapsed = (SystemClock.elapsedRealtime() - currentBannerMediaAnchorElapsedMs).coerceAtLeast(0L)
            val livePos = (currentBannerMediaPosMs + (elapsed * currentBannerMediaSpeed).toLong()).coerceIn(0L, currentBannerMediaDurMs)
            if (bannerSeekBarResetAnimator?.isRunning != true) {
                val permille = ((livePos * 1000L) / currentBannerMediaDurMs).toInt().coerceIn(0, 1000)
                currentBannerProgressBar?.progress = permille
            }
            currentBannerTimeText?.text = "${formatMediaMs(livePos)} / ${formatMediaMs(currentBannerMediaDurMs)}"
            mainHandler.postDelayed(this, 1000L)
        }
    }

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

    private fun postRefreshLyricLabel(packageName: String, label: String) {
        mainHandler.post {
            if (currentBannerPackageName == packageName) {
                currentBannerLyricBtn?.text = label
            }
        }
    }

    private fun postTrackSwitchingPlaceholder(
        ctx: Context,
        key: String,
        packageName: String,
        appName: String,
        newTitle: String,
        trackToken: String
    ) {
        val placeholderBmp = NotificationIconStore.resolveAppIconBitmap(ctx, packageName)
        mainHandler.post {
            if (currentOverlayView == null || currentBannerKey != key) return@post
            currentBannerTrackToken = trackToken
            currentBannerIconView?.tag = trackToken
            if (placeholderBmp != null && !placeholderBmp.isRecycled) {
                currentBannerIconView?.setImageBitmap(placeholderBmp)
            }
            val displayTitle = newTitle.ifBlank { "加载中..." }
            currentBannerTitleView?.text = if (displayTitle == appName) appName else "$appName · $displayTitle"
            currentBannerDetailView?.text = "加载中..."
            currentBannerProgressBar?.progress = 0
            currentBannerTimeText?.text = "00:00 / ${NativeMediaSeekBarObserver.formatElapsedTime(currentBannerMediaDurMs)}"
        }
    }

    private fun postApplyTaggedCoverBitmap(key: String, trackToken: String, bmp: Bitmap) {
        mainHandler.post {
            if (currentOverlayView == null || currentBannerKey != key) return@post
            if (currentBannerTrackToken.isNotBlank() && currentBannerTrackToken != trackToken) return@post
            val iv = currentBannerIconView ?: return@post
            if (iv.tag == null || iv.tag == trackToken) {
                iv.tag = trackToken
                iv.setImageBitmap(bmp)
            }
        }
    }

    private fun postUpdateLiveLyric(key: String, lyricLine: String) {
        val formatted = LrcCapsuleLyricEngine.formatLyricForDisplay(lyricLine, maxCharsPerLine = 30, maxLines = 3)
        if (formatted.isBlank()) return
        mainHandler.post {
            val rootGroup = currentOverlayView as? ViewGroup ?: return@post
            if (currentBannerKey != key) return@post
            val tv = currentBannerDetailView ?: return@post
            if (tv.text?.toString() == formatted) return@post
            val animMs = SystemPropertyProfile.scaledAnimDurationMs(this, 220L)
            if (animMs > 0L) {
                runCatching {
                    TransitionManager.beginDelayedTransition(
                        rootGroup,
                        ChangeBounds().setDuration(animMs).setInterpolator(RenderPowerGovernor.powerSavingLyricInterpolator)
                    )
                }
            }
            tv.maxLines = 3
            tv.text = formatted
            tv.animate().cancel()
            tv.alpha = 0.62f
            tv.animate()
                .alpha(1f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun postUpdateBannerMediaProgress(
        key: String,
        positionMs: Long,
        durationMs: Long,
        playing: Boolean,
        speed: Float
    ) {
        mainHandler.post {
            if (currentOverlayView == null || currentBannerKey != key) return@post
            currentBannerPlayPauseBtn?.text = if (playing) "暂停" else "播放"
            if (durationMs <= 0L) return@post
            currentBannerMediaDurMs = durationMs
            currentBannerMediaPosMs = positionMs.coerceIn(0L, durationMs)
            currentBannerMediaAnchorElapsedMs = SystemClock.elapsedRealtime()
            currentBannerMediaPlaying = playing
            currentBannerMediaSpeed = if (playing && speed > 0f) speed else 0f
            bannerSeekBarResetAnimator = NativeMediaSeekBarObserver.startSmoothLinearProgress(
                currentBannerProgressBar,
                currentBannerMediaPosMs,
                durationMs,
                playing,
                if (speed > 0f) speed else 1f,
                bannerSeekBarResetAnimator
            )
            currentBannerTimeText?.text = "${formatMediaMs(currentBannerMediaPosMs)} / ${formatMediaMs(durationMs)}"
            mainHandler.removeCallbacks(bannerMediaTicker)
            if (playing) {
                mainHandler.postDelayed(bannerMediaTicker, 1000L)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
        runCatching {
            val info = serviceInfo
            if (info != null) {
                info.flags = info.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
                serviceInfo = info
            }
        }
        _lastOverlayStatus.value = "无障碍置顶层已就绪，等待新通知"
        AppLogger.i("Banner", "无障碍顶层横幅服务已连接")
        val cfg = CapsulePrefs(this).load()
        if (cfg.enableOverlayBanner && cfg.suppressSystemHeadsUp) {
            SystemHeadsUpController.setSystemHeadsUpSuppressed(this, true)
        }
        CurvedEdgeVolumeTriggerController.sync(this, cfg)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 不读取、不处理任何屏幕内容事件
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return super.onKeyEvent(event)
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return super.onKeyEvent(event)
        }
        val cfg = runCatching { CapsulePrefs(this).load() }.getOrNull() ?: return super.onKeyEvent(event)
        if (!cfg.enableCustomVolumePanel) return super.onKeyEvent(event)
        // 息屏状态下放行系统原生音量控制，避免影响锁屏盲操
        val isInteractive = runCatching {
            getSystemService(PowerManager::class.java)?.isInteractive != false
        }.getOrDefault(true)
        if (!isInteractive) return super.onKeyEvent(event)

        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                val dir = if (code == KeyEvent.KEYCODE_VOLUME_UP) {
                    AudioManager.ADJUST_RAISE
                } else {
                    AudioManager.ADJUST_LOWER
                }
                VolumeOverlayController.handleHardwareVolumeKey(this, dir)
                true
            }
            KeyEvent.ACTION_UP -> true
            else -> super.onKeyEvent(event)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 横竖屏切换时及时收起旧方向横幅，并同步曲面侧边音量热区（横屏游戏自动静默）
        postDismissBanner()
        runCatching {
            CurvedEdgeVolumeTriggerController.sync(this, CapsulePrefs(this).load())
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanupOverlayAndRestore()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanupOverlayAndRestore()
        super.onDestroy()
    }

    private fun cleanupOverlayAndRestore() {
        mainHandler.removeCallbacks(autoDismissRunnable)
        removeViewImmediate()
        CurvedEdgeVolumeTriggerController.dismissAll()
        SystemHeadsUpController.restoreDefault(this)
        _connected.value = false
        instance = null
        val appCtx = applicationContext
        mainHandler.postDelayed({
            AccessibilityAutoHealer.healIfNeeded(appCtx, "a11yUnexpectedDisconnect")
        }, 1500L)
    }

    private fun postShowBanner(
        appName: String,
        packageName: String,
        title: String,
        text: String,
        contentIntent: PendingIntent?,
        iconBitmap: Bitmap?,
        actions: List<BannerAction>,
        config: CapsuleConfig,
        notificationKey: String?,
        isPersistent: Boolean,
        isMedia: Boolean,
        mediaDurationMs: Long,
        mediaPositionMs: Long,
        mediaPlaying: Boolean,
        mediaContentType: MediaContentType,
        mediaSupportsSeek: Boolean,
        allowPopup: Boolean = true
    ) {
        mainHandler.post {
            val incomingTrackSig = if (isMedia) "$packageName|${title.trim()}" else ""
            // 1. 高优来电/持续提醒保护：禁止媒体刷新冲掉高优无障碍横幅
            if (isMedia && currentOverlayView != null && currentBannerIsPersistent && !currentBannerIsMedia) {
                return@post
            }
            // 2. 同媒体源已在展示中：原地平滑刷新（零窗口重建、零闪屏、零 SurfaceFlinger 抖动）
            val sameMediaVisible = isMedia && currentOverlayView != null && currentBannerIsMedia && (
                (!notificationKey.isNullOrBlank() && currentBannerKey == notificationKey) ||
                    currentBannerPackageName == packageName
                )
            if (sameMediaVisible) {
                val trackSwitched = incomingTrackSig.isNotBlank() && incomingTrackSig != currentBannerMediaTrackSig
                val newTitle = if (title == appName) appName else "$appName · $title"
                if (currentBannerTitleView?.text?.toString() != newTitle) {
                    currentBannerTitleView?.text = newTitle
                }
                if (currentBannerDetailView?.text?.toString() != text) {
                    currentBannerDetailView?.text = text
                }
                if (iconBitmap != null && !iconBitmap.isRecycled) {
                    currentBannerIconView?.setImageBitmap(iconBitmap)
                }
                currentBannerPlayPauseBtn?.text = if (mediaPlaying) "暂停" else "播放"
                currentBannerMediaTrackSig = incomingTrackSig
                if (mediaDurationMs > 0L) {
                    currentBannerMediaDurMs = mediaDurationMs
                    currentBannerMediaPosMs = mediaPositionMs.coerceIn(0L, mediaDurationMs)
                    currentBannerMediaAnchorElapsedMs = SystemClock.elapsedRealtime()
                    currentBannerMediaPlaying = mediaPlaying
                    val permille = ((currentBannerMediaPosMs * 1000L) / mediaDurationMs).toInt().coerceIn(0, 1000)
                    currentBannerProgressBar?.progress = permille
                    currentBannerTimeText?.text = "${formatMediaMs(currentBannerMediaPosMs)} / ${formatMediaMs(mediaDurationMs)}"
                    mainHandler.removeCallbacks(bannerMediaTicker)
                    if (mediaPlaying) {
                        mainHandler.postDelayed(bannerMediaTicker, 1000L)
                    }
                }
                if (trackSwitched) {
                    lastDismissedMediaTrackSig = ""
                    mainHandler.removeCallbacks(autoDismissRunnable)
                    mainHandler.postDelayed(autoDismissRunnable, currentDurationMs)
                }
                return@post
            }
            // 3. 媒体横幅防重复闪出墙：当前无横幅时，后台进度/歌词刷新或同曲目已自动消失后绝不再度弹出
            if (isMedia && currentOverlayView == null) {
                if (!allowPopup) return@post
                if (incomingTrackSig.isNotBlank() && incomingTrackSig == lastDismissedMediaTrackSig) {
                    return@post
                }
            }
            if (isMedia && incomingTrackSig.isNotBlank() && incomingTrackSig != lastDismissedMediaTrackSig) {
                lastDismissedMediaTrackSig = ""
            }
            mainHandler.removeCallbacks(autoDismissRunnable)
            removeViewImmediate()

            val wm = getSystemService(WindowManager::class.java)
            if (wm == null) {
                _lastOverlayStatus.value = "触发失败：无法获取 WindowManager"
                return@post
            }

            val bounds = wm.currentWindowMetrics.bounds
            val screenWidth = bounds.width()
            val screenHeight = bounds.height()
            val isLandscape = screenWidth > screenHeight ||
                resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

            val bannerWidth = if (isLandscape) {
                val pct = config.landscapeBannerWidthPercent.coerceIn(32, 75) / 100f
                (screenWidth * pct).toInt().coerceIn(dp(240f), (screenWidth - dp(32f)).coerceAtLeast(dp(240f)))
            } else {
                (screenWidth - dp(20f)).coerceAtLeast(dp(260f))
            }
            val offsetX = if (isLandscape) {
                config.landscapeBannerOffsetXPx.coerceIn(-400, 400)
            } else {
                config.overlayBannerOffsetXPx.coerceIn(-240, 240)
            }
            val topY = if (isLandscape) {
                // 横屏顶部加上安全下移基线，避免圆角横幅顶边被屏幕上边缘裁切
                (dp(8f) + config.landscapeBannerOffsetYPx.coerceIn(0, 240)).coerceAtLeast(dp(6f))
            } else {
                val safeTop = getSafeTopOffsetPx(wm)
                maxOf(safeTop, safeTop + config.overlayBannerOffsetYPx.coerceIn(0, 320))
            }
            currentDurationMs = if (isPersistent) 60_000L else config.overlayBannerDurationSec.coerceIn(2, 30) * 1000L

            val resolvedIcon = iconBitmap ?: NotificationIconStore.resolveAppIconBitmap(this, packageName)
            currentBannerLyricBtn = null
            currentBannerPlayPauseBtn = null

            val view = buildBannerView(
                appName = appName,
                packageName = packageName,
                title = title,
                text = text,
                contentIntent = contentIntent,
                iconBitmap = resolvedIcon,
                actions = actions,
                config = config,
                isLandscape = isLandscape,
                isMedia = isMedia,
                mediaDurationMs = mediaDurationMs,
                mediaPositionMs = mediaPositionMs,
                mediaPlaying = mediaPlaying,
                mediaContentType = mediaContentType,
                mediaSupportsSeek = mediaSupportsSeek
            )
            val lp = WindowManager.LayoutParams(
                bannerWidth,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = offsetX
                y = topY
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                val initLod = if (isMedia) RenderPowerGovernor.RenderLod.BALANCED else RenderPowerGovernor.RenderLod.IDLE_LOW_POWER
                RenderPowerGovernor.applyOverlayParamsLod(this, this@CapsuleOverlayAccessibilityService, initLod)
                LiquidGlassOpticalEngine.applyWindowBehindBlur(
                    this@CapsuleOverlayAccessibilityService,
                    this,
                    enabled = config.appVisualStyle == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS,
                    radiusDp = 24f
                )
            }

            runCatching {
                currentBannerAnimCurve = config.bannerAnimationCurve
                val linearCurve = RenderPowerGovernor.isLinearCurve(currentBannerAnimCurve)
                view.alpha = 0f
                view.translationX = 0f
                view.translationY = -dp(if (linearCurve) 20f else 26f).toFloat()
                view.scaleX = if (linearCurve) 1f else 0.92f
                view.scaleY = if (linearCurve) 1f else 0.92f
                LiquidGlassOpticalEngine.applyRealTimeRimRefractionEffect(
                    view = view,
                    cfg = config,
                    cornerRadiusPx = dp(if (isLandscape) 20f else 26f).toFloat(),
                    bevelDp = 13f
                )
                wm.addView(view, lp)
                currentOverlayView = view
                currentBannerKey = notificationKey
                currentBannerPackageName = packageName
                currentBannerIsMedia = isMedia
                currentBannerIsPersistent = isPersistent
                currentBannerMediaTrackSig = incomingTrackSig
                val enterMs = SystemPropertyProfile.scaledAnimDurationMs(
                    this@CapsuleOverlayAccessibilityService,
                    if (linearCurve) 180L else 240L
                )
                if (enterMs > 0L) {
                    view.animate().withLayer()
                        .translationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(enterMs)
                        .setInterpolator(RenderPowerGovernor.resolveEnterInterpolator(currentBannerAnimCurve))
                        .start()
                } else {
                    view.translationY = 0f
                    view.scaleX = 1f
                    view.scaleY = 1f
                    view.alpha = 1f
                }

                mainHandler.postDelayed(autoDismissRunnable, currentDurationMs)
                if (isMedia && mediaDurationMs > 0L && mediaPlaying) {
                    mainHandler.removeCallbacks(bannerMediaTicker)
                    mainHandler.postDelayed(bannerMediaTicker, 1000L)
                }

                val now = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                val actInfo = if (actions.isNotEmpty()) " · 含 ${actions.size} 个交互按钮" else ""
                _lastOverlayStatus.value = "$now 已弹出：$appName · $title$actInfo"
                AppLogger.i("Banner", "弹出横幅 app=$appName land=$isLandscape w=${bannerWidth}px x=${offsetX}px y=${topY}px actions=${actions.size}")
            }.onFailure { e ->
                _lastOverlayStatus.value = "addView 异常：${e.javaClass.simpleName}: ${e.message}"
                AppLogger.e("Banner", "addView 失败", e)
            }
        }
    }

    private fun postDismissBanner() {
        mainHandler.post {
            mainHandler.removeCallbacks(autoDismissRunnable)
            removeViewImmediate()
        }
    }

    private fun postDismissBannerIfKey(key: String) {
        mainHandler.post {
            if (currentBannerKey == key) {
                mainHandler.removeCallbacks(autoDismissRunnable)
                removeViewImmediate()
            }
        }
    }

    private fun removeViewImmediate() {
        mainHandler.removeCallbacks(bannerMediaTicker)
        currentBannerProgressBar = null
        currentBannerTimeText = null
        currentBannerDetailView = null
        currentBannerLyricBtn = null
        currentBannerPlayPauseBtn = null
        currentBannerTitleView = null
        currentBannerIconView = null
        currentBannerTrackToken = ""
        currentBannerMediaDurMs = 0L
        currentBannerMediaPlaying = false
        currentBannerIsMedia = false
        currentBannerIsPersistent = false
        currentBannerMediaTrackSig = ""
        val view = currentOverlayView ?: return
        currentOverlayView = null
        currentBannerKey = null
        val wm = getSystemService(WindowManager::class.java)
        runCatching { wm?.removeViewImmediate(view) }
    }

    /**
     * 支持左右滑动滑掉横幅的容器：
     * - 水平滑动超过 scaledTouchSlop 时由容器接管拖动与滑出动画
     * - 普通点按直接透传给子按钮或点击监听，确保通知交互按钮 100% 灵敏
     */
    private inner class SwipeDismissBannerLayout(context: Context) : LinearLayout(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private val swipeThresholdPx = maxOf(touchSlop * 2.2f, dp(24f).toFloat())
        private val buttonSwipeThresholdPx = maxOf(touchSlop * 3.5f, dp(42f).toFloat())
        private var downRawX = 0f
        private var downRawY = 0f
        private var isSwiping = false
        private var startedOnActionButton = false

        private fun isPointInsideActionButton(view: View, rawX: Float, rawY: Float): Boolean {
            if (view.tag == "banner_action_btn" && view.visibility == View.VISIBLE) {
                val loc = IntArray(2)
                view.getLocationOnScreen(loc)
                return rawX >= loc[0] && rawX <= loc[0] + view.width &&
                    rawY >= loc[1] && rawY <= loc[1] + view.height
            }
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) {
                    if (isPointInsideActionButton(view.getChildAt(i), rawX, rawY)) return true
                }
            }
            return false
        }

        private var dragMode = 0 // 0=none, 1=horizontal, 2=vertical
        private var movedBeyondSlop = false

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    isSwiping = false
                    dragMode = 0
                    movedBeyondSlop = false
                    startedOnActionButton = isPointInsideActionButton(this, ev.rawX, ev.rawY)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        movedBeyondSlop = true
                    }
                    val threshold = if (startedOnActionButton) buttonSwipeThresholdPx else swipeThresholdPx
                    if (abs(dx) > threshold && abs(dx) >= abs(dy) * 1.25f) {
                        isSwiping = true
                        dragMode = 1
                        mainHandler.removeCallbacks(autoDismissRunnable)
                        return true
                    }
                    if (abs(dy) > threshold && abs(dy) > abs(dx) * 1.15f) {
                        isSwiping = true
                        dragMode = 2
                        mainHandler.removeCallbacks(autoDismissRunnable)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isSwiping = false
                    dragMode = 0
                    startedOnActionButton = false
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        override fun performClick(): Boolean {
            return super.performClick()
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val curve = currentBannerAnimCurve
            val linearCurve = RenderPowerGovernor.isLinearCurve(curve)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    isSwiping = false
                    dragMode = 0
                    movedBeyondSlop = false
                    alpha = 0.94f
                    if (!linearCurve) {
                        animate().scaleX(0.985f).scaleY(0.985f).setDuration(80L).start()
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        movedBeyondSlop = true
                    }
                    if (dragMode == 0) {
                        if (abs(dx) > swipeThresholdPx && abs(dx) >= abs(dy) * 1.25f) {
                            isSwiping = true
                            dragMode = 1
                            mainHandler.removeCallbacks(autoDismissRunnable)
                        } else if (abs(dy) > swipeThresholdPx && abs(dy) > abs(dx) * 1.15f) {
                            isSwiping = true
                            dragMode = 2
                            mainHandler.removeCallbacks(autoDismissRunnable)
                        }
                    }
                    if (dragMode == 1) {
                        translationX = dx
                        val w = width.coerceAtLeast(1).toFloat()
                        alpha = (1f - abs(dx) / (w * 0.85f)).coerceIn(0.15f, 1f)
                        return true
                    } else if (dragMode == 2) {
                        if (dy < 0f) {
                            translationY = dy
                            val h = height.coerceAtLeast(dp(72f)).toFloat()
                            val ratio = (abs(dy) / (h * 1.15f)).coerceIn(0f, 1f)
                            alpha = (1f - ratio * 0.8f).coerceIn(0.18f, 1f)
                            if (!linearCurve) {
                                val sc = (1f - ratio * 0.08f).coerceIn(0.90f, 1f)
                                scaleX = sc
                                scaleY = sc
                            }
                        } else {
                            translationY = dy * 0.22f
                        }
                        return true
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    val exitMs = SystemPropertyProfile.scaledAnimDurationMs(this@CapsuleOverlayAccessibilityService, if (linearCurve) 150L else 185L)
                    val snapMs = SystemPropertyProfile.scaledAnimDurationMs(this@CapsuleOverlayAccessibilityService, if (linearCurve) 160L else 230L)
                    if (dragMode == 1) {
                        val w = width.coerceAtLeast(1).toFloat()
                        if (abs(dx) > w * 0.26f) {
                            val targetX = if (dx > 0f) w * 1.15f else -w * 1.15f
                            animate().translationX(targetX).alpha(0f)
                                .setDuration(exitMs.coerceAtLeast(1L))
                                .setInterpolator(RenderPowerGovernor.resolveExitInterpolator(curve))
                                .withEndAction { removeViewImmediate() }
                                .start()
                        } else {
                            snapBackA11y(snapMs, curve)
                        }
                        isSwiping = false
                        dragMode = 0
                        return true
                    } else if (dragMode == 2) {
                        val h = height.coerceAtLeast(dp(72f)).toFloat()
                        val dismissThreshold = maxOf(h * 0.28f, dp(34f).toFloat())
                        if (dy < -dismissThreshold) {
                            val targetY = -(h + dp(44f).toFloat())
                            val anim = animate().translationY(targetY).alpha(0f)
                                .setDuration(exitMs.coerceAtLeast(1L))
                                .setInterpolator(RenderPowerGovernor.resolveExitInterpolator(curve))
                            if (!linearCurve) anim.scaleX(0.92f).scaleY(0.92f)
                            anim.withEndAction { removeViewImmediate() }.start()
                        } else {
                            snapBackA11y(snapMs, curve)
                        }
                        isSwiping = false
                        dragMode = 0
                        return true
                    } else {
                        alpha = 1f
                        animate().scaleX(1f).scaleY(1f).setDuration(90L).start()
                        if (!movedBeyondSlop) {
                            performClick()
                        }
                        return true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    val snapMs = SystemPropertyProfile.scaledAnimDurationMs(this@CapsuleOverlayAccessibilityService, if (linearCurve) 150L else 210L)
                    snapBackA11y(snapMs, curve)
                    isSwiping = false
                    dragMode = 0
                    movedBeyondSlop = false
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }

        private fun snapBackA11y(durationMs: Long, curve: String) {
            animate()
                .translationX(0f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(durationMs.coerceAtLeast(1L))
                .setInterpolator(RenderPowerGovernor.resolveSnapBackInterpolator(curve))
                .start()
            mainHandler.removeCallbacks(autoDismissRunnable)
            mainHandler.postDelayed(autoDismissRunnable, currentDurationMs)
        }
    }

    private fun buildBannerView(
        appName: String,
        packageName: String,
        title: String,
        text: String,
        contentIntent: PendingIntent?,
        iconBitmap: Bitmap?,
        actions: List<BannerAction>,
        config: CapsuleConfig,
        isLandscape: Boolean = false,
        isMedia: Boolean = false,
        mediaDurationMs: Long = 0L,
        mediaPositionMs: Long = 0L,
        mediaPlaying: Boolean = false,
        mediaContentType: MediaContentType = MediaContentType.MUSIC,
        mediaSupportsSeek: Boolean = false
    ): View {
        val bgInt = config.resolveOverlayBannerBgColor()
        val titleColor = CapsuleConfig.parseColorSafe(config.overlayBannerTitleColorHex, Color.parseColor("#FFFFFFFF"))
        val detailColor = CapsuleConfig.parseColorSafe(config.overlayBannerDetailColorHex, Color.parseColor("#FFB8D8CC"))
        val btnBg = config.resolveOverlayBannerBtnBgColor()
        val btnTextColor = config.resolveOverlayBannerBtnTextColor()
        val accentColor = config.resolveOverlayBannerAccentColor()
        val borderColor = Color.argb(0x40, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))

        val padV = if (isLandscape) {
            config.landscapeBannerPaddingVPx.coerceIn(6, 60)
        } else {
            config.overlayBannerPaddingVPx.coerceIn(8, 120)
        }
        val padH = if (isLandscape) dp(12f) else dp(16f)
        val root = SwipeDismissBannerLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV)
            background = OverlaySurfaceStyleRenderer.buildSurfaceDrawable(
                ctx = this@CapsuleOverlayAccessibilityService,
                style = config.appVisualStyle,
                bgInt = bgInt,
                accentColor = accentColor,
                kind = OverlaySurfaceStyleRenderer.SurfaceKind.CARD,
                isLandscape = isLandscape,
                liquidGlassOpacityPercent = config.liquidGlassOpacityPercent,
                liquidGlassBevelDp = config.liquidGlassBevelDp,
                liquidGlassSpecularPercent = config.liquidGlassSpecularPercent,
                liquidGlassDispersionPercent = config.liquidGlassDispersionPercent,
                ambientBitmap = if (config.liquidGlassAmbientRefraction) iconBitmap else null
            )
            elevation = dp(10f).toFloat()
            setOnClickListener {
                AppLogger.i("Banner", "点击横幅本体跳转 pkg=$packageName")
                openSourceApp(contentIntent, packageName)
                postDismissBanner()
            }
        }

        if (config.showAccentBar) {
            val bar = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(36f), dp(3f)).apply {
                    bottomMargin = dp(6f)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(2f).toFloat()
                    setColor(accentColor)
                }
            }
            root.addView(bar)
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        if (iconBitmap != null && !iconBitmap.isRecycled) {
            val iconSize = if (isLandscape) dp(30f) else dp(40f)
            val cornerR = if (isLandscape) dp(8f).toFloat() else dp(11f).toFloat()
            val iv = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                    marginEnd = dp(12f)
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(iconBitmap)
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, cornerR)
                    }
                }
            }
            row.addView(iv)
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8f)
            }
        }

        val tvTitle = TextView(this).apply {
            this.text = if (title == appName) appName else "$appName · $title"
            setTextColor(titleColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, config.titleSizeSp)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val tvDetail = TextView(this).apply {
            this.text = if (isMedia) LrcCapsuleLyricEngine.formatLyricForDisplay(text, maxCharsPerLine = 30, maxLines = if (isLandscape) 2 else 3) else text
            setTextColor(detailColor)
            if (isMedia) {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, config.bannerLyricTextSizePx.coerceIn(20f, 72f))
            } else {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLandscape) (config.detailSizeSp - 0.5f).coerceAtLeast(9f) else config.detailSizeSp)
            }
            maxLines = if (isLandscape) 2 else 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(if (isLandscape) 1f else 3f), 0, 0)
        }
        currentBannerTitleView = tvTitle
        currentBannerDetailView = tvDetail
        textCol.addView(tvTitle)
        textCol.addView(tvDetail)
        row.addView(textCol)

        val btnHeightDp = if (isLandscape) (config.bannerBtnSizeDp - 4).coerceIn(24, 44) else config.bannerBtnSizeDp.coerceIn(26, 56)

        // 仅当开启「渲染应用自带按钮」且原通知没有自带交互按钮时，才显示本应用的「打开 / 关闭」按钮
        // 关闭时点击横幅本体或原通知透传出的真实按钮即可直接跳转
        if (actions.isEmpty() && config.showActions && config.renderOwnNotificationButtons) {
            val btnOpen = makePillButton("打开", accentColor, btnBg, config.btnSizeSp, btnHeightDp) {
                AppLogger.i("Banner", "点击自带按钮[打开] pkg=$packageName")
                openSourceApp(contentIntent, packageName)
                postDismissBanner()
            }
            val btnClose = makePillButton("关闭", Color.parseColor("#FFFF6B6B"), btnBg, config.btnSizeSp, btnHeightDp) {
                AppLogger.i("Banner", "点击自带按钮[关闭] pkg=$packageName")
                postDismissBanner()
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6f)
            }
            row.addView(btnOpen)
            row.addView(btnClose)
        }

        root.addView(row)

        // 媒体播放通知：套用与胶囊一致的同步进度条与读秒（同帧更新，绝不漂移）
        if (isMedia && mediaDurationMs > 0L) {
            val dur = mediaDurationMs.coerceAtLeast(1L)
            val pos = mediaPositionMs.coerceIn(0L, dur)
            currentBannerMediaDurMs = dur
            currentBannerMediaPosMs = pos
            currentBannerMediaAnchorElapsedMs = SystemClock.elapsedRealtime()
            currentBannerMediaPlaying = mediaPlaying
            currentBannerMediaSpeed = 1f

            val progressRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(if (isLandscape) 6f else 8f)
                }
            }
            val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(5f), 1f).apply {
                    marginEnd = dp(8f)
                }
                max = 1000
                progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
                ContextCompat.getDrawable(this@CapsuleOverlayAccessibilityService, R.drawable.bg_media_progress)?.let {
                    progressDrawable = it
                }
                progressTintList = ColorStateList.valueOf(accentColor)
            }
            val tvTime = TextView(this).apply {
                this.text = "${formatMediaMs(pos)} / ${formatMediaMs(dur)}"
                setTextColor(detailColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                fontFeatureSettings = "tnum"
                maxLines = 1
            }
            currentBannerProgressBar = pb
            currentBannerTimeText = tvTime
            progressRow.addView(pb)
            progressRow.addView(tvTime)
            root.addView(progressRow)
        }

        // 读取并展示交互按钮（媒体按类型分配快退/快进/暂停/上下曲；普通通知透传自带按钮）
        val displayActions: List<BannerAction> = if (isMedia) {
            val playLabel = if (mediaPlaying) "暂停" else "播放"
            val list = mutableListOf<BannerAction>()
            when (mediaContentType) {
                MediaContentType.VIDEO, MediaContentType.RECORDER -> {
                    if (mediaSupportsSeek) list.add(BannerAction("快退", null))
                    list.add(BannerAction(playLabel, null))
                    if (mediaSupportsSeek) list.add(BannerAction("快进", null))
                }
                MediaContentType.MUSIC -> {
                    list.add(BannerAction("上一曲", null))
                    if (mediaSupportsSeek) list.add(BannerAction("快退", null))
                    list.add(BannerAction(playLabel, null))
                    if (mediaSupportsSeek) list.add(BannerAction("快进", null))
                    list.add(BannerAction("下一曲", null))
                    if (CapsuleNotificationListener.shouldShowLyricButton(packageName, actions)) {
                        val lyricLabel = CapsuleNotificationListener.getLyricButtonLabel(packageName)
                        val rawAct = actions.firstOrNull { it.title.contains("词") || it.title.contains("解锁") }
                        list.add(BannerAction(lyricLabel, rawAct?.intent))
                    }
                }
            }
            list
        } else {
            actions
        }
        if (displayActions.isNotEmpty()) {
            val actionRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(if (isLandscape) 6f else 10f)
                }
            }
            val effectiveBtnTextSp = if (displayActions.size >= 5) (config.btnSizeSp - 1f).coerceAtLeast(10f) else config.btnSizeSp
            displayActions.take(6).forEachIndexed { idx, act ->
                val pillBg = when {
                    act.isPositive -> Color.parseColor("#FF16A34A")
                    act.isDestructive -> Color.parseColor("#FFDC2626")
                    else -> btnBg
                }
                val pillFg = when {
                    act.isPositive || act.isDestructive -> Color.WHITE
                    else -> btnTextColor
                }
                val pill = makePillButton(
                    label = act.title,
                    textColor = pillFg,
                    bgColor = pillBg,
                    textSp = effectiveBtnTextSp,
                    heightDp = btnHeightDp
                ) {
                    AppLogger.i("Banner", "点击透传按钮[${act.title}] pkg=$packageName remoteInput=${act.hasRemoteInput}")
                    triggerNotificationAction(act, contentIntent, packageName)
                    if (isMedia && (act.title in setOf("快退", "快进", "暂停", "播放", "播放/暂停", "上一曲", "下一曲", "歌词", "锁词", "关词", "喜欢", "已赞", "取消喜欢") || act.title.contains("词"))) {
                        if (act.title == "暂停" || act.title == "播放" || act.title == "播放/暂停") {
                            currentBannerPlayPauseBtn?.let { ppBtn ->
                                ppBtn.text = if (ppBtn.text?.toString() == "暂停") "播放" else "暂停"
                            }
                        }
                        mainHandler.removeCallbacks(autoDismissRunnable)
                        mainHandler.postDelayed(autoDismissRunnable, currentDurationMs)
                    } else {
                        postDismissBanner()
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = dp(8f)
                    }
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                if (act.title == "暂停" || act.title == "播放" || act.title == "播放/暂停") {
                    currentBannerPlayPauseBtn = pill
                }
                if (act.title == "歌词" || act.title == "锁词" || act.title == "关词" || act.title == "解锁词" || act.title.contains("词")) {
                    currentBannerLyricBtn = pill
                }
                actionRow.addView(pill)
            }
            root.addView(actionRow)
        }

        return root
    }

    private fun sendPendingIntentCompat(pi: PendingIntent?): Boolean =
        PendingIntentLauncher.sendCompat(this, pi)

    private fun dispatchFallbackMediaKey(keyCode: Int): Boolean =
        MediaCommandRouter.dispatchFallbackHardwareMediaKey(this, keyCode)

    private fun triggerNotificationAction(
        action: BannerAction,
        fallbackContentIntent: PendingIntent?,
        packageName: String
    ) {
        // 媒体播控按钮优先走活跃 MediaController.TransportControls（与胶囊播控一致），彻底解决横幅播控点击无效
        val mediaCmd = MediaCommandRouter.resolveActionTitle(action.title)
        if (mediaCmd != null) {
            val handled = CapsuleNotificationListener.dispatchPinnedMediaCommand(this, mediaCmd.keepAliveAction)
            if (handled) {
                CapsuleNotificationListener.scheduleImmediateMediaResync()
                return
            }
            if (sendPendingIntentCompat(action.intent)) {
                CapsuleNotificationListener.scheduleImmediateMediaResync()
                return
            }
            dispatchFallbackMediaKey(mediaCmd.hardwareKeyCode)
            CapsuleNotificationListener.scheduleImmediateMediaResync()
            return
        }
        if (action.title == "歌词" || action.title == "锁词" || action.title == "关词" || action.title == "解锁词" || action.title.contains("词")) {
            CapsuleNotificationListener.triggerLyricCycleAction(this, currentBannerKey, packageName)
            return
        }
        if (action.title == "喜欢" || action.title == "已赞" || action.title == "取消喜欢") {
            if (CapsuleNotificationListener.triggerNativeFavoriteAction(this, currentBannerKey, packageName)) return
        }

        val isNonJumpToggle = action.title.contains("词") ||
            action.title == "标为已读" ||
            action.title == "喜欢" ||
            action.title == "取消喜欢"

        if (isNonJumpToggle) {
            // 歌词/标为已读/喜欢等开关按钮：优先走实时 CustomAction / 最新通知 actionIntent，绝不误跳转打开 App
            val ok = CapsuleNotificationListener.triggerFreshNotificationAction(
                context = this,
                notifKey = currentBannerKey,
                packageName = packageName,
                actionLabel = action.title
            )
            if (!ok && action.intent != null) {
                sendPendingIntentCompat(action.intent)
            }
            return
        }

        if (action.hasRemoteInput || action.intent == null) {
            openSourceApp(fallbackContentIntent, packageName)
            return
        }
        if (!sendPendingIntentCompat(action.intent)) {
            openSourceApp(fallbackContentIntent, packageName)
        }
    }

    private fun makePillButton(
        label: String,
        textColor: Int,
        bgColor: Int,
        textSp: Float,
        heightDp: Int = 34,
        onClick: () -> Unit
    ): TextView = TextView(this).apply {
        val hDp = heightDp.coerceIn(26, 56)
        val padH = dp((hDp * 0.38f).coerceIn(10f, 20f))
        val padV = dp((hDp * 0.20f).coerceIn(5f, 14f))
        tag = "banner_action_btn"
        text = label
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
        setPadding(padH, padV, padH, padV)
        minHeight = dp(hDp.toFloat())
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(hDp * 0.48f).toFloat()
            setColor(bgColor)
        }
        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.alpha = 0.72f
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.alpha = 1f
            }
            false
        }
        setOnClickListener { onClick() }
    }

    private fun openSourceApp(contentIntent: PendingIntent?, pkg: String) {
        val sent = PendingIntentLauncher.openSourceApp(
            ctx = this,
            notificationKey = currentBannerKey,
            contentIntent = contentIntent,
            packageName = pkg
        )
        AppLogger.i("Banner", "执行跳转 pkg=$pkg hasPi=${contentIntent != null} launched=$sent")
    }

    private fun getSafeTopOffsetPx(wm: WindowManager): Int {
        val insetsTop = runCatching {
            wm.currentWindowMetrics.windowInsets.getInsets(
                WindowInsets.Type.displayCutout() or WindowInsets.Type.statusBars()
            ).top
        }.getOrDefault(0)
        return maxOf(insetsTop, SystemPropertyProfile.notchHeightPxFromProp, dp(38f)) + dp(4f)
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()
}
