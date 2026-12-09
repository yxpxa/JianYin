package com.yang.jianyin.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.yang.jianyin.playback.PlayerUiState
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/**
 * 当前播放进度（毫秒）。播放时每 [intervalMs] 刷新一次，暂停时只在切歌、拖动后刷新。
 * 迷你播放条和播放页共用；显示歌词时用更短的间隔，让高亮更跟手。
 */
@Composable
fun rememberPlaybackPosition(
    state: PlayerUiState,
    readPosition: () -> Long,
    intervalMs: Long = 500L,
): Long {
    var positionMs by remember { mutableLongStateOf(0L) }
    // 暂停时拖动进度条、点歌词跳转，也要立刻刷新（seekVersion 变化）
    // 只在界面看得见时刷新：切到后台、锁屏后停止（以前后台也每 0.5 秒读一次，费电）
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.isPlaying, state.currentTrackId, state.seekVersion, intervalMs, lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            do {
                positionMs = readPosition()
                delay(intervalMs)
            } while (state.isPlaying)
        }
    }
    return positionMs
}
