package com.yang.jianyin.lyrics

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.LruCache
import com.yang.jianyin.data.AppSettings
import com.yang.jianyin.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** 歌词从哪里来的 */
enum class LyricsSource(val label: String) {
    EDITED("手动修改的歌词"),
    LOCAL_FILE("本地歌词文件"),
    LYRICS_FOLDER("歌词文件夹"),
    EMBEDDED("歌曲文件内嵌歌词"),
    DOWNLOADED("网络（已保存到本地）"),
    ONLINE("网络"),
    NONE("未找到"),
}

/** 在线歌词服务器（设置里选择） */
enum class LyricsServer(val label: String) {
    AUTO("自动"),
    RANGOTEC("千古八方歌词库"),
    LRCLIB("LRCLIB"),
    ;

    companion object {
        fun fromName(name: String?): LyricsServer = entries.firstOrNull { it.name == name } ?: AUTO
    }
}

/** 歌词加载结果 */
class LyricsResult(
    val lyrics: Lyrics?,
    val source: LyricsSource,
    /** 网络来源名，如"千古八方歌词库""LRCLIB" */
    val provider: String? = null,
    /** 歌词原文（含 [ti:] 等标签和没有时间的文字），"修改歌词 → 原文"里编辑 */
    val raw: String? = null,
) {
    val found: Boolean get() = lyrics != null

    /** 歌词页底部显示的来源说明 */
    val description: String
        get() = when (source) {
            LyricsSource.ONLINE, LyricsSource.DOWNLOADED ->
                "歌词来自网络" + (provider?.let { "（$it）" } ?: "")
            LyricsSource.EDITED -> "歌词已手动修改"
            else -> "歌词来自" + source.label
        }

    val isOnline: Boolean get() = source == LyricsSource.ONLINE || source == LyricsSource.DOWNLOADED

    /** 手动修改过（可以恢复） */
    val isEdited: Boolean get() = source == LyricsSource.EDITED

    companion object {
        val NOT_FOUND = LyricsResult(null, LyricsSource.NONE)
    }
}

/** "已下载的歌词"列表里的一项 */
class DownloadedLyrics(
    /** 对应的歌曲；歌曲已不在曲库（被删除/改了信息）时为 null */
    val track: Track?,
    /** 文件名（不含扩展名），用于删除找不到歌曲的文件 */
    val key: String,
    /** 来源服务器 */
    val provider: String?,
    /** 手动修改过 */
    val edited: Boolean,
    /** 歌词行数 */
    val lineCount: Int,
)

/**
 * 查找并读取歌词。按顺序尝试：
 * 0. 用户手动修改过的歌词（改错别字等，优先级最高）
 * 1. 歌曲同目录下的同名 .lrc
 * 2. 用户授权的"歌词文件夹"（含子文件夹），按"文件名""歌手 - 歌名""歌名"匹配
 * 3. 以前从网上下载（或在"换一份歌词"里选择）并保存在本地的歌词
 * 4. 歌曲文件里自带的歌词（mp3 的 ID3 标签 / flac 的注释）
 * 5. 在线搜索（设置里可关闭、可选服务器）：自动模式下中文歌先查千古八方，英文歌先查 LRCLIB；找到后保存到本地，下次不再联网
 *
 * 在线没找到的歌会记录下来，7 天内不重复搜索；网络错误不记录（下次再试）。
 */
class LyricsRepository(
    private val context: Context,
    private val settings: AppSettings,
) {
    private class Entry(val result: LyricsResult)

    private val cache = LruCache<Long, Entry>(30)

    /** 授权文件夹里所有 .lrc：小写文件名（不含扩展名） → 文件 Uri */
    @Volatile
    private var folderIndex: Map<String, Uri>? = null

    @Volatile
    private var indexedTree: String? = null

    /** 网上下载的歌词保存在 App 私有目录（卸载 App 时自动删除） */
    private val downloadDir: File by lazy {
        File(context.filesDir, "lyrics_online").apply {
            mkdirs()
            // 0.5.4 改进了歌名清理（去掉 _HQ 等），旧版本留下的"没找到"记录作废，重新搜一次
            listFiles()?.filter { it.name.endsWith(".none") }?.forEach { it.delete() }
        }
    }

    private val rangotec = RangotecProvider()
    private val lrclib = LrclibProvider()

    /**
     * 加载歌词。
     * @param allowOnline false 时只查本地（歌曲详情等场景，不触发联网）
     */
    suspend fun load(track: Track, allowOnline: Boolean = true): LyricsResult = withContext(Dispatchers.IO) {
        cache.get(track.id)?.let { entry ->
            // 之前只查过本地没找到、这次允许联网：继续往下查网络
            if (entry.result.found || !allowOnline) return@withContext entry.result
        }

        val key = cacheKey(track)

        // 0–4. 本地能读到的
        readLocal(track)?.let { return@withContext remember(track, it.bytes, it.source, it.provider) }
        val saved = File(downloadDir, "$key.lrc")

        // 5. 在线搜索
        if (!allowOnline || !settings.onlineLyrics.value) {
            return@withContext LyricsResult.NOT_FOUND // 不缓存，打开在线搜索后能再查
        }
        // 有声内容（讲解、朗读等）不在线搜歌词：容易搜到同名歌曲的歌词；需要文字稿可以用"AI 识别歌词"
        if (track.spoken) return@withContext LyricsResult.NOT_FOUND
        val notFoundMarker = File(downloadDir, "$key$NOT_FOUND_EXT")
        if (notFoundMarker.isFile && System.currentTimeMillis() - notFoundMarker.lastModified() < RETRY_AFTER_MS) {
            return@withContext LyricsResult.NOT_FOUND.also { cache.put(track.id, Entry(it)) }
        }

        val providers = when (settings.lyricsServer.value) {
            LyricsServer.RANGOTEC -> listOf(rangotec)
            LyricsServer.LRCLIB -> listOf(lrclib)
            LyricsServer.AUTO ->
                if (track.title.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }) {
                    listOf(rangotec, lrclib)
                } else {
                    listOf(lrclib, rangotec)
                }
        }
        var networkError = false
        for (provider in providers) {
            val lrc = (
                try {
                    provider.fetch(track)
                } catch (e: IOException) {
                    networkError = true
                    null
                } catch (e: Exception) {
                    null // 返回格式异常等，换下一个来源
                }
                ) ?: continue

            // 统一转成标准 LRC 格式，保存到本地，下次直接用
            val standard = LrcParser.parse(lrc)?.let { LrcParser.toStandardLrc(it) } ?: lrc
            runCatching {
                saved.writeText(standard, Charsets.UTF_8)
                File(downloadDir, "$key.src").writeText(provider.displayName)
                notFoundMarker.delete()
            }
            return@withContext remember(track, standard.toByteArray(Charsets.UTF_8), LyricsSource.ONLINE, provider.displayName)
        }

        if (!networkError) {
            runCatching { notFoundMarker.writeText(System.currentTimeMillis().toString()) }
        }
        LyricsResult.NOT_FOUND.also { if (!networkError) cache.put(track.id, Entry(it)) }
    }

    private class LocalLyrics(val bytes: ByteArray, val source: LyricsSource, val provider: String? = null)

    /**
     * 按优先级读取本地歌词（不用内存缓存）。
     * FTP 歌曲同目录的 .lrc 第一次要联网读，读到后保存到歌词下载目录（和在线下载的歌词放一起，
     * 文件名按歌名歌手），之后离线也能显示，也能被歌词搜索找到；[allowNetwork] = false 时只读已保存的。
     */
    private fun readLocal(track: Track, allowNetwork: Boolean = true): LocalLyrics? {
        val key = cacheKey(track)

        // 0. 手动修改过的
        val edited = File(downloadDir, "$key$EDITED_EXT")
        if (edited.isFile) return LocalLyrics(edited.readBytes(), LyricsSource.EDITED)

        // 1–2. 本地 .lrc
        if (track.isRemote) {
            savedLyrics(key)?.let { return it }
            if (allowNetwork) {
                remoteLyrics(track)?.let { bytes ->
                    runCatching {
                        File(downloadDir, "$key.lrc").writeBytes(bytes)
                        File(downloadDir, "$key.src").writeText(FTP_PROVIDER)
                    }
                    return LocalLyrics(bytes, LyricsSource.DOWNLOADED, FTP_PROVIDER)
                }
            }
        } else {
            readSibling(track)?.let { return LocalLyrics(it, LyricsSource.LOCAL_FILE) }
        }
        readFromFolder(track)?.let { return LocalLyrics(it, LyricsSource.LYRICS_FOLDER) }

        // 3. 以前下载过的
        savedLyrics(key)?.let { return it }

        // 4. 歌曲文件内嵌的歌词
        if (!track.isRemote) EmbeddedLyrics.read(context, track)?.let {
            return LocalLyrics(it.toByteArray(Charsets.UTF_8), LyricsSource.EMBEDDED)
        }
        return null
    }

    /** 下载目录里保存的歌词（在线下载的、FTP 同目录读到的） */
    private fun savedLyrics(key: String): LocalLyrics? {
        val saved = File(downloadDir, "$key.lrc")
        if (!saved.isFile) return null
        val provider = File(downloadDir, "$key.src").takeIf { it.isFile }?.readText()?.trim()
        return LocalLyrics(saved.readBytes(), LyricsSource.DOWNLOADED, provider)
    }

    /** 歌词搜索建索引用：只读本地，不联网，不写内存缓存（避免挤掉正在用的歌词） */
    suspend fun readLocalForIndex(track: Track): Lyrics? = withContext(Dispatchers.IO) {
        val local = runCatching { readLocal(track, allowNetwork = false) }.getOrNull() ?: return@withContext null
        val text = runCatching { LrcParser.decode(local.bytes) }.getOrNull() ?: return@withContext null
        runCatching { LrcParser.parse(text) }.getOrNull()
    }

    /** FTP 歌曲同目录的 .lrc（由 AppContainer 设置） */
    @Volatile
    var remoteLyrics: (Track) -> ByteArray? = { null }

    /** 某首歌的歌词变了（加载到新歌词、修改、删除）时通知歌词搜索索引；null = 现在没有歌词或需要重读 */
    @Volatile
    var onLyricsChanged: ((Track, Lyrics?) -> Unit)? = null

    /** 全部下载的歌词被清除时通知（歌词搜索索引要整体重建） */
    @Volatile
    var onAllCleared: (() -> Unit)? = null

    /**
     * 保存手动修改的歌词（改错别字等）。保存为单独的文件，优先级最高；
     * 不改动原来的歌词文件（本地 .lrc、内嵌歌词都不动），随时可以恢复。
     */
    suspend fun saveEdited(track: Track, lyrics: Lyrics): LyricsResult = withContext(Dispatchers.IO) {
        val standard = LrcParser.toStandardLrc(lyrics)
        File(downloadDir, "${cacheKey(track)}$EDITED_EXT").writeText(standard, Charsets.UTF_8)
        remember(track, standard.toByteArray(Charsets.UTF_8), LyricsSource.EDITED)
    }

    /**
     * 保存手动修改的歌词原文（可以改标签、开头说明、时间，增删行）。原样保存，不做格式转换。
     * 没有任何带时间的歌词行时返回 null（不保存）。
     */
    suspend fun saveEditedRaw(track: Track, text: String): LyricsResult? = withContext(Dispatchers.IO) {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim() + "\n"
        LrcParser.parse(normalized) ?: return@withContext null
        File(downloadDir, "${cacheKey(track)}$EDITED_EXT").writeText(normalized, Charsets.UTF_8)
        remember(track, normalized.toByteArray(Charsets.UTF_8), LyricsSource.EDITED)
    }

    /** 读取一份已下载/修改过的歌词原文（修改版优先） */
    suspend fun readRawByKey(key: String): String? = withContext(Dispatchers.IO) {
        val edited = File(downloadDir, "$key$EDITED_EXT")
        val file = if (edited.isFile) edited else File(downloadDir, "$key.lrc")
        runCatching { LrcParser.decode(file.readBytes()) }.getOrNull()
    }

    /** 撤销手动修改，恢复为原来的歌词 */
    suspend fun removeEdited(track: Track): Unit = withContext(Dispatchers.IO) {
        File(downloadDir, "${cacheKey(track)}$EDITED_EXT").delete()
        cache.remove(track.id)
        onLyricsChanged?.invoke(track, null)
    }

    /** 列出已下载/修改过的歌词，按歌曲匹配（找不到歌曲的也列出来，方便删除） */
    suspend fun listDownloaded(tracks: List<Track>): List<DownloadedLyrics> = withContext(Dispatchers.IO) {
        val files = downloadDir.listFiles()?.filter { it.name.endsWith(".lrc") } ?: return@withContext emptyList()
        val byKey = HashMap<String, Track>()
        tracks.forEach { byKey.putIfAbsent(cacheKey(it), it) }
        val keys = files.map { it.name.removeSuffix(EDITED_EXT).removeSuffix(".lrc") }.distinct()
        keys.map { key ->
            val edited = File(downloadDir, "$key$EDITED_EXT")
            val file = if (edited.isFile) edited else File(downloadDir, "$key.lrc")
            val lines = runCatching { LrcParser.parse(LrcParser.decode(file.readBytes()))?.lines?.count { it.text.isNotBlank() } }
                .getOrNull() ?: 0
            DownloadedLyrics(
                track = byKey[key],
                key = key,
                provider = File(downloadDir, "$key.src").takeIf { it.isFile }?.readText()?.trim(),
                edited = edited.isFile,
                lineCount = lines,
            )
        }.sortedWith(compareBy<DownloadedLyrics>({ it.track == null }, { it.track?.title.orEmpty() }))
    }

    /** 读取一份已下载/修改过的歌词（修改版优先） */
    suspend fun readByKey(key: String): Lyrics? = withContext(Dispatchers.IO) {
        val edited = File(downloadDir, "$key$EDITED_EXT")
        val file = if (edited.isFile) edited else File(downloadDir, "$key.lrc")
        runCatching { LrcParser.parse(LrcParser.decode(file.readBytes())) }.getOrNull()
    }

    /** 删除一份找不到对应歌曲的歌词文件 */
    suspend fun deleteByKey(key: String): Unit = withContext(Dispatchers.IO) {
        listOf(".lrc", EDITED_EXT, ".src").forEach { File(downloadDir, "$key$it").delete() }
    }

    /**
     * 删除这首歌从网上下载的歌词（歌词不对时用），并标记为"不再自动下载"。
     * 手动修改的歌词也一起删除；本地 .lrc 文件不会被删除。
     */
    suspend fun deleteDownloaded(track: Track): Unit = withContext(Dispatchers.IO) {
        val key = cacheKey(track)
        File(downloadDir, "$key$EDITED_EXT").delete()
        File(downloadDir, "$key.lrc").delete()
        File(downloadDir, "$key.src").delete()
        // 标记为"没找到"，避免马上又下载回同一份错误歌词（7 天后才会重新搜索）
        runCatching { File(downloadDir, "$key$NOT_FOUND_EXT").writeText(System.currentTimeMillis().toString()) }
        cache.put(track.id, Entry(LyricsResult.NOT_FOUND))
        onLyricsChanged?.invoke(track, null)
    }

    /**
     * "换一份歌词"：用给定的歌名、歌手在两个服务器上搜索，返回排好序的候选（时长接近的在前）。
     * 两个服务器都连不上时抛出 IOException。
     */
    suspend fun searchCandidates(track: Track, title: String, artist: String?): List<LyricsCandidate> =
        withContext(Dispatchers.IO) {
            val all = ArrayList<LyricsCandidate>()
            var errors = 0
            for (provider in listOf(lrclib, rangotec)) {
                try {
                    all += provider.search(title, artist)
                } catch (e: IOException) {
                    errors++
                } catch (e: Exception) {
                    // 返回格式异常，忽略这个服务器
                }
            }
            if (all.isEmpty() && errors == 2) throw IOException("连不上歌词服务器，请检查网络")
            LyricsMatcher.rank(track, all).take(MAX_CANDIDATES)
        }

    /** 用户在"换一份歌词"里选中了一份：保存到本地，以后都用这一份 */
    suspend fun useCandidate(track: Track, candidate: LyricsCandidate): LyricsResult = withContext(Dispatchers.IO) {
        val key = cacheKey(track)
        val lyrics = candidate.lyrics ?: return@withContext LyricsResult.NOT_FOUND
        val standard = LrcParser.toStandardLrc(lyrics)
        File(downloadDir, "$key.lrc").writeText(standard, Charsets.UTF_8)
        File(downloadDir, "$key.src").writeText(candidate.provider)
        File(downloadDir, "$key$NOT_FOUND_EXT").delete()
        remember(track, standard.toByteArray(Charsets.UTF_8), LyricsSource.DOWNLOADED, candidate.provider)
    }

    /** 已下载/修改过的歌词数量（同一首歌的下载版和修改版算一首） */
    suspend fun downloadedCount(): Int = withContext(Dispatchers.IO) {
        downloadDir.listFiles()?.filter { it.name.endsWith(".lrc") }
            ?.map { it.name.removeSuffix(EDITED_EXT).removeSuffix(".lrc") }?.distinct()?.size ?: 0
    }

    /** 换了歌词服务器：清掉"没找到"记录，让没歌词的歌用新服务器再查一次（已下载的保留） */
    suspend fun onServerChanged(): Unit = withContext(Dispatchers.IO) {
        downloadDir.listFiles()?.filter { it.name.endsWith(NOT_FOUND_EXT) }?.forEach { it.delete() }
        cache.evictAll()
    }

    /** 清除全部下载的歌词和"没找到"记录 */
    suspend fun clearDownloaded(): Unit = withContext(Dispatchers.IO) {
        downloadDir.listFiles()?.forEach { it.delete() }
        cache.evictAll()
        onAllCleared?.invoke()
    }

    /** 歌词文件夹变了，或者放了新的 .lrc：清空内存缓存重新找（已下载的保留） */
    fun invalidate() {
        cache.evictAll()
        folderIndex = null
        indexedTree = null
    }

    private fun remember(track: Track, bytes: ByteArray, source: LyricsSource, provider: String? = null): LyricsResult {
        val text = runCatching { LrcParser.decode(bytes) }.getOrNull()
        val lyrics = text?.let { runCatching { LrcParser.parse(it) }.getOrNull() }
        val result = if (lyrics != null) LyricsResult(lyrics, source, provider, raw = text) else LyricsResult.NOT_FOUND
        cache.put(track.id, Entry(result))
        if (lyrics != null) onLyricsChanged?.invoke(track, lyrics)
        return result
    }

    /**
     * 下载歌词的文件名：由"歌名|歌手|时长（秒）"计算，
     * 这样歌曲换了文件夹、或者媒体库重建换了 id，依然能找到已下载的歌词。
     */
    private fun cacheKey(track: Track): String {
        val raw = "${track.title.trim().lowercase()}|${track.artist.orEmpty().trim().lowercase()}|${track.durationMs / 1000}"
        val digest = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun readSibling(track: Track): ByteArray? {
        val base = track.path.substringBeforeLast('.')
        for (ext in listOf(".lrc", ".LRC", ".Lrc")) {
            try {
                val f = File(base + ext)
                if (f.isFile && f.canRead()) return f.readBytes()
            } catch (e: Exception) {
                // 没有权限读取，交给授权文件夹的方式
            }
        }
        return null
    }

    private fun readFromFolder(track: Track): ByteArray? {
        val tree = settings.lyricsTreeUri.value ?: return null
        val index = indexFor(tree)
        val fileBase = track.path.substringAfterLast('/').substringBeforeLast('.')
        val candidates = listOfNotNull(
            fileBase,
            track.artist?.let { "$it - ${track.title}" },
            track.title,
        ).map { it.lowercase() }
        val uri = candidates.firstNotNullOfOrNull { index[it] } ?: return null
        return try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            null
        }
    }

    private fun indexFor(tree: String): Map<String, Uri> {
        val cached = folderIndex
        if (cached != null && indexedTree == tree) return cached
        // "/" 开头 = 简音自己的文件夹浏览选的路径（需要所有文件访问权限）；否则是系统选择器授权的树 URI
        val built = if (tree.startsWith("/")) buildFileIndex(File(tree)) else buildIndex(Uri.parse(tree))
        folderIndex = built
        indexedTree = tree
        return built
    }

    /** 遍历文件夹路径（含子文件夹），收集所有 .lrc */
    private fun buildFileIndex(root: File): Map<String, Uri> {
        val result = HashMap<String, Uri>()
        val queue = ArrayDeque<File>()
        queue += root
        var visitedDirs = 0
        while (queue.isNotEmpty() && visitedDirs < MAX_DIRS) {
            val dir = queue.removeFirst()
            visitedDirs++
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (f in children) {
                if (f.isDirectory) {
                    if (!f.name.startsWith('.')) queue += f
                } else if (f.name.endsWith(".lrc", ignoreCase = true)) {
                    result.putIfAbsent(f.name.substringBeforeLast('.').lowercase(), Uri.fromFile(f))
                }
            }
        }
        return result
    }

    /** 遍历授权文件夹（含子文件夹），收集所有 .lrc */
    private fun buildIndex(treeUri: Uri): Map<String, Uri> {
        val result = HashMap<String, Uri>()
        try {
            val queue = ArrayDeque<String>()
            queue += DocumentsContract.getTreeDocumentId(treeUri)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            var visitedDirs = 0
            while (queue.isNotEmpty() && visitedDirs < MAX_DIRS) {
                val dirId = queue.removeFirst()
                visitedDirs++
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirId)
                context.contentResolver.query(children, projection, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val docId = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2)
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            queue += docId
                        } else if (name.endsWith(".lrc", ignoreCase = true)) {
                            val key = name.substringBeforeLast('.').lowercase()
                            result.putIfAbsent(key, DocumentsContract.buildDocumentUriUsingTree(treeUri, docId))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // 授权失效（比如文件夹被删除），返回已找到的部分
        }
        return result
    }

    companion object {
        /** FTP 同目录读到并保存的歌词，来源显示为这个 */
        const val FTP_PROVIDER = "FTP 同目录"
        /** 最多遍历的文件夹数量，防止误选整个存储时卡太久 */
        private const val MAX_DIRS = 500

        /** 在线没找到的歌，7 天后再重新搜索 */
        private const val MAX_CANDIDATES = 20
        /** "没找到"记录的扩展名（0.5.4 起从 .none 改为 .miss，旧记录全部作废） */
        private const val NOT_FOUND_EXT = ".miss"

        /** 手动修改的歌词 */
        private const val EDITED_EXT = ".edit.lrc"
        private const val RETRY_AFTER_MS = 7L * 24 * 60 * 60 * 1000
    }
}
