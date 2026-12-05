package com.yang.jianyin.ai

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** AI 识别歌词（阿里云百炼 千问语音识别）的配置，默认关闭 */
data class AsrConfig(
    val enabled: Boolean = false,
    /** 阿里云百炼 API Key（华北2 北京地域），加密保存 */
    val apiKey: String = "",
    /** 累计识别的音频秒数（按这个计费） */
    val usedSeconds: Double = 0.0,
    /** 累计 DeepSeek tokens（查找正确的歌词时判断歌名用） */
    val usedTokens: Long = 0,
) {
    /** 设置页显示："已用 12 分 30 秒 · 约 ¥0.17" */
    val usageLabel: String
        get() {
            if (usedSeconds <= 0 && usedTokens <= 0) return "还没用过"
            val s = usedSeconds.toLong()
            val time = if (s >= 60) "${s / 60} 分 ${s % 60} 秒" else "$s 秒"
            val yuan = String.format(java.util.Locale.US, "%.2f", usedSeconds * QwenAsrClient.YUAN_PER_SECOND)
            return "已识别 $time · 约 ¥$yuan" + if (usedTokens > 0) " · DeepSeek $usedTokens tokens" else ""
        }

    val ready: Boolean get() = enabled && apiKey.isNotBlank()

    val maskedKey: String
        get() = when {
            apiKey.isBlank() -> "未填写"
            apiKey.length <= 8 -> "****"
            else -> apiKey.take(3) + "****" + apiKey.takeLast(4)
        }
}

class AsrSettings(context: Context) {
    private val prefs = context.getSharedPreferences("asr_settings", Context.MODE_PRIVATE)
    private val secrets = SecretStore(context)

    private val _config = MutableStateFlow(
        AsrConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            apiKey = secrets.get(KEY_API_KEY).orEmpty(),
            usedSeconds = prefs.getFloat(KEY_USED_SECONDS, 0f).toDouble(),
            usedTokens = prefs.getLong(KEY_USED_TOKENS, 0L),
        ),
    )

    /** 记一次用量 */
    fun addUsage(seconds: Double, tokens: Int) {
        update { it.copy(usedSeconds = it.usedSeconds + seconds, usedTokens = it.usedTokens + tokens) }
    }

    fun resetUsage() = update { it.copy(usedSeconds = 0.0, usedTokens = 0) }
    val config: StateFlow<AsrConfig> = _config.asStateFlow()

    fun update(transform: (AsrConfig) -> AsrConfig) {
        val old = _config.value
        val new = transform(old)
        prefs.edit {
            putBoolean(KEY_ENABLED, new.enabled)
            putFloat(KEY_USED_SECONDS, new.usedSeconds.toFloat())
            putLong(KEY_USED_TOKENS, new.usedTokens)
        }
        if (new.apiKey != old.apiKey) secrets.put(KEY_API_KEY, new.apiKey)
        _config.value = new
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_API_KEY = "dashscope_api_key"
        const val KEY_USED_SECONDS = "used_seconds"
        const val KEY_USED_TOKENS = "used_tokens"
    }
}
