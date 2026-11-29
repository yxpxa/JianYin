package com.yang.jianyin.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.yang.jianyin.AppContainer
import com.yang.jianyin.JianYinApp
import com.yang.jianyin.MainActivity
import com.yang.jianyin.R
import com.yang.jianyin.data.Track
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 后台播放服务。
 *
 * Media3 的 MediaSessionService 自动负责：前台服务、通知栏/锁屏播放控件、
 * 耳机线控和蓝牙按键、来电等音频焦点处理。我们只需要创建播放器并交给 MediaSession。
 */
@OptIn(UnstableApi::class) // 防止个别 Media3 接口带"不稳定"标记时，release 编译的 lint 检查报错
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var podcastHost: PodcastHost? = null
    private lateinit var container: AppContainer

    override fun onCreate() {
        super.onCreate()
        container = (application as JianYinApp).container

        // 通知栏：用简音自己的图标，渠道名显示为"播放控制"
        // 再包一层：歌名和歌手放一行、第二行显示歌单名、不显示时间（更紧凑）
        setMediaNotificationProvider(
            CompactNotificationProvider(
                base = DefaultMediaNotificationProvider.Builder(this)
                    .setChannelName(R.string.notification_channel_name)
                    .build()
                    .also { it.setSmallIcon(R.drawable.ic_notification) },
                settings = container.settings,
            ),
        )

        // 音频链路里加一个"旁听"处理器，给播放键里的频谱条提供数据（声音原样通过）
        val spectrum = container.spectrum
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                .setAudioProcessors(arrayOf(spectrum))
                .build()
        }
        val player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true, // 来电、其他 App 播放时自动暂停/降低音量
            )
            .setHandleAudioBecomingNoisy(true) // 拔耳机、断开蓝牙时自动暂停
            .setWakeMode(C.WAKE_MODE_LOCAL) // 锁屏后 CPU 不休眠，播放不中断
            .build()
        PlayMode.fromOrdinal(container.settings.playMode).applyTo(player) // 恢复上次的播放模式
        player.addListener(ServiceListener(player))

        // 明确分配一个音频会话：有的手机（如华为）播放器默认会话为 0 时无法创建均衡器
        runCatching {
            val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
            player.audioSessionId = audioManager.generateAudioSessionId()
        }
        // 均衡器、音量均衡绑定到这个播放器的音频会话
        attachEffects(player, player.audioSessionId)

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        container.servicePlayer = player // 随机模式"下一首播放"需要直接设置随机顺序

        // AI 播客：先播客后音乐
        podcastHost = PodcastHost(
            context = this,
            main = player,
            podcast = container.aiPodcast,
            loudness = container.loudness,
            tracks = { container.library.allTracks.value },
            scope = container.appScope,
            stopAfterCurrentPending = { container.player.stopAfterCurrent },
        ).also { it.start() }

        container.podcastActive = { podcastHost?.isActive == true }
        container.stopPodcastForSleep = { podcastHost?.stopForSleep() }
        // 睡眠定时结束后自动退出：停止播放并结束服务（通知栏随之消失）
        exitJob = container.appScope.launch {
            container.autoExit.exitRequests.collect {
                pauseAllPlayersAndStopSelf()
            }
        }
        registerHeadsetAutoplay(player)

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(openAppIntent) // 点通知栏回到 App
            .setCallback(SessionCallback())
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    /** 从最近任务里划掉 App：正在播放就继续在后台播；没在播放才结束服务。 */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        // 先播客后音乐时音乐是暂停着的，但主播正在说，不能结束
        val podcastActive = podcastHost?.isActive == true
        if (player == null || (!player.playWhenReady && !podcastActive) || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    private var exitJob: Job? = null

    override fun onDestroy() {
        exitJob?.cancel()
        exitJob = null
        headsetCallback?.let { cb -> runCatching { (getSystemService(AUDIO_SERVICE) as AudioManager).unregisterAudioDeviceCallback(cb) } }
        headsetCallback = null
        container.servicePlayer = null
        container.podcastActive = { false }
        container.stopPodcastForSleep = {}
        podcastHost?.release()
        podcastHost = null
        mediaSession?.run {
            saveProgress(player)
            player.release()
            release()
        }
        mediaSession = null
        container.audioEffects.release()
        container.loudness.release()
        super.onDestroy()
    }

    // ---------------- 插耳机自动播放 ----------------

    private var headsetCallback: AudioDeviceCallback? = null

    /**
     * 插上有线耳机、连上蓝牙耳机时继续播放（设置里开启才生效）。
     * 拔掉耳机自动暂停由 setHandleAudioBecomingNoisy 负责。
     * 注册时系统会把已连接的设备回调一次，这一次忽略，只响应之后新连上的。
     */
    private fun registerHeadsetAutoplay(player: Player) {
        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        var initial = true
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                if (initial) {
                    initial = false
                    return
                }
                if (!container.settings.headsetAutoplay.value) return
                if (addedDevices.none { it.isSink && it.type in HEADSET_TYPES }) return
                if (player.mediaItemCount == 0 || player.playWhenReady) return
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
        runCatching { audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper())) }
            .onSuccess { headsetCallback = callback }
        // 有的系统注册时不会回调已有设备：稍后把"首次"标记清掉，免得吞掉第一次真正的插入
        Handler(Looper.getMainLooper()).postDelayed({ initial = false }, 1500)
    }

    private fun saveProgress(player: Player) {
        val id = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        container.settings.saveLastPlayed(id, player.currentPosition)
    }

    private fun attachEffects(player: Player, audioSessionId: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET) return
        container.audioEffects.attach(audioSessionId)
        container.loudness.attach(player, audioSessionId)
    }

    private inner class ServiceListener(private val player: Player) : Player.Listener {

        /** 音频会话变了（少数机型播放开始后才分配），重新绑定均衡器和音量均衡 */
        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            attachEffects(player, audioSessionId)
        }

        /** 当前这首是否已经写入"最近播放"（同一首只记一次，单曲循环每轮除外） */
        private var recordedId: Long? = null

        private fun record(id: Long) {
            recordedId = id
            container.library.recordPlay(id)
        }

        /** 切歌：记下当前歌曲（下次打开恢复）；正在播放的话写入"最近播放" */
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            container.loudness.onTrackChanged()
            // 这首歌单独指定了均衡器就切过去（单曲 > 歌单 > 全局）
            container.audioEffects.onTrackChanged(
                mediaItem?.mediaId?.toLongOrNull(),
                mediaItem?.mediaMetadata?.title?.toString(),
            )
            val id = mediaItem?.mediaId?.toLongOrNull() ?: return
            container.settings.saveLastPlayed(id, 0L)
            recordedId = null
            if (player.playWhenReady) record(id)
        }

        /** 真正开始发声时才算"播放过"；只是恢复上次进度、没按播放的不算 */
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                val id = player.currentMediaItem?.mediaId?.toLongOrNull()
                if (id != null && id != recordedId) record(id)
            } else {
                saveProgress(player)
            }
        }

        /** 播放队列变了（换歌单、下一首播放、移除）：保存下来，下次打开原样恢复 */
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
            val ids = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).mediaId.toLongOrNull() }
            if (ids.isNotEmpty()) container.settings.saveLastQueue(ids)
        }

        // 播放模式无论从界面还是通知栏修改，都在这里统一保存
        override fun onRepeatModeChanged(repeatMode: Int) {
            container.settings.playMode = PlayMode.of(player).ordinal
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            container.settings.playMode = PlayMode.of(player).ordinal
        }
    }

    /**
     * 控制端（我们的界面）发过来的条目，跨进程传递时可能丢失播放地址。
     * 这里统一按 mediaId（即歌曲 id）重新补上 content:// 地址，保证一定能播。
     */
    private class SessionCallback : MediaSession.Callback {
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val resolved = mediaItems.map { item ->
                val id = item.mediaId.toLongOrNull()
                if (item.localConfiguration != null || id == null) {
                    item
                } else {
                    item.buildUpon().setUri(Track.contentUriOf(id)).build()
                }
            }.toMutableList()
            return Futures.immediateFuture(resolved)
        }
    }
}

/** 算作"耳机"的输出设备：有线耳机、蓝牙耳机/音箱、USB 耳机 */
private val HEADSET_TYPES = buildSet {
    add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
    add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
    add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
    add(AudioDeviceInfo.TYPE_USB_HEADSET)
    if (android.os.Build.VERSION.SDK_INT >= 31) {
        add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
    }
}
