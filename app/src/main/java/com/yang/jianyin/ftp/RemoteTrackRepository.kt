package com.yang.jianyin.ftp

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.yang.jianyin.data.MusicDatabase
import com.yang.jianyin.data.Track
import com.yang.jianyin.library.TagFixer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** 浏览一个 FTP 目录的结果 */
data class FtpFolder(
    val serverId: Long,
    val path: String,
    val folders: List<FtpEntry>,
    /** 目录里的歌（已登记成曲目，可以播放、收藏、加歌单） */
    val tracks: List<Track>,
)

/**
 * FTP 上的歌曲。
 *
 * 浏览目录时把里面的音频文件登记到 remote_tracks 表，歌曲 id = -表 id（负数，不和手机里的歌冲突），
 * 这样它们和本地歌曲一样能播放、收藏、加歌单、出现在最近播放里。
 *
 * 歌名、歌手先按文件名（"歌手 - 歌名"）显示，随后在后台读取文件开头的标签（ID3、FLAC 等）补全歌名、
 * 歌手、专辑、时长和内嵌封面；读过的部分进了播放缓存，点播放时几乎立即出声。
 */
@OptIn(UnstableApi::class, ExperimentalCoroutinesApi::class)
class RemoteTrackRepository(
    private val context: Context,
    private val database: MusicDatabase,
    private val servers: FtpServerStore,
    private val media: FtpMedia,
    private val scope: CoroutineScope,
) {
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val _tracks = MutableStateFlow<Map<Long, Track>>(emptyMap())

    /** 所有登记过的 FTP 歌曲（id → 歌曲） */
    val tracks: StateFlow<Map<Long, Track>> = _tracks.asStateFlow()

    private val _loaded = MutableStateFlow(false)

    /** 启动时的读取已完成（恢复上次的播放队列要等它） */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** 已读过标签的歌曲 id（避免重复读） */
    private val tagged: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private var tagJob: Job? = null
    private val artDir = File(context.filesDir, "remote_art").apply { mkdirs() }

    /** jyftp:// 地址 → 歌曲（缓存键要用大小和修改时间） */
    private val byUri = java.util.concurrent.ConcurrentHashMap<String, Track>()

    /** 最近浏览过的目录（返回上一级时先显示它，再在后台刷新） */
    private val folderCache = object : LinkedHashMap<String, FtpFolder>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FtpFolder>?) = size > 30
    }

    /** 读同目录歌词失败的服务器 → 时间（连不上时 1 分钟内不再试，免得每首歌都等超时） */
    private val lyricsFailures = java.util.concurrent.ConcurrentHashMap<Long, Long>()


    /**
     * 之前浏览过的目录内容（没有返回 null），用来秒开：先查内存，再查数据库（重启 App 后也有）。
     * 在后台线程调用。
     */
    fun cachedFolder(serverId: Long, path: String): FtpFolder? {
        val dir = FtpServerStore.normalizePath(path)
        synchronized(folderCache) { folderCache["$serverId:$dir"] }?.let { return it }
        val names = runCatching {
            database.readableDatabase.rawQuery(
                "SELECT folders FROM remote_dirs WHERE server_id = ? AND path = ?",
                arrayOf(serverId.toString(), dir),
            ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: return null
        val folders = names.split('\n').filter { it.isNotEmpty() }.map { name ->
            FtpEntry(name, if (dir == "/") "/$name" else "$dir/$name", isDirectory = true, size = 0, modified = 0)
        }
        // 这个目录里的歌：路径在这个目录下、且不在更深的子目录里
        val prefix = FtpUris.build(serverId, if (dir == "/") "/" else "$dir/").toString()
        val tracks = _tracks.value.values
            .filter { it.path.startsWith(prefix) && '/' !in it.path.substring(prefix.length) }
            .sortedBy { Uri.parse(it.path).lastPathSegment.orEmpty().lowercase() }
        return FtpFolder(serverId, dir, folders, tracks).also {
            synchronized(folderCache) { folderCache["$serverId:$dir"] = it }
        }
    }

    // ---------------- 播放次数（缓存满时先删听得最少的） ----------------

    private val playCounts = java.util.concurrent.ConcurrentHashMap<Long, Int>()

    /** 某首 FTP 歌曲的播放次数 */
    fun playCount(id: Long): Int = playCounts[id] ?: 0

    /** 缓存键对应歌曲的播放次数（找不到歌曲时为 0） */
    fun playCountOf(uri: String): Int = byUri[uri]?.let { playCount(it.id) } ?: 0

    /** 播放了一次（在后台线程调用） */
    fun recordPlay(id: Long) {
        if (id >= 0) return
        playCounts[id] = playCount(id) + 1
        runCatching {
            database.writableDatabase.execSQL("UPDATE remote_tracks SET play_count = play_count + 1 WHERE id = ?", arrayOf<Any>(-id))
        }
    }

    private fun publish(map: Map<Long, Track>) {
        _tracks.value = map
        byUri.clear()
        map.values.forEach { byUri[it.path] = it }
    }

    /** 启动时在后台线程调用 */
    fun load() {
        val map = LinkedHashMap<Long, Track>()
        database.readableDatabase.rawQuery(
            "SELECT id, server_id, path, title, artist, album, duration_ms, size, modified, tagged, play_count FROM remote_tracks",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val t = trackOf(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getLong(6), c.getLong(7), c.getLong(8))
                map[t.id] = t
                if (c.getInt(9) != 0) tagged += t.id
                if (c.getInt(10) > 0) playCounts[t.id] = c.getInt(10)
            }
        }
        publish(map)
        _loaded.value = true
    }

    fun uri(id: Long): Uri? = _tracks.value[id]?.let { Uri.parse(it.path) }

    /** 这首歌在哪台服务器的哪个路径 */
    fun location(track: Track): Pair<FtpServer, String>? {
        val uri = Uri.parse(track.path)
        val server = FtpUris.serverId(uri)?.let { servers.get(it) } ?: return null
        return server to FtpUris.path(uri)
    }

    /** 浏览目录：返回子文件夹和歌曲；歌曲登记后在后台补全标签 */
    suspend fun browse(serverId: Long, path: String): FtpFolder = withContext(Dispatchers.IO) {
        val server = servers.get(serverId) ?: throw IOException("服务器已删除")
        val dir = FtpServerStore.normalizePath(path)
        val client = FtpConnector.connect(server)
        val entries = try {
            FtpConnector.list(client, dir)
        } finally {
            FtpConnector.close(client)
        }
        val folders = entries.filter { it.isDirectory }
        val audio = entries.filter { !it.isDirectory && it.name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS }
        val tracks = withContext(io) { register(serverId, audio) }
        enrichTags(tracks)
        // 子文件夹名存进数据库，下次（包括重启后）打开先显示
        runCatching {
            database.writableDatabase.insertWithOnConflict(
                "remote_dirs",
                null,
                ContentValues().apply {
                    put("server_id", serverId)
                    put("path", dir)
                    put("folders", folders.joinToString("\n") { it.name })
                    put("updated_at", System.currentTimeMillis())
                },
                android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
        FtpFolder(serverId, dir, folders, tracks).also {
            synchronized(folderCache) { folderCache["$serverId:$dir"] = it }
        }
    }

    /**
     * 递归收集目录（含子目录，最多 [MAX_RECURSIVE] 首）里的歌，用于"播放整个文件夹"。
     */
    suspend fun collect(serverId: Long, path: String): List<Track> = withContext(Dispatchers.IO) {
        val server = servers.get(serverId) ?: throw IOException("服务器已删除")
        val client = FtpConnector.connect(server)
        val found = ArrayList<FtpEntry>()
        try {
            val queue = ArrayDeque(listOf(FtpServerStore.normalizePath(path)))
            var visited = 0
            while (queue.isNotEmpty() && found.size < MAX_RECURSIVE && visited < MAX_DIRS) {
                val dir = queue.removeFirst()
                visited++
                val entries = runCatching { FtpConnector.list(client, dir) }.getOrDefault(emptyList())
                entries.filter { !it.isDirectory && it.name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS }
                    .let { found += it }
                entries.filter { it.isDirectory }.forEach { queue.addLast(it.path) }
            }
        } finally {
            FtpConnector.close(client)
        }
        val tracks = withContext(io) { register(serverId, found.take(MAX_RECURSIVE)) }
        enrichTags(tracks)
        tracks
    }

    /** 同目录同名 .lrc（或"歌手 - 歌名.lrc"）的内容；没有返回 null。在 IO 线程调用 */
    fun readSidecarLyrics(track: Track): ByteArray? {
        val (server, path) = location(track) ?: return null
        val failedAt = lyricsFailures[server.id]
        if (failedAt != null && System.currentTimeMillis() - failedAt < 60_000) return null
        val base = path.substringBeforeLast('.')
        val dir = path.substringBeforeLast('/', "")
        val candidates = listOfNotNull(
            "$base.lrc",
            track.artist?.let { "$dir/$it - ${track.title}.lrc" },
        ).distinct()
        return runCatching {
            val client = FtpConnector.connect(server)
            try {
                for (p in candidates) {
                    val out = ByteArrayOutputStream()
                    if (client.retrieveFile(p, out) && out.size() > 0) return@runCatching out.toByteArray()
                }
                null
            } finally {
                FtpConnector.close(client)
            }
        }.onSuccess { lyricsFailures.remove(server.id) }
            .onFailure { lyricsFailures[server.id] = System.currentTimeMillis() }
            .getOrNull()
    }

    /** 内嵌封面文件（读过标签、文件里有封面时才有） */
    fun artworkFile(id: Long): File? = File(artDir, "${-id}.jpg").takeIf { it.isFile }

    /** 删除服务器后调用：移除它的歌（数据库里的记录已随服务器级联删除） */
    fun forgetServer(serverId: Long) {
        val prefix = "${FtpUris.SCHEME}://$serverId/"
        publish(_tracks.value.filterValues { !it.path.startsWith(prefix) })
        synchronized(folderCache) { folderCache.keys.removeAll { it.startsWith("$serverId:") } }
    }

    // ---------------- 内部 ----------------

    /** 登记（或更新）一批文件，返回对应的歌曲，顺序不变 */
    private fun register(serverId: Long, files: List<FtpEntry>): List<Track> {
        if (files.isEmpty()) return emptyList()
        val db = database.writableDatabase
        val result = ArrayList<Track>(files.size)
        val map = LinkedHashMap(_tracks.value)
        db.beginTransaction()
        try {
            for (f in files) {
                val existing = db.rawQuery(
                    "SELECT id, title, artist, album, duration_ms, size, modified, tagged FROM remote_tracks WHERE server_id = ? AND path = ?",
                    arrayOf(serverId.toString(), f.path),
                ).use { c ->
                    if (c.moveToFirst()) {
                        Row(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5), c.getLong(6), c.getInt(7) != 0)
                    } else {
                        null
                    }
                }
                // 只按大小判断文件是否变了：LIST 的修改时间精度会随文件变旧而变化（近半年到分钟、更早只到日期），
                // 用它判断会把没变的文件当成变了，白白删掉缓存
                val changed = existing != null && f.size > 0 && existing.size > 0 && existing.size != f.size
                val track = if (existing == null || changed) {
                    // 新文件或文件变了：先按文件名显示，标签稍后重读
                    val (artist, title) = TagFixer.parseFileName(f.name.substringBeforeLast('.'))
                    val values = ContentValues().apply {
                        put("server_id", serverId)
                        put("path", f.path)
                        put("title", title)
                        put("artist", artist)
                        putNull("album")
                        put("duration_ms", 0L)
                        put("size", f.size)
                        put("modified", f.modified)
                        put("tagged", 0)
                    }
                    val rowId = if (existing == null) {
                        db.insertOrThrow("remote_tracks", null, values)
                    } else {
                        db.update("remote_tracks", values, "id = ?", arrayOf(existing.id.toString()))
                        tagged -= -existing.id
                        // 文件换了：旧缓存、旧大小、旧封面都作废
                        val uri = FtpUris.build(serverId, f.path).toString()
                        media.removeUri(uri)
                        FtpDataSource.forgetSize(uri)
                        File(artDir, "${existing.id}.jpg").delete()
                        existing.id
                    }
                    trackOf(rowId, serverId, f.path, title, artist, null, 0, f.size, f.modified)
                } else {
                    trackOf(existing.id, serverId, f.path, existing.title, existing.artist, existing.album, existing.durationMs, existing.size, existing.modified)
                }
                map[track.id] = track
                result += track
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        publish(map)
        return result
    }

    private class Row(
        val id: Long,
        val title: String,
        val artist: String?,
        val album: String?,
        val durationMs: Long,
        val size: Long,
        val modified: Long,
        val tagged: Boolean,
    )

    /** 后台逐首读标签（一次只读一首，避免占满带宽） */
    private fun enrichTags(tracks: List<Track>) {
        val todo = tracks.filter { it.id !in tagged }
        if (todo.isEmpty()) return
        val previous = tagJob
        tagJob = scope.launch(io) {
            previous?.join()
            // 读到的结果攒一批再发布（每 8 首或每 1.5 秒），避免歌曲列表频繁整体刷新
            val pending = LinkedHashMap<Long, Track>()
            var lastPublish = System.currentTimeMillis()
            fun flush() {
                if (pending.isEmpty()) return
                publish(LinkedHashMap(_tracks.value).apply { putAll(pending) })
                pending.values.forEach(onTrackUpdated)
                pending.clear()
                lastPublish = System.currentTimeMillis()
            }
            try {
                for (t in todo) {
                    if (!isActive) break
                    if (t.id in tagged) continue
                    runCatching { readTags(t) }.getOrNull()?.let { pending[it.id] = it }
                    tagged += t.id
                    runCatching {
                        database.writableDatabase.execSQL("UPDATE remote_tracks SET tagged = 1 WHERE id = ?", arrayOf<Any>(-t.id))
                    }
                    if (pending.size >= 8 || System.currentTimeMillis() - lastPublish > 1500) flush()
                }
            } finally {
                flush()
            }
        }
    }

    /** 读一首歌的标签，返回补全后的歌曲（由调用方批量发布） */
    private fun readTags(track: Track): Track {
        val retriever = MediaMetadataRetriever()
        val source = BlockMediaDataSource(media.remoteFactory().createDataSource(), Uri.parse(track.path), track.size)
        try {
            retriever.setDataSource(source)
            fun meta(key: Int) = retriever.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() && !TagFixer.isBroken(it) }
            val title = meta(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: track.title
            val artist = meta(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: track.artist
            val album = meta(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: track.album
            val duration = meta(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: track.durationMs
            retriever.embeddedPicture?.let { saveArtwork(track.id, it) }
            database.writableDatabase.update(
                "remote_tracks",
                ContentValues().apply {
                    put("title", title)
                    put("artist", artist)
                    put("album", album)
                    put("duration_ms", duration)
                },
                "id = ?",
                arrayOf((-track.id).toString()),
            )
            return track.copy(title = title, artist = artist, album = album, durationMs = duration)
        } finally {
            runCatching { retriever.release() }
            runCatching { source.close() }
        }
    }

    /** 内嵌封面缩到 600px 以内存成 jpg */
    private fun saveArtwork(id: Long, bytes: ByteArray) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 600) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return
        File(artDir, "${-id}.jpg").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        bitmap.recycle()
        onArtworkSaved(id)
    }

    /** 读到标签后通知播放器更新这首歌的信息（通知栏、锁屏的歌名；由 AppContainer 设置） */
    @Volatile
    var onTrackUpdated: (Track) -> Unit = {}

    /** 读到内嵌封面后通知界面刷新（由 AppContainer 设置） */
    @Volatile
    var onArtworkSaved: (Long) -> Unit = {}

    private fun trackOf(
        rowId: Long,
        serverId: Long,
        path: String,
        title: String,
        artist: String?,
        album: String?,
        durationMs: Long,
        size: Long,
        modified: Long,
    ) = Track(
        id = -rowId,
        title = title,
        artist = artist,
        album = album,
        albumId = 0,
        durationMs = durationMs,
        path = FtpUris.build(serverId, path).toString(),
        mimeType = null,
        size = size,
        dateModified = modified / 1000,
    )

    companion object {
        val AUDIO_EXTENSIONS = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "ape", "wma")
        private const val MAX_RECURSIVE = 2000
        private const val MAX_DIRS = 300
    }
}

/**
 * 给 MediaMetadataRetriever 用的数据源：按 256 KB 分块从 FTP（经过播放缓存）读取。
 * 读标签一般只需要文件开头一两块，个别格式会读结尾一块。
 */
@OptIn(UnstableApi::class)
private class BlockMediaDataSource(
    private val upstream: DataSource,
    private val uri: Uri,
    private val knownSize: Long,
) : MediaDataSource() {

    private val blocks = LinkedHashMap<Long, ByteArray>(8, 0.75f, true)

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (knownSize in 1..position) return -1
        var done = 0
        while (done < size) {
            val pos = position + done
            val index = pos / BLOCK
            val block = block(index)
            val inBlock = (pos - index * BLOCK).toInt()
            if (inBlock >= block.size) break
            val n = minOf(size - done, block.size - inBlock)
            System.arraycopy(block, inBlock, buffer, offset + done, n)
            done += n
            if (block.size < BLOCK) break // 文件结尾
        }
        return if (done == 0) -1 else done
    }

    override fun getSize(): Long = if (knownSize > 0) knownSize else -1

    override fun close() {
        blocks.clear()
    }

    private fun block(index: Long): ByteArray {
        blocks[index]?.let { return it }
        val start = index * BLOCK
        val length = if (knownSize > 0) minOf(BLOCK.toLong(), knownSize - start) else BLOCK.toLong()
        if (length <= 0) return ByteArray(0)
        val out = ByteArrayOutputStream(length.toInt())
        try {
            upstream.open(DataSpec.Builder().setUri(uri).setPosition(start).setLength(length).build())
            val buf = ByteArray(32 * 1024)
            while (out.size() < length) {
                val n = upstream.read(buf, 0, minOf(buf.size.toLong(), length - out.size()).toInt())
                if (n == C.RESULT_END_OF_INPUT) break
                out.write(buf, 0, n)
            }
        } finally {
            runCatching { upstream.close() }
        }
        val bytes = out.toByteArray()
        blocks[index] = bytes
        if (blocks.size > 8) blocks.remove(blocks.keys.first())
        return bytes
    }

    private companion object {
        const val BLOCK = 256 * 1024
    }
}
