package com.yang.jianyin.lyrics

import com.yang.jianyin.ai.AsrSentence
import com.yang.jianyin.ai.AsrWord
import com.yang.jianyin.library.ChineseText

/**
 * AI 识别歌词的纯逻辑部分（不联网）：选哪一段去识别、识别结果和歌词像不像、把识别结果整理成歌词。
 */
object AiLyrics {

    /** 核对用的片段长度 */
    const val CLIP_MS = 30_000L

    /**
     * 选人声最多的 30 秒：有人声曲线时取能量总和最大的窗口；没有时取 30% 处（一般已经过了前奏）。
     */
    fun pickClip(durationMs: Long, onsets: VocalOnsets?): Long {
        if (durationMs <= CLIP_MS + 2000) return 0L
        val v = onsets
        if (v == null || v.frames < 100) return (durationMs * 0.3).toLong().coerceAtMost(durationMs - CLIP_MS)
        val win = (CLIP_MS / v.hopMs).toInt()
        val last = minOf(v.frames, (durationMs / v.hopMs).toInt())
        if (last <= win) return 0L
        var sum = 0.0
        for (f in 0 until win) sum += v.energy(f)
        var best = sum
        var bestStart = 0
        for (f in win until last) {
            sum += v.energy(f) - v.energy(f - win)
            if (sum > best) {
                best = sum
                bestStart = f - win + 1
            }
        }
        return bestStart.toLong() * v.hopMs
    }

    enum class Verdict { MATCH, PARTIAL, MISMATCH, NO_VOICE, NO_LYRICS }

    class CheckResult(
        val verdict: Verdict,
        /** 识别出的文字 */
        val transcript: String,
        /** 和整首歌词的相似度 0～1 */
        val score: Float,
        /** 和这 30 秒对应位置歌词的相似度（判断时间是否对得上） */
        val windowScore: Float,
        val clipStartMs: Long,
    )

    /**
     * 判断识别出的文字和歌词是不是同一首。用"两个字的组合"重合比例，对识别错个别字、标点、繁简不敏感。
     * [lyricTimeAt]：播放位置 → 歌词时间（考虑了歌词对齐）。
     */
    fun check(transcript: String, lyrics: Lyrics?, clipStartMs: Long, lyricTimeAt: (Long) -> Long): CheckResult {
        val t = ChineseText.normalize(transcript)
        if (t.length < 6) return CheckResult(Verdict.NO_VOICE, transcript, 0f, 0f, clipStartMs)
        if (lyrics == null || lyrics.lines.none { it.text.isNotBlank() }) {
            return CheckResult(Verdict.NO_LYRICS, transcript, 0f, 0f, clipStartMs)
        }
        val all = lyrics.lines.joinToString("") { it.text }
        val score = overlap(t, ChineseText.normalize(all))
        val from = lyricTimeAt(clipStartMs) - 10_000
        val to = lyricTimeAt(clipStartMs + CLIP_MS) + 10_000
        val window = lyrics.lines.filter { it.timeMs in from..to }.joinToString("") { it.text }
        val windowScore = if (window.isBlank()) 0f else overlap(t, ChineseText.normalize(window))
        val verdict = when {
            score >= 0.45f -> Verdict.MATCH
            score >= 0.2f -> Verdict.PARTIAL
            else -> Verdict.MISMATCH
        }
        return CheckResult(verdict, transcript, score, windowScore, clipStartMs)
    }

    /** 一份候选歌词和识别文字的相似度 */
    fun similarity(transcript: String, lyricsText: String): Float =
        overlap(ChineseText.normalize(transcript), ChineseText.normalize(lyricsText))

    /** a 里的二元组有多少比例也出现在 b 里 */
    private fun overlap(a: String, b: String): Float {
        if (a.length < 2 || b.length < 2) return 0f
        val set = HashSet<Int>(b.length * 2)
        for (i in 0 until b.length - 1) set += (b[i].code shl 16) or b[i + 1].code
        var hit = 0
        for (i in 0 until a.length - 1) if (((a[i].code shl 16) or a[i + 1].code) in set) hit++
        return hit.toFloat() / (a.length - 1)
    }

    private val PUNCT = Regex("""[\p{P}\p{S}\s]+""")
    private const val BREAK_PUNCT = "，。！？；、,.!?;…"

    /**
     * 把识别结果整理成带逐字时间的歌词：
     * 字与字之间停顿超过 0.45 秒、遇到逗号句号、或一行超过 18 个字时换行；去掉标点。
     */
    fun buildLyrics(sentences: List<AsrSentence>): Lyrics? {
        val lines = ArrayList<LyricLine>()
        var cur = ArrayList<LyricWord>()
        var curChars = 0

        fun flush() {
            val ws = cur.filter { it.text.isNotEmpty() }
            if (ws.isNotEmpty()) {
                // 首尾空格去掉（英文词之间加的空格）
                val fixed = ws.toMutableList()
                fixed[0] = fixed[0].copy(text = fixed[0].text.trimStart())
                fixed[fixed.size - 1] = fixed[fixed.size - 1].copy(text = fixed[fixed.size - 1].text.trimEnd())
                val clean = fixed.filter { it.text.isNotEmpty() }
                if (clean.isNotEmpty()) {
                    lines += LyricLine(clean[0].startMs, clean.joinToString("") { it.text }, clean, clean.last().endMs)
                }
            }
            cur = ArrayList()
            curChars = 0
        }

        for (s in sentences) {
            val words = s.words.ifEmpty {
                // 没有逐字时间：整句当一个词
                listOf(AsrWord(s.beginMs, s.endMs, s.text, ""))
            }
            for (w in words) {
                var text = PUNCT.replace(w.text, " ").trim()
                val endsWithBreak = w.punctuation.any { it in BREAK_PUNCT } ||
                    w.text.trimEnd().lastOrNull()?.let { it in BREAK_PUNCT } == true
                if (text.isEmpty()) {
                    if (endsWithBreak && curChars >= 4) flush()
                    continue
                }
                val last = cur.lastOrNull()
                if (last != null) {
                    val gap = w.beginMs - (last.endMs ?: last.startMs)
                    // 停顿 0.45 秒以上换行（太短的一两个字不单独成行，除非停顿超过 1.2 秒）；一行最多 18 个字
                    if ((gap >= 450 && curChars >= 3) || gap >= 1200 || curChars >= 18) flush()
                }
                // 英文单词之间补空格
                val prevText = cur.lastOrNull()?.text
                if (prevText?.lastOrNull()?.isAsciiLetterOrDigit() == true && text.firstOrNull()?.isAsciiLetterOrDigit() == true) text = " $text"
                cur += LyricWord(w.beginMs, w.endMs, text)
                curChars += text.count { !it.isWhitespace() }
                if (endsWithBreak && curChars >= 4) flush()
            }
            flush()
        }
        if (lines.isEmpty()) return null
        return Lyrics(lines.sortedBy { it.timeMs })
    }

    class RetimeResult(val lyrics: Lyrics, /** 现在的歌词里有多少字和 AI 听到的对上了 */ val matchedRatio: Float)

    /**
     * 只修正时间：保留 [current] 的文字，用 AI 识别结果 [asr]（带逐字时间）给每一句、每个字重新定时间。
     * 做法：把两边的字（规范化后：繁转简、去标点、小写）用全局序列比对（Needleman-Wunsch）对齐，
     * 对上的字直接用 AI 的时间，没对上的字在同一句里插值；整句都没对上的句子在前后句之间插值。
     * 对上的字少于 40% 时认为不是同一份歌词，返回 null。
     */
    fun retime(current: Lyrics, asr: Lyrics): RetimeResult? {
        // ---- AI 一侧：每个规范化字符的开始/结束时间 ----
        val aChars = StringBuilder()
        val aStart = ArrayList<Long>()
        val aEnd = ArrayList<Long>()
        for (line in asr.lines) {
            val words = line.words ?: listOf(LyricWord(line.timeMs, line.endMs, line.text))
            for ((k, w) in words.withIndex()) {
                val norm = ChineseText.normalize(w.text)
                if (norm.isEmpty()) continue
                val ws = w.startMs
                val we = (w.endMs ?: words.getOrNull(k + 1)?.startMs ?: (ws + 300L * norm.length)).coerceAtLeast(ws + 1)
                for (c in norm.indices) {
                    aChars.append(norm[c])
                    aStart += ws + (we - ws) * c / norm.length
                    aEnd += ws + (we - ws) * (c + 1) / norm.length
                }
            }
        }
        // ---- 现在的歌词一侧：规范化字符 → (第几句, 句中第几个字符) ----
        val lChars = StringBuilder()
        val lLine = ArrayList<Int>()
        val lPos = ArrayList<Int>()
        for ((li, line) in current.lines.withIndex()) {
            for ((ci, ch) in line.text.withIndex()) {
                val norm = ChineseText.normalize(ch.toString())
                if (norm.length != 1) continue
                lChars.append(norm[0])
                lLine += li
                lPos += ci
            }
        }
        val n = lChars.length
        val m = aChars.length
        if (n < 4 || m < 4 || n.toLong() * m > 8_000_000L) return null

        // ---- 全局比对 ----
        val match = 3
        val mismatch = -2
        val gap = -1
        var prev = IntArray(m + 1) { it * gap }
        var cur = IntArray(m + 1)
        val trace = ByteArray((n + 1) * (m + 1)) // 0=对角 1=上(跳过歌词字) 2=左(跳过 AI 字)
        for (j in 1..m) trace[j] = 2
        for (i in 1..n) {
            cur[0] = i * gap
            trace[i * (m + 1)] = 1
            val li = lChars[i - 1]
            for (j in 1..m) {
                val d = prev[j - 1] + if (li == aChars[j - 1]) match else mismatch
                val u = prev[j] + gap
                val l = cur[j - 1] + gap
                if (d >= u && d >= l) {
                    cur[j] = d; trace[i * (m + 1) + j] = 0
                } else if (u >= l) {
                    cur[j] = u; trace[i * (m + 1) + j] = 1
                } else {
                    cur[j] = l; trace[i * (m + 1) + j] = 2
                }
            }
            val t = prev; prev = cur; cur = t
        }
        val matchedA = IntArray(n) { -1 } // 歌词第 k 个规范化字符对上了 AI 的第几个字
        var i = n
        var j = m
        while (i > 0 && j > 0) {
            when (trace[i * (m + 1) + j].toInt()) {
                0 -> {
                    if (lChars[i - 1] == aChars[j - 1]) matchedA[i - 1] = j - 1
                    i--; j--
                }
                1 -> i--
                else -> j--
            }
        }
        val matchedCount = matchedA.count { it >= 0 }
        val ratio = matchedCount.toFloat() / n
        if (ratio < 0.4f) return null

        // ---- 按句整理 ----
        val lineCount = current.lines.size
        val charStart = Array(lineCount) { LongArray(current.lines[it].text.length) { -1L } }
        val charEnd = Array(lineCount) { LongArray(current.lines[it].text.length) { -1L } }
        val lineNorm = IntArray(lineCount)
        val lineHit = IntArray(lineCount)
        for (k in 0 until n) {
            val li = lLine[k]
            lineNorm[li]++
            val a = matchedA[k]
            if (a >= 0) {
                lineHit[li]++
                charStart[li][lPos[k]] = aStart[a]
                charEnd[li][lPos[k]] = aEnd[a]
            }
        }
        val good = BooleanArray(lineCount) { lineHit[it] >= 2 && lineHit[it] * 4 >= lineNorm[it] }
        val newLines = ArrayList<LyricLine?>(lineCount)
        for (li in 0 until lineCount) {
            if (!good[li]) {
                newLines += null
                continue
            }
            val text = current.lines[li].text
            val st = charStart[li]
            val en = charEnd[li]
            // 没对上的字：在前后对上的字之间插值；标点空格瞬间扫过
            val known = st.indices.filter { st[it] >= 0 }
            for (c in text.indices) {
                if (st[c] >= 0) continue
                val before = known.lastOrNull { it < c }
                val after = known.firstOrNull { it > c }
                when {
                    before != null && after != null -> {
                        val t0 = en[before]
                        val t1 = st[after]
                        val frac = (c - before).toFloat() / (after - before)
                        st[c] = t0 + ((t1 - t0) * frac).toLong()
                        en[c] = st[c]
                    }
                    before != null -> { st[c] = en[before]; en[c] = en[before] }
                    after != null -> { st[c] = st[after]; en[c] = st[after] }
                }
            }
            // 保证单调
            for (c in 1 until text.length) {
                if (st[c] < st[c - 1]) st[c] = st[c - 1]
                if (en[c] < st[c]) en[c] = st[c]
            }
            val words = text.indices.map { c -> LyricWord(st[c], en[c], text[c].toString()) }
            newLines += LyricLine(st[0], text, words, en.last())
        }
        // 整句没对上的：在前后两句之间按原来的相对位置插值
        val result = ArrayList<LyricLine>(lineCount)
        for (li in 0 until lineCount) {
            val nl = newLines[li]
            if (nl != null) {
                result += nl
                continue
            }
            val prevIdx = (li - 1 downTo 0).firstOrNull { newLines[it] != null }
            val nextIdx = (li + 1 until lineCount).firstOrNull { newLines[it] != null }
            val orig = current.lines[li].timeMs
            val t = when {
                prevIdx != null && nextIdx != null -> {
                    val o0 = current.lines[prevIdx].timeMs
                    val o1 = current.lines[nextIdx].timeMs
                    val n0 = newLines[prevIdx]!!.timeMs
                    val n1 = newLines[nextIdx]!!.timeMs
                    if (o1 > o0) n0 + ((n1 - n0) * (orig - o0).toDouble() / (o1 - o0)).toLong() else n0
                }
                nextIdx != null -> newLines[nextIdx]!!.timeMs - (current.lines[nextIdx].timeMs - orig).coerceAtLeast(0)
                prevIdx != null -> newLines[prevIdx]!!.timeMs + (orig - current.lines[prevIdx].timeMs).coerceAtLeast(0)
                else -> orig
            }
            result += LyricLine(t.coerceAtLeast(0), current.lines[li].text)
        }
        return RetimeResult(Lyrics(result.sortedBy { it.timeMs }), ratio)
    }

    private fun Char.isAsciiLetterOrDigit() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
}
