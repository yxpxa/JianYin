package com.yang.jianyin.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.icu.text.Transliterator
import android.net.Uri
import android.os.Build
import com.yang.jianyin.BuildConfig
import com.yang.jianyin.data.Track
import com.yang.jianyin.lyrics.LyricsMatcher
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** "已下载的封面"列表里的一项 */
data class CoverEntry(
    val file: File,
    /** 对应的歌曲；歌曲已不在曲库（被删除/改了信息）时为 null */
    val track: Track?,
    /** 手动更换的封面 */
    val custom: Boolean,
)

/** 搜到的一张封面（"更换封面"列表里的一项） */
data class CoverCandidate(
    val provider: String,
    val title: String,
    val artist: String,
    val album: String,
    /** 小图（列表预览用） */
    val thumbUrl: String,
    /** 大图（保存用） */
    val imageUrl: String,
)

/**
 * 在线封面。歌曲没有内嵌封面时，按"歌名 + 歌手"依次查找：
 * 1. iTunes（Apple 官方公开接口，分别查中国大陆、香港、台湾、美国区）
 * 2. Deezer（公开接口，欧美和部分华语歌）
 * 3. MusicBrainz + Cover Art Archive（开放音乐数据库）
 *
 * - 歌名、歌手都要对得上才自动使用（多个歌手如"A/B"只要有一个对上；繁体简体视为相同）
 * - 下载后保存在 App 私有目录，下次直接读取不再联网；没找到的歌 7 天内不重复搜索
 * - 用户可以在播放页"更换封面"里手动挑选或从相册选择（自定义封面优先级最高）
 * - 只发送歌名和歌手
 */
class OnlineArtwork(private val context: Context) {

    private val dir: File by lazy { File(context.filesDir, "covers_online").apply { mkdirs() } }

    /** 已下载的封面文件（没有返回 null，不联网） */
    fun cachedFile(track: Track): File? = File(dir, "${key(track)}.jpg").takeIf { it.isFile && it.length() > 0 }

    /** 用户手动选择的封面（优先级高于歌曲内嵌的封面） */
    fun customFile(track: Track): File? = File(dir, "${key(track)}.custom.jpg").takeIf { it.isFile && it.length() > 0 }

    /**
     * 自动查找并下载封面，返回保存后的文件；没找到返回 null。在后台线程调用。
     */
    fun fetch(track: Track): File? {
        cachedFile(track)?.let { return it }
        val artist = track.artist?.trim().orEmpty()
        if (artist.isEmpty()) return null // 没有歌手信息，很容易找错，不查
        val key = key(track)
        val miss = File(dir, "$key.miss")
        if (miss.isFile && System.currentTimeMillis() - miss.lastModified() < RETRY_AFTER_MS) return null

        val title = LyricsMatcher.cleanTitle(track.title)
        var networkError = false
        val sources: List<() -> List<CoverCandidate>> = listOf(
            { itunes(title, artist, "cn") },
            { itunes(title, artist, "hk") },
            { itunes(title, artist, "tw") },
            { itunes(title, artist, "us") },
            { deezer(title, artist) },
            { musicBrainz(title, artist) },
        )
        for (source in sources) {
            val candidates = try {
                source()
            } catch (e: IOException) {
                networkError = true
                continue
            } catch (e: Exception) {
                continue // 返回格式异常，换下一个
            }
            // 对得上的候选逐个试（有的专辑没有封面图）
            for (match in candidates.filter { matches(it, title, artist) }.take(3)) {
                val bytes = try {
                    download(match.imageUrl)
                } catch (e: NotFoundException) {
                    continue
                } catch (e: Exception) {
                    networkError = true
                    continue
                }
                if (bytes.size < 1024) continue
                val file = File(dir, "$key.jpg")
                file.writeBytes(bytes)
                miss.delete()
                return file
            }
        }
        if (!networkError) runCatching { miss.writeText(System.currentTimeMillis().toString()) }
        return null
    }

    /**
     * "更换封面"：在所有服务器上搜索，返回候选（歌名歌手对得上的排在前面），最多 [limit] 张。
     * 全部连不上时抛出 IOException。
     */
    fun searchCandidates(title: String, artist: String, limit: Int = 24): List<CoverCandidate> {
        val all = ArrayList<CoverCandidate>()
        var errors = 0
        val cleanTitle = LyricsMatcher.cleanTitle(title)
        val sources: List<() -> List<CoverCandidate>> = listOf(
            { itunes(cleanTitle, artist, "cn") },
            { itunes(cleanTitle, artist, "hk") },
            { itunes(cleanTitle, artist, "us") },
            { deezer(cleanTitle, artist) },
            { musicBrainz(cleanTitle, artist) },
        )
        for (source in sources) {
            try {
                all += source()
            } catch (e: IOException) {
                errors++
            } catch (e: Exception) {
                // 格式异常，忽略这个服务器
            }
        }
        if (all.isEmpty() && errors == sources.size) throw IOException("连不上封面服务器，请检查网络")
        return all
            .distinctBy { it.imageUrl }
            .sortedByDescending { c ->
                (if (titleMatches(c.title, cleanTitle)) 2 else 0) + (if (artistMatches(c.artist, artist)) 1 else 0)
            }
            .take(limit)
    }

    /** 下载图片（预览和保存都用），在后台线程调用 */
    fun download(url: String): ByteArray {
        val bytes = httpGet(url)
        if (bytes.size > MAX_IMAGE_BYTES) throw IOException("图片太大")
        return bytes
    }

    /** 保存用户在"更换封面"里选中的网络图片 */
    fun saveCustomFromUrl(track: Track, url: String) {
        val bytes = download(url)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("图片无法识别")
        saveCustomBitmap(track, bitmap)
    }

    /** 保存用户从相册选的图片（缩到最大 1000×1000，转成 JPEG） */
    fun saveCustomFromUri(track: Track, uri: Uri) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1000 || bounds.outHeight / (sample * 2) >= 1000) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("图片无法识别")
        saveCustomBitmap(track, bitmap)
    }

    /** 用一张图片作为这首歌的封面（如从视频截取的画面） */
    fun saveCustomBitmap(track: Track, bitmap: Bitmap) {
        // 裁成正方形（取中间），封面统一按正方形显示
        val side = minOf(bitmap.width, bitmap.height)
        val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        File(dir, "${key(track)}.custom.jpg").outputStream().use { out ->
            square.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
    }

    /** 删除自定义封面，恢复为歌曲自带的或自动下载的 */
    fun removeCustom(track: Track) {
        File(dir, "${key(track)}.custom.jpg").delete()
    }

    /** 列出已下载和手动更换的封面，按歌曲匹配（找不到歌曲的也列出来，方便删除） */
    fun listEntries(tracks: List<Track>): List<CoverEntry> {
        val files = dir.listFiles()?.filter { it.name.endsWith(".jpg") } ?: return emptyList()
        val byKey = HashMap<String, Track>()
        tracks.forEach { byKey.putIfAbsent(key(it), it) }
        return files.map { f ->
            val custom = f.name.endsWith(".custom.jpg")
            val key = f.name.removeSuffix(".custom.jpg").removeSuffix(".jpg")
            CoverEntry(file = f, track = byKey[key], custom = custom)
        }.sortedWith(compareBy<CoverEntry>({ it.track == null }, { it.track?.title.orEmpty() }))
    }

    /**
     * 删除一张封面。自动下载的那张删除后记为"没找到"，避免马上又下载回同一张
     * （想要换一张请用"更换封面"）。
     */
    fun deleteEntry(entry: CoverEntry) {
        entry.file.delete()
        if (!entry.custom) {
            val key = entry.file.name.removeSuffix(".jpg")
            runCatching { File(dir, "$key.miss").writeText(System.currentTimeMillis().toString()) }
        }
    }

    /** 已下载/自定义的封面数量 */
    fun downloadedCount(): Int = dir.listFiles()?.count { it.name.endsWith(".jpg") } ?: 0

    /** 清除全部下载的封面、自定义封面和"没找到"记录 */
    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    // ============================== 各服务器 ==============================

    /**
     * iTunes 搜索：GET https://itunes.apple.com/search?term=歌名 歌手&entity=song&country=cn&limit=10
     * 返回 {"results":[{"trackName","artistName","collectionName","artworkUrl100"}]}，
     * 把 artworkUrl100 里的 "100x100" 换成 "600x600" 得到大图。
     */
    private fun itunes(title: String, artist: String, country: String): List<CoverCandidate> {
        val term = URLEncoder.encode("$title $artist", "UTF-8")
        val body = httpGet("https://itunes.apple.com/search?term=$term&entity=song&country=$country&limit=10")
            .toString(Charsets.UTF_8)
        val results = JSONObject(body).optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            val o = results.optJSONObject(i) ?: return@mapNotNull null
            val art = o.optString("artworkUrl100").takeIf { it.startsWith("http") } ?: return@mapNotNull null
            CoverCandidate(
                provider = "iTunes",
                title = o.optString("trackName"),
                artist = o.optString("artistName"),
                album = o.optString("collectionName"),
                thumbUrl = art.replace("100x100", "200x200"),
                imageUrl = art.replace("100x100", "600x600"),
            )
        }
    }

    /**
     * Deezer 搜索：GET https://api.deezer.com/search?q=歌手 歌名&limit=10
     * 返回 {"data":[{"title","artist":{"name"},"album":{"title","cover_medium","cover_xl"}}]}
     */
    private fun deezer(title: String, artist: String): List<CoverCandidate> {
        val q = URLEncoder.encode("$artist $title", "UTF-8")
        val body = httpGet("https://api.deezer.com/search?q=$q&limit=10").toString(Charsets.UTF_8)
        val data = JSONObject(body).optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { i ->
            val o = data.optJSONObject(i) ?: return@mapNotNull null
            val album = o.optJSONObject("album") ?: return@mapNotNull null
            val big = album.optString("cover_xl").takeIf { it.startsWith("http") } ?: return@mapNotNull null
            CoverCandidate(
                provider = "Deezer",
                title = o.optString("title"),
                artist = o.optJSONObject("artist")?.optString("name").orEmpty(),
                album = album.optString("title"),
                thumbUrl = album.optString("cover_medium").takeIf { it.startsWith("http") } ?: big,
                imageUrl = big,
            )
        }
    }

    /**
     * MusicBrainz：GET https://musicbrainz.org/ws/2/recording/?query=recording:"歌名" AND artist:"歌手"&fmt=json&limit=5
     * 返回 {"recordings":[{"title","artist-credit":[{"name"}],"releases":[{"id","title"}]}]}；
     * 封面地址：https://coverartarchive.org/release/{id}/front-500（没有封面时 404）。
     * 按规定必须带可联系的 User-Agent。
     */
    private fun musicBrainz(title: String, artist: String): List<CoverCandidate> {
        val query = URLEncoder.encode("recording:\"$title\" AND artist:\"$artist\"", "UTF-8")
        val body = httpGet("https://musicbrainz.org/ws/2/recording/?query=$query&fmt=json&limit=5")
            .toString(Charsets.UTF_8)
        val recordings = JSONObject(body).optJSONArray("recordings") ?: return emptyList()
        val result = ArrayList<CoverCandidate>()
        for (i in 0 until recordings.length()) {
            val r = recordings.optJSONObject(i) ?: continue
            val credits = r.optJSONArray("artist-credit")
            val artistName = (0 until (credits?.length() ?: 0))
                .mapNotNull { credits?.optJSONObject(it)?.optString("name") }
                .joinToString("/")
            val releases = r.optJSONArray("releases") ?: continue
            for (j in 0 until minOf(releases.length(), 2)) {
                val rel = releases.optJSONObject(j) ?: continue
                val id = rel.optString("id").takeIf { it.isNotBlank() } ?: continue
                result += CoverCandidate(
                    provider = "MusicBrainz",
                    title = r.optString("title"),
                    artist = artistName,
                    album = rel.optString("title"),
                    thumbUrl = "https://coverartarchive.org/release/$id/front-250",
                    imageUrl = "https://coverartarchive.org/release/$id/front-500",
                )
            }
        }
        return result
    }

    // ============================== 匹配 ==============================

    private fun matches(c: CoverCandidate, title: String, artist: String): Boolean =
        titleMatches(c.title, title) && artistMatches(c.artist, artist)

    private fun titleMatches(got: String, want: String): Boolean {
        val g = normalize(LyricsMatcher.cleanTitle(got))
        val w = normalize(want)
        return g.isNotEmpty() && w.isNotEmpty() && (g == w || g.contains(w) || w.contains(g))
    }

    /** 多个歌手（"A/B"、"A、B"、"A & B"、"A feat. B"）只要有一个对得上就算 */
    private fun artistMatches(got: String, want: String): Boolean {
        val gotParts = splitArtists(got)
        val wantParts = splitArtists(want)
        return gotParts.any { g -> wantParts.any { w -> g == w || g.contains(w) || w.contains(g) } }
    }

    private fun splitArtists(text: String): List<String> =
        text.split(ARTIST_SEPARATORS).map { normalize(it) }.filter { it.isNotEmpty() }

    /** 比较用：繁体转简体、小写、去掉空格和标点 */
    private fun normalize(text: String): String {
        val simplified = toSimplified?.let { t -> runCatching { synchronized(t) { t.transliterate(text) } }.getOrNull() } ?: text
        return simplified.lowercase().filter { it.isLetterOrDigit() }
    }

    // ============================== 网络 ==============================

    private fun httpGet(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", USER_AGENT)
            val code = conn.responseCode
            if (code == 404) throw NotFoundException()
            if (code !in 200..299) throw IOException("HTTP $code")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    /** 404：资源不存在（不算网络错误） */
    private class NotFoundException : Exception()

    /** 封面文件名：由"歌名|歌手"计算，歌曲换文件夹也能继续使用 */
    private fun key(track: Track): String {
        val raw = "${LyricsMatcher.cleanTitle(track.title).lowercase()}|${track.artist.orEmpty().trim().lowercase()}"
        val digest = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val RETRY_AFTER_MS = 7L * 24 * 60 * 60 * 1000
        private const val MAX_IMAGE_BYTES = 8 * 1024 * 1024
        private val USER_AGENT = "JianYin/${BuildConfig.VERSION_NAME} ( 9034598@qq.com )"
        private val ARTIST_SEPARATORS = Regex("""\s*(/|、|&|＆|,|，|;|；|\+|\bfeat\.?|\bft\.?|\bwith\b)\s*""", RegexOption.IGNORE_CASE)

        /** 繁体 → 简体（系统 ICU，Android 10+） */
        private val toSimplified: Transliterator? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { Transliterator.getInstance("Hant-Hans") }.getOrNull()
            } else {
                null
            }
    }
}
