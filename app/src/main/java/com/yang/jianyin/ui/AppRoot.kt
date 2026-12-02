package com.yang.jianyin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yang.jianyin.ui.ai.AiPlaylistScreen
import com.yang.jianyin.ui.components.MiniPlayer
import com.yang.jianyin.ui.components.rememberPlaybackPosition
import com.yang.jianyin.ui.library.HomeScreen
import com.yang.jianyin.ui.player.NowPlayingScreen
import com.yang.jianyin.ui.playlist.PlaylistScreen
import com.yang.jianyin.ui.search.SearchScreen
import com.yang.jianyin.ui.settings.DownloadsScreen
import com.yang.jianyin.ui.settings.DuplicatesScreen
import com.yang.jianyin.ui.settings.EqualizerScreen
import com.yang.jianyin.ui.settings.HelpScreen
import com.yang.jianyin.ui.settings.LegalDoc
import com.yang.jianyin.ui.settings.LegalScreen
import com.yang.jianyin.ui.settings.PodcastCacheScreen
import com.yang.jianyin.ui.settings.SettingsScreen
import com.yang.jianyin.ui.player.QueueSheet
import kotlinx.coroutines.launch
import com.yang.jianyin.ui.player.animationsDisabled
import com.yang.jianyin.ui.ftp.FtpScreen

/** App 里的页面 */
sealed interface Screen {
    data object Home : Screen
    data object Search : Screen
    data object Settings : Screen
    data object Equalizer : Screen
    data object AiPlaylist : Screen
    data object Duplicates : Screen
    data object Help : Screen
    data object PodcastCache : Screen
    data object Ftp : Screen
    data class Legal(val doc: LegalDoc) : Screen
    data class Playlist(val id: Long) : Screen
    /** 已下载的封面和歌词；tab 0 = 封面，1 = 歌词 */
    data class Downloads(val tab: Int) : Screen
}

private fun Screen.encode(): String = when (this) {
    Screen.Home -> "home"
    Screen.Search -> "search"
    Screen.Settings -> "settings"
    Screen.Equalizer -> "equalizer"
    Screen.AiPlaylist -> "ai_playlist"
    Screen.Duplicates -> "duplicates"
    Screen.Help -> "help"
    Screen.PodcastCache -> "podcast_cache"
    Screen.Ftp -> "ftp"
    is Screen.Playlist -> "playlist:$id"
    is Screen.Downloads -> "downloads:$tab"
    is Screen.Legal -> "legal:${doc.name}"
}

private fun decodeScreen(value: String): Screen = when {
    value == "search" -> Screen.Search
    value == "settings" -> Screen.Settings
    value == "equalizer" -> Screen.Equalizer
    value == "ai_playlist" -> Screen.AiPlaylist
    value == "duplicates" -> Screen.Duplicates
    value == "help" -> Screen.Help
    value == "podcast_cache" -> Screen.PodcastCache
    value == "ftp" -> Screen.Ftp
    value.startsWith("legal:") -> LegalDoc.entries.firstOrNull { it.name == value.substringAfter(':') }?.let { Screen.Legal(it) } ?: Screen.Home
    value.startsWith("downloads:") -> Screen.Downloads(value.substringAfter(':').toIntOrNull() ?: 0)
    value.startsWith("playlist:") -> value.substringAfter(':').toLongOrNull()?.let { Screen.Playlist(it) } ?: Screen.Home
    else -> Screen.Home
}

/**
 * 界面根节点。
 * - 页面用一个简单的"返回栈"管理（页面不多，不引入导航库）；旋转屏幕、切换深色模式时会保留
 * - 迷你播放条在每个页面底部都显示
 * - 播放页从底部滑上来盖在所有页面上面
 */
@Composable
fun AppRoot() {
    val vm: MainViewModel = viewModel(factory = MainViewModel.Factory)
    val playerState by vm.playerState.collectAsStateWithLifecycle()

    val backStack: SnapshotStateList<Screen> = rememberSaveable(
        saver = listSaver<SnapshotStateList<Screen>, String>(
            save = { stack -> stack.map { it.encode() } },
            restore = { saved -> mutableStateListOf(*saved.map(::decodeScreen).toTypedArray()) },
        ),
    ) { mutableStateListOf<Screen>(Screen.Home) }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    val stateHolder = rememberSaveableStateHolder()

    fun navigate(screen: Screen) {
        backStack.add(screen)
    }

    fun back() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }

    // 系统返回键/返回手势：先收起播放页，再逐级返回
    BackHandler(enabled = !playerOpen && backStack.size > 1) { back() }
    BackHandler(enabled = playerOpen) { playerOpen = false }

    // 全局提示（Snackbar）
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) {
        vm.messages.collect { message ->
            snackbar.currentSnackbarData?.dismiss()
            launch { snackbar.showSnackbar(message) }
        }
    }

    var showQueue by remember { mutableStateOf(false) }
    if (showQueue) {
        QueueSheet(vm = vm, onDismiss = { showQueue = false })
    }
    val spectrumOn by vm.spectrumEnabled.collectAsStateWithLifecycle()
    val noAnimations = animationsDisabled()
    val miniPlayer: @Composable () -> Unit = {
        if (playerState.hasMedia) {
            val position = rememberPlaybackPosition(playerState, vm::currentPositionMs)
            MiniPlayer(
                state = playerState,
                positionMs = position,
                onOpen = { playerOpen = true },
                onTogglePlay = vm::togglePlay,
                onNext = vm::next,
                onQueue = { showQueue = true },
                spectrum = if (spectrumOn && !noAnimations) vm.spectrum else null,
            )
        }
    }

    Box(Modifier.fillMaxSize()) {
        val top = backStack.last()
        // 每个页面单独保存状态（标签页、滚动位置），返回时恢复
        stateHolder.SaveableStateProvider(top.encode()) {
            when (top) {
                Screen.Home -> HomeScreen(
                    vm = vm,
                    snackbar = snackbar,
                    bottomBar = miniPlayer,
                    onOpenSearch = { navigate(Screen.Search) },
                    onOpenSettings = { navigate(Screen.Settings) },
                    onOpenPlaylist = { id -> navigate(Screen.Playlist(id)) },
                    onOpenAiPlaylist = { navigate(Screen.AiPlaylist) },
                    onOpenFtp = { navigate(Screen.Ftp) },
                )

                Screen.Ftp -> FtpScreen(
                    vm = vm,
                    bottomBar = miniPlayer,
                    onBack = ::back,
                )

                Screen.Search -> SearchScreen(
                    vm = vm,
                    snackbar = snackbar,
                    bottomBar = miniPlayer,
                    onBack = ::back,
                )

                Screen.Settings -> SettingsScreen(
                    vm = vm,
                    snackbar = snackbar,
                    bottomBar = miniPlayer,
                    onBack = ::back,
                    onOpenEqualizer = { navigate(Screen.Equalizer) },
                    onOpenDuplicates = { navigate(Screen.Duplicates) },
                    onOpenHelp = { navigate(Screen.Help) },
                    onOpenDownloads = { tab -> navigate(Screen.Downloads(tab)) },
                    onOpenPodcastCache = { navigate(Screen.PodcastCache) },
                    onOpenLegal = { doc -> navigate(Screen.Legal(doc)) },
                )

                Screen.Equalizer -> EqualizerScreen(
                    vm = vm,
                    snackbar = snackbar,
                    bottomBar = miniPlayer,
                    onBack = ::back,
                )

                Screen.Duplicates -> DuplicatesScreen(
                    vm = vm,
                    snackbar = snackbar,
                    bottomBar = miniPlayer,
                    onBack = ::back,
                )

                is Screen.Downloads -> DownloadsScreen(
                    vm = vm,
                    initialTab = top.tab,
                    snackbar = snackbar,
                    bottomBar = miniPlayer,
                    onBack = ::back,
                )

                Screen.PodcastCache -> PodcastCacheScreen(
                    vm = vm,
                    snackbar = snackbar,
                    bottomBar = miniPlayer,
                    onBack = ::back,
                )

                is Screen.Legal -> LegalScreen(
                    doc = top.doc,
                    snackbar = snackbar,
                    bottomBar = miniPlayer,
                    onBack = ::back,
                )

                Screen.Help -> HelpScreen(
                    snackbar = snackbar,
                    bottomBar = miniPlayer,
                    onBack = ::back,
                )

                Screen.AiPlaylist -> AiPlaylistScreen(
                    vm = vm,
                    snackbar = snackbar,
                    bottomBar = miniPlayer,
                    onBack = ::back,
                )

                is Screen.Playlist -> PlaylistScreen(
                    playlistId = top.id,
                    vm = vm,
                    snackbar = snackbar,
                    bottomBar = miniPlayer,
                    onBack = ::back,
                )
            }
        }

        AnimatedVisibility(
            visible = playerOpen,
            enter = slideInVertically { fullHeight -> fullHeight },
            exit = slideOutVertically { fullHeight -> fullHeight },
        ) {
            NowPlayingScreen(
                vm = vm,
                onClose = { playerOpen = false },
                onOpenLyricsSettings = {
                    playerOpen = false
                    if (backStack.last() != Screen.Settings) navigate(Screen.Settings)
                },
                onOpenPlaylist = { id ->
                    playerOpen = false
                    if (backStack.last() != Screen.Playlist(id)) navigate(Screen.Playlist(id))
                },
            )
        }

        // 播放页盖在最上层，它自己的提示（如切换播放模式、对齐歌词）要显示在播放页上面
        if (playerOpen) {
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 140.dp),
            )
        }
    }
}
