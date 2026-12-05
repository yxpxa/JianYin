package com.yang.jianyin.lyrics

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * 把歌曲（或其中一段）解码成 16 kHz 单声道 16 位 WAV，给 AI 语音识别用。
 * 5 分钟的歌约 9.6 MB。
 */
object AudioDecode {
    private const val OUT_RATE = 16000

    /**
     * 从 [startMs] 开始解码 [lengthMs] 毫秒（null = 到结尾），返回 WAV 文件的字节。
     */
    suspend fun wav16k(context: Context, uri: Uri, startMs: Long = 0L, lengthMs: Long? = null): ByteArray =
        withContext(Dispatchers.Default) {
            val pcm = decode(context, uri, startMs, lengthMs)
            wrapWav(pcm)
        }

    private suspend fun decode(context: Context, uri: Uri, startMs: Long, lengthMs: Long?): ShortArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalStateException("文件里没有音频")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            if (startMs > 0) extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()

            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            val endUs = lengthMs?.let { (startMs + it) * 1000 }
            val startUs = startMs * 1000
            val out = Resampler(rate)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var done = false
            while (!done) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val idx = codec.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        val buf = codec.getInputBuffer(idx)!!
                        val size = extractor.readSampleData(buf, 0)
                        val t = extractor.sampleTime
                        if (size < 0 || (endUs != null && t > endUs + 500_000)) {
                            codec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(idx, 0, size, t, 0)
                            extractor.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        out.srcRate = rate
                    }
                    oi >= 0 -> {
                        val buf: ByteBuffer = codec.getOutputBuffer(oi)!!.order(ByteOrder.nativeOrder())
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val bytesPerSample = if (floatPcm) 4 else 2
                        val frames = info.size / (bytesPerSample * channels)
                        // 这一块的起始时间；seek 落在关键帧上，开头多出来的部分跳过
                        val blockStartUs = info.presentationTimeUs
                        for (f in 0 until frames) {
                            var sum = 0f
                            for (c in 0 until channels) {
                                sum += if (floatPcm) buf.float else buf.short / 32768f
                            }
                            val tUs = blockStartUs + f * 1_000_000L / rate
                            if (tUs < startUs) continue
                            if (endUs != null && tUs >= endUs) {
                                done = true
                                break
                            }
                            out.push(sum / channels)
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                    }
                }
            }
            return out.result()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /** 线性插值重采样到 16 kHz，先做一个简单的低通减少混叠 */
    private class Resampler(var srcRate: Int) {
        private var data = ShortArray(1 shl 16)
        private var size = 0
        private var srcIndex = 0L
        private var nextPos = 0.0
        private var prev = 0f
        private var lp1 = 0f
        private var lp2 = 0f

        fun push(x: Float) {
            // 三点平滑 [0.25, 0.5, 0.25]
            val y = 0.25f * lp2 + 0.5f * lp1 + 0.25f * x
            lp2 = lp1
            lp1 = x
            val step = srcRate.toDouble() / OUT_RATE
            while (nextPos <= srcIndex) {
                val frac = (nextPos - (srcIndex - 1)).toFloat().coerceIn(0f, 1f)
                add(prev + (y - prev) * frac)
                nextPos += step
            }
            prev = y
            srcIndex++
        }

        private fun add(v: Float) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = (v * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }

        fun result(): ShortArray = data.copyOf(size)
    }

    private fun wrapWav(pcm: ShortArray): ByteArray {
        val dataLen = pcm.size * 2
        val b = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + dataLen); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(1)
        b.putInt(OUT_RATE); b.putInt(OUT_RATE * 2); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(dataLen)
        for (s in pcm) b.putShort(s)
        return b.array()
    }
}
