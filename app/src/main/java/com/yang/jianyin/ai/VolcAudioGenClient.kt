package com.yang.jianyin.ai

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * 火山引擎 豆包语音 —— 音频生成（seed-audio-1.0）。
 *
 * POST https://openspeech.bytedance.com/api/v3/tts/create（非流式）
 * 请求头只要 X-Api-Key（新版控制台），不需要资源 ID。
 * 用一段自然语言 text_prompt 描述整段音频：每个说话人的年龄、性别、音色、语气，以及引号里的台词，
 * 模型一次生成完整的多人对话（不需要预设音色）。单次最长 120 秒，按生成时长计费。
 * 返回 JSON：audio（base64）、duration、original_duration（计费依据）、url（2 小时有效）。
 */
class VolcAudioGenClient {

    /** 按 prompt 生成 mp3 写入 out；失败抛出 PodcastException */
    suspend fun generate(apiKey: String, prompt: String, out: File): PodcastAudio = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw PodcastException("请先在设置里填写火山引擎 API Key", fatal = true)
        try {
            request(apiKey.trim(), prompt.take(MAX_PROMPT), out)
        } catch (e: PodcastException) {
            throw e
        } catch (e: IOException) {
            throw PodcastException("网络错误：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 测试 Key：生成一句很短的话 */
    suspend fun test(apiKey: String, out: File): PodcastAudio = generate(
        apiKey,
        "安静的录音室，没有背景音乐和音效。一位年轻女主播（普通话标准，声音清亮温暖）轻松地说：“你好，声音测试成功，可以开播了。”",
        out,
    )

    private fun request(apiKey: String, prompt: String, out: File): PodcastAudio {
        val body = JSONObject()
            .put("model", MODEL)
            .put("text_prompt", prompt)
            .put(
                "audio_config",
                JSONObject()
                    .put("format", "mp3")
                    .put("sample_rate", 24000)
                    .put("speech_rate", 0)
                    .put("loudness_rate", 0)
                    .put("pitch_rate", 0),
            )

        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 120_000 // 非流式：整段生成完才返回
            conn.doOutput = true
            conn.setRequestProperty("X-Api-Key", apiKey)
            conn.setRequestProperty("X-Api-Request-Id", UUID.randomUUID().toString())
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            val code = json?.optLong("code", 0L) ?: 0L
            val message = json?.optString("message")?.takeIf { it.isNotBlank() } ?: text.take(120)
            val audio = json?.optString("audio").orEmpty()

            if (status !in 200..299 || (audio.isEmpty() && code != 0L && code != SUCCESS)) {
                val bizCode = code.takeIf { it != 0L && it != SUCCESS }
                    ?: Regex("""\b(\d{8})\b""").find(text)?.groupValues?.get(1)?.toLongOrNull()
                if (bizCode != null) throw volcError(SERVICE, bizCode, message)
                throw when (status) {
                    401, 403 -> PodcastException("火山引擎拒绝访问（$status）：请检查 API Key，并确认已开通\"$SERVICE\"", fatal = true)
                    429 -> PodcastException("请求太频繁（429）")
                    in 500..599 -> PodcastException("火山引擎服务器繁忙（$status）")
                    else -> PodcastException("请求失败（$status）${if (message.isNotBlank()) "：$message" else ""}")
                }
            }
            if (audio.isEmpty()) throw PodcastException("没有返回语音${if (message.isNotBlank()) "：$message" else ""}")

            out.parentFile?.mkdirs()
            out.writeBytes(Base64.decode(audio, Base64.DEFAULT))
            val duration = json?.optDouble("original_duration", 0.0)?.takeIf { it > 0 }
                ?: json?.optDouble("duration", 0.0) ?: 0.0
            return PodcastAudio(duration, 0)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val SERVICE = "音频生成（seed-audio-1.0）"
        private const val ENDPOINT = "https://openspeech.bytedance.com/api/v3/tts/create"
        private const val MODEL = "seed-audio-1.0"
        private const val SUCCESS = 20000000L
        private const val MAX_PROMPT = 3000
    }
}
