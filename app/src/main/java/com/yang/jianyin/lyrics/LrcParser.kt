package com.yang.jianyin.lyrics

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** 逐字歌词里的一个字或词：从 [startMs] 开始唱，到 [endMs]（没有时为下一个字的开始）结束 */
data class LyricWord(val startMs: Long, val endMs: Long?, val text: String)

/**
 * 一行歌词。
 * [words]：逐字时间（来自 `<mm:ss.xx>` 标记），拼起来正好等于 [text]；没有逐字时间时为 null。
 * [endMs]：这一句的结束时间（千古八方格式的 [开始,结束]），没有时为 null。
 */
data class LyricLine(
    val timeMs: Long,
    val text: String,
    val words: List<LyricWord>? = null,
    val endMs: Long? = null,
)

/** 解析后的歌词（按时间排序） */
class Lyrics(val lines: List<LyricLine>) {

    /** [positionMs] 时应该高亮第几行；还没到第一行时返回 -1 */
    fun indexAt(positionMs: Long): Int {
        var lo = 0
        var hi = lines.size - 1
        var result = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                result = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return result
    }
}

/**
 * .lrc 歌词解析。支持：
 * - `[mm:ss.xx]歌词`、`[mm:ss:xx]`、`[mm:ss]`，以及一行多个时间标签 `[00:12.00][01:30.00]副歌`
 * - `[offset:+500]` 整体偏移
 * - 逐字歌词里的 `<mm:ss.xx>` 标记：从文字里去掉，时间保存在 [LyricLine.words]（卡拉OK 效果用）
 * - 千古八方歌词库的"起止时间"格式 `[00:01:230,00:04:560]`（开始时间 + [LyricLine.endMs]）
 * - 文件编码自动识别：UTF-8（带不带 BOM 都行）、UTF-16、GBK
 */
object LrcParser {

    // 可选的 ",结束时间" 部分用于兼容千古八方的 [mm:ss:mmm,mm:ss:mmm]
    private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?(?:,(?:(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?)?[^\]]*)?]""")
    private val OFFSET_TAG = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val WORD_TAG = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
    private val GBK: Charset = Charset.forName("GBK")

    fun parse(content: String): Lyrics? {
        var offsetMs = 0L
        val result = ArrayList<LyricLine>()

        for (raw in content.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue

            OFFSET_TAG.find(line)?.let { m ->
                offsetMs = m.groupValues[1].toLongOrNull() ?: 0L
            }

            // 取出行首连续的时间标签
            val times = ArrayList<Long>()
            var endMs: Long? = null
            var rest = line
            while (true) {
                val m = TIME_TAG.find(rest) ?: break
                if (m.range.first != 0) break
                times += toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                if (m.groupValues[4].isNotEmpty()) endMs = toMillis(m.groupValues[4], m.groupValues[5], m.groupValues[6])
                rest = rest.substring(m.range.last + 1)
            }
            if (times.isEmpty()) continue // [ti:]、[ar:] 等信息标签，跳过

            if (WORD_TAG.containsMatchIn(rest)) {
                // 逐字歌词：只用于只有一个时间标签的行（多个时间标签的副歌逐字时间对不上，退回普通行）
                val parsed = parseWords(rest, times[0])
                if (parsed != null && times.size == 1) {
                    result += LyricLine(times[0], parsed.first, parsed.second, endMs ?: parsed.second.lastOrNull()?.endMs)
                    continue
                }
            }
            val text = WORD_TAG.replace(rest, "").trim()
            for (t in times) result += LyricLine(t, text, endMs = endMs?.takeIf { times.size == 1 })
        }

        if (result.isEmpty()) return null
        // 标准约定：offset 为正表示歌词整体提前
        fun shift(t: Long) = (t - offsetMs).coerceAtLeast(0L)
        val shifted = result
            .map { l ->
                if (offsetMs == 0L) l else l.copy(
                    timeMs = shift(l.timeMs),
                    endMs = l.endMs?.let(::shift),
                    words = l.words?.map { w -> w.copy(startMs = shift(w.startMs), endMs = w.endMs?.let(::shift)) },
                )
            }
            .sortedBy { it.timeMs }
        return Lyrics(shifted)
    }

    /**
     * 解析一行逐字歌词 `<00:12.00>我<00:12.40>爱<00:12.80>你<00:13.20>`（第一个字前可以没有标记，用行时间）。
     * 返回（去掉标记、首尾空白后的文字，逐字时间）；字的文字拼起来正好等于返回的文字。
     */
    private fun parseWords(rest: String, lineTime: Long): Pair<String, List<LyricWord>>? {
        val tags = WORD_TAG.findAll(rest).toList()
        if (tags.isEmpty()) return null
        val raw = ArrayList<Pair<Long, String>>() // 开始时间, 文字
        val prefix = rest.substring(0, tags[0].range.first)
        if (prefix.isNotBlank()) raw += lineTime to prefix
        for ((k, m) in tags.withIndex()) {
            val textEnd = if (k + 1 < tags.size) tags[k + 1].range.first else rest.length
            raw += toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3]) to rest.substring(m.range.last + 1, textEnd)
        }
        // 每个字的结束 = 下一个标记的时间（最后一个空文字的标记只用来表示结束）
        val words = ArrayList<LyricWord>()
        for ((k, item) in raw.withIndex()) {
            val end = raw.getOrNull(k + 1)?.first
            if (item.second.isNotEmpty()) words += LyricWord(item.first, end, item.second)
        }
        if (words.isEmpty()) return null
        // 去掉首尾空白，保持"字拼起来 = 文字"
        val first = words.first()
        words[0] = first.copy(text = first.text.trimStart())
        val last = words.last()
        words[words.size - 1] = last.copy(text = last.text.trimEnd())
        val cleaned = words.filter { it.text.isNotEmpty() }
        if (cleaned.isEmpty()) return null
        return cleaned.joinToString("") { it.text } to cleaned
    }

    private fun toMillis(minStr: String, secStr: String, frac: String): Long {
        val min = minStr.toLong()
        val sec = secStr.toLong()
        val fracMs = when (frac.length) {
            0 -> 0L
            1 -> frac.toLong() * 100
            2 -> frac.toLong() * 10
            else -> frac.take(3).toLong()
        }
        return min * 60_000 + sec * 1000 + fracMs
    }

    /** 转成标准 LRC 文本（[mm:ss.xx]歌词），下载的歌词统一用这个格式保存；有逐字时间的行保留 <mm:ss.xx> 标记 */
    fun toStandardLrc(lyrics: Lyrics): String = buildString {
        for (line in lyrics.lines) {
            append('[').append(timeText(line.timeMs)).append(']')
            val words = line.words
            if (words.isNullOrEmpty()) {
                append(line.text)
            } else {
                for (w in words) append('<').append(timeText(w.startMs)).append('>').append(w.text)
                val end = words.last().endMs ?: line.endMs
                if (end != null) append('<').append(timeText(end)).append('>')
            }
            append('\n')
        }
    }

    private fun timeText(ms: Long): String =
        String.format(java.util.Locale.US, "%02d:%02d.%02d", ms / 60_000, (ms / 1000) % 60, (ms % 1000) / 10)

    /** 把文件字节解码成文字，自动识别编码 */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        // 没有 BOM：先严格按 UTF-8 解码，失败说明是 GBK（国内老歌词文件很常见）
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: CharacterCodingException) {
            String(bytes, GBK)
        }
    }
}
