package com.yang.jianyin.playback

import android.content.Context
import android.net.Uri
import java.io.FileInputStream
import java.nio.ByteBuffer

/**
 * 读取歌曲文件里的 ReplayGain 标签（REPLAYGAIN_TRACK_GAIN，单位 dB）。
 *
 * 不同格式存放的位置不同：mp3 的 ID3v2 TXXX 帧 / 文件末尾的 APEv2 标签、flac/ogg 的 Vorbis 注释、
 * m4a 的 "----:com.apple.iTunes:replaygain_track_gain"。它们都会以文字形式写出键名和 "-6.54 dB" 这样的值，
 * 所以这里统一在文件头部（标签区）和尾部查找键名，再取后面紧跟的数值，不必逐个格式解析。
 * opus 的 R128_TRACK_GAIN（Q7.8 定点数，参考 −23 LUFS）换算成 ReplayGain 的参考响度。
 */
object ReplayGainReader {

    private const val HEAD_BYTES = 2 * 1024 * 1024
    private const val MAX_ID3_BYTES = 8 * 1024 * 1024
    private const val TAIL_BYTES = 256 * 1024

    private val GAIN_VALUE = Regex("""([+-]?\d{1,2}(?:[.,]\d+)?)\s*dB""", RegexOption.IGNORE_CASE)
    private val R128_VALUE = Regex("""^\s*([+-]?\d{1,6})""")

    /** 返回曲目增益（dB）；没有标签或读不到时返回 null */
    fun read(context: Context, uri: Uri): Float? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                val size = ch.size()
                if (size <= 0) return@use null
                // 头部：ID3v2 标签按它自己的长度读（封面图片可能在前面），其他格式读前 2MB
                val first = ByteBuffer.allocate(10)
                ch.read(first, 0)
                val headLen = id3Size(first.array())?.let { (it + 10).coerceAtMost(MAX_ID3_BYTES) } ?: HEAD_BYTES
                val head = readAt(ch, 0, minOf(size, headLen.toLong()).toInt())
                find(head)?.let { return@use it }
                // 尾部：mp3 的 APEv2 标签、moov 在文件末尾的 m4a
                if (size > headLen) {
                    val tailLen = minOf(size - headLen, TAIL_BYTES.toLong()).toInt()
                    find(readAt(ch, size - tailLen, tailLen))
                } else {
                    null
                }
            }
        }
    }.getOrNull()

    private fun readAt(ch: java.nio.channels.FileChannel, position: Long, length: Int): ByteArray {
        val buf = ByteBuffer.allocate(length)
        var pos = position
        while (buf.hasRemaining()) {
            val n = ch.read(buf, pos)
            if (n <= 0) break
            pos += n
        }
        return buf.array().copyOf(buf.position())
    }

    /** ID3v2 头部的标签长度（synchsafe 整数）；不是 ID3 返回 null */
    private fun id3Size(h: ByteArray): Int? {
        if (h.size < 10 || h[0] != 'I'.code.toByte() || h[1] != 'D'.code.toByte() || h[2] != '3'.code.toByte()) return null
        return ((h[6].toInt() and 0x7F) shl 21) or ((h[7].toInt() and 0x7F) shl 14) or
            ((h[8].toInt() and 0x7F) shl 7) or (h[9].toInt() and 0x7F)
    }

    private fun find(data: ByteArray): Float? {
        // ISO-8859-1 一个字节对应一个字符，位置不会错乱；UTF-16 的 ID3 帧去掉 0 字节后也能匹配
        val text = String(data, Charsets.ISO_8859_1)
        trackGain(text)?.let { return it }
        if (text.indexOf('\u0000') >= 0) {
            trackGain(text.replace("\u0000", ""))?.let { return it }
        }
        return r128(text)
    }

    private fun trackGain(text: String): Float? {
        var from = 0
        while (true) {
            val at = text.indexOf("replaygain_track_gain", from, ignoreCase = true)
            if (at < 0) return null
            val start = at + "replaygain_track_gain".length
            val window = text.substring(start, minOf(text.length, start + 64))
            GAIN_VALUE.find(window)?.let { m ->
                m.groupValues[1].replace(',', '.').toFloatOrNull()?.let { if (it in -30f..30f) return it }
            }
            from = start
        }
    }

    /** opus：R128_TRACK_GAIN=整数（1/256 dB，参考 −23 LUFS）→ ReplayGain（参考 −18 LUFS）要再加 5 dB */
    private fun r128(text: String): Float? {
        val key = "R128_TRACK_GAIN="
        val at = text.indexOf(key, ignoreCase = true)
        if (at < 0) return null
        val window = text.substring(at + key.length, minOf(text.length, at + key.length + 16))
        val q = R128_VALUE.find(window)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return q / 256f + 5f
    }
}
