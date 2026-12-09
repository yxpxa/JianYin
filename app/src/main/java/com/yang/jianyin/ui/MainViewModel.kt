package com.yang.jianyin.ui

import android.content.IntentSender
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.yang.jianyin.AppContainer
import com.yang.jianyin.JianYinApp
import com.yang.jianyin.ai.AiConfig
import com.yang.jianyin.ai.AiIntro
import com.yang.jianyin.ai.AiPlaylistResult
import com.yang.jianyin.ai.PODCAST_NAME
import com.yang.jianyin.ai.PodcastConfig
import com.yang.jianyin.ai.PodcastStatus
import com.yang.jianyin.data.AppSettings
import com.yang.jianyin.data.PlaylistEq
import com.yang.jianyin.data.QueueSource
import com.yang.jianyin.data.SortOrder
import com.yang.jianyin.data.Track
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.yang.jianyin.library.CoverCandidate
import com.yang.jianyin.library.CoverEntry
import com.yang.jianyin.lyrics.LyricsHit
import com.yang.jianyin.lyrics.DownloadedLyrics
import com.yang.jianyin.lyrics.Lyrics
import com.yang.jianyin.library.DuplicateReport
import com.yang.jianyin.library.Folders
import com.yang.jianyin.library.MediaScan
import com.yang.jianyin.library.MusicFolder
import com.yang.jianyin.library.ScanState
import com.yang.jianyin.library.TrackDetailsLoader
import com.yang.jianyin.lyrics.AlignPoint
import com.yang.jianyin.ai.AiException
import com.yang.jianyin.lyrics.LyricSync
import com.yang.jianyin.lyrics.LyricsCandidate
import com.yang.jianyin.lyrics.LyricsResult
import com.yang.jianyin.lyrics.LyricsServer
import com.yang.jianyin.playback.PlayMode
import com.yang.jianyin.ui.components.ArtworkLoader
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.yang.jianyin.update.AppUpdate
import com.yang.jianyin.update.CheckResult
import com.yang.jianyin.update.UpdateInfo
import com.yang.jianyin.update.UpdateUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import com.yang.jianyin.ftp.FtpConnector
import com.yang.jianyin.ftp.FtpFolder
import com.yang.jianyin.ftp.FtpServer
import kotlinx.coroutines.async
import com.yang.jianyin.ai.AiService
import com.yang.jianyin.ftp.CachedSong
import com.yang.jianyin.ftp.FtpServerStore

/**
 * 全 App 共用的 ViewModel：界面上的所有操作都经过这里，再交给仓库/播放器。
 * 页面不多，用一个 ViewModel 足够，也方便各页面之间共享状态。
 */
class MainViewModel(private val c: AppContainer) : ViewModel() {

    private val library = c.library
    private val player = c.player
    private val settings = c.settings

    // ---------------- 状态 ----------------

    val tracks: StateFlow<List<Track>> = library.tracks

    /** 搜索用：手机里的歌 + FTP 上浏览过的歌 */
    val searchableTracks: StateFlow<List<Track>> get() = c.searchableTracks
    val scanState: StateFlow<ScanState> = library.scanState
    val playerState = player.state
    val playlists = library.playlists
    val playlistVersion: StateFlow<Int> = library.playlistVersion
    val sleepTimerState = c.sleepTimer.state
    val effectsState = c.audioEffects.state
    val themeMode: StateFlow<Int> = settings.themeMode
    val lyricsTreeUri: StateFlow<String?> = settings.lyricsTreeUri
    val autoShowLyrics: StateFlow<Boolean> = settings.autoShowLyrics
    val showLyricOffsetControls: StateFlow<Boolean> = settings.showLyricOffsetControls
    val karaokeLyrics: StateFlow<Boolean> = settings.karaokeLyrics
    val showTags: StateFlow<Boolean> = settings.showTags

    fun setShowTags(show: Boolean) = settings.setShowTags(show)
    val discCover: StateFlow<Boolean> = settings.discCover
    fun setDiscCover(on: Boolean) = settings.setDiscCover(on)
    val karaokeSmartAlign: StateFlow<Boolean> = settings.karaokeSmartAlign
    val onlineLyrics: StateFlow<Boolean> = settings.onlineLyrics
    val lyricsServer: StateFlow<LyricsServer> = settings.lyricsServer
    val onlineArtwork: StateFlow<Boolean> = settings.onlineArtwork
    val loudnessNormalize: StateFlow<Boolean> = settings.loudnessNormalize
    val headsetAutoplay: StateFlow<Boolean> = settings.headsetAutoplay

    /** 歌词搜索 */
    val lyricsIndexProgress get() = c.lyricsSearch.progress
    val lyricsIndexVersion get() = c.lyricsSearch.version

    suspend fun searchLyrics(query: String): List<LyricsHit> =
        c.lyricsSearch.search(query, c.searchableTracks.value.associateBy { it.id }) // 不含隐藏歌单里的歌，含 FTP 歌曲

    /** 播放键里跳动频谱条的数据 */
    val spectrum get() = c.spectrum

    // ---- 文件夹 ----
    val excludedFolders: StateFlow<Set<String>> = settings.excludedFolders

    /** 所有有歌的文件夹（平铺，按名字排序；排除的也在，标记出来） */
    val folders: StateFlow<List<MusicFolder>> = combine(library.browsableTracks, settings.excludedFolders) { list, excluded ->
        Folders.group(list, excluded)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 某个文件夹里的歌（不含子文件夹），按文件名排序 */
    fun folderTracks(path: String): List<Track> =
        library.browsableTracks.value.filter { Folders.parentOf(it) == path }.sortedWith(Folders.BY_FILE_NAME)

    fun setFolderExcluded(folder: MusicFolder, excluded: Boolean) {
        settings.setFolderExcluded(folder.path, excluded)
        toast(if (excluded) "「${folder.name}」里的歌不再出现在歌曲列表和搜索里" else "已恢复「${folder.name}」")
    }

    fun restoreExcludedFolder(path: String) = settings.setFolderExcluded(path, false)

    fun setHeadsetAutoplay(enabled: Boolean) = settings.setHeadsetAutoplay(enabled)

    val bluetoothWake: StateFlow<Boolean> = settings.bluetoothWake
    fun setBluetoothWake(enabled: Boolean) = settings.setBluetoothWake(enabled)

    val wiredControl: StateFlow<Boolean> = settings.wiredControl
    fun setWiredControl(enabled: Boolean) = settings.setWiredControl(enabled)

    val bluetoothLyrics: StateFlow<Boolean> = settings.bluetoothLyrics
    fun setBluetoothLyrics(enabled: Boolean) = settings.setBluetoothLyrics(enabled)

    // ---- FTP 音乐 ----
    val ftpServers: StateFlow<List<FtpServer>> = c.ftpServers.servers

    suspend fun saveFtpServer(server: FtpServer): Long = withContext(Dispatchers.IO) {
        val old = if (server.id != 0L) c.ftpServers.get(server.id) else null
        val id = c.ftpServers.save(server)
        // 改了名字：正在播放的来源（播放页顶部"服务器名 · 文件夹"）跟着改
        if (old != null && old.label != server.label) {
            settings.queueSource.value?.let { src ->
                val prefix = old.label + FTP_SOURCE_SEPARATOR
                if (src.label == old.label || src.label.startsWith(prefix)) {
                    settings.setQueueSource(src.copy(label = server.label + src.label.removePrefix(old.label)))
                }
            }
        }
        id
    }

    /** FTP 播放来源的名字：服务器名 · 文件夹（根目录时只有服务器名） */
    fun ftpSourceLabel(server: FtpServer, path: String): String {
        val folder = FtpServerStore.normalizePath(path).substringAfterLast('/')
        return if (folder.isEmpty()) server.label else server.label + FTP_SOURCE_SEPARATOR + folder
    }

    /** FTP 在线播放（不缓存） */
    val ftpOnlineOnly: StateFlow<Boolean> = settings.ftpOnlineOnly
    fun setFtpOnlineOnly(enabled: Boolean) {
        settings.setFtpOnlineOnly(enabled)
        toast(if (enabled) "已切换为在线播放：不再保存缓存，下一首开始生效" else "已切换为缓存播放：播放过的部分会保存在手机上")
    }

    /** 缓存里的 FTP 歌曲：歌曲（可能已不在列表里）+ 占用字节 */
    suspend fun ftpCachedSongs(): List<Pair<CachedSong, Track?>> = withContext(Dispatchers.IO) {
        val byPath = c.remoteTracks.tracks.value.values.associateBy { it.path }
        c.ftpMedia.cachedSongs().map { it to byPath[it.uri] }
    }

    /** 删除一首歌的缓存；正在播放的那首不删 */
    suspend fun removeFtpCache(song: CachedSong): Boolean {
        val playingId = playerState.value.currentTrackId
        val playing = playingId != null && playingId < 0 && c.remoteTracks.tracks.value[playingId]?.path == song.uri
        if (playing) {
            toast("这首正在播放，换一首再删除")
            return false
        }
        withContext(Dispatchers.IO) { c.ftpMedia.remove(song.key) }
        return true
    }

    fun deleteFtpServer(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            c.ftpServers.delete(id)
            c.remoteTracks.forgetServer(id)
        }
        toast("已删除服务器")
    }

    /** 测试连接：能登录并列出起始目录就算成功，返回说明文字 */
    suspend fun testFtpServer(server: FtpServer): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val client = FtpConnector.connect(server)
            try {
                val entries = FtpConnector.list(client, server.rootPath)
                val enc = client.controlEncoding
                "连接成功：起始目录有 ${entries.count { it.isDirectory }} 个文件夹、" +
                    "${entries.count { !it.isDirectory }} 个文件（文件名编码 $enc）"
            } finally {
                FtpConnector.close(client)
            }
        }
    }

    /** 浏览过的目录（秒开用，没有返回 null） */
    suspend fun cachedFtpFolder(serverId: Long, path: String): FtpFolder? =
        withContext(Dispatchers.IO) { runCatching { c.remoteTracks.cachedFolder(serverId, path) }.getOrNull() }

    /** FTP 播放缓存上限（GB） */
    val ftpCacheGb: StateFlow<Int> = settings.ftpCacheGb
    fun setFtpCacheGb(gb: Int) {
        settings.setFtpCacheGb(gb)
        viewModelScope.launch(Dispatchers.IO) { c.ftpMedia.applyLimit() }
    }

    /** 实际生效的缓存上限（字节，受手机剩余空间限制） */
    suspend fun ftpEffectiveCacheLimit(): Long = withContext(Dispatchers.IO) { c.ftpMedia.effectiveLimitBytes() }

    /** 手机存储：剩余、保留、缓存已用（字节） */
    suspend fun ftpStorage(): Triple<Long, Long, Long> = withContext(Dispatchers.IO) { c.ftpMedia.storage() }

    suspend fun browseFtp(serverId: Long, path: String): Result<FtpFolder> =
        try {
            Result.success(c.remoteTracks.browse(serverId, path))
        } catch (e: kotlinx.coroutines.CancellationException) {
            // 离开页面时协程被取消，不是刷新失败，不要提示（以前会弹"The coroutine was canceled…"）
            throw e
        } catch (e: Exception) {
            // 被包装过的取消也不算失败
            val cancel = generateSequence(e.cause) { it.cause }.firstOrNull { it is kotlinx.coroutines.CancellationException }
            if (cancel != null) throw cancel
            Result.failure(e)
        }

    /** 播放整个文件夹（含子文件夹）；[name] 是播放页顶部显示的来源名 */
    fun playFtpFolder(serverId: Long, path: String, name: String) {
        viewModelScope.launch {
            toast("正在读取文件夹…")
            runCatching { c.remoteTracks.collect(serverId, path) }
                .onSuccess { list ->
                    if (list.isEmpty()) toast("这个文件夹里没有歌曲") else playAll(list, QueueSource(name))
                }
                .onFailure { toast("读取失败：${it.message}") }
        }
    }

    /** FTP 播放缓存大小（字节） */
    suspend fun ftpCacheBytes(): Long = withContext(Dispatchers.IO) { c.ftpMedia.cacheBytes() }

    fun clearFtpCache() {
        if (playerState.value.currentTrackId?.let { it < 0 } == true) {
            toast("正在播放 FTP 歌曲，请先换一首本地歌曲再清除")
            return
        }
        viewModelScope.launch(Dispatchers.IO) { c.ftpMedia.clearCache() }
        toast("已清除 FTP 缓存")
    }

    // ---- 检查更新 ----
    private val appUpdate = AppUpdate(c.appContext)
    private val _updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()
    private var updateJob: Job? = null

    fun checkUpdate() {
        updateJob?.cancel()
        _updateState.value = UpdateUiState.Checking
        // 后台同时从 GitHub 读最新的官网地址并记住（下次直接用）；本次用记住的地址查不通时才等它
        val latestServer = viewModelScope.async {
            appUpdate.fetchServer()?.also { settings.setUpdateServer(it) }
        }
        updateJob = viewModelScope.launch {
            _updateState.value = when (val r = appUpdate.check(settings.updateServer.value) { latestServer.await() }) {
                is CheckResult.Available -> UpdateUiState.Available(r.info)
                is CheckResult.UpToDate -> UpdateUiState.UpToDate(r.latestName, r.checkedFrom)
                is CheckResult.Failed -> UpdateUiState.Failed(r.message, null)
            }
        }
    }

    fun downloadUpdate(info: UpdateInfo) {
        updateJob?.cancel()
        _updateState.value = UpdateUiState.Downloading(info, info.sources.firstOrNull()?.label.orEmpty(), 0, info.size)
        updateJob = viewModelScope.launch {
            launch { appUpdate.reportDownload(settings.updateServer.value, info, info.sources.firstOrNull()?.label.orEmpty()) }
            _updateState.value = try {
                val file = appUpdate.download(info) { label, done, total ->
                    _updateState.value = UpdateUiState.Downloading(info, label, done, total)
                }
                UpdateUiState.Downloaded(info, file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UpdateUiState.Failed("下载失败：${e.message}", info)
            }
        }
    }

    /** 安装下载好的新版；没有"安装未知应用"权限时先打开设置页（回来后再点一次安装） */
    fun installUpdate(file: java.io.File) {
        if (!appUpdate.canInstall()) {
            appUpdate.openInstallPermissionSettings()
            toast("请允许简音安装应用，返回后再点\"安装\"")
            return
        }
        runCatching { appUpdate.install(file) }.onFailure { toast("无法打开安装程序：${it.message}") }
    }

    fun dismissUpdate() {
        updateJob?.cancel()
        updateJob = null
        _updateState.value = UpdateUiState.Idle
    }

    /** 歌曲、我喜欢、歌单标签页的列表/宫格显示 */
    fun gridMode(page: String): StateFlow<Boolean> = settings.gridMode(page)
    fun setGridMode(page: String, grid: Boolean) = settings.setGridMode(page, grid)

    val spectrumEnabled: StateFlow<Boolean> = settings.spectrumEnabled
    fun setSpectrumEnabled(enabled: Boolean) = settings.setSpectrumEnabled(enabled)

    // ---- AI ----
    val aiConfig: StateFlow<AiConfig> = c.aiSettings.config
    /** 歌曲 id → 标签（AI 打的或手动改的） */
    val aiTags: StateFlow<Map<Long, List<String>>> = c.ai.tags
    /** 正在 AI 打标签的歌曲 id */
    val aiTaggingIds: StateFlow<Set<Long>> = c.ai.taggingIds

    /** 重复歌曲检查结果 */
    val duplicates: StateFlow<DuplicateReport> = library.duplicates

    /** id → 歌曲（包括曲库里隐藏的重复歌曲，歌单/我喜欢里的仍可显示和播放） */
    val trackMap: StateFlow<Map<Long, Track>> = combine(library.allTracks, c.remoteTracks.tracks) { list, remote ->
        list.associateBy { it.id } + remote // FTP 歌曲（负数 id）也在里面，歌单、我喜欢、最近播放都能显示
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val favoriteIds: StateFlow<Set<Long>> = library.favoriteIds
        .map { it.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** 我喜欢（只显示手机上还存在的歌） */
    val favoriteTracks: StateFlow<List<Track>> = combine(library.favoriteIds, trackMap) { ids, map ->
        ids.mapNotNull { map[it] }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val recentTracks: StateFlow<List<Track>> = combine(library.recentIds, trackMap) { ids, map ->
        ids.mapNotNull { map[it] }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _sortOrder = MutableStateFlow(SortOrder.fromOrdinal(settings.sortOrder))
    val sortOrder: StateFlow<SortOrder> = _sortOrder.asStateFlow()

    /** 歌曲标签页显示的列表（按当前排序方式） */
    val sortedTracks: StateFlow<List<Track>> = combine(tracks, _sortOrder) { list, order ->
        if (order == SortOrder.TITLE) list else list.sortedWith(order.comparator())
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 歌手标签页：按歌手分组，拼音首字母排列 */
    val artists: StateFlow<List<com.yang.jianyin.library.ArtistGroup>> = tracks
        .map { com.yang.jianyin.library.Artists.group(it) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _showBackgroundHint = MutableStateFlow(isHuaweiFamily() && !settings.backgroundHintDismissed)
    /** 首页是否显示"华为后台设置"提示 */
    val showBackgroundHint: StateFlow<Boolean> = _showBackgroundHint.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** 一次性提示（底部弹出的 Snackbar） */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun toast(message: String) {
        _messages.tryEmit(message)
    }

    init {
        // 播放出错（文件被删除、损坏）时的提示
        viewModelScope.launch { player.errors.collect { toast(it) } }
        // AI 播客：自动关闭、生成失败等提示
        viewModelScope.launch { c.aiPodcast.messages.collect { toast(it) } }
    }

    // ---------------- 启动与扫描 ----------------

    private var initialized = false

    /** 拿到读取音乐的权限后调用：加载数据 → 首次使用/规则升级时自动扫描 → 恢复上次播放 */
    fun onPermissionGranted() {
        if (initialized) return
        initialized = true
        viewModelScope.launch {
            player.connect()
            library.loadFromDatabase()
            runCatching { c.ai.load() }
            if (library.tracks.value.isEmpty() || settings.scanRulesVersion < AppSettings.SCAN_RULES_VERSION) {
                scanAndRemember()
            }
            restoreLastPlayed()
        }
        watchAutoTag()
    }

    /** 播放一首还没有标签的歌时，自动让 AI 打标签（设置里可关闭） */
    private fun watchAutoTag() {
        viewModelScope.launch {
            playerState
                .filter { it.isPlaying }
                .map { it.currentTrackId }
                .distinctUntilChanged()
                .collect { id ->
                    val config = aiConfig.value
                    if (id == null || !config.ready || !config.autoTag) return@collect
                    val track = trackMap.value[id] ?: return@collect
                    c.ai.autoTag(track)
                }
        }
    }

    /** 官方网站地址（和检查更新用的一致） */
    val officialSite: StateFlow<String> = settings.updateServer

    /** 最短歌曲时长（秒） */
    val minTrackSeconds: Int get() = settings.minTrackSeconds

    /** 改最短时长后马上按新规则重新整理曲库（不用重新走存储） */
    fun setMinTrackSeconds(seconds: Int) {
        if (seconds == settings.minTrackSeconds) return
        settings.minTrackSeconds = seconds
        com.yang.jianyin.library.ScanFilter.minDurationMs = seconds * 1000L
        viewModelScope.launch { scanAndRemember() }
    }

    var fullStorageScan: Boolean
        get() = settings.fullStorageScan
        set(value) { settings.fullStorageScan = value }

    /** 重新扫描：先找出系统还没收录的新歌交给系统，再同步曲库 */
    fun rescan() {
        viewModelScope.launch {
            scanAndRemember(findNew = true)
            c.lyrics.invalidate() // 顺便刷新歌词（可能新放了 .lrc 文件）
            c.lyricsSearch.refreshAll()
        }
    }

    /**
     * 扫描指定文件夹（含子文件夹）：在系统文件夹选择器里选的，适合新建的文件夹。
     * 把里面的音频文件全部交给系统重新读取，再同步曲库，并说明为什么有的没进曲库。
     */
    fun scanPickedFolder(absPath: String) {
        settings.lastScanFolder = absPath
        _lastScanFolder.value = absPath
        viewModelScope.launch {
            val name = absPath.trimEnd('/').substringAfterLast('/').ifEmpty { absPath }
            toast("正在扫描「$name」…")
            val dir = java.io.File(absPath)
            val beforeIds = library.allTracks.value.map { it.id }.toSet()
            val files = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { MediaScan.audioFilesIn(dir) }
            MediaScan.scanFiles(c.appContext, files.ifEmpty { listOf(absPath) })
            scanAndRemember()
            c.lyrics.invalidate()
            c.lyricsSearch.refreshAll()
            if (library.scanState.value is ScanState.Done) library.consumeScanState() else return@launch
            val prefix = absPath.trimEnd('/') + "/"
            val indexed = library.indexedPaths().count { it.startsWith(prefix) }
            val inLibrary = library.allTracks.value.filter { it.path.startsWith(prefix) }
            val added = inLibrary.count { it.id !in beforeIds }
            val (noMediaHere, noMediaSub) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                MediaScan.noMediaFolder(c.appContext, dir) to MediaScan.noMediaBelow(dir)
            }
            val notIndexed = (files.size - indexed).coerceAtLeast(0)
            toast(
                buildString {
                    append(
                        when {
                            files.isEmpty() -> "「$name」里没有找到音乐文件（mp3、flac、m4a 等）"
                            added > 0 -> "「$name」新增 $added 首，共 ${inLibrary.size} 首"
                            else -> "「$name」已扫描，共 ${inLibrary.size} 首"
                        },
                    )
                    if (notIndexed > 0) {
                        append("；有 $notIndexed 个音乐文件系统没有收录")
                        when {
                            noMediaHere != null -> append("：「${noMediaHere.name}」文件夹里有 .nomedia 文件，系统不收录它下面的音频，用文件管理器删掉 .nomedia 后再扫描")
                            noMediaSub.isNotEmpty() -> append("：子文件夹「${noMediaSub.joinToString("、") { it.name }}」里有 .nomedia 文件，删掉后再扫描")
                            else -> append("（系统读不了这些文件，可能文件损坏或格式不对）")
                        }
                    }
                    val filtered = indexed - inLibrary.size
                    if (filtered > 0) append("；$filtered 个被过滤（短于 ${com.yang.jianyin.library.ScanFilter.minDurationMs / 1000} 秒，或在录音、铃声等文件夹）")
                    // 和别的文件夹里完全相同的（复制过来的）会自动去重，只显示一份
                    val hidden = library.duplicates.value.hiddenIds
                    val dup = inLibrary.count { it.id in hidden }
                    if (dup > 0) append("；其中 $dup 首和别的文件夹里的完全相同或同名，按重复歌曲隐藏了（设置 › 音乐库 › 重复歌曲 可以改）")
                },
            )
        }
    }

    private val _lastScanFolder = MutableStateFlow(settings.lastScanFolder)
    /** 上次"扫描指定文件夹"扫的文件夹 */
    val lastScanFolder: StateFlow<String?> = _lastScanFolder.asStateFlow()

    /** 文件夹浏览：这个文件夹里系统已收录了几个音频（直接在这个文件夹里的） */
    suspend fun indexedCountIn(dir: String): Int {
        val prefix = dir.trimEnd('/') + "/"
        return library.indexedPaths().count { it.startsWith(prefix) && it.indexOf('/', prefix.length) < 0 }
    }

    /**
     * 重新扫描某个文件夹：先让系统媒体库重新读取这个文件夹（新放进去、改过标签的歌），再同步曲库。
     * 刚拷进手机的歌，系统有时不会马上收录，用这个可以立即看到。
     */
    fun rescanFolder(folder: MusicFolder) {
        viewModelScope.launch {
            val before = folder.trackCount
            MediaScan.scanFolder(c.appContext, folder.path)
            scanAndRemember()
            c.lyrics.invalidate()
            c.lyricsSearch.refreshAll()
            // 用下面这条针对文件夹的提示代替整库扫描的提示；扫描失败时保留失败提示
            if (library.scanState.value is ScanState.Done) library.consumeScanState() else return@launch
            val after = library.browsableTracks.value.count { Folders.parentOf(it) == folder.path }
            toast(
                when {
                    after > before -> "「${folder.name}」新增 ${after - before} 首，共 $after 首"
                    after < before -> "「${folder.name}」现在有 $after 首（少了 ${before - after} 首）"
                    else -> "「${folder.name}」已重新扫描，共 $after 首"
                },
            )
        }
    }

    private suspend fun scanAndRemember(findNew: Boolean = false) {
        library.scan(findNew)
        if (library.scanState.value is ScanState.Done) {
            settings.scanRulesVersion = AppSettings.SCAN_RULES_VERSION
        }
    }

    // ---------------- 重复歌曲 ----------------

    /** 同名歌曲：保留 keptPath 这首（"*" = 全部保留，null = 撤销选择） */
    fun setDuplicateChoice(groupKey: String, keptPath: String?) {
        viewModelScope.launch { library.setDuplicateChoice(groupKey, keptPath) }
    }

    /**
     * 删除歌曲文件：Android 11 及以上返回系统的删除确认请求（由界面弹出系统对话框，用户确认后才删除）；
     * 更早的系统不支持，返回 null（界面提示到文件管理里删除）。
     */
    fun deleteFilesRequest(tracks: List<Track>): IntentSender? {
        if (tracks.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return MediaStore.createDeleteRequest(c.appContext.contentResolver, tracks.map { it.contentUri }).intentSender
    }

    /** 系统删除对话框返回后调用：确认删除了就重新扫描 */
    fun onFilesDeleted(deleted: Boolean) {
        if (!deleted) return
        viewModelScope.launch {
            scanAndRemember()
            toast("已删除")
        }
    }

    fun consumeScanState() = library.consumeScanState()

    /** 手机里的歌 + FTP 上的歌 */
    private fun allTrackMap(): Map<Long, Track> =
        library.allTracks.value.associateBy { it.id } + c.remoteTracks.tracks.value

    private suspend fun restoreLastPlayed() {
        val id = settings.lastTrackId
        if (id == AppSettings.NONE) return
        // 队列里有 FTP 歌曲：等 FTP 歌曲列表读完（最多 3 秒）
        if (id < 0 || settings.lastQueue.any { it < 0 }) {
            withTimeoutOrNull(3_000) { c.remoteTracks.loaded.first { it } }
        }
        // 优先恢复上次保存的播放队列（含"下一首播放"、手动加入/移除的歌）；已删除的歌跳过
        val saved = settings.lastQueue
        if (saved.isNotEmpty()) {
            val all = allTrackMap()
            val queue = saved.mapNotNull { all[it] }
            val index = queue.indexOfFirst { it.id == id }
            if (index >= 0) {
                player.restore(queue, index, settings.lastPositionMs)
                return
            }
        }
        // 按上次的播放来源恢复播放列表（歌单、我喜欢），这样顶部显示的来源和实际列表一致
        val all = allTrackMap()
        val source = settings.queueSource.value
        val list = when {
            source?.isPlaylist == true -> library.playlistTrackIds(source.playlistId).mapNotNull { all[it] }
            source == QueueSource.FAVORITES -> library.favoriteIds.value.mapNotNull { all[it] }
            else -> null
        }?.takeIf { l -> l.any { it.id == id } } ?: tracks.value.also {
            if (source != null && source != QueueSource.ALL) settings.setQueueSource(QueueSource.ALL)
        }
        val index = list.indexOfFirst { it.id == id }
        if (index >= 0) {
            player.restore(list, index, settings.lastPositionMs)
        } else {
            // 上次播的是曲库里隐藏的重复歌曲（比如从歌单里播的）：只恢复这一首
            all[id]?.let { player.restore(listOf(it), 0, settings.lastPositionMs) }
        }
    }

    // ---------------- 播放控制 ----------------

    /** 当前播放列表来自哪里（播放页顶部、通知栏显示） */
    val queueSource: StateFlow<QueueSource?> = settings.queueSource

    /** 记下播放来源；来自歌单时应用歌单指定的均衡器 */
    private fun setSource(source: QueueSource?) {
        settings.setQueueSource(source)
        c.audioEffects.refreshOverride()
    }

    /** 以 [list] 为播放队列，从 [track] 开始播放 */
    fun play(track: Track, list: List<Track>, source: QueueSource? = null) {
        val index = list.indexOfFirst { it.id == track.id }
        if (index >= 0) {
            setSource(source)
            player.playQueue(list, index)
        }
    }

    /** 随机播放整个列表：切到随机模式，从随机一首开始 */
    fun shuffleAll(list: List<Track>, source: QueueSource? = null) {
        if (list.isEmpty()) return
        setSource(source)
        player.setPlayMode(PlayMode.SHUFFLE)
        player.playQueue(list, list.indices.random())
    }

    /** 播放整个列表（随机模式下从随机一首开始） */
    fun playAll(list: List<Track>, source: QueueSource? = null) {
        if (list.isEmpty()) return
        setSource(source)
        val start = if (playerState.value.playMode == PlayMode.SHUFFLE) list.indices.random() else 0
        player.playQueue(list, start)
    }

    /** 播放整个歌单：清空当前队列，换成这个歌单 */
    fun playPlaylist(playlistId: Long, name: String) {
        viewModelScope.launch {
            val list = playlistTracks(playlistId)
            if (list.isEmpty()) {
                toast("歌单「$name」是空的")
            } else {
                playAll(list, QueueSource.playlist(playlistId, name))
            }
        }
    }

    /** 正在播放的歌单上一次的内容（歌单 id 和歌曲 id），用来判断歌单改了什么 */
    private var syncedPlaylist: Pair<Long, List<Long>>? = null

    init {
        watchPlayingPlaylist()
    }

    /**
     * 正在播放的是某个歌单时，歌单一改（加歌、删歌、排序），播放队列跟着同步，正在播放的这首不中断
     */
    private fun watchPlayingPlaylist() {
        viewModelScope.launch {
            combine(library.playlistVersion, settings.queueSource, trackMap) { _, source, _ -> source }
                .collect { source ->
                    if (source?.isPlaylist != true) {
                        syncedPlaylist = null
                        return@collect
                    }
                    // 歌单被删了：保留当前队列，不同步
                    if (library.playlists.value.none { it.id == source.playlistId }) return@collect
                    val list = playlistTracks(source.playlistId)
                    val ids = list.map { it.id }
                    val prev = syncedPlaylist
                    syncedPlaylist = source.playlistId to ids
                    // 刚开始播放这个歌单（队列已经是它）：只记下内容
                    if (prev == null || prev.first != source.playlistId || prev.second == ids) return@collect
                    player.syncWithList(list, prev.second.toSet())
                }
        }
    }

    // ---- 歌单指定的均衡器 ----

    fun playlistEq(playlistId: Long): PlaylistEq = settings.playlistEq(playlistId)

    fun setPlaylistEq(playlistId: Long, eq: PlaylistEq) {
        settings.setPlaylistEq(playlistId, eq)
        c.audioEffects.refreshOverride() // 正在播放这个歌单时立即生效
        toast(if (eq is PlaylistEq.FollowGlobal) "这个歌单使用全局均衡器设置" else "已为这个歌单设置均衡器")
    }

    /** 取消当前生效的单曲/歌单均衡器（均衡器页顶部按钮） */
    fun clearActiveEq() {
        c.audioEffects.clearActiveOverride()?.let { toast(it) }
    }

    // ---- 单曲指定的均衡器（优先级最高） ----

    fun trackEq(trackId: Long): PlaylistEq = settings.trackEq(trackId)

    fun setTrackEq(trackId: Long, eq: PlaylistEq) {
        settings.setTrackEq(trackId, eq)
        c.audioEffects.refreshOverride() // 正在播放这首时立即生效
        toast(if (eq is PlaylistEq.FollowGlobal) "这首歌不再单独指定均衡器" else "已为这首歌单独指定均衡器")
    }

    /** 当前全局均衡器的频段和低音（"保存当前设置"给歌单用） */
    fun currentEqSnapshot(): PlaylistEq.Custom? {
        val st = effectsState.value
        if (!st.available) return null
        return PlaylistEq.Custom(st.bands.map { it.levelMb }, st.bassStrength)
    }

    // ---------------- 播放队列 ----------------

    val queue = player.queue

    fun playQueueItem(index: Int) = player.playQueueItem(index)

    fun removeQueueItem(index: Int) = player.removeQueueItem(index)

    fun playNext(track: Track) {
        val service = c.servicePlayer
        if (service != null && service.shuffleModeEnabled && service.mediaItemCount > 0) {
            // 随机模式：直接改随机顺序，保证真的是下一首
            com.yang.jianyin.playback.ShufflePlayNext.insert(service, track)
        } else {
            player.playNext(track)
        }
        toast("「${track.title}」将在下一首播放")
    }

    fun addToQueue(track: Track) {
        player.addToQueue(track)
        toast("已添加到播放队列")
    }

    fun togglePlay() {
        if (!playerState.value.hasMedia) {
            tracks.value.takeIf { it.isNotEmpty() }?.let { player.playQueue(it, 0) }
        } else {
            player.togglePlayPause()
        }
    }

    fun next() = player.next()
    fun previous() = player.previous()
    fun seekTo(positionMs: Long) = player.seekTo(positionMs)
    fun setPlayMode(mode: PlayMode) = player.setPlayMode(mode)
    fun currentPositionMs(): Long = player.currentPositionMs()

    // ---------------- 排序 / 主题 ----------------

    fun setSortOrder(order: SortOrder) {
        settings.sortOrder = order.ordinal
        _sortOrder.value = order
    }

    fun setThemeMode(mode: Int) = settings.setThemeMode(mode)

    fun dismissBackgroundHint() {
        settings.backgroundHintDismissed = true
        _showBackgroundHint.value = false
    }

    // ---------------- 我喜欢 / 最近播放 ----------------

    fun toggleFavorite(trackId: Long) {
        val wasFavorite = trackId in favoriteIds.value
        library.toggleFavorite(trackId)
        toast(if (wasFavorite) "已取消喜欢" else "已添加到我喜欢")
    }

    fun clearHistory() {
        library.clearHistory()
        toast("已清空最近播放")
    }

    // ---------------- 歌单 ----------------

    fun createPlaylist(name: String, trackIds: List<Long> = emptyList()) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            library.createPlaylist(clean, trackIds)
            toast(if (trackIds.isEmpty()) "已新建歌单「$clean」" else "已新建歌单「$clean」并添加 ${trackIds.size} 首")
        }
    }

    fun addToPlaylist(playlistId: Long, trackIds: List<Long>) {
        viewModelScope.launch {
            val added = library.addToPlaylist(playlistId, trackIds)
            toast(if (added > 0) "已添加 $added 首到歌单" else "歌曲已经在这个歌单里了")
        }
    }

    fun removeFromPlaylist(playlistId: Long, trackId: Long) = library.removeFromPlaylist(playlistId, trackId)

    /** 保存拖动排序后的歌单顺序 */
    fun reorderPlaylists(orderedIds: List<Long>) = library.reorderPlaylists(orderedIds)

    fun reorderPlaylist(playlistId: Long, orderedIds: List<Long>) {
        library.reorderPlaylist(playlistId, orderedIds)
        toast("已保存歌单顺序")
    }

    /** 歌单里的歌是否在歌曲库（歌曲列表、搜索）中隐藏 */
    fun setPlaylistHidden(playlistId: Long, hidden: Boolean) {
        library.setPlaylistHidden(playlistId, hidden)
        toast(if (hidden) "这个歌单里的歌不再出现在歌曲列表和搜索中" else "这个歌单里的歌恢复在歌曲列表中显示")
    }

    fun renamePlaylist(playlistId: Long, name: String) {
        val clean = name.trim()
        if (clean.isNotEmpty()) library.renamePlaylist(playlistId, clean)
    }

    fun deletePlaylist(playlistId: Long) {
        library.deletePlaylist(playlistId)
        toast("已删除歌单")
    }

    /** 歌单里的歌（只返回手机上还存在的） */
    suspend fun playlistTracks(playlistId: Long): List<Track> {
        val map = trackMap.value
        return library.playlistTrackIds(playlistId).mapNotNull { map[it] }
    }

    // ---------------- 睡眠定时器 ----------------

    fun startSleepTimer(minutes: Int) {
        c.sleepTimer.start(minutes)
        toast("${com.yang.jianyin.ui.components.sleepMinutesLabel(minutes)}后停止播放")
    }

    /** 睡眠定时"自定义"上次选的分钟数 */
    val sleepCustomMinutes: Int get() = settings.sleepCustomMinutes

    /** 自定义时长开始定时，并记住这次的时长 */
    fun startCustomSleepTimer(minutes: Int) {
        settings.sleepCustomMinutes = minutes
        startSleepTimer(minutes)
    }

    fun stopAfterCurrentSong() {
        c.sleepTimer.stopAfterCurrentSong()
        toast("播完当前歌曲后停止")
    }

    fun cancelSleepTimer() {
        c.sleepTimer.cancel()
        toast("已取消睡眠定时")
    }

    // ---------------- 均衡器 ----------------

    fun setEqEnabled(enabled: Boolean) = c.audioEffects.setEnabled(enabled)
    fun setEqBand(band: Int, levelMb: Int) = c.audioEffects.setBandLevel(band, levelMb)
    fun useEqPreset(index: Int) = c.audioEffects.usePreset(index)
    fun setBassStrength(strength: Int) = c.audioEffects.setBassStrength(strength)
    fun resetEq() = c.audioEffects.reset()

    // ---------------- 歌词 ----------------

    /** 加载歌词：先本地，找不到再在线搜索（设置里可关闭），在线找到的自动保存到本地 */
    suspend fun loadLyrics(trackId: Long): LyricsResult {
        // 直接查最新的曲库（刚修改过歌曲信息时 trackMap 可能还没来得及更新）
        val track = library.allTracks.value.firstOrNull { it.id == trackId } ?: c.remoteTracks.tracks.value[trackId]
            ?: trackMap.value[trackId]
            ?: return LyricsResult.NOT_FOUND
        return c.lyrics.load(track)
    }

    /** 删除这首歌从网上下载的歌词（歌词不对时） */
    fun deleteDownloadedLyrics(trackId: Long, onDone: () -> Unit) {
        val track = trackMap.value[trackId] ?: return
        viewModelScope.launch {
            c.lyrics.deleteDownloaded(track)
            toast("已删除这首歌的网络歌词")
            onDone()
        }
    }

    fun setOnlineLyrics(enabled: Boolean) {
        settings.setOnlineLyrics(enabled)
        if (enabled) c.lyrics.invalidate() // 让之前"没找到"的歌重新尝试
    }

    fun setLyricsServer(server: LyricsServer) {
        if (server == lyricsServer.value) return
        settings.setLyricsServer(server)
        viewModelScope.launch {
            c.lyrics.onServerChanged()
            toast("歌词服务器：${server.label}")
        }
    }

    // ---- 已下载的封面和歌词 ----

    suspend fun downloadedCovers(): List<CoverEntry> =
        withContext(Dispatchers.IO) { c.onlineArtwork.listEntries(library.allTracks.value) }

    fun deleteCover(entry: CoverEntry, onDone: () -> Unit) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { c.onlineArtwork.deleteEntry(entry) }
            entry.track?.let { ArtworkLoader.invalidateTrack(it.id) } ?: ArtworkLoader.invalidate()
            toast("已删除这张封面")
            onDone()
        }
    }

    suspend fun downloadedLyricsList(): List<DownloadedLyrics> = c.lyrics.listDownloaded(library.allTracks.value)

    suspend fun readDownloadedLyrics(key: String): Lyrics? = c.lyrics.readByKey(key)

    fun deleteLyricsEntry(entry: DownloadedLyrics, onDone: () -> Unit) {
        viewModelScope.launch {
            val track = entry.track
            if (track != null) c.lyrics.deleteDownloaded(track) else c.lyrics.deleteByKey(entry.key)
            toast("已删除这份歌词")
            onDone()
        }
    }

    // ---- 修改歌词（改错别字） ----

    /** 保存修改后的歌词（单独保存，优先级最高，不改动原来的歌词文件） */
    fun saveEditedLyrics(trackId: Long, lyrics: Lyrics, onDone: () -> Unit) {
        val track = trackMap.value[trackId] ?: return
        viewModelScope.launch {
            c.lyrics.saveEdited(track, lyrics)
            toast("歌词已保存")
            onDone()
        }
    }

    /** 保存修改后的歌词原文（含标签、开头说明，可改时间、增删行） */
    fun saveEditedLyricsRaw(trackId: Long, text: String, onDone: () -> Unit) {
        val track = trackMap.value[trackId] ?: run {
            toast("找不到这首歌（可能已被删除或曲库正在刷新），没有保存")
            return
        }
        viewModelScope.launch {
            val result = c.lyrics.saveEditedRaw(track, text)
            if (result == null) {
                toast("没有找到带时间的歌词行（格式如 [01:23.45]歌词），没有保存")
            } else {
                toast("歌词已保存")
                onDone()
            }
        }
    }

    suspend fun readDownloadedLyricsRaw(key: String): String? = c.lyrics.readRawByKey(key)

    /** 撤销修改，恢复为原来的歌词 */
    fun removeEditedLyrics(trackId: Long, onDone: () -> Unit) {
        val track = trackMap.value[trackId] ?: return
        viewModelScope.launch {
            c.lyrics.removeEdited(track)
            toast("已恢复原来的歌词")
            onDone()
        }
    }

    // ---- 音量均衡 ----

    fun setLoudnessNormalize(enabled: Boolean) {
        settings.setLoudnessNormalize(enabled)
        c.loudness.onTrackChanged() // 立即对当前这首生效
    }

    // ---- 在线封面 ----

    /** "更换封面"：在多个服务器上搜索候选（失败抛出异常，信息可直接显示） */
    suspend fun searchCovers(title: String, artist: String): List<CoverCandidate> =
        withContext(Dispatchers.IO) { c.onlineArtwork.searchCandidates(title, artist) }

    /** 下载预览小图（"更换封面"列表用） */
    suspend fun loadCoverPreview(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = c.onlineArtwork.download(url)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }

    /** 用选中的网络图片作为这首歌的封面 */
    fun setCoverFromCandidate(trackId: Long, candidate: CoverCandidate, onDone: () -> Unit) {
        val track = trackMap.value[trackId] ?: return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { c.onlineArtwork.saveCustomFromUrl(track, candidate.imageUrl) }.isSuccess
            }
            if (ok) ArtworkLoader.invalidateTrack(trackId)
            toast(if (ok) "已更换封面" else "图片下载失败，换一张试试")
            onDone()
        }
    }

    /** 用相册里的图片作为这首歌的封面 */
    fun setCoverFromUri(trackId: Long, uri: Uri, onDone: () -> Unit) {
        val track = trackMap.value[trackId] ?: return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { c.onlineArtwork.saveCustomFromUri(track, uri) }.isSuccess
            }
            if (ok) ArtworkLoader.invalidateTrack(trackId)
            toast(if (ok) "已更换封面" else "这张图片无法使用")
            onDone()
        }
    }

    /** 这首歌是否有手动设置的封面 */
    suspend fun hasCustomCover(trackId: Long): Boolean {
        val track = trackMap.value[trackId] ?: return false
        return withContext(Dispatchers.IO) { c.onlineArtwork.customFile(track) != null }
    }

    /** 删除手动设置的封面，恢复默认 */
    fun removeCustomCover(trackId: Long, onDone: () -> Unit) {
        val track = trackMap.value[trackId] ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { c.onlineArtwork.removeCustom(track) }
            ArtworkLoader.invalidateTrack(trackId)
            toast("已恢复默认封面")
            onDone()
        }
    }

    fun setOnlineArtwork(enabled: Boolean) = settings.setOnlineArtwork(enabled)

    suspend fun downloadedArtworkCount(): Int = withContext(Dispatchers.IO) { c.onlineArtwork.downloadedCount() }

    fun clearDownloadedArtwork(onDone: () -> Unit = {}) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { c.onlineArtwork.clear() }
            ArtworkLoader.invalidate()
            toast("已清除下载的封面")
            onDone()
        }
    }

    suspend fun downloadedLyricsCount(): Int = c.lyrics.downloadedCount()

    fun clearDownloadedLyrics(onDone: () -> Unit = {}) {
        viewModelScope.launch {
            c.lyrics.clearDownloaded()
            toast("已清除下载的歌词")
            onDone()
        }
    }

    fun setAutoShowLyrics(enabled: Boolean) = settings.setAutoShowLyrics(enabled)

    fun setShowLyricOffsetControls(show: Boolean) = settings.setShowLyricOffsetControls(show)

    fun setKaraokeLyrics(enabled: Boolean) {
        settings.setKaraokeLyrics(enabled)
        toast(if (enabled) "卡拉OK 逐字效果已打开" else "已切回普通歌词")
    }

    fun setKaraokeSmartAlign(enabled: Boolean) = settings.setKaraokeSmartAlign(enabled)

    /**
     * 卡拉OK 智能对齐用的人声曲线：本机解码分析（不联网），结果缓存，同一首歌只分析一次。
     * FTP 上的歌不分析（要整首下载），返回 null 时卡拉OK 按字数估计。
     */
    suspend fun vocalOnsets(track: Track): com.yang.jianyin.lyrics.VocalOnsets? {
        if (track.id < 0) return null
        val key = "${track.path}|${track.size}|${track.dateModified}"
        return com.yang.jianyin.lyrics.VocalOnsetAnalyzer.load(c.appContext, track.contentUri, key)
    }

    // ---- 歌词对齐 ----

    fun lyricSync(trackId: Long): LyricSync = settings.lyricSync(trackId)

    fun setLyricSync(trackId: Long, sync: LyricSync) = settings.setLyricSync(trackId, sync)

    /** 上一次"点一句对齐"的点（两点对齐时作为第一点） */
    fun lyricAnchor(trackId: Long): AlignPoint? = settings.lyricAnchor(trackId)

    /** 点一句对齐：这句（歌词时间 lyricTimeMs）是在 positionMs 时唱的。返回新的对齐设置 */
    fun alignLyricLine(trackId: Long, lyricTimeMs: Long, positionMs: Long): LyricSync {
        val sync = LyricSync.alignOne(settings.lyricSync(trackId), lyricTimeMs, positionMs)
        settings.setLyricSync(trackId, sync)
        settings.setLyricAnchor(trackId, AlignPoint(lyricTimeMs, positionMs))
        return sync
    }

    /**
     * 两点对齐：用上一次对齐的那句 + 这一句，同时校正速度和平移。
     * 两点太近或结果不合理时返回 null（界面提示），不改动当前设置。
     */
    fun alignLyricTwoPoints(trackId: Long, lyricTimeMs: Long, positionMs: Long): LyricSync? {
        val first = settings.lyricAnchor(trackId) ?: return null
        val sync = LyricSync.alignTwo(first.lyricTimeMs, first.positionMs, lyricTimeMs, positionMs) ?: return null
        settings.setLyricSync(trackId, sync)
        settings.setLyricAnchor(trackId, AlignPoint(lyricTimeMs, positionMs))
        return sync
    }

    /** 恢复为不调整 */
    fun resetLyricSync(trackId: Long) {
        settings.setLyricSync(trackId, LyricSync())
        settings.setLyricAnchor(trackId, null)
    }

    // ---- 换一份歌词 ----

    /** 在两个歌词服务器上搜索候选（失败抛出异常，信息可直接显示） */
    suspend fun searchLyricsCandidates(trackId: Long, title: String, artist: String?): List<LyricsCandidate> {
        val track = trackMap.value[trackId] ?: return emptyList()
        return c.lyrics.searchCandidates(track, title, artist)
    }

    /** 选用一份歌词：保存到本地，同时清除这首歌之前的对齐调整（换了歌词，旧的调整不再适用） */
    fun useLyricsCandidate(trackId: Long, candidate: LyricsCandidate, onDone: () -> Unit) {
        val track = trackMap.value[trackId] ?: return
        viewModelScope.launch {
            try {
                c.lyrics.useCandidate(track, candidate)
                resetLyricSync(trackId)
                toast("已换成这份歌词")
            } catch (e: Exception) {
                toast("保存失败：${e.message ?: e.javaClass.simpleName}")
            }
            onDone()
        }
    }

    // ---- 从视频提取音频 ----

    /** 曲库里已有、能直接写入的文件夹，按歌曲数从多到少 */
    fun extractFolderChoices(): List<Pair<com.yang.jianyin.library.SaveTarget.MediaFolder, Int>> =
        library.allTracks.value.asSequence()
            .filter { !it.isRemote }
            .groupingBy { Folders.parentOf(it) }
            .eachCount()
            .mapNotNull { (folder, n) -> com.yang.jianyin.library.SaveTarget.relativeOf(folder)?.let { com.yang.jianyin.library.SaveTarget.MediaFolder(it) to n } }
            .sortedByDescending { it.second }

    /** 当前的保存位置：设置过就用设置的（文件夹授权失效时退回自动），否则自动选曲库里歌最多的文件夹，都没有就用 Music */
    fun extractTarget(): com.yang.jianyin.library.SaveTarget {
        val saved = com.yang.jianyin.library.SaveTarget.decode(settings.extractTarget)
        if (saved is com.yang.jianyin.library.SaveTarget.MediaFolder) return saved
        if (saved is com.yang.jianyin.library.SaveTarget.Tree) {
            val granted = c.appContext.contentResolver.persistedUriPermissions.any { it.uri == saved.uri && it.isWritePermission }
            if (granted) return saved
        }
        return extractFolderChoices().firstOrNull()?.first ?: com.yang.jianyin.library.SaveTarget.MediaFolder("Music/")
    }

    /** 是否是自动选的保存位置 */
    val extractTargetIsAuto: Boolean get() = settings.extractTarget == null

    /** 设置保存位置；null = 自动 */
    fun setExtractTarget(target: com.yang.jianyin.library.SaveTarget?) {
        settings.extractTarget = target?.encode()
    }

    val extractLastArtist: String get() = settings.extractArtist
    val extractLastPlaylistId: Long get() = settings.extractPlaylistId
    val extractCover: Boolean get() = settings.extractCover

    suspend fun videoInfo(uri: Uri): com.yang.jianyin.library.VideoAudioExtractor.VideoInfo =
        com.yang.jianyin.library.VideoAudioExtractor.info(c.appContext, uri)

    /** 一个要提取的视频 */
    class ExtractItem(val uri: Uri, val title: String, val artist: String, val durationMs: Long, val coverMs: Long = -1L)

    /** 提取结果 */
    class ExtractSummary(val saved: Int, val failed: List<String>, val playlistName: String?, val folder: String)

    /**
     * 提取音频：逐个保存为 .m4a → 标记为有声内容并记下标题、作者 → 让系统媒体库读取 → 同步曲库 →
     * 截取视频画面当封面 → 加入歌单。[onProgress]：第几个、这一个的进度 0～1。
     */
    suspend fun extractAudio(
        items: List<ExtractItem>,
        target: com.yang.jianyin.library.SaveTarget,
        playlistId: Long,
        newPlaylistName: String?,
        cover: Boolean,
        onProgress: (Int, Float) -> Unit,
    ): ExtractSummary {
        val ctx = c.appContext
        val savedPaths = ArrayList<String>()
        val covers = HashMap<String, android.graphics.Bitmap>()
        val failed = ArrayList<String>()
        var saved = 0
        for ((i, item) in items.withIndex()) {
            onProgress(i, 0f)
            try {
                val r = com.yang.jianyin.library.VideoAudioExtractor.extract(
                    ctx, item.uri, target, item.title, item.artist.ifBlank { null },
                ) { p -> viewModelScope.launch { onProgress(i, p) } }
                saved++
                val path = r.path ?: continue
                savedPaths += path
                library.presetOverride(
                    path,
                    com.yang.jianyin.data.TrackOverride(
                        title = item.title.trim().ifEmpty { null },
                        artist = item.artist.trim().ifEmpty { null },
                        spoken = true,
                    ),
                )
                if (cover) {
                    com.yang.jianyin.library.VideoAudioExtractor.coverFrame(ctx, item.uri, item.durationMs, item.coverMs)?.let { covers[path] = it }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                failed += "${item.title}：${e.message ?: e.javaClass.simpleName}"
            }
        }
        settings.extractArtist = items.firstOrNull()?.artist?.trim().orEmpty()
        settings.extractCover = cover

        var playlistName: String? = null
        if (savedPaths.isNotEmpty()) {
            MediaScan.scanFiles(ctx, savedPaths)
            scanAndRemember()
            if (library.scanState.value is ScanState.Done) library.consumeScanState()
            val byPath = library.allTracks.value.associateBy { it.path }
            val tracks = savedPaths.mapNotNull { byPath[it] }
            // 封面
            for (t in tracks) {
                val bmp = covers[t.path] ?: continue
                withContext(Dispatchers.IO) { runCatching { c.onlineArtwork.saveCustomBitmap(t, bmp) } }
                ArtworkLoader.invalidateTrack(t.id)
            }
            // 歌单
            val ids = tracks.map { it.id }
            if (ids.isNotEmpty()) {
                when {
                    !newPlaylistName.isNullOrBlank() -> {
                        val id = library.createPlaylist(newPlaylistName.trim(), ids)
                        settings.extractPlaylistId = id
                        playlistName = newPlaylistName.trim()
                    }
                    playlistId >= 0 -> {
                        library.addToPlaylist(playlistId, ids)
                        settings.extractPlaylistId = playlistId
                        playlistName = playlists.value.firstOrNull { it.id == playlistId }?.name
                    }
                    else -> settings.extractPlaylistId = -1L
                }
            }
        }
        return ExtractSummary(saved, failed, playlistName, target.label)
    }

    // ---- AI 识别歌词（阿里云百炼 千问语音识别） ----

    val asrConfig: StateFlow<com.yang.jianyin.ai.AsrConfig> = c.asrSettings.config

    fun updateAsrConfig(transform: (com.yang.jianyin.ai.AsrConfig) -> com.yang.jianyin.ai.AsrConfig) = c.asrSettings.update(transform)

    /** 核对结果 + 这次的识别秒数 */
    class AiCheckOutcome(val result: com.yang.jianyin.lyrics.AiLyrics.CheckResult, val seconds: Double)

    /**
     * 核对歌词：截取 30 秒（[fromMs] 为 null 时自动选人声最多的一段）交给 AI 识别，和现在的歌词比对。
     * [onStage] 报告进度（主线程）。失败抛出 AiException / 其他异常。
     */
    suspend fun aiCheckLyrics(
        track: Track,
        lyrics: com.yang.jianyin.lyrics.Lyrics?,
        sync: LyricSync,
        fromMs: Long?,
        onStage: (String) -> Unit,
    ): AiCheckOutcome {
        if (track.id < 0) throw AiException("FTP 上的歌暂不支持 AI 识别歌词")
        val clip = com.yang.jianyin.lyrics.AiLyrics.CLIP_MS
        val start = if (fromMs != null) {
            fromMs.coerceIn(0L, (track.durationMs - clip).coerceAtLeast(0L))
        } else {
            onStage("找人声最多的一段…")
            val onsets = runCatching { vocalOnsets(track) }.getOrNull()
            com.yang.jianyin.lyrics.AiLyrics.pickClip(track.durationMs, onsets)
        }
        onStage("截取 ${formatMmSs(start)} 起的 30 秒…")
        val wav = com.yang.jianyin.lyrics.AudioDecode.wav16k(c.appContext, track.contentUri, start, clip)
        onStage("上传并识别这一段…")
        val hint = listOfNotNull(track.title.takeIf { it.isNotBlank() }, track.artist?.takeIf { it.isNotBlank() }).joinToString(" ")
        val r = c.qwenAsr.recognizeShort(wav, context = "这是一首歌曲的片段，请识别歌词。文件名：$hint")
        c.asrSettings.addUsage(r.seconds, 0)
        return AiCheckOutcome(com.yang.jianyin.lyrics.AiLyrics.check(r.value, lyrics, start, sync::lyricTimeAt), r.seconds)
    }

    /** 一份候选歌词 + 和识别文字的相似度 */
    class AiLyricsCandidate(val candidate: LyricsCandidate, val similarity: Float)

    /**
     * 找正确的歌词：有 DeepSeek 时先让它根据识别出的歌词判断歌名歌手，再到歌词服务器搜索；
     * 同时也用现在的歌名搜一次。所有候选按和识别文字的相似度排序。返回候选和 DeepSeek 消耗的 tokens。
     */
    suspend fun aiFindLyrics(track: Track, transcript: String, onStage: (String) -> Unit): Pair<List<AiLyricsCandidate>, com.yang.jianyin.ai.AiUsage?> {
        val queries = LinkedHashSet<Pair<String, String?>>()
        var usage: com.yang.jianyin.ai.AiUsage? = null
        if (aiConfig.value.ready) {
            onStage("AI 判断是哪一首歌…")
            runCatching {
                val (json, u) = c.deepSeek.chatJsonWithUsage(
                    system = "你是熟悉华语和欧美流行音乐的助手。根据一段语音识别出的歌词（可能有错别字），判断它出自哪首歌。" +
                        "只返回 JSON：{\"songs\":[{\"title\":\"歌名\",\"artist\":\"歌手\"}]}，按可能性从高到低，最多 3 首；" +
                        "完全判断不出时 songs 为空数组。不要编造。",
                    user = "识别出的歌词：$transcript\n文件名里的歌名：${track.title}\n文件里的歌手：${track.artist.orEmpty()}",
                    maxTokens = 300,
                    temperature = 0.2,
                )
                usage = u
                u?.let { c.asrSettings.addUsage(0.0, it.totalTokens) }
                val arr = json.optJSONArray("songs")
                for (i in 0 until (arr?.length() ?: 0)) {
                    val o = arr!!.optJSONObject(i) ?: continue
                    val title = o.optString("title").trim()
                    if (title.isNotEmpty()) queries += title to o.optString("artist").trim().ifEmpty { null }
                }
            }
        }
        queries += track.title to track.artist
        val seen = HashSet<String>()
        val result = ArrayList<AiLyricsCandidate>()
        for ((title, artist) in queries) {
            onStage("搜索《$title》…")
            val list = runCatching { c.lyrics.searchCandidates(track, title, artist) }.getOrDefault(emptyList())
            for (cand in list) {
                val key = cand.provider + "|" + cand.title + "|" + cand.artist + "|" + cand.lrc.length
                if (!seen.add(key)) continue
                val text = cand.lyrics?.lines?.joinToString("") { it.text }.orEmpty()
                result += AiLyricsCandidate(cand, com.yang.jianyin.lyrics.AiLyrics.similarity(transcript, text))
            }
        }
        return result.sortedByDescending { it.similarity } to usage
    }

    /** 整首识别的结果（还没保存）+ 识别秒数；fromCache = 用的是上次的结果，没有收费 */
    class AiSongOutcome(val lyrics: com.yang.jianyin.lyrics.Lyrics, val seconds: Double, val fromCache: Boolean)

    private fun asrKey(track: Track) = "${track.path}|${track.size}|${track.dateModified}"

    /** 这首歌整首识别过（有保存的结果，可以不收费直接用） */
    fun hasAiSongResult(track: Track): Boolean = track.id > 0 && c.asrCache.hasResult(asrKey(track))

    /**
     * 整首识别，返回带逐字时间的歌词（不保存，由用户决定怎么用）。
     * 出错后重试会从断点继续：已上传的不再上传，已提交的任务直接取结果（见 AsrCache）。
     * [reuse]：有上次的结果时直接用（不收费）。
     */
    suspend fun aiTranscribeSong(track: Track, reuse: Boolean, onStage: (String) -> Unit): AiSongOutcome {
        if (track.id < 0) throw AiException("FTP 上的歌暂不支持 AI 识别歌词")
        val r = c.qwenAsr.transcribeSong(
            key = asrKey(track),
            durationMs = track.durationMs,
            cache = c.asrCache,
            reuse = reuse,
            loadWav = { com.yang.jianyin.lyrics.AudioDecode.wav16k(c.appContext, track.contentUri) },
        ) { stage -> viewModelScope.launch { onStage(stage) } }
        if (!r.fromCache) c.asrSettings.addUsage(r.seconds, 0)
        val lyrics = com.yang.jianyin.lyrics.AiLyrics.buildLyrics(r.value)
            ?: throw AiException("没有识别出歌词（可能是纯音乐，或人声太小）")
        return AiSongOutcome(lyrics, r.seconds, r.fromCache)
    }

    /**
     * 保存 AI 生成（或修正时间后）的歌词为"修改版"（可以随时恢复原来的歌词），并清除之前的歌词对齐。
     * [note] 写进 [re:] 标签，说明来源。
     */
    suspend fun aiSaveLyrics(track: Track, lyrics: com.yang.jianyin.lyrics.Lyrics, note: String) {
        val lrc = "[re:简音 $note]\n" + com.yang.jianyin.lyrics.LrcParser.toStandardLrc(lyrics)
        c.lyrics.saveEditedRaw(track, lrc) ?: throw AiException("保存歌词失败")
        resetLyricSync(track.id)
    }

    private fun formatMmSs(ms: Long): String = String.format(java.util.Locale.US, "%d:%02d", ms / 60_000, (ms / 1000) % 60)

    /** 设置（或清除）歌词文件夹 */
    fun setLyricsFolder(uri: String?) {
        settings.setLyricsTreeUri(uri)
        c.lyrics.invalidate()
        c.lyricsSearch.refreshAll()
    }

    // ---------------- 修改歌曲信息 ----------------

    /** 扫描得到的原始信息（文件里的标签或文件名） */
    fun originalTrack(trackId: Long): Track? = library.originalOf(trackId)

    /** 这首歌是否手动改过信息 */
    fun isTrackEdited(track: Track): Boolean = library.isEdited(track)

    /**
     * 修改歌曲信息（只保存在简音里，不改动音乐文件）。
     * 改完后：歌词、封面按新信息重新查找；AI 介绍重新生成；播放页和通知栏立即更新。
     */
    /** [copyright]：null = 用文件里的；"" = 不显示文件里的；其他 = 手动填写 */
    fun editTrackInfo(
        trackId: Long,
        title: String,
        artist: String?,
        album: String?,
        spoken: Boolean = false,
        copyright: String? = null,
        onDone: () -> Unit = {},
    ) {
        if (title.isBlank()) {
            toast("歌名不能为空")
            return
        }
        viewModelScope.launch {
            val updated = library.editTrack(trackId, title, artist, album, spoken, copyright)
            afterTrackInfoChanged(trackId, updated)
            toast("已保存歌曲信息")
            onDone()
        }
    }

    /** 恢复为文件里的原始信息 */
    fun restoreTrackInfo(trackId: Long, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            val restored = library.restoreTrack(trackId)
            afterTrackInfoChanged(trackId, restored)
            toast("已恢复原始信息")
            onDone()
        }
    }

    private suspend fun afterTrackInfoChanged(trackId: Long, track: Track?) {
        c.lyrics.invalidate() // 歌词按新的歌名歌手重新查找
        c.lyricsSearch.refresh(trackId)
        ArtworkLoader.invalidateTrack(trackId) // 封面按新的歌名歌手重新查找
        runCatching { c.ai.forgetIntro(trackId) }
        if (track != null) player.updateTrack(track)
    }

    // ---------------- 歌曲详情 ----------------

    /** 歌曲详情：标签、码率、采样率、文件大小、路径、歌词来源、标签 */
    /** 文件里的版权信息（读文件标签，不联网） */
    suspend fun fileCopyright(track: Track): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        com.yang.jianyin.library.EmbeddedTags.copyright(c.appContext, track)
    }

    suspend fun trackDetails(track: Track): List<Pair<String, String>> {
        // 只查本地（含已下载的），不因为打开详情而联网
        val lyrics = c.lyrics.load(track, allowOnline = false)
        // 只显示歌词来源；没找到就不显示这一行
        val label = if (lyrics.found) lyrics.description.removePrefix("歌词来自") else null
        val rows = TrackDetailsLoader.load(c.appContext, track, label)
        val tags = aiTags.value[track.id] ?: return rows
        // AI 标签放在"路径"前面
        val insertAt = rows.indexOfFirst { it.first == "路径" }.takeIf { it >= 0 } ?: rows.size
        return rows.toMutableList().apply { add(insertAt, "标签" to tags.joinToString("、")) }
    }

    // ---------------- AI ----------------

    fun updateAiConfig(transform: (AiConfig) -> AiConfig) = c.aiSettings.update(transform)

    // ---------------- AI 播客 ----------------

    val podcastConfig: StateFlow<PodcastConfig> = c.aiPodcast.settings.config
    val podcastStatus: StateFlow<PodcastStatus> = c.aiPodcast.status

    fun updatePodcastConfig(transform: (PodcastConfig) -> PodcastConfig) = c.aiPodcast.settings.update(transform)

    /** 开关 AI 播客（设置页、播放页菜单共用） */
    fun setPodcastEnabled(on: Boolean) {
        c.aiPodcast.setEnabled(on)
        when {
            on && !aiConfig.value.ready -> toast("$PODCAST_NAME 需要先开启 AI 文字（DeepSeek）并填写 Key，用来写剧本")
            on && podcastConfig.value.engine.isVolc && podcastConfig.value.apiKey.isBlank() ->
                toast("$PODCAST_NAME 已开启；没填火山引擎 Key，会先用 DeepSeek 语音")
            else -> toast(if (on) "$PODCAST_NAME 已开启" else "$PODCAST_NAME 已关闭")
        }
    }

    /** 现在就给当前歌曲播一段 */
    fun podcastPlayNow() {
        val id = playerState.value.currentTrackId ?: return
        when {
            !aiConfig.value.ready -> toast("$PODCAST_NAME 需要先开启 AI 文字（DeepSeek）并填写 Key")
            !podcastConfig.value.enabled -> toast("请先在设置里开启 $PODCAST_NAME")
            else -> c.aiPodcast.playNow(id)
        }
    }

    fun podcastSkip() = c.aiPodcast.skip()

    /** 单独设置了"不播 AI 播客"的歌 */
    val podcastMuted: StateFlow<Set<Long>> = c.aiPodcast.settings.mutedTracks

    fun setPodcastMuted(track: Track, muted: Boolean) {
        c.aiPodcast.setMuted(track.id, muted)
        toast(if (muted) "「${track.title}」不再播放 $PODCAST_NAME" else "「${track.title}」恢复 $PODCAST_NAME")
    }

    /** 测试当前选的语音服务（设置 → 语音服务 弹窗里用），返回结果文字 */
    suspend fun testPodcast(): String = c.aiPodcast.test()

    suspend fun podcastCacheInfo(): Triple<Int, Long, Int> = c.aiPodcast.cacheInfo()

    suspend fun podcastCacheList(): List<com.yang.jianyin.ai.AiPodcast.CacheEntry> = c.aiPodcast.listCache()

    fun deletePodcastEntry(key: String, onDone: () -> Unit) {
        viewModelScope.launch {
            c.aiPodcast.deleteEntry(key)
            toast("已删除，下次播放这首歌会重新生成")
            onDone()
        }
    }

    /** 暂停音乐（试听 AI 播客时用） */
    fun pauseMusic() = player.pause()

    fun clearPodcastCache(onDone: () -> Unit) {
        viewModelScope.launch {
            c.aiPodcast.clearCache()
            toast("已清除 $PODCAST_NAME 缓存")
            onDone()
        }
    }

    /** 查询 DeepSeek 余额（能查到说明 Key 和网络都没问题），返回结果文字 */
    suspend fun aiBalance(): String = try {
        c.deepSeek.balance()
    } catch (e: Exception) {
        "查询失败：${e.message ?: e.javaClass.simpleName}"
    }

    /** 从 DeepSeek 获取可用模型列表；失败返回 null */
    suspend fun aiModels(): List<com.yang.jianyin.ai.DeepSeekClient.ModelInfo>? =
        runCatching { c.deepSeek.listModels() }.getOrNull()

    /** 让 AI 给这首歌重新判断标签（不保存，由编辑弹窗"保存"）；失败抛出 AiException */
    suspend fun aiTagTrack(track: Track): List<String> = c.ai.suggestTags(track)

    /** 保存手动修改的标签；空列表 = 删除标签 */
    fun saveTags(trackId: Long, tags: List<String>) {
        viewModelScope.launch {
            c.ai.saveTags(trackId, tags)
            toast("标签已保存")
        }
    }

    /** 一句话生成歌单（失败抛出 AiException，信息可直接显示） */
    suspend fun generateAiPlaylist(request: String, count: Int): AiPlaylistResult =
        c.ai.generatePlaylist(request, count, tracks.value)

    suspend fun aiIntro(track: Track, refresh: Boolean): AiIntro = c.ai.intro(track, refresh)

    /** 本地保存过的 AI 介绍（不联网） */
    suspend fun cachedAiIntro(trackId: Long): AiIntro? = c.ai.cachedIntro(trackId)

    private val _aiIntroVersion = MutableStateFlow(0)

    /** AI 介绍被删除时 +1（播放页据此刷新） */
    val aiIntroVersion: StateFlow<Int> = _aiIntroVersion.asStateFlow()

    fun deleteAiIntro(trackId: Long) {
        viewModelScope.launch {
            c.ai.forgetIntro(trackId)
            _aiIntroVersion.value++
            toast("已删除 AI 介绍")
        }
    }

    /** AI 介绍提示词：自定义的，没有时是默认的 */
    val aiIntroPrompt: StateFlow<String?> = settings.aiIntroPrompt
    val defaultAiIntroPrompt: String get() = AiService.DEFAULT_INTRO_PROMPT

    /** 保存提示词；和默认一样或为空时恢复默认 */
    fun setAiIntroPrompt(prompt: String) {
        val p = prompt.trim()
        settings.setAiIntroPrompt(if (p.isEmpty() || p == AiService.DEFAULT_INTRO_PROMPT) null else p)
        toast(if (settings.aiIntroPrompt.value == null) "已恢复默认提示词" else "已保存提示词，下次生成时使用")
    }

    companion object {
        private const val FTP_SOURCE_SEPARATOR = " · "
        fun isHuaweiFamily(): Boolean {
            val m = Build.MANUFACTURER.lowercase()
            return m.contains("huawei") || m.contains("honor")
        }

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]) as JianYinApp
                MainViewModel(app.container)
            }
        }
    }
}
