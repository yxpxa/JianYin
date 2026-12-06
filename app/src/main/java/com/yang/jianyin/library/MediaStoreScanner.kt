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
        val selection = "${MediaStore.Audio.Media.DURATION} > 0"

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

                // 标签修复：GBK 乱码还原；彻底损坏的标签丢弃；没有标签时从文件名"歌手 - 歌名"解析
                val tagTitle = TagFixer.fixGbk(c.getString(titleCol).cleanTag())
                    ?.takeUnless { TagFixer.isBroken(it) || it == fileName }
                val tagArtist = TagFixer.fixGbk(c.getString(artistCol).cleanTag())
                    ?.takeUnless { TagFixer.isBroken(it) }
                // 没有专辑标签时系统会用文件夹名（如 Music、Download）充当专辑名，这种不显示
                val folderName = path.substringBeforeLast('/').substringAfterLast('/')
                val tagAlbum = TagFixer.fixGbk(c.getString(albumCol).cleanTag())
                    ?.takeUnless { TagFixer.isBroken(it) || it.equals(folderName, ignoreCase = true) }

                result += Track(
                    id = c.getLong(idCol),
                    title = tagTitle ?: fileTitle,
                    artist = tagArtist ?: fileArtist,
                    album = tagAlbum,
                    albumId = c.getLong(albumIdCol),
                    durationMs = c.getLong(durationCol),
                    path = path,
                    mimeType = c.getString(mimeCol),
                    size = c.getLong(sizeCol),
                    dateModified = c.getLong(modifiedCol),
                )
            }
        }
        return result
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
