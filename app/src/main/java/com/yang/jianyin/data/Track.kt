package com.yang.jianyin.data

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore

/** 一首歌曲。id 就是系统 MediaStore 里的 _ID，播放时用它拼出 content:// 地址。 */
data class Track(
    val id: Long,
    val title: String,
    val artist: String?,
    val album: String?,
    val albumId: Long,
    val durationMs: Long,
    /** 文件绝对路径：用于按文件夹过滤，以后找同名 .lrc 歌词也用它 */
    val path: String,
    val mimeType: String?,
    val size: Long,
    /** 文件修改时间（秒） */
    val dateModified: Long,
) {
    val contentUri: Uri
        get() = contentUriOf(id)

    val displayArtist: String
        get() = artist ?: UNKNOWN_ARTIST

    /** 列表第二行：歌手 · 专辑 */
    val subtitle: String
        get() = if (album.isNullOrBlank()) displayArtist else "$displayArtist · $album"

    companion object {
        const val UNKNOWN_ARTIST = "未知歌手"

        fun contentUriOf(id: Long): Uri =
            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
    }
}
