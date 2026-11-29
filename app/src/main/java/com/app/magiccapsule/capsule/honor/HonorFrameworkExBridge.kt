package com.app.magiccapsule.capsule.honor

import android.app.Notification
import android.content.Context
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import com.app.magiccapsule.crash.AppLogger
import java.lang.reflect.Method

/**
 * 荣耀 MagicOS framework.jar 原生扩展安全反射桥（v209，基于实机 framework.jar 字节码审计）：
 * - AudioManagerEx.getAudioFocusInfoEx() -> 精准获取当前持有系统音频焦点的应用包名与焦点类型
 * - AudioPlaybackConfigurationEx.isActive(cfg) -> 精准过滤已暂停/静音的僵尸音频播放流
 * - AudioManagerEx.isCommunicationActive() -> 通话/语音连麦态检测
 * - NotificationManagerEx.setAppName / setShowActionIcon -> 通知胶囊原生来源应用名与操作图标增强
 * - RefreshRateDecisionEx.isHRRCustomSupported() -> 荣耀自定义高刷硬件能力探测
 *
 * 全程采用惰性反射缓存 + runCatching 优雅降级，在非荣耀机型或受限权限环境下零崩溃、零性能损耗。
 */
object HonorFrameworkExBridge {

    data class AudioFocusSnapshot(
        val packageName: String,
        val focusType: Int,
        val clientId: String
    )

    data class ProbeReport(
        val audioFocusMethodFound: Boolean,
        val audioFocusSample: String,
        val playbackActiveMethodFound: Boolean,
        val playbackActiveCount: Int,
        val notifExMethodFound: Boolean,
        val hrrCustomSupported: Boolean?,
        val commActive: Boolean?
    )

    private val getAudioFocusInfoExMethod: Method? by lazy {
        runCatching {
            Class.forName("com.hihonor.android.media.AudioManagerEx")
                .getMethod("getAudioFocusInfoEx")
        }.getOrNull()
    }

    private val focusGetPkgMethod: Method? by lazy {
        runCatching {
            Class.forName("com.hihonor.android.media.AudioFocusInfoEx")
                .getMethod("getPackageName")
        }.getOrNull()
    }

    private val focusGetTypeMethod: Method? by lazy {
        runCatching {
            Class.forName("com.hihonor.android.media.AudioFocusInfoEx")
                .getMethod("getFocusType")
        }.getOrNull()
    }

    private val focusGetClientIdMethod: Method? by lazy {
        runCatching {
            Class.forName("com.hihonor.android.media.AudioFocusInfoEx")
                .getMethod("getClientId")
        }.getOrNull()
    }

    private val playbackIsActiveMethod: Method? by lazy {
        runCatching {
            Class.forName("com.hihonor.android.media.AudioPlaybackConfigurationEx")
                .getMethod("isActive", AudioPlaybackConfiguration::class.java)
        }.getOrNull()
    }

    private val isCommunicationActiveMethod: Method? by lazy {
        runCatching {
            Class.forName("com.hihonor.android.media.AudioManagerEx")
                .getMethod("isCommunicationActive")
        }.getOrNull()
    }

    private val notifSetAppNameMethod: Method? by lazy {
        runCatching {
            Class.forName("com.hihonor.android.app.NotificationManagerEx")
                .getMethod("setAppName", Notification.Builder::class.java, CharSequence::class.java)
        }.getOrNull()
    }

    private val notifSetShowActionIconMethod: Method? by lazy {
        runCatching {
            Class.forName("com.hihonor.android.app.NotificationManagerEx")
                .getMethod("setShowActionIcon", Notification.Builder::class.java, Boolean::class.javaPrimitiveType)
        }.getOrNull()
    }

    private val hrrSupportedMethod: Method? by lazy {
        runCatching {
            Class.forName("com.hihonor.android.graphics.RefreshRateDecisionEx")
                .getMethod("isHRRCustomSupported")
        }.getOrNull()
    }

    /**
     * 获取当前真正持有系统音频焦点的快照（荣耀 MagicOS 原生接口，无权限/非荣耀机型返回 null）
     */
    fun getAudioFocusSnapshot(): AudioFocusSnapshot? {
        val m = getAudioFocusInfoExMethod ?: return null
        return runCatching {
            val info = m.invoke(null) ?: return null
            val pkg = (focusGetPkgMethod?.invoke(info) as? String).orEmpty().trim()
            if (pkg.isBlank()) return null
            val fType = (focusGetTypeMethod?.invoke(info) as? Int) ?: 0
            val cid = (focusGetClientIdMethod?.invoke(info) as? String).orEmpty()
            AudioFocusSnapshot(packageName = pkg, focusType = fType, clientId = cid)
        }.getOrNull()
    }

    fun getAudioFocusOwnerPackage(): String? = getAudioFocusSnapshot()?.packageName

    /**
     * 精准判断一条 AudioPlaybackConfiguration 是否真正处于发声活跃态。
     * 返回 null 表示当前设备无此荣耀接口（调用方应回退默认放行）。
     */
    fun isAudioPlaybackConfigActive(cfg: AudioPlaybackConfiguration): Boolean? {
        val m = playbackIsActiveMethod ?: return null
        return runCatching { m.invoke(null, cfg) as? Boolean }.getOrNull()
    }

    fun isCommunicationActive(): Boolean? {
        val m = isCommunicationActiveMethod ?: return null
        return runCatching { m.invoke(null) as? Boolean }.getOrNull()
    }

    fun isHonorHrrCustomSupported(): Boolean? {
        val m = hrrSupportedMethod ?: return null
        return runCatching { m.invoke(null) as? Boolean }.getOrNull()
    }

    /**
     * 通过荣耀 NotificationManagerEx 为通知构建器注入来源应用名与操作按钮图标显示标记
     */
    fun applyNotificationExEnhancements(
        builder: Notification.Builder,
        sourceAppName: String?,
        showActionIcon: Boolean = true
    ) {
        if (!sourceAppName.isNullOrBlank()) {
            runCatching {
                notifSetAppNameMethod?.invoke(null, builder, sourceAppName)
            }
        }
        runCatching {
            notifSetShowActionIconMethod?.invoke(null, builder, showActionIcon)
        }
    }

    fun probeAllCapabilities(context: Context): ProbeReport {
        val focusSnap = getAudioFocusSnapshot()
        val focusStr = if (focusSnap != null) {
            "${focusSnap.packageName}(type=${focusSnap.focusType})"
        } else if (getAudioFocusInfoExMethod != null) {
            "方法已找到(当前无活跃焦点或受系统权限限制)"
        } else {
            "非荣耀框架"
        }
        var activeStreams = 0
        runCatching {
            val am = context.getSystemService(AudioManager::class.java)
            am?.activePlaybackConfigurations?.forEach { cfg ->
                if (isAudioPlaybackConfigActive(cfg) == true) activeStreams++
            }
        }
        val report = ProbeReport(
            audioFocusMethodFound = getAudioFocusInfoExMethod != null,
            audioFocusSample = focusStr,
            playbackActiveMethodFound = playbackIsActiveMethod != null,
            playbackActiveCount = activeStreams,
            notifExMethodFound = notifSetAppNameMethod != null || notifSetShowActionIconMethod != null,
            hrrCustomSupported = isHonorHrrCustomSupported(),
            commActive = isCommunicationActive()
        )
        AppLogger.i(
            "HonorEx",
            "荣耀原生扩展探测 focus=${report.audioFocusMethodFound}[${report.audioFocusSample}] " +
                "pbActive=${report.playbackActiveMethodFound}(active=$activeStreams) " +
                "notifEx=${report.notifExMethodFound} hrr=${report.hrrCustomSupported} comm=${report.commActive}"
        )
        return report
    }
}
