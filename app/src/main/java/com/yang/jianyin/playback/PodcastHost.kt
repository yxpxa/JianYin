package com.yang.jianyin.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.yang.jianyin.ai.AiPodcast
import com.yang.jianyin.ai.PODCAST_NAME
import com.yang.jianyin.ai.PodcastFrequency
import com.yang.jianyin.ai.PodcastPrep
import com.yang.jianyin.ai.PodcastStatus
import com.yang.jianyin.data.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * 在播放服务里播放 AI 播客。
 *
 * 自动播放（先播客、后音乐）：
 * 1. 切到新歌时，如果这首的播客已经准备好（通常是上一首播放时提前生成的），先暂停音乐、播主播
 * 2. 主播快说完时（最后 [OVERLAP_MS]）音乐从头以较小音量进来，和主播的结尾搭接；说完音乐恢复正常音量
 * 3. 没准备好：音乐最多停 [HOLD_MS] 等一下；还没好就直接放音乐，这首不插播（生成在后台继续，存起来下次用）
 *    —— 不会出现"先放音乐、中途再插播"
 * 4. 连续生成失败（网络问题）由 AiPodcast 计数并自动关闭
 *
 * 手动"讲讲这首歌"：在当前进度叠播，音乐调小。
 * 播客途中按播放键：音乐立即进来（调小），主播继续说完；点"跳过"立即停止并恢复音乐。
 */
@OptIn(UnstableApi::class)
class PodcastHost(
    context: Context,
    private val main: Player,
    private val podcast: AiPodcast,
    private val loudness: LoudnessNormalizer,
    private val tracks: () -> List<Track>,
    private val scope: CoroutineScope,
    /** 睡眠定时"播完本首停止"正在等这首播完：自动切到下一首时不插播 */
    private val stopAfterCurrentPending: () -> Boolean = { false },
) {
    private val voice: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .build(),
            /* handleAudioFocus = */ false, // 音频焦点由音乐播放器负责
        )
        .build()

    private enum class Mode {
        NONE,
        /** 音乐暂停着，等播客生成 */
        HOLD,
        /** 音乐暂停着，主播在说（先播客后音乐） */
        INTRO,
        /** 主播和音乐同时（音乐调小） */
        OVERLAY,
    }

    private var mode = Mode.NONE

    /** 正在等待或播放播客（音乐可能被我们暂停着） */
    val isActive: Boolean get() = mode != Mode.NONE
    private var playingFor: Long? = null

    /** 音乐是我们暂停的（结束时要负责恢复） */
    private var heldByUs = false

    /** 正在由我们恢复音乐（区分用户自己按的播放键） */
    private var resumingByUs = false

    private var waitJob: Job? = null
    private var overlapJob: Job? = null
    private var prefetchJob: Job? = null
    private var commandJob: Job? = null

    /** 已经决定过要不要播的歌曲 id */
    private var decidedFor: Long? = null

    /** 距离上次播出过了几首（控制"每 3 首一次"） */
    private var songsSinceLast = Int.MAX_VALUE / 2

    private val mainListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return // 单曲循环不重复讲
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && stopAfterCurrentPending()) {
                // 睡眠定时要在这里停：不能插播，更不能在主播说完后把音乐恢复起来
                stopForSleep()
                return
            }
            onTrackStart(mediaItem?.mediaId?.toLongOrNull())
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val ours = resumingByUs
            resumingByUs = false
            when (mode) {
                Mode.HOLD -> if (isPlaying && !ours) {
                    // 等待生成时用户自己按了播放：不等了，这首不插播
                    waitJob?.cancel()
                    heldByUs = false
                    finish()
                }
                Mode.INTRO -> if (isPlaying && !ours) {
                    // 主播说着用户按了播放：音乐调小进来，主播继续说完
                    heldByUs = false
                    overlapJob?.cancel()
                    loudness.setDuck(DUCK_LEVEL)
                    mode = Mode.OVERLAY
                }
                Mode.OVERLAY -> voice.playWhenReady = isPlaying
                Mode.NONE -> Unit
            }
            // 恢复上次播放、切歌时没在播放：等真正开始播放时再决定（避免没听也去生成）
            if (isPlaying && mode == Mode.NONE) {
                val id = currentId()
                if (id != null && decidedFor != id) decide(id)
            }
        }
    }

    private val voiceListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) finish()
        }

        override fun onPlayerError(error: PlaybackException) {
            finish()
        }
    }

    fun start() {
        main.addListener(mainListener)
        voice.addListener(voiceListener)
        commandJob = scope.launch {
            podcast.commands.collect { cmd ->
                when (cmd) {
                    is AiPodcast.Command.PlayNow -> playNow(cmd.trackId)
                    AiPodcast.Command.Skip -> {
                        waitJob?.cancel()
                        finish()
                    }
                }
            }
        }
    }

    /**
     * 睡眠定时停止播放：停掉主播，不恢复音乐。
     * 这首记为"已决定"，之后用户手动接着播也不再插播。
     */
    fun stopForSleep() {
        waitJob?.cancel()
        prefetchJob?.cancel()
        heldByUs = false
        finish()
        decidedFor = currentId()
    }

    fun release() {
        commandJob?.cancel()
        waitJob?.cancel()
        overlapJob?.cancel()
        prefetchJob?.cancel()
        main.removeListener(mainListener)
        finish()
        voice.release()
    }

    private fun currentId(): Long? = main.currentMediaItem?.mediaId?.toLongOrNull()

    /** FTP 歌曲（负数 id）也能讲 */
    private fun trackOf(id: Long): Track? = tracks().firstOrNull { it.id == id } ?: remoteTrack(id)

    /** 由 PlaybackService 设置：按 id 查 FTP 歌曲 */
    @Volatile
    var remoteTrack: (Long) -> Track? = { null }

    /** 切歌：停掉上一首的播客；正在播放就决定这首要不要播 */
    private fun onTrackStart(id: Long?) {
        waitJob?.cancel()
        prefetchJob?.cancel()
        finish()
        decidedFor = null
        if (id != null && main.playWhenReady) decide(id)
    }

    private fun decide(id: Long) {
        decidedFor = id
        if (!podcast.canRun) return
        schedulePrefetch(id)
        if (main.currentPosition > MAX_START_MS) return // 从中间接着播的，不插播
        val cfg = podcast.settings.config.value
        if (cfg.frequency == PodcastFrequency.MANUAL) return
        val track = trackOf(id) ?: return
        if (track.durationMs in 1 until MIN_SONG_MS) return // 太短的歌不播
        if (podcast.isMuted(id)) return // 这首歌设置了"不播 AI 播客"（不计入频率）
        if (track.spoken) return // 有声内容（讲解、朗读等）不插播

        songsSinceLast++
        if (songsSinceLast < cfg.frequency.every) return

        val pending = podcast.prepareAsync(track)
        if (pending.isCompleted) {
            // 已经准备好（提前生成或缓存）：直接先播客（scope 是 Main.immediate，这里会立即执行）
            waitJob = scope.launch { onPrepared(id, pending.await()) }
            return
        }
        // 还没好：音乐先停一小会儿等它
        mode = Mode.HOLD
        hold()
        podcast.setStatus(PodcastStatus.Preparing(id))
        waitJob = scope.launch {
            val result = withTimeoutOrNull(HOLD_MS) { pending.await() }
            if (currentId() != id || mode != Mode.HOLD) return@launch
            if (result is PodcastPrep.Ready) {
                onPrepared(id, result)
            } else {
                // 没等到 / 不需要讲 / 失败：放音乐，这首不插播（失败次数由 AiPodcast 统计）
                finish()
            }
        }
    }

    private fun onPrepared(id: Long, result: PodcastPrep?) {
        when (result) {
            is PodcastPrep.Ready -> {
                songsSinceLast = 0
                playIntro(result.file, id)
            }
            else -> finish() // NotNeeded：AI 判断这首不插播，下一首照常
        }
    }

    /** 当前歌播了一会儿（说明不是在快速切歌），提前生成下一首要播的 */
    private fun schedulePrefetch(songId: Long) {
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            delay(PREFETCH_AFTER_MS)
            if (currentId() != songId || !podcast.canRun) return@launch
            val cfg = podcast.settings.config.value
            if (cfg.frequency == PodcastFrequency.MANUAL) return@launch
            val nextCount = if (songsSinceLast == 0) 1 else songsSinceLast + 1
            if (nextCount < cfg.frequency.every) return@launch
            val index = main.nextMediaItemIndex
            if (index == C.INDEX_UNSET) return@launch
            val nextId = main.getMediaItemAt(index).mediaId.toLongOrNull() ?: return@launch
            val next = trackOf(nextId) ?: return@launch
            if (next.durationMs in 1 until MIN_SONG_MS) return@launch
            if (podcast.isMuted(nextId)) return@launch
            if (next.spoken) return@launch
            podcast.prepareAsync(next)
        }
    }

    /** 手动"讲讲这首歌"：在当前进度叠播，音乐调小 */
    private fun playNow(id: Long) {
        if (currentId() != id) return
        val track = trackOf(id) ?: return
        waitJob?.cancel()
        finish()
        podcast.setStatus(PodcastStatus.Preparing(id))
        waitJob = scope.launch {
            var result = withTimeoutOrNull(MANUAL_WAIT_MS) { podcast.prepareAsync(track, force = true).await() }
            // 刚好碰上自动模式正在生成、AI 判断"不需要讲"：手动要求时再强制生成一次
            if (result == PodcastPrep.NotNeeded) {
                result = withTimeoutOrNull(MANUAL_WAIT_MS) { podcast.prepareAsync(track, force = true).await() }
            }
            if (currentId() != id) return@launch
            if (result !is PodcastPrep.Ready) {
                podcast.setStatus(PodcastStatus.Idle)
                podcast.message("$PODCAST_NAME 生成失败：${podcast.lastError ?: "等待超时，请检查网络"}")
                return@launch
            }
            songsSinceLast = 0
            playingFor = id
            mode = Mode.OVERLAY
            loudness.setDuck(DUCK_LEVEL)
            startVoice(result.file, playWhenReady = true)
            podcast.setStatus(PodcastStatus.Playing(id))
        }
    }

    /** 先播客：音乐停在开头，主播说完（快说完时）再进音乐 */
    private fun playIntro(file: File, id: Long) {
        playingFor = id
        mode = Mode.INTRO
        hold()
        if (main.currentPosition > 0) main.seekTo(0)
        startVoice(file, playWhenReady = true)
        podcast.setStatus(PodcastStatus.Playing(id))
        overlapJob?.cancel()
        overlapJob = scope.launch {
            while (mode == Mode.INTRO && playingFor == id) {
                delay(200)
                val duration = voice.duration
                if (duration == C.TIME_UNSET || duration <= 0) continue
                if (duration - voice.currentPosition <= OVERLAP_MS) {
                    // 搭接：主播最后几秒，音乐小声进来
                    loudness.setDuck(DUCK_LEVEL)
                    mode = Mode.OVERLAY
                    resumeMusic()
                    break
                }
            }
        }
    }

    private fun startVoice(file: File, playWhenReady: Boolean) {
        voice.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        voice.volume = 1f
        voice.prepare()
        voice.playWhenReady = playWhenReady
    }

    /** 暂停音乐（我们负责之后恢复） */
    private fun hold() {
        if (main.playWhenReady) {
            heldByUs = true
            main.pause()
        }
    }

    /** 恢复我们暂停的音乐 */
    private fun resumeMusic() {
        if (heldByUs) {
            heldByUs = false
            resumingByUs = true
            main.play()
        }
    }

    /** 结束播客：停掉主播、恢复音乐和音量 */
    private fun finish() {
        overlapJob?.cancel()
        val wasActive = mode != Mode.NONE || playingFor != null
        mode = Mode.NONE
        playingFor = null
        voice.stop()
        voice.clearMediaItems()
        resumeMusic()
        if (wasActive) loudness.setDuck(1f)
        if (podcast.status.value !is PodcastStatus.Idle) podcast.setStatus(PodcastStatus.Idle)
    }

    companion object {
        /** 搭接和手动叠播时，音乐压到原来的 30% */
        private const val DUCK_LEVEL = 0.3f
        /** 主播最后这几秒音乐进来 */
        private const val OVERLAP_MS = 3_000L
        /** 没准备好时，音乐最多停这么久等它 */
        private const val HOLD_MS = 3_000L
        /** 手动播放：最多等这么久 */
        private const val MANUAL_WAIT_MS = 90_000L
        /** 歌曲已经播过这么久（从中间接着播）就不插播 */
        private const val MAX_START_MS = 5_000L
        private const val MIN_SONG_MS = 90_000L
        private const val PREFETCH_AFTER_MS = 30_000L
    }
}
