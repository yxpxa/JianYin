package com.yang.jianyin.ui.playlist

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.yang.jianyin.R
import com.yang.jianyin.data.Track
import com.yang.jianyin.ui.components.AlbumArt
import kotlinx.coroutines.launch

/**
 * 可拖动排序的歌曲列表（歌单"调整顺序"模式用）。
 * 长按任意一首歌，然后上下拖动；拖到列表边缘会自动滚动。
 * 拖动只改变 [items] 的顺序，由调用方在"完成"时保存。
 */
@Composable
fun ReorderableTrackList(
    items: SnapshotStateList<Track>,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val dragState = remember(listState) {
        DragDropState(listState) { from, to ->
            if (from in items.indices && to in items.indices) {
                items.add(to, items.removeAt(from))
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .pointerInput(dragState) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset ->
                        if (dragState.onDragStart(offset)) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val overscroll = dragState.onDrag(dragAmount.y)
                        if (overscroll != 0f) {
                            scope.launch { listState.scrollBy(overscroll) }
                        }
                    },
                    onDragEnd = { dragState.onDragInterrupted() },
                    onDragCancel = { dragState.onDragInterrupted() },
                )
            },
    ) {
        itemsIndexed(items, key = { _, track -> track.id }) { index, track ->
            val dragging = index == dragState.draggingItemIndex
            val itemModifier = if (dragging) {
                Modifier
                    .zIndex(1f)
                    .graphicsLayer { translationY = dragState.draggingItemOffset }
            } else {
                Modifier.animateItem()
            }
            Surface(
                modifier = itemModifier.fillMaxWidth(),
                tonalElevation = if (dragging) 6.dp else 0.dp,
                shadowElevation = if (dragging) 8.dp else 0.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_drag_handle),
                        contentDescription = "拖动",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(12.dp))
                    AlbumArt(trackId = track.id, size = 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            track.title,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            track.displayArtist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 拖动状态（参考 Compose 官方 LazyColumn 拖放示例）。
 * 记录手指拖动的累计距离；被拖的那一项中心越过相邻项时，交换两者位置。
 */
private class DragDropState(
    private val state: LazyListState,
    private val onMove: (Int, Int) -> Unit,
) {
    var draggingItemIndex by mutableStateOf<Int?>(null)
        private set

    private var draggedDistance by mutableFloatStateOf(0f)
    private var initialOffset by mutableIntStateOf(0)

    private val draggingItemInfo: LazyListItemInfo?
        get() = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == draggingItemIndex }

    /** 被拖动项相对于它当前布局位置的位移 */
    val draggingItemOffset: Float
        get() = draggingItemInfo?.let { initialOffset + draggedDistance - it.offset } ?: 0f

    /** 返回是否成功开始拖动（按在某一项上） */
    fun onDragStart(touch: Offset): Boolean {
        val item = state.layoutInfo.visibleItemsInfo.firstOrNull { info ->
            touch.y.toInt() in info.offset..(info.offset + info.size)
        } ?: return false
        draggingItemIndex = item.index
        initialOffset = item.offset
        draggedDistance = 0f
        return true
    }

    fun onDragInterrupted() {
        draggingItemIndex = null
        draggedDistance = 0f
        initialOffset = 0
    }

    /** 处理一次拖动，返回需要自动滚动的距离（0 表示不需要） */
    fun onDrag(dy: Float): Float {
        draggedDistance += dy
        val item = draggingItemInfo ?: return 0f
        val start = item.offset + draggingItemOffset
        val end = start + item.size
        val middle = start + item.size / 2f

        val target = state.layoutInfo.visibleItemsInfo.firstOrNull { info ->
            info.index != item.index && middle.toInt() in info.offset..(info.offset + info.size)
        }
        if (target != null) {
            onMove(item.index, target.index)
            draggingItemIndex = target.index
        }

        val layout = state.layoutInfo
        return when {
            draggedDistance > 0 -> (end - layout.viewportEndOffset).coerceAtLeast(0f)
            draggedDistance < 0 -> (start - layout.viewportStartOffset).coerceAtMost(0f)
            else -> 0f
        }
    }
}
