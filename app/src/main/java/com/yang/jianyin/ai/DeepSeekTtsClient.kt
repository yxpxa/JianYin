package com.yang.jianyin.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.yang.jianyin.util.AacEncoder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * DeepSeek 语音合成（火山引擎没开通时的保底）。
 *
 * POST https://api.deepseek.com/v1/tools/tts，请求头 Authorization: Bearer <DeepSeek Key>（和写剧本用同一个 Key）
 * body {text, voice_id: stella（女）/ tide（男）, format: pcm}
 * 返回二进制音频；pcm = 24kHz、16 位、单声道。不能调语速和语气。
 * 一次一个音色，所以逐句合成，拼接 PCM（每句后 0.3 秒静音），再用系统 AAC 编码器压成 m4a（失败时存 WAV）。
 */
class DeepSeekTtsClient(private val settings: AiSettings) {

    suspend fun synthesize(lines: List<Pair<String, String>>, out: File): PodcastAudio = withContext(Dispatchers.IO) {
        val cfg = settings.config.value
        if (cfg.apiKey.isBlank()) throw PodcastException("请先在 设置 → AI 文字 里填写 DeepSeek API Key", fatal = true)
        val pcm = ByteArrayOutputStream()
        val gap = ByteArray(SAMPLE_RATE * 2 * GAP_MS / 1000)
        try {
            for ((voice, text) in lines) {
                pcm.write(request(cfg, voice, text))
                pcm.write(gap)
            }
        } catch (e: PodcastException) {
            throw e
        } catch (e: IOException) {
            throw PodcastException("网络错误：${e.message ?: e.javaClass.simpleName}")
        }
        val data = pcm.toByteArray()
        val duration = data.size / (SAMPLE_RATE * 2.0)
        // 压成 AAC（m4a），体积约为 WAV 的 1/8；编码失败才存 WAV
        if (AacEncoder.encodePcm16Mono(data, SAMPLE_RATE, out)) {
            return@withContext PodcastAudio(duration, 0, "m4a")
        }
        writeWav(data, out)
        PodcastAudio(duration, 0, "wav")
    }

    private fun writeWav(data: ByteArray, out: File) {
        out.parentFile?.mkdirs()
        out.outputStream().use {
            it.write(wavHeader(data.size))
            it.write(data)
        }
    }

    suspend fun test(voice: String, out: File): PodcastAudio =
        synthesize(listOf(voice to "你好，声音测试成功，可以开播了。"), out)

    private fun request(cfg: AiConfig, voice: String, text: String): ByteArray {
        val base = cfg.baseUrl.trim().trimEnd('/').removeSuffix("/v1")
        val conn = URL("$base/v1/tools/tts").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 60_000
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer ${cfg.apiKey.trim()}")
            conn.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("text", text).put("voice_id", voice).put("format", "pcm").put("filter_markdown", true)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val msg = conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty().take(120)
                throw when (code) {
                    401 -> PodcastException("DeepSeek API Key 无效（401）", fatal = true)
                    402 -> PodcastException("DeepSeek 账户余额不足（402）", fatal = true)
                    400 -> PodcastException("DeepSeek 语音：文字无法朗读或没通过内容审核（400）")
                    429 -> PodcastException("DeepSeek 语音：同时请求太多（429）")
                    503 -> PodcastException("DeepSeek 语音服务繁忙（503），稍后再试")
                    504 -> PodcastException("DeepSeek 语音合成超时（504）")
                    else -> PodcastException("DeepSeek 语音请求失败（$code）${if (msg.isNotBlank()) "：$msg" else ""}")
                }
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) throw PodcastException("DeepSeek 语音没有返回声音")
            return bytes
        } finally {
            conn.disconnect()
        }
    }

    /** 标准 44 字节 WAV 头（PCM 16 位单声道） */
    private fun wavHeader(dataSize: Int): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray(Charsets.US_ASCII))
        putInt(36 + dataSize)
        put("WAVE".toByteArray(Charsets.US_ASCII))
        put("fmt ".toByteArray(Charsets.US_ASCII))
        putInt(16) // fmt 块大小
        putShort(1.toShort()) // PCM
        putShort(1.toShort()) // 单声道
        putInt(SAMPLE_RATE)
        putInt(SAMPLE_RATE * 2) // 每秒字节数
        putShort(2.toShort()) // 每个采样的字节数
        putShort(16.toShort()) // 位深
        put("data".toByteArray(Charsets.US_ASCII))
        putInt(dataSize)
    }.array()

    companion object {
        const val VOICE_FEMALE = "stella"
        const val VOICE_MALE = "tide"
        private const val SAMPLE_RATE = 24000
        private const val GAP_MS = 300
    }
}
