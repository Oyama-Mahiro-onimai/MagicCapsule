package com.app.magiccapsule.service.overlay

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.app.magiccapsule.crash.AppLogger
import com.app.magiccapsule.model.CapsuleConfig
import com.app.magiccapsule.service.CapsuleOverlayAccessibilityService
import com.app.magiccapsule.service.UniversalBannerHost
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 曲面侧边双击滑动调音热区控制器（单击无障碍穿透 + 双击后需滑动才唤出 + 零吞返回版）：
 * - 单击透传：热区内单击等待 300ms 无第二下时，临时置 FLAG_NOT_TOUCHABLE 并通过无障碍 dispatchGesture 在原坐标精准重放点击，穿透点中下方 App
 * - 向内横滑返回：优先应用悬浮层让路系统原生侧滑返回；偏内侧未被原生接管时松手自动补发 GLOBAL_ACTION_BACK
 * - 双击后需滑动才唤出：检测到带间隔（55–300ms）双击后仅就绪，必须继续纵向滑动 ≥18dp 才真正唤出音量条并锁定防穿透；未滑动直接松手则静默取消
 * - 用户暂停操作 1.2s 或音量条自动收起时立刻释放锁定
 */
object CurvedEdgeVolumeTriggerController {

    private val mainHandler = Handler(Looper.getMainLooper())

    private data class MountedEdge(
        val side: String,
        val view: EdgeTriggerView,
        val wm: WindowManager,
        val lp: WindowManager.LayoutParams,
        val baseTopY: Int,
        val baseHeightPx: Int,
        val screenHeightPx: Int
    )

    private val mountedEdges = ArrayList<MountedEdge>(2)
    private var appContext: Context? = null

    private var avoidDockSide: String? = null
    private var avoidTopY: Int = 0
    private var avoidHeightPx: Int = 0
    private var bypassPackages: Set<String> = emptySet()
    private var longPressYieldMs: Long = 6000L
    private var bypassedByForegroundApp: Boolean = false
    private val yieldRestoreRunnables = HashMap<String, Runnable>()

    private val fgBypassWatcher: Runnable = object : Runnable {
        override fun run() {
            val ctx = appContext ?: return
            if (mountedEdges.isEmpty() || bypassPackages.isEmpty()) {
                if (bypassedByForegroundApp) {
                    bypassedByForegroundApp = false
                    applyForegroundBypassVisibility(false)
                }
                return
            }
            val screenOn = runCatching {
                ctx.getSystemService(PowerManager::class.java)?.isInteractive != false
            }.getOrDefault(true)
            if (!screenOn) {
                mainHandler.postDelayed(this, 3500L)
                return
            }
            if (com.app.magiccapsule.service.ForegroundAppDetector.hasUsageStatsPermission(ctx)) {
                com.app.magiccapsule.service.SoCThreadPools.monitorIoExecutor.execute {
                    val fgPkg = com.app.magiccapsule.service.ForegroundAppDetector.queryForegroundPackage(ctx)
                    if (!fgPkg.isNullOrBlank()) {
                        val shouldBypass = fgPkg in bypassPackages
                        if (shouldBypass != bypassedByForegroundApp) {
                            mainHandler.post {
                                if (mountedEdges.isEmpty() || bypassPackages.isEmpty()) return@post
                                bypassedByForegroundApp = shouldBypass
                                applyForegroundBypassVisibility(shouldBypass)
                                AppLogger.i("EdgeVol", "侧边热区前台避让状态变更 fg=$fgPkg bypass=$shouldBypass")
                            }
                        }
                    }
                }
            }
            mainHandler.postDelayed(this, 2500L)
        }
    }

    private fun applyForegroundBypassVisibility(bypass: Boolean) {
        mountedEdges.forEach { edge ->
            if (!edge.view.isAttachedToWindow) return@forEach
            if (bypass) {
                edge.view.resetActiveSlideMode()
                edge.view.visibility = View.INVISIBLE
                edge.lp.flags = edge.lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                runCatching { edge.wm.updateViewLayout(edge.view, edge.lp) }
            } else if (!yieldRestoreRunnables.containsKey(edge.side)) {
                edge.view.visibility = View.VISIBLE
                edge.lp.flags = edge.lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                runCatching { edge.wm.updateViewLayout(edge.view, edge.lp) }
            }
        }
    }

    @Volatile
    private var lastEdgeInteractionElapsedMs: Long = 0L

    @Volatile
    private var edgeSlidingNow: Boolean = false

    fun isEdgeTouchRecent(): Boolean {
        val now = SystemClock.elapsedRealtime()
        return edgeSlidingNow || (now - lastEdgeInteractionElapsedMs in 0L..450L)
    }

    fun onVolumePanelDismissed() {
        mainHandler.post {
            if (!edgeSlidingNow) {
                mountedEdges.forEach { it.view.resetActiveSlideMode() }
            }
        }
    }

    /**
     * 联动迷你悬浮窗贴边避让：当迷你胶囊贴边停靠在同侧时，侧边音量热区自动上下错位避开（保留 14dp 安全间距）。
     */
    fun updateEdgeDockAvoidance(dockSide: Int, topY: Int, heightPx: Int) {
        mainHandler.post {
            avoidDockSide = when (dockSide) {
                -1 -> "left"
                1 -> "right"
                else -> null
            }
            avoidTopY = topY
            avoidHeightPx = if (dockSide != 0) heightPx.coerceAtLeast(1) else 0
            mountedEdges.forEach { applyAvoidanceToEdge(it) }
        }
    }

    private fun replaySingleTapThroughEdge(side: String, rawX: Float, rawY: Float) {
        mainHandler.post {
            val edge = mountedEdges.firstOrNull { it.side == side } ?: return@post
            if (!edge.view.isAttachedToWindow) return@post

            // 1. 临时隐藏窗口输入面 + FLAG_NOT_TOUCHABLE，强制 InputDispatcher 放行下方窗口（含软键盘/EditText）
            val origFlags = edge.lp.flags
            edge.view.markReplayingSingleTap(200L)
            edge.view.visibility = View.INVISIBLE
            edge.lp.flags = origFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { edge.wm.updateViewLayout(edge.view, edge.lp) }

            var restored = false
            val restoreTouchable = Runnable {
                if (restored) return@Runnable
                restored = true
                if (edge.view.isAttachedToWindow) {
                    edge.view.visibility = View.VISIBLE
                    edge.lp.flags = edge.lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                    runCatching { edge.wm.updateViewLayout(edge.view, edge.lp) }
                }
            }

            // 2. 等待 48ms（跨过 LTPO 低刷与输入法状态机 2~3 帧同步窗口），再由无障碍补发 40ms 拟真点击
            mainHandler.postDelayed({
                val dispatched = CapsuleOverlayAccessibilityService.performTapAt(rawX, rawY) {
                    mainHandler.postDelayed(restoreTouchable, 24L)
                }
                if (!dispatched) {
                    AppLogger.w("EdgeVol", "热区($side) 单击透传失败(dispatched=false) xy=(${rawX.toInt()},${rawY.toInt()})")
                    mainHandler.post(restoreTouchable)
                } else {
                    mainHandler.postDelayed(restoreTouchable, 220L)
                }
            }, 48L)
        }
    }

    /**
     * 长按热区自动隐身让路（默认 6 秒）：
     * 绕开 Android MotionEventInjector 禁止“真实手指按压同时注入无障碍长按”的内核限制，
     * 轻震后立即将热区设为完全透明穿透，松手再按即可 100% 原生触发 B 站/抖音等长按倍速，到期自动恢复。
     */
    private fun yieldEdgeTemporarily(side: String) {
        mainHandler.post {
            val edge = mountedEdges.firstOrNull { it.side == side } ?: return@post
            if (!edge.view.isAttachedToWindow) return@post

            yieldRestoreRunnables.remove(side)?.let { mainHandler.removeCallbacks(it) }
            edge.view.markReplayingSingleTap(longPressYieldMs)
            edge.view.visibility = View.INVISIBLE
            edge.lp.flags = edge.lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { edge.wm.updateViewLayout(edge.view, edge.lp) }
            AppLogger.i("EdgeVol", "热区($side) 长按触发隐身让路 ${longPressYieldMs / 1000L}s，松手再按可原生倍速")

            val restoreTask = Runnable {
                yieldRestoreRunnables.remove(side)
                val target = mountedEdges.firstOrNull { it.side == side } ?: return@Runnable
                target.view.markReplayingSingleTap(0L)
                if (!bypassedByForegroundApp && target.view.isAttachedToWindow) {
                    target.view.visibility = View.VISIBLE
                    target.lp.flags = target.lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                    runCatching { target.wm.updateViewLayout(target.view, target.lp) }
                }
            }
            yieldRestoreRunnables[side] = restoreTask
            mainHandler.postDelayed(restoreTask, longPressYieldMs)
        }
    }

    private fun applyAvoidanceToEdge(edge: MountedEdge) {
        val ctx = edge.view.context
        var targetY = edge.baseTopY
        var targetH = edge.baseHeightPx
        if (avoidDockSide == edge.side && avoidHeightPx > 0) {
            val pad = dp(ctx, 14f)
            val avoidTop = avoidTopY - pad
            val avoidBottom = avoidTopY + avoidHeightPx + pad
            if (avoidBottom > targetY && avoidTop < targetY + targetH) {
                val minTop = dp(ctx, 48f)
                val maxBottom = (edge.screenHeightPx - dp(ctx, 48f)).coerceAtLeast(minTop + dp(ctx, 96f))
                val spaceAbove = (avoidTop - minTop).coerceAtLeast(0)
                val spaceBelow = (maxBottom - avoidBottom).coerceAtLeast(0)
                val canFitBelow = spaceBelow >= edge.baseHeightPx
                val canFitAbove = spaceAbove >= edge.baseHeightPx
                when {
                    canFitBelow && canFitAbove -> {
                        val belowDist = abs(avoidBottom - edge.baseTopY)
                        val aboveDist = abs((avoidTop - edge.baseHeightPx) - edge.baseTopY)
                        targetY = if (belowDist <= aboveDist) avoidBottom else (avoidTop - edge.baseHeightPx)
                    }
                    canFitBelow -> {
                        targetY = avoidBottom
                    }
                    canFitAbove -> {
                        targetY = avoidTop - edge.baseHeightPx
                    }
                    spaceBelow >= spaceAbove -> {
                        targetY = avoidBottom
                        targetH = spaceBelow.coerceAtLeast(dp(ctx, 72f))
                    }
                    else -> {
                        targetH = spaceAbove.coerceAtLeast(dp(ctx, 72f))
                        targetY = (avoidTop - targetH).coerceAtLeast(minTop)
                    }
                }
            }
        }
        if (edge.lp.y != targetY || edge.lp.height != targetH) {
            edge.lp.y = targetY
            edge.lp.height = targetH
            if (edge.view.isAttachedToWindow) {
                runCatching { edge.wm.updateViewLayout(edge.view, edge.lp) }
            }
        }
    }

    fun sync(context: Context, config: CapsuleConfig) {
        val ctx = context.applicationContext
        appContext = ctx
        mainHandler.post {
            dismissAllInternal()
            if (!config.enableEdgeSideVolume) return@post

            val isLandscape = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            if (isLandscape && config.edgeSideVolumeDisableInLandscape) {
                return@post
            }

            val sides = when (config.edgeSideVolumeSide) {
                "left" -> listOf("left")
                "both" -> listOf("left", "right")
                else -> listOf("right")
            }

            bypassPackages = config.edgeSideVolumeBypassPackages
            longPressYieldMs = config.edgeSideVolumeLongPressYieldSec.coerceIn(3, 15) * 1000L
            bypassedByForegroundApp = false
            sides.forEach { side ->
                mountEdge(ctx, config, side)
            }
            mainHandler.removeCallbacks(fgBypassWatcher)
            if (bypassPackages.isNotEmpty() && mountedEdges.isNotEmpty()) {
                mainHandler.post(fgBypassWatcher)
            }
        }
    }

    fun dismissAll() {
        edgeSlidingNow = false
        mainHandler.post {
            dismissAllInternal()
        }
    }

    private fun dismissAllInternal() {
        mainHandler.removeCallbacks(fgBypassWatcher)
        yieldRestoreRunnables.values.forEach { mainHandler.removeCallbacks(it) }
        yieldRestoreRunnables.clear()
        bypassedByForegroundApp = false
        mountedEdges.forEach { edge ->
            edge.view.resetActiveSlideMode()
            runCatching { edge.wm.removeViewImmediate(edge.view) }.onFailure {
                runCatching {
                    appContext?.getSystemService(WindowManager::class.java)?.removeViewImmediate(edge.view)
                }
            }
        }
        mountedEdges.clear()
    }

    private fun mountEdge(ctx: Context, cfg: CapsuleConfig, side: String) {
        val sysWm = ctx.getSystemService(WindowManager::class.java) ?: return
        val bounds = sysWm.currentWindowMetrics.bounds
        val widthPx = dp(ctx, cfg.edgeSideVolumeWidthDp.coerceIn(14, 56).toFloat())
        val heightPx = dp(ctx, cfg.edgeSideVolumeHeightDp.coerceIn(120, 320).toFloat())
        val insetPx = dp(ctx, cfg.edgeSideVolumeInsetDp.coerceIn(0, 12).toFloat())
        val centerY = (bounds.height() * cfg.edgeSideVolumeOffsetYPercent.coerceIn(15, 75)) / 100
        val topY = (centerY - heightPx / 2).coerceIn(
            dp(ctx, 48f),
            (bounds.height() - heightPx - dp(ctx, 48f)).coerceAtLeast(dp(ctx, 48f))
        )

        val view = EdgeTriggerView(
            ctx = ctx,
            side = side,
            showHint = cfg.edgeSideVolumeShowHint,
            requireSlideToWake = cfg.edgeSideVolumeRequireSlideToWake,
            slideThresholdDp = cfg.edgeSideVolumeSlideThresholdDp.coerceIn(2, 36),
            doubleTapMinGapMs = cfg.edgeSideVolumeDoubleTapMinMs.coerceIn(0, 240).toLong(),
            doubleTapGapMs = cfg.edgeSideVolumeDoubleTapMs.coerceIn(150, 600).toLong(),
            instantTapPassthrough = cfg.edgeSideVolumeInstantTapPassthrough,
            accentColor = cfg.resolveMiniPillAccentColor()
        )

        fun buildLp(type: Int): WindowManager.LayoutParams = WindowManager.LayoutParams(
            widthPx,
            heightPx,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or (if (side == "left") Gravity.START else Gravity.END)
            x = insetPx
            y = topY
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        // 优先使用 TYPE_APPLICATION_OVERLAY（位于系统原生侧滑返回手势层之下）
        var mounted = false
        if (UniversalBannerHost.canDrawOverlay(ctx)) {
            mounted = runCatching {
                val lp = buildLp(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                val edge = MountedEdge(side, view, sysWm, lp, topY, heightPx, bounds.height())
                applyAvoidanceToEdge(edge)
                sysWm.addView(view, lp)
                mountedEdges.add(edge)
                true
            }.onFailure { e ->
                AppLogger.w("EdgeVolume", "曲面侧边热区($side)应用悬浮层挂载失败：${e.message}")
            }.getOrDefault(false)
        }
        val a11yWm = CapsuleOverlayAccessibilityService.getWindowManagerOrNull()
        if (!mounted && a11yWm != null) {
            mounted = runCatching {
                val lp = buildLp(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                val edge = MountedEdge(side, view, a11yWm, lp, topY, heightPx, bounds.height())
                applyAvoidanceToEdge(edge)
                a11yWm.addView(view, lp)
                mountedEdges.add(edge)
                true
            }.getOrDefault(false)
        }
    }

    private fun dp(ctx: Context, value: Float): Int =
        (value * ctx.resources.displayMetrics.density).toInt()

    private class EdgeTriggerView(
        ctx: Context,
        private val side: String,
        private val showHint: Boolean,
        private val requireSlideToWake: Boolean,
        slideThresholdDp: Int,
        doubleTapMinGapMs: Long = 50L,
        doubleTapGapMs: Long = 300L,
        private val instantTapPassthrough: Boolean = true,
        accentColor: Int
    ) : View(ctx) {

        private enum class State {
            IDLE,
            FIRST_DOWN,
            WAITING_SECOND_TAP,
            ACTIVE_SLIDE,
            LONG_PRESS_PASSTHROUGH
        }

        private val density = ctx.resources.displayMetrics.density
        private val tapMoveSlopPx = android.view.ViewConfiguration.get(ctx).scaledTouchSlop.toFloat().coerceAtLeast(8f * density)
        private val backSwipeFallbackMinDxPx = 18f * density
        private val doubleTapMaxDistYPx = 40f * density
        // 双击就绪后必须纵向滑动 >= 18dp 才真正唤出音量条（忽略微小短滑，没滑直接松手则不唤出）
        private val minSlideEngagePx = slideThresholdDp.coerceIn(2, 36).toFloat() * density
        private val stepSlidePx = 12f * density
        private val maxExclusionHeightPx = (195f * density).toInt()

        private val maxTapDurationMs = 280L
        private val maxDoubleTapGapMs = doubleTapGapMs.coerceIn(150L, 600L)
        private val minDoubleTapGapMs = doubleTapMinGapMs.coerceIn(0L, (maxDoubleTapGapMs - 40L).coerceAtLeast(0L))
        @Volatile private var replayingTapUntilMs: Long = 0L

        fun markReplayingSingleTap(durationMs: Long) {
            replayingTapUntilMs = SystemClock.elapsedRealtime() + durationMs
        }
        private val pauseReleaseDelayMs = 1200L
        private val activeSlideHoldWindowMs = 1200L
        private val maxNormalSize = 480f

        private var state: State = State.IDLE
        private var firstDownTimeMs: Long = 0L
        private var firstUpTimeMs: Long = 0L
        private var firstDownRawX: Float = 0f
        private var firstDownRawY: Float = 0f
        private var firstTapInvalidated: Boolean = false

        // 双击后是否已通过滑动真正唤出音量条
        private var slideUnlockedByDoubleTap: Boolean = false
        private var panelSummonedInThisGesture: Boolean = false
        private var touchCaptureLocked: Boolean = false
        private var slideAnchorRawY: Float = 0f
        private var slideEngaged: Boolean = false
        private var slideEngagedAtMs: Long = 0L
        private var lastVolumeStepAtMs: Long = 0L
        private var activeLastStepRawY: Float = 0f
        private var activeUntilElapsedMs: Long = 0L
        private var isActiveRailVisible: Boolean = false

        // 长按热区自动隐身让路定时器（265ms 静止按住触发，轻震并隐身让路，方便短视频原生倍速长按）
        private val longPressPassthroughRunnable = Runnable {
            if (state == State.FIRST_DOWN && !firstTapInvalidated && !touchCaptureLocked) {
                state = State.LONG_PRESS_PASSTHROUGH
                firstTapInvalidated = true
                runCatching { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
                yieldEdgeTemporarily(side)
            }
        }

        // 单击无障碍精准透传定时器：等待双击间隔内没有第二下点击时，自动在原坐标穿透点击下方 App
        private val singleTapReplayRunnable = Runnable {
            if (state == State.WAITING_SECOND_TAP && !touchCaptureLocked) {
                state = State.IDLE
                replaySingleTapThroughEdge(side, firstDownRawX, firstDownRawY)
            }
        }

        // 用户暂停操作 1.2s 后仅立刻释放「拒绝穿透点击锁」与返回排除，
        // 若音量条仍在屏幕上则保留 slideUnlockedByDoubleTap，避免停顿 1.2s 后再滑热区无反应
        private val pauseReleaseRunnable = Runnable {
            if (!edgeSlidingNow) {
                touchCaptureLocked = false
                applyGestureExclusion(false)
                if (!VolumeOverlayController.isShowingOrPendingForEdge()) {
                    resetActiveSlideMode()
                } else {
                    invalidate()
                }
            }
        }

        private val hintRect = RectF()
        private val previewBoxRect = RectF()
        private val previewFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(64, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            style = Paint.Style.FILL
        }
        private val previewStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * density
        }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            style = Paint.Style.FILL
        }
        private val activeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(225, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            style = Paint.Style.FILL
        }
        private val activeExclusionRects = mutableListOf(Rect())

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            val w = (right - left).coerceAtLeast(1)
            val h = (bottom - top).coerceAtLeast(1)
            val exH = h.coerceAtMost(maxExclusionHeightPx)
            val exTop = ((h - exH) / 2).coerceAtLeast(0)
            activeExclusionRects[0].set(0, exTop, w, exTop + exH)
            applyGestureExclusion(isActiveRailVisible)
        }

        private fun applyGestureExclusion(exclude: Boolean) {
            runCatching {
                systemGestureExclusionRects = if (exclude) activeExclusionRects else emptyList()
            }
        }

        fun resetActiveSlideMode() {
            removeCallbacks(singleTapReplayRunnable)
            removeCallbacks(longPressPassthroughRunnable)
            removeCallbacks(pauseReleaseRunnable)
            if (state == State.LONG_PRESS_PASSTHROUGH) {
                state = State.IDLE
            }
            slideUnlockedByDoubleTap = false
            panelSummonedInThisGesture = false
            touchCaptureLocked = false
            slideEngaged = false
            isActiveRailVisible = false
            activeUntilElapsedMs = 0L
            if (state == State.ACTIVE_SLIDE) {
                state = State.IDLE
            }
            applyGestureExclusion(false)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!showHint && !isActiveRailVisible) return
            val w = width.toFloat()
            val h = height.toFloat()

            if (showHint) {
                val inset = 1.2f * density
                val corner = (w * 0.35f).coerceIn(6f * density, 16f * density)
                previewBoxRect.set(inset, inset, (w - inset).coerceAtLeast(inset + 1f), (h - inset).coerceAtLeast(inset + 1f))
                canvas.drawRoundRect(previewBoxRect, corner, corner, previewFillPaint)
                canvas.drawRoundRect(previewBoxRect, corner, corner, previewStrokePaint)
            }

            val barW = if (isActiveRailVisible) (4.5f * density) else (3.0f * density)
            val left = if (side == "left") 2.5f * density else (w - barW - 2.5f * density)
            val vPad = h * 0.10f
            hintRect.set(left, vPad, left + barW, h - vPad)
            canvas.drawRoundRect(
                hintRect,
                barW * 0.5f,
                barW * 0.5f,
                if (isActiveRailVisible) activeGlowPaint else hintPaint
            )
        }

        private fun isInteractiveScreen(): Boolean = runCatching {
            context.getSystemService(PowerManager::class.java)?.isInteractive != false
        }.getOrDefault(true)

        private fun isAbnormalPalmTouch(event: MotionEvent): Boolean {
            if (event.pointerCount > 1) return true
            if (event.size > maxNormalSize) return true
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!isInteractiveScreen()) return false
            val now = SystemClock.elapsedRealtime()
            if (now < replayingTapUntilMs) return false
            lastEdgeInteractionElapsedMs = now

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    removeCallbacks(singleTapReplayRunnable)
                    if (isAbnormalPalmTouch(event)) {
                        if (touchCaptureLocked) return true
                        state = State.IDLE
                        edgeSlidingNow = false
                        return false
                    }

                    // 只要音量条仍在显示（无论是刚双击唤出、停顿超过 1.2s 后继续滑，还是实体音量键刚唤出），
                    // 落指热区即可稳定进入滑动态（真正起滑仍需 >= minSlideEngagePx 过滤误触），彻底根治偶发滑热区无反应
                    val panelLive = VolumeOverlayController.isShowingOrPendingForEdge()
                    if (panelLive && (slideUnlockedByDoubleTap || VolumeOverlayController.isEdgeSummonedActive())) {
                        removeCallbacks(pauseReleaseRunnable)
                        slideUnlockedByDoubleTap = true
                        state = State.ACTIVE_SLIDE
                        edgeSlidingNow = true
                        touchCaptureLocked = true
                        isActiveRailVisible = true
                        panelSummonedInThisGesture = true
                        slideAnchorRawY = event.rawY
                        activeLastStepRawY = event.rawY
                        slideEngaged = false
                        activeUntilElapsedMs = now + activeSlideHoldWindowMs
                        applyGestureExclusion(true)
                        VolumeOverlayController.setExternalEdgeScrubbing(true)
                        invalidate()
                        return true
                    } else if (!panelLive && (touchCaptureLocked || slideUnlockedByDoubleTap)) {
                        resetActiveSlideMode()
                    }

                    // 检测到带明确间隔（50–300ms）的双击：先静默进入就绪态，等实际滑动 >=18dp 才唤出音量条
                    if (state == State.WAITING_SECOND_TAP) {
                        val gap = now - firstUpTimeMs
                        val dyBetweenTaps = abs(event.rawY - firstDownRawY)
                        if (gap < minDoubleTapGapMs) {
                            // 落在用户设定的极小忽略区间内：直接放弃双击判定，按普通单击/透传处理
                            AppLogger.d("EdgeVol", "热区($side) 间隔 ${gap}ms < 下限 ${minDoubleTapGapMs}ms，忽略双击直接透传")
                            state = State.IDLE
                        } else if (gap in minDoubleTapGapMs..maxDoubleTapGapMs && dyBetweenTaps <= doubleTapMaxDistYPx) {
                            removeCallbacks(pauseReleaseRunnable)
                            slideUnlockedByDoubleTap = true
                            touchCaptureLocked = true
                            state = State.ACTIVE_SLIDE
                            edgeSlidingNow = true
                            isActiveRailVisible = true
                            slideAnchorRawY = event.rawY
                            activeLastStepRawY = event.rawY
                            slideEngaged = false
                            activeUntilElapsedMs = now + activeSlideHoldWindowMs
                            applyGestureExclusion(true)
                            if (requireSlideToWake) {
                                // 进阶防误唤开关开启：双击后先静默就绪，需继续滑过 18dp 才唤出音量条
                                panelSummonedInThisGesture = false
                            } else {
                                // 默认经典模式：双击命中立刻震动并唤出音量条，松手后仍可在侧边续滑
                                panelSummonedInThisGesture = true
                                runCatching {
                                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                                VolumeOverlayController.setExternalEdgeScrubbing(true)
                                VolumeOverlayController.showFromEdgeTrigger(context, side)
                            }
                            invalidate()
                            return true
                        }
                    }

                    // 首次按下：记录基准，等待判断是单击透传、长按倍速透传、向内返回还是双击第一下
                    state = State.FIRST_DOWN
                    firstDownTimeMs = now
                    firstDownRawX = event.rawX
                    firstDownRawY = event.rawY
                    firstTapInvalidated = false
                    removeCallbacks(longPressPassthroughRunnable)
                    postDelayed(longPressPassthroughRunnable, 265L)
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (state == State.ACTIVE_SLIDE && slideUnlockedByDoubleTap) {
                        edgeSlidingNow = true
                        activeUntilElapsedMs = now + activeSlideHoldWindowMs
                        if (!slideEngaged) {
                            val totalDeltaY = slideAnchorRawY - event.rawY
                            if (abs(totalDeltaY) < minSlideEngagePx) {
                                return true
                            }
                            // 真正形成有效滑动：重置锚点丢弃唤出前积压位移，进入 260ms 二次缓入窗口
                            slideEngaged = true
                            slideEngagedAtMs = now
                            lastVolumeStepAtMs = now
                            panelSummonedInThisGesture = true
                            VolumeOverlayController.setExternalEdgeScrubbing(true)
                            if (!VolumeOverlayController.isShowing()) {
                                // 首次滑动唤出：先平滑弹出音量条并只调 1 格，绝不把唤出前滑过的多余位移一口气倾泻成多格跳变
                                VolumeOverlayController.showFromEdgeTrigger(context, side)
                            } else {
                                val dir = if (totalDeltaY > 0f) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                                VolumeOverlayController.adjustVolumeFromEdgeSlide(context, dir, side)
                            }
                            runCatching {
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            activeLastStepRawY = event.rawY
                            return true
                        }

                        // 260ms 二次缓入（Ease-In）+ 防积压事件限流：
                        // 唤出初期步距由 2.2x 平滑过渡到 1.0x，且单次事件最多步进 1 格并带 55ms 冷却，杜绝队列积压一口气猛跳
                        val elapsedSinceEngage = (now - slideEngagedAtMs).coerceAtLeast(0L)
                        val inEaseInWindow = elapsedSinceEngage < 260L
                        val t = (elapsedSinceEngage / 260f).coerceIn(0f, 1f)
                        val easeIn = t * t
                        val effectiveStepPx = stepSlidePx * (2.2f - 1.2f * easeIn)
                        val minStepCooldownMs = if (inEaseInWindow) 55L else 18L

                        val deltaY = activeLastStepRawY - event.rawY
                        if (abs(deltaY) >= effectiveStepPx) {
                            if (now - lastVolumeStepAtMs < minStepCooldownMs) {
                                // 冷却期内同步刷新锚点丢弃积压位移，防止松手前集中爆发
                                activeLastStepRawY = event.rawY
                                return true
                            }
                            val maxStepsPerEvent = if (inEaseInWindow) 1 else 2
                            val steps = (abs(deltaY) / effectiveStepPx).toInt().coerceIn(1, maxStepsPerEvent)
                            val dir = if (deltaY > 0f) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                            repeat(steps) {
                                VolumeOverlayController.adjustVolumeFromEdgeSlide(context, dir, side)
                            }
                            lastVolumeStepAtMs = now
                            runCatching {
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            // 缓入期直接锚定当前坐标彻底清零残余积压，常规期保留平滑余量
                            activeLastStepRawY = if (inEaseInWindow) {
                                event.rawY
                            } else {
                                activeLastStepRawY - (if (deltaY > 0f) steps * effectiveStepPx else -steps * effectiveStepPx)
                            }
                        }
                        return true
                    }

                    if (state == State.LONG_PRESS_PASSTHROUGH) {
                        return true
                    }

                    if (state == State.FIRST_DOWN) {
                        val dx = event.rawX - firstDownRawX
                        val dy = event.rawY - firstDownRawY
                        if (hypot(dx, dy) > tapMoveSlopPx) {
                            firstTapInvalidated = true
                            removeCallbacks(longPressPassthroughRunnable)
                        } else if ((now - firstDownTimeMs) > maxTapDurationMs) {
                            firstTapInvalidated = true
                        }
                        return true
                    }
                    return touchCaptureLocked
                }

                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPressPassthroughRunnable)
                    if (state == State.LONG_PRESS_PASSTHROUGH) {
                        // 保持隐身让路窗口运行，不立刻恢复热区，让用户松手再按原生触发倍速
                        state = State.IDLE
                        return true
                    }
                    if (state == State.ACTIVE_SLIDE) {
                        edgeSlidingNow = false
                        slideEngaged = false
                        if (!panelSummonedInThisGesture && !VolumeOverlayController.isShowing()) {
                            // 双击后未滑动就直接松手：不唤出音量条，立刻静默释放热区
                            resetActiveSlideMode()
                            return true
                        }
                        activeUntilElapsedMs = now + activeSlideHoldWindowMs
                        state = State.IDLE
                        VolumeOverlayController.setExternalEdgeScrubbing(false)
                        removeCallbacks(pauseReleaseRunnable)
                        postDelayed(pauseReleaseRunnable, pauseReleaseDelayMs)
                        return true
                    }
                    if (touchCaptureLocked) {
                        return true
                    }
                    if (state == State.FIRST_DOWN) {
                        val dur = now - firstDownTimeMs
                        val inwardDx = if (side == "left") (event.rawX - firstDownRawX) else (firstDownRawX - event.rawX)
                        val absDy = abs(event.rawY - firstDownRawY)
                        // 系统原生未拦截的偏内侧向内横滑 -> 补发系统返回
                        if (inwardDx >= backSwipeFallbackMinDxPx && inwardDx >= absDy * 0.85f) {
                            state = State.IDLE
                            runCatching {
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            CapsuleOverlayAccessibilityService.performBackAction()
                            return true
                        }
                        // 干净的单击：
                        // - 零延迟即时透传模式（默认）：抬手 0ms 立刻穿透点击下方 App，同时保留双击等待窗，间隔内再点第二下照样唤出音量条
                        // - 延迟确认模式：等待 maxDoubleTapGapMs 后无第二下点击再补发透传
                        if (!firstTapInvalidated && dur <= maxTapDurationMs) {
                            firstUpTimeMs = now
                            state = State.WAITING_SECOND_TAP
                            removeCallbacks(singleTapReplayRunnable)
                            AppLogger.i("EdgeVol", "热区($side) 识别单击 dur=${dur}ms instant=$instantTapPassthrough xy=(${firstDownRawX.toInt()},${firstDownRawY.toInt()})")
                            if (instantTapPassthrough) {
                                replaySingleTapThroughEdge(side, firstDownRawX, firstDownRawY)
                            } else {
                                postDelayed(singleTapReplayRunnable, maxDoubleTapGapMs)
                            }
                        } else {
                            AppLogger.d("EdgeVol", "热区($side) 忽略非单击 dur=${dur}ms inv=$firstTapInvalidated")
                            state = State.IDLE
                        }
                        return true
                    }
                    state = State.IDLE
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(singleTapReplayRunnable)
                    removeCallbacks(longPressPassthroughRunnable)
                    if (state == State.LONG_PRESS_PASSTHROUGH) {
                        state = State.IDLE
                        return true
                    }
                    edgeSlidingNow = false
                    slideEngaged = false
                    if (state == State.ACTIVE_SLIDE) {
                        if (!panelSummonedInThisGesture && !VolumeOverlayController.isShowing()) {
                            resetActiveSlideMode()
                        } else {
                            VolumeOverlayController.setExternalEdgeScrubbing(false)
                            removeCallbacks(pauseReleaseRunnable)
                            postDelayed(pauseReleaseRunnable, pauseReleaseDelayMs)
                        }
                    }
                    state = State.IDLE
                    return true
                }
            }
            return touchCaptureLocked
        }
    }
}
