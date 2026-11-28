package com.yang.jianyin.lyrics

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 歌词和播放进度的对应关系（每首歌单独保存）：
 *
 *     歌词时间 = 播放位置 × scale + offsetMs
 *
 * - offsetMs：整体平移。正数 = 歌词提前显示
 * - scale：速度校正。演唱版本比歌词快/慢一点时，"前面准、后面越来越偏"，用两点对齐算出来
 */
data class LyricSync(val offsetMs: Long = 0L, val scale: Float = 1f) {

    val isDefault: Boolean get() = offsetMs == 0L && scale == 1f

    /** 播放位置 → 歌词时间（用来找当前唱到哪一句） */
    fun lyricTimeAt(positionMs: Long): Long = (positionMs * scale.toDouble()).roundToLong() + offsetMs

    /** 歌词时间 → 播放位置（点某一句跳过去） */
    fun positionOf(lyricTimeMs: Long): Long =
        ((lyricTimeMs - offsetMs) / scale.toDouble()).roundToLong().coerceAtLeast(0L)

    /** 整体再平移 deltaMs（"歌词提前/推后"按钮） */
    fun shifted(deltaMs: Long): LyricSync = copy(offsetMs = offsetMs + deltaMs)

    companion object {
        /** 速度校正的合理范围：超出说明点错了句子，不采用 */
        const val MIN_SCALE = 0.85f
        const val MAX_SCALE = 1.15f

        /** 两点之间至少隔这么久，算出的速度才可靠 */
        const val MIN_TWO_POINT_GAP_MS = 20_000L

        /**
         * 一点对齐：让 lyricTimeMs 这句正好在 positionMs 时显示，速度保持不变。
         */
        fun alignOne(current: LyricSync, lyricTimeMs: Long, positionMs: Long): LyricSync =
            current.copy(offsetMs = lyricTimeMs - (positionMs * current.scale.toDouble()).roundToLong())

        /**
         * 两点对齐：第一句在 p1 时唱、第二句在 p2 时唱，同时算出速度和平移。
         * 两点离得太近或算出的速度不合理时返回 null。
         */
        fun alignTwo(t1: Long, p1: Long, t2: Long, p2: Long): LyricSync? {
            if (abs(p2 - p1) < MIN_TWO_POINT_GAP_MS || t1 == t2) return null
            val scale = (t2 - t1).toDouble() / (p2 - p1).toDouble()
            if (scale < MIN_SCALE || scale > MAX_SCALE) return null
            val offset = (t1 - p1 * scale).roundToLong()
            return LyricSync(offset, scale.toFloat())
        }
    }
}

/** 一次对齐操作记录下来的点：这句歌词（歌词时间）在什么播放位置唱 */
data class AlignPoint(val lyricTimeMs: Long, val positionMs: Long)
