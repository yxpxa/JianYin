package com.yang.jianyin.ai

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** 一句话：用哪个音色、什么语气说什么 */
data class TtsLine(val voice: String, val text: String, val instruction: String)

/**
 * 火山引擎 豆包语音 —— 语音合成 2.0 / 3.0（单向流式 HTTP）。
 * 每次请求只能用一个音色，所以对话是逐句合成、按顺序拼接成一个 mp3。
 *
 * 2.0：POST https://openspeech.bytedance.com/api/v3/tts/unidirectional
 *      请求头 X-Api-Key、X-Api-Resource-Id: seed-tts-2.0
 *      body {user, req_params{text, speaker, audio_params, additions(JSON 字符串，context_texts=语音指令)}}
 *      返回逐行 JSON：{"code":0,"data":"base64"}…，结束 {"code":20000000,"message":"ok"}
 * 3.0：POST https://voice.cn-beijing.volces.com/api/v3/text-to-speech/{voice_id}/streaming
 *      请求头 X-Api-Key、X-Request-Id
 *      body {text, model_id: doubao-seed-tts-3.0, output_format, voice_settings{instructions}, silence_duration}
 *      返回 JSONL：ready / audio{"audio":"base64"} / final；出错时 {"event":"error","error":{code,message}}
 */
class VolcTtsClient {

    suspend fun synthesize(version: Int, apiKey: String, lines: List<TtsLine>, out: File): PodcastAudio =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) throw PodcastException("请先在设置里填写火山引擎 API Key", fatal = true)
            val service = serviceName(version)
            val all = ByteArrayOutputStream()
            try {
                for (line in lines) {
                    val bytes = if (version >= 3) request3(apiKey.trim(), line) else request2(apiKey.trim(), line)
                    if (bytes.isEmpty()) throw PodcastException("$service 没有返回语音")
                    all.write(bytes)
                }
            } catch (e: PodcastException) {
                throw e
            } catch (e: IOException) {
                throw PodcastException("网络错误：${e.message ?: e.javaClass.simpleName}")
            }
            out.parentFile?.mkdirs()
            out.writeBytes(all.toByteArray())
            // 每句后面加了 0.3 秒停顿；按字数粗估时长
            PodcastAudio(lines.sumOf { it.text.length } / 4.5 + lines.size * 0.3, 0)
        }

    suspend fun test(version: Int, apiKey: String, voice: String, out: File): PodcastAudio =
        synthesize(version, apiKey, listOf(TtsLine(voice, "你好，声音测试成功，可以开播了。", "轻松")), out)

    // ---------------- 2.0 ----------------

    private fun request2(apiKey: String, line: TtsLine): ByteArray {
        val additions = JSONObject().put("silence_duration", GAP_MS)
        if (line.instruction.isNotBlank()) {
            additions.put("context_texts", JSONArray().put("用${line.instruction}的语气说"))
        }
        val body = JSONObject()
            .put("user", JSONObject().put("uid", "jianyin"))
            .put(
                "req_params",
                JSONObject()
                    .put("text", line.text)
                    .put("speaker", line.voice)
                    .put("audio_params", JSONObject().put("format", "mp3").put("sample_rate", 24000))
                    .put("additions", additions.toString()),
            )
        val conn = open(URL_V2, apiKey) { it.setRequestProperty("X-Api-Resource-Id", "seed-tts-2.0") }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            if (status !in 200..299) throw httpError(2, status, conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty())
            val audio = ByteArrayOutputStream()
            var finished = false
            conn.inputStream.bufferedReader(Charsets.UTF_8).useLines { seq ->
                for (raw in seq) {
                    val text = raw.trim().removePrefix("data:").trim()
                    if (text.isEmpty() || !text.startsWith("{")) continue
                    val json = runCatching { JSONObject(text) }.getOrNull() ?: continue
                    val code = json.optLong("code", 0L)
                    when (code) {
                        0L -> {
                            val data = json.optString("data")
                            if (data.isNotEmpty() && data != "null") audio.write(Base64.decode(data, Base64.DEFAULT))
                        }
                        SUCCESS -> {
                            finished = true
                        }
                        else -> {
                            throw volcError(serviceName(2), code, json.optString("message"))
                        }
                    }
                    if (finished) break
                }
            }
            return audio.toByteArray()
        } finally {
            conn.disconnect()
        }
    }

    // ---------------- 3.0 ----------------

    private fun request3(apiKey: String, line: TtsLine): ByteArray {
        val settings = JSONObject().put("speed", 1.0).put("volume", 1.0)
        if (line.instruction.isNotBlank()) settings.put("instructions", JSONArray().put(line.instruction))
        val body = JSONObject()
            .put("text", line.text)
            .put("model_id", "doubao-seed-tts-3.0")
            // 不传 language_code：北京区不支持 "zh-CN"，由模型按文本自动识别语言
            .put("output_format", JSONObject().put("format", "mp3").put("sample_rate", 24000))
            .put("voice_settings", settings)
            .put("silence_duration", GAP_MS)
        val url = URL_V3_PREFIX + URLEncoder.encode(line.voice, "UTF-8") + "/streaming"
        val conn = open(url, apiKey) { it.setRequestProperty("X-Request-Id", UUID.randomUUID().toString()) }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            if (status !in 200..299) throw httpError(3, status, conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty())
            val audio = ByteArrayOutputStream()
            conn.inputStream.bufferedReader(Charsets.UTF_8).useLines { seq ->
                for (raw in seq) {
                    val text = raw.trim()
                    if (text.isEmpty() || !text.startsWith("{")) continue
                    val json = runCatching { JSONObject(text) }.getOrNull() ?: continue
                    when (json.optString("event")) {
                        "audio" -> {
                            val data = json.optString("audio")
                            if (data.isNotEmpty()) audio.write(Base64.decode(data, Base64.DEFAULT))
                        }
                        "error" -> {
                            throw errorFromJson(3, json)
                        }
                        "final" -> break
                    }
                }
            }
            return audio.toByteArray()
        } finally {
            conn.disconnect()
        }
    }

    // ---------------- 公共 ----------------

    private fun open(url: String, apiKey: String, extra: (HttpURLConnection) -> Unit): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 10_000
        conn.readTimeout = 30_000
        conn.doOutput = true
        conn.setRequestProperty("X-Api-Key", apiKey)
        conn.setRequestProperty("Content-Type", "application/json")
        extra(conn)
        return conn
    }

    private fun httpError(version: Int, status: Int, body: String): PodcastException {
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (json != null) {
            val fromJson = errorFromJson(version, json)
            if (fromJson.code != 0L) return fromJson
        }
        Regex("""\b(\d{8})\b""").find(body)?.groupValues?.get(1)?.toLongOrNull()?.let {
            return volcError(serviceName(version), it, body.take(120))
        }
        val service = serviceName(version)
        return when (status) {
            401, 403 -> PodcastException("火山引擎拒绝访问（$status）：请检查 API Key，并确认已开通\"$service\"\n原始信息：${body.take(120)}", fatal = true)
            429 -> PodcastException("请求太频繁（429）")
            in 500..599 -> PodcastException("火山引擎服务器繁忙（$status）")
            else -> PodcastException("请求失败（$status）：${body.take(120)}")
        }
    }

    /** 2.0：{"code":..,"message":..}；3.0：{"event":"error","error":{"code":..,"message":..}} */
    private fun errorFromJson(version: Int, json: JSONObject): PodcastException {
        val err = json.optJSONObject("error") ?: json
        val message = err.optString("message")
        val codeText = err.opt("code")?.toString().orEmpty()
        val code = codeText.toLongOrNull()
            ?: Regex("""\d{8}""").find(codeText + " " + message)?.value?.toLongOrNull()
        return if (code != null && code != 0L) {
            volcError(serviceName(version), code, message)
        } else {
            PodcastException("${serviceName(version)} 返回错误：${listOf(codeText, message).filter { it.isNotBlank() }.joinToString(" ")}")
        }
    }

    companion object {
        fun serviceName(version: Int) = if (version >= 3) "语音合成 3.0" else "语音合成 2.0"

        private const val URL_V2 = "https://openspeech.bytedance.com/api/v3/tts/unidirectional"
        private const val URL_V3_PREFIX = "https://voice.cn-beijing.volces.com/api/v3/text-to-speech/"
        private const val SUCCESS = 20000000L
        private const val GAP_MS = 300
    }
}
