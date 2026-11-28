package com.yang.jianyin.util

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File

/**
 * 用系统自带的 AAC 编码器把 16 位单声道 PCM 压成 .m4a（不引入第三方库）。
 * 语音用 48kbps 足够清楚：36 秒约 220KB，比同长度 WAV（约 1.7MB）小约 87%。
 */
object AacEncoder {

    /** 编码成功返回 true；失败时删除不完整的输出文件并返回 false（调用方可改存 WAV） */
    fun encodePcm16Mono(pcm: ByteArray, sampleRate: Int, out: File, bitRate: Int = 48_000): Boolean {
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        val ok = runCatching {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
            }
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec = c
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            out.parentFile?.mkdirs()
            val m = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m

            val info = MediaCodec.BufferInfo()
            var track = -1
            var offset = 0
            var inputDone = false
            var outputDone = false
            var idle = 0
            while (!outputDone) {
                if (!inputDone) {
                    val inIndex = c.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buffer = c.getInputBuffer(inIndex) ?: error("no input buffer")
                        buffer.clear()
                        var n = minOf(buffer.remaining(), pcm.size - offset)
                        n -= n % 2 // 按完整的 16 位采样送入
                        val ptsUs = offset / 2L * 1_000_000L / sampleRate
                        if (n <= 0) {
                            c.queueInputBuffer(inIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            buffer.put(pcm, offset, n)
                            c.queueInputBuffer(inIndex, 0, n, ptsUs, 0)
                            offset += n
                        }
                    }
                }
                val outIndex = c.dequeueOutputBuffer(info, 10_000)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = m.addTrack(c.outputFormat)
                        m.start()
                        muxerStarted = true
                    }
                    outIndex >= 0 -> {
                        idle = 0
                        val data = c.getOutputBuffer(outIndex)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (data != null && info.size > 0 && muxerStarted) {
                            data.position(info.offset)
                            data.limit(info.offset + info.size)
                            m.writeSampleData(track, data, info)
                        }
                        c.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                    else -> {
                        if (inputDone && ++idle > 500) error("encoder timeout") // 约 5 秒没有输出
                    }
                }
            }
            muxerStarted
        }.getOrDefault(false)

        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { if (muxerStarted) muxer?.stop() }
        runCatching { muxer?.release() }
        if (!ok || out.length() == 0L) {
            out.delete()
            return false
        }
        return true
    }

    /** 读取 WAV（简音自己写的 44 字节头、16 位单声道）里的 PCM 和采样率；格式不对返回 null */
    fun readWav(file: File): Pair<ByteArray, Int>? = runCatching {
        val bytes = file.readBytes()
        if (bytes.size <= 44 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") return null
        val sampleRate = (bytes[24].toInt() and 0xFF) or ((bytes[25].toInt() and 0xFF) shl 8) or
            ((bytes[26].toInt() and 0xFF) shl 16) or ((bytes[27].toInt() and 0xFF) shl 24)
        val channels = (bytes[22].toInt() and 0xFF) or ((bytes[23].toInt() and 0xFF) shl 8)
        if (channels != 1) return null
        bytes.copyOfRange(44, bytes.size) to sampleRate
    }.getOrNull()
}
