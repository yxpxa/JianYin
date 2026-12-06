package com.yang.jianyin.library

import android.content.Context
import com.yang.jianyin.data.Track
import java.io.InputStream

/**
 * 读取系统接口读不到的文本标签（目前是"版权"）：
 * - mp3：ID3v2 的 TCOP（2.2 为 TCR）
 * - flac：Vorbis 注释 COPYRIGHT
 * - m4a：moov/udta/meta/ilst/cprt
 * 只读文件开头的标签部分，不改文件。
 */
object EmbeddedTags {

    private const val MAX_TAG_BYTES = 16 * 1024 * 1024

    fun copyright(context: Context, track: Track): String? {
        if (track.isRemote) return null
        return try {
            context.contentResolver.openInputStream(track.contentUri)?.use { input ->
                val head = input.readExactly(4) ?: return@use null
                when {
                    head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte() ->
                        id3Text(head, input, setOf("TCOP", "TCR"))
                    String(head, Charsets.US_ASCII) == "fLaC" -> vorbis(input, "COPYRIGHT")
                    else -> {
                        val type = input.readExactly(4) ?: return@use null
                        if (String(type, Charsets.ISO_8859_1) == "ftyp") mp4Text(int32(head, 0).toLong(), input, "cprt") else null
                    }
                }
            }?.trim()?.takeIf { it.isNotEmpty() }?.let { TagFixer.fixGbk(it) ?: it }
        } catch (e: Exception) {
            null
        }
    }

    // ---------------- ID3v2 文本帧 ----------------

    private fun id3Text(head: ByteArray, input: InputStream, ids: Set<String>): String? {
        val rest = input.readExactly(6) ?: return null
        val major = head[3].toInt() and 0xFF
        val flags = rest[1].toInt() and 0xFF
        val size = synchsafe(rest, 2)
        if (major !in 2..4 || size <= 0 || size > MAX_TAG_BYTES) return null
        var tag = input.readExactly(size) ?: return null
        if (major < 4 && flags and 0x80 != 0) tag = removeUnsync(tag)
        var pos = 0
        if (major >= 3 && flags and 0x40 != 0 && tag.size >= 4) {
            pos = if (major == 4) synchsafe(tag, 0) else int32(tag, 0) + 4
        }
        val headerSize = if (major == 2) 6 else 10
        while (pos + headerSize <= tag.size) {
            val idLen = if (major == 2) 3 else 4
            val id = String(tag, pos, idLen, Charsets.ISO_8859_1)
            if (id[0] == '\u0000') break
            val frameSize = when (major) {
                2 -> int24(tag, pos + 3)
                3 -> int32(tag, pos + 4)
                else -> synchsafe(tag, pos + 4)
            }
            val formatFlags = if (major == 2) 0 else tag[pos + 9].toInt() and 0xFF
            val start = pos + headerSize
            if (frameSize <= 0 || start + frameSize > tag.size) break
            pos = start + frameSize
            if (id !in ids) continue
            val skip = when (major) {
                3 -> formatFlags and 0xC0 != 0
                4 -> formatFlags and 0x0C != 0
                else -> false
            }
            if (skip) continue
            var frame = tag.copyOfRange(start, start + frameSize)
            if (major == 4) {
                if (formatFlags and 0x01 != 0) frame = frame.copyOfRange(4.coerceAtMost(frame.size), frame.size)
                if (formatFlags and 0x02 != 0) frame = removeUnsync(frame)
            }
            if (frame.isEmpty()) continue
            return decodeText(frame, 1, frame.size, frame[0].toInt()).trimEnd('\u0000')
        }
        return null
    }

    private fun decodeText(data: ByteArray, from: Int, to: Int, encoding: Int): String {
        if (from >= to) return ""
        return when (encoding) {
            1 -> String(data, from, to - from, Charsets.UTF_16)
            2 -> String(data, from, to - from, Charsets.UTF_16BE)
            3 -> String(data, from, to - from, Charsets.UTF_8)
            // ISO-8859-1：国内很多文件其实是 GBK，交给 TagFixer.fixGbk 还原
            else -> String(data, from, to - from, Charsets.ISO_8859_1)
        }
    }

    private fun removeUnsync(data: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(data.size)
        var i = 0
        while (i < data.size) {
            val b = data[i]
            out.write(b.toInt())
            if (b == 0xFF.toByte() && i + 1 < data.size && data[i + 1] == 0.toByte()) i++
            i++
        }
        return out.toByteArray()
    }

    // ---------------- FLAC Vorbis 注释 ----------------

    private fun vorbis(input: InputStream, key: String): String? {
        while (true) {
            val header = input.readExactly(4) ?: return null
            val isLast = header[0].toInt() and 0x80 != 0
            val type = header[0].toInt() and 0x7F
            val length = int24(header, 1)
            if (type == 4) {
                if (length > MAX_TAG_BYTES) return null
                val block = input.readExactly(length) ?: return null
                var pos = 0
                fun le32(): Int {
                    val v = (block[pos].toInt() and 0xFF) or ((block[pos + 1].toInt() and 0xFF) shl 8) or
                        ((block[pos + 2].toInt() and 0xFF) shl 16) or ((block[pos + 3].toInt() and 0xFF) shl 24)
                    pos += 4
                    return v
                }
                if (block.size < 8) return null
                val vendor = le32()
                if (vendor < 0 || pos + vendor + 4 > block.size) return null
                pos += vendor
                val count = le32()
                repeat(count) {
                    if (pos + 4 > block.size) return null
                    val len = le32()
                    if (len < 0 || pos + len > block.size) return null
                    val comment = String(block, pos, len, Charsets.UTF_8)
                    pos += len
                    if (comment.substringBefore('=').equals(key, ignoreCase = true)) return comment.substringAfter('=')
                }
                return null
            }
            input.skipFully(length.toLong())
            if (isLast) return null
        }
    }

    // ---------------- MP4 ilst ----------------

    private fun mp4Text(ftypSize: Long, input: InputStream, atom: String): String? {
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
            val isMoov = String(header, 4, 4, Charsets.ISO_8859_1) == "moov"
            if (size != 0L && size < headerLen) return null
            val body = if (size == 0L) MAX_TAG_BYTES.toLong() else size - headerLen
            if (isMoov) {
                if (body > MAX_TAG_BYTES) return null
                val moov = readUpTo(input, body.toInt())
                val udta = find(moov, 0, moov.size, "udta")
                val meta = udta?.let { find(moov, it.first, it.last + 1, "meta") } ?: find(moov, 0, moov.size, "meta") ?: return null
                val ilst = find(moov, meta.first + 4, meta.last + 1, "ilst") ?: return null
                val item = find(moov, ilst.first, ilst.last + 1, atom) ?: return null
                val data = find(moov, item.first, item.last + 1, "data") ?: return null
                val start = data.first + 8
                if (start > data.last) return null
                return String(moov, start, data.last + 1 - start, Charsets.UTF_8)
            }
            if (size == 0L) return null
            input.skipFully(body)
        }
    }

    /** 在 [start, end) 里找类型为 [type] 的子盒子，返回它的内容范围 */
    private fun find(buf: ByteArray, start: Int, end: Int, type: String): IntRange? {
        var pos = start
        while (pos + 8 <= end) {
            val size = int32(buf, pos)
            if (size < 8 || pos + size > end) return null
            if (String(buf, pos + 4, 4, Charsets.ISO_8859_1) == type) return (pos + 8) until (pos + size)
            pos += size
        }
        return null
    }

    // ---------------- 工具 ----------------

    private fun readUpTo(input: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var read = 0
        while (read < n) {
            val r = input.read(buf, read, n - read)
            if (r < 0) break
            read += r
        }
        return if (read == n) buf else buf.copyOf(read)
    }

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
            val s = skip(left)
            if (s <= 0) {
                if (read() < 0) return
                left--
            } else {
                left -= s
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
