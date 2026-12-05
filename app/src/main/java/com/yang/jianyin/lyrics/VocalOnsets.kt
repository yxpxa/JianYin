package com.yang.jianyin.lyrics

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 一首歌的人声曲线：每 [hopMs] 毫秒一帧，
 * - onset：人声"起音"强度（新的字开始唱时会有一个尖峰），0～1
 * - energy：人声能量（有没有在唱），0～1
 * 卡拉OK 用它把每个字对到真正开始唱的位置，见 [KaraokeTimer]。
 */
class VocalOnsets(val hopMs: Int, private val onsetBytes: ByteArray, private val energyBytes: ByteArray) {
    val frames: Int get() = onsetBytes.size
    fun onset(frame: Int): Float = if (frame in onsetBytes.indices) (onsetBytes[frame].toInt() and 0xFF) / 255f else 0f
    fun energy(frame: Int): Float = if (frame in energyBytes.indices) (energyBytes[frame].toInt() and 0xFF) / 255f else 0f

    internal fun write(file: File) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use {
            it.writeInt(MAGIC)
            it.writeInt(hopMs)
            it.writeInt(onsetBytes.size)
            it.write(onsetBytes)
            it.write(energyBytes)
        }
        tmp.renameTo(file)
    }

    companion object {
        private const val MAGIC = 0x4A594B31 // "JYK1"

        internal fun read(file: File): VocalOnsets? = runCatching {
            DataInputStream(file.inputStream().buffered()).use {
                if (it.readInt() != MAGIC) return null
                val hop = it.readInt()
                val n = it.readInt()
                if (n <= 0 || n > 2_000_000) return null
                val o = ByteArray(n).also { b -> it.readFully(b) }
                val e = ByteArray(n).also { b -> it.readFully(b) }
                VocalOnsets(hop, o, e)
            }
        }.getOrNull()
    }
}

/**
 * 在本机分析人声节奏（不联网、不上传）：
 * 1. MediaCodec 把歌曲解码成 PCM，降采样到约 11 kHz
 * 2. 短时傅里叶变换（512 点，10 ms 一帧）
 * 3. 人声增强：中置声道（L+R）减去侧声道（L−R）的幅度——人声通常在正中间，伴奏多在两侧
 * 4. 在 200～4000 Hz 人声频段计算能量和"谱通量"（新的音开始时频谱突然增加）
 * 5. 归一化后存成每帧 2 字节，缓存在 files/karaoke/，同一首歌只分析一次（5 分钟的歌约 60 KB）
 */
object VocalOnsetAnalyzer {
    private const val TAG = "VocalOnsets"
    private const val HOP_MS = 10
    private const val FFT_N = 512
    private const val TARGET_RATE = 11025

    /** 缓存文件名：文件路径 + 大小 + 修改时间，歌曲文件换了会重新分析 */
    fun cacheFile(context: Context, key: String): File =
        File(File(context.filesDir, "karaoke"), Integer.toHexString(key.hashCode()) + "-" + key.length + ".jyk")

    suspend fun load(context: Context, uri: Uri, key: String): VocalOnsets? = withContext(Dispatchers.Default) {
        val file = cacheFile(context, key)
        VocalOnsets.read(file)?.let { return@withContext it }
        val result = runCatching { analyze(context, uri) }
            .onFailure { if (it !is kotlinx.coroutines.CancellationException) Log.w(TAG, "分析失败", it) }
            .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else null }
        result?.let { runCatching { it.write(file) } }
        result
    }

    /** 清除全部分析缓存（设置里用） */
    fun clearCache(context: Context) {
        File(context.filesDir, "karaoke").listFiles()?.forEach { it.delete() }
    }

    fun cacheSize(context: Context): Long =
        File(context.filesDir, "karaoke").listFiles()?.sumOf { it.length() } ?: 0L

    private suspend fun analyze(context: Context, uri: Uri): VocalOnsets? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            val stft = Stft()
            stft.rate = sampleRate / max(1, sampleRate / TARGET_RATE)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            // 降采样：每 decim 个样本取平均
            var decim = max(1, sampleRate / TARGET_RATE)
            var accMid = 0f
            var accSide = 0f
            var accCount = 0

            while (!outputDone) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        decim = max(1, sampleRate / TARGET_RATE)
                        stft.rate = sampleRate / decim
                    }
                    outIdx >= 0 -> {
                        val out = codec.getOutputBuffer(outIdx)!!.order(ByteOrder.nativeOrder())
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        if (floatPcm) {
                            val fb = out.asFloatBuffer()
                            while (fb.remaining() >= channels) {
                                val l = fb.get()
                                val r = if (channels > 1) fb.get() else l
                                for (c in 2 until channels) fb.get()
                                accMid += (l + r) * 0.5f
                                accSide += (l - r) * 0.5f
                                if (++accCount == decim) {
                                    stft.push(accMid / decim, accSide / decim)
                                    accMid = 0f; accSide = 0f; accCount = 0
                                }
                            }
                        } else {
                            val sb = out.asShortBuffer()
                            while (sb.remaining() >= channels) {
                                val l = sb.get() / 32768f
                                val r = if (channels > 1) sb.get() / 32768f else l
                                for (c in 2 until channels) sb.get()
                                accMid += (l + r) * 0.5f
                                accSide += (l - r) * 0.5f
                                if (++accCount == decim) {
                                    stft.push(accMid / decim, accSide / decim)
                                    accMid = 0f; accSide = 0f; accCount = 0
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            return stft.finish()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /** 流式短时傅里叶变换 + 人声特征 */
    private class Stft {
        var rate = 0
        // 环形缓冲：最近 FFT_N 个样本
        private val midBuf = FloatArray(FFT_N)
        private val sideBuf = FloatArray(FFT_N)
        private var writePos = 0
        private var filled = 0
        private var sinceHop = 0
        private val window = FloatArray(FFT_N) { (0.5 - 0.5 * cos(2 * PI * it / (FFT_N - 1))).toFloat() }
        private val re = FloatArray(FFT_N)
        private val im = FloatArray(FFT_N)
        private var prev = FloatArray(FFT_N / 2)
        private var cur = FloatArray(FFT_N / 2)
        private val onsets = FloatList()
        private val energies = FloatList()

        fun push(mid: Float, side: Float) {
            midBuf[writePos] = mid
            sideBuf[writePos] = side
            writePos = (writePos + 1) % FFT_N
            if (filled < FFT_N) filled++
            if (rate == 0) return
            if (++sinceHop >= max(1, rate * HOP_MS / 1000)) {
                sinceHop = 0
                frame()
            }
        }

        private fun frame() {
            // 两路实信号合成一次复数 FFT：实部 = 中置，虚部 = 侧声道
            for (i in 0 until FFT_N) {
                val idx = (writePos + i) % FFT_N // 从最旧的样本开始
                val w = window[i]
                re[i] = midBuf[idx] * w
                im[i] = sideBuf[idx] * w
            }
            fft(re, im)
            val binHz = rate.toFloat() / FFT_N
            val lo = max(1, (200 / binHz).toInt())
            val hi = minOf(FFT_N / 2 - 1, (4000 / binHz).toInt())
            var flux = 0f
            var energy = 0f
            for (b in lo..hi) {
                val xr = re[b]; val xi = im[b]
                val yr = re[FFT_N - b]; val yi = im[FFT_N - b]
                val mr = (xr + yr) * 0.5f; val mi = (xi - yi) * 0.5f // 中置的频谱
                val sr = (xi + yi) * 0.5f; val si = (yr - xr) * 0.5f // 侧声道的频谱
                val m = sqrt(mr * mr + mi * mi)
                val sd = sqrt(sr * sr + si * si)
                val vocal = max(0f, m - sd) // 中置减侧声道：保留正中间的人声
                val l = ln(1f + 100f * vocal)
                cur[b] = l
                energy += l
                val d = l - prev[b]
                if (d > 0) flux += d
            }
            val t = prev; prev = cur; cur = t
            onsets.add(flux)
            energies.add(energy)
        }

        fun finish(): VocalOnsets? {
            // 帧时间对准窗口中心（窗长 46 ms，约 2 帧）
            val shift = 2
            val o = onsets.toArray().drop(shift).toFloatArray()
            val e = energies.toArray().drop(shift).toFloatArray()
            val n = o.size
            if (n < 100) return null
            // 起音：减去 0.4 秒滑动平均，只留尖峰
            val win = 20
            val detr = FloatArray(n)
            var sum = 0f
            for (i in 0 until n) {
                sum += o[i]
                if (i >= 2 * win + 1) sum -= o[i - 2 * win - 1]
                val c = i - win
                if (c >= 0) {
                    val count = minOf(i + 1, 2 * win + 1)
                    detr[c] = max(0f, o[c] - sum / count)
                }
            }
            return VocalOnsets(HOP_MS, quantize(detr), quantize(e))
        }

        /** 按 98% 分位数归一化到 0～255 */
        private fun quantize(a: FloatArray): ByteArray {
            val sorted = a.copyOf().also { it.sort() }
            val ref = sorted[(sorted.size * 0.98).toInt().coerceAtMost(sorted.size - 1)].takeIf { it > 0f } ?: 1f
            return ByteArray(a.size) { i -> (a[i] / ref * 255f).toInt().coerceIn(0, 255).toByte() }
        }

        /** 原地基 2 FFT */
        private fun fft(re: FloatArray, im: FloatArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j xor bit
                if (i < j) {
                    var t = re[i]; re[i] = re[j]; re[j] = t
                    t = im[i]; im[i] = im[j]; im[j] = t
                }
            }
            var len = 2
            while (len <= n) {
                val ang = -2 * PI / len
                val wr = cos(ang).toFloat()
                val wi = sin(ang).toFloat()
                var i = 0
                while (i < n) {
                    var cr = 1f
                    var ci = 0f
                    for (k in 0 until len / 2) {
                        val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                        val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                        re[i + k + len / 2] = re[i + k] - ar
                        im[i + k + len / 2] = im[i + k] - ai
                        re[i + k] += ar
                        im[i + k] += ai
                        val ncr = cr * wr - ci * wi
                        ci = cr * wi + ci * wr
                        cr = ncr
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }

    /** 不装箱的 Float 动态数组 */
    private class FloatList {
        private var data = FloatArray(4096)
        var size = 0
            private set

        fun add(v: Float) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = v
        }

        fun toArray(): FloatArray = data.copyOf(size)
    }
}
