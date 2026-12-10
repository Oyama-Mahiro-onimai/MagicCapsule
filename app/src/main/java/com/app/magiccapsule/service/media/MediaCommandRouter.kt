package com.app.magiccapsule.service.media

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import com.app.magiccapsule.crash.AppLogger
import com.app.magiccapsule.service.CapsuleKeepAliveService
import com.app.magiccapsule.service.overlay.PendingIntentLauncher

/**
 * 媒体播控指令统一路由与挂起播放器自愈唤醒模块：
 * - 集中管理按钮文案 -> 播控 Action / KeyEvent 映射与系统硬件媒体键兜底派发
 * - 针对酷狗音乐等长时间暂停后挂起/冻结 MediaSession 的播放器，提供显式 MediaButtonReceiver 唤醒
 *   与深度冻结拉起恢复播放能力
 */
object MediaCommandRouter {

    data class MediaCommand(
        val keepAliveAction: String,
        val hardwareKeyCode: Int
    )

    fun resolveActionTitle(title: String): MediaCommand? = when (title) {
        "上一曲" -> MediaCommand(CapsuleKeepAliveService.ACTION_MEDIA_PREV, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        "下一曲" -> MediaCommand(CapsuleKeepAliveService.ACTION_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_NEXT)
        "暂停", "播放", "播放/暂停" -> MediaCommand(CapsuleKeepAliveService.ACTION_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        "快退" -> MediaCommand(CapsuleKeepAliveService.ACTION_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_REWIND)
        "快进" -> MediaCommand(CapsuleKeepAliveService.ACTION_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        else -> null
    }

    fun dispatchFallbackHardwareMediaKey(ctx: Context, keyCode: Int): Boolean {
        return runCatching {
            val am = ctx.getSystemService(AudioManager::class.java) ?: return false
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now + 15L, KeyEvent.ACTION_UP, keyCode, 0))
            true
        }.getOrDefault(false)
    }

    /**
     * 向指定音乐 App 的 MediaButtonReceiver 显式派发 ACTION_MEDIA_BUTTON（使用幂等的 KEYCODE_MEDIA_PLAY），
     * 可在后台无感唤醒已被系统挂起/释放 MediaSession 的酷狗、QQ 音乐、网易云等播放器。
     */
    fun sendExplicitMediaButtonToPackage(
        ctx: Context,
        packageName: String,
        keyCode: Int = KeyEvent.KEYCODE_MEDIA_PLAY
    ): Boolean {
        if (packageName.isBlank()) return false
        return runCatching {
            val pm = ctx.packageManager
            val queryIntent = Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(packageName)
            val receivers = pm.queryBroadcastReceivers(queryIntent, 0)
            if (receivers.isNullOrEmpty()) {
                AppLogger.d("Capsule", "未找到 $packageName 的 MediaButtonReceiver")
                return false
            }
            val now = SystemClock.uptimeMillis()
            var sentCount = 0
            receivers.forEach { ri ->
                val actInfo = ri.activityInfo ?: return@forEach
                val comp = ComponentName(actInfo.packageName, actInfo.name)
                val downIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                    component = comp
                    `package` = actInfo.packageName
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    putExtra(
                        Intent.EXTRA_KEY_EVENT,
                        KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
                    )
                }
                val upIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                    component = comp
                    `package` = actInfo.packageName
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    putExtra(
                        Intent.EXTRA_KEY_EVENT,
                        KeyEvent(now, now + 18L, KeyEvent.ACTION_UP, keyCode, 0)
                    )
                }
                runCatching {
                    ctx.sendBroadcast(downIntent)
                    ctx.sendBroadcast(upIntent)
                    sentCount++
                }
            }
            AppLogger.i("Capsule", "已向 $packageName 显式发送 MediaButtonReceiver 唤醒广播 (receivers=$sentCount, key=$keyCode)")
            sentCount > 0
        }.getOrDefault(false)
    }

    /**
     * 深度冻结终极兜底：当播放器进程已被 ROM 深度冻结导致后台广播无法拉起时，
     * 通过原通知 contentIntent 或 Launcher Intent 唤醒播放器进程。
     */
    fun wakeFrozenPlayerActivity(
        ctx: Context,
        packageName: String,
        contentIntent: PendingIntent? = null
    ): Boolean {
        if (contentIntent != null && PendingIntentLauncher.sendCompat(ctx, contentIntent)) {
            AppLogger.i("Capsule", "已通过原通知 contentIntent 拉起深度冻结播放器 ($packageName)")
            return true
        }
        if (packageName.isBlank()) return false
        return runCatching {
            val launch = ctx.packageManager.getLaunchIntentForPackage(packageName) ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            ctx.startActivity(launch)
            AppLogger.i("Capsule", "已通过启动 Intent 拉起深度冻结播放器 ($packageName)")
            true
        }.getOrDefault(false)
    }
}
