package com.yang.jianyin.playback

import androidx.media3.common.Player

/** 播放模式：列表循环 → 单曲循环 → 随机播放 → 列表循环…… */
enum class PlayMode(val label: String) {
    LIST_LOOP("列表循环"),
    SINGLE_LOOP("单曲循环"),
    SHUFFLE("随机播放");

    fun next(): PlayMode = entries[(ordinal + 1) % entries.size]

    /** 写入播放器 */
    fun applyTo(player: Player) {
        player.repeatMode = if (this == SINGLE_LOOP) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_ALL
        player.shuffleModeEnabled = this == SHUFFLE
    }

    companion object {
        /** 从播放器当前状态读出模式 */
        fun of(player: Player): PlayMode = when {
            player.shuffleModeEnabled -> SHUFFLE
            player.repeatMode == Player.REPEAT_MODE_ONE -> SINGLE_LOOP
            else -> LIST_LOOP
        }

        fun fromOrdinal(value: Int): PlayMode = entries.getOrElse(value) { LIST_LOOP }
    }
}
