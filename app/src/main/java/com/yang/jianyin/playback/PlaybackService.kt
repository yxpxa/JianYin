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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import com.yang.jianyin.lyrics.Lyrics
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/**
 * 后台播放服务。
 *
 * Media3 的 MediaSessionService 自动负责：前台服务、通知栏/锁屏播放控件、
 * 耳机线控和蓝牙按键、来电等音频焦点处理。我们只需要创建播放器并交给 MediaSession。
 * 另外：线控/蓝牙唤醒的开关在 [SessionCallback.onMediaButtonEvent] 里处理，
 * 车载蓝牙歌词由 [LyricsPushPlayer] 改写发给系统的歌名。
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
            // 本地文件照常读；jyftp:// 的 FTP 歌曲边下边播（带 1 GB 缓存）
            .setMediaSourceFactory(DefaultMediaSourceFactory(container.ftpMedia.playerFactory()))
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
        ).also {
            it.remoteTrack = { id -> container.remoteTracks.tracks.value[id] }
            it.start()
        }

        container.podcastActive = { podcastHost?.isActive == true }
        container.stopPodcastForSleep = { podcastHost?.stopForSleep() }
        // 睡眠定时结束后自动退出：停止播放并结束服务（通知栏随之消失）
        exitJob = container.appScope.launch {
            container.autoExit.exitRequests.collect {
                pauseAllPlayersAndStopSelf()
            }
        }
        registerAudioDevices(player)

        // 交给系统的是包了一层的播放器：车载蓝牙歌词时把歌名换成当前这句歌词
        val sessionPlayer = LyricsPushPlayer(player)
        startLyricsPush(player, sessionPlayer)

        mediaSession = MediaSession.Builder(this, sessionPlayer)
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
        lyricsJob?.cancel()
        lyricsJob = null
        headsetCallback?.let { cb -> runCatching { (getSystemService(AUDIO_SERVICE) as AudioManager).unregisterAudioDeviceCallback(cb) } }
        headsetCallback = null
        container.servicePlayer = null
        container.podcastActive = { false }
        container.stopPodcastForSleep = {}
        podcastHost?.release()
        podcastHost = null
        mediaSession?.run {
            saveProgress(player)
            player.release() // 包装层会一起释放里面的 ExoPlayer
            release()
        }
        mediaSession = null
        container.audioEffects.release()
        container.loudness.release()
        super.onDestroy()
    }

    // ---------------- 耳机、蓝牙 ----------------

    private var headsetCallback: AudioDeviceCallback? = null

    /** 现在是否连着蓝牙音频设备（耳机、音箱、车机） */
    @Volatile
    private var bluetoothConnected = false

    /** 是否插着有线耳机 */
    @Volatile
    private var wiredConnected = false

    /** 最近一次连上蓝牙音频设备的时间（elapsedRealtime） */
    @Volatile
    private var bluetoothConnectedAt = 0L

    /**
     * 监听耳机、蓝牙的连接：
     * - 插上有线耳机且开了"插耳机自动播放"→ 接着播
     * - 连上蓝牙且开了"允许蓝牙设备唤醒播放"→ 接着播
     * 拔掉耳机、断开蓝牙自动暂停由 setHandleAudioBecomingNoisy 负责。
     * 注册时系统会把已连接的设备回调一次，这一次只记录状态，不自动播放。
     */
    private fun registerAudioDevices(player: Player) {
        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        var initial = true

        fun refresh() {
            val outputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())
            bluetoothConnected = outputs.any { it.type in BLUETOOTH_TYPES }
            wiredConnected = outputs.any { it.type in WIRED_TYPES }
        }

        fun resume() {
            if (player.mediaItemCount == 0 || player.playWhenReady) return
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }

        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                refresh()
                val sinks = addedDevices.filter { it.isSink }
                val bluetooth = sinks.any { it.type in BLUETOOTH_TYPES }
                if (initial) {
                    initial = false
                    return
                }
                if (bluetooth) bluetoothConnectedAt = SystemClock.elapsedRealtime()
                val settings = container.settings
                when {
                    bluetooth && settings.bluetoothWake.value -> resume()
                    sinks.any { it.type in WIRED_TYPES } && settings.headsetAutoplay.value -> resume()
                }
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                refresh()
            }
        }
        refresh()
        runCatching { audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper())) }
            .onSuccess { headsetCallback = callback }
        // 有的系统注册时不会回调已有设备：稍后把"首次"标记清掉，免得吞掉第一次真正的连接
        Handler(Looper.getMainLooper()).postDelayed({ initial = false }, 1500)
    }

    /**
     * 耳机、蓝牙设备的按键（播放/暂停/切歌）。返回 true 表示忽略这次按键。
     * - 关闭"允许线控耳机控制播放"：插着有线耳机、又没连蓝牙时，按键一律忽略
     * - 关闭"允许蓝牙设备唤醒播放"：蓝牙刚连上 10 秒内发来的"播放"忽略（车机连上常会自动发一次）
     */
    private fun shouldIgnoreMediaButton(event: KeyEvent, player: Player?): Boolean {
        val settings = container.settings
        if (!settings.wiredControl.value && wiredConnected && !bluetoothConnected) return true
        if (!settings.bluetoothWake.value && bluetoothConnected) {
            val isPlay = event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY ||
                ((event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || event.keyCode == KeyEvent.KEYCODE_HEADSETHOOK) &&
                    player?.playWhenReady != true)
            val justConnected = SystemClock.elapsedRealtime() - bluetoothConnectedAt < BLUETOOTH_WAKE_GUARD_MS
            if (isPlay && justConnected) return true
        }
        return false
    }

    // ---------------- 车载蓝牙歌词 ----------------

    private var lyricsJob: Job? = null

    /**
     * 开启"车载蓝牙歌词"且连着蓝牙时，每 0.3 秒按播放位置算出当前这句歌词，交给 [LyricsPushPlayer]。
     * 歌词和播放页用的是同一份（含对齐调整）；没有歌词、前奏间奏、AI 播客说话时显示正常的歌名。
     */
    private fun startLyricsPush(player: Player, push: LyricsPushPlayer) {
        lyricsJob = container.appScope.launch {
            var loadedFor: Long? = null
            var lyrics: Lyrics? = null
            var subtitle: String? = null
            while (isActive) {
                val id = player.currentMediaItem?.mediaId?.toLongOrNull()
                val active = container.settings.bluetoothLyrics.value && bluetoothConnected &&
                    id != null && podcastHost?.isActive != true
                if (!active) {
                    push.push(null, null)
                    // 没开车载歌词或没连蓝牙：隔久一点再看（省电）
                    delay(3000)
                    continue
                }
                if (id != loadedFor) {
                    loadedFor = id
                    lyrics = null
                    push.push(null, null)
                    val track = if (id < 0) container.remoteTracks.tracks.value[id] else container.library.allTracks.value.firstOrNull { it.id == id }
                    subtitle = track?.let { listOfNotNull(it.title, it.displayArtist.takeIf { a -> a.isNotBlank() }).joinToString(" - ") }
                    val loaded = track?.let { runCatching { container.lyrics.load(it).lyrics }.getOrNull() }
                    if (player.currentMediaItem?.mediaId?.toLongOrNull() != id) continue // 加载期间切歌了
                    lyrics = loaded
                }
                val current = lyrics
                if (current == null) {
                    push.push(null, null)
                    delay(1000)
                    continue
                }
                val position = container.settings.lyricSync(id).lyricTimeAt(player.currentPosition)
                val text = current.lines.getOrNull(current.indexAt(position))?.text?.trim()
                push.push(text, subtitle)
                delay(if (player.isPlaying) 300 else 2000)
            }
        }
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
            // FTP 歌曲另记播放次数：缓存满时先删听得最少的
            if (id < 0) container.appScope.launch(Dispatchers.IO) { container.remoteTracks.recordPlay(id) }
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
            // FTP 歌曲（id < 0）边下边播：锁屏时也要保持 Wi-Fi；本地歌只保持 CPU（更省电）
            runCatching { (player as? ExoPlayer)?.setWakeMode(if (id < 0) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL) }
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
    private inner class SessionCallback : MediaSession.Callback {

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val event = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
            } ?: return false
            return shouldIgnoreMediaButton(event, session.player)
        }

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

/** 有线耳机（含 USB 耳机） */
private val WIRED_TYPES = setOf(
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_USB_HEADSET,
)

/** 蓝牙音频输出：耳机、音箱、车机 */
private val BLUETOOTH_TYPES = buildSet {
    add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
    if (Build.VERSION.SDK_INT >= 31) {
        add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
    }
}

/** 蓝牙刚连上多久内的"播放"按键算作设备自动发的（关闭"允许蓝牙设备唤醒播放"时忽略） */
private const val BLUETOOTH_WAKE_GUARD_MS = 10_000L
