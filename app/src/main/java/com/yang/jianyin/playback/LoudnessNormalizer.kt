package com.yang.jianyin.playback

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.audiofx.LoudnessEnhancer
import androidx.media3.common.Player
import com.yang.jianyin.data.AppSettings
import com.yang.jianyin.data.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 音量均衡（响度归一）：让每首歌听起来差不多响。
 *
 * 做法：
 * 1. 文件里有 ReplayGain 标签（REPLAYGAIN_TRACK_GAIN）就直接用；
 *    没有时，第一次播放某首歌时，在后台解码它开头、中间、结尾附近各 8 秒，算出平均响度（去掉静音段的 RMS，单位 dBFS），
 *    结果保存下来，以后不再计算；同时提前计算下一首
 * 2. 播放时按"目标响度 − 这首歌的响度"调整：
 *    - 太响的歌：降低播放器音量
 *    - 太轻的歌：用系统的 LoudnessEnhancer 提升（自带限幅，不容易破音）
 * 3. 调整范围限制在 −12 dB ~ +6 dB，避免极端情况
 *
 * 只影响本 App 的声音；设置里可以关闭。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LoudnessNormalizer(
    private val context: Context,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
) {
    private val prefs = context.getSharedPreferences("loudness", Context.MODE_PRIVATE)

    /** 一次只分析一首，避免占用太多 CPU */
    private val analyzeDispatcher = Dispatchers.IO.limitedParallelism(1)

    private var player: Player? = null
    private var enhancer: LoudnessEnhancer? = null
    private var currentId: Long? = null
    private var analyzeJob: Job? = null
    private var rampJob: Job? = null

    /** 播放服务创建播放器后调用（在主线程） */
    fun attach(player: Player, audioSessionId: Int) {
        release()
        this.player = player
        enhancer = runCatching { LoudnessEnhancer(audioSessionId) }.getOrNull()
        onTrackChanged()
    }

    /** 切歌、或设置开关变化时调用（在主线程） */
    fun onTrackChanged() {
        val p = player ?: return
        val id = p.currentMediaItem?.mediaId?.toLongOrNull()
        currentId = id
        rampJob?.cancel()
        // FTP 歌曲不测量（要把整首下载下来解码，太费流量），按原音量播放
        if (id == null || id < 0 || !settings.loudnessNormalize.value) {
            apply(0f)
            return
        }
        val measured = cached(id)
        if (measured != null) {
            apply(gainFor(measured))
        } else {
            apply(0f) // 先按原音量播放，算好后平滑调整
            analyze(id) { loudness ->
                if (currentId == id && settings.loudnessNormalize.value) ramp(gainFor(loudness))
            }
        }
        // 顺便提前算下一首，切过去时就能直接用
        val nextIndex = p.nextMediaItemIndex
        if (nextIndex != androidx.media3.common.C.INDEX_UNSET) {
            p.getMediaItemAt(nextIndex).mediaId.toLongOrNull()?.takeIf { it > 0 }?.let { nextId ->
                if (cached(nextId) == null) analyze(nextId) {}
            }
        }
    }

    /** 播放服务销毁时调用 */
    fun release() {
        analyzeJob?.cancel()
        rampJob?.cancel()
        duckJob?.cancel()
        duck = 1f
        runCatching { enhancer?.release() }
        enhancer = null
        player = null
    }

    private fun cached(id: Long): Float? =
        if (prefs.contains(id.toString())) prefs.getFloat(id.toString(), 0f) else null

    private fun gainFor(loudnessDb: Float): Float = (TARGET_DB - loudnessDb).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)

    private fun analyze(id: Long, onDone: (Float) -> Unit) {
        analyzeJob = scope.launch {
            val loudness = withContext(analyzeDispatcher) {
                val uri = Track.contentUriOf(id)
                // 文件里有 ReplayGain 标签就直接用（不用解码，几乎立即生效）；没有再自己测量
                cached(id) ?: (ReplayGainReader.read(context, uri)?.let { rg -> TARGET_DB - (rg + REPLAYGAIN_OFFSET_DB) }
                    ?: runCatching { measure(uri) }.getOrNull())?.also {
                    prefs.edit().putFloat(id.toString(), it).apply()
                }
            }
            if (loudness != null) onDone(loudness)
        }
    }

    /** 1 秒内平滑过渡到目标增益（播放中途调整时不会突然变响/变轻） */
    private fun ramp(targetDb: Float) {
        val p = player ?: return
        val startDb = currentGainDb
        rampJob?.cancel()
        rampJob = scope.launch {
            val steps = 10
            for (i in 1..steps) {
                if (player !== p) return@launch
                apply(startDb + (targetDb - startDb) * i / steps)
                delay(100)
            }
        }
    }

    private var currentGainDb = 0f

    /** 临时压低音乐（AI 播客说话时），1 = 不压低 */
    private var duck = 1f
    private var duckJob: Job? = null

    /** 平滑地把音乐压低到 target（0–1）或恢复（1），约 0.6 秒 */
    fun setDuck(target: Float) {
        duckJob?.cancel()
        val start = duck
        duckJob = scope.launch {
            val steps = 8
            for (i in 1..steps) {
                duck = start + (target - start) * i / steps
                apply(currentGainDb)
                delay(75)
            }
        }
    }

    /** 应用增益（dB）：负数降低播放器音量，正数用 LoudnessEnhancer 提升 */
    private fun apply(gainDb: Float) {
        val p = player ?: return
        currentGainDb = gainDb
        if (gainDb <= 0f) {
            p.volume = 10f.pow(gainDb / 20f) * duck
            runCatching { enhancer?.setEnabled(false) }
        } else {
            p.volume = duck
            runCatching {
                enhancer?.setTargetGain((gainDb * 100).toInt()) // 单位：毫贝
                enhancer?.setEnabled(true)
            }
        }
    }

    /**
     * 测量响度：解码 3 段各 8 秒（短歌就整首），按 50 毫秒分块算 RMS，
     * 丢掉安静的块（低于 −50 dBFS，比如前奏的静音），剩下的取能量平均，换算成 dBFS。
     */
    private fun measure(uri: android.net.Uri): Float? {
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
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val windowUs = WINDOW_SECONDS * 1_000_000L
            val starts = if (durationUs > windowUs * 4) {
                listOf(0.2, 0.5, 0.75).map { (durationUs * it).toLong() }
            } else {
                listOf(0L)
            }
            val acc = Accumulator()
            for (start in starts) {
                val end = if (starts.size == 1) Long.MAX_VALUE else start + windowUs
                extractor.seekTo(start, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                codec.flush()
                decodeWindow(extractor, codec, end, acc)
            }
            return acc.loudnessDb()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private fun decodeWindow(extractor: MediaExtractor, codec: MediaCodec, endUs: Long, acc: Accumulator) {
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var floatPcm = false
        var channels = 2
        var sampleRate = 44100
        var idle = 0
        while (idle < 200) {
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(10_000)
                if (inIndex >= 0) {
                    val buffer = codec.getInputBuffer(inIndex)
                    val size = if (buffer != null) extractor.readSampleData(buffer, 0) else -1
                    if (size < 0 || extractor.sampleTime > endUs) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = codec.dequeueOutputBuffer(info, 10_000)
            when {
                outIndex >= 0 -> {
                    idle = 0
                    val out = codec.getOutputBuffer(outIndex)
                    if (out != null && info.size > 0) {
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        acc.add(out.slice().order(ByteOrder.nativeOrder()), floatPcm, channels, sampleRate)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }

                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    channels = f.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
                    sampleRate = f.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
                    floatPcm = f.getIntegerOrDefault(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) ==
                        AudioFormat.ENCODING_PCM_FLOAT
                }

                else -> idle++
            }
        }
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, default: Int): Int =
        if (containsKey(key)) getInteger(key) else default

    /** 按 50 毫秒分块累计能量 */
    private class Accumulator {
        private var blockSum = 0.0
        private var blockCount = 0
        private var blockSize = 0
        private var loudSum = 0.0
        private var loudBlocks = 0

        fun add(buffer: java.nio.ByteBuffer, floatPcm: Boolean, channels: Int, sampleRate: Int) {
            if (blockSize == 0) blockSize = (sampleRate * channels / 20).coerceAtLeast(1)
            if (floatPcm) {
                val fb = buffer.asFloatBuffer()
                while (fb.hasRemaining()) push(fb.get().toDouble())
            } else {
                val sb = buffer.asShortBuffer()
                while (sb.hasRemaining()) push(sb.get() / 32768.0)
            }
        }

        private fun push(sample: Double) {
            blockSum += sample * sample
            blockCount++
            if (blockCount >= blockSize) {
                val ms = blockSum / blockCount
                if (ms > SILENCE_MS) {
                    loudSum += ms
                    loudBlocks++
                }
                blockSum = 0.0
                blockCount = 0
            }
        }

        fun loudnessDb(): Float? {
            if (loudBlocks < 10) return null
            val rms = sqrt(loudSum / loudBlocks)
            return (20 * log10(rms)).toFloat()
        }
    }

    companion object {
        /** 目标响度（RMS dBFS）。流行歌大约 −10 ~ −12，老歌 −16 ~ −20 */
        private const val TARGET_DB = -14f
        private const val MIN_GAIN_DB = -12f
        private const val MAX_GAIN_DB = 6f
        private const val WINDOW_SECONDS = 8

        /**
         * ReplayGain 把歌曲调到约 −18 LUFS，而这里的目标响度（去静音 RMS −14 dBFS）大约相当于 −14 LUFS，
         * 所以标签里的增益再加 4 dB，和自己测量的歌听起来一样响
         */
        private const val REPLAYGAIN_OFFSET_DB = 4f

        /** −50 dBFS 以下当作静音（能量 = 10^(−50/10)） */
        private const val SILENCE_MS = 1e-5
    }
}
