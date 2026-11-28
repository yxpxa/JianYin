package com.yang.jianyin.ai

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** 功能名称（改名只改这里） */
const val PODCAST_NAME = "AI 播客"

/**
 * 两位主播。A 先开口，B 接话。
 * - 音频生成：用文字描述声音（descA / descB），模型按描述"演"出来
 * - 语音合成 2.0 / 3.0、语音播客：各自的预设音色 id（不同服务的音色不能混用）
 */
enum class PodcastHosts(
    val label: String,
    /** 语音播客的音色 */
    val voiceA: String,
    val voiceB: String,
    /** 语音合成 2.0 的音色 */
    val voiceA2: String,
    val voiceB2: String,
    /** 语音合成 3.0 的音色 */
    val voiceA3: String,
    val voiceB3: String,
    /** 音频生成用：说话人称呼 + 声音描述 */
    val nameA: String,
    val descA: String,
    val nameB: String,
    val descB: String,
    /** 写给 AI 编剧看的角色说明 */
    val roleA: String,
    val roleB: String,
) {
    MIXED(
        label = "一女一男",
        voiceA = "zh_female_mizaitongxue_v2_saturn_bigtts",
        voiceB = "zh_male_dayixiansheng_v2_saturn_bigtts",
        voiceA2 = "zh_female_xiaohe_uranus_bigtts", // 小何 2.0
        voiceB2 = "zh_male_m191_uranus_bigtts", // 云舟 2.0
        voiceA3 = "multi_female_zhixingnv_v3_uranus_bigtts", // 知性女声 3.0
        voiceB3 = "multi_male_ruyayichen_v3_uranus_bigtts", // 儒雅逸辰 3.0
        nameA = "女主播",
        descA = "二十多岁的年轻女性，普通话标准，声音清亮温暖，带点笑意",
        nameB = "男主播",
        descB = "三四十岁的男性，普通话标准，嗓音低沉醇厚，从容稳重",
        roleA = "女主播，声音年轻活泼，负责抛出话题、表达感受",
        roleB = "男主播，声音沉稳，负责补充背景和音乐知识",
    ),
    MALE_DUO(
        label = "两位男声",
        voiceA = "zh_male_liufei_v2_saturn_bigtts",
        voiceB = "zh_male_xiaolei_v2_saturn_bigtts",
        voiceA2 = "zh_male_liufei_uranus_bigtts", // 刘飞 2.0
        voiceB2 = "zh_male_ruyayichen_uranus_bigtts", // 儒雅逸辰 2.0
        voiceA3 = "multi_male_yangguangqingnian_v3_uranus_bigtts", // 阳光青年 3.0
        voiceB3 = "multi_male_shenyeboke_v3_uranus_bigtts", // 深夜播客 3.0
        nameA = "男主播甲",
        descA = "三十岁左右的男性，普通话标准，声音明亮有活力",
        nameB = "男主播乙",
        descB = "四十岁左右的男性，普通话标准，嗓音浑厚沉稳",
        roleA = "男主播，负责抛出话题、表达感受",
        roleB = "男主播，负责补充背景和音乐知识",
    ),
    ;

    fun voiceFor(engine: PodcastEngine, speaker: String): String {
        val a = speaker != "B"
        return when (engine) {
            PodcastEngine.TTS2 -> if (a) voiceA2 else voiceB2
            PodcastEngine.TTS3 -> if (a) voiceA3 else voiceB3
            // DeepSeek 只有一女一男两个音色；两位男声时都用男声
            PodcastEngine.DEEPSEEK -> if (a && this == MIXED) DeepSeekTtsClient.VOICE_FEMALE else DeepSeekTtsClient.VOICE_MALE
            else -> if (a) voiceA else voiceB
        }
    }

    companion object {
        fun fromName(name: String?) = entries.firstOrNull { it.name == name } ?: MIXED
    }
}

/** 用哪个服务把剧本变成声音（火山引擎的每项都要在控制台 → 豆包语音 → 开通管理里单独开通；DeepSeek 语音是保底） */
enum class PodcastEngine(val label: String) {
    AUDIO_GEN("音频生成 1.0"),
    TTS2("语音合成 2.0"),
    TTS3("语音合成 3.0"),
    PODCAST("语音播客"),
    DEEPSEEK("DeepSeek 语音"),
    ;

    /** 火山引擎的服务（需要填火山 Key） */
    val isVolc: Boolean get() = this != DEEPSEEK

    companion object {
        fun fromName(name: String?) = entries.firstOrNull { it.name == name } ?: AUDIO_GEN
    }
}

/** 节目形式 */
enum class PodcastStyle(val label: String) {
    AUTO("按歌曲自动决定"),
    DUO("总是双人对谈"),
    SOLO("总是单人讲述"),
    ;

    companion object {
        fun fromName(name: String?) = entries.firstOrNull { it.name == name } ?: AUTO
    }
}

/** 多久播一次 */
enum class PodcastFrequency(val label: String, val every: Int) {
    EVERY_SONG("每首歌", 1),
    EVERY_3("每 3 首一次", 3),
    EVERY_5("每 5 首一次", 5),
    MANUAL("手动", 0),
    ;

    companion object {
        fun fromName(name: String?) = entries.firstOrNull { it.name == name } ?: EVERY_SONG
    }
}

data class PodcastConfig(
    /** 总开关，默认关闭 */
    val enabled: Boolean = false,
    /** 火山引擎控制台 → API Key 管理 里的 Key */
    val apiKey: String = "",
    val hosts: PodcastHosts = PodcastHosts.MIXED,
    val frequency: PodcastFrequency = PodcastFrequency.EVERY_SONG,
    val style: PodcastStyle = PodcastStyle.AUTO,
    val engine: PodcastEngine = PodcastEngine.AUDIO_GEN,
    /** 节目风格（聊什么、怎么聊） */
    val flavor: PodcastFlavor = PodcastFlavor.RANDOM,
    /** 用户改过的风格名称/提示词 */
    val edits: Map<PodcastFlavor, FlavorEdit> = emptyMap(),
) {
    /** 风格显示名（改过就用改过的） */
    fun nameOf(flavor: PodcastFlavor): String = edits[flavor]?.name?.takeIf { it.isNotBlank() } ?: flavor.label

    /** 风格实际使用的提示词 */
    fun promptOf(flavor: PodcastFlavor): String = edits[flavor]?.prompt?.takeIf { it.isNotBlank() } ?: flavor.defaultPrompt

    fun isEdited(flavor: PodcastFlavor): Boolean = nameOf(flavor) != flavor.label || promptOf(flavor) != flavor.defaultPrompt

    /** 保存某个风格的修改；和默认一样的部分不存，等于恢复默认 */
    fun withEdit(flavor: PodcastFlavor, name: String, prompt: String): PodcastConfig {
        val edit = FlavorEdit(
            name = name.trim().takeIf { it.isNotEmpty() && it != flavor.label },
            prompt = prompt.trim().takeIf { it.isNotEmpty() && it != flavor.defaultPrompt },
        )
        val newEdits = if (edit.name == null && edit.prompt == null) edits - flavor else edits + (flavor to edit)
        return copy(edits = newEdits)
    }

    /** 开着就能用：没填火山 Key 或火山服务不可用时，会用 DeepSeek 语音保底 */
    val ready: Boolean get() = enabled

    val maskedKey: String
        get() = when {
            apiKey.isBlank() -> "未填写"
            apiKey.length <= 8 -> "****"
            else -> apiKey.take(4) + "****" + apiKey.takeLast(4)
        }
}

/** AI 播客设置：Key 加密保存，其余明文 */
class PodcastSettings(context: Context) {

    private val prefs = context.getSharedPreferences("podcast_settings", Context.MODE_PRIVATE)
    private val secrets = SecretStore(context)

    private val _config = MutableStateFlow(load())
    val config: StateFlow<PodcastConfig> = _config.asStateFlow()

    fun update(transform: (PodcastConfig) -> PodcastConfig) {
        val old = _config.value
        val new = transform(old)
        prefs.edit {
            putBoolean(KEY_ENABLED, new.enabled)
            putString(KEY_HOSTS, new.hosts.name)
            putString(KEY_FREQUENCY, new.frequency.name)
            putString(KEY_STYLE, new.style.name)
            putString(KEY_ENGINE, new.engine.name)
            putString(KEY_FLAVOR, new.flavor.name)
            putString(KEY_FLAVOR_EDITS, encodeEdits(new.edits))
            remove(KEY_CUSTOM_PROMPT)
        }
        if (new.apiKey != old.apiKey) secrets.put(KEY_API_KEY, new.apiKey.trim())
        _config.value = new.copy(apiKey = new.apiKey.trim())
    }

    private fun load() = PodcastConfig(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        apiKey = secrets.get(KEY_API_KEY).orEmpty(),
        hosts = PodcastHosts.fromName(prefs.getString(KEY_HOSTS, null)),
        frequency = PodcastFrequency.fromName(prefs.getString(KEY_FREQUENCY, null)),
        style = PodcastStyle.fromName(prefs.getString(KEY_STYLE, null)),
        engine = PodcastEngine.fromName(prefs.getString(KEY_ENGINE, null)),
        flavor = PodcastFlavor.fromName(prefs.getString(KEY_FLAVOR, null)),
        edits = loadEdits(),
    )

    private fun loadEdits(): Map<PodcastFlavor, FlavorEdit> {
        val map = mutableMapOf<PodcastFlavor, FlavorEdit>()
        runCatching {
            val obj = JSONObject(prefs.getString(KEY_FLAVOR_EDITS, null) ?: "{}")
            obj.keys().forEach { key ->
                val flavor = PodcastFlavor.entries.firstOrNull { it.name == key } ?: return@forEach
                val e = obj.optJSONObject(key) ?: return@forEach
                map[flavor] = FlavorEdit(
                    name = e.optString("name").takeIf { it.isNotBlank() },
                    prompt = e.optString("prompt").takeIf { it.isNotBlank() },
                )
            }
        }
        // 0.8.5 的"自定义"提示词迁移过来
        val oldCustom = prefs.getString(KEY_CUSTOM_PROMPT, null)
        if (!oldCustom.isNullOrBlank() && PodcastFlavor.CUSTOM !in map) {
            map[PodcastFlavor.CUSTOM] = FlavorEdit(prompt = oldCustom)
        }
        return map
    }

    private fun encodeEdits(edits: Map<PodcastFlavor, FlavorEdit>): String {
        val obj = JSONObject()
        edits.forEach { (flavor, e) ->
            val item = JSONObject()
            e.name?.let { item.put("name", it) }
            e.prompt?.let { item.put("prompt", it) }
            obj.put(flavor.name, item)
        }
        return obj.toString()
    }

    // ---------------- 不播 AI 播客的歌（优先级最高） ----------------

    private val _mutedTracks = MutableStateFlow(
        prefs.getStringSet(KEY_MUTED, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet(),
    )
    /** 单独设置了"不播 AI 播客"的歌：即使 AI 播客开着，这些歌也不自动插播 */
    val mutedTracks: StateFlow<Set<Long>> = _mutedTracks.asStateFlow()

    fun setMuted(trackId: Long, muted: Boolean) {
        val new = if (muted) _mutedTracks.value + trackId else _mutedTracks.value - trackId
        _mutedTracks.value = new
        prefs.edit { putStringSet(KEY_MUTED, new.map { it.toString() }.toSet()) }
    }

    companion object {
        private const val KEY_ENABLED = "enabled"
        private const val KEY_API_KEY = "volc_api_key"
        private const val KEY_HOSTS = "hosts"
        private const val KEY_FREQUENCY = "frequency"
        private const val KEY_STYLE = "style"
        private const val KEY_ENGINE = "engine"
        private const val KEY_FLAVOR = "flavor"
        private const val KEY_CUSTOM_PROMPT = "custom_prompt" // 0.8.5，已迁移到 flavor_edits
        private const val KEY_FLAVOR_EDITS = "flavor_edits"
        private const val KEY_MUTED = "muted_tracks"
    }
}
