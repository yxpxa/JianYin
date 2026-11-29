package com.yang.jianyin.playback

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 睡眠定时器状态 */
data class SleepTimerState(
    /** 到点时间（SystemClock.elapsedRealtime），null 表示没有按时间定时 */
    val endAtElapsed: Long? = null,
    /** 播完当前歌曲后停止 */
    val stopAfterCurrent: Boolean = false,
) {
    val active: Boolean get() = endAtElapsed != null || stopAfterCurrent

    /** 剩余毫秒数 */
    fun remainingMs(): Long =
        endAtElapsed?.let { (it - SystemClock.elapsedRealtime()).coerceAtLeast(0L) } ?: 0L
}

/**
 * 睡眠定时器：到时间后用 10 秒把音量渐弱再暂停；或者"播完当前歌曲后停止"。
 * 运行在 App 进程里，界面关掉后照样生效（播放服务和它在同一个进程）。
 */
class SleepTimer(
    private val player: PlayerConnection,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(SleepTimerState())
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    private var job: Job? = null

    /** 定时到点、已经停止播放时回调（用来安排自动退出） */
    var onFinished: (() -> Unit)? = null

    init {
        player.onStoppedAfterCurrent = {
            _state.value = SleepTimerState()
            onFinished?.invoke()
        }
    }

    /** [minutes] 分钟后停止播放 */
    fun start(minutes: Int) {
        cancel()
        val totalMs = minutes * 60_000L
        _state.value = SleepTimerState(endAtElapsed = SystemClock.elapsedRealtime() + totalMs)
        job = scope.launch {
            delay((totalMs - FADE_MS).coerceAtLeast(0L))
            player.fadeOutAndPause(FADE_MS)
            _state.value = SleepTimerState()
            onFinished?.invoke()
        }
    }

    /** 当前这首播完后停止 */
    fun stopAfterCurrentSong() {
        cancel()
        player.stopAfterCurrent = true
        _state.value = SleepTimerState(stopAfterCurrent = true)
    }

    fun cancel() {
        job?.cancel()
        job = null
        player.stopAfterCurrent = false
        _state.value = SleepTimerState()
    }

    companion object {
        private const val FADE_MS = 10_000L

        /** 定时选项（分钟） */
        val OPTIONS = listOf(15, 30, 45, 60, 90)
    }
}
