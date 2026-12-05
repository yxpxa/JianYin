package com.yang.jianyin.lyrics

import android.content.Context
import com.yang.jianyin.data.Track
import java.io.InputStream

/**
 * 读取歌曲文件里自带的歌词（不联网）：
 * - mp3：ID3v2 标签里的 SYLT（同步歌词）或 USLT（歌词文本，很多下载的歌在这里放了带时间的 LRC）
 * - flac：Vorbis 注释里的 LYRICS / UNSYNCEDLYRICS
 * - m4a：iTunes 风格元数据 moov/udta/meta/ilst 里的 ©lyr
 *
 * 只返回带时间标签、能同步滚动的歌词（转成标准 LRC 文本）；没有时间的纯文本歌词不返回。
 */
object EmbeddedLyrics {

    /** 标签最多读这么大（封面图片可能很大，再大的不读） */
    private const val MAX_TAG_BYTES = 16 * 1024 * 1024

    fun read(context: Context, track: Track): String? = try {
        context.contentResolver.openInputStream(track.contentUri)?.use { input ->
            val head = input.readExactly(4) ?: return@use null
            when {
                head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte() ->
                    readId3(head, input)

                String(head, Charsets.US_ASCII) == "fLaC" -> readFlac(input)
                else -> {
                    // m4a：第一个盒子是 ftyp（前 4 字节是长度，接着 4 字节类型）
                    val type = input.readExactly(4) ?: return@use null
                    if (String(type, Charsets.ISO_8859_1) == "ftyp") readMp4(int32(head, 0).toLong(), input) else null
                }
            }
        }
    } catch (e: Exception) {
        null
    }

    // ============================== mp3：ID3v2 ==============================

    private fun readId3(head: ByteArray, input: InputStream): String? {
        val rest = input.readExactly(6) ?: return null
        val major = head[3].toInt() and 0xFF // 2、3、4
        val flags = rest[1].toInt() and 0xFF
        val size = synchsafe(rest, 2)
        if (major !in 2..4 || size <= 0 || size > MAX_TAG_BYTES) return null
        var tag = input.readExactly(size) ?: return null

        // 整个标签做过"反同步"处理（ID3v2.2/2.3）
        if (major < 4 && flags and 0x80 != 0) tag = removeUnsync(tag)

        var pos = 0
        // 扩展头
        if (major >= 3 && flags and 0x40 != 0 && tag.size >= 4) {
            pos = if (major == 4) synchsafe(tag, 0) else int32(tag, 0) + 4
        }

        var syncedFromSylt: String? = null
        var fromUslt: String? = null
        val headerSize = if (major == 2) 6 else 10
        while (pos + headerSize <= tag.size) {
            val idLen = if (major == 2) 3 else 4
            val id = String(tag, pos, idLen, Charsets.ISO_8859_1)
            if (id[0] == '\u0000') break // 后面是填充
            val frameSize = when (major) {
                2 -> int24(tag, pos + 3)
                3 -> int32(tag, pos + 4)
                else -> synchsafe(tag, pos + 4)
            }
            val formatFlags = if (major == 2) 0 else tag[pos + 9].toInt() and 0xFF
            val start = pos + headerSize
            if (frameSize <= 0 || start + frameSize > tag.size) break
            pos = start + frameSize

            // 压缩、加密的帧跳过
            val skip = when (major) {
                3 -> formatFlags and 0xC0 != 0
                4 -> formatFlags and 0x0C != 0
                else -> false
            }
            if (skip) continue
            var frame = tag.copyOfRange(start, start + frameSize)
            if (major == 4) {
                if (formatFlags and 0x01 != 0) frame = frame.copyOfRange(4.coerceAtMost(frame.size), frame.size) // 数据长度指示
                if (formatFlags and 0x02 != 0) frame = removeUnsync(frame)
            }

            when (id) {
                "SYLT", "SLT" -> if (syncedFromSylt == null) syncedFromSylt = parseSylt(frame)
                "USLT", "ULT" -> if (fromUslt == null) fromUslt = parseUslt(frame)
            }
        }
        return syncedFromSylt ?: fromUslt
    }

    /** USLT：编码(1) 语言(3) 描述(以 0 结尾) 歌词文本。只要带时间标签的 */
    private fun parseUslt(frame: ByteArray): String? {
        if (frame.size < 5) return null
        val encoding = frame[0].toInt()
        val descEnd = findTerminator(frame, 4, encoding)
        val textStart = descEnd + terminatorSize(encoding)
        if (textStart >= frame.size) return null
        val text = decode(frame, textStart, frame.size, encoding)
        val lyrics = LrcParser.parse(text) ?: return null
        return LrcParser.toStandardLrc(lyrics)
    }

    /**
     * SYLT：编码(1) 语言(3) 时间格式(1，2=毫秒) 内容类型(1) 描述(以 0 结尾)，
     * 然后重复：文本(以 0 结尾) + 时间(4 字节)
     */
    private fun parseSylt(frame: ByteArray): String? {
        if (frame.size < 7) return null
        val encoding = frame[0].toInt()
        val timeFormat = frame[4].toInt()
        if (timeFormat != 2) return null // 1 = 按 MPEG 帧计时，很少见，不支持
        var pos = findTerminator(frame, 6, encoding) + terminatorSize(encoding)
        val entries = ArrayList<Pair<Long, String>>() // 时间, 原始文本（不去空白）
        while (pos < frame.size) {
            val end = findTerminator(frame, pos, encoding)
            val text = decode(frame, pos, end, encoding)
            pos = end + terminatorSize(encoding)
            if (pos + 4 > frame.size) break
            val time = int32(frame, pos).toLong()
            pos += 4
            entries += time to text
        }
        // 逐字 SYLT：每条是一个字或音节，换行的那条以 \n 或 \r 开头。合成整行并保留逐字时间（卡拉OK 用）
        val breaks = entries.count { it.second.startsWith("\n") || it.second.startsWith("\r") }
        val lines = ArrayList<LyricLine>()
        if (breaks >= 3 && entries.size > breaks * 2) {
            var words = ArrayList<LyricWord>()
            fun flush() {
                val trimmed = words.filter { it.text.isNotBlank() || words.size == 1 }
                if (trimmed.isNotEmpty()) {
                    val fixed = trimmed.toMutableList()
                    fixed[0] = fixed[0].copy(text = fixed[0].text.trimStart())
                    fixed[fixed.size - 1] = fixed[fixed.size - 1].copy(text = fixed[fixed.size - 1].text.trimEnd())
                    val ws = fixed.filter { it.text.isNotEmpty() }
                    if (ws.isNotEmpty()) lines += LyricLine(ws[0].startMs, ws.joinToString("") { it.text }, ws, ws.last().endMs)
                }
                words = ArrayList()
            }
            val sorted = entries.sortedBy { it.first }
            for ((k, e) in sorted.withIndex()) {
                val newLine = e.second.startsWith("\n") || e.second.startsWith("\r")
                if (newLine) flush()
                val next = sorted.getOrNull(k + 1)
                // 下一条换行时，这个字的结束时间不确定（可能有长停顿），留空由卡拉OK 自己估计
                val end = next?.takeIf { !(it.second.startsWith("\n") || it.second.startsWith("\r")) }?.first
                words += LyricWord(e.first, end, e.second.trimStart('\n', '\r'))
            }
            flush()
        } else {
            for ((time, text) in entries) lines += LyricLine(time, text.trim())
        }
        if (lines.count { it.text.isNotEmpty() } < 3) return null
        return LrcParser.toStandardLrc(Lyrics(lines.sortedBy { it.timeMs }))
    }

    private fun terminatorSize(encoding: Int) = if (encoding == 1 || encoding == 2) 2 else 1

    /** 找字符串结尾的 0（UTF-16 是两个 0，且要对齐） */
    private fun findTerminator(data: ByteArray, from: Int, encoding: Int): Int {
        if (encoding == 1 || encoding == 2) {
            var i = from
            while (i + 1 < data.size) {
                if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) return i
                i += 2
            }
        } else {
            for (i in from until data.size) if (data[i] == 0.toByte()) return i
        }
        return data.size
    }

    private fun decode(data: ByteArray, from: Int, to: Int, encoding: Int): String {
        if (to <= from) return ""
        val bytes = data.copyOfRange(from, to)
        return when (encoding) {
            1 -> String(bytes, Charsets.UTF_16) // 带 BOM
            2 -> String(bytes, Charsets.UTF_16BE)
            3 -> String(bytes, Charsets.UTF_8)
            // 0 本应是 ISO-8859-1，但很多国内的歌实际存的是 GBK 或 UTF-8
            else -> LrcParser.decode(bytes)
        }
    }

    private fun removeUnsync(data: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(data.size)
        var i = 0
        while (i < data.size) {
            out.write(data[i].toInt())
            if (data[i] == 0xFF.toByte() && i + 1 < data.size && data[i + 1] == 0.toByte()) i++
            i++
        }
        return out.toByteArray()
    }

    // ============================== flac：Vorbis 注释 ==============================

    private fun readFlac(input: InputStream): String? {
        while (true) {
            val header = input.readExactly(4) ?: return null
            val isLast = header[0].toInt() and 0x80 != 0
            val type = header[0].toInt() and 0x7F
            val length = int24(header, 1)
            if (type == 4) {
                if (length > MAX_TAG_BYTES) return null
                val block = input.readExactly(length) ?: return null
                return parseVorbisComments(block)
            }
            input.skipFully(length.toLong())
            if (isLast) return null
        }
    }

    private fun parseVorbisComments(block: ByteArray): String? {
        var pos = 0
        fun le32(): Int {
            val v = (block[pos].toInt() and 0xFF) or
                ((block[pos + 1].toInt() and 0xFF) shl 8) or
                ((block[pos + 2].toInt() and 0xFF) shl 16) or
                ((block[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4
            return v
        }
        if (block.size < 8) return null
        val vendorLen = le32()
        if (vendorLen < 0 || pos + vendorLen > block.size) return null
        pos += vendorLen
        if (pos + 4 > block.size) return null
        val count = le32()
        repeat(count) {
            if (pos + 4 > block.size) return null
            val len = le32()
            if (len < 0 || pos + len > block.size) return null
            val comment = String(block, pos, len, Charsets.UTF_8)
            pos += len
            val key = comment.substringBefore('=').uppercase()
            if (key == "LYRICS" || key == "UNSYNCEDLYRICS") {
                val lyrics = LrcParser.parse(comment.substringAfter('='))
                if (lyrics != null) return LrcParser.toStandardLrc(lyrics)
            }
        }
        return null
    }

    // ============================== m4a：MP4 盒子 ==============================

    private val MOOV = "moov".toByteArray(Charsets.ISO_8859_1)
    private val UDTA = "udta".toByteArray(Charsets.ISO_8859_1)
    private val META = "meta".toByteArray(Charsets.ISO_8859_1)
    private val ILST = "ilst".toByteArray(Charsets.ISO_8859_1)
    private val DATA = "data".toByteArray(Charsets.ISO_8859_1)
    private val LYR = byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte())

    /**
     * 顺序读取顶层盒子，跳过音频数据（mdat），找到 moov 后在内存里解析：
     * moov → udta → meta（完整盒子，先跳过 4 字节版本/标志）→ ilst → ©lyr → data（8 字节类型+语言后是 UTF-8 文本）
     */
    private fun readMp4(ftypSize: Long, input: InputStream): String? {
        if (ftypSize < 8) return null
        input.skipFully(ftypSize - 8)
        while (true) {
            val header = input.readExactly(8) ?: return null
            var size = int32(header, 0).toLong() and 0xFFFFFFFFL
            var headerLen = 8L
            if (size == 1L) {
                val large = input.readExactly(8) ?: return null
                size = (int32(large, 0).toLong() shl 32) or (int32(large, 4).toLong() and 0xFFFFFFFFL)
                headerLen = 16L
            }
            val isMoov = header.copyOfRange(4, 8).contentEquals(MOOV)
            if (size == 0L) {
                // 一直到文件末尾
                if (!isMoov) return null
            } else if (size < headerLen) {
                return null
            }
            val bodySize = if (size == 0L) MAX_TAG_BYTES.toLong() else size - headerLen
            if (isMoov) {
                if (bodySize > MAX_TAG_BYTES) return null
                val body = readUpTo(input, bodySize.toInt())
                return parseMoov(body)
            }
            input.skipFully(bodySize)
        }
    }

    private fun parseMoov(moov: ByteArray): String? {
        val udta = findChild(moov, 0, moov.size, UDTA)
        // 常见位置 moov/udta/meta；少数文件直接在 moov/meta
        val meta = (udta?.let { findChild(moov, it.first, it.last + 1, META) }) ?: findChild(moov, 0, moov.size, META)
            ?: return null
        val ilst = findChild(moov, meta.first + 4, meta.last + 1, ILST) ?: return null // meta 有 4 字节版本/标志
        val lyr = findChild(moov, ilst.first, ilst.last + 1, LYR) ?: return null
        val data = findChild(moov, lyr.first, lyr.last + 1, DATA) ?: return null
        val textStart = data.first + 8 // 4 字节类型（1 = UTF-8）+ 4 字节语言
        if (textStart > data.last) return null
        val text = String(moov, textStart, data.last + 1 - textStart, Charsets.UTF_8)
        val lyrics = LrcParser.parse(text) ?: return null
        return LrcParser.toStandardLrc(lyrics)
    }

    /** 在 [start, end) 范围内找类型为 type 的子盒子，返回它的内容范围（不含盒子头） */
    private fun findChild(buf: ByteArray, start: Int, end: Int, type: ByteArray): IntRange? {
        var pos = start
        while (pos + 8 <= end) {
            var size = int32(buf, pos).toLong() and 0xFFFFFFFFL
            var headerLen = 8
            if (size == 1L && pos + 16 <= end) {
                size = (int32(buf, pos + 8).toLong() shl 32) or (int32(buf, pos + 12).toLong() and 0xFFFFFFFFL)
                headerLen = 16
            } else if (size == 0L) {
                size = (end - pos).toLong()
            }
            if (size < headerLen || pos + size > end) return null
            val matches = buf[pos + 4] == type[0] && buf[pos + 5] == type[1] &&
                buf[pos + 6] == type[2] && buf[pos + 7] == type[3]
            if (matches) return (pos + headerLen) until (pos + size.toInt())
            pos += size.toInt()
        }
        return null
    }

    /** 读最多 n 字节（文件提前结束就返回已读到的） */
    private fun readUpTo(input: InputStream, n: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(n, 1 shl 20))
        val buf = ByteArray(64 * 1024)
        var left = n
        while (left > 0) {
            val r = input.read(buf, 0, minOf(buf.size, left))
            if (r < 0) break
            out.write(buf, 0, r)
            left -= r
        }
        return out.toByteArray()
    }

    // ============================== 工具 ==============================

    private fun InputStream.readExactly(n: Int): ByteArray? {
        val buf = ByteArray(n)
        var read = 0
        while (read < n) {
            val r = read(buf, read, n - read)
            if (r < 0) return null
            read += r
        }
        return buf
    }

    private fun InputStream.skipFully(n: Long) {
        var left = n
        while (left > 0) {
            val skipped = skip(left)
            if (skipped <= 0) {
                if (read() < 0) return
                left--
            } else {
                left -= skipped
            }
        }
    }

    private fun synchsafe(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0x7F) shl 21) or ((b[at + 1].toInt() and 0x7F) shl 14) or
            ((b[at + 2].toInt() and 0x7F) shl 7) or (b[at + 3].toInt() and 0x7F)

    private fun int32(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)

    private fun int24(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 16) or ((b[at + 1].toInt() and 0xFF) shl 8) or (b[at + 2].toInt() and 0xFF)
}
