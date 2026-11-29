package com.app.magiccapsule.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.app.magiccapsule.crash.AppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 网络环境感知 + TCP-443 延迟探针驱动的 LRC 词库动态路由状态机（v189）：
 * - 响应 SystemStatusMonitor 的网络状态变化事件（Wi-Fi / 5G / VPN / 断网）自动重新测速
 * - 使用非 Root 通用 TCP-443 握手测速（比 ICMP ping 穿透率更高、真实反映 HTTPS 建连 RTT）
 * - 自动在「离线短路」「国内直连优先」「VPN/海外极速优先」三种状态间切换，
 *   为胶囊引擎与横幅引擎动态下发最优词库优先级，彻底杜绝海外源超时拖慢切歌出词。
 */
object LrcNetworkRouteManager {

    private const val TAG = "NetRoute"
    private const val PROBE_TIMEOUT_MS = 1_100
    private const val PROBE_TTL_MS = 5 * 60_000L
    private const val PROBE_MIN_INTERVAL_MS = 4_000L

    const val SRC_KUGOU = "KuGou"
    const val SRC_NETEASE = "NetEase"
    const val SRC_QQMUSIC = "QQMusic"
    const val SRC_LRCAPI = "LrcApi"
    const val SRC_LRCLIB = "LRCLIB"

    private val SOURCE_HOSTS = mapOf(
        SRC_KUGOU to "lyrics.kugou.com",
        SRC_NETEASE to "music.163.com",
        SRC_QQMUSIC to "c.y.qq.com",
        SRC_LRCAPI to "api.lrc.cx",
        SRC_LRCLIB to "lrclib.net"
    )

    enum class NetworkProfile(val label: String) {
        OFFLINE("离线无网"),
        DOMESTIC_DIRECT("国内直连"),
        GLOBAL_OR_VPN("VPN / 海外低延迟"),
        CONSTRAINED("弱网/高延迟")
    }

    data class LrcRouteState(
        val profile: NetworkProfile = NetworkProfile.DOMESTIC_DIRECT,
        val transportLabel: String = "检测中",
        val isVpn: Boolean = false,
        val rttBySourceMs: Map<String, Int> = emptyMap(),
        val capsuleOrder: List<String> = listOf(SRC_KUGOU, SRC_NETEASE, SRC_QQMUSIC, SRC_LRCAPI, SRC_LRCLIB),
        val bannerOrder: List<String> = listOf(SRC_NETEASE, SRC_QQMUSIC, SRC_KUGOU, SRC_LRCAPI, SRC_LRCLIB),
        val lastProbeElapsedMs: Long = 0L
    )

    private val _state = MutableStateFlow(LrcRouteState())
    val state: StateFlow<LrcRouteState> = _state.asStateFlow()

    private val probing = AtomicBoolean(false)
    @Volatile private var lastNetworkSig: String = ""

    fun isOffline(): Boolean = _state.value.profile == NetworkProfile.OFFLINE

    /**
     * 由 SystemStatusMonitor 的 NetworkCallback 或启动初始化触发：
     * 检测到网络类型或 VPN 状态变化时立即更新状态机并异步并发 ping 各词库节点。
     */
    fun onNetworkChanged(context: Context, reason: String = "net_change", forceProbe: Boolean = false) {
        val appCtx = context.applicationContext
        val cm = appCtx.getSystemService(ConnectivityManager::class.java)
        val caps = runCatching { cm?.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        val hasInternet = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)

        if (!hasInternet) {
            lastNetworkSig = "OFFLINE"
            _state.value = _state.value.copy(
                profile = NetworkProfile.OFFLINE,
                transportLabel = "离线",
                isVpn = false
            )
            AppLogger.d(TAG, "LRC 路由状态机 -> 离线 ($reason)")
            return
        }

        val isVpn = caps!!.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val baseTransport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "蜂窝数据"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "以太网"
            else -> "已联网"
        }
        val label = if (isVpn) "$baseTransport·VPN" else baseTransport
        val sig = "$baseTransport|vpn=$isVpn"
        val now = SystemClock.elapsedRealtime()
        val cur = _state.value
        val stale = (now - cur.lastProbeElapsedMs) >= PROBE_TTL_MS
        val sigChanged = sig != lastNetworkSig
        if (!forceProbe && !sigChanged && !stale) return
        if (!forceProbe && (now - cur.lastProbeElapsedMs) < PROBE_MIN_INTERVAL_MS && !sigChanged) return

        lastNetworkSig = sig
        triggerAsyncProbe(label, isVpn, reason)
    }

    private fun applyUserSourceFilter(context: Context, order: List<String>): List<String> {
        val cfg = runCatching { com.app.magiccapsule.data.CapsulePrefs(context).load() }.getOrNull() ?: return order
        if (!cfg.customLrcSourceEnabled || cfg.selectedLrcSources.isEmpty()) return order
        val filtered = order.filter { it in cfg.selectedLrcSources }
        return if (filtered.isNotEmpty()) filtered else order
    }

    fun orderedSourcesForCapsule(context: Context): List<String> {
        ensureFreshProbeIfStale(context)
        return applyUserSourceFilter(context, _state.value.capsuleOrder)
    }

    fun orderedSourcesForBanner(context: Context): List<String> {
        ensureFreshProbeIfStale(context)
        return applyUserSourceFilter(context, _state.value.bannerOrder)
    }

    private fun ensureFreshProbeIfStale(context: Context) {
        val cur = _state.value
        val now = SystemClock.elapsedRealtime()
        if (cur.lastProbeElapsedMs == 0L || (now - cur.lastProbeElapsedMs) >= PROBE_TTL_MS) {
            onNetworkChanged(context, reason = "ttl_refresh", forceProbe = false)
        }
    }

    private fun triggerAsyncProbe(transportLabel: String, isVpn: Boolean, reason: String) {
        if (!probing.compareAndSet(false, true)) return
        SoCThreadPools.monitorIoExecutor.execute {
            try {
                val rtts = HashMap<String, Int>(SOURCE_HOSTS.size)
                val latch = CountDownLatch(SOURCE_HOSTS.size)
                SOURCE_HOSTS.forEach { (src, host) ->
                    Thread({
                        val rtt = tcpPingMs(host, 443, PROBE_TIMEOUT_MS)
                        synchronized(rtts) { rtts[src] = rtt }
                        latch.countDown()
                    }, "lrc-ping-$src").apply {
                        isDaemon = true
                        start()
                    }
                }
                latch.await((PROBE_TIMEOUT_MS + 300).toLong(), TimeUnit.MILLISECONDS)

                val snapshotRtts = synchronized(rtts) { HashMap(rtts) }
                val lrclibRtt = snapshotRtts[SRC_LRCLIB] ?: Int.MAX_VALUE
                val domesticBest = minOf(
                    snapshotRtts[SRC_KUGOU] ?: Int.MAX_VALUE,
                    snapshotRtts[SRC_NETEASE] ?: Int.MAX_VALUE,
                    snapshotRtts[SRC_QQMUSIC] ?: Int.MAX_VALUE
                )
                val allFailed = snapshotRtts.values.all { it >= 9999 }

                val profile = when {
                    allFailed -> NetworkProfile.CONSTRAINED
                    (isVpn && lrclibRtt < 650) || (lrclibRtt < 450 && lrclibRtt <= domesticBest + 80) ->
                        NetworkProfile.GLOBAL_OR_VPN
                    else -> NetworkProfile.DOMESTIC_DIRECT
                }

                // 按实测 RTT 升序排序（剔除超时源垫底），再按状态机为胶囊与横幅分配错峰优先级
                val rankedByRtt = SOURCE_HOSTS.keys.sortedWith(
                    compareBy<String> { snapshotRtts[it] ?: 9999 }
                        .thenBy { defaultDomesticRank(it) }
                )

                val capsuleOrder = when (profile) {
                    NetworkProfile.GLOBAL_OR_VPN -> {
                        // VPN / 海外低延迟：优先实测最快源，LRCLIB 与国内源按 RTT 竞争
                        rankedByRtt
                    }
                    NetworkProfile.DOMESTIC_DIRECT -> {
                        // 国内直连：优先 KuGou / NetEase / QQMusic 中实测最快者，LRCLIB 放末尾避免超时
                        val domestic = listOf(SRC_KUGOU, SRC_NETEASE, SRC_QQMUSIC, SRC_LRCAPI)
                            .sortedBy { snapshotRtts[it] ?: 9999 }
                        domestic + SRC_LRCLIB
                    }
                    else -> listOf(SRC_KUGOU, SRC_NETEASE, SRC_QQMUSIC, SRC_LRCAPI, SRC_LRCLIB)
                }

                val bannerOrder = when (profile) {
                    NetworkProfile.GLOBAL_OR_VPN -> {
                        // VPN / 海外低延迟且 LRCLIB 可达：横幅优先 LRCLIB，其次按 RTT 排序
                        if (lrclibRtt < 650) {
                            listOf(SRC_LRCLIB) + rankedByRtt.filter { it != SRC_LRCLIB }
                        } else {
                            rankedByRtt
                        }
                    }
                    NetworkProfile.DOMESTIC_DIRECT -> {
                        // 国内直连：横幅优先 NetEase / QQMusic 中最快者，与胶囊错峰，LRCLIB 垫底
                        val domestic = listOf(SRC_NETEASE, SRC_QQMUSIC, SRC_KUGOU, SRC_LRCAPI)
                            .sortedWith(compareBy<String> { snapshotRtts[it] ?: 9999 }.thenBy { defaultBannerRank(it) })
                        domestic + SRC_LRCLIB
                    }
                    else -> listOf(SRC_NETEASE, SRC_QQMUSIC, SRC_KUGOU, SRC_LRCAPI, SRC_LRCLIB)
                }

                _state.value = LrcRouteState(
                    profile = profile,
                    transportLabel = transportLabel,
                    isVpn = isVpn,
                    rttBySourceMs = snapshotRtts,
                    capsuleOrder = capsuleOrder,
                    bannerOrder = bannerOrder,
                    lastProbeElapsedMs = SystemClock.elapsedRealtime()
                )

                val rttSummary = snapshotRtts.entries.joinToString(" ") { (k, v) ->
                    "$k=${if (v >= 9999) "timeout" else "${v}ms"}"
                }
                AppLogger.i(
                    TAG,
                    "LRC 词库路由测速完成($reason) net=$transportLabel state=${profile.label} [$rttSummary] " +
                        "capsule=${capsuleOrder.take(3).joinToString(">")} banner=${bannerOrder.take(3).joinToString(">")}"
                )
            } catch (t: Throwable) {
                AppLogger.w(TAG, "LRC 网络路由测速异常：${t.message}")
            } finally {
                probing.set(false)
            }
        }
    }

    private fun tcpPingMs(host: String, port: Int, timeoutMs: Int): Int {
        val t0 = SystemClock.elapsedRealtime()
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), timeoutMs)
            }
            (SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1)
        } catch (_: Throwable) {
            9999
        }
    }

    private fun defaultDomesticRank(src: String): Int = when (src) {
        SRC_KUGOU -> 0
        SRC_NETEASE -> 1
        SRC_QQMUSIC -> 2
        SRC_LRCAPI -> 3
        else -> 4
    }

    private fun defaultBannerRank(src: String): Int = when (src) {
        SRC_NETEASE -> 0
        SRC_QQMUSIC -> 1
        SRC_KUGOU -> 2
        SRC_LRCAPI -> 3
        else -> 4
    }
}
