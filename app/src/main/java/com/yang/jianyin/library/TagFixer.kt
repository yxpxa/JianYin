package com.yang.jianyin.library

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 修复歌曲标签乱码。
 *
 * 很多老 mp3 的标签是 GBK 编码，但系统按 ISO-8859-1（拉丁文）解码，
 * 于是"周杰伦"会变成"ÖÜ½ÜÂ×"这种乱码。这类乱码的特点：所有字符都在 0x00–0xFF 之间。
 * 把它按 ISO-8859-1 还原成原始字节，再用 GBK 重新解码，就能得到正确的中文。
 */
object TagFixer {

    private val GBK: Charset = Charset.forName("GBK")

    /** 返回修复后的文字；不是这种乱码时原样返回 */
    fun fixGbk(text: String?): String? {
        if (text == null) return null
        // 没有 0x80–0xFF 的字符：纯英文/数字，不需要处理
        if (text.none { it.code in 0x80..0xFF }) return text
        // 已经有正常的中文等字符：说明系统解码是对的
        if (text.any { it.code > 0xFF }) return text

        val decoded = try {
            GBK.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(text.toByteArray(Charsets.ISO_8859_1)))
                .toString()
        } catch (e: CharacterCodingException) {
            return text // 不是合法的 GBK 字节，可能本来就是带重音符号的西文，保持原样
        }
        // 解出来确实含有汉字才采用，避免把正常的西文（如 Café）误改
        val hasHan = decoded.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        return if (hasHan) decoded.trim() else text
    }

    /** 含有 �（解码失败的替换符）说明标签已经损坏，无法还原 */
    fun isBroken(text: String?): Boolean = text != null && '�' in text

    /**
     * 从文件名解析"歌手 - 歌名"。
     * 例："周杰伦 - 晴天" → ("周杰伦", "晴天")；没有分隔符时歌手为 null。
     */
    fun parseFileName(fileName: String): Pair<String?, String> {
        val parts = fileName.split(" - ", limit = 2)
        return if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
            parts[0].trim() to parts[1].trim()
        } else {
            null to fileName.trim()
        }
    }
}
