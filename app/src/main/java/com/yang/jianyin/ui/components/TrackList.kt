package com.yang.jianyin.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.R
import com.yang.jianyin.ai.PODCAST_NAME
import com.yang.jianyin.data.QueueSource
import com.yang.jianyin.data.Track
import com.yang.jianyin.ui.MainViewModel
import kotlinx.coroutines.launch

/**
 * 通用歌曲列表：歌曲页、我喜欢、最近播放、歌单详情、搜索结果都用它。
 * 点歌曲 = 以当前列表为队列播放；"⋮"菜单里有收藏、添加到歌单、[extraMenuItems] 提供的额外项、歌曲详情。
 */
@Composable
fun TrackList(
    tracks: List<Track>,
    vm: MainViewModel,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    header: (LazyListScope.() -> Unit)? = null,
    extraMenuItems: (@Composable ColumnScope.(track: Track, close: () -> Unit) -> Unit)? = null,
    /** 这个列表是什么（播放页顶部、通知栏显示"正在播放：xx"；歌单可指定均衡器） */
    source: QueueSource? = null,
    /** 某些歌下面多显示一行（歌曲 id → 文字），如歌词搜索命中的那句 */
    extraLines: Map<Long, String> = emptyMap(),
    /** 在某首歌上方插入一个小标题（歌曲 id → 标题），用来把列表分成几段 */
    labelsBefore: Map<Long, String> = emptyMap(),
) {
    val playerState by vm.playerState.collectAsStateWithLifecycle()
    val favorites by vm.favoriteIds.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val aiConfig by vm.aiConfig.collectAsStateWithLifecycle()
    val podcastConfig by vm.podcastConfig.collectAsStateWithLifecycle()
    val podcastMuted by vm.podcastMuted.collectAsStateWithLifecycle()

    // 正在"添加到歌单"的歌曲；新建歌单时要加入的歌曲
    var addTarget by remember { mutableStateOf<List<Long>?>(null) }
    var createFor by remember { mutableStateOf<List<Long>?>(null) }
    var detailsFor by remember { mutableStateOf<Track?>(null) }
    var introFor by remember { mutableStateOf<Track?>(null) }
    var eqFor by remember { mutableStateOf<Track?>(null) }
    var editFor by remember { mutableStateOf<Track?>(null) }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val currentIndex = remember(tracks, playerState.currentTrackId) {
        tracks.indexOfFirst { it.id == playerState.currentTrackId }
    }
    // 正在播放的歌在这个列表里、但不在屏幕上时，显示"定位"按钮
    val showLocate by remember(currentIndex, tracks.size) {
        derivedStateOf {
            if (currentIndex < 0) return@derivedStateOf false
            val info = listState.layoutInfo
            val headerCount = info.totalItemsCount - tracks.size
            val target = currentIndex + headerCount
            info.visibleItemsInfo.none { it.index == target }
        }
    }

    Box(modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
    ) {
        header?.invoke(this)
        items(tracks, key = { it.id }) { track ->
            val isFavorite = track.id in favorites
            Column {
                labelsBefore[track.id]?.let { label ->
                    Text(
                        label,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                TrackRow(
                    track = track,
                    isCurrent = track.id == playerState.currentTrackId,
                    isFavorite = isFavorite,
                    onClick = { vm.play(track, tracks, source) },
                    extraLine = extraLines[track.id],
                ) { close ->
                    DropdownMenuItem(
                        text = { Text(if (isFavorite) "取消喜欢" else "加入我喜欢") },
                        onClick = {
                            close()
                            vm.toggleFavorite(track.id)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("下一首播放") },
                        onClick = {
                            close()
                            vm.playNext(track)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("添加到播放队列") },
                        onClick = {
                            close()
                            vm.addToQueue(track)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("添加到歌单…") },
                        onClick = {
                            close()
                            addTarget = listOf(track.id)
                        },
                    )
                    extraMenuItems?.invoke(this, track, close)
                    if (aiConfig.enabled) {
                        DropdownMenuItem(
                            text = { Text("AI 介绍") },
                            onClick = {
                                close()
                                introFor = track
                            },
                        )
                    }
                    if (podcastConfig.enabled) {
                        val muted = track.id in podcastMuted
                        DropdownMenuItem(
                            text = { Text(if (muted) "恢复 $PODCAST_NAME" else "不播 $PODCAST_NAME") },
                            onClick = {
                                close()
                                vm.setPodcastMuted(track, !muted)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("均衡器…") },
                        onClick = {
                            close()
                            eqFor = track
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("编辑歌曲信息") },
                        onClick = {
                            close()
                            editFor = track
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("歌曲详情") },
                        onClick = {
                            close()
                            detailsFor = track
                        },
                    )
                }
            }
        }
    }

    AnimatedVisibility(
        visible = showLocate,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 16.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
    ) {
        SmallFloatingActionButton(
            onClick = {
                scope.launch {
                    val headerCount = listState.layoutInfo.totalItemsCount - tracks.size
                    // 滚到当前歌曲，并让它大致在屏幕中间偏上
                    listState.animateScrollToItem((currentIndex + headerCount - 3).coerceAtLeast(0))
                }
            },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Icon(painterResource(R.drawable.ic_my_location), contentDescription = "定位到正在播放")
        }
    }
    }

    addTarget?.let { ids ->
        AddToPlaylistDialog(
            playlists = playlists,
            onPick = { playlistId ->
                vm.addToPlaylist(playlistId, ids)
                addTarget = null
            },
            onCreateNew = {
                createFor = ids
                addTarget = null
            },
            onDismiss = { addTarget = null },
        )
    }
    editFor?.let { track ->
        EditTrackDialog(track = track, vm = vm, onDismiss = { editFor = null })
    }
    eqFor?.let { track ->
        TrackEqDialog(trackId = track.id, trackTitle = track.title, vm = vm, onDismiss = { eqFor = null })
    }
    introFor?.let { track ->
        AiIntroDialog(track = track, vm = vm, onDismiss = { introFor = null })
    }
    detailsFor?.let { track ->
        TrackDetailsDialog(track = track, vm = vm, onDismiss = { detailsFor = null })
    }
    createFor?.let { ids ->
        TextInputDialog(
            title = "新建歌单",
            initial = "",
            confirmLabel = "创建",
            onConfirm = { name ->
                vm.createPlaylist(name, ids)
                createFor = null
            },
            onDismiss = { createFor = null },
        )
    }
}

/** 列表顶部的"播放全部"按钮（可选"随机播放"） */
fun LazyListScope.playAllHeader(count: Int, onShuffle: (() -> Unit)? = null, onPlayAll: () -> Unit) {
    item(key = "play_all_header") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(onClick = onPlayAll, enabled = count > 0) {
                Icon(painterResource(R.drawable.ic_play), contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("播放全部")
            }
            if (onShuffle != null) {
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = onShuffle, enabled = count > 1) {
                    Icon(painterResource(R.drawable.ic_shuffle), contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("随机")
                }
            }
            Spacer(Modifier.width(12.dp))
            Text(
                "共 $count 首",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
