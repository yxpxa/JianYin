package com.yang.jianyin.ui.playlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.R
import com.yang.jianyin.data.Track
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.ConfirmDialog
import com.yang.jianyin.ui.components.EmptyState
import com.yang.jianyin.ui.components.TextInputDialog
import com.yang.jianyin.ui.components.TrackList
import com.yang.jianyin.data.QueueSource
import com.yang.jianyin.ui.components.playAllHeader
import com.yang.jianyin.ui.components.PlaylistEqDialog
import com.yang.jianyin.ui.components.AppMenuItem

/** 歌单详情；右上角"调整顺序"进入拖动排序模式 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistScreen(
    playlistId: Long,
    vm: MainViewModel,
    snackbar: SnackbarHostState,
    bottomBar: @Composable () -> Unit,
    onBack: () -> Unit,
) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val version by vm.playlistVersion.collectAsStateWithLifecycle()
    val trackMap by vm.trackMap.collectAsStateWithLifecycle()
    val summary = playlists.firstOrNull { it.id == playlistId }
    val source = QueueSource.playlist(playlistId, summary?.name ?: "歌单")

    val tracks by produceState(initialValue = emptyList<Track>(), playlistId, version, trackMap) {
        value = vm.playlistTracks(playlistId)
    }

    var menuOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var eqOpen by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    // ---- 排序模式：在副本上拖动，点"完成"才保存 ----
    var reordering by remember { mutableStateOf(false) }
    // 歌单详情的列表/宫格（所有歌单共用一个设置）
    val grid by vm.gridMode("playlist_detail").collectAsStateWithLifecycle()
    val reorderList = remember { mutableStateListOf<Track>() }

    fun startReorder() {
        reorderList.clear()
        reorderList.addAll(tracks)
        reordering = true
    }

    fun finishReorder() {
        vm.reorderPlaylist(playlistId, reorderList.map { it.id })
        reordering = false
    }

    // 排序模式下按返回 = 取消排序（不退出页面）
    BackHandler(enabled = reordering) { reordering = false }

    Scaffold(
        topBar = {
            if (reordering) {
                TopAppBar(
                    title = { Text("调整顺序") },
                    navigationIcon = {
                        IconButton(onClick = { reordering = false }) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = "取消")
                        }
                    },
                    actions = {
                        TextButton(onClick = ::finishReorder) { Text("完成") }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text(summary?.name ?: "歌单", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回")
                        }
                    },
                    actions = {
                        IconButton(onClick = ::startReorder, enabled = tracks.size > 1) {
                            Icon(painterResource(R.drawable.ic_swap_vert), contentDescription = "调整顺序")
                        }
                        Box {
                            IconButton(onClick = { menuOpen = true }, enabled = summary != null) {
                                Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "更多")
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                AppMenuItem(
                                    text = { Text("调整顺序") },
                                    enabled = tracks.size > 1,
                                    onClick = { menuOpen = false; startReorder() },
                                )
                                AppMenuItem(text = { Text("重命名") }, onClick = { menuOpen = false; renaming = true })
                                AppMenuItem(text = { Text("均衡器") }, onClick = { menuOpen = false; eqOpen = true })
                                AppMenuItem(
                                    text = { Text(if (summary?.hiddenInLibrary == true) "在歌曲库中显示" else "在歌曲库中隐藏") },
                                    onClick = {
                                        menuOpen = false
                                        summary?.let { vm.setPlaylistHidden(it.id, !it.hiddenInLibrary) }
                                    },
                                )
                                AppMenuItem(text = { Text("删除歌单") }, onClick = { menuOpen = false; deleting = true })
                            }
                        }
                    },
                )
            }
        },
        bottomBar = { if (!reordering) bottomBar() },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            reordering -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                Text(
                    "长按歌曲后上下拖动",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                ReorderableTrackList(items = reorderList)
            }

            tracks.isEmpty() -> EmptyState(
                padding = padding,
                title = "歌单还是空的",
                message = "在歌曲的 ⋮ 菜单里选择\"添加到歌单\"",
            )

            else -> TrackList(
                tracks = tracks,
                vm = vm,
                contentPadding = padding,
                source = source,
                grid = grid,
                header = {
                    playAllHeader(tracks.size, grid = grid, onGridChange = { vm.setGridMode("playlist_detail", it) }) {
                        vm.playAll(tracks, source)
                    }
                },
                extraMenuItems = { track, close ->
                    AppMenuItem(
                        text = { Text("从歌单移除") },
                        onClick = {
                            close()
                            vm.removeFromPlaylist(playlistId, track.id)
                        },
                    )
                },
            )
        }
    }

    if (eqOpen && summary != null) {
        PlaylistEqDialog(
            playlistId = summary.id,
            playlistName = summary.name,
            vm = vm,
            onDismiss = { eqOpen = false },
        )
    }
    if (renaming && summary != null) {
        TextInputDialog(
            title = "重命名歌单",
            initial = summary.name,
            confirmLabel = "保存",
            onConfirm = { name ->
                vm.renamePlaylist(playlistId, name)
                renaming = false
            },
            onDismiss = { renaming = false },
        )
    }
    if (deleting && summary != null) {
        ConfirmDialog(
            title = "删除歌单",
            message = "确定删除歌单「${summary.name}」吗？只删除歌单，不会删除手机里的歌曲文件。",
            confirmLabel = "删除",
            onConfirm = {
                deleting = false
                vm.deletePlaylist(playlistId)
                onBack()
            },
            onDismiss = { deleting = false },
        )
    }
}
