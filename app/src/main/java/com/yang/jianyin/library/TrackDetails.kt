package com.yang.jianyin.library

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import com.yang.jianyin.data.Track
import com.yang.jianyin.util.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 读取一首歌的详细信息（歌曲详情弹窗用）：
 * 标签信息（年份、流派等）、音频参数（码率、采样率、声道）、文件信息（大小、时间、路径）。
 */
object TrackDetailsLoader {

    suspend fun load(context: Context, track: Track, lyricsLabel: String?): List<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            // ---- 标签与码率（MediaMetadataRetriever） ----
            val tags = LinkedHashMap<String, String>()
            var bitrateBps: Long? = null
            val retriever = MediaMetadataRetriever()
            // FTP 歌曲不在这里读文件（要联网），只显示已知信息
            if (!track.isRemote) try {
                retriever.setDataSource(context, track.contentUri)
                val keys = listOf(
                    "专辑艺术家" to MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST,
                    "年份" to MediaMetadataRetriever.METADATA_KEY_YEAR,
                    "流派" to MediaMetadataRetriever.METADATA_KEY_GENRE,
                    "音轨号" to MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER,
                    "作曲" to MediaMetadataRetriever.METADATA_KEY_COMPOSER,
                )
                for ((label, key) in keys) {
                    val value = retriever.extractMetadata(key)?.trim()
                    if (!value.isNullOrEmpty()) tags[label] = TagFixer.fixGbk(value) ?: value
                }
                bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
            } catch (e: Exception) {
                // 个别文件读不出标签，不影响其他信息
            } finally {
                runCatching { retriever.release() }
            }
            if (track.isRemote) runCatching { retriever.release() }

            // ---- 采样率与声道（MediaExtractor，所有安卓版本都支持） ----
            var sampleRate: Int? = null
            var channels: Int? = null
            val extractor = MediaExtractor()
            if (!track.isRemote) try {
                extractor.setDataSource(context, track.contentUri, null)
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                    if (!mime.startsWith("audio/")) continue
                    if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    }
                    if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    break
                }
            } catch (e: Exception) {
                // 忽略
            } finally {
                runCatching { extractor.release() }
            }
            if (track.isRemote) runCatching { extractor.release() }

            // ---- 版权：手动填写的优先（"" = 不显示），否则读文件标签 ----
            val copyright = when (val c = track.copyright) {
                null -> EmbeddedTags.copyright(context, track)
                else -> c.ifBlank { null }
            }

            // ---- 组装显示内容 ----
            val rows = ArrayList<Pair<String, String>>()
            rows += "歌名" to track.title
            rows += "歌手" to track.displayArtist
            track.album?.let { rows += "专辑" to it }
            tags.forEach { (label, value) -> rows += label to value }
            copyright?.let { rows += "版权" to it }
            rows += "时长" to formatDuration(track.durationMs)

            val filePath = if (track.isRemote) android.net.Uri.parse(track.path).path.orEmpty() else track.path
            val ext = filePath.substringAfterLast('.', "").uppercase(Locale.US)
            rows += "格式" to listOfNotNull(ext.ifEmpty { null }, track.mimeType).joinToString(" · ")
            bitrateBps?.takeIf { it > 0 }?.let { rows += "码率" to "${it / 1000} kbps" }
            sampleRate?.let { rows += "采样率" to String.format(Locale.US, "%.1f kHz", it / 1000f) }
            channels?.let {
                rows += "声道" to when (it) {
                    1 -> "单声道"
                    2 -> "立体声"
                    else -> "$it 声道"
                }
            }

            rows += "文件大小" to formatSize(track.size)
            if (track.dateModified > 0) {
                rows += "修改时间" to SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                    .format(Date(track.dateModified * 1000))
            }
            if (lyricsLabel != null) rows += "歌词" to lyricsLabel
            rows += "路径" to if (track.isRemote) "FTP：$filePath" else track.path
            rows
        }

    fun formatSize(bytes: Long): String = when {
        bytes <= 0 -> "未知"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024f)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024f * 1024f))
    }
}
