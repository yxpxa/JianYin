package com.yang.jianyin.library

import android.icu.text.Transliterator
import android.os.Build
import com.yang.jianyin.data.Track

/**
 * 歌曲搜索：支持歌名、歌手、专辑、AI 标签的中文/英文关键字，
 * 以及拼音全拼（zhoujielun）和首字母（zjl）；繁体、简体互相能搜到。
 * 拼音转换用系统自带的 ICU（Android 10+）；更早的系统只支持文字搜索。
 */
class SearchIndex(tracks: List<Track>, tags: Map<Long, List<String>> = emptyMap()) {

    private class Entry(
        val track: Track,
        /** 歌名 + 歌手 + 专辑，小写，去空格 */
        val text: String,
        /** 拼音全拼，无空格 */
        val pinyin: String,
        /** 拼音首字母 */
        val initials: String,
    )

    private val entries: List<Entry> = tracks.map { t ->
        val combined = listOfNotNull(t.title, t.artist, t.album).joinToString(" ")
        val (full, initials) = Pinyin.of(combined)
        // AI 标签也参与文字搜索（如搜"伤感""粤语"），但不参与拼音匹配，避免误匹配
        val tagText = tags[t.id]?.joinToString("").orEmpty()
        Entry(
            track = t,
            // 繁体歌名也能用简体搜到（反过来也行，关键字同样转简体）
            text = ChineseText.toSimplified(combined + tagText).lowercase().replace(" ", ""),
            pinyin = full,
            initials = initials,
        )
    }

    fun search(query: String): List<Track> {
        val q = ChineseText.toSimplified(query.trim()).lowercase().replace(" ", "")
        if (q.isEmpty()) return emptyList()
        val asciiOnly = q.all { it in 'a'..'z' || it in '0'..'9' }
        return entries.filter { e ->
            q in e.text || (asciiOnly && (q in e.pinyin || q in e.initials))
        }.map { it.track }
    }
}

/** 汉字转拼音（系统 ICU） */
object Pinyin {
    private val transliterator: Transliterator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { Transliterator.getInstance("Han-Latin; Latin-ASCII; Lower") }.getOrNull()
        } else {
            null
        }

    /** 返回（全拼, 首字母）；系统不支持时返回两个空串 */
    fun of(text: String): Pair<String, String> {
        val t = transliterator ?: return "" to ""
        val latin = runCatching { synchronized(t) { t.transliterate(text) } }.getOrNull() ?: return "" to ""
        val words = latin.split(' ', '\t', '-', '·', '.', ',', '(', ')').filter { it.isNotBlank() }
        val full = words.joinToString("") { w -> w.filter { it in 'a'..'z' || it in '0'..'9' } }
        val initials = words.mapNotNull { w -> w.firstOrNull { it in 'a'..'z' || it in '0'..'9' } }
            .joinToString("")
        return full to initials
    }
}
