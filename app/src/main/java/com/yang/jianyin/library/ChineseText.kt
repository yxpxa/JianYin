package com.yang.jianyin.library

import android.icu.text.Transliterator
import android.os.Build
import java.text.Normalizer

/**
 * 搜索用的文字规范化：繁体转简体、全角转半角、英文转小写、去掉空格和标点。
 * 这样输入"后来"能搜到歌词里的"後來"，输入繁体也能搜到简体；"Hello, World" 和 "helloworld" 视为相同。
 * 繁简转换用系统自带的 ICU（Android 10+）；更早的系统不做繁简转换，其余照常。
 */
object ChineseText {
    private val t2s: Transliterator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { Transliterator.getInstance("Traditional-Simplified") }.getOrNull()
        } else {
            null
        }

    /** 繁体转简体（不支持时原样返回） */
    fun toSimplified(text: String): String {
        val t = t2s ?: return text
        if (text.none { it.code >= 0x3400 }) return text // 没有汉字，省掉转换
        return runCatching { synchronized(t) { t.transliterate(text) } }.getOrDefault(text)
    }

    /** 规范化为只含字母和数字的小写简体串 */
    fun normalize(text: String): String {
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val simplified = toSimplified(nfkc)
        val sb = StringBuilder(simplified.length)
        for (ch in simplified) {
            if (Character.isLetterOrDigit(ch)) sb.append(ch.lowercaseChar())
        }
        return sb.toString()
    }
}
