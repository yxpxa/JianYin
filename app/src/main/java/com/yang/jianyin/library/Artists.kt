package com.yang.jianyin.library

import android.icu.text.Collator
import android.icu.util.ULocale
import com.yang.jianyin.data.Track
import com.yang.jianyin.data.TrackDao

/** 一个歌手和他的歌 */
data class ArtistGroup(
    val name: String,
    /** 拼音首字母 A–Z，其他（数字、符号、取不到拼音）为 # */
    val letter: Char,
    /** 按歌名排序 */
    val tracks: List<Track>,
) {
    val coverTrackId: Long get() = tracks.first().id
}

/** 按歌手分组：多个歌手（"A/B"、"A、B"）的歌在每个歌手下都出现；按拼音首字母排列，未知歌手放最后 */
object Artists {
    private val collator: Collator = Collator.getInstance(ULocale.SIMPLIFIED_CHINESE).freeze()
    private val SPLIT = Regex("""\s*[/、;；]\s*""")

    fun split(artist: String): List<String> =
        artist.split(SPLIT).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun group(tracks: List<Track>): List<ArtistGroup> {
        val map = LinkedHashMap<String, MutableList<Track>>()
        for (t in tracks) {
            val names = t.artist?.let(::split).orEmpty().ifEmpty { listOf(Track.UNKNOWN_ARTIST) }
            for (n in names) map.getOrPut(n) { ArrayList() }.add(t)
        }
        return map.map { (name, list) -> ArtistGroup(name, letterOf(name), list.sortedWith(TrackDao.BY_TITLE)) }
            .sortedWith(
                compareBy<ArtistGroup> { it.name == Track.UNKNOWN_ARTIST }
                    .thenBy { if (it.letter == '#') 1 else 0 }
                    .thenBy { it.letter }
                    .then { a, b -> collator.compare(a.name, b.name) },
            )
    }

    private fun letterOf(name: String): Char {
        val c = name.first()
        if (c in 'A'..'Z') return c
        if (c in 'a'..'z') return c.uppercaseChar()
        val initials = runCatching { Pinyin.of(name.take(1)).second }.getOrNull().orEmpty()
        val p = initials.firstOrNull() ?: return '#'
        return if (p in 'a'..'z') p.uppercaseChar() else '#'
    }
}
