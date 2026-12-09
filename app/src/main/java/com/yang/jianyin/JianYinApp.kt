package com.yang.jianyin

import android.app.Application
import android.content.Context
import android.net.Uri
import com.yang.jianyin.ai.AiPodcast
import com.yang.jianyin.ai.AiService
import com.yang.jianyin.ai.AiSettings
import com.yang.jianyin.ai.DeepSeekClient
import com.yang.jianyin.ai.DeepSeekTtsClient
import com.yang.jianyin.ai.PodcastSettings
import com.yang.jianyin.ai.VolcAudioGenClient
import com.yang.jianyin.ai.VolcPodcastClient
import com.yang.jianyin.ai.VolcTtsClient
import com.yang.jianyin.data.AiDao
import com.yang.jianyin.data.AppSettings
import com.yang.jianyin.data.CollectionDao
import com.yang.jianyin.data.DuplicateDao
import com.yang.jianyin.data.MusicDatabase
import com.yang.jianyin.data.TrackDao
import com.yang.jianyin.data.TrackOverrideDao
import com.yang.jianyin.library.LibraryRepository
import com.yang.jianyin.library.MediaStoreScanner
import com.yang.jianyin.library.OnlineArtwork
import com.yang.jianyin.playback.LoudnessNormalizer
import com.yang.jianyin.playback.NotificationArtwork
import com.yang.jianyin.lyrics.LyricsRepository
import com.yang.jianyin.lyrics.LyricsSearch
import com.yang.jianyin.data.LyricsIndexDao
import com.yang.jianyin.ui.components.ArtworkLoader
import com.yang.jianyin.playback.AudioEffects
import com.yang.jianyin.playback.PlayerConnection
import com.yang.jianyin.playback.AutoExit
import com.yang.jianyin.playback.SleepTimer
import com.yang.jianyin.playback.SpectrumProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.yang.jianyin.ai.SecretStore
import com.yang.jianyin.data.Track
import com.yang.jianyin.ftp.FtpMedia
import com.yang.jianyin.ftp.FtpServerStore
import com.yang.jianyin.ftp.RemoteTrackRepository
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted

class JianYinApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/**
 * 全局对象都在这里创建（手动依赖注入，项目规模不需要 Hilt 之类的框架）。
 * 整个 App 进程内只有一份，界面和后台播放服务共用。
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    /** 跟随 App 进程存活的协程作用域（主线程），睡眠定时器、后台写库用 */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settings = AppSettings(appContext)
    private val database = MusicDatabase(appContext)

    val library = LibraryRepository(
        scanner = MediaStoreScanner(appContext),
        trackDao = TrackDao(database),
        collectionDao = CollectionDao(database),
        duplicateDao = DuplicateDao(database),
        overrideDao = TrackOverrideDao(database),
        appScope = appScope,
    ).also { lib ->
        // 排除的文件夹：设置变化时立即重新计算歌曲库
        appScope.launch { settings.excludedFolders.collect { lib.setExcludedFolders(it) } }
        // 扫描参数：最短时长、是否走遍整个存储
        com.yang.jianyin.library.ScanFilter.minDurationMs = settings.minTrackSeconds * 1000L
        lib.scanOptions = { settings.fullStorageScan to listOfNotNull(settings.lastScanFolder) }
    }
    val player = PlayerConnection(appContext)

    /** 播放服务里的播放器（同一进程；服务没运行时为 null）。随机模式"下一首播放"要直接改随机顺序 */
    var servicePlayer: androidx.media3.exoplayer.ExoPlayer? = null
    val sleepTimer = SleepTimer(player, appScope)

    /** 播放键里跳动频谱条的数据（播放服务把它接进 ExoPlayer 的音频链路） */
    val spectrum = SpectrumProcessor()

    /** 正在显示的界面数（MainActivity onStart/onStop 维护） */
    @Volatile
    var visibleActivities = 0

    /** 播放服务设置：AI 播客是否在进行（先播客后音乐时音乐是暂停的，不能当成"没在播放"） */
    @Volatile
    var podcastActive: () -> Boolean = { false }

    /** 播放服务设置：睡眠定时停止时停掉正在说的 AI 播客（否则主播说完会把音乐恢复起来） */
    @Volatile
    var stopPodcastForSleep: () -> Unit = {}

    /** 睡眠定时结束 5 分钟后没再使用就退出，不常驻后台 */
    val autoExit = AutoExit(
        scope = appScope,
        isPlaying = { servicePlayer?.isPlaying == true },
        isPodcastActive = { podcastActive() },
        isUiVisible = { visibleActivities > 0 },
        saveState = {
            servicePlayer?.let { p ->
                p.currentMediaItem?.mediaId?.toLongOrNull()?.let { id -> settings.saveLastPlayed(id, p.currentPosition) }
            }
            settings.flush()
        },
    ).also { exit ->
        sleepTimer.onFinished = {
            stopPodcastForSleep()
            exit.arm()
        }
        // 重新播放了就取消
        appScope.launch { player.state.collect { if (it.isPlaying) exit.disarm() } }
        appScope.launch { exit.exitRequests.collect { player.disconnect() } }
    }
    // ---- FTP 音乐 ----
    private val secrets = SecretStore(appContext)

    /** FTP 服务器（密码加密保存） */
    val ftpServers = FtpServerStore(database, secrets)

    /** FTP 播放缓存和数据源 */
    val ftpMedia = FtpMedia(
        appContext,
        servers = { ftpServers.get(it) },
        onlineOnly = { settings.ftpOnlineOnly.value },
        limitGb = { settings.ftpCacheGb.value },
    )

    /** FTP 上浏览过的歌（负数 id），和本地歌曲一样能播放、收藏、加歌单 */
    val remoteTracks = RemoteTrackRepository(appContext, database, ftpServers, ftpMedia, appScope).also { remote ->
        Track.remoteUri = { remote.uri(it) }
        ftpMedia.playCountOf = { remote.playCountOf(it) }
        ArtworkLoader.remoteLookup = { remote.tracks.value[it] }
        ArtworkLoader.remoteArtwork = { remote.artworkFile(it) }
        remote.onArtworkSaved = { id -> appScope.launch(Dispatchers.Main) { ArtworkLoader.invalidateTrack(id) } }
        remote.onTrackUpdated = { t -> appScope.launch(Dispatchers.Main) { player.updateTrack(t) } }
        appScope.launch(Dispatchers.IO) {
            runCatching { ftpServers.load() }
            runCatching { remote.load() }
            // 有过 FTP 缓存时，清掉旧版本重复生成的缓存键
            if (java.io.File(appContext.cacheDir, "ftp_media").exists()) runCatching { ftpMedia.cleanLegacyKeys() }
        }
    }

    val audioEffects = AudioEffects(settings)
    val lyrics = LyricsRepository(appContext, settings).also { repo ->
        // FTP 歌曲：同目录的同名 .lrc
        repo.remoteLyrics = { track -> remoteTracks.readSidecarLyrics(track) }
    }

    /** 歌词搜索（后台增量建索引） */
    /** 可搜索的歌：手机里的（不含隐藏歌单）+ FTP 上浏览过的 */
    val searchableTracks: StateFlow<List<Track>> = combine(library.tracks, remoteTracks.tracks) { local, remote ->
        if (remote.isEmpty()) local else local + remote.values
    }.stateIn(appScope, SharingStarted.Eagerly, emptyList())

    val lyricsSearch = LyricsSearch(LyricsIndexDao(database), lyrics, searchableTracks, appScope)

    /** 音量均衡（响度归一），由播放服务绑定到播放器 */
    val loudness = LoudnessNormalizer(appContext, settings, appScope)

    /** 在线封面（歌曲没有内嵌封面时，播放页自动下载） */
    val onlineArtwork = OnlineArtwork(appContext).also { online ->
        ArtworkLoader.online = online
        // 注意返回同一个列表对象：ArtworkLoader 按对象是否变化决定要不要重建索引
        ArtworkLoader.tracksProvider = { library.allTracks.value }
        ArtworkLoader.downloadEnabled = { settings.onlineArtwork.value }
        // 通知栏、锁屏：手动更换的或在线下载的封面
        NotificationArtwork.provider = { track ->
            (online.customFile(track) ?: remoteTracks.artworkFile(track.id) ?: online.cachedFile(track))?.let { f ->
                // 带上修改时间：换了封面地址也跟着变，通知栏不会继续用旧图的缓存
                Uri.fromFile(f).buildUpon().appendQueryParameter("v", f.lastModified().toString()).build()
            }
        }
        // 封面变了：更新播放列表里这首歌，通知栏和锁屏的封面随之更新（不中断播放）
        ArtworkLoader.onCoverChanged = { id ->
            appScope.launch(Dispatchers.Main) {
                (library.allTracks.value.firstOrNull { it.id == id } ?: remoteTracks.tracks.value[id])?.let { player.updateTrack(it) }
            }
        }
    }

    /** AI（DeepSeek）：默认关闭，在设置里开启并填写 Key 后才会联网 */
    val aiSettings = AiSettings(appContext)
    val deepSeek = DeepSeekClient(aiSettings)
    val ai = AiService(deepSeek, AiDao(database), appScope, appContext.getSharedPreferences("ai_usage", Context.MODE_PRIVATE)).also { it.introPrompt = { settings.aiIntroPrompt.value } }

    /** AI 识别歌词：阿里云百炼 千问语音识别，默认关闭 */
    val asrSettings = com.yang.jianyin.ai.AsrSettings(appContext)
    val qwenAsr = com.yang.jianyin.ai.QwenAsrClient(asrSettings)
    val asrCache = com.yang.jianyin.ai.AsrCache(appContext)

    /** AI 播客：DeepSeek 写剧本 + 火山引擎语音播客合成，默认关闭 */
    val aiPodcast = AiPodcast(
        context = appContext,
        settings = PodcastSettings(appContext),
        aiSettings = aiSettings,
        deepSeek = deepSeek,
        volc = VolcPodcastClient(),
        audioGen = VolcAudioGenClient(),
        tts = VolcTtsClient(),
        deepSeekTts = DeepSeekTtsClient(aiSettings),
        scope = appScope,
    )
}
