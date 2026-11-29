package com.yang.jianyin.playback

import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * 睡眠定时结束后自动退出：定时停止播放后，如果 [IDLE_MS]（5 分钟）内没有再播放、
 * 也没有打开简音的界面，就保存进度并结束进程，不让播放服务常驻后台影响手机休眠和耗电。
 * 下次打开简音会恢复上次的歌、进度和播放队列。
 */
class AutoExit(
    private val scope: CoroutineScope,
    private val isPlaying: () -> Boolean,
    private val isPodcastActive: () -> Boolean,
    private val isUiVisible: () -> Boolean,
    private val saveState: () -> Unit,
) {
    private var job: Job? = null

    private val _exitRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** 通知界面（如果还在）关闭自己 */
    val exitRequests: SharedFlow<Unit> = _exitRequests.asSharedFlow()

    /** 睡眠定时刚停止播放：开始倒计时 */
    fun arm() {
        job?.cancel()
        job = scope.launch {
            delay(IDLE_MS)
            if (isPlaying() || isPodcastActive() || isUiVisible()) return@launch
            saveState()
            // 通知播放服务停止、界面关闭、断开播放连接；服务正常结束后再结束进程，
            // 免得系统把"被杀掉的前台服务"当成崩溃又重新拉起来
            _exitRequests.tryEmit(Unit)
            delay(1500)
            Process.killProcess(Process.myPid())
        }
    }

    /** 重新开始播放或打开了界面：取消倒计时 */
    fun disarm() {
        job?.cancel()
        job = null
    }

    companion object {
        const val IDLE_MS = 5 * 60_000L
    }
}
