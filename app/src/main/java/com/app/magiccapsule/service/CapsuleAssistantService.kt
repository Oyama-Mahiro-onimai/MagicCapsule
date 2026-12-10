package com.app.magiccapsule.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import com.app.magiccapsule.capsule.CapsulePublisher
import com.app.magiccapsule.crash.AppLogger
import com.app.magiccapsule.data.CapsulePrefs
import com.app.magiccapsule.service.overlay.CurvedEdgeVolumeTriggerController
import com.app.magiccapsule.service.overlay.VolumeOverlayController

/**
 * 可选「默认数字助理」系统级防杀保活服务（VoiceInteractionService）：
 * - 当用户主动在系统「默认应用 -> 数字助理应用」中选择本应用后，由 system_server 常驻绑定托管进程，
 *   显著提升进程保活优先级并缓解后台墓碑冻结与清理误杀。
 * - 严格守住隐私底线：绝不读取屏幕布局、绝不截取屏幕内容（不实现任何屏幕内容采集）。
 * - 呼出助手手势时作为快捷入口：优先呼出美化音量条或刷新当前灵动胶囊，随即自动收起会话。
 */
class CapsuleAssistantService : VoiceInteractionService() {

    companion object {
        @Volatile
        private var serviceReady: Boolean = false

        fun isActiveAssistant(context: Context): Boolean {
            val comp = ComponentName(context.applicationContext, CapsuleAssistantService::class.java)
            val systemActive = runCatching {
                isActiveService(context.applicationContext, comp)
            }.getOrDefault(false)
            return systemActive || serviceReady
        }

        fun openAssistantSettings(context: Context): Boolean {
            val intents = listOf(
                Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
                Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            for (intent in intents) {
                val ok = runCatching {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (ok) return true
            }
            return false
        }
    }

    override fun onReady() {
        super.onReady()
        serviceReady = true
        AppLogger.i("Assistant", "默认数字助理系统保活服务已绑定就绪（system_server 托管）")
        runCatching {
            val cfg = CapsulePrefs(this).load()
            CurvedEdgeVolumeTriggerController.sync(this, cfg)
            ResidentKeepAliveService.sync(this, cfg)
        }
    }

    override fun onShutdown() {
        serviceReady = false
        AppLogger.i("Assistant", "默认数字助理系统保活服务已解绑")
        super.onShutdown()
    }
}

class CapsuleAssistantSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return CapsuleAssistantSession(this)
    }
}

private class CapsuleAssistantSession(
    private val sessionCtx: Context
) : VoiceInteractionSession(sessionCtx) {

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        // 不读取任何屏幕内容；呼出数字助理手势时顺手唤出美化音量条或刷新当前胶囊，然后立即隐藏会话窗口
        runCatching {
            val cfg = CapsulePrefs(sessionCtx).load()
            if (cfg.enableCustomVolumePanel) {
                VolumeOverlayController.showPreview(sessionCtx, cfg)
            } else {
                CapsulePublisher.refreshCurrent(sessionCtx, cfg)
            }
        }
        hide()
    }
}


/**
 * 满足 AOSP VoiceInteractionServiceInfo 必填校验的空壳 RecognitionService：
 * 绝不申请/访问麦克风，仅用于让系统「默认数字助理 / 辅助应用」列表正常识别并常驻托管本应用。
 */
class CapsuleRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        // 不录音、不采集任何语音
    }

    override fun onCancel(listener: Callback?) {
        // No-op
    }

    override fun onStopListening(listener: Callback?) {
        // No-op
    }
}
