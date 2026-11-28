package com.yang.jianyin.data

/**
 * 当前播放列表来自哪里（播放页顶部、通知栏显示；歌单可以指定均衡器）。
 * playlistId ≥ 0 表示来自某个歌单。
 */
data class QueueSource(val label: String, val playlistId: Long = NO_PLAYLIST) {
    val isPlaylist: Boolean get() = playlistId >= 0

    companion object {
        const val NO_PLAYLIST = -1L
        val ALL = QueueSource("全部歌曲")
        val FAVORITES = QueueSource("我喜欢")
        val RECENT = QueueSource("最近播放")
        val SEARCH = QueueSource("搜索结果")
        fun playlist(id: Long, name: String) = QueueSource(name, id)
        fun autoPlaylist(name: String) = QueueSource("自动歌单 · $name")
    }
}

/**
 * 歌单指定的均衡器：
 * - [FollowGlobal]：跟随全局设置（默认）
 * - [Off]：这个歌单播放时关闭均衡器和低音增强
 * - [Preset]：使用手机自带的某个预设
 * - [Custom]：保存下来的一套自定义频段 + 低音增强
 */
sealed interface PlaylistEq {
    data object FollowGlobal : PlaylistEq
    data object Off : PlaylistEq
    data class Preset(val index: Int, val name: String) : PlaylistEq
    data class Custom(val levels: List<Int>, val bass: Int) : PlaylistEq

    fun encode(): String? = when (this) {
        FollowGlobal -> null
        Off -> "off"
        is Preset -> "preset:$index:$name"
        is Custom -> "custom:${levels.joinToString(",")};$bass"
    }

    companion object {
        fun decode(raw: String?): PlaylistEq = runCatching {
            when {
                raw.isNullOrBlank() -> FollowGlobal
                raw == "off" -> Off
                raw.startsWith("preset:") -> {
                    val parts = raw.removePrefix("preset:").split(":", limit = 2)
                    Preset(parts[0].toInt(), parts.getOrElse(1) { "预设" })
                }
                raw.startsWith("custom:") -> {
                    val body = raw.removePrefix("custom:")
                    val levels = body.substringBefore(';').split(',').filter { it.isNotBlank() }.map { it.toInt() }
                    Custom(levels, body.substringAfter(';', "0").toIntOrNull() ?: 0)
                }
                else -> FollowGlobal
            }
        }.getOrDefault(FollowGlobal)
    }
}
