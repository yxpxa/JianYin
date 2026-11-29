package com.yang.jianyin.playback

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/**
 * 车载蓝牙歌词：交给 MediaSession 的播放器外面再包一层，
 * 需要时把"当前这首"的歌名换成正在唱的那句歌词、歌手换成"歌名 - 歌手"。
 * 车机通过蓝牙（AVRCP）只能拿到歌名、歌手这类信息，这是目前车机显示歌词通用的做法。
 *
 * 只改发给系统（通知栏、锁屏、蓝牙）的信息，播放器本身和简音界面不受影响。
 * 所有调用都在主线程。
 */
@OptIn(UnstableApi::class)
class LyricsPushPlayer(player: Player) : ForwardingSimpleBasePlayer(player) {

    private var line: String? = null
    private var subtitle: String? = null

    /** 显示 [text] 这句歌词；null 表示恢复正常的歌名歌手 */
    fun push(text: String?, subtitle: String?) {
        check(Looper.myLooper() == applicationLooper)
        val newLine = text?.takeIf { it.isNotBlank() }
        val newSub = if (newLine == null) null else subtitle
        if (newLine == line && newSub == this.subtitle) return
        line = newLine
        this.subtitle = newSub
        invalidateState()
    }

    override fun getState(): SimpleBasePlayer.State {
        val state = super.getState()
        val text = line ?: return state
        val p = player
        if (!p.isCommandAvailable(Player.COMMAND_GET_TIMELINE) || !p.isCommandAvailable(Player.COMMAND_GET_METADATA)) {
            return state
        }
        if (p.currentTimeline.isEmpty) return state
        val metadata = p.mediaMetadata.buildUpon()
            .setTitle(text)
            .setDisplayTitle(text)
            .setArtist(subtitle)
            .build()
        val tracks = if (p.isCommandAvailable(Player.COMMAND_GET_TRACKS)) p.currentTracks else Tracks.EMPTY
        return state.buildUpon().setPlaylist(p.currentTimeline, tracks, metadata).build()
    }
}
