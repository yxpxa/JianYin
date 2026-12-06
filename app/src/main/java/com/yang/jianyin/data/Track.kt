package com.yang.jianyin.data

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore

/**
 * 一首歌曲。手机里的歌 id 就是系统 MediaStore 里的 _ID（正数），播放时用它拼出 content:// 地址；
 * FTP 上的歌 id 是负数，[path] 是 jyftp://服务器id/路径（见 ftp/FtpUris）。
 */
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
    /** 有声内容（讲解、朗读、访谈等，不是歌曲）：AI 按内容介绍、不插播 AI 播客、不在线搜歌词 */
    val spoken: Boolean = false,
    /** 手动填写的版权信息（null = 用文件里的；"" = 不显示文件里的） */
    val copyright: String? = null,
) {
    val contentUri: Uri
        get() = if (isRemote) Uri.parse(path) else contentUriOf(id)

    /** FTP 上的歌（不在手机里） */
    val isRemote: Boolean
        get() = id < 0

    val displayArtist: String
        get() = artist ?: UNKNOWN_ARTIST

    /** 列表第二行：歌手 · 专辑 */
    val subtitle: String
        get() = if (album.isNullOrBlank()) displayArtist else "$displayArtist · $album"

    companion object {
        const val UNKNOWN_ARTIST = "未知歌手"

        /** 歌曲 id → 播放地址；FTP 歌曲（负数 id）通过 [remoteUri] 查 */
        fun contentUriOf(id: Long): Uri =
            if (id < 0) remoteUri(id) ?: Uri.EMPTY
            else ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)

        /** 由 AppContainer 设置：FTP 歌曲 id → jyftp:// 地址 */
        @Volatile
        var remoteUri: (Long) -> Uri? = { null }
    }
}
