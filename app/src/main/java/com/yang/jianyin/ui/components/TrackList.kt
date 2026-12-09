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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton

/** 宫格模式每行几首 */
const val GRID_COLUMNS = 3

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
    /** 宫格显示：每行 3 首，正方形封面 + 歌名；长按出菜单 */
    grid: Boolean = false,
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
    // 宫格模式按行（每行 3 首）排；列表模式每行 1 首
    val perRow = if (grid) GRID_COLUMNS else 1
    val rows = remember(tracks, grid) { if (grid) tracks.chunked(GRID_COLUMNS) else emptyList() }
    val rowCount = if (grid) rows.size else tracks.size
    // 正在播放的歌在这个列表里、但不在屏幕上时，显示"定位"按钮
    val showLocate by remember(currentIndex, rowCount, perRow) {
        derivedStateOf {
            if (currentIndex < 0) return@derivedStateOf false
            val info = listState.layoutInfo
            val headerCount = info.totalItemsCount - rowCount
            val target = currentIndex / perRow + headerCount
            info.visibleItemsInfo.none { it.index == target }
        }
    }

    // 每首歌的 ⋮ 菜单（列表和宫格共用）
    val menuFor: @Composable ColumnScope.(Track, () -> Unit) -> Unit = { track, close ->
        val isFavorite = track.id in favorites
        AppMenuItem(
            text = { Text(if (isFavorite) "取消喜欢" else "加入我喜欢") },
            onClick = {
                close()
                vm.toggleFavorite(track.id)
            },
        )
        AppMenuItem(
            text = { Text("下一首播放") },
            onClick = {
                close()
                vm.playNext(track)
            },
        )
        AppMenuItem(
            text = { Text("添加到播放队列") },
            onClick = {
                close()
                vm.addToQueue(track)
            },
        )
        AppMenuItem(
            text = { Text("添加到歌单…") },
            onClick = {
                close()
                addTarget = listOf(track.id)
            },
        )
        extraMenuItems?.invoke(this, track, close)
        if (aiConfig.enabled) {
            AppMenuItem(
                text = { Text("AI 介绍") },
                onClick = {
                    close()
                    introFor = track
                },
            )
        }
        if (podcastConfig.enabled) {
            val muted = track.id in podcastMuted
            AppMenuItem(
                text = { Text(if (muted) "恢复 $PODCAST_NAME" else "不播 $PODCAST_NAME") },
                onClick = {
                    close()
                    vm.setPodcastMuted(track, !muted)
                },
            )
        }
        AppMenuItem(
            text = { Text("均衡器…") },
            onClick = {
                close()
                eqFor = track
            },
        )
        if (!track.isRemote) {
            AppMenuItem(
                text = { Text("编辑歌曲信息") },
                onClick = {
                    close()
                    editFor = track
                },
            )
        }
        AppMenuItem(
            text = { Text("歌曲详情") },
            onClick = {
                close()
                detailsFor = track
            },
        )
    }

    Box(modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
    ) {
        header?.invoke(this)
        if (grid) {
            items(rows, key = { "row_" + it.first().id }) { row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    row.forEach { track ->
                        TrackGridCell(
                            track = track,
                            isCurrent = track.id == playerState.currentTrackId,
                            isFavorite = track.id in favorites,
                            onClick = { vm.play(track, tracks, source) },
                            modifier = Modifier.weight(1f),
                        ) { close -> menuFor(track, close) }
                    }
                    repeat(GRID_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        } else {
            items(tracks, key = { it.id }) { track ->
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
                        isFavorite = track.id in favorites,
                        onClick = { vm.play(track, tracks, source) },
                        extraLine = extraLines[track.id],
                    ) { close -> menuFor(track, close) }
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
                    val headerCount = listState.layoutInfo.totalItemsCount - rowCount
                    // 滚到当前歌曲，并让它大致在屏幕中间偏上
                    val back = if (grid) 1 else 3
                    listState.animateScrollToItem((currentIndex / perRow + headerCount - back).coerceAtLeast(0))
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

/**
 * 列表顶部一行：[播放] 共 N 首 …… [列表][宫格]。
 * [grid] 为 null 时不显示列表/宫格切换（最近播放、歌单详情等）。
 */
fun LazyListScope.playAllHeader(
    count: Int,
    grid: Boolean? = null,
    onGridChange: (Boolean) -> Unit = {},
    onPlayAll: () -> Unit,
) {
    item(key = "play_all_header") {
        ListHeaderRow(grid = grid, onGridChange = onGridChange) {
            CompactTonalButton(icon = R.drawable.ic_play, label = "播放", enabled = count > 0, onClick = onPlayAll)
            Spacer(Modifier.width(12.dp))
            Text(
                "共 $count 首",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 列表顶部一行的骨架：左边放按钮，右边是列表/宫格切换 */
@Composable
fun ListHeaderRow(
    grid: Boolean?,
    onGridChange: (Boolean) -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        Spacer(Modifier.weight(1f))
        if (grid != null) ViewModeToggle(grid, onGridChange)
    }
}

/** 列表 / 宫格切换的两个小按钮 */
@Composable
fun ViewModeToggle(grid: Boolean, onGridChange: (Boolean) -> Unit) {
    ViewModeButton(R.drawable.ic_view_list, "列表显示", selected = !grid) { onGridChange(false) }
    ViewModeButton(R.drawable.ic_grid_view, "宫格显示", selected = grid) { onGridChange(true) }
}

/** 列表顶部的小号按钮（播放、新建歌单、自动歌单） */
@Composable
fun CompactTonalButton(icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(start = 12.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        modifier = Modifier.heightIn(min = 36.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

@Composable
private fun ViewModeButton(icon: Int, label: String, selected: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        Icon(
            painterResource(icon),
            contentDescription = label,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(22.dp),
        )
    }
}
