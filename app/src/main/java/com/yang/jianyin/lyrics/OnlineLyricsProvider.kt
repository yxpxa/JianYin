package com.yang.jianyin.lyrics

import com.yang.jianyin.BuildConfig
import com.yang.jianyin.data.Track
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 在线搜到的一份歌词（"换一份歌词"列表里的一项） */
class LyricsCandidate(
    /** 来自哪个服务器 */
    val provider: String,
    val title: String,
    val artist: String,
    val lrc: String,
    /** 歌词对应的歌曲时长（LRCLIB 有，千古八方没有） */
    val durationMs: Long?,
) {
    val lyrics: Lyrics? by lazy { LrcParser.parse(lrc) }

    /** 有字的歌词行数 */
    val lineCount: Int get() = lyrics?.lines?.count { it.text.isNotBlank() } ?: 0

    /** 最后一句的时间（大致等于歌词覆盖的长度） */
    val lastLineMs: Long get() = lyrics?.lines?.lastOrNull()?.timeMs ?: 0L
}

/** 在线歌词来源 */
interface OnlineLyricsProvider {
    /** 显示给用户的名字 */
    val displayName: String

    /**
     * 按歌名、歌手搜索，返回所有带时间的歌词候选（不做匹配筛选）。
     * 网络错误抛出 IOException（调用方据此区分"没找到"和"暂时连不上"）。
     */
    @Throws(IOException::class)
    fun search(title: String, artist: String?): List<LyricsCandidate>

    /**
     * 自动查找：搜索并返回最匹配这首歌的 LRC 原文；没有可靠匹配时返回 null。
     */
    @Throws(IOException::class)
    fun fetch(track: Track): String?
}

/**
 * 千古八方歌词库（tools.rangotec.com），中文歌曲较全。
 * GET /api/anon/lrc?title=歌名&artist=歌手 → {"code":200,"msg":"...","data":[{"title","artist","album","lrc",...}]}
 * 注意：每天 1:00–5:00 服务关闭；会过滤 ? * & 等特殊字符。
 */
class RangotecProvider : OnlineLyricsProvider {
    override val displayName = "千古八方歌词库"

    override fun search(title: String, artist: String?): List<LyricsCandidate> {
        val params = buildMap {
            put("title", LyricsMatcher.sanitize(title))
            if (!artist.isNullOrBlank()) put("artist", LyricsMatcher.sanitize(artist))
        }
        val (code, body) = Http.get("https://tools.rangotec.com/api/anon/lrc", params)
        if (code !in 200..299) throw IOException("千古八方返回 $code")
        val json = JSONObject(body)
        if (json.optInt("code") != 200) return emptyList()
        val data = json.optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { i ->
            val o = data.optJSONObject(i) ?: return@mapNotNull null
            val lrc = o.optString("lrc").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            LyricsCandidate(
                provider = displayName,
                title = o.optString("title"),
                artist = o.optString("artist"),
                lrc = lrc,
                durationMs = null,
            )
        }
    }

    override fun fetch(track: Track): String? {
        for (title in LyricsMatcher.titleVariants(track.title)) {
            LyricsMatcher.best(track, search(title, track.artist))?.let { return it }
        }
        return null
    }
}

/**
 * LRCLIB（lrclib.net），免费开放的歌词数据库，英文歌曲较全。
 * 精确查询 GET /api/get（时长相差 ±2 秒内才返回），找不到再 GET /api/search。
 * 返回 syncedLyrics 字段（LRC 格式）。
 */
class LrclibProvider : OnlineLyricsProvider {
    override val displayName = "LRCLIB"

    override fun search(title: String, artist: String?): List<LyricsCandidate> {
        val params = if (!artist.isNullOrBlank()) {
            mapOf("track_name" to title, "artist_name" to artist)
        } else {
            mapOf("q" to title)
        }
        val (code, body) = Http.get("https://lrclib.net/api/search", params)
        if (code !in 200..299) throw IOException("LRCLIB 返回 $code")
        val arr = JSONArray(body)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
            LyricsCandidate(
                provider = displayName,
                title = o.optString("trackName"),
                artist = o.optString("artistName"),
                lrc = synced,
                durationMs = (o.optDouble("duration", 0.0) * 1000).toLong().takeIf { it > 0 },
            )
        }
    }

    override fun fetch(track: Track): String? {
        val durationSec = (track.durationMs / 1000).toInt()

        // 1. 精确匹配（需要歌手）
        val artist = track.artist
        if (artist != null && durationSec in 1..3600) {
            val params = buildMap {
                put("track_name", LyricsMatcher.cleanTitle(track.title))
                put("artist_name", artist)
                track.album?.let { put("album_name", it) }
                put("duration", durationSec.toString())
            }
            val (code, body) = Http.get("https://lrclib.net/api/get", params)
            when {
                code == 200 -> {
                    val synced = JSONObject(body).optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
                    if (synced != null && LyricsMatcher.isPlausible(track, synced)) return synced
                }
                code == 404 -> Unit // 没找到，继续模糊搜索
                else -> throw IOException("LRCLIB 返回 $code")
            }
        }

        // 2. 模糊搜索，按时长筛选
        return LyricsMatcher.best(track, search(LyricsMatcher.cleanTitle(track.title), artist))
    }
}

/** 从多个候选里挑出最可信的歌词；对不上就宁可不要 */
object LyricsMatcher {

    fun best(track: Track, candidates: List<LyricsCandidate>): String? {
        val wantTitle = normalize(cleanTitle(track.title))
        val wantArtist = track.artist?.let { normalize(it) }

        var bestScore = Int.MIN_VALUE
        var bestLines = 0
        var best: String? = null
        for (c in candidates) {
            val parsed = c.lyrics ?: continue
            if (!isPlausible(track, c.lrc)) continue
            // 候选带时长的（LRCLIB）：相差超过 3 秒就不是同一个版本
            val candidateDuration = c.durationMs
            if (candidateDuration != null && track.durationMs > 0 &&
                kotlin.math.abs(candidateDuration - track.durationMs) > 3_000
            ) continue

            val title = normalize(cleanTitle(c.title))
            var score = when {
                title == wantTitle -> 4
                title.isNotEmpty() && (title.contains(wantTitle) || wantTitle.contains(title)) -> 2
                else -> continue // 歌名都对不上，不要
            }
            val artist = normalize(c.artist)
            if (wantArtist != null && artist.isNotEmpty()) {
                score += if (artist == wantArtist || artist.contains(wantArtist) || wantArtist.contains(artist)) 3 else -3
            }
            if (c.durationMs != null) score += 2
            // 覆盖了大部分歌曲的完整歌词加分；同分时选行数多的
            val lastMs = parsed.lines.last().timeMs
            if (track.durationMs > 0 && lastMs >= track.durationMs * 3 / 4) score += 2
            val lines = parsed.lines.count { it.text.isNotBlank() }
            if (score > bestScore || (score == bestScore && lines > bestLines)) {
                bestScore = score
                bestLines = lines
                best = c.lrc
            }
        }
        // 有歌手信息时要求歌手也对上；没有歌手时要求歌名完全一致
        val threshold = if (wantArtist != null) 5 else 4
        return if (bestScore >= threshold) best else null
    }

    /**
     * "换一份歌词"列表的排序：时长接近、歌名歌手对得上、歌词完整的排前面。
     * 不做淘汰，只排序（用户自己挑）。
     */
    fun rank(track: Track, candidates: List<LyricsCandidate>): List<LyricsCandidate> {
        val wantTitle = normalize(cleanTitle(track.title))
        val wantArtist = track.artist?.let { normalize(it) }
        fun score(c: LyricsCandidate): Int {
            var score = 0
            val title = normalize(cleanTitle(c.title))
            if (title == wantTitle) score += 4
            else if (title.isNotEmpty() && (title.contains(wantTitle) || wantTitle.contains(title))) score += 2
            val artist = normalize(c.artist)
            if (wantArtist != null && artist.isNotEmpty() &&
                (artist == wantArtist || artist.contains(wantArtist) || wantArtist.contains(artist))
            ) score += 3
            val d = c.durationMs
            if (d != null && track.durationMs > 0) {
                val diff = kotlin.math.abs(d - track.durationMs)
                score += when {
                    diff <= 2_000 -> 6
                    diff <= 5_000 -> 3
                    diff > 15_000 -> -3
                    else -> 0
                }
            }
            if (track.durationMs > 0 && c.lastLineMs in (track.durationMs / 2)..(track.durationMs + 10_000)) score += 2
            return score
        }
        return candidates
            .filter { it.lineCount >= 3 }
            .distinctBy { it.lrc.hashCode() }
            .sortedWith(compareByDescending<LyricsCandidate> { score(it) }.thenByDescending { it.lineCount })
    }

    /**
     * 基本校验：
     * - 能解析，至少 6 行有字的歌词（排除只有几句的片段）
     * - 最后一句不能比歌曲长太多（否则是别的版本）
     * - 歌词要覆盖到歌曲的一半以后（排除只有开头的半截歌词）
     */
    fun isPlausible(track: Track, lrc: String): Boolean {
        val lyrics = LrcParser.parse(lrc) ?: return false
        val timed = lyrics.lines.count { it.text.isNotBlank() }
        if (timed < 6) return false
        val lastMs = lyrics.lines.last().timeMs
        if (track.durationMs > 0) {
            if (lastMs > track.durationMs + 10_000) return false
            if (lastMs < track.durationMs / 2) return false
        }
        return true
    }

    /** 歌名的几种写法：原名；去掉括号内容（如"晴天 (Live)"→"晴天"） */
    fun titleVariants(title: String): List<String> =
        listOf(cleanTitle(title), stripBrackets(title), title).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /**
     * 去掉歌名里和歌词无关的部分，用来搜索和比较：
     * "起风了 (Live)_HQ" → "起风了"；"晴天【无损】" → "晴天"；"稻香 - 320k" → "稻香"
     */
    fun cleanTitle(title: String): String {
        var t = stripBrackets(title)
        // 结尾的音质/版本标记，可能连着好几个（如 "_Live_HQ"）
        while (true) {
            val next = t.replace(TRAILING_TAG, "").trim()
            if (next == t || next.isEmpty()) break
            t = next
        }
        return t.trim(' ', '_', '-', '–', '—', '.').ifEmpty { title.trim() }
    }

    private val TRAILING_TAG = Regex(
        """[\s_\-–—.]+(HQ|SQ|HR|Hi-?Res|无损|高品质|高音质|超高音质|标准音质|\d{3}k(bps)?|Live|live版|现场版?|""" +
            """DJ版?|伴奏|纯音乐|铃声版?|完整版|正式版|官方版|MV版?|Remix)\s*$""",
        RegexOption.IGNORE_CASE,
    )

    /** 千古八方会过滤特殊字符，提前去掉 ? * & 等 */
    fun sanitize(text: String): String =
        text.replace(Regex("""[?*&#%+=<>"\\/|^~`]"""), " ").replace(Regex("\\s+"), " ").trim()

    private fun stripBrackets(text: String): String =
        text.replace(Regex("""[(（\[【].*?[)）\]】]"""), "").trim()

    /** 比较用：小写、去掉空格和标点 */
    private fun normalize(text: String): String =
        text.lowercase().filter { it.isLetterOrDigit() }
}

/** 简单的 GET 请求（系统 HttpURLConnection） */
internal object Http {
    private val userAgent = "JianYin/${BuildConfig.VERSION_NAME} (personal local music player)"

    /** 返回（状态码, 响应文本） */
    fun get(url: String, params: Map<String, String>): Pair<Int, String> {
        val query = params.entries.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
        }
        val conn = URL("$url?$query").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 8_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            return code to body
        } finally {
            conn.disconnect()
        }
    }
}
