package com.yang.jianyin.data

import com.yang.jianyin.lyrics.AlignPoint
import com.yang.jianyin.lyrics.LyricSync
import com.yang.jianyin.lyrics.LyricsServer
import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.yang.jianyin.update.AppUpdate

/** 少量键值设置（SharedPreferences）。界面需要实时响应的设置用 StateFlow 暴露。 */
class AppSettings(context: Context) {

    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    // ---------------- 上次播放 ----------------

    val lastTrackId: Long
        get() = prefs.getLong(KEY_LAST_TRACK_ID, NONE)

    val lastPositionMs: Long
        get() = prefs.getLong(KEY_LAST_POSITION_MS, 0L)

    fun saveLastPlayed(trackId: Long, positionMs: Long) {
        prefs.edit {
            putLong(KEY_LAST_TRACK_ID, trackId)
            putLong(KEY_LAST_POSITION_MS, positionMs.coerceAtLeast(0L))
        }
    }

    /**
     * 上次的播放队列（歌曲 id，按播放器里的顺序）。
     * 每次队列变化（换歌单、下一首播放、移除）都会保存，下次打开原样恢复。
     */
    val lastQueue: List<Long>
        get() = prefs.getString(KEY_LAST_QUEUE, null)
            ?.split(',')
            ?.mapNotNull { it.toLongOrNull() }
            .orEmpty()

    /** 立即把所有设置写到磁盘（进程马上要结束时用；平时 apply 是异步写的） */
    fun flush() {
        prefs.edit().commit()
    }

    fun saveLastQueue(ids: List<Long>) {
        prefs.edit { putString(KEY_LAST_QUEUE, ids.joinToString(",")) }
    }

    // ---------------- 播放 ----------------

    /** 播放模式（PlayMode 的序号），默认 0 = 列表循环 */
    var playMode: Int
        get() = prefs.getInt(KEY_PLAY_MODE, 0)
        set(value) = prefs.edit { putInt(KEY_PLAY_MODE, value) }

    private val _headsetAutoplay = MutableStateFlow(prefs.getBoolean(KEY_HEADSET_AUTOPLAY, false))

    /** 插上有线耳机时自动继续播放（默认关闭；1.2.0 起蓝牙单独设置，见 [bluetoothWake]） */
    val headsetAutoplay: StateFlow<Boolean> = _headsetAutoplay.asStateFlow()

    fun setHeadsetAutoplay(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_HEADSET_AUTOPLAY, enabled) }
        _headsetAutoplay.value = enabled
    }

    // 以前"插耳机自动播放"也管蓝牙，所以默认值沿用它
    private val _bluetoothWake = MutableStateFlow(
        prefs.getBoolean(KEY_BLUETOOTH_WAKE, prefs.getBoolean(KEY_HEADSET_AUTOPLAY, false)),
    )

    /**
     * 允许蓝牙设备唤醒播放：连上蓝牙耳机、音箱、车载蓝牙时自动继续播放。
     * 关闭时连上后不自动播放，连上后 10 秒内设备发来的"播放"指令也忽略（车机连上常会自动发一次）。
     */
    val bluetoothWake: StateFlow<Boolean> = _bluetoothWake.asStateFlow()

    fun setBluetoothWake(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_BLUETOOTH_WAKE, enabled) }
        _bluetoothWake.value = enabled
    }

    private val _wiredControl = MutableStateFlow(prefs.getBoolean(KEY_WIRED_CONTROL, true))

    /** 允许有线耳机上的按键（线控）控制播放、暂停、切歌（默认开启） */
    val wiredControl: StateFlow<Boolean> = _wiredControl.asStateFlow()

    fun setWiredControl(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_WIRED_CONTROL, enabled) }
        _wiredControl.value = enabled
    }

    private val _bluetoothLyrics = MutableStateFlow(prefs.getBoolean(KEY_BLUETOOTH_LYRICS, false))

    /** 车载蓝牙歌词：连着蓝牙时，把当前这句歌词当作歌名发给车机显示（默认关闭） */
    val bluetoothLyrics: StateFlow<Boolean> = _bluetoothLyrics.asStateFlow()

    fun setBluetoothLyrics(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_BLUETOOTH_LYRICS, enabled) }
        _bluetoothLyrics.value = enabled
    }

    // ---------------- 音乐库 ----------------

    private val _excludedFolders = MutableStateFlow(prefs.getStringSet(KEY_EXCLUDED_FOLDERS, emptySet()).orEmpty().toSet())

    /** 排除的文件夹（绝对路径）：里面的歌（含子文件夹）不在歌曲列表和搜索里显示 */
    val excludedFolders: StateFlow<Set<String>> = _excludedFolders.asStateFlow()

    fun setFolderExcluded(folder: String, excluded: Boolean) {
        val new = if (excluded) _excludedFolders.value + folder else _excludedFolders.value - folder
        prefs.edit { putStringSet(KEY_EXCLUDED_FOLDERS, new) }
        _excludedFolders.value = new
    }

    /**
     * 上次完整扫描时的扫描规则版本。
     * 扫描规则改进后把 SCAN_RULES_VERSION 加 1，App 启动时会自动重扫一次。
     */
    var scanRulesVersion: Int
        get() = prefs.getInt(KEY_SCAN_RULES_VERSION, 0)
        set(value) = prefs.edit { putInt(KEY_SCAN_RULES_VERSION, value) }

    /** 歌曲列表排序方式（SortOrder 的序号） */
    var sortOrder: Int
        get() = prefs.getInt(KEY_SORT_ORDER, 0)
        set(value) = prefs.edit { putInt(KEY_SORT_ORDER, value) }

    // ---------------- 外观 ----------------

    private val _themeMode = MutableStateFlow(prefs.getInt(KEY_THEME_MODE, THEME_SYSTEM))

    /** 主题皮肤 id（见 AppTheme）：0 跟随系统，1 经典白，2 青夜，3 起为其他皮肤 */
    val themeMode: StateFlow<Int> = _themeMode.asStateFlow()

    fun setThemeMode(mode: Int) {
        prefs.edit { putInt(KEY_THEME_MODE, mode) }
        _themeMode.value = mode
    }

    /** 首页的"华为后台设置"提示是否已关闭 */
    var backgroundHintDismissed: Boolean
        get() = prefs.getBoolean(KEY_BG_HINT_DISMISSED, false)
        set(value) = prefs.edit { putBoolean(KEY_BG_HINT_DISMISSED, value) }

    // ---------------- 歌词 ----------------

    private val _lyricsTreeUri = MutableStateFlow(prefs.getString(KEY_LYRICS_TREE, null))

    /** 用户授权的歌词文件夹（SAF 树 URI） */
    val lyricsTreeUri: StateFlow<String?> = _lyricsTreeUri.asStateFlow()

    fun setLyricsTreeUri(uri: String?) {
        prefs.edit { if (uri == null) remove(KEY_LYRICS_TREE) else putString(KEY_LYRICS_TREE, uri) }
        _lyricsTreeUri.value = uri
    }

    private val _autoShowLyrics = MutableStateFlow(prefs.getBoolean(KEY_AUTO_SHOW_LYRICS, true))

    /** 播放页找到歌词时自动显示歌词（否则显示封面） */
    val autoShowLyrics: StateFlow<Boolean> = _autoShowLyrics.asStateFlow()

    fun setAutoShowLyrics(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_SHOW_LYRICS, enabled) }
        _autoShowLyrics.value = enabled
    }

    private val _updateServer = MutableStateFlow(
        prefs.getString(KEY_UPDATE_SERVER, null)?.takeIf { it.isNotBlank() } ?: AppUpdate.DEFAULT_SERVER,
    )

    /** 检查更新用的官网地址：上次从 GitHub 的 update.json 读到的，没读到过时为默认的 https://music.apme.cn */
    val updateServer: StateFlow<String> = _updateServer.asStateFlow()

    /** 记住从 GitHub 读到的地址；设为空恢复默认 */
    fun setUpdateServer(server: String) {
        val value = server.trim().trimEnd('/')
        prefs.edit {
            if (value.isEmpty() || value == AppUpdate.DEFAULT_SERVER) remove(KEY_UPDATE_SERVER) else putString(KEY_UPDATE_SERVER, value)
        }
        _updateServer.value = value.ifEmpty { AppUpdate.DEFAULT_SERVER }
    }

    private val _aiIntroPrompt = MutableStateFlow(prefs.getString(KEY_AI_INTRO_PROMPT, null))

    /** AI 介绍的自定义提示词；null = 用默认 */
    val aiIntroPrompt: StateFlow<String?> = _aiIntroPrompt.asStateFlow()

    fun setAiIntroPrompt(prompt: String?) {
        val value = prompt?.trim()?.takeIf { it.isNotEmpty() }
        prefs.edit { if (value == null) remove(KEY_AI_INTRO_PROMPT) else putString(KEY_AI_INTRO_PROMPT, value) }
        _aiIntroPrompt.value = value
    }

    private val _ftpOnlineOnly = MutableStateFlow(prefs.getBoolean(KEY_FTP_ONLINE_ONLY, false))

    /** FTP 在线播放：直接从服务器读，不在手机上保存缓存（默认关闭，即边播边缓存） */
    val ftpOnlineOnly: StateFlow<Boolean> = _ftpOnlineOnly.asStateFlow()

    fun setFtpOnlineOnly(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_FTP_ONLINE_ONLY, enabled) }
        _ftpOnlineOnly.value = enabled
    }

    private val _ftpCacheGb = MutableStateFlow(prefs.getInt(KEY_FTP_CACHE_GB, 1).coerceIn(1, 50))

    /** FTP 播放缓存上限（GB，1–50，默认 1） */
    val ftpCacheGb: StateFlow<Int> = _ftpCacheGb.asStateFlow()

    fun setFtpCacheGb(gb: Int) {
        val v = gb.coerceIn(1, 50)
        prefs.edit { putInt(KEY_FTP_CACHE_GB, v) }
        _ftpCacheGb.value = v
    }

    // ---- 从视频提取音频 ----

    /** 保存位置（SaveTarget.encode()）；null = 自动（曲库里歌最多、能直接写入的文件夹，否则 Music） */
    var extractTarget: String?
        get() = prefs.getString(KEY_EXTRACT_TARGET, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_EXTRACT_TARGET) else putString(KEY_EXTRACT_TARGET, value) }

    /** 上次填的作者 */
    var extractArtist: String
        get() = prefs.getString(KEY_EXTRACT_ARTIST, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_EXTRACT_ARTIST, value) }

    /** 上次选的歌单（-1 = 不加入） */
    var extractPlaylistId: Long
        get() = prefs.getLong(KEY_EXTRACT_PLAYLIST, -1L)
        set(value) = prefs.edit { putLong(KEY_EXTRACT_PLAYLIST, value) }

    /** 截取视频画面当封面 */
    var extractCover: Boolean
        get() = prefs.getBoolean(KEY_EXTRACT_COVER, true)
        set(value) = prefs.edit { putBoolean(KEY_EXTRACT_COVER, value) }

    /** 最短歌曲时长（秒）：短于它的音频不进曲库 */
    var minTrackSeconds: Int
        get() = prefs.getInt(KEY_MIN_TRACK_SECONDS, 30)
        set(value) = prefs.edit { putInt(KEY_MIN_TRACK_SECONDS, value) }

    /** 重新扫描时走遍整个手机存储（慢）；关闭时只看常放音乐的文件夹 */
    var fullStorageScan: Boolean
        get() = prefs.getBoolean(KEY_FULL_STORAGE_SCAN, false)
        set(value) = prefs.edit { putBoolean(KEY_FULL_STORAGE_SCAN, value) }

    /** 上次"扫描指定文件夹"扫的文件夹（绝对路径） */
    var lastScanFolder: String?
        get() = prefs.getString(KEY_LAST_SCAN_FOLDER, null)
        set(value) = prefs.edit { putString(KEY_LAST_SCAN_FOLDER, value) }

    /** 睡眠定时"自定义"上次选的分钟数（1–480，默认 20） */
    var sleepCustomMinutes: Int
        get() = prefs.getInt(KEY_SLEEP_CUSTOM_MINUTES, 20).coerceIn(1, 480)
        set(value) = prefs.edit { putInt(KEY_SLEEP_CUSTOM_MINUTES, value.coerceIn(1, 480)) }

    // ---- 列表 / 宫格显示（每个标签页单独记） ----
    private val gridFlows = HashMap<String, MutableStateFlow<Boolean>>()

    /** [page] 是否用宫格显示（"songs""favorites""playlists"） */
    fun gridMode(page: String): StateFlow<Boolean> = gridFlow(page) // 每次返回同一个实例，界面重组时不会重新订阅

    fun setGridMode(page: String, grid: Boolean) {
        prefs.edit { putBoolean(KEY_GRID_PREFIX + page, grid) }
        gridFlow(page).value = grid
    }

    @Synchronized
    private fun gridFlow(page: String): MutableStateFlow<Boolean> =
        gridFlows.getOrPut(page) { MutableStateFlow(prefs.getBoolean(KEY_GRID_PREFIX + page, false)) }

    private val _spectrumEnabled = MutableStateFlow(prefs.getBoolean(KEY_SPECTRUM, true))

    /** 播放键里的频谱条动画（播放页和迷你播放条），默认开启 */
    val spectrumEnabled: StateFlow<Boolean> = _spectrumEnabled.asStateFlow()

    fun setSpectrumEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_SPECTRUM, enabled) }
        _spectrumEnabled.value = enabled
    }

    private val _onlineLyrics = MutableStateFlow(prefs.getBoolean(KEY_ONLINE_LYRICS, true))

    /** 本地找不到歌词时，是否从网上搜索（找到后保存到本地） */
    val onlineLyrics: StateFlow<Boolean> = _onlineLyrics.asStateFlow()

    fun setOnlineLyrics(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ONLINE_LYRICS, enabled) }
        _onlineLyrics.value = enabled
    }

    private val _onlineArtwork = MutableStateFlow(prefs.getBoolean(KEY_ONLINE_ARTWORK, true))

    /** 歌曲没有内嵌封面时，是否从网上下载封面 */
    val onlineArtwork: StateFlow<Boolean> = _onlineArtwork.asStateFlow()

    fun setOnlineArtwork(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ONLINE_ARTWORK, enabled) }
        _onlineArtwork.value = enabled
    }

    private val _lyricsServer = MutableStateFlow(LyricsServer.fromName(prefs.getString(KEY_LYRICS_SERVER, null)))

    /** 在线歌词用哪个服务器 */
    val lyricsServer: StateFlow<LyricsServer> = _lyricsServer.asStateFlow()

    fun setLyricsServer(server: LyricsServer) {
        prefs.edit { putString(KEY_LYRICS_SERVER, server.name) }
        _lyricsServer.value = server
    }

    private val _showLyricOffsetControls = MutableStateFlow(prefs.getBoolean(KEY_SHOW_OFFSET_CONTROLS, false))

    /** 歌词页底部是否显示"歌词提前/推后"按钮（默认隐藏，歌词不同步时再打开） */
    val showLyricOffsetControls: StateFlow<Boolean> = _showLyricOffsetControls.asStateFlow()

    fun setShowLyricOffsetControls(show: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_OFFSET_CONTROLS, show) }
        _showLyricOffsetControls.value = show
    }

    private val _discCover = MutableStateFlow(prefs.getBoolean(KEY_DISC_COVER, false))

    /** 播放页封面显示为转动的 CD（默认不启用） */
    val discCover: StateFlow<Boolean> = _discCover.asStateFlow()

    fun setDiscCover(on: Boolean) {
        prefs.edit { putBoolean(KEY_DISC_COVER, on) }
        _discCover.value = on
    }

    private val _showTags = MutableStateFlow(prefs.getBoolean(KEY_SHOW_TAGS, true))

    /** 播放页歌名下面是否显示歌曲标签（默认显示） */
    val showTags: StateFlow<Boolean> = _showTags.asStateFlow()

    fun setShowTags(show: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_TAGS, show) }
        _showTags.value = show
    }

    private val _karaokeLyrics = MutableStateFlow(prefs.getBoolean(KEY_KARAOKE, false))

    /** 歌词页卡拉OK 逐字效果（当前句一个字一个字平滑扫过） */
    val karaokeLyrics: StateFlow<Boolean> = _karaokeLyrics.asStateFlow()

    fun setKaraokeLyrics(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_KARAOKE, enabled) }
        _karaokeLyrics.value = enabled
    }

    private val _karaokeSmartAlign = MutableStateFlow(prefs.getBoolean(KEY_KARAOKE_SMART, true))

    /** 卡拉OK 智能对齐：在本机分析人声节奏，让每个字对准真正开始唱的位置（每首歌分析一次） */
    val karaokeSmartAlign: StateFlow<Boolean> = _karaokeSmartAlign.asStateFlow()

    fun setKaraokeSmartAlign(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_KARAOKE_SMART, enabled) }
        _karaokeSmartAlign.value = enabled
    }

    /** 每首歌的歌词对齐（平移 + 速度校正） */
    fun lyricSync(trackId: Long): LyricSync = LyricSync(
        offsetMs = prefs.getLong(KEY_LYRIC_OFFSET_PREFIX + trackId, 0L),
        scale = prefs.getFloat(KEY_LYRIC_SCALE_PREFIX + trackId, 1f),
    )

    fun setLyricSync(trackId: Long, sync: LyricSync) {
        prefs.edit {
            if (sync.offsetMs == 0L) remove(KEY_LYRIC_OFFSET_PREFIX + trackId)
            else putLong(KEY_LYRIC_OFFSET_PREFIX + trackId, sync.offsetMs)
            if (sync.scale == 1f) remove(KEY_LYRIC_SCALE_PREFIX + trackId)
            else putFloat(KEY_LYRIC_SCALE_PREFIX + trackId, sync.scale)
        }
    }

    /** 上一次"点一句对齐"记下的点，用于两点对齐（速度校正） */
    fun lyricAnchor(trackId: Long): AlignPoint? {
        val raw = prefs.getString(KEY_LYRIC_ANCHOR_PREFIX + trackId, null) ?: return null
        val parts = raw.split(',')
        val t = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val p = parts.getOrNull(1)?.toLongOrNull() ?: return null
        return AlignPoint(t, p)
    }

    fun setLyricAnchor(trackId: Long, point: AlignPoint?) {
        prefs.edit {
            if (point == null) remove(KEY_LYRIC_ANCHOR_PREFIX + trackId)
            else putString(KEY_LYRIC_ANCHOR_PREFIX + trackId, "${point.lyricTimeMs},${point.positionMs}")
        }
    }

    private val _loudnessNormalize = MutableStateFlow(prefs.getBoolean(KEY_LOUDNESS, true))

    /** 音量均衡（响度归一）：让每首歌听起来差不多响 */
    val loudnessNormalize: StateFlow<Boolean> = _loudnessNormalize.asStateFlow()

    fun setLoudnessNormalize(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_LOUDNESS, enabled) }
        _loudnessNormalize.value = enabled
    }

    // ---------------- 播放来源 ----------------

    private val _queueSource = MutableStateFlow(
        prefs.getString(KEY_QUEUE_SOURCE_LABEL, null)?.let {
            QueueSource(it, prefs.getLong(KEY_QUEUE_SOURCE_PLAYLIST, QueueSource.NO_PLAYLIST))
        },
    )

    /** 当前播放列表来自哪里（null = 未知，如上次版本留下的播放） */
    val queueSource: StateFlow<QueueSource?> = _queueSource.asStateFlow()

    fun setQueueSource(source: QueueSource?) {
        prefs.edit {
            if (source == null) {
                remove(KEY_QUEUE_SOURCE_LABEL)
                remove(KEY_QUEUE_SOURCE_PLAYLIST)
            } else {
                putString(KEY_QUEUE_SOURCE_LABEL, source.label)
                putLong(KEY_QUEUE_SOURCE_PLAYLIST, source.playlistId)
            }
        }
        _queueSource.value = source
    }

    // ---------------- 歌单指定的均衡器 ----------------

    fun playlistEq(playlistId: Long): PlaylistEq = PlaylistEq.decode(prefs.getString(KEY_PLAYLIST_EQ_PREFIX + playlistId, null))

    fun setPlaylistEq(playlistId: Long, eq: PlaylistEq) {
        prefs.edit {
            val raw = eq.encode()
            if (raw == null) remove(KEY_PLAYLIST_EQ_PREFIX + playlistId) else putString(KEY_PLAYLIST_EQ_PREFIX + playlistId, raw)
        }
    }

    // ---------------- 单曲指定的均衡器（优先级最高） ----------------

    fun trackEq(trackId: Long): PlaylistEq = PlaylistEq.decode(prefs.getString(KEY_TRACK_EQ_PREFIX + trackId, null))

    fun setTrackEq(trackId: Long, eq: PlaylistEq) {
        prefs.edit {
            val raw = eq.encode()
            if (raw == null) remove(KEY_TRACK_EQ_PREFIX + trackId) else putString(KEY_TRACK_EQ_PREFIX + trackId, raw)
        }
    }

    // ---------------- 均衡器 ----------------

    var eqEnabled: Boolean
        get() = prefs.getBoolean(KEY_EQ_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_EQ_ENABLED, value) }

    /** 预设序号；-1 表示自定义 */
    var eqPreset: Int
        get() = prefs.getInt(KEY_EQ_PRESET, -1)
        set(value) = prefs.edit { putInt(KEY_EQ_PRESET, value) }

    /** 自定义各频段增益（毫分贝），逗号分隔 */
    var eqBandLevels: List<Int>
        get() = prefs.getString(KEY_EQ_BANDS, null)
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?: emptyList()
        set(value) = prefs.edit { putString(KEY_EQ_BANDS, value.joinToString(",")) }

    /** 低音增强强度 0–1000 */
    var bassStrength: Int
        get() = prefs.getInt(KEY_BASS_STRENGTH, 0)
        set(value) = prefs.edit { putInt(KEY_BASS_STRENGTH, value) }

    companion object {
        const val NONE = -1L

        const val THEME_SYSTEM = 0
        const val THEME_LIGHT = 1
        const val THEME_DARK = 2

        /** 当前扫描规则版本：0.0.1 = 1，0.0.2（乱码修复、文件名解析）= 2 */
        const val SCAN_RULES_VERSION = 3 // 3：系统读不出时长的歌自己读（1.5.8）

        private const val KEY_LAST_TRACK_ID = "last_track_id"
        private const val KEY_LAST_POSITION_MS = "last_position_ms"
        private const val KEY_PLAY_MODE = "play_mode"
        private const val KEY_LAST_QUEUE = "last_queue"
        private const val KEY_HEADSET_AUTOPLAY = "headset_autoplay"
        private const val KEY_BLUETOOTH_WAKE = "bluetooth_wake"
        private const val KEY_WIRED_CONTROL = "wired_control"
        private const val KEY_BLUETOOTH_LYRICS = "bluetooth_lyrics"
        private const val KEY_SPECTRUM = "spectrum_enabled"
        private const val KEY_GRID_PREFIX = "grid_mode_"
        private const val KEY_UPDATE_SERVER = "update_server"
        private const val KEY_AI_INTRO_PROMPT = "ai_intro_prompt"
        private const val KEY_FTP_ONLINE_ONLY = "ftp_online_only"
        private const val KEY_FTP_CACHE_GB = "ftp_cache_gb"
        private const val KEY_SLEEP_CUSTOM_MINUTES = "sleep_custom_minutes"
        private const val KEY_EXTRACT_TARGET = "extract_target"
        private const val KEY_EXTRACT_ARTIST = "extract_artist"
        private const val KEY_EXTRACT_PLAYLIST = "extract_playlist"
        private const val KEY_EXTRACT_COVER = "extract_cover"
        private const val KEY_LAST_SCAN_FOLDER = "last_scan_folder"
        private const val KEY_MIN_TRACK_SECONDS = "min_track_seconds"
        private const val KEY_FULL_STORAGE_SCAN = "full_storage_scan"
        private const val KEY_EXCLUDED_FOLDERS = "excluded_folders"
        private const val KEY_SCAN_RULES_VERSION = "scan_rules_version"
        private const val KEY_SORT_ORDER = "sort_order"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_BG_HINT_DISMISSED = "bg_hint_dismissed"
        private const val KEY_LYRICS_TREE = "lyrics_tree_uri"
        private const val KEY_AUTO_SHOW_LYRICS = "auto_show_lyrics"
        private const val KEY_SHOW_OFFSET_CONTROLS = "show_lyric_offset_controls"
        private const val KEY_KARAOKE = "karaoke_lyrics"
        private const val KEY_SHOW_TAGS = "show_song_tags"
        private const val KEY_DISC_COVER = "disc_cover"
        private const val KEY_KARAOKE_SMART = "karaoke_smart_align"
        private const val KEY_ONLINE_LYRICS = "online_lyrics"
        private const val KEY_LYRICS_SERVER = "lyrics_server"
        private const val KEY_ONLINE_ARTWORK = "online_artwork"
        private const val KEY_LOUDNESS = "loudness_normalize"
        private const val KEY_QUEUE_SOURCE_LABEL = "queue_source_label"
        private const val KEY_QUEUE_SOURCE_PLAYLIST = "queue_source_playlist"
        private const val KEY_TRACK_EQ_PREFIX = "track_eq_"
        private const val KEY_PLAYLIST_EQ_PREFIX = "playlist_eq_"
        private const val KEY_LYRIC_OFFSET_PREFIX = "lyric_offset_"
        private const val KEY_LYRIC_SCALE_PREFIX = "lyric_scale_"
        private const val KEY_LYRIC_ANCHOR_PREFIX = "lyric_anchor_"
        private const val KEY_EQ_ENABLED = "eq_enabled"
        private const val KEY_EQ_PRESET = "eq_preset"
        private const val KEY_EQ_BANDS = "eq_bands"
        private const val KEY_BASS_STRENGTH = "bass_strength"
    }
}
