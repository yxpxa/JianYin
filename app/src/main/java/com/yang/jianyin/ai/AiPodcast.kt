package com.yang.jianyin.ai

import android.content.Context
import com.yang.jianyin.data.Track
import com.yang.jianyin.lyrics.LyricsMatcher
import com.yang.jianyin.util.AacEncoder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** 播客里的一句话：speaker = "A" 或 "B"；tone = 语气（如"带着笑意"），音频生成时用 */
data class PodcastLine(val speaker: String, val text: String, val tone: String = "")

/** 准备结果 */
sealed interface PodcastPrep {
    data class Ready(val file: File) : PodcastPrep
    /** AI 判断这首歌不适合插播（纯音乐、信息太少等） */
    data object NotNeeded : PodcastPrep
    /** 失败（原因在 AiPodcast.lastError） */
    data object Failed : PodcastPrep
}

/** 播放页显示用 */
sealed interface PodcastStatus {
    data object Idle : PodcastStatus
    /** 正在生成（自动播放会在限定时间内等待） */
    data class Preparing(val trackId: Long) : PodcastStatus
    data class Playing(val trackId: Long) : PodcastStatus
}

/**
 * AI 播客：在歌曲前奏时，由两位"主播"聊 30–60 秒这首歌（创作背景、风格渊源、歌词意象）。
 *
 * 流程：
 * 1. DeepSeek 写双人对谈剧本（只发送歌名、歌手、专辑）
 * 2. 火山引擎把剧本变成对话语音（mp3）：音频生成 seed-audio-1.0（默认，用文字描述声音和语气）或语音播客（预设音色）
 * 3. 结果按歌曲缓存到 filesDir/ai_podcast/（不分语音服务），同一首歌只生成一次
 *
 * 播放和"网络慢就跳过"的逻辑在 playback/PodcastHost（播放服务里）。
 * 连续 2 次没能按时拿到语音，自动关闭 AI 播客并提示；Key 无效时立即关闭。
 */
class AiPodcast(
    context: Context,
    val settings: PodcastSettings,
    private val aiSettings: AiSettings,
    private val deepSeek: DeepSeekClient,
    private val volc: VolcPodcastClient,
    private val audioGen: VolcAudioGenClient,
    private val tts: VolcTtsClient,
    private val deepSeekTts: DeepSeekTtsClient,
    private val scope: CoroutineScope,
) {
    private val dir = File(context.filesDir, "ai_podcast")
    private val stats = context.getSharedPreferences("podcast_stats", Context.MODE_PRIVATE)

    private val _status = MutableStateFlow<PodcastStatus>(PodcastStatus.Idle)
    val status: StateFlow<PodcastStatus> = _status.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** 要提示给用户的消息（自动关闭、生成失败等） */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _commands = MutableSharedFlow<Command>(extraBufferCapacity = 4)
    /** 界面发给播放服务的指令 */
    val commands: SharedFlow<Command> = _commands.asSharedFlow()

    sealed interface Command {
        /** 现在就给这首歌播一段（手动） */
        data class PlayNow(val trackId: Long) : Command
        data object Skip : Command
    }

    /** 正在生成的（同一首歌不重复请求）；只在主线程访问 */
    private val inflight = HashMap<String, Deferred<PodcastPrep>>()

    /** 连续生成失败的次数 */
    private var misses = 0

    /** 最近一次失败原因（手动播放失败时提示） */
    var lastError: String? = null
        private set

    /** 这首歌设置了"不播 AI 播客"（优先级最高，只影响自动插播） */
    fun isMuted(trackId: Long): Boolean = trackId in settings.mutedTracks.value

    fun setMuted(trackId: Long, muted: Boolean) {
        settings.setMuted(trackId, muted)
        if (muted) {
            val st = _status.value
            val playingThis = (st is PodcastStatus.Playing && st.trackId == trackId) || (st is PodcastStatus.Preparing && st.trackId == trackId)
            if (playingThis) skip()
        }
    }

    /** DeepSeek 和火山引擎都配置好了 */
    val canRun: Boolean get() = settings.config.value.ready && aiSettings.config.value.ready

    /** 本次运行已经提示过"改用 DeepSeek 语音" */
    private var fallbackNoticed = false

    fun setStatus(status: PodcastStatus) {
        _status.value = status
    }

    fun playNow(trackId: Long) {
        _commands.tryEmit(Command.PlayNow(trackId))
    }

    fun skip() {
        _commands.tryEmit(Command.Skip)
    }

    fun message(text: String) {
        _messages.tryEmit(text)
    }

    // ---------------- 生成与缓存 ----------------

    fun cachedFile(track: Track): File? = existingAudio(keyOf(track))

    /**
     * 准备这首歌的播客音频：有缓存直接返回；否则在后台生成（不随调用方取消，生成完会缓存，下次直接用）。
     * force = 手动点"讲讲这首歌"：即使 AI 之前判断"不需要讲"，也至少讲几句。
     * 失败时结果为 Failed，原因在 lastError。必须在主线程调用。
     */
    fun prepareAsync(track: Track, force: Boolean = false): Deferred<PodcastPrep> {
        val key = keyOf(track)
        existingAudio(key)?.let { return CompletableDeferred(PodcastPrep.Ready(it)) }
        if (!force && noneFile(key).isFile) return CompletableDeferred(PodcastPrep.NotNeeded)
        inflight[key]?.let { if (it.isActive) return it }
        val job = scope.async(start = CoroutineStart.LAZY) {
            try {
                generate(track, key, allowNone = !force)
            } catch (e: Exception) {
                onError(e)
                PodcastPrep.Failed
            } finally {
                inflight.remove(key)
            }
        }
        inflight[key] = job
        job.start()
        return job
    }

    private suspend fun generate(track: Track, key: String, allowNone: Boolean): PodcastPrep {
        val cfg = settings.config.value
        val script = writeScript(track, cfg, allowNone)
        if (script.format == FORMAT_NONE) {
            // AI 判断这首歌不适合插播：记下来，以后自动播放不再问（手动点仍可生成）
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                noneFile(key).writeText(script.reason)
                scriptFile(key).writeText(
                    JSONObject().put("title", track.title).put("artist", track.artist ?: "")
                        .put("format", FORMAT_NONE).put("reason", script.reason).toString(),
                )
            }
            lastError = null
            return PodcastPrep.NotNeeded
        }

        var lines = script.lines
        val part = File(dir, "$key.part")

        // 把剧本变成声音；火山引擎的服务不可用（没开通、Key 不对、没填 Key）时，用 DeepSeek 语音保底
        suspend fun speak(engine: PodcastEngine): PodcastAudio = when (engine) {
            // 音频生成：把剧本写成一段"导演说明"，模型按描述演出来
            PodcastEngine.AUDIO_GEN -> audioGen.generate(cfg.apiKey, audioPrompt(lines, cfg.hosts), part)
            // 语音合成 2.0 / 3.0：逐句用预设音色合成，语气作为指令，按顺序拼成一个文件
            PodcastEngine.TTS2, PodcastEngine.TTS3 -> tts.synthesize(
                version = if (engine == PodcastEngine.TTS3) 3 else 2,
                apiKey = cfg.apiKey,
                lines = lines.map { TtsLine(cfg.hosts.voiceFor(engine, it.speaker), it.text, it.tone) },
                out = part,
            )
            // 语音播客：逐句指定预设音色
            PodcastEngine.PODCAST -> {
                fun speech(list: List<PodcastLine>) =
                    list.map { cfg.hosts.voiceFor(PodcastEngine.PODCAST, it.speaker) to it.text }
                try {
                    volc.synthesize(cfg.apiKey, speech(lines), part)
                } catch (e: PodcastException) {
                    // 单人讲述：如果接口坚持要两位主播，就让另一位说一句简短的结束语再试一次
                    if (script.format != FORMAT_SOLO || e.code != VolcPodcastClient.CODE_INVALID_PARAM) throw e
                    val other = if (lines.first().speaker == "A") "B" else "A"
                    lines = lines + PodcastLine(other, "嗯，我们一起听。")
                    volc.synthesize(cfg.apiKey, speech(lines), part)
                }
            }
            // DeepSeek 语音：逐句合成（不支持语气）
            PodcastEngine.DEEPSEEK -> deepSeekTts.synthesize(
                lines.map { cfg.hosts.voiceFor(PodcastEngine.DEEPSEEK, it.speaker) to it.text },
                part,
            )
        }

        var usedEngine = cfg.engine
        val audio = try {
            speak(cfg.engine)
        } catch (e: PodcastException) {
            if (!cfg.engine.isVolc || !e.fatal) throw e
            usedEngine = PodcastEngine.DEEPSEEK
            if (!fallbackNoticed) {
                fallbackNoticed = true
                message("${cfg.engine.label} 不可用（${e.message?.take(40)}），已改用 DeepSeek 语音")
            }
            speak(PodcastEngine.DEEPSEEK)
        }
        val target = audioTarget(key, audio.ext)
        withContext(Dispatchers.IO) {
            audioFiles(key).forEach { it.delete() } // 同一首歌只留一份
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            noneFile(key).delete()
            val arr = JSONArray()
            lines.forEach { arr.put(JSONObject().put("speaker", it.speaker).put("tone", it.tone).put("text", it.text)) }
            scriptFile(key).writeText(
                JSONObject().put("title", track.title).put("artist", track.artist ?: "")
                    .put("format", script.format).put("reason", script.reason).put("engine", usedEngine.name)
                    .put("flavor", script.flavor)
                    .put("duration", audio.durationSec).put("lines", arr).toString(),
            )
            stats.edit()
                .putInt(KEY_EPISODES, stats.getInt(KEY_EPISODES, 0) + 1)
                .putLong(KEY_TOKENS, stats.getLong(KEY_TOKENS, 0L) + audio.tokens)
                .apply()
        }
        lastError = null
        misses = 0
        return PodcastPrep.Ready(target)
    }

    /**
     * 音频生成的提示词：先交代环境（只要人声，不要背景音乐和音效，免得和歌曲前奏打架），
     * 再按顺序写每句话——谁（第一次出现时带声音描述）、什么语气、引号里的台词。
     */
    private fun audioPrompt(lines: List<PodcastLine>, hosts: PodcastHosts): String {
        val chars = lines.sumOf { it.text.length }
        val seconds = (chars / 4.5).toInt().coerceIn(10, 90)
        val introduced = HashSet<String>()
        return buildString {
            append("音乐电台节目里的一段人声：安静的录音室，只有人声，没有背景音乐、没有音效、没有片头片尾。")
            append("像真人电台主持人自然聊天，语速从容，总时长约 ").append(seconds).append(" 秒。")
            for (line in lines) {
                val (name, desc) = if (line.speaker == "B") hosts.nameB to hosts.descB else hosts.nameA to hosts.descA
                append(name)
                if (introduced.add(line.speaker)) append("（").append(desc).append("）")
                val tone = line.tone.trim().trimEnd('地', '的').ifEmpty { "自然" }
                append(tone).append("地说：“").append(line.text.replace('“', '「').replace('”', '」')).append("” ")
            }
        }.trim()
    }

    private class Script(val format: String, val reason: String, val lines: List<PodcastLine>, val flavor: String)

    /** 本次用哪种风格："每首随机"时从内置风格里挑，尽量不和上一首相同 */
    private var lastFlavor: PodcastFlavor? = null

    private fun pickFlavor(cfg: PodcastConfig): PodcastFlavor {
        if (cfg.flavor != PodcastFlavor.RANDOM) return cfg.flavor
        val pool = PodcastFlavor.BUILT_IN.filter { it != lastFlavor }
        return pool.random().also { lastFlavor = it }
    }

    /** 第一步：DeepSeek 判断形式（双人 / 单人 / 不讲）并写剧本 */
    private suspend fun writeScript(track: Track, cfg: PodcastConfig, allowNone: Boolean): Script {
        val info = JSONObject()
            .put("title", track.title)
            .put("artist", track.artist ?: "未知")
            .put("album", track.album ?: "未知")
        val formatRule = when (cfg.style) {
            PodcastStyle.AUTO -> if (allowNone) {
                "形式由你根据这首歌决定：duo、solo 或 none。"
            } else {
                "形式由你决定：duo 或 solo（用户主动要求讲这首歌，不要选 none）。"
            }
            PodcastStyle.DUO -> "形式固定为 duo。"
            PodcastStyle.SOLO -> "形式固定为 solo。"
        }
        val user = "A：${cfg.hosts.roleA}\nB：${cfg.hosts.roleB}\n$formatRule\n\n这首歌的信息：$info\n请按 json 格式返回。"
        val flavor = pickFlavor(cfg)
        val flavorPrompt = cfg.promptOf(flavor)
        val flavorName = cfg.nameOf(flavor)
        // 温度调高一些，同一种风格每次说法也有变化
        val json = deepSeek.chatJson(system = systemPrompt(flavorPrompt), user = user, maxTokens = 1200, temperature = 1.0)

        var format = json.optString("format").trim().lowercase()
        if (format !in setOf(FORMAT_DUO, FORMAT_SOLO, FORMAT_NONE)) format = FORMAT_DUO
        when (cfg.style) {
            PodcastStyle.DUO -> {
                format = FORMAT_DUO
            }
            PodcastStyle.SOLO -> {
                format = FORMAT_SOLO
            }
            PodcastStyle.AUTO -> {
                if (format == FORMAT_NONE && !allowNone) format = FORMAT_SOLO
            }
        }
        val reason = json.optString("reason").trim().take(60)
        if (format == FORMAT_NONE) return Script(FORMAT_NONE, reason, emptyList(), flavorName)

        var lines = parseLines(json)
            .map { it.copy(text = it.text.replace(Regex("[（(][^）)]*[）)]"), "").trim()) } // 去掉舞台说明
            .filter { it.text.isNotEmpty() }
            .take(10)
        if (format == FORMAT_SOLO && lines.isNotEmpty()) {
            val speaker = lines.first().speaker // 单人：全部由同一位主播说
            lines = lines.map { it.copy(speaker = speaker) }
        }
        val minLines = if (format == FORMAT_SOLO) 1 else 2
        if (lines.size < minLines) throw AiException("AI 没有写出可用的剧本")
        return Script(format, reason, lines, flavorName)
    }

    private fun parseLines(json: JSONObject): List<PodcastLine> {
        val arr = json.optJSONArray("lines") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val speaker = if (o.optString("speaker").trim().uppercase() == "B") "B" else "A"
            PodcastLine(speaker, o.optString("text").trim(), o.optString("tone").trim().take(12))
        }
    }

    // ---------------- 失败与自动关闭 ----------------

    private fun onError(e: Exception) {
        val msg = e.message ?: e.javaClass.simpleName
        lastError = msg
        if (e is PodcastException && e.fatal) {
            disable("$PODCAST_NAME 已关闭：$msg")
        } else {
            reportMiss()
        }
    }

    /** 生成失败（网络问题等）：这首不插播；连续 2 次就自动关闭 */
    private fun reportMiss() {
        misses++
        if (misses >= MAX_MISSES && settings.config.value.enabled) {
            disable("网络不佳，$PODCAST_NAME 已自动关闭。可在播放页 ⋮ 菜单或设置里重新开启")
        }
    }

    private fun disable(text: String) {
        misses = 0
        settings.update { it.copy(enabled = false) }
        _status.value = PodcastStatus.Idle
        skip()
        message(text)
    }

    /** 重新开启时清零计数 */
    fun setEnabled(on: Boolean) {
        misses = 0
        settings.update { it.copy(enabled = on) }
        if (!on) skip()
    }

    // ---------------- 测试、缓存管理 ----------------

    /** 测试 Key：返回提示文字 */
    suspend fun test(): String {
        val cfg = settings.config.value
        val out = File(dir, "test.part")
        return try {
            val audio = when (cfg.engine) {
                PodcastEngine.AUDIO_GEN -> audioGen.test(cfg.apiKey, out)
                PodcastEngine.TTS2 -> tts.test(2, cfg.apiKey, cfg.hosts.voiceFor(PodcastEngine.TTS2, "A"), out)
                PodcastEngine.TTS3 -> tts.test(3, cfg.apiKey, cfg.hosts.voiceFor(PodcastEngine.TTS3, "A"), out)
                PodcastEngine.PODCAST -> volc.test(cfg.apiKey, cfg.hosts, out)
                PodcastEngine.DEEPSEEK -> deepSeekTts.test(cfg.hosts.voiceFor(PodcastEngine.DEEPSEEK, "A"), out)
            }
            "${cfg.engine.label} 连接成功，生成了约 ${"%.1f".format(audio.durationSec)} 秒语音"
        } catch (e: Exception) {
            "${cfg.engine.label} 连接失败：${e.message ?: e.javaClass.simpleName}"
        } finally {
            withContext(Dispatchers.IO) { out.delete() }
        }
    }

    /** 一条已生成的播客（设置里的预览列表用） */
    data class CacheEntry(
        val key: String,
        val title: String,
        val artist: String,
        /** null = AI 判断"不插播"，没有音频 */
        val audio: File?,
        val format: String,
        val engine: String,
        /** 节目风格名称，如"乐评深度" */
        val flavor: String,
        val durationSec: Double,
        val sizeBytes: Long,
        val modified: Long,
        val reason: String,
        val lines: List<PodcastLine>,
    )

    suspend fun listCache(): List<CacheEntry> = withContext(Dispatchers.IO) {
        compressOldWav()
        val files = dir.listFiles().orEmpty()
        val keys = files.filter { it.extension in AUDIO_EXTS || it.extension == "none" }
            .map { it.name.substringBeforeLast('.') }
            .filter { it != "test" }
            .distinct()
        keys.map { key ->
            val mp3 = existingAudio(key)
            val json = scriptFile(key).takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
            val none = noneFile(key).takeIf { it.isFile }
            CacheEntry(
                key = key,
                title = json?.optString("title").orEmpty().ifBlank { "（未知歌曲）" },
                artist = json?.optString("artist").orEmpty(),
                audio = mp3,
                format = if (mp3 == null) FORMAT_NONE else json?.optString("format").orEmpty().ifBlank { FORMAT_DUO },
                engine = json?.optString("engine").orEmpty().let { name ->
                    PodcastEngine.entries.firstOrNull { it.name == name }?.label ?: ""
                },
                flavor = json?.optString("flavor").orEmpty(),
                durationSec = json?.optDouble("duration", 0.0) ?: 0.0,
                sizeBytes = mp3?.length() ?: 0L,
                modified = (mp3 ?: none)?.lastModified() ?: 0L,
                reason = json?.optString("reason").orEmpty().ifBlank { none?.let { runCatching { it.readText() }.getOrNull() }.orEmpty() },
                lines = json?.let { parseLines(it) }.orEmpty(),
            )
        }.sortedByDescending { it.modified }
    }

    /** 0.8.1 的 DeepSeek 语音存的是 WAV（体积大）：转成 m4a，转换成功才删 WAV */
    private fun compressOldWav() {
        dir.listFiles()?.filter { it.extension == "wav" }?.forEach { wav ->
            val (pcm, rate) = AacEncoder.readWav(wav) ?: return@forEach
            val m4a = File(dir, wav.nameWithoutExtension + ".m4a")
            if (AacEncoder.encodePcm16Mono(pcm, rate, m4a)) wav.delete()
        }
    }

    /** 删除一条（音频、剧本、"不插播"标记），下次播放这首歌会重新生成 */
    suspend fun deleteEntry(key: String): Unit = withContext(Dispatchers.IO) {
        audioFiles(key).forEach { it.delete() }
        scriptFile(key).delete()
        noneFile(key).delete()
    }

    /** (已缓存段数, 占用字节, 累计生成段数) */
    suspend fun cacheInfo(): Triple<Int, Long, Int> = withContext(Dispatchers.IO) {
        compressOldWav()
        val files = dir.listFiles()?.filter { it.extension in AUDIO_EXTS }.orEmpty()
        val bytes = dir.listFiles()?.sumOf { it.length() } ?: 0L
        Triple(files.size, bytes, stats.getInt(KEY_EPISODES, 0))
    }

    suspend fun clearCache(): Unit = withContext(Dispatchers.IO) {
        dir.listFiles()?.forEach { it.delete() }
    }

    /** 音频统一按歌曲命名；火山引擎生成 .mp3，DeepSeek 语音生成 .m4a（0.8.1 的旧文件是 .wav），都能播 */
    private fun audioFiles(key: String) = AUDIO_EXTS.map { File(dir, "$key.$it") }
    private fun existingAudio(key: String): File? = audioFiles(key).firstOrNull { it.isFile && it.length() > 0 }
    private fun audioTarget(key: String, ext: String) = File(dir, "$key.$ext")
    private fun scriptFile(key: String) = File(dir, "$key.json")
    private fun noneFile(key: String) = File(dir, "$key.none")

    /**
     * 统一命名：只按歌曲（清理后的歌名 + 歌手），不区分语音服务、主播、节目形式。
     * 换了语音服务，已经生成过的照样能播；不满意的在"已生成的 AI 播客"里删掉，下次会重新生成。
     */
    private fun keyOf(track: Track): String {
        val raw = LyricsMatcher.cleanTitle(track.title).lowercase() + "|" + (track.artist ?: "").lowercase()
        val digest = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MAX_MISSES = 2
        private val AUDIO_EXTS = listOf("mp3", "m4a", "wav")
        private const val KEY_EPISODES = "episodes"
        private const val KEY_TOKENS = "tokens"

        private const val FORMAT_DUO = "duo"
        private const val FORMAT_SOLO = "solo"
        private const val FORMAT_NONE = "none"

        /**
         * 剧本的固定规则（节目形式、不编造、字数、json 格式），中间插入"节目风格"提示词。
         * 风格可以由用户选择或自己写（设置 → AI 播客 → 节目风格），这里的规则不变。
         */
        fun systemPrompt(flavorPrompt: String): String = """
            你是音乐电台的节目编剧。要在一首歌开始前插播一小段节目，帮听众更好地听这首歌。
            电台有两位主播 A 和 B（角色说明见用户消息）。

            第一步，先根据这首歌本身的情况，决定节目形式（format）：
            - duo（双人对谈，30–60 秒）：歌曲背后有故事、有讨论空间——经典老歌、有创作故事、风格有渊源可讲、歌词有多种解读。两人一问一答、互相补充更有意思。
            - solo（单人讲述，20–40 秒）：情感私密、意境型、歌词像诗，一个人轻声娓娓道来更合适；或者能讲的内容不多，只适合简短点评。从 A 和 B 中选声音气质更贴合这首歌的一位。
            - none（不插播）：纯音乐/白噪音/助眠音频/儿歌、歌名看不出是什么、或者你完全不了解这首歌又没什么可聊的。不要硬讲。

            第二步，按下面的【节目风格】写剧本。

            【节目风格】
            """.trimIndent() + "\n" + flavorPrompt.trim() + "\n\n" + """
            【固定规则，任何风格都要遵守】
            1. 先根据歌名认出原曲。歌手如果不是原唱（翻唱者、吉他/钢琴改编者、频道名），按原曲来聊，可以顺带说一句"这是一个翻唱/改编版本"。
            2. 不确定的事实不要说：不要编造具体年份、销量、奖项、采访原话、歌词原句、创作者的私事。拿不准时就聊风格、旋律和听感。
            3. 不要开场套话（"欢迎收听""大家好""今天我们来聊"），也不要总用"这首歌"开头——开头方式每次都要不一样（一个画面、一个问题、一句感受、一个细节都可以）；最后一句自然地把听众带回音乐。
            4. duo：160–260 字，5–8 句，A 和 B 交替，A 先开口；solo：80–160 字，2–4 句，全部由同一位主播说；每句不超过 60 字。
            5. text 里只写要念出来的话：不要括号、表情、动作或舞台说明，不要出现"A：""B："字样。
            6. 每句另给一个 tone：这句话的语气，2–6 个字，比如"轻松""带着笑意""感慨""怀念""好奇""认真"（能接在"…地说"前面的词），要贴合内容和歌曲情绪，不要每句都一样。

            只输出 json，格式：
            {"format":"duo","reason":"一句话说明为什么选这个形式","lines":[{"speaker":"A","tone":"轻松","text":"..."},{"speaker":"B","tone":"带着笑意","text":"..."}]}
            format 为 none 时 lines 为空数组。
        """.trimIndent()
    }
}
