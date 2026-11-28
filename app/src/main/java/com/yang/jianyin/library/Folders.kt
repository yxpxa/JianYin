package com.yang.jianyin.library

import com.yang.jianyin.data.Track

/** 一个有歌的文件夹（平铺显示，不分层级） */
data class MusicFolder(
    /** 绝对路径，不带结尾 / */
    val path: String,
    val trackCount: Int,
    /** 这个文件夹（或它的上级）被排除了 */
    val excluded: Boolean,
    /** 排除的是它自己（false 表示是上级文件夹被排除，连带它） */
    val excludedSelf: Boolean,
    /** 封面用：文件夹里的第一首 */
    val coverTrackId: Long,
) {
    val name: String get() = path.substringAfterLast('/').ifEmpty { path }

    /** 上级路径，去掉 /storage/emulated/0 这种前缀，显示更短 */
    val parentLabel: String
        get() = shortPath(path.substringBeforeLast('/', ""))
}

object Folders {

    fun parentOf(track: Track): String = track.path.substringBeforeLast('/', "")

    /** 按文件夹分组，文件夹按名字排序（数字按大小：第2集 排在 第10集 前面） */
    fun group(tracks: List<Track>, excluded: Set<String>): List<MusicFolder> {
        val prefixes = excluded.map { it.trimEnd('/') + "/" }
        return tracks.groupBy(::parentOf)
            .filterKeys { it.isNotEmpty() }
            .map { (path, list) ->
                MusicFolder(
                    path = path,
                    trackCount = list.size,
                    excluded = prefixes.any { "$path/".startsWith(it) },
                    excludedSelf = "$path/" in prefixes,
                    coverTrackId = list.minWith(BY_FILE_NAME).id,
                )
            }
            .sortedWith(compareBy<MusicFolder, String>(NaturalOrder) { it.name }.thenBy { it.path })
    }

    /** 文件夹里的歌按文件名排序（按 01、02… 整理过的老歌单保持原来的顺序） */
    val BY_FILE_NAME: Comparator<Track> = compareBy(NaturalOrder) { it.path.substringAfterLast('/') }

    /** 自然排序：忽略大小写，连续的数字按数值比较 */
    object NaturalOrder : Comparator<String> {
        override fun compare(a: String, b: String): Int {
            var i = 0
            var j = 0
            while (i < a.length && j < b.length) {
                val ca = a[i]
                val cb = b[j]
                if (ca.isDigit() && cb.isDigit()) {
                    val si = i
                    val sj = j
                    while (i < a.length && a[i].isDigit()) i++
                    while (j < b.length && b[j].isDigit()) j++
                    val na = a.substring(si, i).trimStart('0')
                    val nb = b.substring(sj, j).trimStart('0')
                    if (na.length != nb.length) return na.length - nb.length
                    val c = na.compareTo(nb)
                    if (c != 0) return c
                } else {
                    val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                    if (c != 0) return c
                    i++
                    j++
                }
            }
            return (a.length - i) - (b.length - j)
        }
    }
}

/** /storage/emulated/0/Music/老歌 → 手机存储/Music/老歌 */
fun shortPath(path: String): String = when {
    path.startsWith("/storage/emulated/0") -> "手机存储" + path.removePrefix("/storage/emulated/0")
    path.startsWith("/storage/") -> "存储卡/" + path.removePrefix("/storage/").substringAfter('/', "")
    else -> path
}.trimEnd('/')
