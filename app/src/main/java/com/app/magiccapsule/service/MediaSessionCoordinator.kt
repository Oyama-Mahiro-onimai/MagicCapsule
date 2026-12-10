package com.app.magiccapsule.service

import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState

/**
 * 多路 MediaSession 焦点仲裁协调器（从 CapsuleNotificationListener 抽离的独立模块）：
 * - 统一僵尸空壳会话判定（无时长、不可寻址、无标题/歌手）
 * - 过滤活跃播放会话并结合 SystemArbitrationEngine 浮点权重模型完成双源（音乐 + 视频）最优焦点裁决
 * - 提供“音乐播放中对抗无声后台视频”的焦点锁定判定
 */
object MediaSessionCoordinator {

    data class ArbitrationContext(
        val selfPackageName: String,
        val nowElapsedMs: Long,
        val tempBlacklistUntilMs: Map<String, Long>,
        val soundingPackages: Set<String>,
        val movieAudioActive: Boolean,
        val recentBroadcastActive: Boolean,
        val lastBroadcastPkg: String?,
        val honorAudioFocusOwnerPkg: String?,
        val foregroundPkg: String?,
        val foregroundIsVideoApp: Boolean,
        val resolveMediaType: (MediaController, MediaContentType) -> MediaContentType
    )

    fun isZombieController(ctrl: MediaController): Boolean {
        val meta = runCatching { ctrl.metadata }.getOrNull()
        val dur = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
        val title = (meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)).orEmpty().trim()
        val artist = (meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)).orEmpty().trim()
        val acts = ctrl.playbackState?.actions ?: 0L
        val canSeek = (acts and (
            PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND
        )) != 0L
        return dur <= 0L && !canSeek && title.isBlank() && artist.isBlank()
    }

    fun hasPlayPauseCapability(ps: PlaybackState?): Boolean {
        val actions = ps?.actions ?: 0L
        return (actions and (
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY
        )) != 0L
    }

    fun filterActiveControllers(
        controllers: List<MediaController>,
        ctx: ArbitrationContext
    ): List<MediaController> {
        return controllers.filter { ctrl ->
            val p = ctrl.packageName.orEmpty()
            val ps = ctrl.playbackState
            val blacklisted = (ctx.tempBlacklistUntilMs[p] ?: 0L) > ctx.nowElapsedMs &&
                ps?.state != PlaybackState.STATE_PLAYING
            p != ctx.selfPackageName &&
                !blacklisted &&
                ps?.state == PlaybackState.STATE_PLAYING &&
                hasPlayPauseCapability(ps) &&
                !isZombieController(ctrl)
        }
    }

    fun selectBestFromActive(
        activeList: List<MediaController>,
        ctx: ArbitrationContext
    ): MediaController {
        var bestCtrl = activeList[0]
        var bestScore = Float.NEGATIVE_INFINITY
        activeList.forEachIndexed { index, ctrl ->
            val pkg = ctrl.packageName.orEmpty()
            val meta = runCatching { ctrl.metadata }.getOrNull()
            val dur = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
            val metaTitle = (meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)).orEmpty().trim()
            val acts = ctrl.playbackState?.actions ?: 0L
            val canSeek = (acts and (
                PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND
            )) != 0L
            val baseType = MediaRecorderInterceptor.detectMediaContentType(pkg, "", isRecorder = false)
            val resolvedType = ctx.resolveMediaType(ctrl, baseType)

            val score = SystemArbitrationEngine.scoreMediaController(
                SystemArbitrationEngine.MediaWeightInput(
                    stackIndex = index,
                    totalActiveCount = activeList.size,
                    durationMs = dur,
                    canSeek = canSeek,
                    hasTitle = metaTitle.isNotBlank(),
                    isSoundingAudioStream = ctx.soundingPackages.isNotEmpty() && pkg in ctx.soundingPackages,
                    isRecentMediaBroadcast = ctx.recentBroadcastActive && ctx.lastBroadcastPkg != null && pkg.startsWith(ctx.lastBroadcastPkg),
                    isMovieVideoWithStream = resolvedType == MediaContentType.VIDEO && ctx.movieAudioActive && (dur > 0L || metaTitle.isNotBlank()),
                    isAudioFocusOwner = !ctx.honorAudioFocusOwnerPkg.isNullOrBlank() && pkg == ctx.honorAudioFocusOwnerPkg,
                    isForegroundMatch = !ctx.foregroundPkg.isNullOrBlank() && ctx.foregroundIsVideoApp && (pkg == ctx.foregroundPkg || resolvedType == MediaContentType.VIDEO),
                    isMusicWhileNonVideoForeground = !ctx.foregroundPkg.isNullOrBlank() && !ctx.foregroundIsVideoApp && resolvedType == MediaContentType.MUSIC
                )
            )
            if (score > bestScore) {
                bestScore = score
                bestCtrl = ctrl
            }
        }
        return bestCtrl
    }

    /**
     * 规则 1：音乐正在播放 + 候选视频未实际占用视频音频流/非发声焦点（退后台或瞬态回调）-> 锁定音乐源不被抢占
     */
    fun shouldLockMusicAgainstNonSoundingVideo(
        curPrimaryCtrl: MediaController,
        bestCtrl: MediaController,
        ctx: ArbitrationContext
    ): Boolean {
        val curPkg = curPrimaryCtrl.packageName.orEmpty()
        val bestPkg = bestCtrl.packageName.orEmpty()
        val curType = ctx.resolveMediaType(
            curPrimaryCtrl,
            MediaRecorderInterceptor.detectMediaContentType(curPkg, "", isRecorder = false)
        )
        val bestType = ctx.resolveMediaType(
            bestCtrl,
            MediaRecorderInterceptor.detectMediaContentType(bestPkg, "", isRecorder = false)
        )
        if (curType == MediaContentType.MUSIC && bestType == MediaContentType.VIDEO) {
            val videoIsActuallySounding = ctx.movieAudioActive ||
                bestPkg == ctx.honorAudioFocusOwnerPkg ||
                (ctx.soundingPackages.isNotEmpty() && bestPkg in ctx.soundingPackages)
            return !videoIsActuallySounding
        }
        return false
    }
}
