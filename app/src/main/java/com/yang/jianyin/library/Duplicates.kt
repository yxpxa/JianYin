package com.yang.jianyin.library

import com.yang.jianyin.data.Track
import com.yang.jianyin.lyrics.LyricsMatcher

/**
 * 完全相同的歌：文件大小（字节）和时长完全一致，视为同一个文件的多份拷贝。
 * 自动只在曲库里保留一份（kept），其余（copies）隐藏，可以在"重复歌曲"里删除文件。
 */
data class ExactDuplicateGroup(val kept: Track, val copies: List<Track>)

/**
 * 同名歌曲：歌名一样（去掉括号、"_HQ" 等标记后比较），但不是同一个文件——
 * 不同歌手翻唱、同一歌手的不同版本（Live/录音室）、或恰好同名的两首歌。
 * 由用户选择保留哪一首，或者全部保留。
 */
data class SameTitleGroup(
    /** 规范化后的歌名，用来记住用户的选择 */
    val key: String,
    val title: String,
    val tracks: List<Track>,
    /** 用户选择保留的路径；"*" = 全部保留；null = 还没选 */
    val keptPath: String?,
) {
    val resolved: Boolean get() = keptPath != null
    val keepAll: Boolean get() = keptPath == KEEP_ALL

    /** 在曲库里隐藏的歌（选了保留某一首后，其余的） */
    val hidden: List<Track>
        get() = if (keptPath == null || keptPath == KEEP_ALL) emptyList() else tracks.filter { it.path != keptPath }

    companion object {
        const val KEEP_ALL = "*"
    }
}

data class DuplicateReport(
    val exact: List<ExactDuplicateGroup> = emptyList(),
    val sameTitle: List<SameTitleGroup> = emptyList(),
) {
    /** 不在曲库里显示的歌 */
    val hiddenIds: Set<Long> by lazy {
        buildSet {
            exact.forEach { g -> g.copies.forEach { add(it.id) } }
            sameTitle.forEach { g -> g.hidden.forEach { add(it.id) } }
        }
    }

    /** 自动隐藏的完全相同的多余拷贝数 */
    val exactCopyCount: Int get() = exact.sumOf { it.copies.size }

    /** 还没选择的同名歌曲组数 */
    val unresolvedCount: Int get() = sameTitle.count { !it.resolved }

    val isEmpty: Boolean get() = exact.isEmpty() && sameTitle.isEmpty()
}

object DuplicateFinder {

    fun find(tracks: List<Track>, choices: Map<String, String>): DuplicateReport {
        // 1. 完全相同：大小 + 时长一致
        val exact = tracks
            .filter { it.size > 0 && it.durationMs > 0 }
            .groupBy { it.size to it.durationMs }
            .values
            .filter { it.size > 1 }
            .map { group ->
                // 保留路径最短的那份（通常是整理好的音乐文件夹），一样长时保留最早的
                val sorted = group.sortedWith(compareBy<Track>({ it.path.length }, { it.dateModified }, { it.path }))
                ExactDuplicateGroup(kept = sorted.first(), copies = sorted.drop(1))
            }
            .sortedBy { it.kept.title }
        val copyIds = exact.flatMap { g -> g.copies.map { it.id } }.toSet()

        // 2. 同名：在去掉完全相同的拷贝后，按规范化歌名分组
        val sameTitle = tracks
            .filter { it.id !in copyIds }
            .groupBy { titleKey(it.title) }
            .filter { (key, group) -> key.isNotEmpty() && group.size > 1 }
            .map { (key, group) ->
                val choice = choices[key]
                // 选择的那首已经不在了（被删除）：当作还没选
                val kept = choice?.takeIf { it == SameTitleGroup.KEEP_ALL || group.any { t -> t.path == it } }
                SameTitleGroup(
                    key = key,
                    title = LyricsMatcher.cleanTitle(group.first().title),
                    tracks = group.sortedWith(compareBy<Track>({ it.artist.orEmpty() }, { it.path })),
                    keptPath = kept,
                )
            }
            .sortedWith(compareBy<SameTitleGroup>({ it.resolved }, { it.title }))

        return DuplicateReport(exact, sameTitle)
    }

    /** 分组用的歌名：去掉括号、音质/版本标记、空格和标点，转小写 */
    fun titleKey(title: String): String =
        LyricsMatcher.cleanTitle(title).lowercase().filter { it.isLetterOrDigit() }
}
