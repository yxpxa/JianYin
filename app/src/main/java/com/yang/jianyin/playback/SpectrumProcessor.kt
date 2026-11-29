package com.yang.jianyin.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import java.util.concurrent.atomic.AtomicInteger

/**
 * 播放键里跳动的频谱条用的数据。
 *
 * 作为 ExoPlayer 音频链路里的一个"旁听"处理器：声音原样通过，同时把左右声道混成单声道，
 * 每攒够 1024 个采样做一次 FFT，按低音到高音分成 [BANDS] 段，算出 0–1 的强度。
 * 不需要录音权限（系统的 Visualizer 要录音权限），也不受系统音效、音量影响。
 * 只在界面显示频谱时才计算（[acquire]/[release]），平时只是把数据原样传过去。
 */
@OptIn(UnstableApi::class)
class SpectrumProcessor : BaseAudioProcessor() {

    /** 正在显示频谱的界面数（播放页和迷你播放条可能同时在） */
    private val users = AtomicInteger(0)

    /** 有界面在显示频谱时为 true */
    @Volatile
    var enabled = false
        private set

    /** 开始显示频谱 */
    fun acquire() {
        users.incrementAndGet()
        enabled = true
    }

    /** 不再显示频谱 */
    fun release() {
        if (users.decrementAndGet() <= 0) {
            users.set(0)
            enabled = false
        }
    }

    /** 最新一次的各段强度（0–1），界面每帧读取 */
    @Volatile
    var levels: FloatArray = FloatArray(BANDS)
        private set

    private var encoding = C.ENCODING_INVALID
    private var channels = 0
    private var sampleRate = 44_100

    private val window = FloatArray(FFT_SIZE)
    private var filled = 0
    private var lastComputeNs = 0L

    /** 各频段最近的"响度参考"（dB）：遇到更响的立刻跟上，之后每秒缓慢回落 */
    private val reference = FloatArray(BANDS) { REF_FLOOR_DB }

    private val re = FloatArray(FFT_SIZE)
    private val im = FloatArray(FFT_SIZE)
    private val hann = FloatArray(FFT_SIZE) { i -> (0.5 - 0.5 * cos(2 * PI * i / (FFT_SIZE - 1))).toFloat() }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        encoding = inputAudioFormat.encoding
        channels = inputAudioFormat.channelCount
        sampleRate = inputAudioFormat.sampleRate
        // 原样输出，不改变格式
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        if (enabled) analyze(inputBuffer.duplicate().order(ByteOrder.nativeOrder()))
        val out = replaceOutputBuffer(size)
        out.put(inputBuffer)
        out.flip()
    }

    override fun onFlush() {
        filled = 0
    }

    override fun onReset() {
        filled = 0
        levels = FloatArray(BANDS)
        reference.fill(REF_FLOOR_DB)
    }

    private fun analyze(buf: ByteBuffer) {
        if (channels <= 0) return
        when (encoding) {
            C.ENCODING_PCM_16BIT -> {
                val frameBytes = 2 * channels
                while (buf.remaining() >= frameBytes) {
                    var sum = 0f
                    repeat(channels) { sum += buf.short / 32768f }
                    push(sum / channels)
                }
            }
            C.ENCODING_PCM_FLOAT -> {
                val frameBytes = 4 * channels
                while (buf.remaining() >= frameBytes) {
                    var sum = 0f
                    repeat(channels) { sum += buf.float }
                    push(sum / channels)
                }
            }
            else -> Unit // 其他格式（如直通的压缩音频）不显示频谱
        }
    }

    private fun push(sample: Float) {
        window[filled++] = sample
        if (filled < FFT_SIZE) return
        filled = 0
        val now = System.nanoTime()
        if (now - lastComputeNs < MIN_INTERVAL_NS) return
        val dt = if (lastComputeNs == 0L) 0f else ((now - lastComputeNs) / 1e9f).coerceAtMost(1f)
        lastComputeNs = now
        levels = spectrum(dt)
    }

    /**
     * 加汉宁窗做 FFT，按对数频段取平均能量，换算成 0–1。
     *
     * 不用固定的 dB 刻度（音乐的响度大多挤在很窄的范围里，轻重音差别看不出来），
     * 而是和这一段最近的"最响"比：和最响一样满格，轻 [RANGE_DB] 分贝就归零，再用幂曲线拉开差距。
     * 参考值遇到更响的立即跟上、每秒回落 [REF_DECAY_DB_PER_S] 分贝，
     * 所以副歌后的安静段落会明显变矮，过几秒才慢慢适应；每个频段单独比，低音不会总压过高音。
     */
    private fun spectrum(dt: Float): FloatArray {
        for (i in 0 until FFT_SIZE) {
            re[i] = window[i] * hann[i]
            im[i] = 0f
        }
        fft(re, im)
        val result = FloatArray(BANDS)
        val binHz = sampleRate.toFloat() / FFT_SIZE
        for (b in 0 until BANDS) {
            val from = (BAND_EDGES[b] / binHz).toInt().coerceIn(1, FFT_SIZE / 2 - 1)
            val to = (BAND_EDGES[b + 1] / binHz).toInt().coerceIn(from + 1, FFT_SIZE / 2)
            var energy = 0f
            for (k in from until to) energy += re[k] * re[k] + im[k] * im[k]
            val magnitude = sqrt(energy / (to - from)) / (FFT_SIZE / 4f)
            val db = 20 * log10(magnitude + 1e-6f)
            val ref = maxOf(db, reference[b] - REF_DECAY_DB_PER_S * dt, REF_FLOOR_DB)
            reference[b] = ref
            val x = ((db - (ref - RANGE_DB)) / RANGE_DB).coerceIn(0f, 1f)
            result[b] = x.pow(CONTRAST)
        }
        return result
    }

    /** 原地基 2 FFT */
    private fun fft(x: FloatArray, y: FloatArray) {
        val n = x.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var t = x[i]; x[i] = x[j]; x[j] = t
                t = y[i]; y[i] = y[j]; y[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2 * PI / len
            val wr = cos(angle).toFloat()
            val wi = sin(angle).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f
                var ci = 0f
                for (k in 0 until len / 2) {
                    val a = i + k
                    val b = a + len / 2
                    val tr = x[b] * cr - y[b] * ci
                    val ti = x[b] * ci + y[b] * cr
                    x[b] = x[a] - tr
                    y[b] = y[a] - ti
                    x[a] += tr
                    y[a] += ti
                    val nr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    companion object {
        const val BANDS = 5

        /** 比最响轻多少分贝时归零 */
        private const val RANGE_DB = 24f

        /** 响度参考每秒回落多少分贝 */
        private const val REF_DECAY_DB_PER_S = 2f

        /** 参考值下限：很安静的歌、淡入淡出时不把底噪放大成满格 */
        private const val REF_FLOOR_DB = -42f

        /** 大于 1 时轻的更矮、重的更突出 */
        private const val CONTRAST = 1.6f
        private const val FFT_SIZE = 1024
        private const val MIN_INTERVAL_NS = 30_000_000L // 最快每秒约 33 次

        /** 低音 → 高音的分段边界（Hz） */
        private val BAND_EDGES = floatArrayOf(40f, 200f, 600f, 1_800f, 5_000f, 12_000f)
    }
}
