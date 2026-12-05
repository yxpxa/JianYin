package com.yang.jianyin.ai

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** 识别出的一个字或词（毫秒） */
data class AsrWord(val beginMs: Long, val endMs: Long, val text: String, val punctuation: String)

/** 识别出的一句 */
data class AsrSentence(val beginMs: Long, val endMs: Long, val text: String, val words: List<AsrWord>)

/** 一次识别的结果和计费用量（百炼按音频秒数计费） */
data class AsrResult<T>(
    val value: T,
    val seconds: Double,
    /** 用的是上次保存的识别结果：这次没有上传，也没有收费 */
    val fromCache: Boolean = false,
) {
    val yuan: Double get() = seconds * QwenAsrClient.YUAN_PER_SECOND
}

/**
 * 阿里云百炼 千问语音识别（华北2 北京）。官方说明支持带伴奏的歌唱识别。
 * - [recognizeShort]：千问3-ASR-Flash 同步识别，音频以 Base64 直接发送（≤5 分钟、≤10 MB），只返回文字。用于核对歌词
 * - [transcribeSong]：千问3-ASR-Flash-Filetrans 异步识别，带逐字时间。音频先上传到百炼的免费临时存储（48 小时后自动删除），
 *   再提交任务、轮询结果。用于生成整首歌词
 * 只用系统自带的 HttpURLConnection 和 org.json。
 */
class QwenAsrClient(private val settings: AsrSettings) {

    private fun key(): String {
        val cfg = settings.config.value
        if (!cfg.enabled) throw AiException("AI 识别歌词未开启，请到 设置 → AI 识别歌词 中开启")
        if (cfg.apiKey.isBlank()) throw AiException("请先在 设置 → AI 识别歌词 中填写阿里云百炼 API Key")
        return cfg.apiKey
    }

    /** 识别一小段音频（WAV），返回文字 */
    suspend fun recognizeShort(wav: ByteArray, context: String? = null): AsrResult<String> = withContext(Dispatchers.IO) {
        val apiKey = key()
        val messages = JSONArray()
        if (!context.isNullOrBlank()) {
            messages.put(JSONObject().put("role", "system").put("content", JSONArray().put(JSONObject().put("text", context))))
        }
        val dataUri = "data:audio/wav;base64," + Base64.encodeToString(wav, Base64.NO_WRAP)
        messages.put(JSONObject().put("role", "user").put("content", JSONArray().put(JSONObject().put("audio", dataUri))))
        val body = JSONObject()
            .put("model", SHORT_MODEL)
            .put("input", JSONObject().put("messages", messages))
            .put("parameters", JSONObject().put("asr_options", JSONObject().put("enable_itn", false)))
        val json = postJson("$BASE/services/aigc/multimodal-generation/generation", apiKey, body, emptyMap(), timeoutMs = 90_000)
        val content = json.optJSONObject("output")?.optJSONArray("choices")?.optJSONObject(0)
            ?.optJSONObject("message")?.optJSONArray("content")
        val sb = StringBuilder()
        for (i in 0 until (content?.length() ?: 0)) sb.append(content!!.optJSONObject(i)?.optString("text").orEmpty())
        AsrResult(sb.toString().trim(), usageSeconds(json, wav))
    }

    /** 计费秒数：优先用服务器返回的 usage.seconds，没有时按 WAV 时长估算 */
    private fun usageSeconds(json: JSONObject?, wav: ByteArray): Double {
        val sec = json?.optJSONObject("usage")?.optDouble("seconds", Double.NaN) ?: Double.NaN
        return if (!sec.isNaN() && sec > 0) sec else (wav.size - 44).coerceAtLeast(0) / 32000.0
    }

    /**
     * 识别整首歌，返回带逐字时间的句子。[onStage] 报告进度文字（在 IO 线程调用）。
     *
     * 每一步都记在 [cache] 里（[key] = 歌曲路径+大小+修改时间），出错后重试从断点继续：
     * 已有结果 → 直接用（不上传、不收费）；已提交任务 → 直接查结果；已上传 → 直接提交；都没有才解码并上传。
     * [loadWav] 只在需要上传时才调用。[reuse] 为 false 时忽略已保存的结果，重新识别（会再收费）。
     */
    suspend fun transcribeSong(
        key: String,
        durationMs: Long,
        cache: AsrCache,
        reuse: Boolean,
        loadWav: suspend () -> ByteArray,
        onStage: (String) -> Unit,
    ): AsrResult<List<AsrSentence>> = withContext(Dispatchers.IO) {
        if (reuse) {
            cache.result(key)?.let { json ->
                onStage("使用上次的识别结果…")
                runCatching { parseSentences(JSONObject(json)) }.getOrNull()?.let { return@withContext AsrResult(it, 0.0, fromCache = true) }
                cache.deleteResult(key)
            }
        } else {
            cache.deleteResult(key)
        }
        val apiKey = key()

        // 1. 之前提交过的任务还在：直接查结果
        var taskId = cache.task(key)
        var lastQuery: JSONObject? = null
        var resultUrl: String? = null
        if (taskId != null) {
            onStage("查询上次提交的识别任务…")
            val q = runCatching { getJson("$BASE/tasks/$taskId", apiKey) }.getOrNull()
            val status = q?.optJSONObject("output")?.optString("task_status")
            when (status) {
                "SUCCEEDED" -> {
                    lastQuery = q
                    resultUrl = resultUrlOf(q!!.optJSONObject("output")!!)
                }
                "PENDING", "RUNNING" -> Unit // 继续轮询
                else -> {
                    cache.clearTask(key)
                    taskId = null
                }
            }
        }

        // 2. 没有任务：提交（已上传过就不再上传）
        if (taskId == null) {
            var ossUrl = cache.oss(key)
            if (ossUrl == null) {
                onStage("解码整首歌…")
                val wav = loadWav()
                onStage("上传音频（${wav.size / 1024 / 1024 + 1} MB）…")
                ossUrl = upload(apiKey, wav, "song-${UUID.randomUUID()}.wav")
                cache.saveOss(key, ossUrl)
            } else {
                onStage("音频上次已上传，直接提交…")
            }
            onStage("提交识别任务…")
            val body = JSONObject()
                .put("model", SONG_MODEL)
                .put("input", JSONObject().put("file_url", ossUrl))
                .put(
                    "parameters",
                    JSONObject()
                        .put("channel_id", JSONArray().put(0))
                        .put("enable_itn", false)
                        .put("enable_words", true),
                )
            val submit = postJson(
                "$BASE/services/audio/asr/transcription", apiKey, body,
                mapOf("X-DashScope-Async" to "enable", "X-DashScope-OssResourceResolve" to "enable"),
                timeoutMs = 30_000,
            )
            taskId = submit.optJSONObject("output")?.optString("task_id").orEmpty()
            if (taskId.isEmpty()) throw AiException("提交识别任务失败：${submit.optString("message", "没有返回任务号")}")
            cache.saveTask(key, taskId)
        }

        // 3. 轮询结果（一般几十秒，最多等 6 分钟）
        val started = System.currentTimeMillis()
        while (resultUrl == null) {
            delay(2500)
            val elapsed = (System.currentTimeMillis() - started) / 1000
            if (elapsed > 360) throw AiException("识别超时，任务还在进行，稍后点\"重试\"会直接取结果，不会重复上传")
            onStage("AI 正在听歌识别…（${elapsed} 秒）")
            val q = getJson("$BASE/tasks/$taskId", apiKey)
            lastQuery = q
            val out = q.optJSONObject("output") ?: continue
            when (out.optString("task_status")) {
                "SUCCEEDED" -> resultUrl = resultUrlOf(out)
                "FAILED", "UNKNOWN", "CANCELED" -> {
                    cache.clearTask(key)
                    val sub = out.optJSONArray("results")?.optJSONObject(0)
                    val msg = out.optString("message").ifBlank { sub?.optString("message").orEmpty() }
                    throw AiException("识别失败：${msg.ifBlank { out.optString("code", "未知原因") }}")
                }
            }
        }

        // 4. 下载结果（结果地址可能是 http，Android 默认禁止明文请求，统一换成 https）
        onStage("下载识别结果…")
        val text = httpGetText(https(resultUrl!!), null)
        val sentences = runCatching { parseSentences(JSONObject(text)) }
            .getOrElse { throw AiException("识别结果格式不对：${it.message}") }
        cache.saveResult(key, text)
        val sec = lastQuery?.optJSONObject("usage")?.optDouble("seconds", Double.NaN) ?: Double.NaN
        AsrResult(sentences, if (!sec.isNaN() && sec > 0) sec else durationMs / 1000.0)
    }

    private fun resultUrlOf(out: JSONObject): String =
        out.optJSONObject("result")?.optString("transcription_url")?.takeIf { it.isNotBlank() }
            ?: out.optJSONArray("results")?.optJSONObject(0)?.optString("transcription_url")?.takeIf { it.isNotBlank() }
            ?: throw AiException("识别完成，但没有返回结果地址")

    /** http:// → https://（阿里云 OSS 都支持 https） */
    private fun https(url: String): String = if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url

    private fun parseSentences(result: JSONObject): List<AsrSentence> {
        val transcripts = result.optJSONArray("transcripts") ?: throw AiException("识别结果里没有 transcripts")
        val sentences = ArrayList<AsrSentence>()
        for (t in 0 until transcripts.length()) {
            val arr = transcripts.optJSONObject(t)?.optJSONArray("sentences") ?: continue
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val words = ArrayList<AsrWord>()
                val wa = s.optJSONArray("words")
                for (j in 0 until (wa?.length() ?: 0)) {
                    val w = wa!!.optJSONObject(j) ?: continue
                    words += AsrWord(w.optLong("begin_time"), w.optLong("end_time"), w.optString("text"), w.optString("punctuation"))
                }
                sentences += AsrSentence(s.optLong("begin_time"), s.optLong("end_time"), s.optString("text"), words)
            }
        }
        return sentences.sortedBy { it.beginMs }
    }

    /** 上传到百炼临时存储，返回 oss:// 地址（只能给同一个模型用，48 小时后自动删除） */
    private fun upload(apiKey: String, data: ByteArray, fileName: String): String {
        val policy = getJson("$BASE/uploads?action=getPolicy&model=" + URLEncoder.encode(SONG_MODEL, "UTF-8"), apiKey)
            .optJSONObject("data") ?: throw AiException("获取上传凭证失败")
        val key = policy.optString("upload_dir") + "/" + fileName
        val boundary = "----JianYin" + UUID.randomUUID().toString().replace("-", "")
        val conn = (URL(https(policy.optString("upload_host"))).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 120_000
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        try {
            conn.outputStream.buffered().use { out ->
                fun field(name: String, value: String) {
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
                }
                field("OSSAccessKeyId", policy.optString("oss_access_key_id"))
                field("Signature", policy.optString("signature"))
                field("policy", policy.optString("policy"))
                field("x-oss-object-acl", policy.optString("x_oss_object_acl"))
                field("x-oss-forbid-overwrite", policy.optString("x_oss_forbid_overwrite"))
                field("key", key)
                field("success_action_status", "200")
                out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray())
                out.write(data)
                out.write("\r\n--$boundary--\r\n".toByteArray())
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw AiException("上传音频失败（HTTP $code）${err.take(120)}")
            }
        } catch (e: IOException) {
            throw AiException("上传音频失败：${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn.disconnect()
        }
        return "oss://$key"
    }

    private fun postJson(url: String, apiKey: String, body: JSONObject, headers: Map<String, String>, timeoutMs: Int): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = timeoutMs
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            readResponse(conn)
        } catch (e: IOException) {
            throw AiException("网络错误：${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn.disconnect()
        }
    }

    private fun getJson(url: String, apiKey: String): JSONObject = JSONObject(httpGetText(url, apiKey))

    private fun httpGetText(url: String, apiKey: String?): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            if (apiKey != null) setRequestProperty("Authorization", "Bearer $apiKey")
        }
        return try {
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw AiException(errorMessage(code, text))
            text
        } catch (e: IOException) {
            throw AiException("网络错误：${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn.disconnect()
        }
    }

    private fun readResponse(conn: HttpURLConnection): JSONObject {
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw AiException(errorMessage(code, text))
        return runCatching { JSONObject(text) }.getOrElse { throw AiException("返回的数据格式不对") }
    }

    /** 把百炼的错误码翻译成看得懂的话 */
    private fun errorMessage(code: Int, body: String): String {
        val json = runCatching { JSONObject(body) }.getOrNull()
        val apiCode = json?.optString("code").orEmpty()
        val msg = json?.optString("message").orEmpty()
        return when {
            code == 401 || apiCode == "InvalidApiKey" -> "阿里云百炼 API Key 不对（要用华北2 北京地域的 Key）"
            apiCode.contains("Arrearage", true) -> "阿里云账户欠费，请充值后再试"
            code == 403 || apiCode.contains("AccessDenied", true) -> "没有权限：请在百炼控制台开通千问语音识别模型（$msg）"
            code == 429 -> "请求太频繁，请稍后再试"
            apiCode.isNotEmpty() -> "识别出错：$apiCode $msg".trim()
            else -> "识别出错（HTTP $code）"
        }
    }

    companion object {
        private const val BASE = "https://dashscope.aliyuncs.com/api/v1"
        const val SHORT_MODEL = "qwen3-asr-flash"
        const val SONG_MODEL = "qwen3-asr-flash-filetrans"

        /** 原价：千问3-ASR-Flash 每秒 0.00022 元（华北2），Filetrans 按同价估算 */
        const val YUAN_PER_SECOND = 0.00022
    }
}
