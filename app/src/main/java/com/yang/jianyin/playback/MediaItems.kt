package com.yang.jianyin.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.yang.jianyin.data.Track

/**
 * 通知栏、锁屏用的封面：手动更换的或在线下载的封面文件（没有返回 null）。
 * 由 AppContainer 设置。歌曲自带的封面播放器会自己从文件里读出来，不需要这里提供。
 */
object NotificationArtwork {
    @Volatile
    var provider: (Track) -> Uri? = { null }
}

/** 歌曲 → 播放器条目。mediaId 存歌曲 id，服务端据此还原播放地址。 */
fun Track.toMediaItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(id.toString())
        .setUri(contentUri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(displayArtist)
                .setAlbumTitle(album)
                // 有手动/下载的封面时提供给通知栏和锁屏（设置后会代替歌曲自带的封面，
                // 而下载的封面只在歌曲没有自带封面时才会有，手动更换的本来就应该优先）
                .setArtworkUri(runCatching { NotificationArtwork.provider(this) }.getOrNull())
                .build(),
        )
        .build()
