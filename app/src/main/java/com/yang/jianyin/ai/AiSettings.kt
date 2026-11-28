package com.yang.jianyin.ai

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** AI 接口配置 */
data class AiConfig(
    /** 总开关，默认关闭：关闭时 App 完全不联网 */
    val enabled: Boolean = false,
    val apiKey: String = "",
    val baseUrl: String = AiSettings.DEFAULT_BASE_URL,
    val model: String = AiSettings.DEFAULT_MODEL,
    /** 深度思考：默认关闭（更快、更省钱；打标签/选歌不需要深度推理） */
    val thinking: Boolean = false,
    /** 播放一首还没有标签的歌时，自动让 AI 打标签 */
    val autoTag: Boolean = true,
) {
    /** 已开启并填好了 Key，可以调用 */
    val ready: Boolean get() = enabled && apiKey.isNotBlank()

    /** 设置页显示用：sk-****abcd */
    val maskedKey: String
        get() = when {
            apiKey.isBlank() -> "未填写"
            apiKey.length <= 8 -> "****"
            else -> apiKey.take(3) + "****" + apiKey.takeLast(4)
        }
}

/** AI 设置的读写。API Key 加密保存，其余明文保存。 */
class AiSettings(context: Context) {

    private val prefs = context.getSharedPreferences("ai_settings", Context.MODE_PRIVATE)
    private val secrets = SecretStore(context)

    private val _config = MutableStateFlow(load())
    val config: StateFlow<AiConfig> = _config.asStateFlow()

    fun update(transform: (AiConfig) -> AiConfig) {
        val old = _config.value
        val new = transform(old)
        prefs.edit {
            putBoolean(KEY_ENABLED, new.enabled)
            putString(KEY_BASE_URL, new.baseUrl)
            putString(KEY_MODEL, new.model)
            putBoolean(KEY_THINKING, new.thinking)
            putBoolean(KEY_AUTO_TAG, new.autoTag)
        }
        if (new.apiKey != old.apiKey) secrets.put(KEY_API_KEY, new.apiKey)
        _config.value = new
    }

    private fun load() = AiConfig(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        apiKey = secrets.get(KEY_API_KEY).orEmpty(),
        baseUrl = prefs.getString(KEY_BASE_URL, null) ?: DEFAULT_BASE_URL,
        model = prefs.getString(KEY_MODEL, null) ?: DEFAULT_MODEL,
        thinking = prefs.getBoolean(KEY_THINKING, false),
        autoTag = prefs.getBoolean(KEY_AUTO_TAG, true),
    )

    companion object {
        const val DEFAULT_BASE_URL = "https://api.deepseek.com"
        const val DEFAULT_MODEL = "deepseek-flash"

        /** 官方当前提供的模型（2026-11）；也可以在设置里手动输入其他模型名 */
        val MODELS = listOf("deepseek-flash", "deepseek-v4-pro")

        private const val KEY_ENABLED = "enabled"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_MODEL = "model"
        private const val KEY_THINKING = "thinking"
        private const val KEY_AUTO_TAG = "auto_tag"
    }
}
