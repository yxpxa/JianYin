package com.yang.jianyin.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/**
 * 细进度条：平时是一条 2dp 的线，可以点或左右拖动改进度。
 * 拖动时把预览位置交给 [onPreview]（松手后传 null），松手才 [onSeek]，避免拖动中一直跳播。
 */
@Composable
fun ThinSeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onPreview: (Long?) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val duration by rememberUpdatedState(durationMs)
    val seek by rememberUpdatedState(onSeek)
    val preview by rememberUpdatedState(onPreview)
    val fraction = dragFraction
        ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    Canvas(
        modifier
            .fillMaxWidth()
            .height(18.dp) // 触摸区域；线本身很细
            .pointerInput(Unit) {
                detectTapGestures { o ->
                    if (duration > 0) seek((o.x / size.width).coerceIn(0f, 1f).times(duration).toLong())
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o ->
                        if (duration > 0) {
                            dragFraction = (o.x / size.width).coerceIn(0f, 1f)
                            preview((dragFraction!! * duration).toLong())
                        }
                    },
                    onHorizontalDrag = { change, _ ->
                        if (dragFraction != null) {
                            change.consume()
                            dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                            preview((dragFraction!! * duration).toLong())
                        }
                    },
                    onDragEnd = {
                        dragFraction?.let { seek((it * duration).toLong()) }
                        dragFraction = null
                        preview(null)
                    },
                    onDragCancel = {
                        dragFraction = null
                        preview(null)
                    },
                )
            },
    ) {
        val y = size.height / 2
        val line = 2.dp.toPx()
        val x = size.width * fraction
        drawLine(colors.outlineVariant, Offset(0f, y), Offset(size.width, y), strokeWidth = line, cap = StrokeCap.Round)
        drawLine(colors.primary, Offset(0f, y), Offset(x, y), strokeWidth = line, cap = StrokeCap.Round)
        val r = if (dragFraction != null) 6.dp.toPx() else 4.dp.toPx()
        drawCircle(colors.primary, radius = r, center = Offset(x.coerceIn(r, size.width - r), y))
    }
}
