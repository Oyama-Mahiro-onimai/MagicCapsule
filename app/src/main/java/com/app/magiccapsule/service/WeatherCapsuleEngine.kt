package com.app.magiccapsule.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.app.magiccapsule.R
import com.app.magiccapsule.crash.AppLogger
import com.app.magiccapsule.data.CapsulePrefs
import com.app.magiccapsule.model.CapsuleConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * 空闲常驻天气胶囊引擎（低功耗、零硬编码 Key、支持分钟级降水）：
 * 1. 自动经纬度定位：复用系统低功耗 FUSED/NETWORK 定位，不开高耗电 GPS 芯片、零后台定位权限
 * 2. 双数据源：
 *    - 默认开箱即用：Open-Meteo（免 Key、GPL-3.0 友好，提供实时气温 + 15 分钟级降水预报 minutely_15）
 *    - 进阶自定义槽：用户可选填入个人彩云天气 Token，自动解锁国内 1 分钟级雷达降水预测
 * 3. 优雅避让：默认关闭；仅在屏幕空闲（无音乐/导航/消息/系统状态）且非横屏避让态时展示，不抢焦点、零耗电息屏休眠
 */
object WeatherCapsuleEngine {

    enum class WeatherKind {
        SUNNY, CLOUDY, RAIN, STORM, SNOW, FOG
    }

    data class WeatherAlertItem(
        val title: String,
        val shortTitle: String,
        val severity: Int, // 1=蓝 2=黄 3=橙 4=红
        val description: String = ""
    )

    data class DailyWeatherItem(
        val dateIso: String,
        val shortDateLabel: String,
        val dayOffset: Int, // -7..-1 为前7天历史，0 为今天，+1..+7 为后7天预报
        val conditionLabel: String,
        val kind: WeatherKind,
        val tempMinC: Int,
        val tempMaxC: Int,
        val precipMm: Double,
        val precipProbPct: Int,
        val windMaxKmh: Int
    )

    data class WeatherSnapshot(
        val tempC: Int = 0,
        val apparentTempC: Int = 0,
        val humidityPct: Int = 0,
        val windKmh: Int = 0,
        val conditionLabel: String = "",
        val rainForecast: String = "",
        val alertTitle: String = "",
        val alerts: List<WeatherAlertItem> = emptyList(),
        val dailyTimeline: List<DailyWeatherItem> = emptyList(),
        val hasRainAlert: Boolean = false,
        val kind: WeatherKind = WeatherKind.CLOUDY,
        val sourceLabel: String = "",
        val latLonLabel: String = "",
        val updatedAt: String = "",
        val valid: Boolean = false,
        val errorMsg: String = ""
    )

    private val timeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker get() = SoCThreadPools.lrcNetworkExecutor
    private val fetching = AtomicBoolean(false)

    private val _snapshot = MutableStateFlow(WeatherSnapshot())
    val snapshot: StateFlow<WeatherSnapshot> = _snapshot.asStateFlow()

    private val _alertHistory = MutableStateFlow<List<String>>(emptyList())
    val alertHistory: StateFlow<List<String>> = _alertHistory.asStateFlow()

    private const val ALERT_PREFS_NAME = "mc_weather_alert_state"
    private const val KEY_ALERT_HISTORY = "alert_history_lines"
    private const val MAX_ALERT_HISTORY = 30
    @Volatile private var historyLoaded: Boolean = false
    @Volatile private var lastFetchElapsedMs: Long = 0L
    @Volatile private var lastResolvedLat: Double? = null
    @Volatile private var lastResolvedLon: Double? = null
    @Volatile private var prevHadRainState: Boolean = false
    private var periodicRunnable: Runnable? = null
    private var alertRepeatRunnable: Runnable? = null
    private val pendingCarouselRunnables = mutableListOf<Runnable>()

    fun ensureHistoryLoaded(context: Context) {
        if (historyLoaded) return
        historyLoaded = true
        runCatching {
            val sp = context.applicationContext.getSharedPreferences(ALERT_PREFS_NAME, Context.MODE_PRIVATE)
            val raw = sp.getString(KEY_ALERT_HISTORY, "").orEmpty()
            if (raw.isNotBlank()) {
                _alertHistory.value = raw.split("\n").filter { it.isNotBlank() }.take(MAX_ALERT_HISTORY)
            }
        }
    }

    private fun appendAlertHistory(context: Context, entry: String) {
        ensureHistoryLoaded(context)
        val stamp = runCatching { LocalTime.now().format(timeFmt) }.getOrDefault("--:--")
        val line = "$stamp · $entry"
        val next = (listOf(line) + _alertHistory.value).take(MAX_ALERT_HISTORY)
        _alertHistory.value = next
        runCatching {
            val sp = context.applicationContext.getSharedPreferences(ALERT_PREFS_NAME, Context.MODE_PRIVATE)
            sp.edit().putString(KEY_ALERT_HISTORY, next.joinToString("\n")).apply()
        }
    }

    fun clearAlertHistory(context: Context) {
        _alertHistory.value = emptyList()
        runCatching {
            val sp = context.applicationContext.getSharedPreferences(ALERT_PREFS_NAME, Context.MODE_PRIVATE)
            sp.edit().remove(KEY_ALERT_HISTORY).apply()
        }
    }

    /**
     * 模拟两条预警轮播测试（用于无实时预警时验证单条时长与多预警切换间隔效果）
     */
    fun previewDemoMultiAlertCarousel(context: Context, config: CapsuleConfig): Boolean {
        val appCtx = context.applicationContext
        val nativeActive = com.app.magiccapsule.capsule.NativeCapsuleAdapter.isNativeCapsuleActive(appCtx, config)
        if (!nativeActive && !UniversalBannerHost.canDrawOverlay(appCtx)) return false
        val demoAlerts = listOf(
            WeatherAlertItem("大风蓝色预警（模拟测试）", "大风蓝色预警", 1, "模拟第 1 条持续预警，验证单条时长与切换间隔"),
            WeatherAlertItem("寒潮黄色预警（模拟测试）", "寒潮黄色预警", 2, "模拟第 2 条持续预警，播完后自动恢复原胶囊")
        )
        val snap = _snapshot.value.let { if (it.valid) it else WeatherSnapshot(tempC = 12, conditionLabel = "多云", valid = true) }
        dispatchAlertsCarousel(appCtx, config, snap, demoAlerts)
        return true
    }

    private fun cancelPendingAlertCarousel() {
        mainHandler.post {
            pendingCarouselRunnables.forEach { mainHandler.removeCallbacks(it) }
            pendingCarouselRunnables.clear()
        }
    }

    /**
     * 立即在悬浮窗胶囊按用户设定的「单条时长」与「多预警间隔」轮播当前生效预警（供软件内一键预览或定时触发）。
     */
    fun playActiveAlertsCarouselNow(context: Context, config: CapsuleConfig): Boolean {
        val appCtx = context.applicationContext
        val snap = _snapshot.value
        val activeAlerts = snap.alerts
        val nativeActive = com.app.magiccapsule.capsule.NativeCapsuleAdapter.isNativeCapsuleActive(appCtx, config)
        if (activeAlerts.isEmpty() || (!nativeActive && !UniversalBannerHost.canDrawOverlay(appCtx))) return false
        if (CapsuleNavigationEngine.isRunning()) return false
        dispatchAlertsCarousel(appCtx, config, snap, activeAlerts)
        return true
    }

    private fun dispatchAlertsCarousel(
        appCtx: Context,
        cfg: CapsuleConfig,
        snap: WeatherSnapshot,
        alerts: List<WeatherAlertItem>
    ) {
        val singleMs = cfg.weatherAlertSingleDurationSec.coerceIn(3, 12) * 1000L
        val gapMs = cfg.weatherAlertMultiGapSec.coerceIn(0, 10) * 1000L
        val stepMs = singleMs + gapMs
        val total = alerts.size
        val iconBmp = renderWeatherIconBitmap(appCtx, snap.kind, hasRainAlert = true)
        mainHandler.post {
            pendingCarouselRunnables.forEach { mainHandler.removeCallbacks(it) }
            pendingCarouselRunnables.clear()
            alerts.forEachIndexed { index, item ->
                val runnable = Runnable {
                    if (CapsuleNavigationEngine.isRunning()) return@Runnable
                    val prefix = if (total > 1) "预警(${index + 1}/$total)" else if (item.severity >= 3) "紧急预警" else "气象预警"
                    val title = "$prefix ◈ ${item.shortTitle}"
                    val detail = item.description.ifBlank { "${snap.conditionLabel} ${snap.tempC}°C ◈ ${item.title}" }
                    AppLogger.i("Weather", "中断轮播预警(${index + 1}/$total)：$title")
                    if (com.app.magiccapsule.capsule.NativeCapsuleAdapter.isNativeCapsuleActive(appCtx, cfg)) {
                        val alertPayload = ActiveMirroredPayload(
                            key = com.app.magiccapsule.capsule.NativeCapsuleAdapter.KEY_WEATHER_ALERT,
                            packageName = appCtx.packageName,
                            appName = "气象预警",
                            title = title,
                            text = detail,
                            iconBitmap = iconBmp,
                            contentIntent = null,
                            actions = emptyList(),
                            livePillText = "$prefix·${item.shortTitle}"
                        )
                        com.app.magiccapsule.capsule.CapsulePublisher.markSysEventPreemptWindow(singleMs)
                        com.app.magiccapsule.capsule.CapsulePublisher.publishMirrored(
                            context = appCtx,
                            baseConfig = cfg,
                            payload = alertPayload,
                            isPinned = false,
                            forceImmediate = true,
                            holdDurationOverrideMs = singleMs
                        )
                    } else if (com.app.magiccapsule.capsule.NativeCapsuleAdapter.shouldAllowUniversalOverlay(appCtx, cfg, isMedia = false) &&
                        UniversalBannerHost.canDrawOverlay(appCtx)
                    ) {
                        UniversalBannerHost.showInterruptBanner(
                            context = appCtx,
                            appName = "气象预警",
                            title = title,
                            text = detail,
                            iconBitmap = iconBmp,
                            config = cfg,
                            holdDurationMs = singleMs,
                            collapsibleToPill = false
                        )
                    }
                }
                pendingCarouselRunnables.add(runnable)
                mainHandler.postDelayed(runnable, index * stepMs)
            }
        }
    }

    private fun syncAlertRepeatLoop(appCtx: Context, config: CapsuleConfig) {
        alertRepeatRunnable?.let { mainHandler.removeCallbacks(it) }
        alertRepeatRunnable = null
        if (!config.enableIdleWeatherCapsule || !config.weatherRainInterruptAlert) return
        val repeatMs = config.weatherAlertRepeatIntervalMin.coerceIn(15, 360) * 60_000L
        val task = object : Runnable {
            override fun run() {
                val cfgNow = CapsulePrefs(appCtx).load()
                if (!cfgNow.enableIdleWeatherCapsule || !cfgNow.weatherRainInterruptAlert) return
                val isScreenOn = runCatching {
                    appCtx.getSystemService(PowerManager::class.java)?.isInteractive == true
                }.getOrDefault(false)
                val snapNow = _snapshot.value
                if (isScreenOn && snapNow.valid && snapNow.alerts.isNotEmpty() && !CapsuleNavigationEngine.isRunning()) {
                    dispatchAlertsCarousel(appCtx, cfgNow, snapNow, snapNow.alerts)
                }
                val nextRepeatMs = cfgNow.weatherAlertRepeatIntervalMin.coerceIn(15, 360) * 60_000L
                mainHandler.postDelayed(this, nextRepeatMs)
            }
        }
        alertRepeatRunnable = task
        mainHandler.postDelayed(task, repeatMs)
    }

    fun sync(context: Context, config: CapsuleConfig) {
        val appCtx = context.applicationContext
        ensureHistoryLoaded(appCtx)
        periodicRunnable?.let { mainHandler.removeCallbacks(it) }
        periodicRunnable = null
        alertRepeatRunnable?.let { mainHandler.removeCallbacks(it) }
        alertRepeatRunnable = null
        if (!config.enableIdleWeatherCapsule) {
            cancelPendingAlertCarousel()
            UniversalBannerHost.dismissIfKey("idle_weather_capsule")
            if (NotificationIconStore.currentActivePayload?.key == com.app.magiccapsule.capsule.NativeCapsuleAdapter.KEY_WEATHER_IDLE) {
                com.app.magiccapsule.capsule.CapsulePublisher.dismiss(appCtx, "已关闭空闲天气胶囊")
            }
            return
        }
        syncAlertRepeatLoop(appCtx, config)
        val intervalMs = config.weatherRefreshIntervalMin.coerceIn(15, 120) * 60_000L
        val now = SystemClock.elapsedRealtime()
        if (!_snapshot.value.valid || (now - lastFetchElapsedMs) >= intervalMs) {
            refreshNow(appCtx, force = false)
        } else {
            showIdleIfPossible(appCtx, config)
        }
        val task = object : Runnable {
            override fun run() {
                val cfgNow = CapsulePrefs(appCtx).load()
                if (!cfgNow.enableIdleWeatherCapsule) return
                val isScreenOn = runCatching {
                    appCtx.getSystemService(PowerManager::class.java)?.isInteractive == true
                }.getOrDefault(false)
                if (isScreenOn) {
                    refreshNow(appCtx, force = false)
                }
                val nextMs = cfgNow.weatherRefreshIntervalMin.coerceIn(15, 120) * 60_000L
                mainHandler.postDelayed(this, nextMs)
            }
        }
        periodicRunnable = task
        mainHandler.postDelayed(task, intervalMs)
    }

    fun refreshNow(context: Context, force: Boolean = true) {
        val appCtx = context.applicationContext
        if (!fetching.compareAndSet(false, true)) return
        worker.execute {
            try {
                val cfg = CapsulePrefs(appCtx).load()
                if (!force && !cfg.enableIdleWeatherCapsule) return@execute
                val coords = resolveCoordinates(appCtx, cfg)
                if (coords == null) {
                    _snapshot.value = _snapshot.value.copy(
                        errorMsg = "未获取到经纬度：请授予定位权限或填写手动经纬度"
                    )
                    AppLogger.w("Weather", "天气刷新跳过：无可用经纬度")
                    return@execute
                }
                val (lat, lon) = coords
                lastResolvedLat = lat
                lastResolvedLon = lon
                val token = cfg.weatherCaiyunToken.trim()
                val fetched = if (token.isNotBlank()) {
                    fetchCaiyun(lat, lon, token) ?: fetchOpenMeteo(lat, lon)
                } else {
                    fetchOpenMeteo(lat, lon)
                }
                if (fetched != null) {
                    val hadRainBefore = prevHadRainState
                    prevHadRainState = fetched.hasRainAlert
                    lastFetchElapsedMs = SystemClock.elapsedRealtime()
                    _snapshot.value = fetched
                    AppLogger.i(
                        "Weather",
                        "天气已更新(${fetched.sourceLabel}) ${fetched.tempC}°C ${fetched.conditionLabel} rain=${fetched.rainForecast.ifBlank { "无" }} alert=${fetched.alertTitle.ifBlank { "无" }}"
                    )
                    if (cfg.enableIdleWeatherCapsule) {
                        val interrupted = maybeDispatchWeatherInterrupt(appCtx, cfg, fetched, hadRainBefore)
                        if (!interrupted) {
                            showIdleIfPossible(appCtx, cfg)
                        }
                    }
                } else {
                    _snapshot.value = _snapshot.value.copy(errorMsg = "网络请求超时，已保留上次缓存")
                }
            } catch (t: Throwable) {
                AppLogger.w("Weather", "天气刷新异常：${t.message}", t)
                _snapshot.value = _snapshot.value.copy(errorMsg = "刷新失败：${t.message ?: "网络异常"}")
            } finally {
                fetching.set(false)
            }
        }
    }

    /**
     * 当悬浮窗退回空闲态（无媒体/导航/通知/系统状态）时，零网络耗时原地恢复缓存的天气胶囊。
     */
    fun onOverlayBecameIdle(context: Context) {
        val appCtx = context.applicationContext
        val cfg = runCatching { CapsulePrefs(appCtx).load() }.getOrNull() ?: return
        if (!cfg.enableIdleWeatherCapsule) return
        if (_snapshot.value.valid) {
            showIdleIfPossible(appCtx, cfg)
        } else {
            refreshNow(appCtx, force = false)
        }
    }

    private fun resolveAlertSeverity(title: String): Int = when {
        title.contains("红色") -> 4
        title.contains("橙色") -> 3
        title.contains("黄色") -> 2
        title.contains("蓝色") -> 1
        title.isNotBlank() -> 1
        else -> 0
    }

    private fun shortenAlertForPill(title: String): String {
        val cleaned = title.replace(Regex("^.*发布"), "").trim()
        return if (cleaned.length > 8) cleaned.take(8) else cleaned
    }

    /**
     * 分级防打扰中断提醒：
     * 1. 长时效常规预警（蓝/黄，如大风/寒潮/霜冻等可持续 24~48 小时）：按预警标题持久化去重，
     *    仅在「首次发布」或「预警升级（如蓝→黄→橙→红）」时插播 1 次（同预警 12 小时内不再重复打断，平时静默挂在空闲天气胶囊）
     * 2. 高危应急预警（橙/红）：首次与升级必弹，持续期间最多每 3 小时提醒一次
     * 3. 短临降雨/降雪：采用边沿跃迁触发（仅从「无雨 -> 即将下雨/开始下雨」且距上次降雨提醒 >= 2 小时才插播，连绵阴雨不反复骚扰）
     */
    private fun maybeDispatchWeatherInterrupt(
        appCtx: Context,
        cfg: CapsuleConfig,
        snap: WeatherSnapshot,
        hadRainBefore: Boolean
    ): Boolean {
        if (!cfg.weatherRainInterruptAlert) return false
        val nativeActive = com.app.magiccapsule.capsule.NativeCapsuleAdapter.isNativeCapsuleActive(appCtx, cfg)
        if (!nativeActive && !UniversalBannerHost.canDrawOverlay(appCtx)) return false
        if (CapsuleNavigationEngine.isRunning()) return false

        val sp = appCtx.getSharedPreferences(ALERT_PREFS_NAME, Context.MODE_PRIVATE)
        val nowWall = System.currentTimeMillis()

        // 1) 多预警定时中断轮播（按用户设定的 weatherAlertRepeatIntervalMin 定时提醒，新发布/升级立即提醒）
        val activeAlerts = snap.alerts
        if (activeAlerts.isNotEmpty()) {
            val combinedSig = activeAlerts.joinToString("|") { it.title }
            val maxSev = activeAlerts.maxOf { it.severity }
            val prevSig = sp.getString("last_alert_title", "").orEmpty()
            val prevSev = sp.getInt("last_alert_sev", 0)
            val prevAt = sp.getLong("last_alert_at_ms", 0L)
            val userRepeatMs = cfg.weatherAlertRepeatIntervalMin.coerceIn(15, 360) * 60_000L
            val isNewOrUpgraded = combinedSig != prevSig || maxSev > prevSev
            val repeatDue = (nowWall - prevAt) >= userRepeatMs
            if (isNewOrUpgraded || repeatDue) {
                sp.edit()
                    .putString("last_alert_title", combinedSig)
                    .putInt("last_alert_sev", maxSev)
                    .putLong("last_alert_at_ms", nowWall)
                    .apply()
                activeAlerts.forEach { a ->
                    val badge = when (a.severity) { 4 -> "[红警]"; 3 -> "[橙警]"; 2 -> "[黄警]"; else -> "[蓝警]" }
                    appendAlertHistory(appCtx, "$badge ${a.title} (${snap.sourceLabel})")
                }
                dispatchAlertsCarousel(appCtx, cfg, snap, activeAlerts)
                return true
            }
        }

        // 2) 短临突发降雨/降雪判定（仅从无雨转有雨的边沿跃迁触发 + 2 小时冷却）
        val hasImminentRain = snap.hasRainAlert && snap.rainForecast.isNotBlank()
        if (hasImminentRain && !hadRainBefore) {
            val prevRainAt = sp.getLong("last_rain_interrupt_at_ms", 0L)
            if ((nowWall - prevRainAt) >= 2 * 3600_000L) {
                sp.edit().putLong("last_rain_interrupt_at_ms", nowWall).apply()
                val interruptTitle = "降雨提醒 ◈ ${snap.rainForecast} (${snap.tempC}°C)"
                val interruptDetail = "${snap.conditionLabel} ${snap.tempC}°C ◈ ${snap.rainForecast}"
                val iconBmp = renderWeatherIconBitmap(appCtx, snap.kind, hasRainAlert = true)
                appendAlertHistory(appCtx, "[降雨提醒] ${snap.rainForecast} (${snap.tempC}°C · ${snap.sourceLabel})")
                AppLogger.i("Weather", "触发短临降雨中断提醒：$interruptTitle")
                if (com.app.magiccapsule.capsule.NativeCapsuleAdapter.isNativeCapsuleActive(appCtx, cfg)) {
                    val rainPayload = ActiveMirroredPayload(
                        key = com.app.magiccapsule.capsule.NativeCapsuleAdapter.KEY_WEATHER_ALERT,
                        packageName = appCtx.packageName,
                        appName = "天气预警",
                        title = interruptTitle,
                        text = interruptDetail,
                        iconBitmap = iconBmp,
                        contentIntent = null,
                        actions = emptyList(),
                        livePillText = "${snap.tempC}°C·${snap.rainForecast}"
                    )
                    com.app.magiccapsule.capsule.CapsulePublisher.markSysEventPreemptWindow(6000L)
                    com.app.magiccapsule.capsule.CapsulePublisher.publishMirrored(
                        context = appCtx,
                        baseConfig = cfg,
                        payload = rainPayload,
                        isPinned = false,
                        forceImmediate = true,
                        holdDurationOverrideMs = 6000L
                    )
                    return true
                }
                if (com.app.magiccapsule.capsule.NativeCapsuleAdapter.shouldAllowUniversalOverlay(appCtx, cfg, isMedia = false) &&
                    UniversalBannerHost.canDrawOverlay(appCtx)
                ) {
                    return UniversalBannerHost.showInterruptBanner(
                        context = appCtx,
                        appName = "天气预警",
                        title = interruptTitle,
                        text = interruptDetail,
                        iconBitmap = iconBmp,
                        config = cfg,
                        holdDurationMs = 6000L,
                        collapsibleToPill = false
                    )
                }
                return false
            }
        }
        return false
    }

    fun restoreIdleWeatherIfNeeded(context: Context): Boolean {
        val appCtx = context.applicationContext
        val cfg = runCatching { CapsulePrefs(appCtx).load() }.getOrElse { CapsuleConfig() }
        if (!cfg.enableIdleWeatherCapsule) return false
        val snap = _snapshot.value
        if (!snap.valid) return false
        if (CapsuleNavigationEngine.isRunning() || CapsuleNotificationListener.isMediaOrRecorderActive()) return false
        if (cfg.weatherHideInLandscape && isLandscapeNow(appCtx)) return false
        showIdleIfPossible(appCtx, cfg)
        return com.app.magiccapsule.capsule.NativeCapsuleAdapter.isNativeCapsuleActive(appCtx, cfg)
    }

    private fun showIdleIfPossible(appCtx: Context, cfg: CapsuleConfig) {
        if (!cfg.enableIdleWeatherCapsule) return
        val snap = _snapshot.value
        if (!snap.valid) return
        val nativeActive = com.app.magiccapsule.capsule.NativeCapsuleAdapter.isNativeCapsuleActive(appCtx, cfg)
        if (!nativeActive && !UniversalBannerHost.canDrawOverlay(appCtx)) return
        if (CapsuleNavigationEngine.isRunning()) return
        if (CapsuleNotificationListener.isMediaOrRecorderActive() || UniversalBannerHost.isMediaBannerActive()) return
        if (cfg.weatherHideInLandscape && isLandscapeNow(appCtx)) {
            UniversalBannerHost.dismissIfKey("idle_weather_capsule")
            return
        }
        val pillTitle = when {
            snap.hasRainAlert && snap.rainForecast.isNotBlank() -> "${snap.tempC}°C ◈ ${snap.rainForecast}"
            snap.alertTitle.isNotBlank() -> "${snap.conditionLabel} ${snap.tempC}°C ◈ ${shortenAlertForPill(snap.alertTitle)}"
            else -> "${snap.conditionLabel} ${snap.tempC}°C"
        }
        val detail = buildString {
            append("${snap.conditionLabel} ${snap.tempC}°C")
            if (snap.rainForecast.isNotBlank()) append(" ◈ ${snap.rainForecast}")
            append(" (${snap.sourceLabel} ${snap.updatedAt})")
        }
        val iconBmp = renderWeatherIconBitmap(appCtx, snap.kind, snap.hasRainAlert)
        if (nativeActive) {
            UniversalBannerHost.dismissIfKey("idle_weather_capsule")
            val weatherPayload = ActiveMirroredPayload(
                key = com.app.magiccapsule.capsule.NativeCapsuleAdapter.KEY_WEATHER_IDLE,
                packageName = appCtx.packageName,
                appName = "天气实况",
                title = pillTitle,
                text = detail,
                iconBitmap = iconBmp,
                contentIntent = null,
                actions = emptyList(),
                livePillText = pillTitle
            )
            com.app.magiccapsule.capsule.CapsulePublisher.publishMirrored(
                context = appCtx,
                baseConfig = cfg,
                payload = weatherPayload,
                isPinned = true
            )
            return
        }
        if (com.app.magiccapsule.capsule.NativeCapsuleAdapter.shouldAllowUniversalOverlay(appCtx, cfg, isMedia = false) &&
            UniversalBannerHost.canDrawOverlay(appCtx)
        ) {
            UniversalBannerHost.showIdleWeatherPill(
                context = appCtx,
                title = pillTitle,
                detail = detail,
                iconBitmap = iconBmp,
                config = cfg
            )
        }
    }

    private fun isLandscapeNow(ctx: Context): Boolean {
        val wm = ctx.getSystemService(WindowManager::class.java)
        val b = wm?.currentWindowMetrics?.bounds
        return (b != null && b.width() > b.height()) ||
            ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    @SuppressLint("MissingPermission")
    private fun resolveCoordinates(ctx: Context, cfg: CapsuleConfig): Pair<Double, Double>? {
        if (cfg.weatherAutoLocation) {
            val hasFine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (hasFine || hasCoarse) {
                val lm = ctx.getSystemService(LocationManager::class.java)
                if (lm != null) {
                    val providers = buildList {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
                        add(LocationManager.NETWORK_PROVIDER)
                        add(LocationManager.PASSIVE_PROVIDER)
                    }
                    var best: Location? = null
                    for (p in providers) {
                        val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull()
                        if (loc != null && (best == null || loc.time > best.time)) {
                            best = loc
                        }
                    }
                    // 使用官方单调时钟 elapsedRealtimeNanos + 精度门控校验缓存新鲜度（免疫系统壁钟跳变）
                    if (SystemArbitrationEngine.isLocationFreshAndAccurate(best, maxAgeMs = 6 * 3600_000L, maxAccuracyMeters = 5000f)) {
                        return best!!.latitude to best.longitude
                    }
                    // 缓存过旧时通过官方 API 31+ LocationRequest.Builder 发起低功耗 HAL 级单次定位（含空间去重与时间消抖）
                    val activeProvider = when {
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false) ->
                            LocationManager.FUSED_PROVIDER
                        runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) ->
                            LocationManager.NETWORK_PROVIDER
                        else -> null
                    }
                    if (activeProvider != null) {
                        val latch = CountDownLatch(1)
                        val cs = android.os.CancellationSignal()
                        var singleLoc: Location? = null
                        runCatching {
                            val req = SystemArbitrationEngine.buildBalancedSingleShotLocationRequest(
                                durationMs = 6000L,
                                minDistanceMeters = 50f
                            )
                            // 绝不可传当前正在 await 的 worker 线程池（会引发单线程自锁超时），使用 mainExecutor 回调并带超时取消保护
                            lm.getCurrentLocation(activeProvider, req, cs, ctx.mainExecutor) { loc ->
                                singleLoc = loc
                                latch.countDown()
                            }
                            if (!latch.await(6, TimeUnit.SECONDS)) {
                                runCatching { cs.cancel() }
                            }
                        }
                        singleLoc?.let { return it.latitude to it.longitude }
                    }
                    if (best != null) return best.latitude to best.longitude
                }
            }
        }
        // 兜底：手动填写的经纬度 "lat,lon"
        val manual = cfg.weatherManualLatLon.trim()
        if (manual.isNotBlank()) {
            val parts = manual.split(",", "，", " ").map { it.trim() }.filter { it.isNotBlank() }
            if (parts.size >= 2) {
                val lat = parts[0].toDoubleOrNull()
                val lon = parts[1].toDoubleOrNull()
                if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                    return lat to lon
                }
            }
        }
        val prevLat = lastResolvedLat
        val prevLon = lastResolvedLon
        return if (prevLat != null && prevLon != null) prevLat to prevLon else null
    }

    private fun httpGetJson(urlStr: String): JSONObject? {
        var conn: HttpURLConnection? = null
        return runCatching {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "MagicCapsule/1.0")
            }
            if (conn!!.responseCode !in 200..299) return null
            val body = conn!!.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JSONObject(body)
        }.also {
            runCatching { conn?.disconnect() }
        }.getOrNull()
    }

    /**
     * 默认免 Key 源：Open-Meteo（实时气温 + 15 分钟级降水预报）
     */
    private fun parseOpenMeteoDailyTimeline(json: JSONObject): List<DailyWeatherItem> {
        val daily = json.optJSONObject("daily") ?: return emptyList()
        val times = daily.optJSONArray("time") ?: return emptyList()
        val codes = daily.optJSONArray("weather_code")
        val maxArr = daily.optJSONArray("temperature_2m_max")
        val minArr = daily.optJSONArray("temperature_2m_min")
        val precipArr = daily.optJSONArray("precipitation_sum")
        val probArr = daily.optJSONArray("precipitation_probability_max")
        val windArr = daily.optJSONArray("wind_speed_10m_max")
        val today = runCatching { LocalDate.now() }.getOrNull()
        val out = mutableListOf<DailyWeatherItem>()
        for (i in 0 until times.length()) {
            val dateStr = times.optString(i, "").trim()
            if (dateStr.isBlank()) continue
            val parsedDate = runCatching { LocalDate.parse(dateStr) }.getOrNull()
            val offset = if (parsedDate != null && today != null) {
                java.time.temporal.ChronoUnit.DAYS.between(today, parsedDate).toInt()
            } else {
                i - 7
            }
            if (offset !in -7..7) continue
            val wmo = codes?.optInt(i, 0) ?: 0
            val (condLabel, condKind) = mapWmoCode(wmo)
            val tMax = maxArr?.optDouble(i, Double.NaN) ?: Double.NaN
            val tMin = minArr?.optDouble(i, Double.NaN) ?: Double.NaN
            val precip = precipArr?.optDouble(i, 0.0) ?: 0.0
            val prob = probArr?.optInt(i, 0) ?: 0
            val wind = windArr?.optDouble(i, 0.0) ?: 0.0
            val weekCn = when (parsedDate?.dayOfWeek) {
                DayOfWeek.MONDAY -> "周一"
                DayOfWeek.TUESDAY -> "周二"
                DayOfWeek.WEDNESDAY -> "周三"
                DayOfWeek.THURSDAY -> "周四"
                DayOfWeek.FRIDAY -> "周五"
                DayOfWeek.SATURDAY -> "周六"
                DayOfWeek.SUNDAY -> "周日"
                else -> ""
            }
            val md = if (dateStr.length >= 10) "${dateStr.substring(5, 7)}/${dateStr.substring(8, 10)}" else dateStr
            val shortLabel = when (offset) {
                -1 -> "$md 昨天"
                0 -> "$md 今天"
                1 -> "$md 明天"
                else -> if (weekCn.isNotBlank()) "$md $weekCn" else md
            }
            out.add(
                DailyWeatherItem(
                    dateIso = dateStr,
                    shortDateLabel = shortLabel,
                    dayOffset = offset,
                    conditionLabel = condLabel,
                    kind = condKind,
                    tempMinC = if (tMin.isNaN()) 0 else tMin.roundToInt(),
                    tempMaxC = if (tMax.isNaN()) 0 else tMax.roundToInt(),
                    precipMm = if (precip.isNaN()) 0.0 else precip,
                    precipProbPct = prob.coerceIn(0, 100),
                    windMaxKmh = if (wind.isNaN()) 0 else wind.roundToInt()
                )
            )
        }
        return out
    }

    private fun fetchOpenMeteo(lat: Double, lon: Double): WeatherSnapshot? {
        val latStr = "%.4f".format(java.util.Locale.US, lat)
        val lonStr = "%.4f".format(java.util.Locale.US, lon)
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$latStr&longitude=$lonStr" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,precipitation,wind_speed_10m" +
            "&minutely_15=precipitation,weather_code&forecast_minutely_15=8" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,precipitation_probability_max,wind_speed_10m_max" +
            "&past_days=7&forecast_days=8&timezone=auto"
        val json = httpGetJson(url) ?: return null
        val cur = json.optJSONObject("current") ?: return null
        val tempC = cur.optDouble("temperature_2m", Double.NaN)
        if (tempC.isNaN()) return null
        val apparentC = cur.optDouble("apparent_temperature", tempC)
        val humidityPct = cur.optInt("relative_humidity_2m", 0).coerceIn(0, 100)
        val wmo = cur.optInt("weather_code", 0)
        val curPrecip = cur.optDouble("precipitation", 0.0)
        val windKmh = cur.optDouble("wind_speed_10m", 0.0)
        val (label, kind) = mapWmoCode(wmo)
        val dailyTimeline = parseOpenMeteoDailyTimeline(json)

        var rainForecast = ""
        var hasRainAlert = curPrecip >= 0.1 || kind == WeatherKind.RAIN || kind == WeatherKind.STORM || kind == WeatherKind.SNOW
        val m15 = json.optJSONObject("minutely_15")
        val precipArr = m15?.optJSONArray("precipitation")
        if (precipArr != null && precipArr.length() > 0) {
            var firstRainIdx = -1
            for (i in 0 until precipArr.length()) {
                if (precipArr.optDouble(i, 0.0) >= 0.1) {
                    firstRainIdx = i
                    break
                }
            }
            if (firstRainIdx == 0) {
                hasRainAlert = true
                rainForecast = if (kind == WeatherKind.SNOW) "正在降雪" else "正在降雨"
            } else if (firstRainIdx > 0) {
                hasRainAlert = true
                val mins = firstRainIdx * 15
                rainForecast = if (kind == WeatherKind.SNOW) "${mins}分后有雪" else "${mins}分后有雨"
            }
        }
        val alertsList = mutableListOf<WeatherAlertItem>()
        when (wmo) {
            95, 96, 99 -> alertsList.add(WeatherAlertItem("雷暴/冰雹橙色预警", "雷暴预警", 3, "检测到强对流雷暴天气，注意防雷避雨"))
            65, 67, 82 -> alertsList.add(WeatherAlertItem("强降雨黄色预警", "强降雨预警", 2, "当前存在较强降雨，外出注意安全"))
            75, 86 -> alertsList.add(WeatherAlertItem("强降雪黄色预警", "强降雪预警", 2, "当前存在较强降雪，注意道路结冰"))
        }
        if (windKmh >= 40.0) {
            val windSev = if (windKmh >= 62.0) 3 else 1
            val windTitle = if (windKmh >= 62.0) "大风橙色预警 (${windKmh.roundToInt()}km/h)" else "大风蓝色预警 (${windKmh.roundToInt()}km/h)"
            alertsList.add(WeatherAlertItem(windTitle, "大风预警", windSev, "当前风速约 ${windKmh.roundToInt()} km/h，注意防风"))
        }
        if (tempC <= 0.0) {
            alertsList.add(WeatherAlertItem("低温寒潮蓝色预警 (${tempC.roundToInt()}°C)", "低温寒潮", 1, "当前气温已降至冰点以下，注意保暖防冻"))
        } else if (tempC >= 37.0) {
            alertsList.add(WeatherAlertItem("高温橙色预警 (${tempC.roundToInt()}°C)", "高温预警", 3, "当前气温偏高，注意防暑降温"))
        }
        val primaryAlert = alertsList.firstOrNull()?.title.orEmpty()
        val stamp = runCatching { LocalTime.now().format(timeFmt) }.getOrDefault("--:--")
        return WeatherSnapshot(
            tempC = tempC.roundToInt(),
            apparentTempC = if (apparentC.isNaN()) tempC.roundToInt() else apparentC.roundToInt(),
            humidityPct = humidityPct,
            windKmh = if (windKmh.isNaN()) 0 else windKmh.roundToInt(),
            conditionLabel = label,
            rainForecast = rainForecast,
            alertTitle = primaryAlert,
            alerts = alertsList,
            dailyTimeline = dailyTimeline,
            hasRainAlert = hasRainAlert,
            kind = if (hasRainAlert && kind == WeatherKind.SUNNY) WeatherKind.RAIN else kind,
            sourceLabel = "Open-Meteo 15m",
            latLonLabel = "$latStr, $lonStr",
            updatedAt = stamp,
            valid = true
        )
    }

    /**
     * 进阶用户自定义 Token 源：彩云天气 v2.6（国内 1 分钟级雷达降水预测）
     */
    private fun fetchCaiyun(lat: Double, lon: Double, token: String): WeatherSnapshot? {
        // 彩云天气 v2.6 官方规范：中国大陆使用 GCJ-02 坐标系（海外自动透传 WGS-84），避免 1km 雷达网格 300~600m 偏移
        val (reqLat, reqLon) = CapsuleNavigationEngine.wgs84ToGcj02(lat, lon)
        val latStr = "%.4f".format(java.util.Locale.US, reqLat)
        val lonStr = "%.4f".format(java.util.Locale.US, reqLon)
        val url = "https://api.caiyunapp.com/v2.6/$token/$lonStr,$latStr/weather?dailysteps=1&hourlysteps=1&alert=true&unit=metric:v2"
        val json = httpGetJson(url) ?: return null
        if (json.optString("status") != "ok") return null
        val result = json.optJSONObject("result") ?: return null
        val realtime = result.optJSONObject("realtime") ?: return null
        val tempC = realtime.optDouble("temperature", Double.NaN)
        if (tempC.isNaN()) return null
        val skycon = realtime.optString("skycon", "CLOUDY")
        val (label, kind) = mapCaiyunSkycon(skycon)

        val minutely = result.optJSONObject("minutely")
        val desc = minutely?.optString("description", "")?.trim().orEmpty()
        val p2h = minutely?.optJSONArray("precipitation_2h")
        var hasRain = kind == WeatherKind.RAIN || kind == WeatherKind.STORM || kind == WeatherKind.SNOW
        var firstRainMin = -1
        if (p2h != null) {
            for (i in 0 until p2h.length()) {
                if (p2h.optDouble(i, 0.0) >= 0.06) {
                    firstRainMin = i
                    hasRain = true
                    break
                }
            }
        }
        val shortRain = when {
            firstRainMin == 0 -> if (desc.isNotBlank() && desc.length <= 12) desc else "正在降水"
            firstRainMin in 1..119 -> "${firstRainMin}分后有雨"
            else -> ""
        }
        val alertsList = mutableListOf<WeatherAlertItem>()
        val seenTitles = HashSet<String>()
        runCatching {
            val contentArr = result.optJSONObject("alert")?.optJSONArray("content")
            if (contentArr != null) {
                for (i in 0 until contentArr.length()) {
                    val obj = contentArr.optJSONObject(i) ?: continue
                    val t = obj.optString("title", "").trim()
                    if (t.isBlank() || !seenTitles.add(t)) continue
                    val d = obj.optString("description", "").trim()
                    alertsList.add(
                        WeatherAlertItem(
                            title = t,
                            shortTitle = shortenAlertForPill(t),
                            severity = resolveAlertSeverity(t),
                            description = d
                        )
                    )
                }
            }
        }
        val officialAlertTitle = alertsList.firstOrNull()?.title.orEmpty()
        val apparentC = realtime.optDouble("apparent_temperature", tempC)
        val humRatio = realtime.optDouble("humidity", 0.0)
        val humidityPct = if (humRatio <= 1.0) (humRatio * 100.0).roundToInt() else humRatio.roundToInt()
        val windSpd = realtime.optJSONObject("wind")?.optDouble("speed", 0.0) ?: 0.0
        val dailyTimeline = runCatching {
            val omDailyUrl = "https://api.open-meteo.com/v1/forecast" +
                "?latitude=${"%.4f".format(java.util.Locale.US, lat)}&longitude=${"%.4f".format(java.util.Locale.US, lon)}" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,precipitation_probability_max,wind_speed_10m_max" +
                "&past_days=7&forecast_days=8&timezone=auto"
            httpGetJson(omDailyUrl)?.let { parseOpenMeteoDailyTimeline(it) }.orEmpty()
        }.getOrDefault(emptyList())
        val stamp = runCatching { LocalTime.now().format(timeFmt) }.getOrDefault("--:--")
        return WeatherSnapshot(
            tempC = tempC.roundToInt(),
            apparentTempC = if (apparentC.isNaN()) tempC.roundToInt() else apparentC.roundToInt(),
            humidityPct = humidityPct.coerceIn(0, 100),
            windKmh = if (windSpd.isNaN()) 0 else windSpd.roundToInt(),
            conditionLabel = label,
            rainForecast = shortRain,
            alertTitle = officialAlertTitle,
            alerts = alertsList,
            dailyTimeline = dailyTimeline,
            hasRainAlert = hasRain && shortRain.isNotBlank(),
            kind = if (hasRain && kind == WeatherKind.SUNNY) WeatherKind.RAIN else kind,
            sourceLabel = "彩云分钟级",
            latLonLabel = "$latStr, $lonStr",
            updatedAt = stamp,
            valid = true
        )
    }

    private fun mapWmoCode(code: Int): Pair<String, WeatherKind> = when (code) {
        0 -> "晴" to WeatherKind.SUNNY
        1, 2 -> "多云" to WeatherKind.CLOUDY
        3 -> "阴" to WeatherKind.CLOUDY
        45, 48 -> "雾" to WeatherKind.FOG
        51, 53, 55, 56, 57 -> "毛毛雨" to WeatherKind.RAIN
        61, 80 -> "小雨" to WeatherKind.RAIN
        63, 81 -> "中雨" to WeatherKind.RAIN
        65, 66, 67, 82 -> "大雨" to WeatherKind.RAIN
        71, 73, 75, 77, 85, 86 -> "雪" to WeatherKind.SNOW
        95, 96, 99 -> "雷阵雨" to WeatherKind.STORM
        else -> "多云" to WeatherKind.CLOUDY
    }

    private fun mapCaiyunSkycon(skycon: String): Pair<String, WeatherKind> = when (skycon) {
        "CLEAR_DAY", "CLEAR_NIGHT" -> "晴" to WeatherKind.SUNNY
        "PARTLY_CLOUDY_DAY", "PARTLY_CLOUDY_NIGHT" -> "多云" to WeatherKind.CLOUDY
        "CLOUDY" -> "阴" to WeatherKind.CLOUDY
        "LIGHT_HAZE", "MODERATE_HAZE", "HEAVY_HAZE", "FOG", "DUST", "SAND" -> "雾霾" to WeatherKind.FOG
        "LIGHT_RAIN" -> "小雨" to WeatherKind.RAIN
        "MODERATE_RAIN" -> "中雨" to WeatherKind.RAIN
        "HEAVY_RAIN", "STORM_RAIN" -> "暴雨" to WeatherKind.STORM
        "LIGHT_SNOW", "MODERATE_SNOW", "HEAVY_SNOW", "STORM_SNOW" -> "雪" to WeatherKind.SNOW
        else -> "多云" to WeatherKind.CLOUDY
    }

    fun renderWeatherIconBitmap(context: Context, kind: WeatherKind, hasRainAlert: Boolean): Bitmap? {
        val (resId, bgHex) = when (kind) {
            WeatherKind.SUNNY -> R.drawable.ic_md_weather_sunny to "#FFF59E0B"
            WeatherKind.CLOUDY -> R.drawable.ic_md_weather_cloudy to "#FF64748B"
            WeatherKind.RAIN -> R.drawable.ic_md_weather_rain to (if (hasRainAlert) "#FF0284C7" else "#FF0EA5E9")
            WeatherKind.STORM -> R.drawable.ic_md_weather_storm to "#FF7C3AED"
            WeatherKind.SNOW -> R.drawable.ic_md_weather_snow to "#FF38BDF8"
            WeatherKind.FOG -> R.drawable.ic_md_weather_fog to "#FF94A3B8"
        }
        return runCatching {
            val d = context.getDrawable(resId)?.mutate() ?: return null
            val sizePx = (48 * context.resources.displayMetrics.density).toInt().coerceIn(64, 144)
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(bgHex)
                style = Paint.Style.FILL
            }
            canvas.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f, paint)
            val pad = (sizePx * 0.22f).toInt()
            d.setTint(Color.WHITE)
            d.setBounds(pad, pad, sizePx - pad, sizePx - pad)
            d.draw(canvas)
            bmp
        }.getOrNull()
    }
}
