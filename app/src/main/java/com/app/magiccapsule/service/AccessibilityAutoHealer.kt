package com.app.magiccapsule.service

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.app.magiccapsule.crash.AppLogger
import com.app.magiccapsule.data.CapsulePrefs
import java.util.concurrent.Executors

/**
 * 无障碍服务硬核防掉线自愈守护引擎：
 * - 通道 1（首选，一次授权永久生效、重启不丢、无需常驻 Shizuku）：
 *   通过 WRITE_SECURE_SETTINGS 直接读写 Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES 与 ACCESSIBILITY_ENABLED
 * - 通道 2（Shizuku Shell 兜底）：
 *   若尚未授予 WRITE_SECURE_SETTINGS 但 Shizuku 已连接，先自动补授 WRITE_SECURE_SETTINGS，再通过 settings put secure 拉活
 * - 双场景修复：
 *   1) 被 MagicOS / HarmonyOS 从系统列表中抹掉 → 保留其他已开启的无障碍服务，无损追加本服务并激活
 *   2) 僵尸假死（系统列表显示已开，但 connected == false）→ 先剔除本服务 220ms 再写回，强制 AccessibilityManagerService 重新绑定
 */
object AccessibilityAutoHealer {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var lastHealAttemptMs: Long = 0L

    private const val MIN_HEAL_COOLDOWN_MS = 12_000L

    fun hasWriteSecureSettings(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context.applicationContext,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED

    fun isShizukuReady(): Boolean =
        ShizukuBridge.binderAlive.value && ShizukuBridge.permissionGranted.value

    fun canAutoHeal(context: Context): Boolean =
        hasWriteSecureSettings(context) || isShizukuReady()

    fun healIfNeeded(
        context: Context,
        reason: String,
        force: Boolean = false,
        onResult: ((Boolean, String) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        val cfg = runCatching { CapsulePrefs(appCtx).load() }.getOrNull()
        if (!force && cfg?.enableAccessibilityAutoHeal == false) {
            onResult?.invoke(false, "无障碍自愈守护已关闭")
            return
        }
        // 已正常连接且非强制重绑时直接跳过
        if (!force && CapsuleOverlayAccessibilityService.connected.value) {
            onResult?.invoke(true, "无障碍服务已在线")
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (!force && (now - lastHealAttemptMs) < MIN_HEAL_COOLDOWN_MS) {
            onResult?.invoke(false, "自愈冷却中")
            return
        }
        lastHealAttemptMs = now

        ioExecutor.execute {
            val (ok, msg) = performHealBlocking(appCtx, reason)
            if (onResult != null) {
                mainHandler.post { onResult(ok, msg) }
            }
        }
    }

    private fun performHealBlocking(ctx: Context, reason: String): Pair<Boolean, String> {
        val comp = ComponentName(ctx, CapsuleOverlayAccessibilityService::class.java)
        val fullName = comp.flattenToString()
        val shortName = comp.flattenToShortString()

        // 若没有 WRITE_SECURE_SETTINGS，先尝试刷一次 Shizuku 状态并自动补授永久权限
        if (!hasWriteSecureSettings(ctx)) {
            runCatching { ShizukuBridge.refreshState(autoRequest = false, triggerAutoGrantIfNeeded = false) }
            if (isShizukuReady()) {
                runCatching { ShizukuBridge.grantWriteSecureSettings(ctx) }
            }
        }

        val currentRaw = runCatching {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()

        val entries = currentRaw
            .split(':')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val alreadyInList = entries.any { it.equals(fullName, ignoreCase = true) || it.equals(shortName, ignoreCase = true) }
        val withoutSelf = entries.filterNot { it.equals(fullName, ignoreCase = true) || it.equals(shortName, ignoreCase = true) }
        val withSelf = (withoutSelf + fullName).joinToString(":")
        val withoutSelfStr = withoutSelf.joinToString(":")

        // 通道 1：直接通过 WRITE_SECURE_SETTINGS 写入（零进程开销、重启永久有效）
        if (hasWriteSecureSettings(ctx)) {
            return runCatching {
                val cr = ctx.contentResolver
                if (alreadyInList) {
                    // 僵尸假死：先剔除 220ms 再写回，强制系统重绑
                    Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, withoutSelfStr)
                    Thread.sleep(220L)
                }
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, withSelf)
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                val modeTag = if (alreadyInList) "僵尸重绑" else "失活拉起"
                AppLogger.i("A11yHeal", "无障碍硬核自愈成功($modeTag, WRITE_SECURE_SETTINGS, reason=$reason)")
                true to "已通过系统安全设置自动复活无障碍（$modeTag）"
            }.getOrElse { e ->
                AppLogger.w("A11yHeal", "WRITE_SECURE_SETTINGS 写入失败：${e.message}")
                false to "写入系统安全设置失败：${e.message}"
            }
        }

        // 通道 2：Shizuku Shell 兜底
        if (isShizukuReady()) {
            return runCatching {
                if (alreadyInList) {
                    ShizukuBridge.runShellCommand(
                        "settings", "put", "secure", "enabled_accessibility_services", withoutSelfStr
                    )
                    Thread.sleep(220L)
                }
                val (ok1, out1) = ShizukuBridge.runShellCommand(
                    "settings", "put", "secure", "enabled_accessibility_services", withSelf
                )
                val (ok2, _) = ShizukuBridge.runShellCommand(
                    "settings", "put", "secure", "accessibility_enabled", "1"
                )
                val ok = ok1 && ok2
                AppLogger.i("A11yHeal", "无障碍 Shizuku 自愈 ok=$ok reason=$reason out=${out1.take(80)}")
                if (ok) {
                    true to "已通过 Shizuku 自动复活无障碍服务"
                } else {
                    false to "Shizuku 写回无障碍失败：${out1.take(60)}"
                }
            }.getOrElse { e ->
                false to "Shizuku 自愈异常：${e.message}"
            }
        }

        AppLogger.d("A11yHeal", "无障碍已掉线(reason=$reason)，但缺少 WRITE_SECURE_SETTINGS 与 Shizuku，无法自动拉起")
        return false to "尚未授予 WRITE_SECURE_SETTINGS（通过 Shizuku 或 ADB 授权一次即可永久自动复活）"
    }
}
