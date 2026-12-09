package com.yang.jianyin.library

import android.content.Context
import android.provider.MediaStore
import com.yang.jianyin.data.Track

/**
 * 从系统媒体库（MediaStore）读取全部音频，并修复标签乱码。
 * 系统已经扫描并解析过标签，这里只是查询，几百首歌一般不到一秒。
 */
class MediaStoreScanner(val context: Context) {

    @Suppress("DEPRECATION") // DATA（文件路径）列已标记废弃，但仍可读取，按文件夹过滤需要它
    fun queryAll(): List<Track> {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_MODIFIED,
        )
        // 不按时长过滤：个别老 mp3 系统读不出时长（记为 0），这种自己读一次（见下面）
        val selection: String? = null

        val result = ArrayList<Track>()
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            null,
            null,
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durationCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val dataCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val mimeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val sizeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val modifiedCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)

            while (c.moveToNext()) {
                val path = c.getString(dataCol) ?: continue
                if (path.isBlank()) continue
                val fileName = path.substringAfterLast('/').substringBeforeLast('.')
                val (fileArtist, fileTitle) = TagFixer.parseFileName(fileName)
                val size = c.getLong(sizeCol)

                // 系统记的时长是 0：多半是别的 App（如 EC 文件管理器）复制/移动文件时系统只登记了文件、没读里面的信息
                // （连到电脑上看属性也全是 0，文件本身是好的）。这种自己读一次标签和时长
                val own = if (c.getLong(durationCol) <= 0) metaOf(path, size) else null

                // 标签修复：GBK 乱码还原；彻底损坏的标签丢弃；没有标签时从文件名"歌手 - 歌名"解析
                val tagTitle = TagFixer.fixGbk((own?.title ?: c.getString(titleCol)).cleanTag())
                    ?.takeUnless { TagFixer.isBroken(it) || it == fileName }
                val tagArtist = TagFixer.fixGbk((own?.artist ?: c.getString(artistCol)).cleanTag())
                    ?.takeUnless { TagFixer.isBroken(it) }
                // 没有专辑标签时系统会用文件夹名（如 Music、Download）充当专辑名，这种不显示
                val folderName = path.substringBeforeLast('/').substringAfterLast('/')
                val tagAlbum = TagFixer.fixGbk((own?.album ?: c.getString(albumCol)).cleanTag())
                    ?.takeUnless { TagFixer.isBroken(it) || it.equals(folderName, ignoreCase = true) }

                result += Track(
                    id = c.getLong(idCol),
                    title = tagTitle ?: fileTitle,
                    artist = tagArtist ?: fileArtist,
                    album = tagAlbum,
                    albumId = c.getLong(albumIdCol),
                    durationMs = c.getLong(durationCol).takeIf { it > 0 } ?: own?.durationMs ?: 0L,
                    path = path,
                    mimeType = c.getString(mimeCol),
                    size = c.getLong(sizeCol),
                    dateModified = c.getLong(modifiedCol),
                )
            }
        }
        saveMetaCache()
        return result
    }

    /** 自己读到的标签和时长 */
    private class Meta(val durationMs: Long, val title: String?, val artist: String?, val album: String?)

    /** 系统没读信息的文件，自己读过的结果（路径|大小 → 信息），存到文件里，重启后也不用重新读 */
    private val metaCache: HashMap<String, Meta> by lazy { loadMetaCache() }
    private var metaDirty = false
    private val metaFile get() = java.io.File(context.filesDir, "scan_meta.tsv")

    private fun loadMetaCache(): HashMap<String, Meta> {
        val map = HashMap<String, Meta>()
        runCatching {
            metaFile.takeIf { it.isFile }?.forEachLine { line ->
                val p = line.split('\t')
                if (p.size >= 5) map[p[0]] = Meta(p[1].toLongOrNull() ?: 0L, p[2].ifEmpty { null }, p[3].ifEmpty { null }, p[4].ifEmpty { null })
            }
        }
        return map
    }

    private fun saveMetaCache() {
        if (!metaDirty) return
        metaDirty = false
        runCatching {
            fun clean(v: String?) = v.orEmpty().replace('\t', ' ').replace('\n', ' ')
            metaFile.bufferedWriter().use { w ->
                for ((k, m) in metaCache) {
                    w.write("${clean(k)}\t${m.durationMs}\t${clean(m.title)}\t${clean(m.artist)}\t${clean(m.album)}\n")
                }
            }
        }
    }

    /** 系统没读信息的文件自己读：小于 300 KB 的不读（不会是歌） */
    private fun metaOf(path: String, size: Long): Meta? {
        if (size in 0 until 300 * 1024) return null
        val key = "$path|$size"
        metaCache[key]?.let { return it }
        val meta = runCatching {
            val r = android.media.MediaMetadataRetriever()
            try {
                r.setDataSource(path)
                Meta(
                    durationMs = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                    title = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE),
                    artist = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST),
                    album = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM),
                )
            } finally {
                runCatching { r.release() }
            }
        }.getOrNull() ?: Meta(0L, null, null, null)
        metaCache[key] = meta
        metaDirty = true
        return meta
    }

    /** 系统没读信息（时长为 0）的音频路径：重新扫描时交给系统再读一次 */
    @Suppress("DEPRECATION")
    fun blankPaths(): List<String> {
        val out = ArrayList<String>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media.DATA),
                "(${MediaStore.Audio.Media.DURATION} IS NULL OR ${MediaStore.Audio.Media.DURATION} <= 0) AND ${MediaStore.Audio.Media.SIZE} >= ?",
                arrayOf((300 * 1024).toString()),
                null,
            )?.use { c -> while (c.moveToNext()) c.getString(0)?.let(out::add) }
        }
        return out
    }

    /** 系统媒体库里已收录的全部音频文件路径（不论长短、是否被过滤），用来找出还没收录的文件 */
    @Suppress("DEPRECATION")
    fun indexedPaths(): Set<String> {
        val out = HashSet<String>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Audio.Media.DATA), null, null, null,
            )?.use { c -> while (c.moveToNext()) c.getString(0)?.let(out::add) }
        }
        return out
    }

    /** 去掉空白和系统占位符 "<unknown>" */
    private fun String?.cleanTag(): String? {
        val s = this?.trim()
        return if (s.isNullOrEmpty() || s.equals("<unknown>", ignoreCase = true)) null else s
    }
}
