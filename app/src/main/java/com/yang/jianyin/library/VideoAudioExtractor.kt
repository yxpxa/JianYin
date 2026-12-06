package com.yang.jianyin.library

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext

/** 提取的音频保存到哪里 */
sealed class SaveTarget {
    /** 媒体库里的文件夹（相对路径，如 "Music/" 或 "Music/流行/"），安卓 10 以上不需要权限 */
    data class MediaFolder(val relativePath: String) : SaveTarget() {
        override val label: String get() = relativePath.trimEnd('/')
    }

    /** 用户在系统文件夹选择器里选的文件夹（已持久授权） */
    data class Tree(val uri: Uri, override val label: String) : SaveTarget()

    abstract val label: String

    fun encode(): String = when (this) {
        is MediaFolder -> "ms:$relativePath"
        is Tree -> "tree:$uri|$label"
    }

    companion object {
        /** 安卓允许直接写入音频的顶层文件夹 */
        val AUDIO_ROOTS = setOf("Music", "Podcasts", "Audiobooks", "Recordings")

        fun decode(s: String?): SaveTarget? = when {
            s == null -> null
            s.startsWith("ms:") -> MediaFolder(s.removePrefix("ms:"))
            s.startsWith("tree:") -> {
                val rest = s.removePrefix("tree:")
                val sep = rest.lastIndexOf('|')
                if (sep < 0) Tree(Uri.parse(rest), rest) else Tree(Uri.parse(rest.substring(0, sep)), rest.substring(sep + 1))
            }
            else -> null
        }

        /** 手机存储根目录下的绝对路径 → 可直接写入的相对路径（如 /storage/emulated/0/Music/流行 → Music/流行/）；不能直接写入返回 null */
        fun relativeOf(absFolder: String): String? {
            val root = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/') + "/"
            if (!absFolder.startsWith(root)) return null
            val rel = absFolder.removePrefix(root).trim('/')
            if (rel.isEmpty() || rel.substringBefore('/') !in AUDIO_ROOTS) return null
            return "$rel/"
        }
    }
}

/**
 * 从视频里提取音频，保存成 .m4a（全部在手机上完成）：
 * - 声音是 AAC（抖音、微信等平台的视频基本都是）：原样取出、重新封装，不重新压缩，音质不变，很快
 * - 其他编码：解码后重新编码成 AAC（128 kbps）
 */
object VideoAudioExtractor {

    class VideoInfo(val uri: Uri, val displayName: String, val durationMs: Long, val thumbnail: Bitmap?, val hasAudio: Boolean)

    class Result(
        /** 保存后的绝对路径（用于扫描和匹配曲库；拿不到时为 null） */
        val path: String?,
        val fileName: String,
    )

    /** 读取视频的名称、时长、缩略图、有没有声音 */
    suspend fun info(context: Context, uri: Uri): VideoInfo = withContext(Dispatchers.IO) {
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: "视频"
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            val thumb = runCatching { retriever.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) }.getOrNull()
                ?.let { scale(it, 160) }
            VideoInfo(uri, name, duration, thumb, hasAudio)
        } catch (e: Exception) {
            VideoInfo(uri, name, 0L, null, false)
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** 默认封面时间：第 3 秒，视频不够长就第 1 秒（再短取一半） */
    fun defaultCoverMs(durationMs: Long): Long =
        if (durationMs >= 3500) 3000L else 1000L.coerceAtMost(durationMs / 2)

    /** 截取视频画面当封面（[atMs] < 0 时用默认时间），最大 1000 像素 */
    suspend fun coverFrame(context: Context, uri: Uri, durationMs: Long, atMs: Long = -1L): Bitmap? =
        frameAt(context, uri, if (atMs >= 0) atMs else defaultCoverMs(durationMs), 1000)

    /** 取某一时刻的画面（精确到帧），最大 [maxPx] 像素 */
    suspend fun frameAt(context: Context, uri: Uri, atMs: Long, maxPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.getFrameAtTime(atMs.coerceAtLeast(0) * 1000, MediaMetadataRetriever.OPTION_CLOSEST)?.let { scale(it, maxPx) }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun scale(b: Bitmap, max: Int): Bitmap {
        val side = maxOf(b.width, b.height)
        if (side <= max) return b
        val f = max.toFloat() / side
        return Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
    }

    /**
     * 提取 [video] 的音频，以 [baseName].m4a 保存到 [target]（重名时系统自动加序号）。
     * [onProgress] 0～1。失败抛出异常（信息可直接显示）。
     */
    suspend fun extract(
        context: Context,
        video: Uri,
        target: SaveTarget,
        baseName: String,
        artist: String?,
        onProgress: (Float) -> Unit,
    ): Result = withContext(Dispatchers.IO) {
        val temp = File(context.cacheDir, "extract_${System.nanoTime()}.m4a")
        try {
            toM4a(context, video, temp, onProgress)
            val name = safeName(baseName).ifEmpty { "提取的音频" }
            when (target) {
                is SaveTarget.MediaFolder -> saveToMediaStore(context, temp, target.relativePath, name, artist)
                is SaveTarget.Tree -> saveToTree(context, temp, target.uri, name)
            }
        } finally {
            temp.delete()
        }
    }

    // ---------------- 视频 → m4a 临时文件 ----------------

    private suspend fun toM4a(context: Context, video: Uri, out: File, onProgress: (Float) -> Unit) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, video, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalStateException("这个视频没有声音")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                remux(extractor, format, durationUs, out, onProgress)
            } else {
                transcode(extractor, format, durationUs, out, onProgress)
            }
        } finally {
            runCatching { extractor.release() }
        }
    }

    /** AAC：原样复制到 MP4 容器 */
    private suspend fun remux(extractor: MediaExtractor, format: MediaFormat, durationUs: Long, out: File, onProgress: (Float) -> Unit) {
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            val dst = muxer.addTrack(format)
            muxer.start()
            started = true
            val size = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
            val buf = ByteBuffer.allocate(maxOf(size, 256 * 1024))
            val info = MediaCodec.BufferInfo()
            var count = 0
            while (true) {
                coroutineContext.ensureActive()
                val n = extractor.readSampleData(buf, 0)
                if (n < 0) break
                info.offset = 0
                info.size = n
                info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0)
                info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(dst, buf, info)
                extractor.advance()
                if (++count % 200 == 0 && durationUs > 0) onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
            }
            onProgress(1f)
        } finally {
            if (started) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    /** 其他编码：解码成 PCM，再编码成 AAC */
    private suspend fun transcode(extractor: MediaExtractor, format: MediaFormat, durationUs: Long, out: File, onProgress: (Float) -> Unit) {
        val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        decoder.configure(format, null, null, 0)
        decoder.start()
        var encoder: MediaCodec? = null
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxTrack = -1
        var muxStarted = false
        val info = MediaCodec.BufferInfo()
        val encInfo = MediaCodec.BufferInfo()
        var inputDone = false
        var decodeDone = false
        var encodeDone = false
        // 解码出来、还没交给编码器的 PCM
        var pending: ByteArray? = null
        var pendingPts = 0L
        var pendingEos = false
        try {
            while (!encodeDone) {
                coroutineContext.ensureActive()
                // 1. 喂解码器
                if (!inputDone) {
                    val idx = decoder.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        val b = decoder.getInputBuffer(idx)!!
                        val n = extractor.readSampleData(b, 0)
                        if (n < 0) {
                            decoder.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(idx, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                // 2. 取解码结果
                if (!decodeDone && pending == null) {
                    val oi = decoder.dequeueOutputBuffer(info, 10_000)
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED || (oi >= 0 && encoder == null)) {
                        val pcmFormat = decoder.outputFormat
                        if (encoder == null) {
                            val rate = pcmFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            val ch = pcmFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                            val ef = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, ch).apply {
                                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 256 * 1024)
                            }
                            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                                configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                                start()
                            }
                        }
                    }
                    if (oi >= 0) {
                        val ob = decoder.getOutputBuffer(oi)!!
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        pending = ByteArray(info.size).also { ob.get(it) }
                        pendingPts = info.presentationTimeUs
                        pendingEos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        decoder.releaseOutputBuffer(oi, false)
                        if (pendingEos) decodeDone = true
                        if (durationUs > 0) onProgress((pendingPts.toFloat() / durationUs).coerceIn(0f, 0.99f))
                    }
                }
                if (decodeDone && encoder == null) throw IllegalStateException("无法解码这个视频的声音")
                val enc = encoder ?: continue
                // 3. 把 PCM 交给编码器（一块可能要分几次）
                val data = pending
                if (data != null) {
                    val idx = enc.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        val b = enc.getInputBuffer(idx)!!
                        b.clear()
                        val n = minOf(b.remaining(), data.size)
                        b.put(data, 0, n)
                        val rest = data.size - n
                        val eosNow = pendingEos && rest == 0
                        enc.queueInputBuffer(idx, 0, n, pendingPts, if (eosNow) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        pending = if (rest > 0) data.copyOfRange(n, data.size) else null
                    }
                }
                // 4. 取编码结果写入文件
                val eo = enc.dequeueOutputBuffer(encInfo, 10_000)
                when {
                    eo == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        muxTrack = muxer.addTrack(enc.outputFormat)
                        muxer.start()
                        muxStarted = true
                    }
                    eo >= 0 -> {
                        val ob = enc.getOutputBuffer(eo)!!
                        if (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) encInfo.size = 0
                        if (encInfo.size > 0 && muxStarted) {
                            ob.position(encInfo.offset)
                            ob.limit(encInfo.offset + encInfo.size)
                            muxer.writeSampleData(muxTrack, ob, encInfo)
                        }
                        enc.releaseOutputBuffer(eo, false)
                        if (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encodeDone = true
                    }
                }
            }
            onProgress(1f)
        } finally {
            runCatching { decoder.stop() }
            runCatching { decoder.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            if (muxStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
        if (!muxStarted) throw IllegalStateException("转换音频失败")
    }

    // ---------------- 保存 ----------------

    private fun saveToMediaStore(context: Context, temp: File, relativePath: String, name: String, artist: String?): Result {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // 安卓 9 及以下：直接写文件（需要存储权限，简音扫描曲库时已获取）
            val dir = File(Environment.getExternalStorageDirectory(), relativePath).apply { mkdirs() }
            val file = uniqueFile(dir, name)
            temp.copyTo(file)
            return Result(file.absolutePath, file.name)
        }
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.m4a")
            put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.TITLE, name)
            if (!artist.isNullOrBlank()) put(MediaStore.Audio.Media.ARTIST, artist)
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IllegalStateException("无法在「${relativePath.trimEnd('/')}」里创建文件")
        try {
            resolver.openOutputStream(uri)?.use { out -> temp.inputStream().use { it.copyTo(out) } }
                ?: throw IllegalStateException("无法写入文件")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        var path: String? = null
        var fileName = "$name.m4a"
        runCatching {
            @Suppress("DEPRECATION")
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    path = c.getString(0)
                    fileName = c.getString(1) ?: fileName
                }
            }
        }
        return Result(path, fileName)
    }

    private fun saveToTree(context: Context, temp: File, tree: Uri, name: String): Result {
        val resolver = context.contentResolver
        val dirDoc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = DocumentsContract.createDocument(resolver, dirDoc, "audio/mp4", "$name.m4a")
            ?: throw IllegalStateException("无法在选择的文件夹里创建文件（可能需要重新选择文件夹）")
        resolver.openOutputStream(doc)?.use { out -> temp.inputStream().use { it.copyTo(out) } }
            ?: throw IllegalStateException("无法写入文件")
        // 文档 id 形如 primary:Music/讲书/孔乙己.m4a → 绝对路径（只认手机存储）
        val docId = DocumentsContract.getDocumentId(doc)
        val path = if (docId.startsWith("primary:")) {
            Environment.getExternalStorageDirectory().absolutePath + "/" + docId.removePrefix("primary:")
        } else {
            null
        }
        return Result(path, path?.substringAfterLast('/') ?: "$name.m4a")
    }

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, "$name.m4a")
        var i = 2
        while (f.exists()) f = File(dir, "$name (${i++}).m4a")
        return f
    }

    /** 文件名里不能有的字符换掉 */
    fun safeName(s: String): String = s.replace(Regex("""[\\/:*?"<>|\r\n\t]"""), " ").trim().take(80)
}
