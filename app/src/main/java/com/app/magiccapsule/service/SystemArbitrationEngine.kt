package com.app.magiccapsule.service

import android.content.Context
import android.location.Location
import android.location.LocationRequest
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewConfiguration
import java.util.concurrent.ConcurrentHashMap

/**
 * 基于 Android Developers 官方 API 规范的「状态机、权重计算、软硬件去重/消抖与 GNSS 质量门控」统一引擎：
 * - 官方 LocationRequest.Builder (API 31+)：通过 setMinUpdateDistanceMeters(Float) 与 setMinUpdateIntervalMillis(Long)
 *   将空间去重与时间消抖下沉至 GNSS / Fused Location HAL 层执行
 * - 官方 Location.getElapsedRealtimeNanos() / getAccuracy() / distanceTo()：单调时钟新鲜度与空间距离去重
 * - 官方 ViewConfiguration：统一读取系统硬件触控阈值（scaledTouchSlop / DoubleTapTimeout / LongPressTimeout）
 * - 纯函数化媒体权重计算与单调时钟软件去重/消抖，零轮询、线程安全
 */
object SystemArbitrationEngine {

    /**
     * 悬浮窗胶囊顶层状态机（按严格优先级排序）
     */
    enum class CapsuleDisplayState(val priority: Int) {
        IDLE_EMPTY(0),
        IDLE_WEATHER(10),
        ACTIVE_MEDIA(20),
        TRANSIENT_MESSAGE(30),
        SYSTEM_INTERRUPT(40),
        ACTIVE_NAV(50),
        ACTIVE_CALL(60);

        fun canPreempt(current: CapsuleDisplayState): Boolean = this.priority >= current.priority
    }

    /**
     * 媒体焦点权重计算输入（基于 Android MediaSession / AudioFocus / 前台应用信号）
     */
    data class MediaWeightInput(
        val stackIndex: Int,
        val totalActiveCount: Int,
        val durationMs: Long,
        val canSeek: Boolean,
        val hasTitle: Boolean,
        val isSoundingAudioStream: Boolean,
        val isRecentMediaBroadcast: Boolean,
        val isMovieVideoWithStream: Boolean,
        val isAudioFocusOwner: Boolean,
        val isForegroundMatch: Boolean,
        val isMusicWhileNonVideoForeground: Boolean
    )

    // 显式命名浮点权重表，替代散落魔法数
    private const val WEIGHT_STACK_STEP = 35f
    private const val WEIGHT_TOP_OF_STACK = 25f
    private const val WEIGHT_HAS_DURATION = 35f
    private const val WEIGHT_CAN_SEEK = 20f
    private const val WEIGHT_HAS_TITLE = 25f
    private const val WEIGHT_SOUNDING_STREAM = 80f
    private const val WEIGHT_RECENT_BROADCAST = 60f
    private const val WEIGHT_MOVIE_STREAM = 30f
    private const val WEIGHT_AUDIO_FOCUS_OWNER = 95f
    private const val WEIGHT_FOREGROUND_MATCH = 120f

    fun scoreMediaController(input: MediaWeightInput): Float {
        var score = (input.totalActiveCount - input.stackIndex).coerceAtLeast(0) * WEIGHT_STACK_STEP
        if (input.stackIndex == 0) score += WEIGHT_TOP_OF_STACK
        if (input.durationMs > 0L) score += WEIGHT_HAS_DURATION
        if (input.canSeek) score += WEIGHT_CAN_SEEK
        if (input.hasTitle) score += WEIGHT_HAS_TITLE
        if (input.isSoundingAudioStream) score += WEIGHT_SOUNDING_STREAM
        if (input.isRecentMediaBroadcast) score += WEIGHT_RECENT_BROADCAST
        if (input.isMovieVideoWithStream) score += WEIGHT_MOVIE_STREAM
        if (input.isAudioFocusOwner) score += WEIGHT_AUDIO_FOCUS_OWNER
        if (input.isForegroundMatch || input.isMusicWhileNonVideoForeground) score += WEIGHT_FOREGROUND_MATCH
        return score
    }

    /**
     * 线程安全单调时钟软件去重器（免疫系统壁钟/时区跳变）
     */
    class SoftwareDeduplicator(private val maxEntries: Int = 128) {
        private val lastElapsedByKey = ConcurrentHashMap<String, Long>()

        fun shouldDrop(key: String, minGapMs: Long): Boolean {
            val now = SystemClock.elapsedRealtime()
            val prev = lastElapsedByKey[key]
            if (prev != null && (now - prev) in 0L until minGapMs) {
                return true
            }
            if (lastElapsedByKey.size > maxEntries) {
                lastElapsedByKey.clear()
            }
            lastElapsedByKey[key] = now
            return false
        }

        fun clear() = lastElapsedByKey.clear()
    }

    /**
     * 轻量主线程尾沿软件消抖器（按 key 自动取消未落地的旧任务）
     */
    class SoftwareDebouncer(private val handler: Handler = Handler(Looper.getMainLooper())) {
        private val pending = ConcurrentHashMap<String, Runnable>()

        fun schedule(key: String, delayMs: Long, action: () -> Unit) {
            pending.remove(key)?.let { handler.removeCallbacks(it) }
            val task = Runnable {
                pending.remove(key)
                action()
            }
            pending[key] = task
            handler.postDelayed(task, delayMs.coerceAtLeast(0L))
        }

        fun cancel(key: String) {
            pending.remove(key)?.let { handler.removeCallbacks(it) }
        }

        fun cancelAll() {
            pending.values.forEach { handler.removeCallbacks(it) }
            pending.clear()
        }
    }

    /**
     * 系统/HAL 级硬件触控与 GNSS 消抖参数档案
     */
    data class HardwareTouchProfile(
        val scaledTouchSlopPx: Int,
        val doubleTapTimeoutMs: Int,
        val longPressTimeoutMs: Int
    )

    fun readHardwareTouchProfile(context: Context): HardwareTouchProfile {
        val vc = ViewConfiguration.get(context)
        return HardwareTouchProfile(
            scaledTouchSlopPx = vc.scaledTouchSlop,
            doubleTapTimeoutMs = ViewConfiguration.getDoubleTapTimeout(),
            longPressTimeoutMs = ViewConfiguration.getLongPressTimeout()
        )
    }

    /**
     * 构造官方 Android 12+ (API 31+) LocationRequest，将最小位移（空间去重）与最小间隔（时间消抖）下沉至 GNSS/Fused HAL 层。
     */
    fun buildBalancedSingleShotLocationRequest(
        durationMs: Long = 6000L,
        minDistanceMeters: Float = 50f
    ): LocationRequest {
        return LocationRequest.Builder(0L)
            .setQuality(LocationRequest.QUALITY_BALANCED_POWER_ACCURACY)
            .setDurationMillis(durationMs.coerceIn(2000L, 15_000L))
            .setMaxUpdates(1)
            .setMinUpdateIntervalMillis(1000L)
            .setMinUpdateDistanceMeters(minDistanceMeters.coerceAtLeast(0f))
            .build()
    }

    /**
     * 基于单调时钟 Location.getElapsedRealtimeNanos() 评估 GNSS/网络定位点的新鲜度与精度，
     * 防止系统壁钟校时导致的误判，并支持空间距离去重（distanceTo）。
     */
    fun isLocationFreshAndAccurate(
        location: Location?,
        maxAgeMs: Long = 6 * 3600_000L,
        maxAccuracyMeters: Float = 5000f
    ): Boolean {
        if (location == null) return false
        val ageMs = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000L
        if (ageMs < 0L || ageMs > maxAgeMs) return false
        if (location.hasAccuracy() && location.accuracy > maxAccuracyMeters) return false
        return true
    }

    fun hasMovedBeyondThreshold(prev: Location?, next: Location?, minMeters: Float = 500f): Boolean {
        if (prev == null || next == null) return true
        return prev.distanceTo(next) >= minMeters
    }
}
