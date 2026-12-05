package com.yang.jianyin.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** 可以直接显示给用户的错误 */
class AiException(message: String) : Exception(message)

/** 一次 AI 调用消耗的 tokens（DeepSeek 返回的 usage） */
data class AiUsage(
    val promptTokens: Int,
    val completionTokens: Int,
    /** 输入里命中缓存的部分（更便宜） */
    val cacheHitTokens: Int = 0,
) {
    val totalTokens: Int get() = promptTokens + completionTokens

    operator fun plus(o: AiUsage) = AiUsage(promptTokens + o.promptTokens, completionTokens + o.completionTokens, cacheHitTokens + o.cacheHitTokens)

    /** "1,234 tokens（输入 300 · 输出 934）" */
    fun label(): String = String.format(java.util.Locale.US, "%,d tokens（输入 %,d · 输出 %,d）", totalTokens, promptTokens, completionTokens)

    fun encode(): String = "$promptTokens,$completionTokens,$cacheHitTokens"

    companion object {
        fun decode(s: String?): AiUsage? {
            val p = s?.split(',')?.mapNotNull { it.toIntOrNull() } ?: return null
            return if (p.size >= 2) AiUsage(p[0], p[1], p.getOrElse(2) { 0 }) else null
        }

        fun from(json: JSONObject?): AiUsage? {
            json ?: return null
            if (!json.has("prompt_tokens") && !json.has("completion_tokens")) return null
            return AiUsage(json.optInt("prompt_tokens"), json.optInt("completion_tokens"), json.optInt("prompt_cache_hit_tokens"))
        }
    }
}

/**
 * DeepSeek 接口（OpenAI 兼容格式），只用系统自带的 HttpURLConnection 和 org.json，不引入第三方库。
 * 所有请求都要求 AI 返回 JSON（response_format = json_object），方便程序解析。
 */
class DeepSeekClient(private val settings: AiSettings) {

    /**
     * 发送一次对话，返回 AI 输出的 JSON。
     * 网络错误、服务器错误、返回空内容时自动重试一次。
     */
    suspend fun chatJson(system: String, user: String, maxTokens: Int, temperature: Double? = null): JSONObject =
        chatJsonWithUsage(system, user, maxTokens, temperature).first

    /** 同 [chatJson]，同时返回这次消耗的 tokens（重试时累加；服务器没返回时为 null） */
    suspend fun chatJsonWithUsage(system: String, user: String, maxTokens: Int, temperature: Double? = null): Pair<JSONObject, AiUsage?> = withContext(Dispatchers.IO) {
        val cfg = settings.config.value
        if (!cfg.enabled) throw AiException("AI 文字未开启，请到 设置 → AI 文字 中开启")
        if (cfg.apiKey.isBlank()) throw AiException("请先在 设置 → AI 文字 中填写 API Key")

        var lastError: Exception = AiException("请求失败")
        var usage: AiUsage? = null
        repeat(MAX_ATTEMPTS) {
            try {
                val (content, u) = request(cfg, system, user, maxTokens, temperature)
                if (u != null) usage = usage?.plus(u) ?: u
                val json = parseJson(content)
                if (json != null) return@withContext json to usage
                lastError = AiException("AI 返回的内容无法识别，请重试")
            } catch (e: AiException) {
                throw e // Key 无效、余额不足等，重试也没用
            } catch (e: IOException) {
                lastError = AiException("网络错误：${e.message ?: e.javaClass.simpleName}")
            } catch (e: JSONException) {
                lastError = AiException("AI 返回的数据格式不对，请重试")
            }
        }
        throw lastError
    }

    /** 一个可用模型（GET /models） */
    data class ModelInfo(val id: String, val name: String?, val contextWindow: Int?)

    /** 查询账户可用的模型列表；失败抛出 AiException */
    suspend fun listModels(): List<ModelInfo> = withContext(Dispatchers.IO) {
        val json = getJson("/models")
        val arr = json.optJSONArray("data") ?: throw AiException("模型列表格式不对")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").trim()
            if (id.isEmpty()) return@mapNotNull null
            ModelInfo(
                id = id,
                name = o.optString("name").takeIf { it.isNotBlank() && it != id },
                contextWindow = o.optInt("context_window", 0).takeIf { it > 0 },
            )
        }
    }

    /** 查询余额（GET /user/balance），返回如"可用余额 ¥110.00"；能查到说明 Key 和网络都没问题 */
    suspend fun balance(): String = withContext(Dispatchers.IO) {
        val json = getJson("/user/balance")
        val infos = json.optJSONArray("balance_infos")
        val parts = (0 until (infos?.length() ?: 0)).mapNotNull { i ->
            val o = infos?.optJSONObject(i) ?: return@mapNotNull null
            val symbol = when (o.optString("currency")) {
                "CNY" -> "¥"
                "USD" -> "$"
                else -> o.optString("currency") + " "
            }
            symbol + o.optString("total_balance", "0")
        }
        val available = json.optBoolean("is_available", true)
        buildString {
            append("连接正常，可用余额 ")
            append(parts.ifEmpty { listOf("0") }.joinToString(" / "))
            if (!available) append("（余额不足，无法调用）")
        }
    }

    private fun getJson(path: String): JSONObject {
        val cfg = settings.config.value
        if (cfg.apiKey.isBlank()) throw AiException("请先填写 API Key")
        val conn = URL(cfg.baseUrl.trim().trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Authorization", "Bearer ${cfg.apiKey.trim()}")
            conn.setRequestProperty("Accept", "application/json")
            val code = try {
                conn.responseCode
            } catch (e: IOException) {
                throw AiException("网络错误：${e.message ?: e.javaClass.simpleName}")
            }
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrNull()
                throw when (code) {
                    401 -> AiException("API Key 无效（401）")
                    402 -> AiException("账户余额不足（402）")
                    404 -> AiException("接口地址不支持这个查询（404），请检查接口地址")
                    else -> AiException("请求失败（$code）${msg?.let { "：$it" }.orEmpty()}")
                }
            }
            return runCatching { JSONObject(text) }.getOrElse { throw AiException("返回的数据格式不对") }
        } finally {
            conn.disconnect()
        }
    }

    private fun request(cfg: AiConfig, system: String, user: String, maxTokens: Int, temperature: Double?): Pair<String, AiUsage?> {
        val body = JSONObject().apply {
            put("model", cfg.model)
            put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user)),
            )
            put("response_format", JSONObject().put("type", "json_object"))
            // DeepSeek 默认开启思考；这里按设置显式开关（默认关闭，更快更省）
            put("thinking", JSONObject().put("type", if (cfg.thinking) "enabled" else "disabled"))
            put("max_tokens", if (cfg.thinking) maxTokens * 4 else maxTokens)
            put("stream", false)
            if (temperature != null) put("temperature", temperature) // 越高越有变化（0–2）
        }

        val url = URL(cfg.baseUrl.trim().trimEnd('/') + "/chat/completions")
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = if (cfg.thinking) 240_000 else 120_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Authorization", "Bearer ${cfg.apiKey.trim()}")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()

            if (code !in 200..299) {
                val serverMessage = runCatching {
                    JSONObject(text).getJSONObject("error").getString("message")
                }.getOrNull()
                when (code) {
                    401 -> throw AiException("API Key 无效（401），请检查设置")
                    402 -> throw AiException("DeepSeek 账户余额不足（402）")
                    400, 422 -> throw AiException("请求参数错误（$code）${serverMessage?.let { "：$it" }.orEmpty()}")
                    429 -> throw IOException("请求太频繁（429）")
                    in 500..599 -> throw IOException("服务器繁忙（$code）")
                    else -> throw AiException("请求失败（$code）${serverMessage?.let { "：$it" }.orEmpty()}")
                }
            }

            val root = JSONObject(text)
            val content = root
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .optString("content", "")
            return content to AiUsage.from(root.optJSONObject("usage"))
        } finally {
            conn.disconnect()
        }
    }

    /** 从 AI 输出里取出 JSON 对象；内容为空（DeepSeek JSON 模式偶尔会这样）返回 null */
    private fun parseJson(content: String): JSONObject? {
        val start = content.indexOf('{')
        val end = content.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            JSONObject(content.substring(start, end + 1))
        } catch (e: JSONException) {
            null
        }
    }

    companion object {
        private const val MAX_ATTEMPTS = 2
    }
}
