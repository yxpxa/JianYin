package com.yang.jianyin.playback

import android.app.Notification
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.yang.jianyin.data.AppSettings

/**
 * 让通知栏的信息更紧凑（在 Media3 默认通知的基础上调整）：
 * - 第一行：歌名 · 歌手（原来分两行）
 * - 第二行：当前播放的歌单名（不是从歌单播放时显示专辑）
 * - 不显示"刚刚"这类时间
 *
 * 行距、按钮位置、进度条等由手机系统决定，App 改不了。
 */
@OptIn(UnstableApi::class)
class CompactNotificationProvider(
    private val base: MediaNotification.Provider,
    private val settings: AppSettings,
) : MediaNotification.Provider by base {

    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        // 封面异步加载完成后，默认实现会再回调一次新通知，同样要调整
        val callback = MediaNotification.Provider.Callback { updated ->
            onNotificationChangedCallback.onNotificationChanged(compact(updated, mediaSession))
        }
        return compact(base.createNotification(mediaSession, mediaButtonPreferences, actionFactory, callback), mediaSession)
    }

    private fun compact(notification: MediaNotification, session: MediaSession): MediaNotification {
        runCatching {
            val metadata = session.player.mediaMetadata
            val title = metadata.title?.toString().orEmpty()
            val artist = metadata.artist?.toString().orEmpty()
            val source = settings.queueSource.value
            val second = when {
                source?.isPlaylist == true -> "歌单 · ${source.label}"
                !metadata.albumTitle.isNullOrBlank() -> metadata.albumTitle.toString()
                else -> source?.label
            }
            val extras = notification.notification.extras
            if (title.isNotEmpty()) {
                extras.putCharSequence(Notification.EXTRA_TITLE, if (artist.isEmpty()) title else "$title · $artist")
            }
            if (second.isNullOrBlank()) extras.remove(Notification.EXTRA_TEXT) else extras.putCharSequence(Notification.EXTRA_TEXT, second)
            extras.putBoolean(Notification.EXTRA_SHOW_WHEN, false)
            extras.putBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        }
        return notification
    }
}
