package com.yang.jianyin.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import com.yang.jianyin.data.AppSettings
import com.yang.jianyin.data.PlaylistEq
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** 均衡器的一个频段 */
data class EqBand(
    val index: Int,
    /** 中心频率（Hz） */
    val centerHz: Int,
    /** 当前增益（毫分贝，100 = 1dB） */
    val levelMb: Int,
)

data class AudioEffectsState(
    /** 手机是否支持（并且播放器已经启动） */
    val available: Boolean = false,
    val enabled: Boolean = false,
    val bands: List<EqBand> = emptyList(),
    val minLevelMb: Int = -1500,
    val maxLevelMb: Int = 1500,
    val presets: List<String> = emptyList(),
    /** 当前预设序号；-1 = 自定义 */
    val presetIndex: Int = -1,
    val bassSupported: Boolean = false,
    /** 低音增强 0–1000 */
    val bassStrength: Int = 0,
    val audioSessionId: Int = 0,
    val error: String? = null,
    /** 全局均衡器的名称（设置页显示），如"标准""自定义""关闭" */
    val globalLabel: String = "",
    /** 正在生效的均衡器，如"单曲「晴天」：自定义""歌单「跑步」：摇滚""全局：标准""全局：关闭" */
    val activeLabel: String = "",
    /** 正在调整的不是全局：editingKind = "这首歌" / "歌单"，editingName = 名称；null = 调整全局 */
    val editingKind: String? = null,
    val editingName: String? = null,
    /** 均衡器的控制权被别的音效（如系统音效）拿走了，调整可能听不出来 */
    val controlLost: Boolean = false,
)

/**
 * 均衡器与低音增强（系统 android.media.audiofx）。
 * 绑定在播放器的音频会话上，只影响本 App 的声音。设置会保存，下次自动恢复。
 */
class AudioEffects(private val settings: AppSettings) {

    private val _state = MutableStateFlow(AudioEffectsState())
    val state: StateFlow<AudioEffectsState> = _state.asStateFlow()

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var sessionId = 0

    /** 播放服务创建播放器后调用 */
    fun attach(audioSessionId: Int) {
        release()
        sessionId = audioSessionId
        var error: String? = null

        try {
            equalizer = Equalizer(EFFECT_PRIORITY, audioSessionId).also { e ->
                // 控制权被别的音效拿走又还回来时，重新应用一遍设置
                runCatching {
                    e.setControlStatusListener { _, granted ->
                        if (granted) applyCurrent()
                        publish()
                    }
                }
            }
        } catch (t: Throwable) {
            equalizer = null
            error = "无法启用均衡器：${t.message ?: t.javaClass.simpleName}" +
                "（会话 $audioSessionId）。可以试试先播放一首歌，再打开这个页面"
        }

        try {
            bassBoost = BassBoost(EFFECT_PRIORITY, audioSessionId)
        } catch (t: Throwable) {
            bassBoost = null
        }

        applyCurrent()
        publish(error)
    }

    /** 播放来源变了（换了歌单）或歌单/单曲的均衡器设置变了：重新应用 */
    fun refreshOverride() {
        applyCurrent()
        publish()
    }

    /** 当前播放的歌（单曲均衡器用） */
    private var trackId: Long? = null
    private var trackTitle: String = ""

    /** 切歌时由播放服务调用：这首歌单独指定了均衡器就切过去 */
    fun onTrackChanged(id: Long?, title: String?) {
        trackTitle = title.orEmpty()
        if (id == trackId) return
        trackId = id
        applyCurrent()
        publish()
    }

    /** 覆盖全局设置的均衡器：单曲（优先）或歌单 */
    private data class Override(val isTrack: Boolean, val id: Long, val name: String, val eq: PlaylistEq)

    /** 当前生效的覆盖：单曲指定的优先，其次是正在播放的歌单；都没有返回 null（用全局） */
    private fun activeOverride(): Override? {
        trackId?.let { id ->
            val eq = settings.trackEq(id)
            if (eq !is PlaylistEq.FollowGlobal) return Override(true, id, trackTitle, eq)
        }
        val source = settings.queueSource.value ?: return null
        if (!source.isPlaylist) return null
        val eq = settings.playlistEq(source.playlistId)
        return if (eq is PlaylistEq.FollowGlobal) null else Override(false, source.playlistId, source.label, eq)
    }

    /** 取消当前生效的单曲/歌单设置，改用下一级（单曲 → 歌单或全局，歌单 → 全局）；返回提示文字 */
    fun clearActiveOverride(): String? {
        val o = activeOverride() ?: return null
        if (o.isTrack) settings.setTrackEq(o.id, PlaylistEq.FollowGlobal) else settings.setPlaylistEq(o.id, PlaylistEq.FollowGlobal)
        applyCurrent()
        publish()
        return if (o.isTrack) "「${o.name}」不再单独指定均衡器" else "歌单「${o.name}」改为使用全局均衡器"
    }

    /** 应用全局设置，或当前歌单指定的均衡器 */
    private fun applyCurrent() {
        val eq = equalizer
        val bass = bassBoost
        when (val o = activeOverride()?.eq) {
            null, PlaylistEq.FollowGlobal -> {
                runCatching {
                    if (eq != null) {
                        val preset = settings.eqPreset
                        val saved = settings.eqBandLevels
                        if (preset in 0 until eq.numberOfPresets) {
                            eq.usePreset(preset.toShort())
                        } else if (saved.size == eq.numberOfBands.toInt()) {
                            saved.forEachIndexed { i, level -> eq.setBandLevel(i.toShort(), level.toShort()) }
                        }
                        eq.setEnabled(settings.eqEnabled)
                    }
                }
                applyBass(bass, settings.bassStrength, settings.eqEnabled)
            }

            PlaylistEq.Off -> {
                runCatching { eq?.setEnabled(false) }
                runCatching { bass?.setEnabled(false) }
            }

            is PlaylistEq.Preset -> {
                runCatching {
                    if (eq != null && o.index in 0 until eq.numberOfPresets) eq.usePreset(o.index.toShort())
                    eq?.setEnabled(true)
                }
                applyBass(bass, settings.bassStrength, true)
            }

            is PlaylistEq.Custom -> {
                runCatching {
                    if (eq != null && o.levels.size == eq.numberOfBands.toInt()) {
                        o.levels.forEachIndexed { i, level -> eq.setBandLevel(i.toShort(), level.toShort()) }
                    }
                    eq?.setEnabled(true)
                }
                applyBass(bass, o.bass, true)
            }
        }
    }

    private fun applyBass(bass: BassBoost?, strength: Int, enabled: Boolean) {
        bass ?: return
        runCatching {
            val value = strength.coerceIn(0, 1000)
            if (bass.strengthSupported) bass.setStrength(value.toShort())
            bass.setEnabled(enabled && value > 0)
        }
    }

    // ---------------- 调整（均衡器页） ----------------
    // 优先级：单曲指定 > 正在播放的歌单指定 > 全局。
    // 均衡器页调整的是当前生效的那一级（单曲/歌单保存为它们的"自定义"），都立即作用到正在播放的歌。

    /** 当前实际生效的低音强度 */
    private fun effectiveBass(): Int = when (val o = activeOverride()?.eq) {
        is PlaylistEq.Custom -> o.bass
        else -> settings.bassStrength
    }

    private fun save(o: Override, eq: PlaylistEq) {
        if (o.isTrack) settings.setTrackEq(o.id, eq) else settings.setPlaylistEq(o.id, eq)
        applyCurrent()
        publish()
    }

    /** 把正在作用的均衡器保存为单曲/歌单的"自定义"，并立即应用 */
    private fun saveCustom(o: Override, levels: List<Int>, bass: Int) =
        save(o, PlaylistEq.Custom(levels, bass.coerceIn(0, 1000)))

    fun setEnabled(enabled: Boolean) {
        val target = activeOverride()
        val eq = equalizer
        if (target != null) {
            if (enabled) {
                saveCustom(target, eq?.let { currentLevels(it) } ?: emptyList(), effectiveBass())
            } else {
                save(target, PlaylistEq.Off)
            }
            return
        }
        settings.eqEnabled = enabled
        applyCurrent()
        publish()
    }

    /** 手动调某个频段：自动切换为"自定义" */
    fun setBandLevel(band: Int, levelMb: Int) {
        val eq = equalizer ?: return
        runCatching { eq.setBandLevel(band.toShort(), levelMb.toShort()) }
        val target = activeOverride()
        if (target != null) {
            saveCustom(target, currentLevels(eq), effectiveBass())
            return
        }
        settings.eqPreset = -1
        settings.eqBandLevels = currentLevels(eq)
        if (!settings.eqEnabled) settings.eqEnabled = true // 调了频段就是想听到效果
        applyCurrent()
        publish()
    }

    fun usePreset(index: Int) {
        val eq = equalizer ?: return
        val target = activeOverride()
        if (target != null) {
            val name = runCatching { eq.getPresetName(index.toShort()) }.getOrDefault("")
            save(target, PlaylistEq.Preset(index, name))
            return
        }
        runCatching { eq.usePreset(index.toShort()) }
        settings.eqPreset = index
        settings.eqBandLevels = currentLevels(eq)
        if (!settings.eqEnabled) settings.eqEnabled = true
        applyCurrent()
        publish()
    }

    /** 所有频段归零、低音增强归零 */
    fun reset() {
        val eq = equalizer ?: return
        val zeros = List(eq.numberOfBands.toInt()) { 0 }
        val target = activeOverride()
        if (target != null) {
            saveCustom(target, zeros, 0)
            return
        }
        settings.eqPreset = -1
        settings.eqBandLevels = zeros
        settings.bassStrength = 0
        applyCurrent()
        publish()
    }

    fun setBassStrength(strength: Int) {
        val value = strength.coerceIn(0, 1000)
        val target = activeOverride()
        if (target != null) {
            val levels = equalizer?.let { currentLevels(it) } ?: emptyList()
            saveCustom(target, levels, value)
            return
        }
        settings.bassStrength = value
        if (value > 0 && !settings.eqEnabled) settings.eqEnabled = true
        applyBass(bassBoost, value, settings.eqEnabled)
        publish()
    }

    /** 播放服务销毁时调用 */
    fun release() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        equalizer = null
        bassBoost = null
        _state.value = AudioEffectsState()
    }

    private fun presetName(eq: Equalizer, i: Int): String =
        runCatching { presetLabel(eq.getPresetName(i.toShort())) }.getOrDefault("预设")

    /** 全局设置的名称："标准" / "自定义" / "关闭" */
    private fun globalName(eq: Equalizer): String = when {
        !settings.eqEnabled -> "关闭"
        settings.eqPreset >= 0 -> presetName(eq, settings.eqPreset)
        else -> "自定义"
    }

    /** "单曲「晴天」：自定义" / "歌单「跑步」：摇滚" / "全局：标准" / "全局：关闭" */
    private fun activeLabel(eq: Equalizer): String {
        val o = activeOverride() ?: return "全局：${globalName(eq)}"
        val what = when (val e = o.eq) {
            PlaylistEq.Off -> "关闭"
            is PlaylistEq.Preset -> presetName(eq, e.index)
            is PlaylistEq.Custom -> "自定义"
            PlaylistEq.FollowGlobal -> "跟随全局"
        }
        return (if (o.isTrack) "单曲「${o.name}」：" else "歌单「${o.name}」：") + what
    }

    private fun currentLevels(eq: Equalizer): List<Int> =
        (0 until eq.numberOfBands).map { eq.getBandLevel(it.toShort()).toInt() }

    private fun publish(error: String? = _state.value.error) {
        val eq = equalizer
        if (eq == null) {
            _state.value = AudioEffectsState(
                available = false,
                audioSessionId = sessionId,
                error = error,
                globalLabel = if (settings.eqEnabled) (if (settings.eqPreset >= 0) "预设" else "自定义") else "关闭",
            )
            return
        }
        _state.value = runCatching {
            val range = eq.bandLevelRange
            AudioEffectsState(
                available = true,
                enabled = when (val o = activeOverride()?.eq) {
                    null -> settings.eqEnabled
                    PlaylistEq.Off -> false
                    else -> o !is PlaylistEq.FollowGlobal
                },
                activeLabel = activeLabel(eq),
                globalLabel = globalName(eq),
                editingKind = activeOverride()?.let { if (it.isTrack) "这首歌" else "歌单" },
                editingName = activeOverride()?.name,
                controlLost = runCatching { !eq.hasControl() }.getOrDefault(false),
                bands = (0 until eq.numberOfBands).map { i ->
                    EqBand(
                        index = i,
                        centerHz = eq.getCenterFreq(i.toShort()) / 1000, // 系统给的是毫赫兹
                        levelMb = eq.getBandLevel(i.toShort()).toInt(),
                    )
                },
                minLevelMb = range[0].toInt(),
                maxLevelMb = range[1].toInt(),
                presets = (0 until eq.numberOfPresets).map { eq.getPresetName(it.toShort()) },
                presetIndex = when (val o = activeOverride()?.eq) {
                    is PlaylistEq.Preset -> o.index
                    is PlaylistEq.Custom -> -1
                    else -> settings.eqPreset
                },
                bassSupported = bassBoost?.strengthSupported == true,
                bassStrength = effectiveBass(),
                audioSessionId = sessionId,
                error = null,
            )
        }.getOrElse { t ->
            AudioEffectsState(available = false, audioSessionId = sessionId, error = t.message)
        }
    }

    companion object {
        /** 音效优先级：比系统自带音效（如华为 Histen）高，才能拿到控制权 */
        private const val EFFECT_PRIORITY = 1000
    }
}

/** 系统预设名是英文，翻译成中文（均衡器页、歌单均衡器共用） */
fun presetLabel(name: String): String = when (name.trim().lowercase(Locale.US)) {
    "normal" -> "标准"
    "classical" -> "古典"
    "dance" -> "舞曲"
    "flat" -> "平直"
    "folk" -> "民谣"
    "heavy metal" -> "重金属"
    "hip hop" -> "嘻哈"
    "jazz" -> "爵士"
    "pop" -> "流行"
    "rock" -> "摇滚"
    else -> name
}
