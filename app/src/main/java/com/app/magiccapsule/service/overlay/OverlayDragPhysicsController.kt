package com.app.magiccapsule.service.overlay

import kotlin.math.exp
import kotlin.math.hypot

/**
 * 悬浮窗拖拽 120Hz 指数阻尼惯性物理控制器（从 UniversalBannerHost 抽离的独立纯物理模块）：
 * - 高初速丝滑延展，触边柔和收束（exp(-dt * FRICTION_LAMBDA)）
 * - 支持侧边停靠 X 轴锁定、安全边界夹紧与低速收束判定
 * - 零 View/WindowManager 强引用，无泄漏风险
 */
class OverlayDragPhysicsController(
    private val frictionLambda: Float = 8.2f,
    private val settleSpeedPxPerSec: Double = 32.0
) {
    data class GlideBounds(
        val minX: Float,
        val maxX: Float,
        val minY: Float,
        val maxY: Float,
        val lockX: Boolean,
        val lockedX: Float = 0f
    )

    data class GlideStepResult(
        val x: Int,
        val y: Int,
        val settled: Boolean
    )

    var isGliding: Boolean = false
        private set

    private var posX: Float = 0f
    private var posY: Float = 0f
    private var velX: Float = 0f
    private var velY: Float = 0f
    private var lastFrameNs: Long = 0L

    fun start(startX: Float, startY: Float, vx: Float, vy: Float) {
        isGliding = true
        posX = startX
        posY = startY
        velX = vx
        velY = vy
        lastFrameNs = 0L
    }

    fun cancel() {
        isGliding = false
        velX = 0f
        velY = 0f
        lastFrameNs = 0L
    }

    fun stepFrame(frameTimeNanos: Long, bounds: GlideBounds): GlideStepResult {
        val dt = if (lastFrameNs == 0L) {
            0.008f
        } else {
            ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.033f)
        }
        lastFrameNs = frameTimeNanos

        val decay = exp(-dt * frictionLambda)
        velX *= decay
        velY *= decay

        var nextX = posX + velX * dt
        var nextY = posY + velY * dt

        if (bounds.lockX) {
            nextX = bounds.lockedX
            velX = 0f
        } else {
            if (nextX <= bounds.minX) {
                nextX = bounds.minX
                velX = 0f
            } else if (nextX >= bounds.maxX) {
                nextX = bounds.maxX
                velX = 0f
            }
        }

        if (nextY <= bounds.minY) {
            nextY = bounds.minY
            velY = 0f
        } else if (nextY >= bounds.maxY) {
            nextY = bounds.maxY
            velY = 0f
        }

        posX = nextX
        posY = nextY

        val settled = hypot(velX.toDouble(), velY.toDouble()) < settleSpeedPxPerSec
        if (settled) {
            isGliding = false
        }
        return GlideStepResult(
            x = nextX.toInt(),
            y = nextY.toInt(),
            settled = settled
        )
    }
}
