package com.yang.jianyin.lyrics

import com.yang.jianyin.data.LyricsIndexDao
import com.yang.jianyin.data.Track
import com.yang.jianyin.library.ChineseText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** 歌词搜索的一条结果：歌曲 + 命中的那句歌词 */
class LyricsHit(val track: Track, val line: String)

/** 建索引进度 */
data class LyricsIndexProgress(val done: Int, val total: Int)

/**
 * 歌词搜索：只记得一句歌词、忘了歌名时用。
 *
 * 后台把每首歌本地能读到的歌词（同名 .lrc、歌词文件夹、已下载、修改过的、内嵌）
 * 规范化（繁体转简体、去标点空格、小写）后存进 lyrics_index 表，搜索时同样规范化关键字再查，
 * 所以简体能搜到繁体歌词，繁体也能搜到简体；跨两行的半句也能命中。
 *
 * 索引是增量的：只读新增的、文件改过的歌；播放时加载到（或下载到、修改了）歌词也会顺手更新。
 * 不会为了建索引去联网。
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class LyricsSearch(
    private val dao: LyricsIndexDao,
    private val lyrics: LyricsRepository,
    allTracks: StateFlow<List<Track>>,
    private val scope: CoroutineScope,
) {
    /** 索引表只在这一个线程上读写，避免并发 */
    private val io = Dispatchers.IO.limitedParallelism(1)

    private val _progress = MutableStateFlow<LyricsIndexProgress?>(null)

    /** 正在建索引时不为 null */
    val progress: StateFlow<LyricsIndexProgress?> = _progress.asStateFlow()

    private val _version = MutableStateFlow(0)

    /** 索引内容变了就加 1（搜索页据此刷新结果） */
    val version: StateFlow<Int> = _version.asStateFlow()

    private val trigger = MutableStateFlow(0)

    init {
        lyrics.onLyricsChanged = { track, found ->
            scope.launch(io) {
                runCatching { save(track, found ?: lyrics.readLocalForIndex(track)) }
                _version.value++
            }
        }
        lyrics.onAllCleared = { refreshAll() }
        scope.launch(io) {
            combine(allTracks, trigger) { tracks, _ -> tracks }
                .debounce(SYNC_DELAY_MS)
                .collectLatest { runCatching { sync(it) } }
        }
    }

    /** 歌词可能整体变了（换了歌词文件夹、手动重新扫描）：所有歌重新读一遍 */
    fun refreshAll() {
        scope.launch(io) {
            runCatching { dao.markAllStale() }
            trigger.value++
        }
    }

    /** 某首歌的信息改了（歌名、歌手），重新读它的歌词 */
    fun refresh(trackId: Long) {
        scope.launch(io) {
            runCatching { dao.markStale(trackId) }
            trigger.value++
        }
    }

    /**
     * 搜索歌词里包含 [query] 的歌，只返回 [visible] 里的（隐藏歌单里的歌不出现）。
     * 关键字规范化后少于 2 个字时不搜（一个字命中太多，没有意义）。
     */
    suspend fun search(query: String, visible: Map<Long, Track>): List<LyricsHit> = withContext(io) {
        val q = ChineseText.normalize(query)
        if (q.length < MIN_QUERY) return@withContext emptyList()
        dao.search(q, MAX_RESULTS).mapNotNull { row ->
            val track = visible[row.trackId] ?: return@mapNotNull null
            LyricsHit(track, snippet(row.lines, q) ?: return@mapNotNull null)
        }
    }

    /** 已收录歌词的歌曲数 */
    suspend fun indexedCount(): Int = withContext(io) { runCatching { dao.indexedCount() }.getOrDefault(0) }

    private suspend fun sync(tracks: List<Track>) {
        if (tracks.isEmpty()) return // 还没加载曲库（或没有权限），不要把索引清空
        val stamps = dao.stamps()
        val ids = tracks.mapTo(HashSet()) { it.id }
        dao.delete(stamps.keys.filter { it !in ids })

        val todo = tracks.filter { t ->
            val s = stamps[t.id]
            s == null || s.stamp != t.dateModified || s.path != t.path
        }
        if (todo.isEmpty()) return
        _progress.value = LyricsIndexProgress(0, todo.size)
        try {
            todo.forEachIndexed { i, track ->
                coroutineContext.ensureActive()
                save(track, lyrics.readLocalForIndex(track))
                if (i % 20 == 19) {
                    _progress.value = LyricsIndexProgress(i + 1, todo.size)
                    _version.value++
                    delay(30) // 让出一点 IO，播放和界面不受影响
                }
            }
        } finally {
            _progress.value = null
            _version.value++
        }
    }

    private fun save(track: Track, found: Lyrics?) {
        val lines = found?.lines.orEmpty().map { it.text.trim() }.filter { it.isNotEmpty() }
        val norm = lines.joinToString("") { ChineseText.normalize(it) }
        dao.upsert(track.id, track.path, track.dateModified, norm, lines.joinToString("\n"))
    }

    /** 找出命中的那句（跨行命中时把相关的几行用" / "连起来） */
    private fun snippet(text: String, q: String): String? {
        val lines = text.split('\n')
        val norms = lines.map { ChineseText.normalize(it) }
        val start = norms.joinToString("").indexOf(q)
        if (start < 0) return null
        val end = start + q.length
        var offset = 0
        var first = -1
        var last = -1
        for (i in norms.indices) {
            val next = offset + norms[i].length
            if (first < 0 && start < next) first = i
            if (end <= next) {
                last = i
                break
            }
            offset = next
        }
        if (first < 0) return null
        if (last < first) last = first
        return lines.subList(first, last + 1).joinToString(" / ")
    }

    private companion object {
        const val SYNC_DELAY_MS = 3_000L
        const val MIN_QUERY = 2
        const val MAX_RESULTS = 200
    }
}
