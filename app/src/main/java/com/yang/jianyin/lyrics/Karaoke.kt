package com.yang.jianyin.lyrics

import kotlin.math.max
import kotlin.math.min

/**
 * 卡拉OK 逐字效果：算出一行歌词里每个字从什么时候开始唱、到什么时候唱完。
 *
 * 参考开源播放器的通用做法（音频对齐 → 时间轴 → 渲染），按可用信息分三级：
 * 1. 歌词自带逐字时间（`<mm:ss.xx>` 增强 LRC、逐字 SYLT）：直接用
 * 2. 有本机分析出的人声起音曲线（[VocalOnsets]）：用动态规划把每个字对到人声起音点上，
 *    并用人声能量判断这一句什么时候唱完（不会把间奏也算进去）
 * 3. 都没有：按字的"分量"（汉字 1、英文单词按长度、标点 0）在估计的演唱时长里分配
 *
 * 渲染端只需要 [KaraokeTiming.progressAt]：某个时刻唱到了第几个字（带小数，用来平滑扫过）。
 */
class KaraokeTiming(
    /** 每个字符（按 String 下标）开始唱的时间，歌词时间（毫秒） */
    val starts: LongArray,
    /** 每个字符唱完的时间 */
    val ends: LongArray,
    /** 时间来源：用于调试和设置页说明 */
    val source: Source,
) {
    enum class Source { WORD_TAGS, VOCAL, ESTIMATE }

    /**
     * [lyricTimeMs] 时唱到哪里：0 = 还没开始，n = 全部唱完；中间的小数表示这个字唱了一部分。
     * 两个字之间有停顿时停在前一个字的末尾，不会跳。
     */
    fun progressAt(lyricTimeMs: Long): Float {
        val n = starts.size
        if (n == 0) return 0f
        if (lyricTimeMs <= starts[0]) return 0f
        if (lyricTimeMs >= ends[n - 1]) return n.toFloat()
        // 二分找最后一个 start <= t 的字
        var lo = 0
        var hi = n - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (starts[mid] <= lyricTimeMs) lo = mid else hi = mid - 1
        }
        val s = starts[lo]
        val e = ends[lo]
        if (lyricTimeMs >= e) return (lo + 1).toFloat()
        if (e <= s) return (lo + 1).toFloat()
        return lo + (lyricTimeMs - s).toFloat() / (e - s)
    }
}

object KaraokeTimer {

    private const val MIN_TOKEN_MS = 70L
    private const val TAIL_MS = 120L

    /**
     * 第 [index] 行的逐字时间。[onsets] 为 null 时不做人声对齐。
     * 返回 null 表示这一行没有可唱的字（空行、♪）。
     */
    fun timing(lyrics: Lyrics, index: Int, onsets: VocalOnsets?): KaraokeTiming? {
        val line = lyrics.lines.getOrNull(index) ?: return null
        val text = line.text
        if (text.isBlank()) return null
        val tokens = tokenize(text)
        if (tokens.none { it.weight > 0f }) return null

        val start = line.timeMs
        val next = lyrics.lines.getOrNull(index + 1)?.timeMs
        // 这一句最晚到什么时候：自带结束时间 > 下一句开始 > 估计
        val hardEnd = when {
            line.endMs != null && line.endMs > start -> line.endMs
            next != null && next > start -> next
            else -> start + estimateMs(tokens) * 2
        }

        line.words?.takeIf { it.isNotEmpty() }?.let { words ->
            fromWords(text, words, hardEnd)?.let { return it }
        }

        if (onsets != null) {
            alignToVocal(text, tokens, start, hardEnd, onsets)?.let { return it }
        }
        return estimate(text, tokens, start, hardEnd)
    }

    // ---------------- 1. 自带逐字时间 ----------------

    private fun fromWords(text: String, words: List<LyricWord>, hardEnd: Long): KaraokeTiming? {
        val n = text.length
        val starts = LongArray(n)
        val ends = LongArray(n)
        var pos = 0
        for ((k, w) in words.withIndex()) {
            val len = w.text.length
            if (pos + len > n || text.regionMatches(pos, w.text, 0, len).not()) return null
            val wStart = w.startMs
            val wEnd = (w.endMs ?: words.getOrNull(k + 1)?.startMs ?: min(hardEnd, wStart + 600L)).coerceAtLeast(wStart + 1)
            // 一个词里的字母平分这个词的时间，扫过时连续
            spread(text, pos, pos + len, wStart, wEnd, starts, ends)
            pos += len
        }
        if (pos != n) return null
        return KaraokeTiming(starts, ends, KaraokeTiming.Source.WORD_TAGS)
    }

    // ---------------- 2. 人声对齐 ----------------

    private fun alignToVocal(text: String, tokens: List<Token>, start: Long, hardEnd: Long, v: VocalOnsets): KaraokeTiming? {
        val sung = tokens.filter { it.weight > 0f }
        val k = sung.size
        val hop = v.hopMs.toLong()
        val f0 = ((start - 150) / hop).toInt().coerceAtLeast(0)
        val f1 = (hardEnd / hop).toInt().coerceAtMost(v.frames - 1)
        if (f1 - f0 < k * 3 || f1 <= f0) return null

        // 这一句什么时候唱完：从后往前找人声能量还明显的位置
        var peakEnergy = 0f
        for (f in f0..f1) peakEnergy = max(peakEnergy, v.energy(f))
        if (peakEnergy < 0.08f) return null // 这一段几乎没有人声（或分析失败），用估计
        val threshold = peakEnergy * 0.3f
        var lastVoiced = f1
        while (lastVoiced > f0 && v.energy(lastVoiced) < threshold) lastVoiced--
        val minEnd = start + k * 140L
        val sungEnd = (lastVoiced * hop + TAIL_MS).coerceIn(min(minEnd, hardEnd), hardEnd)
        val total = (sungEnd - start).coerceAtLeast(k * MIN_TOKEN_MS)

        // 每个字的期望开始时间：按分量在 [start, sungEnd] 里分配
        val weightSum = sung.sumOf { it.weight.toDouble() }.toFloat()
        val expected = LongArray(k)
        var acc = 0f
        for (i in 0 until k) {
            expected[i] = start + (total * acc / weightSum).toLong()
            acc += sung[i].weight
        }
        val avg = total / k
        val radius = max(200L, (avg * 0.6f).toLong()) // 每个字在期望位置前后多远内找起音点
        val sigma = max(80f, avg * 0.45f)
        val minGapFrames = max(1, (MIN_TOKEN_MS / hop).toInt())

        // 动态规划：第 i 个字放在第 f 帧的得分 = 起音强度 − 偏离期望位置的惩罚，字的顺序不能乱、间隔不能太小
        val cand = Array(k) { i ->
            val lo = if (i == 0) ((start - 120) / hop) else ((expected[i] - radius) / hop)
            val hi = if (i == 0) ((start + 220) / hop) else ((expected[i] + radius) / hop)
            (lo.toInt().coerceAtLeast(f0)..hi.toInt().coerceAtMost(f1)).toList().toIntArray()
        }
        if (cand.any { it.isEmpty() }) return null
        val score = Array(k) { FloatArray(cand[it].size) { Float.NEGATIVE_INFINITY } }
        val back = Array(k) { IntArray(cand[it].size) { -1 } }
        fun local(i: Int, f: Int): Float {
            val d = (f * hop - expected[i]) / sigma
            return v.onset(f) * 1.0f - 0.35f * d * d
        }
        for (j in cand[0].indices) score[0][j] = local(0, cand[0][j])
        for (i in 1 until k) {
            val prevC = cand[i - 1]
            val prevS = score[i - 1]
            for (j in cand[i].indices) {
                val f = cand[i][j]
                var best = Float.NEGATIVE_INFINITY
                var arg = -1
                for (p in prevC.indices) {
                    if (prevS[p] == Float.NEGATIVE_INFINITY) continue
                    if (f - prevC[p] < minGapFrames) continue
                    if (prevS[p] > best) {
                        best = prevS[p]
                        arg = p
                    }
                }
                if (arg >= 0) {
                    score[i][j] = best + local(i, f)
                    back[i][j] = arg
                }
            }
        }
        var bestJ = -1
        var bestScore = Float.NEGATIVE_INFINITY
        for (j in score[k - 1].indices) if (score[k - 1][j] > bestScore) {
            bestScore = score[k - 1][j]
            bestJ = j
        }
        if (bestJ < 0) return null
        val chosen = LongArray(k)
        var j = bestJ
        for (i in k - 1 downTo 0) {
            chosen[i] = cand[i][j] * hop
            j = if (i > 0) back[i][j] else j
        }
        chosen[0] = min(chosen[0], start + 220).coerceAtLeast(start - 120)

        // 每个字唱到下一个字开始；最后一个字唱到 sungEnd
        val tokStart = LongArray(k) { chosen[it] }
        val tokEnd = LongArray(k) { i -> if (i + 1 < k) chosen[i + 1] else max(sungEnd, chosen[i] + MIN_TOKEN_MS * 2) }
        return build(text, tokens, tokStart, tokEnd, KaraokeTiming.Source.VOCAL)
    }

    // ---------------- 3. 估计 ----------------

    private fun estimate(text: String, tokens: List<Token>, start: Long, hardEnd: Long): KaraokeTiming {
        val sung = tokens.filter { it.weight > 0f }
        val gap = hardEnd - start
        // 一般每个字 0.25～0.5 秒；下一句很久以后才开始（间奏）时不把间奏算进去
        val natural = estimateMs(tokens)
        val total = min((gap * 0.92f).toLong(), max(natural, 600L)).coerceAtLeast(min(gap, sung.size * MIN_TOKEN_MS))
        val weightSum = sung.sumOf { it.weight.toDouble() }.toFloat()
        val tokStart = LongArray(sung.size)
        val tokEnd = LongArray(sung.size)
        var acc = 0f
        for ((i, t) in sung.withIndex()) {
            tokStart[i] = start + (total * acc / weightSum).toLong()
            acc += t.weight
            tokEnd[i] = start + (total * acc / weightSum).toLong()
        }
        return build(text, tokens, tokStart, tokEnd, KaraokeTiming.Source.ESTIMATE)
    }

    private fun estimateMs(tokens: List<Token>): Long =
        (tokens.sumOf { it.weight.toDouble() } * 420 + 250).toLong()

    // ---------------- 公共 ----------------

    /** 把"可唱的词"的时间展开到每个字符；标点、空格瞬间扫过 */
    private fun build(text: String, tokens: List<Token>, tokStart: LongArray, tokEnd: LongArray, source: KaraokeTiming.Source): KaraokeTiming {
        val n = text.length
        val starts = LongArray(n)
        val ends = LongArray(n)
        var sungIdx = 0
        var cursor = tokStart.firstOrNull() ?: 0L
        for (t in tokens) {
            if (t.weight > 0f) {
                val s = max(tokStart[sungIdx], cursor)
                val e = max(tokEnd[sungIdx], s + 1)
                spread(text, t.from, t.to, s, e, starts, ends)
                cursor = e
                sungIdx++
            } else {
                for (c in t.from until t.to) {
                    starts[c] = cursor
                    ends[c] = cursor
                }
            }
        }
        return KaraokeTiming(starts, ends, source)
    }

    /** [from, to) 的字符平分 [s, e] */
    private fun spread(text: String, from: Int, to: Int, s: Long, e: Long, starts: LongArray, ends: LongArray) {
        val len = to - from
        if (len <= 0) return
        for (c in 0 until len) {
            starts[from + c] = s + (e - s) * c / len
            ends[from + c] = s + (e - s) * (c + 1) / len
        }
    }

    /** 一个"可唱单位"：汉字/假名/韩文一个字一个单位，英文和数字一个词一个单位，标点和空格分量为 0 */
    class Token(val from: Int, val to: Int, val weight: Float)

    fun tokenize(text: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                Character.isHighSurrogate(c) && i + 1 < text.length -> {
                    out += Token(i, i + 2, 0f) // 表情等，不唱
                    i += 2
                }
                isCjk(c) -> {
                    out += Token(i, i + 1, if (isKana(c)) 0.8f else 1f)
                    i++
                }
                c.isLetterOrDigit() || c == '\'' -> {
                    var j = i + 1
                    while (j < text.length && (text[j].isLetterOrDigit() || text[j] == '\'') && !isCjk(text[j])) j++
                    val letters = j - i
                    // 英文按大致音节数：短词约 1 个，长词更多
                    out += Token(i, j, 0.45f + letters * 0.16f)
                    i = j
                }
                else -> {
                    out += Token(i, i + 1, 0f)
                    i++
                }
            }
        }
        return out
    }

    private fun isKana(c: Char) = c in '぀'..'ヿ'

    private fun isCjk(c: Char): Boolean {
        val b = Character.UnicodeBlock.of(c)
        return b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
            b == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS ||
            b == Character.UnicodeBlock.HIRAGANA ||
            b == Character.UnicodeBlock.KATAKANA ||
            b == Character.UnicodeBlock.HANGUL_SYLLABLES
    }
}
