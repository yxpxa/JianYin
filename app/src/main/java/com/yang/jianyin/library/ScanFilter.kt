package com.yang.jianyin.library

import com.yang.jianyin.data.Track

/**
 * 扫描过滤规则：把微信/QQ 语音、通话录音、铃声、很短的提示音排除掉。
 * 以后会在设置里做成可调（文件夹白名单/黑名单、最短时长）。
 */
object ScanFilter {

    /** 默认：短于 30 秒的音频不算歌曲 */
    const val MIN_DURATION_MS = 30_000L

    /** 最短时长（设置 → 音乐库 → 最短歌曲时长 可改，启动时由 AppSettings 设置） */
    @Volatile
    var minDurationMs: Long = MIN_DURATION_MS

    /** 支持的格式：以 mp3 为主，兼容 flac 等常见格式 */
    private val SUPPORTED_EXTENSIONS = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav")

    /** 路径里包含这些片段的文件会被排除（统一转成小写比较） */
    private val EXCLUDED_PATH_PARTS = listOf(
        "/tencent/micromsg/",          // 旧版微信
        "/android/data/",              // 各 App 的私有数据（微信语音、缓存等）
        "/android/media/com.tencent.", // 新版微信、QQ 的媒体目录
        "/callrecord",                 // 通话录音
        "/sounds/",                    // 华为录音机默认目录
        "/recordings/",
        "/record/",
        "/ringtones/",
        "/notifications/",
        "/alarms/",
    )

    fun accept(track: Track): Boolean {
        if (track.durationMs < minDurationMs) return false
        val path = track.path.lowercase()
        val ext = path.substringAfterLast('.', "")
        if (ext !in SUPPORTED_EXTENSIONS) return false
        return EXCLUDED_PATH_PARTS.none { it in path }
    }
}
