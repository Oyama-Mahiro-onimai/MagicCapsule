package com.app.magiccapsule.service

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.provider.Settings

/**
 * 极轻量前台应用包名检测器（严格零窗口内容读取、零无障碍事件监听）：
 * - 基于系统标准 UsageStatsManager.queryEvents 增量查询最新 ACTIVITY_RESUMED 事件
 * - 忽略系统通知栏/控制中心（com.android.systemui）与自身悬浮窗，防止下拉控制中心误判离开视频应用
 * - 仅在双源（音乐 + 视频）同时存在且亮屏时按需调用，零常驻后台耗电
 */
object ForegroundAppDetector {

    @Volatile
    private var lastKnownForegroundPkg: String? = null

    fun hasUsageStatsPermission(context: Context): Boolean {
        return runCatching {
            val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    fun openUsageStatsSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }

    /**
     * 查询当前前台应用包名；若尚未授予「使用情况访问权限」则返回 null（自动回退原有音频流仲裁逻辑）。
     */
    fun queryForegroundPackage(context: Context): String? {
        if (!hasUsageStatsPermission(context)) return null
        return runCatching {
            val usm = context.getSystemService(UsageStatsManager::class.java) ?: return lastKnownForegroundPkg
            val now = System.currentTimeMillis()
            fun scanWindow(windowMs: Long): String? {
                val events = usm.queryEvents(now - windowMs, now) ?: return null
                val ev = UsageEvents.Event()
                var latestPkg: String? = null
                var latestTs = 0L
                while (events.hasNextEvent()) {
                    events.getNextEvent(ev)
                    val isResume = ev.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                        @Suppress("DEPRECATION")
                        (ev.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND)
                    if (isResume && ev.timeStamp >= latestTs) {
                        val pkg = ev.packageName
                        if (!pkg.isNullOrBlank() &&
                            pkg != "com.android.systemui" &&
                            pkg != "android"
                        ) {
                            latestPkg = pkg
                            latestTs = ev.timeStamp
                        }
                    }
                }
                return latestPkg
            }
            val found = scanWindow(15_000L) ?: scanWindow(120_000L)
            if (!found.isNullOrBlank()) {
                val prev = lastKnownForegroundPkg
                if (prev != found) {
                    lastKnownForegroundPkg = found
                    com.app.magiccapsule.crash.AppLogger.i("Focus", "前台变更 ${prev ?: "none"} -> $found")
                }
            }
            lastKnownForegroundPkg
        }.getOrDefault(lastKnownForegroundPkg)
    }
}
