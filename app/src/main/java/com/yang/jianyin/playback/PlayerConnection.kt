package com.yang.jianyin.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.yang.jianyin.data.Track
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asStateFlow

/** 界面需要知道的播放状态 */
data class PlayerUiState(
    val hasMedia: Boolean = false,
    val currentTrackId: Long? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val isPlaying: Boolean = false,
    val durationMs: Long = 0L,
    val playMode: PlayMode = PlayMode.LIST_LOOP,
    /** 每次跳转进度（拖动、点歌词、切歌）+1；暂停时进度条据此刷新 */
    val seekVersion: Int = 0,
)

/** 播放队列（按实际播放顺序；随机模式下是随机后的顺序） */
data class QueueState(
    /** (播放器里的位置, 歌曲 id)，按播放顺序 */
    val items: List<Pair<Int, Long>> = emptyList(),
    /** 当前播放的歌在播放器里的位置 */
    val currentIndex: Int = -1,
    val shuffled: Boolean = false,
)

/**
 * 界面与后台播放服务之间的桥梁（封装 Media3 的 MediaController）。
 * 界面只调用这里的方法，不直接操作播放器；以后加播放模式、睡眠定时等也都在这里扩展。
 */
class PlayerConnection(private val context: Context) {

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _queue = MutableStateFlow(QueueState())
    /** 播放队列（播放页"播放队列"用） */
    val queue: StateFlow<QueueState> = _queue.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    /** 连接建立前发出的操作先排队，连上后按顺序执行 */
    private val pending = ArrayList<(MediaController) -> Unit>()

    /**
     * "播完当前歌曲后停止"：为 true 时，下一次自动切歌（或单曲循环重新开始）时暂停。
     * 由睡眠定时器设置；触发后自动复位并回调 [onStoppedAfterCurrent]。
     */
    var stopAfterCurrent: Boolean = false
    var onStoppedAfterCurrent: (() -> Unit)? = null

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** 播放出错的提示（文件被删除、格式损坏等），界面弹出提示 */
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private var seekVersion = 0

    /** 连续出错的次数：一直出错（比如整个列表的文件都没了）时停止跳过，避免死循环 */
    private var consecutiveErrors = 0

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            sync(player)
            if (events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                )
            ) {
                syncQueue(player)
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            seekVersion++
            controller?.let { sync(it) }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) consecutiveErrors = 0 // 正常播起来了
        }

        /** 这首放不了（文件被删除/移动、格式损坏）：提示并自动跳到下一首 */
        override fun onPlayerError(error: PlaybackException) {
            val c = controller ?: return
            val title = c.currentMediaItem?.mediaMetadata?.title?.toString() ?: "这首歌"
            // FTP 歌曲（负数 id）多半是网络问题，不是文件坏了
            val remote = (c.currentMediaItem?.mediaId?.toLongOrNull() ?: 0L) < 0
            val network = remote || error.errorCode in PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED..PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
            val reason = if (network) "连不上 FTP 服务器或网络中断" else "文件可能已被删除或损坏"
            consecutiveErrors++
            if (consecutiveErrors <= MAX_CONSECUTIVE_ERRORS && c.mediaItemCount > 1) {
                _errors.tryEmit("无法播放「$title」（$reason），已跳到下一首")
                if (c.hasNextMediaItem()) c.seekToNextMediaItem() else c.seekToDefaultPosition(0)
                c.prepare()
                c.play()
            } else {
                _errors.tryEmit(
                    if (network) "无法播放「$title」：$reason，请检查网络和服务器后再试"
                    else "无法播放「$title」，$reason。可以在设置里重新扫描",
                )
                consecutiveErrors = 0
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val automatic = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            if (stopAfterCurrent && automatic) {
                stopAfterCurrent = false
                controller?.pause()
                onStoppedAfterCurrent?.invoke()
            }
        }
    }

    fun connect() {
        if (controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                val c = runCatching { future.get() }.getOrNull()
                if (c == null) {
                    controllerFuture = null // 连接失败，下次操作时重试
                    return@addListener
                }
                controller = c
                c.addListener(listener)
                sync(c)
                syncQueue(c)
                val queued = pending.toList()
                pending.clear()
                queued.forEach { it(c) }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    /** 断开和播放服务的连接（自动退出时用，没有连接后服务才能被系统销毁） */
    fun disconnect() {
        controller?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        pending.clear()
    }

    private fun withController(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null) {
            block(c)
        } else {
            pending += block
            connect()
        }
    }

    /** 以 tracks 为播放列表，从第 startIndex 首开始播放 */
    fun playQueue(tracks: List<Track>, startIndex: Int) = withController { c ->
        if (tracks.isEmpty()) return@withController
        c.setMediaItems(tracks.map { it.toMediaItem() }, startIndex.coerceIn(tracks.indices), 0L)
        c.prepare()
        c.play()
    }

    /** 恢复上次的播放位置（只准备，不自动播放）。如果后台已经在播，就不打扰。 */
    fun restore(tracks: List<Track>, index: Int, positionMs: Long) = withController { c ->
        if (c.mediaItemCount > 0 || tracks.isEmpty()) return@withController
        c.setMediaItems(tracks.map { it.toMediaItem() }, index.coerceIn(tracks.indices), positionMs)
        c.prepare()
    }

    fun togglePlayPause() = withController { c ->
        if (c.isPlaying) {
            c.pause()
        } else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    /**
     * 下一首。单曲循环模式下播放器认为"最后一首没有下一首"，
     * 这里手动回到第一首，保证按"下一首"总能切歌。
     */
    fun next() = withController { c ->
        when {
            c.hasNextMediaItem() -> c.seekToNextMediaItem()
            c.mediaItemCount > 0 -> c.seekToDefaultPosition(0)
        }
    }

    /** 上一首：播放超过 3 秒时先回到本首开头（和大多数播放器一致） */
    fun previous() = withController { it.seekToPrevious() }

    /**
     * 歌曲信息改了：更新播放列表里这首歌的显示信息（通知栏、播放页）。
     * 只改信息不改播放地址，正在播放的不会中断。
     */
    fun updateTrack(track: Track) = withController { c ->
        for (i in 0 until c.mediaItemCount) {
            if (c.getMediaItemAt(i).mediaId == track.id.toString()) {
                c.replaceMediaItem(i, track.toMediaItem())
            }
        }
    }

    // ---------------- 播放队列 ----------------

    /** 跳到队列里的某一首（播放器位置）并播放 */
    fun playQueueItem(index: Int) = withController { c ->
        if (index !in 0 until c.mediaItemCount) return@withController
        c.seekToDefaultPosition(index)
        c.prepare()
        c.play()
    }

    /** 从队列里移除（播放器位置） */
    fun removeQueueItem(index: Int) = withController { c ->
        if (index in 0 until c.mediaItemCount) c.removeMediaItem(index)
    }

    /** 在队列里移动（播放器位置，顺序播放时用） */
    fun moveQueueItem(from: Int, to: Int) = withController { c ->
        val n = c.mediaItemCount
        if (from in 0 until n && to in 0 until n && from != to) c.moveMediaItem(from, to)
    }

    /** 下一首播放：插到当前这首后面（已在队列里的先移过去） */
    fun playNext(track: Track) = withController { c ->
        if (c.mediaItemCount == 0) {
            c.setMediaItems(listOf(track.toMediaItem()))
            c.prepare()
            c.play()
            return@withController
        }
        val current = c.currentMediaItemIndex
        val existing = (0 until c.mediaItemCount).firstOrNull { c.getMediaItemAt(it).mediaId == track.id.toString() }
        when {
            existing == current -> Unit
            existing != null -> c.moveMediaItem(existing, if (existing < current) current else current + 1)
            else -> c.addMediaItem(current + 1, track.toMediaItem())
        }
    }

    /** 加到队列末尾（已经在队列里就不重复加） */
    fun addToQueue(track: Track) = withController { c ->
        val exists = (0 until c.mediaItemCount).any { c.getMediaItemAt(it).mediaId == track.id.toString() }
        if (!exists) {
            c.addMediaItem(track.toMediaItem())
            if (c.mediaItemCount == 1) c.prepare()
        }
    }

    /**
     * 正在播放的歌单改了：把播放队列同步成新的歌单，正在播放的这首不中断。
     * - 从歌单删掉的歌移出队列（正在播放的那首除外，播完再说）
     * - 新加进歌单的歌按歌单顺序插进队列
     * - 歌单排序变了，队列跟着调整（随机模式下不调，反正是随机顺序）
     * - "下一首播放""添加到播放队列"手动加进来的其他歌保留
     * @param oldIds 改之前歌单里的歌，用来判断哪些是"从歌单删掉的"
     */
    fun syncWithList(target: List<Track>, oldIds: Set<Long>) = withController { c ->
        if (c.mediaItemCount == 0) return@withController
        val targetIds = target.map { it.id }
        val targetSet = targetIds.toSet()
        fun idAt(i: Int): Long? = c.getMediaItemAt(i).mediaId.toLongOrNull()
        fun queueIds(): List<Long?> = (0 until c.mediaItemCount).map(::idAt)

        // 1. 移除从歌单删掉的
        for (i in c.mediaItemCount - 1 downTo 0) {
            val id = idAt(i) ?: continue
            if (id in oldIds && id !in targetSet && i != c.currentMediaItemIndex) c.removeMediaItem(i)
        }

        // 2. 插入新加的：放在歌单里前一首的后面；前面都不在队列里就放在下一首的前面；都没有就加到末尾
        val byId = target.associateBy { it.id }
        targetIds.forEachIndexed { k, id ->
            val ids = queueIds()
            if (id in ids) return@forEachIndexed
            val prev = (k - 1 downTo 0).firstNotNullOfOrNull { j -> ids.indexOf(targetIds[j]).takeIf { it >= 0 } }
            val next = (k + 1 until targetIds.size).firstNotNullOfOrNull { j -> ids.indexOf(targetIds[j]).takeIf { it >= 0 } }
            val at = when {
                prev != null -> prev + 1
                next != null -> next
                else -> c.mediaItemCount
            }
            c.addMediaItem(at, byId.getValue(id).toMediaItem())
        }

        // 3. 顺序播放时，队列里歌单的歌按歌单顺序排列（只在它们原来占的位置之间调换）
        if (!c.shuffleModeEnabled) {
            targetIds.forEachIndexed { k, id ->
                val ids = queueIds()
                val positions = ids.indices.filter { ids[it] in targetSet }
                val pos = positions.getOrNull(k) ?: return@forEachIndexed
                if (ids[pos] != id) {
                    val from = ids.indexOf(id)
                    if (from > pos) c.moveMediaItem(from, pos)
                }
            }
        }
    }

    private fun syncQueue(p: Player) {
        val timeline = p.currentTimeline
        val shuffled = p.shuffleModeEnabled
        val items = ArrayList<Pair<Int, Long>>(p.mediaItemCount)
        if (!timeline.isEmpty) {
            // 按实际播放顺序遍历（随机模式下是随机顺序）
            var i = timeline.getFirstWindowIndex(shuffled)
            var guard = 0
            while (i != C.INDEX_UNSET && guard < p.mediaItemCount) {
                p.getMediaItemAt(i).mediaId.toLongOrNull()?.let { items += i to it }
                i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, shuffled)
                guard++
            }
        }
        _queue.value = QueueState(items, p.currentMediaItemIndex, shuffled)
    }

    /** 拖动进度条后跳转 */
    fun seekTo(positionMs: Long) = withController { it.seekTo(positionMs.coerceAtLeast(0L)) }

    /** 切换播放模式（服务端会自动保存） */
    fun setPlayMode(mode: PlayMode) = withController { mode.applyTo(it) }

    fun pause() = withController { it.pause() }

    /**
     * 音量在 [durationMs] 内逐渐降到 0，然后暂停，再把音量恢复（下次播放是正常音量）。
     * 睡眠定时器到时间时使用，避免声音突然中断把人吵醒。
     */
    suspend fun fadeOutAndPause(durationMs: Long) {
        val c = controller ?: return
        val start = c.volume.takeIf { it > 0f } ?: 1f
        try {
            if (c.isPlaying) {
                val steps = 20
                for (i in 1..steps) {
                    c.volume = start * (1f - i.toFloat() / steps)
                    delay(durationMs / steps)
                }
            }
            c.pause()
        } finally {
            // 无论正常结束还是中途取消了定时，都把音量恢复，避免之后声音变小
            c.volume = start
        }
    }

    /** 当前播放进度（毫秒），界面定时读取来刷新进度条 */
    fun currentPositionMs(): Long = controller?.currentPosition ?: 0L

    private fun sync(p: Player) {
        val item = p.currentMediaItem
        val duration = p.duration
        _state.value = PlayerUiState(
            hasMedia = p.mediaItemCount > 0,
            currentTrackId = item?.mediaId?.toLongOrNull(),
            title = item?.mediaMetadata?.title?.toString(),
            artist = item?.mediaMetadata?.artist?.toString(),
            album = item?.mediaMetadata?.albumTitle?.toString(),
            isPlaying = p.isPlaying,
            durationMs = if (duration == C.TIME_UNSET || duration < 0) 0L else duration,
            playMode = PlayMode.of(p),
            seekVersion = seekVersion,
        )
    }

    companion object {
        private const val MAX_CONSECUTIVE_ERRORS = 5
    }
}
