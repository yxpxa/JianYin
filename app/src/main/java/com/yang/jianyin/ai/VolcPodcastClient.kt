package com.yang.jianyin.ai

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * 可以直接显示给用户的错误。
 * fatal = 重试也没用（Key 无效、没开通服务），遇到时直接关闭 AI 播客。
 */
class PodcastException(message: String, val fatal: Boolean = false, val code: Long = 0L) : Exception(message)

/** 一段生成好的播客音频 */
data class PodcastAudio(
    val durationSec: Double,
    val tokens: Int,
    /** 文件格式（扩展名）：火山引擎 mp3；DeepSeek 语音压成 m4a，失败时 wav */
    val ext: String = "mp3",
)

/**
 * 火山引擎 豆包语音 —— 语音播客接口（action = 3：按给定的对话逐句合成）。
 *
 * POST https://openspeech.bytedance.com/api/v3/podcast/sse
 * 请求头：x-api-key（控制台 API Key）、x-api-resource-id = volc.service_type.10050
 * 返回：SSE 事件流，每个事件一行 "event: 编号" + 一行 "data: {json}"：
 * - 360 一句开始，361 一段 base64 音频（按顺序拼接），362 一句结束（含 end_time 秒）
 * - 363 播客结束，154 用量，152 会话结束（code=20000000 才算成功），153 失败，151 取消
 * 以冒号开头的行是保活注释（约 15 秒一次），跳过。
 *
 * 只用系统自带的 HttpURLConnection，不引入第三方库。
 */
class VolcPodcastClient {

    /**
     * 合成对话音频（mp3）写入 out。lines：每句 (音色 id, 文字)，每句最多 300 字。
     * 失败抛出 PodcastException。
     */
    suspend fun synthesize(apiKey: String, lines: List<Pair<String, String>>, out: File): PodcastAudio =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) throw PodcastException("请先在设置里填写火山引擎 API Key", fatal = true)
            try {
                request(apiKey.trim(), lines, out)
            } catch (e: PodcastException) {
                throw e
            } catch (e: IOException) {
                throw PodcastException("网络错误：${e.message ?: e.javaClass.simpleName}")
            }
        }

    /** 测试 Key：合成两句很短的话 */
    suspend fun test(apiKey: String, hosts: PodcastHosts, out: File): PodcastAudio = synthesize(
        apiKey,
        listOf(hosts.voiceA to "你好，我们来测试一下。", hosts.voiceB to "声音没问题，可以开播了。"),
        out,
    )

    private fun request(apiKey: String, lines: List<Pair<String, String>>, out: File): PodcastAudio {
        val body = JSONObject()
            .put("action", 3)
            .put("use_head_music", false)
            .put("use_tail_music", false)
            .put(
                "audio_config",
                JSONObject().put("format", "mp3").put("sample_rate", 24000).put("speech_rate", 0),
            )
            .put(
                "nlp_texts",
                JSONArray().apply {
                    lines.forEach { (speaker, text) -> put(JSONObject().put("speaker", speaker).put("text", text.take(MAX_LINE))) }
                },
            )

        val started = System.currentTimeMillis()
        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 25_000 // 服务器空闲时约 15 秒发一次保活
            conn.doOutput = true
            conn.setRequestProperty("x-api-key", apiKey)
            conn.setRequestProperty("x-api-resource-id", RESOURCE_ID)
            conn.setRequestProperty("x-api-request-id", UUID.randomUUID().toString())
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "text/event-stream")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code !in 200..299) {
                val text = conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                val json = runCatching { JSONObject(text) }.getOrNull()
                val bizCode = json?.optLong("code", 0L)?.takeIf { it != 0L }
                    ?: Regex("""\b(\d{8})\b""").find(text)?.groupValues?.get(1)?.toLongOrNull()
                    ?: 0L
                val msg = json?.optString("message")?.takeIf { it.isNotBlank() } ?: text.take(120)
                if (bizCode != 0L) throw volcError("语音播客", bizCode, msg)
                throw when (code) {
                    401, 403 -> PodcastException("火山引擎拒绝访问（$code）：请检查 API Key，并确认已开通\"语音播客\"", fatal = true)
                    429 -> PodcastException("请求太频繁（429）")
                    in 500..599 -> PodcastException("火山引擎服务器繁忙（$code）")
                    else -> PodcastException("请求失败（$code）${if (msg.isNotBlank()) "：$msg" else ""}")
                }
            }

            val audio = java.io.ByteArrayOutputStream()
            var failure: PodcastException? = null
            var finished = false
            var ended = false
            var tokens = 0
            var duration = 0.0

            fun dispatch(event: String?, data: String) {
                if (data.isBlank()) return
                val json = runCatching { JSONObject(data) }.getOrNull() ?: return
                val c = json.optLong("code", 0L)
                val ok = c == 0L || c == SUCCESS
                val message = json.optString("message")
                when (event) {
                    "361" -> {
                        val chunk = json.optString("data")
                        if (ok && chunk.isNotEmpty()) audio.write(Base64.decode(chunk, Base64.DEFAULT))
                    }
                    "362" -> {
                        val end = json.optJSONObject("payload")?.optDouble("end_time", 0.0) ?: 0.0
                        if (end > duration) duration = end
                    }
                    "363" -> {
                        ended = true
                    }
                    "154" -> {
                        val total = json.optJSONObject("usage")?.optInt("total_tokens", 0) ?: 0
                        if (total > tokens) tokens = total
                    }
                    "152" -> {
                        if (ok) finished = true else failure = volcError("语音播客", c, message)
                    }
                    "151", "153" -> {
                        failure = volcError("语音播客", c, message)
                    }
                    else -> {
                        if (!ok) failure = volcError("语音播客", c, message)
                    }
                }
            }

            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                var event: String? = null
                val data = StringBuilder()
                while (true) {
                    if (System.currentTimeMillis() - started > TOTAL_TIMEOUT_MS) throw PodcastException("生成超时")
                    val line = reader.readLine() ?: break
                    when {
                        line.isEmpty() -> {
                            dispatch(event, data.toString())
                            event = null
                            data.setLength(0)
                        }
                        line.startsWith(":") -> Unit // 保活
                        line.startsWith("event:") -> event = line.substring(6).trim()
                        line.startsWith("data:") -> {
                            if (data.isNotEmpty()) data.append('\n')
                            data.append(line.substring(5).trimStart())
                        }
                    }
                    if (failure != null) break
                }
                if (failure == null && data.isNotEmpty()) dispatch(event, data.toString())
            }

            failure?.let { throw it }
            if (audio.size() == 0) throw PodcastException("没有返回语音")
            if (!finished && !ended) throw PodcastException("连接中断，语音不完整")

            out.parentFile?.mkdirs()
            out.writeBytes(audio.toByteArray())
            return PodcastAudio(duration, tokens)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val ENDPOINT = "https://openspeech.bytedance.com/api/v3/podcast/sse"
        private const val RESOURCE_ID = "volc.service_type.10050"
        private const val SUCCESS = 20000000L
        const val CODE_NOT_GRANTED = 45000030L
        const val CODE_INVALID_PARAM = 40000010L
        private const val MAX_LINE = 280 // 接口限制每句 300 字
        private const val TOTAL_TIMEOUT_MS = 90_000L
    }
}

/**
 * 豆包语音的业务错误码 → 中文说明。
 * fatal：重试也没用（Key 不对、服务没开通），直接关闭 AI 播客。
 */
fun volcError(service: String, code: Long, message: String?): PodcastException {
    val raw = message?.takeIf { it.isNotBlank() }?.let { "\n原始信息：$it" }.orEmpty()
    if (message?.contains("speaker permission", ignoreCase = true) == true || message?.contains("mismatch", ignoreCase = true) == true) {
        return PodcastException("音色和服务版本不匹配（$code）：这个主播音色不能用于\"$service\"$raw", code = code)
    }
    return when (code) {
        45000010L -> PodcastException("API Key 不对（45000010）：请复制火山引擎控制台\"API Key 管理\"里的完整 Key$raw", fatal = true, code = code)
        VolcPodcastClient.CODE_NOT_GRANTED -> PodcastException(
            "Key 是对的，但这个账号还没开通\"$service\"（45000030）。请到火山引擎控制台 → 豆包语音 → 开通管理，开通\"$service\"（几分钟后生效）；或者在 设置 → AI 播客 → 语音服务 里换成已开通的那一项$raw",
            fatal = true,
            code = code,
        )
        45000000L -> PodcastException("同时请求太多，超出并发限制（45000000），稍后再试", code = code)
        VolcPodcastClient.CODE_INVALID_PARAM -> PodcastException("请求参数不对（40000010）$raw", code = code)
        40000022L, 50302102L -> PodcastException("剧本内容没通过火山引擎审核（$code），这首歌跳过", code = code)
        40402003L -> PodcastException("剧本太长（40402003）", code = code)
        55000000L -> PodcastException("火山引擎服务端错误（55000000），可能是音色和服务版本不匹配$raw", code = code)
        else -> PodcastException("火山引擎返回错误（$code）$raw", code = code)
    }
}
