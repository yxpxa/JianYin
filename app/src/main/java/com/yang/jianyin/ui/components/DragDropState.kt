package com.yang.jianyin.ui.components

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset

/**
 * 拖动状态（参考 Compose 官方 LazyColumn 拖放示例）。
 * 记录手指拖动的累计距离；被拖的那一项中心越过相邻项时，交换两者位置。
 */
class DragDropState(
    private val state: LazyListState,
    /** 哪些项可以拖动、可以作为交换目标（默认全部；列表里有标题行等不能动的项时用） */
    private val canMove: (LazyListItemInfo) -> Boolean = { true },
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
        // 列表项的 offset 从内容区（顶部留白之后）算起，手指位置要换算到同一坐标
        val y = touch.y.toInt() + state.layoutInfo.viewportStartOffset
        val item = state.layoutInfo.visibleItemsInfo.firstOrNull { info ->
            y in info.offset..(info.offset + info.size)
        }?.takeIf(canMove) ?: return false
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
            info.index != item.index && canMove(info) && middle.toInt() in info.offset..(info.offset + info.size)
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
