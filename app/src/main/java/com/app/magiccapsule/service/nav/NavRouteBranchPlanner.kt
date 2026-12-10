package com.app.magiccapsule.service.nav

import com.app.magiccapsule.crash.AppLogger
import com.app.magiccapsule.service.CapsuleNavigationEngine.NavRoute
import com.app.magiccapsule.service.CapsuleNavigationEngine.NavStep
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 多路线 / 分岔节点分支拉取与相通道路校验器：
 * 1. 审计主路线 Polyline 与 Step 端点连贯性，发现断链/跨空直连（疑似与实际道路不符）时，
 *    独立拉取断链起止点之间的相通道路子路线并无缝拼接修补；
 * 2. 提取路线关键分岔节点（主要转向路口或 30%/65% 中段节点），向道路法向两侧探测并吸附真实相通道路，
 *    单独拉取经由该相通道路的分岔支线；
 * 3. 基于采样几何重合度对主线、备选路线与分岔支线做去重与合理绕行率过滤，保留最多 maxRoutes 条真实可用路线。
 */
object NavRouteBranchPlanner {

    private const val EARTH_RADIUS_M = 6_371_000.0

    data class DiscontinuityGap(
        val polyIdxBefore: Int,
        val polyIdxAfter: Int,
        val startLat: Double,
        val startLon: Double,
        val endLat: Double,
        val endLon: Double,
        val gapMeters: Int
    )

    data class ForkAnchorNode(
        val indexLabel: Int,
        val lat: Double,
        val lon: Double,
        val roadBearingDeg: Float,
        val roadName: String
    )

    data class ConnectedRoadProbe(
        val wgsLat: Double,
        val wgsLon: Double,
        val roadName: String,
        val sideLabel: String
    )

    /**
     * 完整执行：主线相通道路连贯性校验修补 + 关键分岔节点分支拉取 + 几何去重。
     */
    fun expandWithForkBranchesAndVerify(
        provider: String,
        apiKey: String,
        mode: String,
        originWgsLat: Double,
        originWgsLon: Double,
        initialRoutes: List<NavRoute>,
        maxRoutes: Int,
        httpGet: (String) -> String?,
        fetchViaBranch: (viaWgsLat: Double, viaWgsLon: Double, destWgsLat: Double, destWgsLon: Double) -> NavRoute?,
        fetchConnectorSubRoute: (startWgsLat: Double, startWgsLon: Double, endWgsLat: Double, endWgsLon: Double) -> NavRoute?
    ): List<NavRoute> {
        if (initialRoutes.isEmpty()) return emptyList()

        val accepted = ArrayList<NavRoute>(maxRoutes)
        val primaryRaw = initialRoutes[0]

        // 1. 对主路线执行相通道路连贯性审计：若发现明显断链/直线跳变，独立拉取相通道路子段修补
        val verifiedPrimary = verifyAndRepairRouteContinuity(
            route = primaryRaw,
            mode = mode,
            fetchConnectorSubRoute = fetchConnectorSubRoute
        )
        accepted.add(verifiedPrimary)

        // 加入其余初始备选路线（去重）
        for (idx in 1 until initialRoutes.size) {
            if (accepted.size >= maxRoutes) break
            val repaired = verifyAndRepairRouteContinuity(initialRoutes[idx], mode, fetchConnectorSubRoute)
            if (!isRouteDuplicate(repaired, accepted)) {
                accepted.add(repaired)
            }
        }

        // 2. 必要时拉取分岔路线：当路线总长 >= 450m 且尚未达到缓存上限（或初始路线数 < 3）时，
        //    从主线不同关键节点单独拉取分支并检索相通道路
        val needMoreBranches = verifiedPrimary.totalDistanceMeters >= 450 && accepted.size < maxRoutes
        if (!needMoreBranches) return accepted

        val (destWgsLat, destWgsLon) = if (verifiedPrimary.usesGcj02) {
            NavRouteGeometry.gcj02ToWgs84(verifiedPrimary.destLat, verifiedPrimary.destLon)
        } else {
            verifiedPrimary.destLat to verifiedPrimary.destLon
        }

        val anchors = selectForkAnchorNodes(verifiedPrimary)
        if (anchors.isEmpty()) return accepted

        val baseOffsetM = when (mode) {
            "walking" -> (verifiedPrimary.totalDistanceMeters * 0.14).coerceIn(110.0, 260.0)
            "bicycling" -> (verifiedPrimary.totalDistanceMeters * 0.15).coerceIn(180.0, 420.0)
            else -> (verifiedPrimary.totalDistanceMeters * 0.14).coerceIn(260.0, 750.0)
        }

        // 控制单次规划的分岔探测请求上限，兼顾覆盖率与响应速度
        val maxBranchAttempts = if (accepted.size <= 1) 3 else 2
        var attempts = 0

        for ((aIdx, anchor) in anchors.withIndex()) {
            if (accepted.size >= maxRoutes || attempts >= maxBranchAttempts) break
            // 节点 1 优先探左侧相通道路，节点 2 优先探右侧相通道路；若首条未成再补另一侧
            val sides = if (aIdx % 2 == 0) listOf(-90.0 to "左侧", 90.0 to "右侧") else listOf(90.0 to "右侧", -90.0 to "左侧")
            for ((turnOffsetDeg, sideLabel) in sides) {
                if (accepted.size >= maxRoutes || attempts >= maxBranchAttempts) break
                attempts++

                val probeBearing = ((anchor.roadBearingDeg + turnOffsetDeg) % 360.0 + 360.0) % 360.0
                val (anchorWgsLat, anchorWgsLon) = if (verifiedPrimary.usesGcj02) {
                    NavRouteGeometry.gcj02ToWgs84(anchor.lat, anchor.lon)
                } else {
                    anchor.lat to anchor.lon
                }
                val (rawProbeLat, rawProbeLon) = offsetLatLonMeters(anchorWgsLat, anchorWgsLon, probeBearing, baseOffsetM)

                // 检索探测点附近真实相通道路（吸附真实道路名与坐标，避免落入无路区或与主线同路）
                val probe = snapToConnectedRoad(
                    provider = provider,
                    apiKey = apiKey,
                    mode = mode,
                    probeWgsLat = rawProbeLat,
                    probeWgsLon = rawProbeLon,
                    excludeRoadName = anchor.roadName,
                    sideLabel = sideLabel,
                    httpGet = httpGet
                )

                val branchRaw = runCatching {
                    fetchViaBranch(probe.wgsLat, probe.wgsLon, destWgsLat, destWgsLon)
                }.getOrNull() ?: continue

                // 过滤异常绕远分支（避免死胡同折返导致路程暴涨）
                val maxAllowedDist = (verifiedPrimary.totalDistanceMeters * 1.85).toInt() + 800
                if (branchRaw.totalDistanceMeters <= 0 || branchRaw.totalDistanceMeters > maxAllowedDist) {
                    continue
                }
                val branchVerified = verifyAndRepairRouteContinuity(branchRaw, mode, fetchConnectorSubRoute)
                if (isRouteDuplicate(branchVerified, accepted)) {
                    continue
                }

                val viaName = probe.roadName.ifBlank {
                    findDistinctBranchRoadName(branchVerified, verifiedPrimary)
                }
                val label = if (viaName.isNotBlank()) {
                    "分岔支线·经$viaName"
                } else {
                    "节点${anchor.indexLabel}分岔·${probe.sideLabel}相通道路"
                }
                accepted.add(branchVerified.copy(routeLabel = label))
                AppLogger.i(
                    "Capsule",
                    "已拉取分岔路线[$label]：总长 ${branchVerified.totalDistanceMeters}m（主线 ${verifiedPrimary.totalDistanceMeters}m）"
                )
                break // 该节点已找到一条有效不同分支，继续下一分岔节点
            }
        }

        return accepted
    }

    /**
     * 审计路线几何连贯性：检测 Polyline 相邻顶点间异常直线跳变（断链/无路直连），
     * 必要时单独拉取该两节点之间的相通道路子路线并无缝拼接。
     */
    fun verifyAndRepairRouteContinuity(
        route: NavRoute,
        mode: String,
        fetchConnectorSubRoute: (startWgsLat: Double, startWgsLon: Double, endWgsLat: Double, endWgsLon: Double) -> NavRoute?
    ): NavRoute {
        if (route.polyLats.size < 2 || route.steps.isEmpty()) return route
        val gapThresholdM = when (mode) {
            "walking" -> 320
            "bicycling" -> 500
            else -> 1200
        }
        val gaps = ArrayList<DiscontinuityGap>(2)
        for (i in 0 until route.polyLats.lastIndex) {
            val d = NavRouteGeometry.haversineMeters(
                route.polyLats[i], route.polyLons[i],
                route.polyLats[i + 1], route.polyLons[i + 1]
            )
            if (d > gapThresholdM) {
                gaps.add(
                    DiscontinuityGap(
                        polyIdxBefore = i,
                        polyIdxAfter = i + 1,
                        startLat = route.polyLats[i],
                        startLon = route.polyLons[i],
                        endLat = route.polyLats[i + 1],
                        endLon = route.polyLons[i + 1],
                        gapMeters = d
                    )
                )
                if (gaps.size >= 2) break
            }
        }
        if (gaps.isEmpty()) return route

        // 对发现的断链逐段拉取相通道路子段并拼接回 Polyline
        val newLats = ArrayList<Double>(route.polyLats.size + 64)
        val newLons = ArrayList<Double>(route.polyLons.size + 64)
        val indexShiftMap = IntArray(route.polyLats.size)
        var cursor = 0
        var repairedCount = 0

        for (gap in gaps) {
            while (cursor <= gap.polyIdxBefore) {
                indexShiftMap[cursor] = newLats.size
                newLats.add(route.polyLats[cursor])
                newLons.add(route.polyLons[cursor])
                cursor++
            }
            val (sWgsLat, sWgsLon) = if (route.usesGcj02) {
                NavRouteGeometry.gcj02ToWgs84(gap.startLat, gap.startLon)
            } else {
                gap.startLat to gap.startLon
            }
            val (eWgsLat, eWgsLon) = if (route.usesGcj02) {
                NavRouteGeometry.gcj02ToWgs84(gap.endLat, gap.endLon)
            } else {
                gap.endLat to gap.endLon
            }
            val sub = runCatching { fetchConnectorSubRoute(sWgsLat, sWgsLon, eWgsLat, eWgsLon) }.getOrNull()
            if (sub != null && sub.polyLats.size >= 3 && sub.totalDistanceMeters <= gap.gapMeters * 4) {
                // 跳过首尾避免与原节点重复，中间点转换为与主线一致的坐标系
                for (k in 1 until sub.polyLats.lastIndex) {
                    val (la, lo) = when {
                        route.usesGcj02 && !sub.usesGcj02 -> NavRouteGeometry.wgs84ToGcj02(sub.polyLats[k], sub.polyLons[k])
                        !route.usesGcj02 && sub.usesGcj02 -> NavRouteGeometry.gcj02ToWgs84(sub.polyLats[k], sub.polyLons[k])
                        else -> sub.polyLats[k] to sub.polyLons[k]
                    }
                    newLats.add(la)
                    newLons.add(lo)
                }
                repairedCount++
                AppLogger.i("Capsule", "相通道路审计：检测到 ${gap.gapMeters}m 断链跳变，已独立拉取 ${sub.polyLats.size} 点相通道路修补")
            }
        }
        while (cursor < route.polyLats.size) {
            indexShiftMap[cursor] = newLats.size
            newLats.add(route.polyLats[cursor])
            newLons.add(route.polyLons[cursor])
            cursor++
        }
        if (repairedCount == 0) return route

        val updatedSteps = route.steps.map { st ->
            val ns = indexShiftMap[st.polyStartIdx.coerceIn(0, indexShiftMap.lastIndex)]
            val ne = indexShiftMap[st.polyEndIdx.coerceIn(0, indexShiftMap.lastIndex)].coerceAtLeast(ns)
            st.copy(polyStartIdx = ns, polyEndIdx = ne)
        }
        val tag = if (route.routeLabel.contains("相通校验")) route.routeLabel else "${route.routeLabel}·相通校验"
        return route.copy(
            routeLabel = tag,
            steps = updatedSteps,
            polyLats = newLats.toDoubleArray(),
            polyLons = newLons.toDoubleArray()
        )
    }

    /**
     * 在主路线上挑选 2 个高价值分岔锚点（约 32% 与 64% 里程处的路口/弯道节点）。
     */
    fun selectForkAnchorNodes(route: NavRoute): List<ForkAnchorNode> {
        val totalM = route.totalDistanceMeters
        if (totalM < 450 || route.polyLats.size < 4) return emptyList()
        val targets = if (totalM >= 1600) listOf(0.32, 0.64) else listOf(0.45)
        val result = ArrayList<ForkAnchorNode>(targets.size)

        val cumDist = DoubleArray(route.polyLats.size)
        for (i in 1 until route.polyLats.size) {
            cumDist[i] = cumDist[i - 1] + NavRouteGeometry.haversineMeters(
                route.polyLats[i - 1], route.polyLons[i - 1],
                route.polyLats[i], route.polyLons[i]
            )
        }
        val polyTotal = cumDist.lastOrNull()?.takeIf { it > 100.0 } ?: return emptyList()

        for ((idx, frac) in targets.withIndex()) {
            val targetDist = polyTotal * frac
            var bestPoly = 1
            var bestDiff = Double.MAX_VALUE
            for (i in 1 until route.polyLats.lastIndex) {
                val diff = abs(cumDist[i] - targetDist)
                if (diff < bestDiff) {
                    bestDiff = diff
                    bestPoly = i
                }
            }
            val nextIdx = (bestPoly + 1).coerceAtMost(route.polyLats.lastIndex)
            val bearing = NavRouteGeometry.bearingDegrees(
                route.polyLats[bestPoly], route.polyLons[bestPoly],
                route.polyLats[nextIdx], route.polyLons[nextIdx]
            )
            val roadName = route.steps.firstOrNull { bestPoly in it.polyStartIdx..it.polyEndIdx }?.roadName.orEmpty()
            result.add(
                ForkAnchorNode(
                    indexLabel = idx + 1,
                    lat = route.polyLats[bestPoly],
                    lon = route.polyLons[bestPoly],
                    roadBearingDeg = bearing,
                    roadName = roadName
                )
            )
        }
        return result
    }

    /**
     * 检索探测点周边的真实相通道路并吸附坐标：
     * - OSRM: /nearest/v1/{profile}/{lon},{lat}?number=3
     * - 高德: /v3/geocode/regeo?extensions=all&radius=350 读取周边道路列表，优先选择与主线不同路名的相通道路
     * - 腾讯/百度: 保留法向探测点交由图商路网引擎自动吸附至最近可通行道路
     */
    private fun snapToConnectedRoad(
        provider: String,
        apiKey: String,
        mode: String,
        probeWgsLat: Double,
        probeWgsLon: Double,
        excludeRoadName: String,
        sideLabel: String,
        httpGet: (String) -> String?
    ): ConnectedRoadProbe {
        runCatching {
            when (provider) {
                "osrm" -> {
                    val profile = when (mode) {
                        "walking" -> "foot"
                        "bicycling" -> "bike"
                        else -> "driving"
                    }
                    val url = "https://router.project-osrm.org/nearest/v1/$profile/%.6f,%.6f?number=3"
                        .format(Locale.US, probeWgsLon, probeWgsLat)
                    val body = httpGet(url) ?: return@runCatching
                    val root = JSONObject(body)
                    if (root.optString("code") == "Ok") {
                        val wps = root.optJSONArray("waypoints")
                        if (wps != null && wps.length() > 0) {
                            var chosen = wps.getJSONObject(0)
                            for (i in 0 until wps.length()) {
                                val cand = wps.optJSONObject(i) ?: continue
                                val nm = cand.optString("name").trim()
                                if (nm.isNotBlank() && nm != excludeRoadName) {
                                    chosen = cand
                                    break
                                }
                            }
                            val loc = chosen.optJSONArray("location")
                            if (loc != null && loc.length() >= 2) {
                                val sLon = loc.optDouble(0, probeWgsLon)
                                val sLat = loc.optDouble(1, probeWgsLat)
                                val nm = chosen.optString("name").trim()
                                return ConnectedRoadProbe(sLat, sLon, nm, sideLabel)
                            }
                        }
                    }
                }
                "amap" -> {
                    if (apiKey.isBlank()) return@runCatching
                    val (gLat, gLon) = NavRouteGeometry.wgs84ToGcj02(probeWgsLat, probeWgsLon)
                    val locParam = "%.6f,%.6f".format(Locale.US, gLon, gLat)
                    val url = "https://restapi.amap.com/v3/geocode/regeo?key=$apiKey&location=$locParam&extensions=all&roadlevel=0&radius=350"
                    val body = httpGet(url) ?: return@runCatching
                    val root = JSONObject(body)
                    if (root.optString("status") == "1") {
                        val roads = root.optJSONObject("regeocode")?.optJSONArray("roads")
                        if (roads != null && roads.length() > 0) {
                            var chosen = roads.getJSONObject(0)
                            for (i in 0 until roads.length()) {
                                val r = roads.optJSONObject(i) ?: continue
                                val nm = r.optString("name").trim()
                                if (nm.isNotBlank() && nm != excludeRoadName) {
                                    chosen = r
                                    break
                                }
                            }
                            val parts = chosen.optString("location").split(',')
                            val rLon = parts.getOrNull(0)?.toDoubleOrNull()
                            val rLat = parts.getOrNull(1)?.toDoubleOrNull()
                            if (rLat != null && rLon != null) {
                                val (wLat, wLon) = NavRouteGeometry.gcj02ToWgs84(rLat, rLon)
                                return ConnectedRoadProbe(wLat, wLon, chosen.optString("name").trim(), sideLabel)
                            }
                        }
                    }
                }
            }
        }
        return ConnectedRoadProbe(probeWgsLat, probeWgsLon, "", sideLabel)
    }

    /**
     * 合并两段有序路线（例如步行/骑行不支持原生 waypoints 时，将 起点->相通节点 与 相通节点->终点 拼接成完整分支路线）。
     */
    fun stitchTwoLegs(leg1: NavRoute, leg2: NavRoute, label: String): NavRoute {
        val totalPoly = leg1.polyLats.size + leg2.polyLats.size
        val mergedLats = DoubleArray(totalPoly)
        val mergedLons = DoubleArray(totalPoly)
        System.arraycopy(leg1.polyLats, 0, mergedLats, 0, leg1.polyLats.size)
        System.arraycopy(leg1.polyLons, 0, mergedLons, 0, leg1.polyLons.size)
        System.arraycopy(leg2.polyLats, 0, mergedLats, leg1.polyLats.size, leg2.polyLats.size)
        System.arraycopy(leg2.polyLons, 0, mergedLons, leg1.polyLons.size, leg2.polyLons.size)

        val shift = leg1.polyLats.size
        val mergedSteps = ArrayList<NavStep>(leg1.steps.size + leg2.steps.size)
        // 去除第一段末尾的“到达”步骤，避免途经点误报到达
        for (i in leg1.steps.indices) {
            val st = leg1.steps[i]
            if (i == leg1.steps.lastIndex && st.action.name == "ARRIVE" && leg1.steps.size > 1) continue
            mergedSteps.add(st)
        }
        for (st in leg2.steps) {
            mergedSteps.add(
                st.copy(
                    polyStartIdx = (st.polyStartIdx + shift).coerceIn(0, (totalPoly - 1).coerceAtLeast(0)),
                    polyEndIdx = (st.polyEndIdx + shift).coerceIn(0, (totalPoly - 1).coerceAtLeast(0))
                )
            )
        }
        return leg2.copy(
            destinationName = leg2.destinationName.ifBlank { leg1.destinationName },
            totalDistanceMeters = leg1.totalDistanceMeters + leg2.totalDistanceMeters,
            totalDurationSec = leg1.totalDurationSec + leg2.totalDurationSec,
            steps = mergedSteps,
            routeLabel = label,
            polyLats = mergedLats,
            polyLons = mergedLons
        )
    }

    /**
     * 基于 12 点均匀采样判断候选路线是否与已有路线高度重合（避免重复缓存同一条路）。
     */
    fun isRouteDuplicate(candidate: NavRoute, existing: List<NavRoute>): Boolean {
        if (candidate.polyLats.size < 2) return true
        val samples = 12
        for (other in existing) {
            if (other.polyLats.size < 2) continue
            var matched = 0
            for (s in 1 until samples) {
                val idx = ((candidate.polyLats.lastIndex) * s / samples).coerceIn(0, candidate.polyLats.lastIndex)
                val la = candidate.polyLats[idx]
                val lo = candidate.polyLons[idx]
                var minD = Int.MAX_VALUE
                val step = maxOf(1, other.polyLats.size / 60)
                var j = 0
                while (j < other.polyLats.size) {
                    val d = NavRouteGeometry.haversineMeters(la, lo, other.polyLats[j], other.polyLons[j])
                    if (d < minD) minD = d
                    if (minD <= 45) break
                    j += step
                }
                if (minD <= 45) matched++
            }
            val overlap = matched.toDouble() / (samples - 1).toDouble()
            val distRatio = if (other.totalDistanceMeters > 0) {
                abs(candidate.totalDistanceMeters - other.totalDistanceMeters).toDouble() / other.totalDistanceMeters
            } else 0.0
            if (overlap >= 0.88 && distRatio < 0.10) return true
        }
        return false
    }

    private fun findDistinctBranchRoadName(branch: NavRoute, primary: NavRoute): String {
        val primaryRoads = primary.steps.mapNotNull { it.roadName.trim().takeIf { s -> s.isNotBlank() } }.toSet()
        return branch.steps
            .filter { it.roadName.isNotBlank() && it.roadName.trim() !in primaryRoads }
            .maxByOrNull { it.distanceMeters }
            ?.roadName
            ?.trim()
            .orEmpty()
    }

    /**
     * 球面正算：从 (lat, lon) 沿 bearingDeg 方向偏移 distanceMeters 米。
     */
    fun offsetLatLonMeters(lat: Double, lon: Double, bearingDeg: Double, distanceMeters: Double): Pair<Double, Double> {
        val dR = distanceMeters / EARTH_RADIUS_M
        val brng = Math.toRadians(bearingDeg)
        val lat1 = Math.toRadians(lat)
        val lon1 = Math.toRadians(lon)
        val lat2 = asin(sin(lat1) * cos(dR) + cos(lat1) * sin(dR) * cos(brng))
        val lon2 = lon1 + atan2(sin(brng) * sin(dR) * cos(lat1), cos(dR) - sin(lat1) * sin(lat2))
        return Math.toDegrees(lat2) to Math.toDegrees(lon2)
    }
}
