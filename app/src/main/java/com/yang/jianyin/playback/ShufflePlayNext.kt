package com.yang.jianyin.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import com.yang.jianyin.data.Track

/**
 * 随机模式下的"下一首播放"。
 * 播放器默认把新加的歌插到随机顺序里的随机位置，所以这里直接改随机顺序：
 * 保持原来的顺序不变，只把这首放到当前这首后面。
 */
@OptIn(UnstableApi::class)
object ShufflePlayNext {

    fun insert(player: ExoPlayer, track: Track) {
        val id = track.id.toString()
        val current = player.currentMediaItemIndex
        if (current == C.INDEX_UNSET) return
        val existing = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == id }
        if (existing == current) return

        // 记下现在的随机顺序（按播放顺序排列的条目位置）
        val order = currentOrder(player)
        val target: Int
        if (existing != null) {
            target = existing
            order.remove(existing)
        } else {
            player.addMediaItem(track.toMediaItem()) // 加在列表末尾，位置 = 原来的总数
            target = player.mediaItemCount - 1
            order.remove(target) // 防御：万一已被默认随机顺序算进去
        }
        val pos = order.indexOf(current)
        if (pos < 0) return
        order.add(pos + 1, target)
        if (order.size == player.mediaItemCount) {
            player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order.toIntArray(), System.nanoTime()))
        }
    }

    private fun currentOrder(player: Player): MutableList<Int> {
        val timeline = player.currentTimeline
        val result = ArrayList<Int>(player.mediaItemCount)
        if (timeline.isEmpty) return result
        var i = timeline.getFirstWindowIndex(true)
        var guard = 0
        while (i != C.INDEX_UNSET && guard < timeline.windowCount) {
            result += i
            i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
            guard++
        }
        return result
    }
}
