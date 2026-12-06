package com.yang.jianyin.ai

import com.yang.jianyin.data.AiDao
import com.yang.jianyin.data.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Collections

/** AI 生成的歌单（只包含曲库里真实存在的歌） */
data class AiPlaylistResult(val name: String, val tracks: List<Track>)

/** AI 介绍 */
data class AiIntro(
    val song: String,
    val artist: String,
    val album: String,
    /** 生成这份介绍消耗的 tokens（旧版本生成的没有记录） */
    val usage: AiUsage? = null,
)

/**
 * AI 功能：给当前歌曲打标签、一句话生成歌单（自动歌单）、歌曲/歌手/专辑介绍。
 *
 * 防止 AI 编造的原则：
 * - 选歌只能从用户曲库里选（用 id 表示），返回后再逐个核对 id，不存在的直接丢掉
 * - 介绍只写确定的内容，不确定的细节不写；界面上标注"AI 生成，仅供参考"
 * 发给 AI 的只有歌名、歌手、专辑（和已有标签），不上传任何音乐文件。
 */
class AiService(
    private val client: DeepSeekClient,
    private val dao: AiDao,
    private val appScope: CoroutineScope,
    /** 记录 AI 介绍消耗的 tokens（按歌曲 id） */
    private val usagePrefs: android.content.SharedPreferences? = null,
) {
    private val _tags = MutableStateFlow<Map<Long, List<String>>>(emptyMap())
    /** 歌曲 id → 标签（AI 打的或用户改过的） */
    val tags: StateFlow<Map<Long, List<String>>> = _tags.asStateFlow()

    private val _taggingIds = MutableStateFlow<Set<Long>>(emptySet())
    /** 正在打标签的歌曲（界面显示"AI 打标签中…"） */
    val taggingIds: StateFlow<Set<Long>> = _taggingIds.asStateFlow()

    /** 自动打标签失败过的歌，本次运行不再自动重试（避免没网时反复请求） */
    private val autoTagFailed: MutableSet<Long> = Collections.synchronizedSet(HashSet())

    suspend fun load(): Unit = withContext(Dispatchers.IO) {
        _tags.value = dao.allTags()
    }

    // ======================= 标签（只针对当前歌曲） =======================

    /** 让 AI 给这首歌打标签并保存，返回标签；失败抛出 AiException */
    suspend fun tagTrack(track: Track): List<String> {
        val list = suggestTags(track)
        saveTags(track.id, list)
        return list
    }

    /** 让 AI 判断这首歌的标签（不保存，用于编辑标签弹窗）；失败抛出 AiException */
    suspend fun suggestTags(track: Track): List<String> {
        _taggingIds.value = _taggingIds.value + track.id
        try {
            val info = JSONObject()
                .put("title", track.title)
                .put("artist", track.artist ?: "")
                .put("album", track.album ?: "")
            val json = client.chatJson(
                system = if (track.spoken) SPOKEN_TAG_PROMPT else TAG_PROMPT,
                user = if (track.spoken) "请为这段音频打标签，按 json 格式返回：$info" else "请为这首歌打标签，按 json 格式返回：$info",
                maxTokens = 300,
            )
            val arr = json.optJSONArray("tags") ?: throw AiException("AI 返回格式不对，请重试")
            return (0 until arr.length())
                .map { arr.optString(it).trim() }
                .filter { it.isNotEmpty() && it.length <= 12 }
                .distinct()
                .take(8)
                .ifEmpty { listOf(UNKNOWN_TAG) }
        } finally {
            _taggingIds.value = _taggingIds.value - track.id
        }
    }

    /** 播放一首还没有标签的歌时自动打标签（后台进行，失败不提示） */
    fun autoTag(track: Track) {
        if (track.id in _tags.value || track.id in _taggingIds.value || track.id in autoTagFailed) return
        appScope.launch {
            try {
                tagTrack(track)
            } catch (e: Exception) {
                autoTagFailed += track.id
            }
        }
    }

    /** 保存用户修改后的标签；空列表表示删除这首歌的标签 */
    suspend fun saveTags(trackId: Long, tags: List<String>): Unit = withContext(Dispatchers.IO) {
        val clean = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) {
            dao.deleteTags(trackId)
            _tags.value = _tags.value - trackId
        } else {
            dao.saveTags(mapOf(trackId to clean))
            _tags.value = _tags.value + (trackId to clean)
        }
    }

    // ======================= 自动歌单（一句话生成歌单） =======================

    suspend fun generatePlaylist(request: String, count: Int, library: List<Track>): AiPlaylistResult {
        if (library.isEmpty()) throw AiException("曲库是空的")
        val tagMap = _tags.value
        val lines = library.take(MAX_LIBRARY_SIZE).joinToString("\n") { t ->
            buildString {
                append(t.id).append('|').append(t.title).append('|').append(t.artist ?: "")
                tagMap[t.id]?.takeIf { it != listOf(UNKNOWN_TAG) }?.let { append('|').append(it.joinToString(",")) }
            }
        }
        val user = "用户的需求：$request\n" +
            "需要大约 $count 首。\n\n" +
            "曲库（每行格式：id|歌名|歌手|标签）：\n$lines\n\n" +
            "请按 json 格式返回。"
        val json = client.chatJson(system = PLAYLIST_PROMPT, user = user, maxTokens = 2048)

        val byId = library.associateBy { it.id }
        val ids = json.optJSONArray("ids") ?: throw AiException("AI 返回格式不对，请重试")
        val picked = LinkedHashSet<Long>()
        for (i in 0 until ids.length()) {
            val id = ids.optLong(i, -1L)
            if (id in byId) picked += id // 逐个核对：只保留曲库里真实存在的歌
        }
        if (picked.isEmpty()) throw AiException("曲库里没有找到符合要求的歌，换个说法试试")

        val name = json.optString("name").trim().ifEmpty { request.take(12) }.take(30)
        return AiPlaylistResult(name, picked.mapNotNull { byId[it] })
    }

    // ======================= 介绍 =======================

    /** 歌曲信息改了：删掉旧的介绍缓存，下次按新信息重新生成 */
    suspend fun forgetIntro(trackId: Long): Unit = withContext(Dispatchers.IO) {
        dao.deleteIntro(trackId)
        usagePrefs?.edit()?.remove("intro_$trackId")?.apply()
    }

    private fun introUsage(trackId: Long): AiUsage? = AiUsage.decode(usagePrefs?.getString("intro_$trackId", null))

    /**
     * 歌曲/歌手/专辑介绍。结果缓存在数据库，同一首歌只请求一次（除非点"重新生成"）。
     * 三段全是"暂无可靠资料"的结果不当作缓存（0.5.0 旧提示词的结果会自动重新生成）。
     */
    /** 本地保存过的介绍（不联网；没有或全是"暂无"时返回 null） */
    suspend fun cachedIntro(trackId: Long): AiIntro? = withContext(Dispatchers.IO) {
        dao.getIntro(trackId)?.takeUnless { it.song == NO_INFO && it.artist == NO_INFO && it.album == NO_INFO }
            ?.copy(usage = introUsage(trackId))
    }

    /** 用户自定义的介绍提示词（null = 默认），由 AppContainer 设置 */
    @Volatile
    var introPrompt: () -> String? = { null }

    suspend fun intro(track: Track, refresh: Boolean): AiIntro {
        if (!refresh) {
            withContext(Dispatchers.IO) { dao.getIntro(track.id) }
                ?.takeUnless { it.song == NO_INFO && it.artist == NO_INFO && it.album == NO_INFO }
                ?.let { return it.copy(usage = introUsage(track.id)) }
        }
        val info = JSONObject()
            .put("title", track.title)
            .put("artist", track.artist ?: "未知")
            .put("album", track.album ?: "未知")
        // 规则可以由用户改（播放页第三页"调整提示词"），返回格式固定附加在后面，改坏了也能解析
        // 有声内容（讲解、朗读等）用单独的提示词：按内容 / 作者 / 背景介绍，不当歌曲
        val rules = if (track.spoken) SPOKEN_INTRO_PROMPT else introPrompt()?.takeIf { it.isNotBlank() } ?: DEFAULT_INTRO_PROMPT
        val (json, usage) = client.chatJsonWithUsage(
            system = rules + "\n\n" + INTRO_FORMAT,
            user = if (track.spoken) {
                "请介绍这段音频（从视频里提取，标题是视频标题，作者是视频作者），按 json 格式返回：$info"
            } else {
                "请介绍这首歌，按 json 格式返回：$info"
            },
            maxTokens = 1500,
        )
        val intro = AiIntro(
            song = json.optString("song").trim().ifEmpty { NO_INFO },
            artist = json.optString("artist").trim().ifEmpty { NO_INFO },
            album = json.optString("album").trim().ifEmpty { NO_INFO },
            usage = usage,
        )
        withContext(Dispatchers.IO) {
            dao.saveIntro(track.id, intro)
            usagePrefs?.edit()?.apply {
                if (usage != null) putString("intro_${track.id}", usage.encode()) else remove("intro_${track.id}")
            }?.apply()
        }
        return intro
    }

    companion object {
        const val UNKNOWN_TAG = "未知"
        private const val NO_INFO = "暂无可靠资料"
        private const val MAX_LIBRARY_SIZE = 2000

        /** 标签词表：AI 只能从这里选；编辑标签时也按这几类显示 */
        val TAG_VOCABULARY: List<Pair<String, List<String>>> = listOf(
            "语言" to listOf("华语", "粤语", "闽南语", "英语", "日语", "韩语", "纯音乐", "其他语言"),
            "风格" to listOf(
                "流行", "摇滚", "民谣", "电子", "说唱", "R&B", "爵士", "古典",
                "古风", "影视原声", "儿歌", "轻音乐", "其他风格",
            ),
            "情绪" to listOf("欢快", "伤感", "安静", "激昂", "浪漫", "治愈", "怀旧"),
            "节奏" to listOf("快歌", "中速", "慢歌"),
            "年代" to listOf("80年代以前", "80年代", "90年代", "00年代", "10年代", "20年代"),
            "有声内容" to listOf("讲解", "朗读", "访谈", "演讲", "课程", "相声", "评书", "广播剧"),
            "题材" to listOf("文学", "历史", "哲学", "科普", "财经", "教育", "生活", "其他题材"),
        )

        /** 只给有声内容用的两类 */
        private val SPOKEN_GROUPS = setOf("有声内容", "题材")

        private val TAG_PROMPT = buildString {
            appendLine("你是熟悉华语和欧美流行音乐的资深乐评人。根据歌名、歌手、专辑，为这首歌打标签。")
            appendLine("标签只能从下面的词表里选，每一类最多选 1 个（情绪可选 1-2 个）：")
            for ((group, words) in TAG_VOCABULARY) if (group !in SPOKEN_GROUPS) appendLine("- $group：${words.joinToString("、")}")
            appendLine("判断方法：")
            appendLine("1. 先根据歌名认出是哪首歌，按原曲判断语言、风格、年代。")
            appendLine("2. 如果歌手不是原唱（比如翻唱者，或者像\"吉他的天空\"这样的器乐频道名），多半是翻唱或器乐改编：器乐改编的语言选\"纯音乐\"，风格可选\"轻音乐\"。")
            appendLine("3. 确实无法判断的类别就不打；完全不认识就只返回 [\"未知\"]。")
            append("只输出 json，格式：{\"tags\":[\"华语\",\"流行\",\"伤感\",\"慢歌\",\"90年代\"]}")
        }

        /** 有声内容（讲解、朗读、访谈等）的标签 */
        private val SPOKEN_TAG_PROMPT = buildString {
            appendLine("这不是歌曲，是从短视频里提取的音频（讲解、朗读、访谈、课程等）。根据标题和作者，为它打标签。")
            appendLine("标签只能从下面的词表里选，每一类最多选 1 个：")
            for ((group, words) in TAG_VOCABULARY) if (group in SPOKEN_GROUPS || group == "语言") appendLine("- $group：${words.joinToString("、")}")
            appendLine("确实无法判断的类别就不打；完全看不出就只返回 [\"未知\"]。")
            append("只输出 json，格式：{\"tags\":[\"华语\",\"讲解\",\"文学\"]}")
        }

        private val PLAYLIST_PROMPT = """
            你是音乐电台编辑。根据用户的需求，从用户提供的曲库中挑选歌曲组成歌单。
            规则：
            1. 只能从曲库里选，用曲库中的 id 表示；绝对不要编造曲库里没有的歌
            2. 结合歌名、歌手、标签和你对这些歌的了解，判断是否符合需求（歌手是翻唱者或频道名时，按原曲判断）
            3. 尽量接近要求的数量；符合的歌不够就少选，不要凑数
            4. 排列顺序要自然、有起伏
            5. 给歌单起一个简短的中文名字（不超过 12 个字）
            只输出 json，格式：{"name":"歌单名","ids":[12,34,56]}
        """.trimIndent()

        /** AI 介绍的默认提示词（用户可以改，界面里能恢复成这个） */
        val DEFAULT_INTRO_PROMPT = """
            你是熟悉华语和欧美流行音乐的资深乐评人。根据给出的歌名、歌手、专辑，写三段简短的中文介绍。

            判断方法：
            1. 先根据歌名认出是哪首歌。很多本地音乐文件的"歌手"并不是原唱，而是翻唱者、吉他/钢琴改编者、或者某个频道/上传者的名字。遇到这种情况，按原曲来介绍，并说明当前可能是翻唱或改编版本。
            2. song：介绍原曲——原唱、大致发行年代、风格特点、创作背景或流传情况。
            3. artist：认识给出的歌手就介绍他/她；不认识（多半是翻唱者或频道名）就改为介绍原唱，并以"原唱："开头。
            4. album：认识这张专辑就介绍；专辑名和歌名相同时多半是单曲或翻唱上传，可介绍原曲收录在哪张专辑；都不确定才写"暂无可靠资料"。
            5. 对知名歌曲要把你知道的写出来，不要因为歌手或专辑对不上就整首放弃。只有真正不知道的部分才写"暂无可靠资料"。
            6. 不要编造你不确定的具体细节（精确日期、销量、奖项名称等），宁可写得概括一些。

            每段不超过 150 字。
        """.trimIndent()

        /** 有声内容的介绍提示词：三段分别是内容 / 作者 / 背景（沿用 song / artist / album 三个字段） */
        val SPOKEN_INTRO_PROMPT = """
            这不是歌曲，而是从短视频里提取的音频，多半是讲解、朗读、访谈或课程。标题是视频标题，作者是视频作者（博主）。
            写三段简短的中文介绍：
            1. song（内容）：根据标题判断讲的是什么——涉及的作品、人物、话题，以及它的核心观点或看点。标题里提到书名、文章、人物时，可以介绍这部作品或这个人物的基本情况。
            2. artist（作者）：认识这位作者（知名博主、学者、主播）就简单介绍；不认识就写"暂无可靠资料"，不要猜测身份。
            3. album（背景）：和这个话题相关的背景知识，比如作品的创作背景、历史事件、相关概念，帮助听的人更好理解。
            不要当成歌曲来介绍，不要编造视频里具体说了什么，不确定的细节宁可写得概括一些。每段不超过 150 字。
        """.trimIndent()

        /** 返回格式（固定附加，不让用户改） */
        private const val INTRO_FORMAT = """只输出 json，格式：{"song":"...","artist":"...","album":"..."}"""
    }
}
