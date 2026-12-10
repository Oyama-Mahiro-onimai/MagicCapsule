package com.app.magiccapsule.service.nav

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 纯 Kotlin 导航路线几何与坐标计算模块（零 Android Context/View 依赖）：
 * - 完整坐标系校验与互转：WGS-84 <-> GCJ-02 <-> BD-09，支持经纬度输入校验与反序自动纠正
 * - Haversine 测距、点到折线段垂距与投影、沿路累计剩余里程
 * - 实时路线切线方向计算（基于当前所在路段的投影切线前瞻，杜绝弯道斜切与横向 GPS 抖动偏指）
 */
object NavRouteGeometry {

    const val CRS_GCJ02 = "GCJ02"
    const val CRS_WGS84 = "WGS84"
    const val CRS_BD09 = "BD09"

    private const val X_PI = PI * 3000.0 / 180.0

    data class ParsedCoordInput(
        val lat: Double,
        val lon: Double,
        val sourceCrs: String,
        val explicitCrs: Boolean,
        val wasSwapped: Boolean,
        val displaySummary: String
    ) {
        fun toTargetCrs(targetCrs: String): Pair<Double, Double> {
            val src = sourceCrs.uppercase()
            val dst = targetCrs.uppercase()
            if (src == dst) return lat to lon
            val (gcjLat, gcjLon) = when (src) {
                CRS_WGS84 -> wgs84ToGcj02(lat, lon)
                CRS_BD09 -> bd09ToGcj02(lat, lon)
                else -> lat to lon
            }
            return when (dst) {
                CRS_WGS84 -> gcj02ToWgs84(gcjLat, gcjLon)
                CRS_BD09 -> gcj02ToBd09(gcjLat, gcjLon)
                else -> gcjLat to gcjLon
            }
        }
    }

    fun isInsideChina(lat: Double, lon: Double): Boolean =
        lon in 72.004..137.8347 && lat in 0.8293..55.8271

    fun crsLabel(crs: String): String = when (crs.uppercase()) {
        CRS_WGS84 -> "WGS-84 (GPS)"
        CRS_BD09 -> "BD-09 (百度)"
        else -> "GCJ-02 (火星/高德/腾讯)"
    }

    /**
     * 解析并校验用户输入的经纬度字符串：
     * - 支持格式：`30.2741, 120.1551`、`120.1551,30.2741`、`wgs84:30.2741,120.1551`、`gcj02:...`、`bd09:...`
     * - 自动校验纬度 [-90, 90]、经度 [-180, 180]，自动识别并纠正「经度在前、纬度在后」的常见反序输入
     */
    fun parseCoordinateInput(raw: String, defaultCrs: String = CRS_GCJ02): ParsedCoordInput? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null

        var explicitCrs = false
        var crs = defaultCrs.uppercase().let {
            if (it == CRS_WGS84 || it == CRS_BD09 || it == CRS_GCJ02) it else CRS_GCJ02
        }
        var body = trimmed
        val prefixMatch = Regex("""^(wgs84|gcj02|bd09)\s*[:：]\s*(.+)$""", RegexOption.IGNORE_CASE).matchEntire(trimmed)
        if (prefixMatch != null) {
            crs = prefixMatch.groupValues[1].uppercase()
            explicitCrs = true
            body = prefixMatch.groupValues[2].trim()
        }

        val numMatch = Regex("""^([+-]?\d+(?:\.\d+)?)\s*[,，\s]\s*([+-]?\d+(?:\.\d+)?)$""").matchEntire(body)
            ?: return null
        val v1 = numMatch.groupValues[1].toDoubleOrNull() ?: return null
        val v2 = numMatch.groupValues[2].toDoubleOrNull() ?: return null

        var lat = v1
        var lon = v2
        var swapped = false
        // 自动识别「经度,纬度」反序：第一项超过 90°，或在中国区域内第一项像经度 (72..138) 而第二项像纬度 (0..56)
        val looksLikeLonLat = (abs(v1) > 90.0 && abs(v2) <= 90.0) ||
            (v1 in 72.0..138.0 && v2 in 0.5..56.0)
        if (looksLikeLonLat) {
            lat = v2
            lon = v1
            swapped = true
        }
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        if (abs(lat) < 0.0001 && abs(lon) < 0.0001) return null

        // 若坐标位于中国境外且未显式指定火星/百度坐标系，自动视为 WGS-84 防止无意义偏移
        if (!explicitCrs && !isInsideChina(lat, lon)) {
            crs = CRS_WGS84
        }
        val swapTag = if (swapped) " · 已自动纠正经纬度顺序" else ""
        val summary = "%.5f, %.5f [%s]%s".format(java.util.Locale.US, lat, lon, crsLabel(crs), swapTag)
        return ParsedCoordInput(
            lat = lat,
            lon = lon,
            sourceCrs = crs,
            explicitCrs = explicitCrs,
            wasSwapped = swapped,
            displaySummary = summary
        )
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLambda = Math.toRadians(lon2 - lon1)
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        return (((Math.toDegrees(atan2(y, x)) + 360.0) % 360.0)).toFloat()
    }

    fun compassCardinal(deg: Float): String {
        val dirs = arrayOf("北", "东北", "东", "东南", "南", "西南", "西", "西北")
        val idx = (((deg + 22.5f) % 360f) / 45f).toInt().coerceIn(0, 7)
        return dirs[idx]
    }

    fun wgs84ToGcj02(lat: Double, lon: Double): Pair<Double, Double> {
        if (!isInsideChina(lat, lon)) {
            return lat to lon
        }
        val a = 6378245.0
        val ee = 0.00669342162296594323
        var dLat = transformLat(lon - 105.0, lat - 35.0)
        var dLon = transformLon(lon - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1 - ee * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((a * (1 - ee)) / (magic * sqrtMagic) * PI)
        dLon = (dLon * 180.0) / (a / sqrtMagic * cos(radLat) * PI)
        return (lat + dLat) to (lon + dLon)
    }

    /**
     * GCJ-02 -> WGS-84 高精度迭代反解（误差 < 0.5 米）
     */
    fun gcj02ToWgs84(gcjLat: Double, gcjLon: Double): Pair<Double, Double> {
        if (!isInsideChina(gcjLat, gcjLon)) {
            return gcjLat to gcjLon
        }
        var wLat = gcjLat
        var wLon = gcjLon
        for (i in 0 until 4) {
            val (tLat, tLon) = wgs84ToGcj02(wLat, wLon)
            val dLat = tLat - gcjLat
            val dLon = tLon - gcjLon
            wLat -= dLat
            wLon -= dLon
            if (abs(dLat) < 1e-7 && abs(dLon) < 1e-7) break
        }
        return wLat to wLon
    }

    fun gcj02ToBd09(gcjLat: Double, gcjLon: Double): Pair<Double, Double> {
        val z = sqrt(gcjLon * gcjLon + gcjLat * gcjLat) + 0.00002 * sin(gcjLat * X_PI)
        val theta = atan2(gcjLat, gcjLon) + 0.000003 * cos(gcjLon * X_PI)
        return (z * sin(theta) + 0.006) to (z * cos(theta) + 0.0065)
    }

    fun bd09ToGcj02(bdLat: Double, bdLon: Double): Pair<Double, Double> {
        val x = bdLon - 0.0065
        val y = bdLat - 0.006
        val z = sqrt(x * x + y * y) - 0.00002 * sin(y * X_PI)
        val theta = atan2(y, x) - 0.000003 * cos(x * X_PI)
        return (z * sin(theta)) to (z * cos(theta))
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLon(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return (2.0 * r * atan2(sqrt(a), sqrt(1.0 - a))).toInt().coerceAtLeast(0)
    }

    fun pointToSegmentMeters(
        pLat: Double, pLon: Double,
        aLat: Double, aLon: Double,
        bLat: Double, bLon: Double
    ): Double {
        val cosLat = cos(Math.toRadians(pLat))
        val mPerDegLat = 111_320.0
        val mPerDegLon = 111_320.0 * cosLat
        val ax = (aLon - pLon) * mPerDegLon
        val ay = (aLat - pLat) * mPerDegLat
        val bx = (bLon - pLon) * mPerDegLon
        val by = (bLat - pLat) * mPerDegLat
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq > 1e-6) (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0) else 0.0
        val projX = ax + t * dx
        val projY = ay + t * dy
        return sqrt(projX * projX + projY * projY)
    }

    private fun projectOntoSegment(
        pLat: Double, pLon: Double,
        aLat: Double, aLon: Double,
        bLat: Double, bLon: Double
    ): Triple<Double, Double, Double> {
        val cosLat = cos(Math.toRadians(pLat))
        val mPerDegLat = 111_320.0
        val mPerDegLon = 111_320.0 * cosLat
        val ax = (aLon - pLon) * mPerDegLon
        val ay = (aLat - pLat) * mPerDegLat
        val bx = (bLon - pLon) * mPerDegLon
        val by = (bLat - pLat) * mPerDegLat
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq > 1e-6) (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0) else 0.0
        val projLat = aLat + t * (bLat - aLat)
        val projLon = aLon + t * (bLon - aLon)
        val projX = ax + t * dx
        val projY = ay + t * dy
        val distM = sqrt(projX * projX + projY * projY)
        return Triple(projLat, projLon, distM)
    }

    fun computeRoadRemainingToStepEnd(
        curLat: Double,
        curLon: Double,
        polyLats: DoubleArray,
        polyLons: DoubleArray,
        matchedPolyIdx: Int,
        stepPolyEndIdx: Int,
        stepEndLat: Double,
        stepEndLon: Double
    ): Int {
        val direct = haversineMeters(curLat, curLon, stepEndLat, stepEndLon)
        if (polyLats.size < 2 || matchedPolyIdx >= stepPolyEndIdx || stepPolyEndIdx > polyLats.lastIndex) {
            return direct
        }
        var accDist = haversineMeters(curLat, curLon, polyLats[matchedPolyIdx + 1], polyLons[matchedPolyIdx + 1])
        for (p in (matchedPolyIdx + 1) until stepPolyEndIdx) {
            accDist += haversineMeters(polyLats[p], polyLons[p], polyLats[p + 1], polyLons[p + 1])
        }
        return accDist.coerceAtLeast(direct)
    }

    /**
     * 计算当前实时路线切线方向：
     * - 在轨时（垂距 <= 22m）：严格从「当前位置在当前路段上的垂足投影点」沿 Polyline 向前取短距切线点（18~52m），
     *   彻底消除 GPS 横向 5~15m 漂移造成的侧向指偏，以及旧版 65~95m 跨弯道斜切导致的指向错误。
     * - 轻度偏移但尚未偏航（> 22m）：从当前位置指向前方路段引导点，平滑拉回正确车道方向。
     */
    fun computeLookaheadTargetBearing(
        curLat: Double,
        curLon: Double,
        polyLats: DoubleArray,
        polyLons: DoubleArray,
        matchedPolyIdx: Int,
        stepEndLat: Double,
        stepEndLon: Double,
        navMode: String,
        liveSpeedMps: Float
    ): Float {
        if (polyLats.size < 2 || matchedPolyIdx >= polyLats.lastIndex) {
            return bearingDegrees(curLat, curLon, stepEndLat, stepEndLon)
        }
        val idx0 = matchedPolyIdx.coerceIn(0, polyLats.lastIndex - 1)
        val (projLat, projLon, perpDistM) = projectOntoSegment(
            curLat, curLon,
            polyLats[idx0], polyLons[idx0],
            polyLats[idx0 + 1], polyLons[idx0 + 1]
        )
        val lookAheadDistM = when {
            navMode == "walking" -> 18
            navMode == "bicycling" -> 28
            liveSpeedMps >= 18f -> 52
            else -> 34
        }
        val originLat = if (perpDistM <= 22.0) projLat else curLat
        val originLon = if (perpDistM <= 22.0) projLon else curLon

        var lookIdx = idx0 + 1
        var walkedM = haversineMeters(originLat, originLon, polyLats[lookIdx], polyLons[lookIdx])
        while (lookIdx < polyLats.lastIndex && walkedM < lookAheadDistM) {
            val segM = haversineMeters(polyLats[lookIdx], polyLons[lookIdx], polyLats[lookIdx + 1], polyLons[lookIdx + 1])
            walkedM += segM
            lookIdx++
        }
        val targetLat = polyLats[lookIdx]
        val targetLon = polyLons[lookIdx]
        if (haversineMeters(originLat, originLon, targetLat, targetLon) < 2) {
            return bearingDegrees(curLat, curLon, stepEndLat, stepEndLon)
        }
        return bearingDegrees(originLat, originLon, targetLat, targetLon)
    }

    fun turnPassRadiusMeters(navMode: String): Int = when (navMode) {
        "walking" -> 20
        "bicycling" -> 26
        else -> 32
    }

    fun formatMetersShort(meters: Int): String =
        if (meters >= 1000) "%.1fkm".format(java.util.Locale.US, meters / 1000.0) else "${meters}m"
}
