package com.yang.jianyin.library

import com.yang.jianyin.data.CollectionDao
import com.yang.jianyin.data.DuplicateDao
import com.yang.jianyin.data.PlaylistSummary
import com.yang.jianyin.data.Track
import com.yang.jianyin.data.TrackOverride
import com.yang.jianyin.data.TrackOverrideDao
import com.yang.jianyin.data.TrackDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 一次扫描的统计 */
data class ScanResult(
    val total: Int,
    val added: Int,
    val removed: Int,
    val filtered: Int,
    /** 这次新交给系统收录的音频文件数（"重新扫描"时先把手机存储走一遍找出来的） */
    val newlyIndexed: Int = 0,
    /** 在含 .nomedia 的文件夹里、系统不收录的音频文件数 */
    val noMedia: Int = 0,
    val noMediaFolders: List<String> = emptyList(),
    /** 媒体库里还记着、文件已不在的旧记录数（被文件管理器移走/删除） */
    val stale: Int = 0,
)

sealed interface ScanState {
    data object Idle : ScanState
    data object Scanning : ScanState
    data class Done(val result: ScanResult) : ScanState
    data class Failed(val message: String) : ScanState
}

/**
 * 歌曲库：歌曲、我喜欢、最近播放、歌单。
 * 界面和播放服务都只和这里打交道，不直接碰数据库和 MediaStore。
 */
class LibraryRepository(
    private val scanner: MediaStoreScanner,
    private val trackDao: TrackDao,
    private val collectionDao: CollectionDao,
    private val duplicateDao: DuplicateDao,
    private val overrideDao: TrackOverrideDao,
    private val appScope: CoroutineScope,
) {
    /** 扫描参数：（是否走遍整个存储, 额外要看的文件夹），由 AppContainer 设置 */
    @Volatile
    var scanOptions: () -> Pair<Boolean, List<String>> = { false to emptyList() }

    /** 所有数据库写操作排队执行，避免并发写入的先后顺序问题 */
    private val dbDispatcher = Dispatchers.IO.limitedParallelism(1)

    /** 扫描得到的原始信息（没有套用手动修改），恢复原始信息时用 */
    @Volatile
    private var rawTracks: List<Track> = emptyList()

    /** 文件路径 → 手动修改的信息 */
    @Volatile
    private var overrides: Map<String, TrackOverride> = emptyMap()

    private val _allTracks = MutableStateFlow<List<Track>>(emptyList())
    /** 手机里扫描到的全部歌曲，包括重复的（按歌名排序）。歌单、我喜欢、播放都按这个查 */
    val allTracks: StateFlow<List<Track>> = _allTracks.asStateFlow()

    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    /** 曲库里显示的歌曲：去掉完全相同的多余拷贝、以及同名歌曲中没选择保留的（按歌名排序） */
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()

    private val _browsableTracks = MutableStateFlow<List<Track>>(emptyList())
    /** 按文件夹浏览用：全部歌曲去掉重复的多余拷贝（排除的文件夹、隐藏歌单里的歌也在） */
    val browsableTracks: StateFlow<List<Track>> = _browsableTracks.asStateFlow()

    /** 排除的文件夹（绝对路径，不带结尾 /） */
    @Volatile
    private var excludedFolders: Set<String> = emptySet()

    private val _duplicates = MutableStateFlow(DuplicateReport())
    /** 重复歌曲检查结果 */
    val duplicates: StateFlow<DuplicateReport> = _duplicates.asStateFlow()

    private val _scanState = MutableStateFlow<ScanState>(ScanState.Idle)
    val scanState: StateFlow<ScanState> = _scanState.asStateFlow()

    private val _favoriteIds = MutableStateFlow<List<Long>>(emptyList())
    /** 我喜欢（最近收藏的在前） */
    val favoriteIds: StateFlow<List<Long>> = _favoriteIds.asStateFlow()

    private val _recentIds = MutableStateFlow<List<Long>>(emptyList())
    /** 最近播放（最近的在前） */
    val recentIds: StateFlow<List<Long>> = _recentIds.asStateFlow()

    private val _playlists = MutableStateFlow<List<PlaylistSummary>>(emptyList())
    val playlists: StateFlow<List<PlaylistSummary>> = _playlists.asStateFlow()

    private val _playlistVersion = MutableStateFlow(0)
    /** 任何歌单内容变化时 +1，歌单详情页据此刷新 */
    val playlistVersion: StateFlow<Int> = _playlistVersion.asStateFlow()

    private val scanLock = Mutex()

    // ---------------- 加载与扫描 ----------------

    /** 系统媒体库里已收录的全部音频路径 */
    suspend fun indexedPaths(): Set<String> = withContext(Dispatchers.IO) { scanner.indexedPaths() }

    /** 从数据库加载全部数据（启动时用，很快） */
    suspend fun loadFromDatabase(): Unit = withContext(dbDispatcher) {
        setAllTracks(trackDao.getAll())
        _favoriteIds.value = collectionDao.favoriteIds()
        _recentIds.value = collectionDao.recentIds()
        _playlists.value = collectionDao.playlists()
    }

    /**
     * 重新扫描手机里的音乐并同步到数据库。同一时间只会跑一个扫描。
     * [findNew]：先把手机存储走一遍，把系统媒体库还没收录的音频文件交给系统（手动"重新扫描"时用，要几秒）。
     */
    suspend fun scan(findNew: Boolean = false) {
        if (scanLock.isLocked) return
        scanLock.withLock {
            _scanState.value = ScanState.Scanning
            try {
                val found = if (findNew) {
                    withContext(Dispatchers.IO) { scanOptions().let { (full, extra) ->
                        MediaScan.findAndIndex(scanner.context, scanner.indexedPaths(), scanner.blankPaths(), full, extra)
                    } }
                } else {
                    null
                }
                val result = withContext(dbDispatcher) {
                    val all = scanner.queryAll()
                    // 找新歌时顺便去掉文件已经不在的（系统还没来得及更新的旧记录）
                    val kept = all.filter(ScanFilter::accept)
                        .let { list ->
                            if (!findNew) return@let list
                            val existing = list.filter { java.io.File(it.path).exists() }
                            // 一大半都"不存在"说明这台手机不让直接读文件（个别系统），这时不按文件判断
                            if (existing.size * 2 < list.size) list else existing
                        }
                    // 保护：系统一首都没返回（比如权限被收回），不要清空已有的索引和收藏
                    if (kept.isEmpty() && _allTracks.value.isNotEmpty()) {
                        throw IllegalStateException("没有读取到任何歌曲，已保留原有列表。请检查\"音乐和音频\"权限")
                    }
                    val sync = trackDao.sync(kept)
                    setAllTracks(trackDao.getAll())
                    _playlists.value = collectionDao.playlists()
                    _playlistVersion.value++
                    ScanResult(
                        total = kept.size,
                        added = sync.added,
                        removed = sync.removed,
                        filtered = all.size - kept.size,
                        newlyIndexed = found?.indexed?.size ?: 0,
                        noMedia = found?.noMedia ?: 0,
                        noMediaFolders = found?.noMediaFolders.orEmpty(),
                        stale = found?.stale ?: 0,
                    )
                }
                _scanState.value = ScanState.Done(result)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _scanState.value = ScanState.Idle
                throw e
            } catch (e: Exception) {
                _scanState.value = ScanState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    // ---------------- 重复歌曲 ----------------

    /** 更新全部歌曲：套用手动修改的信息，重新检查重复（在 dbDispatcher 上调用） */
    private fun setAllTracks(raw: List<Track>) {
        rawTracks = raw
        overrides = overrideDao.all()
        val all = if (overrides.isEmpty()) {
            raw
        } else {
            raw.map { t -> overrides[t.path]?.applyTo(t) ?: t }.sortedWith(TrackDao.BY_TITLE)
        }
        val report = DuplicateFinder.find(all, duplicateDao.choices())
        // 不在歌曲库显示的：重复歌曲中隐藏的 + "在歌曲库中隐藏"的歌单里的歌
        val hidden = report.hiddenIds + collectionDao.hiddenPlaylistTrackIds()
        val excluded = excludedFolders.map { it.trimEnd('/') + "/" }
        _allTracks.value = all
        _duplicates.value = report
        _browsableTracks.value = if (report.hiddenIds.isEmpty()) all else all.filter { it.id !in report.hiddenIds }
        _tracks.value = if (hidden.isEmpty() && excluded.isEmpty()) {
            all
        } else {
            all.filter { t -> t.id !in hidden && excluded.none { t.path.startsWith(it) } }
        }
    }

    /**
     * 同名歌曲选择保留哪一首：keptPath 为保留的那首的路径；
     * [SameTitleGroup.KEEP_ALL] = 全部保留；null = 撤销选择（恢复为"待选择"，全部显示）
     */
    suspend fun setDuplicateChoice(groupKey: String, keptPath: String?): Unit = withContext(dbDispatcher) {
        if (keptPath == null) duplicateDao.clearChoice(groupKey) else duplicateDao.setChoice(groupKey, keptPath)
        setAllTracks(rawTracks)
    }

    // ---------------- 修改歌曲信息 ----------------

    /** 扫描得到的原始信息（文件里的标签或文件名） */
    fun originalOf(trackId: Long): Track? = rawTracks.firstOrNull { it.id == trackId }

    /** 这首歌是否手动改过信息 */
    fun isEdited(track: Track): Boolean = overrides[track.path]?.isEmpty == false

    /**
     * 修改歌曲信息（只保存在简音里，不改动音乐文件）。
     * 和原始信息一样的字段不保存；全部一样 = 恢复原始信息。返回修改后的歌曲。
     */
    suspend fun editTrack(
        trackId: Long,
        title: String,
        artist: String?,
        album: String?,
        spoken: Boolean = false,
        copyright: String? = null,
    ): Track? =
        withContext(dbDispatcher) {
            val original = rawTracks.firstOrNull { it.id == trackId } ?: return@withContext null
            val override = TrackOverride(
                title = title.trim().takeIf { it.isNotEmpty() && it != original.title },
                artist = artist?.trim().orEmpty().takeIf { it.isNotEmpty() && it != original.artist },
                album = album?.trim().orEmpty().takeIf { it.isNotEmpty() && it != original.album },
                spoken = if (spoken) true else null,
                copyright = copyright,
            )
            overrideDao.set(original.path, override)
            setAllTracks(rawTracks)
            _allTracks.value.firstOrNull { it.id == trackId }
        }

    /**
     * 新文件（如从视频提取的音频）还没被扫描进曲库时，先按路径记下信息，扫描后自动套用。
     */
    suspend fun presetOverride(path: String, override: TrackOverride): Unit = withContext(dbDispatcher) {
        overrideDao.set(path, override)
    }

    /** 恢复为文件里的原始信息。返回恢复后的歌曲 */
    suspend fun restoreTrack(trackId: Long): Track? = withContext(dbDispatcher) {
        val original = rawTracks.firstOrNull { it.id == trackId } ?: return@withContext null
        overrideDao.remove(original.path)
        setAllTracks(rawTracks)
        original
    }

    // ---------------- 排除文件夹 ----------------

    /** 设置排除的文件夹，立即重新计算歌曲库（不需要重新扫描） */
    fun setExcludedFolders(folders: Set<String>) {
        if (folders == excludedFolders) return
        excludedFolders = folders
        write { setAllTracks(rawTracks) }
    }

    fun consumeScanState() {
        if (_scanState.value !is ScanState.Scanning) _scanState.value = ScanState.Idle
    }

    // ---------------- 我喜欢 ----------------

    fun isFavorite(trackId: Long): Boolean = trackId in _favoriteIds.value

    fun toggleFavorite(trackId: Long) = write {
        collectionDao.setFavorite(trackId, !isFavorite(trackId))
        _favoriteIds.value = collectionDao.favoriteIds()
    }

    // ---------------- 最近播放 ----------------

    /** 由播放服务在切歌时调用 */
    fun recordPlay(trackId: Long) = write {
        collectionDao.recordPlay(trackId)
        _recentIds.value = collectionDao.recentIds()
    }

    fun clearHistory() = write {
        collectionDao.clearHistory()
        _recentIds.value = emptyList()
    }

    // ---------------- 歌单 ----------------

    /** 新建歌单，可同时加入一批歌。返回新歌单 id。 */
    suspend fun createPlaylist(name: String, trackIds: List<Long> = emptyList()): Long =
        withContext(dbDispatcher) {
            val id = collectionDao.createPlaylist(name)
            if (trackIds.isNotEmpty()) collectionDao.addToPlaylist(id, trackIds)
            refreshPlaylists()
            id
        }

    suspend fun addToPlaylist(playlistId: Long, trackIds: List<Long>): Int =
        withContext(dbDispatcher) {
            val added = collectionDao.addToPlaylist(playlistId, trackIds)
            refreshPlaylists()
            added
        }

    fun removeFromPlaylist(playlistId: Long, trackId: Long) = write {
        collectionDao.removeFromPlaylist(playlistId, trackId)
        refreshPlaylists()
    }

    fun reorderPlaylist(playlistId: Long, orderedIds: List<Long>) = write {
        collectionDao.reorderPlaylist(playlistId, orderedIds)
        refreshPlaylists()
    }

    /** 歌单列表的顺序（长按拖动后保存） */
    fun reorderPlaylists(orderedIds: List<Long>) = write {
        collectionDao.reorderPlaylists(orderedIds)
        _playlists.value = collectionDao.playlists()
    }

    fun renamePlaylist(playlistId: Long, name: String) = write {
        collectionDao.renamePlaylist(playlistId, name)
        refreshPlaylists()
    }

    /** 歌单里的歌是否在歌曲库（歌曲列表、搜索）中隐藏 */
    fun setPlaylistHidden(playlistId: Long, hidden: Boolean) = write {
        collectionDao.setPlaylistHidden(playlistId, hidden)
        refreshPlaylists()
    }

    fun deletePlaylist(playlistId: Long) = write {
        collectionDao.deletePlaylist(playlistId)
        refreshPlaylists()
    }

    suspend fun playlistTrackIds(playlistId: Long): List<Long> =
        withContext(dbDispatcher) { collectionDao.playlistTrackIds(playlistId) }

    private fun refreshPlaylists() {
        val list = collectionDao.playlists()
        val hiddenBefore = _playlists.value.any { it.hiddenInLibrary }
        _playlists.value = list
        _playlistVersion.value++
        // 有"隐藏"的歌单时，歌单内容或设置变了要重新计算歌曲库
        if (hiddenBefore || list.any { it.hiddenInLibrary }) setAllTracks(rawTracks)
    }

    /** 后台执行一个数据库写操作（不需要等结果的） */
    private fun write(block: () -> Unit) {
        appScope.launch(dbDispatcher) {
            runCatching(block)
        }
    }
}
