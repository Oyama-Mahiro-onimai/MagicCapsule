package com.app.magiccapsule.service.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.app.magiccapsule.crash.AppLogger
import com.app.magiccapsule.data.CapsulePrefs
import com.app.magiccapsule.model.CapsuleConfig
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 全自主零依赖自定义美化音量条悬浮窗控制器（防掉线双通道保活版）：
 * - 主通道：无障碍 onKeyEvent 静默接管实体音量键（零原生音量条闪现）
 * - 兜底自愈通道：监听系统 VOLUME_CHANGED_ACTION 广播，即使全屏游戏/系统策略临时吞掉按键事件也能瞬间拉起
 * - 防误消保护：320ms 弹出保护窗口过滤 MagicOS 边缘伪 ACTION_OUTSIDE 事件；拖拽期间暂停自动隐藏计时
 * - 窗口自愈：实时校验 isAttachedToWindow，无障碍层失败自动降级 TYPE_APPLICATION_OVERLAY
 */
object VolumeOverlayController {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var hostView: View? = null
    private var glassBackdropDialog: LiquidGlassOpticalEngine.DualLayerGlassBackdropDialog? = null
    private var hostContext: Context? = null
    private var hostWindowManager: WindowManager? = null
    private var isExpanded: Boolean = false
    private var currentTriggeredFromEdge: Boolean = false
    private var currentShownSide: String = "right"
    private var currentShownWidthDp: Int = 34
    private var currentShownLabelMode: String = "auto"
    private var activePrimaryStream: Int = AudioManager.STREAM_MUSIC
    @Volatile
    private var shownAtElapsedMs: Long = 0L
    @Volatile
    private var lastKeyEventElapsedMs: Long = 0L
    @Volatile
    private var lastScrubElapsedMs: Long = 0L
    @Volatile
    private var edgeSummonPendingUntilMs: Long = 0L
    private var isUserScrubbing: Boolean = false

    private val sliderViews = LinkedHashMap<Int, LiquidVolumeSliderView>()
    private val pctLabels = LinkedHashMap<Int, TextView>()
    private val lastNonZeroVolumes = HashMap<Int, Int>()

    private const val AUTO_HIDE_COLLAPSED_MS = 3000L
    private const val AUTO_HIDE_EXPANDED_MS = 5500L
    private const val OUTSIDE_TOUCH_GRACE_MS = 320L

    private val autoDismissRunnable = Runnable {
        if (!isUserScrubbing && !CurvedEdgeVolumeTriggerController.isEdgeTouchRecent()) {
            dismissAnimated()
        }
    }

    // 45ms 延迟校验：防止触碰曲面侧边热区时 ACTION_OUTSIDE 比热区 ACTION_DOWN 早到 1ms 导致音量条闪退
    private val outsideDismissRunnable = Runnable {
        val elapsed = SystemClock.elapsedRealtime() - shownAtElapsedMs
        if (elapsed >= OUTSIDE_TOUCH_GRACE_MS && !isUserScrubbing && !CurvedEdgeVolumeTriggerController.isEdgeTouchRecent()) {
            dismissAnimated()
        }
    }

    fun isShowing(): Boolean = hostView?.isAttachedToWindow == true

    /**
     * 只要音量条正显示在屏幕上（含刚由侧边双击派发、尚在主线程排队挂载的 800ms 竞态窗口），
     * 均视为可继续侧边滑动调音，彻底杜绝偶发唤出后滑热区无反应。
     */
    fun isShowingOrPendingForEdge(): Boolean =
        isShowing() || SystemClock.elapsedRealtime() <= edgeSummonPendingUntilMs

    fun isEdgeSummonedActive(): Boolean =
        currentTriggeredFromEdge && isShowingOrPendingForEdge()

    fun setExternalEdgeScrubbing(active: Boolean) {
        mainHandler.post {
            isUserScrubbing = active
            if (active) {
                mainHandler.removeCallbacks(autoDismissRunnable)
                mainHandler.removeCallbacks(outsideDismissRunnable)
                // 若正好处于淡出动画中，立即中断拉回满可见度，避免侧边滑动中途被销毁
                listOfNotNull(glassBackdropDialog?.contentView, hostView).forEach { v ->
                    v.animate().cancel()
                    v.alpha = 1f
                    v.translationX = 0f
                    v.scaleX = 1f
                    v.scaleY = 1f
                }
            } else if (hostView != null) {
                scheduleAutoDismiss()
            }
        }
    }

    /**
     * 主通道：无障碍物理音量键拦截入口
     */
    fun handleHardwareVolumeKey(context: Context, direction: Int) {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(AudioManager::class.java) ?: return
        val stream = resolveActiveStream(am)
        activePrimaryStream = stream
        lastKeyEventElapsedMs = SystemClock.elapsedRealtime()
        runCatching {
            am.adjustStreamVolume(stream, direction, 0)
        }
        val cfg = runCatching { CapsulePrefs(appCtx).load() }.getOrElse { CapsuleConfig() }
        mainHandler.post {
            showOrUpdate(appCtx, cfg, stream, expanded = isExpanded)
        }
    }

    /**
     * 兜底自愈通道：系统音量变化广播入口（当游戏/系统吞掉无障碍按键事件时自动接手弹出）
     */
    fun handleSystemVolumeBroadcast(context: Context, streamType: Int) {
        val now = SystemClock.elapsedRealtime()
        // 2000ms 内由实体按键、侧边双击/滑动或滑块拖拽触发过调音时，彻底忽略系统延迟回推的 VOLUME_CHANGED_ACTION，
        // 防止在左侧滑完松手后被延迟广播幽灵唤出到右侧并贴边覆盖热区
        if (now - lastKeyEventElapsedMs in 0L..2000L) return
        if (isUserScrubbing || (now - lastScrubElapsedMs in 0L..2000L)) return
        if (CurvedEdgeVolumeTriggerController.isEdgeTouchRecent()) return
        val appCtx = context.applicationContext
        val baseCfg = runCatching { CapsulePrefs(appCtx).load() }.getOrNull() ?: return
        if (!baseCfg.enableCustomVolumePanel) return
        val safeStream = when (streamType) {
            AudioManager.STREAM_MUSIC,
            AudioManager.STREAM_RING,
            AudioManager.STREAM_ALARM,
            AudioManager.STREAM_VOICE_CALL -> streamType
            else -> AudioManager.STREAM_MUSIC
        }
        activePrimaryStream = safeStream
        mainHandler.post {
            if (isShowing()) {
                val am = appCtx.getSystemService(AudioManager::class.java)
                if (am != null) {
                    refreshAllStreams(am)
                    scheduleAutoDismiss()
                }
                return@post
            }
            showOrUpdate(appCtx, baseCfg, safeStream, expanded = isExpanded, triggeredFromEdge = false)
        }
    }

    /**
     * 曲面侧边热区双击唤出入口：直接停靠在触发侧显示美化音量条
     */
    fun showFromEdgeTrigger(context: Context, side: String) {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(AudioManager::class.java) ?: return
        val stream = resolveActiveStream(am)
        activePrimaryStream = stream
        val now = SystemClock.elapsedRealtime()
        lastKeyEventElapsedMs = now
        lastScrubElapsedMs = now
        edgeSummonPendingUntilMs = now + 800L
        currentTriggeredFromEdge = true
        currentShownSide = if (side == "left") "left" else "right"
        val baseCfg = runCatching { CapsulePrefs(appCtx).load() }.getOrElse { CapsuleConfig() }
        val cfg = baseCfg.copy(volumePanelSide = if (side == "left") "left" else "right")
        mainHandler.post {
            showOrUpdate(appCtx, cfg, stream, expanded = isExpanded, triggeredFromEdge = true)
        }
    }

    /**
     * 曲面侧边热区相对滑动步进调音入口
     */
    fun adjustVolumeFromEdgeSlide(context: Context, direction: Int, side: String) {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(AudioManager::class.java) ?: return
        val stream = resolveActiveStream(am)
        activePrimaryStream = stream
        val now = SystemClock.elapsedRealtime()
        lastKeyEventElapsedMs = now
        lastScrubElapsedMs = now
        edgeSummonPendingUntilMs = now + 800L
        currentTriggeredFromEdge = true
        currentShownSide = if (side == "left") "left" else "right"
        runCatching {
            am.adjustStreamVolume(stream, direction, 0)
        }
        val baseCfg = runCatching { CapsulePrefs(appCtx).load() }.getOrElse { CapsuleConfig() }
        val cfg = baseCfg.copy(volumePanelSide = if (side == "left") "left" else "right")
        mainHandler.post {
            showOrUpdate(appCtx, cfg, stream, expanded = isExpanded, triggeredFromEdge = true)
        }
    }

    fun showPreview(context: Context, config: CapsuleConfig) {
        val appCtx = context.applicationContext
        activePrimaryStream = AudioManager.STREAM_MUSIC
        mainHandler.post {
            showOrUpdate(appCtx, config, AudioManager.STREAM_MUSIC, expanded = false)
        }
    }

    fun dismissImmediate() {
        mainHandler.post {
            mainHandler.removeCallbacks(autoDismissRunnable)
            isUserScrubbing = false
            removeCurrentView()
        }
    }

    private fun resolveActiveStream(am: AudioManager): Int {
        return when (am.mode) {
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION -> AudioManager.STREAM_VOICE_CALL
            AudioManager.MODE_RINGTONE -> AudioManager.STREAM_RING
            else -> AudioManager.STREAM_MUSIC
        }
    }

    private fun showOrUpdate(ctx: Context, cfg: CapsuleConfig, primaryStream: Int, expanded: Boolean, triggeredFromEdge: Boolean = false) {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        val sysWm = ctx.getSystemService(WindowManager::class.java) ?: return
        hostContext = ctx

        // 严格校验视图是否真正挂载在窗口中；若被系统回收/剥离，先清理再重建
        val existing = hostView
        if (existing != null && !existing.isAttachedToWindow) {
            removeCurrentView()
        }

        val requestedSide = if (cfg.volumePanelSide == "left") "left" else "right"
        val requestedWidthDp = cfg.volumePanelWidthDp.coerceIn(18, 44)
        val requestedLabelMode = cfg.volumePanelLabelMode.ifBlank { "auto" }
        if (hostView != null && hostView!!.isAttachedToWindow && isExpanded == expanded && currentShownSide == requestedSide && currentShownWidthDp == requestedWidthDp && currentShownLabelMode == requestedLabelMode && sliderViews.containsKey(primaryStream)) {
            mainHandler.removeCallbacks(outsideDismissRunnable)
            // 若正处于淡出动画中，立即中断淡出并拉回满可见度（同步恢复底层液态玻璃）
            listOfNotNull(glassBackdropDialog?.contentView, hostView).forEach { v ->
                v.animate().cancel()
                v.alpha = 1f
                v.translationX = 0f
                v.scaleX = 1f
                v.scaleY = 1f
            }
            shownAtElapsedMs = SystemClock.elapsedRealtime()
            refreshAllStreams(am)
            scheduleAutoDismiss()
            return
        }

        removeCurrentView()
        isExpanded = expanded
        currentTriggeredFromEdge = triggeredFromEdge
        currentShownSide = requestedSide
        currentShownWidthDp = requestedWidthDp
        currentShownLabelMode = requestedLabelMode
        sliderViews.clear()
        pctLabels.clear()

        val streamsToShow: List<Pair<Int, String>> = if (expanded) {
            listOf(
                AudioManager.STREAM_MUSIC to "媒体",
                AudioManager.STREAM_RING to "铃声",
                AudioManager.STREAM_ALARM to "闹钟",
                AudioManager.STREAM_VOICE_CALL to "通话"
            )
        } else {
            val label = when (primaryStream) {
                AudioManager.STREAM_VOICE_CALL -> "通话"
                AudioManager.STREAM_RING -> "铃声"
                AudioManager.STREAM_ALARM -> "闹钟"
                else -> "媒体"
            }
            listOf(primaryStream to label)
        }

        val bgInt = cfg.resolveMiniPillBgColor()
        val textInt = cfg.resolveMiniPillTextColor()
        val accentInt = cfg.resolveMiniPillAccentColor()
        val isRight = cfg.volumePanelSide != "left"

        // 收起态：整个音量条面板（含上下边距、标题、百分比与按钮区域）统一作为相对滑动控制区，
        // 严格忽略首次点击、绝不跳变到点击处；短点文字/按钮仍保留静音与展开功能
        val container = object : VolumeDragLayout(ctx) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    val elapsed = SystemClock.elapsedRealtime() - shownAtElapsedMs
                    // 320ms 保护窗 + 45ms 跨窗竞态缓冲：让曲面侧边热区 ACTION_DOWN 先落地，彻底杜绝碰绿条导致音量条闪退
                    if (elapsed >= OUTSIDE_TOUCH_GRACE_MS && !isUserScrubbing && !CurvedEdgeVolumeTriggerController.isEdgeTouchRecent()) {
                        mainHandler.removeCallbacks(outsideDismissRunnable)
                        mainHandler.postDelayed(outsideDismissRunnable, 45L)
                    }
                    return true
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val hPadDp = (requestedWidthDp * 0.28f).coerceIn(5f, 10f)
            setPadding(dp(ctx, hPadDp), dp(ctx, 11f), dp(ctx, hPadDp), dp(ctx, 11f))
            background = OverlaySurfaceStyleRenderer.buildSurfaceDrawable(
                ctx = ctx,
                style = cfg.appVisualStyle,
                bgInt = bgInt,
                accentColor = accentInt,
                kind = OverlaySurfaceStyleRenderer.SurfaceKind.CARD,
                isLandscape = false,
                liquidGlassOpacityPercent = cfg.liquidGlassOpacityPercent,
                liquidGlassBevelDp = cfg.liquidGlassBevelDp,
                liquidGlassSpecularPercent = cfg.liquidGlassSpecularPercent,
                liquidGlassDispersionPercent = cfg.liquidGlassDispersionPercent
            )
            elevation = if (cfg.appVisualStyle == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS) 0f else dp(ctx, 10f).toFloat()
        }

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        streamsToShow.forEachIndexed { idx, (streamType, streamLabel) ->
            val maxVol = am.getStreamMaxVolume(streamType).coerceAtLeast(1)
            val curVol = am.getStreamVolume(streamType).coerceIn(0, maxVol)
            if (curVol > 0) lastNonZeroVolumes[streamType] = curVol

            val col = VolumeDragLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) marginStart = dp(ctx, 10f)
                }
            }

            val isVerticalLabel = requestedLabelMode == "vertical" || (requestedLabelMode == "auto" && requestedWidthDp <= 22)
            val adaptiveLabelSp = when (requestedLabelMode) {
                "horizontal" -> 11f
                "vertical" -> (requestedWidthDp * 0.38f).coerceIn(8.5f, 11f)
                else -> (requestedWidthDp * 0.34f).coerceIn(8f, 11f)
            }
            val adaptivePctSp = when (requestedLabelMode) {
                "horizontal" -> 10.5f
                else -> (requestedWidthDp * 0.31f).coerceIn(7.5f, 10.5f)
            }
            val formattedStreamLabel = if (isVerticalLabel && streamLabel.length >= 2) {
                streamLabel.toCharArray().joinToString("\n")
            } else {
                streamLabel
            }
            val labelTv = TextView(ctx).apply {
                text = formattedStreamLabel
                setTextColor(textInt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, adaptiveLabelSp)
                setTypeface(null, Typeface.BOLD)
                includeFontPadding = false
                if (isVerticalLabel) {
                    setLineSpacing(0f, 0.92f)
                } else {
                    maxLines = 1
                    isSingleLine = true
                }
                gravity = Gravity.CENTER
                val labelHPad = if (requestedWidthDp <= 24 && requestedLabelMode != "horizontal") 0 else dp(ctx, 3f)
                setPadding(labelHPad, dp(ctx, 2f), labelHPad, dp(ctx, 5f))
                setOnClickListener {
                    val now = am.getStreamVolume(streamType)
                    val target = if (now > 0) {
                        lastNonZeroVolumes[streamType] = now
                        0
                    } else {
                        (lastNonZeroVolumes[streamType] ?: (maxVol / 3).coerceAtLeast(1)).coerceIn(1, maxVol)
                    }
                    runCatching { am.setStreamVolume(streamType, target, 0) }
                    refreshAllStreams(am)
                    scheduleAutoDismiss()
                }
            }
            col.addView(labelTv)

            val slider = LiquidVolumeSliderView(
                ctx = ctx,
                accentColor = accentInt,
                trackBgColor = Color.argb(65, 255, 255, 255)
            ).apply {
                layoutParams = LinearLayout.LayoutParams(dp(ctx, requestedWidthDp.toFloat()), dp(ctx, 152f))
                setProgressFraction(curVol.toFloat() / maxVol.toFloat(), animate = false)
                onScrubStateChanged = { scrubbing ->
                    isUserScrubbing = scrubbing
                    if (scrubbing) {
                        mainHandler.removeCallbacks(autoDismissRunnable)
                    } else {
                        scheduleAutoDismiss()
                    }
                }
                onScrubFraction = { frac ->
                    lastScrubElapsedMs = SystemClock.elapsedRealtime()
                    val targetVol = (frac * maxVol).roundToInt().coerceIn(0, maxVol)
                    if (am.getStreamVolume(streamType) != targetVol) {
                        runCatching { am.setStreamVolume(streamType, targetVol, 0) }
                    }
                    if (targetVol > 0) lastNonZeroVolumes[streamType] = targetVol
                    pctLabels[streamType]?.text = "${(targetVol * 100f / maxVol).roundToInt()}%"
                }
            }
            sliderViews[streamType] = slider
            // 展开多轨时每条音轨整列为控制区；单轨收起态时整个音量条面板为控制区
            if (expanded) {
                col.bindSlider(slider)
            } else {
                container.bindSlider(slider)
            }
            col.addView(slider)

            val pctTv = TextView(ctx).apply {
                text = "${(curVol * 100f / maxVol).roundToInt()}%"
                setTextColor(textInt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, adaptivePctSp)
                setTypeface(null, Typeface.BOLD)
                includeFontPadding = false
                maxLines = 1
                isSingleLine = true
                gravity = Gravity.CENTER
                setPadding(0, dp(ctx, 5f), 0, dp(ctx, 2f))
            }
            pctLabels[streamType] = pctTv
            col.addView(pctTv)

            row.addView(col)
        }
        container.addView(row)

        val toggleBtn = TextView(ctx).apply {
            text = if (expanded) "收起" else "⋯"
            setTextColor(textInt)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (expanded) 11f else 15f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 10f), dp(ctx, 4f), dp(ctx, 10f), dp(ctx, 2f))
            setOnClickListener {
                showOrUpdate(ctx, cfg, primaryStream, expanded = !expanded, triggeredFromEdge = currentTriggeredFromEdge)
            }
        }
        container.addView(toggleBtn)

        val bounds = sysWm.currentWindowMetrics.bounds
        val yOffset = ((bounds.height() * cfg.volumePanelOffsetYPercent.coerceIn(15, 80)) / 100) - dp(ctx, 105f)
        // 仅当由曲面侧边双击/滑动唤出时才向内让位，避免遮挡侧边滑轨；实体音量键唤出始终保持贴边显示 (10dp)
        val edgeSameSide = triggeredFromEdge && cfg.enableEdgeSideVolume &&
            (cfg.edgeSideVolumeSide == "both" || cfg.edgeSideVolumeSide == (if (isRight) "right" else "left"))
        val posX = dp(ctx, if (edgeSameSide) (cfg.edgeSideVolumeInsetDp.coerceIn(0, 12) + cfg.edgeSideVolumeWidthDp.coerceIn(14, 56) + 12).coerceAtMost(72).toFloat() else 10f)
        val posY = yOffset.coerceAtLeast(dp(ctx, 60f))
        val grav = Gravity.TOP or (if (isRight) Gravity.END else Gravity.START)

        fun buildLp(type: Int): WindowManager.LayoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = grav
            x = posX
            y = posY
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        val isLiquidGlass = cfg.appVisualStyle == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS
        val savedGlassDrawable = if (isLiquidGlass) container.background else null
        val cornerPx = dp(ctx, 26f).toFloat()
        val blurPx = dp(ctx, cfg.liquidGlassBlurRadiusDp.coerceIn(0, 60).toFloat())

        fun tryMountGlassDialog(winType: Int) {
            if (!isLiquidGlass || savedGlassDrawable == null) return
            val dlg = LiquidGlassOpticalEngine.DualLayerGlassBackdropDialog(
                ctx = ctx,
                windowType = winType,
                glassDrawable = savedGlassDrawable,
                cornerRadiusPx = cornerPx,
                blurRadiusPx = blurPx,
                initialWidth = 1,
                initialHeight = 1,
                gravity = grav,
                x = posX,
                y = posY,
                cutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            )
            if (dlg.show()) {
                container.background = null
                glassBackdropDialog = dlg
            }
        }

        // 双通道窗口挂载：优先无障碍置顶层，失败或未连接时无缝回退 TYPE_APPLICATION_OVERLAY
        val a11yWm = com.app.magiccapsule.service.CapsuleOverlayAccessibilityService.getWindowManagerOrNull()
        var mounted = false
        if (a11yWm != null) {
            mounted = runCatching {
                tryMountGlassDialog(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                a11yWm.addView(container, buildLp(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY))
                hostWindowManager = a11yWm
                true
            }.onFailure {
                glassBackdropDialog?.dismissSafely()
                glassBackdropDialog = null
            }.getOrDefault(false)
        }
        if (!mounted && com.app.magiccapsule.service.UniversalBannerHost.canDrawOverlay(ctx)) {
            mounted = runCatching {
                tryMountGlassDialog(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                sysWm.addView(container, buildLp(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY))
                hostWindowManager = sysWm
                true
            }.onFailure { e ->
                glassBackdropDialog?.dismissSafely()
                glassBackdropDialog = null
                AppLogger.w("Volume", "自定义美化音量条降级挂载失败：${e.message}")
            }.getOrDefault(false)
        }

        if (mounted) {
            hostView = container
            shownAtElapsedMs = SystemClock.elapsedRealtime()
            if (glassBackdropDialog != null) {
                container.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
                    val dlg = glassBackdropDialog ?: return@addOnLayoutChangeListener
                    dlg.updateBounds(
                        width = (r - l).coerceAtLeast(1),
                        height = (b - t).coerceAtLeast(1),
                        x = posX,
                        y = posY,
                        gravity = grav
                    )
                }
            }
            val startTx = dp(ctx, if (isRight) 28f else -28f).toFloat()
            listOfNotNull(glassBackdropDialog?.contentView, container).forEach { targetView ->
                targetView.alpha = 0f
                targetView.translationX = startTx
                targetView.scaleX = 0.92f
                targetView.scaleY = 0.92f
                targetView.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(200L)
                    .setInterpolator(OvershootInterpolator(1.04f))
                    .start()
            }
            scheduleAutoDismiss()
        }
    }

    private fun refreshAllStreams(am: AudioManager) {
        sliderViews.forEach { (streamType, slider) ->
            val maxVol = am.getStreamMaxVolume(streamType).coerceAtLeast(1)
            val curVol = am.getStreamVolume(streamType).coerceIn(0, maxVol)
            if (curVol > 0) lastNonZeroVolumes[streamType] = curVol
            val lbl = pctLabels[streamType]
            slider.onAnimatedFractionChanged = { frac ->
                lbl?.text = "${(frac * 100f).roundToInt().coerceIn(0, 100)}%"
            }
            slider.setProgressFraction(curVol.toFloat() / maxVol.toFloat(), animate = true)
        }
    }

    private fun scheduleAutoDismiss() {
        mainHandler.removeCallbacks(autoDismissRunnable)
        val delay = if (isExpanded) AUTO_HIDE_EXPANDED_MS else AUTO_HIDE_COLLAPSED_MS
        mainHandler.postDelayed(autoDismissRunnable, delay)
    }

    private fun dismissAnimated() {
        val v = hostView ?: return
        val bg = glassBackdropDialog?.contentView
        val cfg = hostContext?.let { runCatching { CapsulePrefs(it).load() }.getOrNull() }
        val isRight = cfg?.volumePanelSide != "left"
        val endTx = dp(v.context, if (isRight) 24f else -24f).toFloat()
        bg?.animate()?.cancel()
        bg?.animate()
            ?.alpha(0f)
            ?.translationX(endTx)
            ?.scaleX(0.94f)
            ?.scaleY(0.94f)
            ?.setDuration(170L)
            ?.setInterpolator(DecelerateInterpolator())
            ?.start()
        v.animate().cancel()
        v.animate()
            .alpha(0f)
            .translationX(endTx)
            .scaleX(0.94f)
            .scaleY(0.94f)
            .setDuration(170L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (hostView === v) {
                    removeCurrentView()
                }
            }
            .start()
    }

    private fun removeCurrentView() {
        val v = hostView
        val bgDlg = glassBackdropDialog
        val wm = hostWindowManager
        hostView = null
        glassBackdropDialog = null
        hostWindowManager = null
        isExpanded = false
        currentTriggeredFromEdge = false
        edgeSummonPendingUntilMs = 0L
        isUserScrubbing = false
        sliderViews.clear()
        pctLabels.clear()
        bgDlg?.dismissSafely()
        CurvedEdgeVolumeTriggerController.onVolumePanelDismissed()
        if (v != null) {
            runCatching { wm?.removeViewImmediate(v) }.onFailure {
                runCatching { hostContext?.getSystemService(WindowManager::class.java)?.removeViewImmediate(v) }
            }
        }
    }

    private fun dp(ctx: Context, value: Float): Int =
        (value * ctx.resources.displayMetrics.density).toInt()

    /**
     * 整条音量条控制区容器（防误触相对滑动引擎）：
     * - 忽略首次点击（ACTION_DOWN / 未形成有效滑动的轻触不改变音量、绝不跳变到点击处）
     * - 将整个音量条（含外边距、标题、滑轨、百分比与底栏区域）设为统一滑动控制区
     * - 纵向拖动超过防抖阈值后，以当前实际音量为基准按相对位移 Δy 平滑增减，绝不跳变
     * - 短按「媒体/⋯」仍正常透传给子按钮触发静音或展开
     */
    private open class VolumeDragLayout(ctx: Context) : LinearLayout(ctx) {
        private var targetSlider: LiquidVolumeSliderView? = null
        private val dragSlopPx: Float = (ViewConfiguration.get(ctx).scaledTouchSlop * 1.15f)
            .coerceIn(10f * ctx.resources.displayMetrics.density, 16f * ctx.resources.displayMetrics.density)

        private var downRawY: Float = 0f
        private var dragAnchorRawY: Float = 0f
        private var dragStartFrac: Float = 0f
        private var isDragging: Boolean = false
        private var touchDownActive: Boolean = false

        fun bindSlider(slider: LiquidVolumeSliderView) {
            targetSlider = slider
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            val slider = targetSlider ?: return super.onInterceptTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = ev.rawY
                    isDragging = false
                    touchDownActive = true
                    // 不拦截首次按下：放行短点给静音/展开按钮，且绝不改变音量
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!touchDownActive) return false
                    if (!isDragging && abs(ev.rawY - downRawY) >= dragSlopPx) {
                        beginRelativeDrag(slider, ev.rawY)
                        return true
                    }
                    return isDragging
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touchDownActive = false
                    if (isDragging) {
                        endRelativeDrag(slider)
                    }
                    return false
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val slider = targetSlider ?: return super.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    downRawY = event.rawY
                    isDragging = false
                    touchDownActive = true
                    // 忽略首次点击：仅暂停自动隐藏，拒绝跳变到点击处
                    slider.onScrubStateChanged?.invoke(true)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    if (!isDragging) {
                        if (abs(event.rawY - downRawY) < dragSlopPx) {
                            return true
                        }
                        beginRelativeDrag(slider, event.rawY)
                    }
                    updateRelativeDrag(slider, event.rawY)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touchDownActive = false
                    if (isDragging) {
                        endRelativeDrag(slider)
                    } else {
                        slider.onScrubStateChanged?.invoke(false)
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        private fun beginRelativeDrag(slider: LiquidVolumeSliderView, rawY: Float) {
            isDragging = true
            dragAnchorRawY = rawY
            dragStartFrac = slider.getProgressFraction()
            parent?.requestDisallowInterceptTouchEvent(true)
            slider.onScrubStateChanged?.invoke(true)
            slider.setEngagedVisual(true)
            runCatching {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }

        private fun updateRelativeDrag(slider: LiquidVolumeSliderView, rawY: Float) {
            val trackH = slider.height.toFloat().coerceAtLeast(120f * resources.displayMetrics.density)
            val deltaFrac = (dragAnchorRawY - rawY) / trackH
            val nextFrac = (dragStartFrac + deltaFrac).coerceIn(0f, 1f)
            slider.setProgressFraction(nextFrac, animate = false)
            slider.onScrubFraction?.invoke(nextFrac)
        }

        private fun endRelativeDrag(slider: LiquidVolumeSliderView) {
            isDragging = false
            slider.setEngagedVisual(false)
            slider.onScrubStateChanged?.invoke(false)
        }
    }

    private class LiquidVolumeSliderView(
        ctx: Context,
        accentColor: Int,
        trackBgColor: Int
    ) : View(ctx) {

        var onScrubFraction: ((Float) -> Unit)? = null
        var onScrubStateChanged: ((Boolean) -> Unit)? = null
        var onAnimatedFractionChanged: ((Float) -> Unit)? = null

        private var displayFraction: Float = 0.5f
        private var targetFraction: Float = 0.5f
        private var anim: ValueAnimator? = null
        private val trackRect = RectF()
        private val fillRect = RectF()
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = trackBgColor
            style = Paint.Style.FILL
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.FILL
        }
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 255, 255, 255)
            style = Paint.Style.FILL
        }

        fun getProgressFraction(): Float = displayFraction

        fun setEngagedVisual(engaged: Boolean) {
            sheenPaint.color = if (engaged) Color.argb(225, 255, 255, 255) else Color.argb(120, 255, 255, 255)
            invalidate()
        }

        fun setProgressFraction(target: Float, animate: Boolean) {
            val clamped = target.coerceIn(0f, 1f)
            if (animate && anim?.isRunning == true && abs(targetFraction - clamped) < 0.002f) {
                return
            }
            targetFraction = clamped
            anim?.cancel()
            if (!animate || abs(displayFraction - clamped) < 0.001f) {
                displayFraction = clamped
                onAnimatedFractionChanged?.invoke(displayFraction)
                invalidate()
                return
            }
            anim = ValueAnimator.ofFloat(displayFraction, clamped).apply {
                duration = 135L
                interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
                addUpdateListener {
                    displayFraction = it.animatedValue as Float
                    onAnimatedFractionChanged?.invoke(displayFraction)
                    invalidate()
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val radius = w * 0.5f
            trackRect.set(0f, 0f, w, h)
            canvas.drawRoundRect(trackRect, radius, radius, trackPaint)

            if (displayFraction > 0.005f) {
                val fillH = (h * displayFraction).coerceAtLeast(w * 0.65f).coerceAtMost(h)
                fillRect.set(0f, h - fillH, w, h)
                canvas.drawRoundRect(fillRect, radius, radius, fillPaint)
                val barW = w * 0.44f
                val barH = (w * 0.10f).coerceAtLeast(2.5f)
                val barX = (w - barW) * 0.5f
                val barY = (h - fillH + barH * 1.6f).coerceAtMost(h - barH * 2f)
                canvas.drawRoundRect(
                    barX, barY, barX + barW, barY + barH,
                    barH * 0.5f, barH * 0.5f, sheenPaint
                )
            }
        }
    }
}
