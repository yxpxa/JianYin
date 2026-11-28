package com.yang.jianyin.ui.player

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yang.jianyin.lyrics.LyricSync
import com.yang.jianyin.lyrics.Lyrics
import java.util.Locale

/**
 * 滚动歌词：当前行高亮放大并保持在中间，上下边缘渐隐；点某一行跳到那句；
 * 长按某一行 = "唱到这句了"，用来对齐歌词（点一句对齐 / 两点对齐）。
 * 歌词来源、换歌词、删除等操作在播放页顶栏；快慢微调按钮默认隐藏（设置里打开）。
 */
@Composable
fun LyricsView(
    lyrics: Lyrics?,
    loading: Boolean,
    onChangeLyrics: () -> Unit,
    positionMs: Long,
    /** 读取当前精确的播放位置（长按对齐时用手指按下那一刻的位置） */
    readPosition: () -> Long,
    sync: LyricSync,
    showOffsetControls: Boolean,
    onSyncChange: (LyricSync) -> Unit,
    /** 点某一句：跳到这句（参数为歌词时间） */
    onSeekToLine: (Long) -> Unit,
    /** 长按某一句：参数为这句的歌词时间、手指按下时的播放位置 */
    onLineLongPress: (lineTimeMs: Long, pressPositionMs: Long) -> Unit,
    onOpenLyricsSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (lyrics == null) {
        Column(
            modifier = modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                Spacer(Modifier.height(12.dp))
                Text("正在查找歌词…", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text("没有找到歌词", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row {
                    TextButton(onClick = onChangeLyrics) { Text("搜索歌词") }
                    TextButton(onClick = onOpenLyricsSettings) { Text("歌词设置") }
                }
            }
        }
        return
    }

    val current = lyrics.indexAt(sync.lyricTimeAt(positionMs))
    val listState = rememberLazyListState()
    val latestReadPosition by rememberUpdatedState(readPosition)
    val latestSeek by rememberUpdatedState(onSeekToLine)
    val latestLongPress by rememberUpdatedState(onLineLongPress)

    // 当前行变化时，缓慢向上滚动，让它停在中间。
    // 目标行在屏幕内：用 0.7 秒的减速动画滚过去；不在屏幕内（比如刚拖了进度条）：直接跳过去。
    LaunchedEffect(current) {
        if (current < 0) return@LaunchedEffect
        val target = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == current }
        if (target != null) {
            listState.animateScrollBy(
                value = target.offset.toFloat(),
                animationSpec = tween(durationMillis = SCROLL_DURATION_MS, easing = FastOutSlowInEasing),
            )
        } else {
            listState.scrollToItem(current)
        }
    }

    Column(modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            // 上下留出半屏空白，这样"滚动到第 N 行"时这一行刚好在中间
            val half = maxHeight / 2
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(top = (half - 20.dp).coerceAtLeast(0.dp), bottom = half),
                modifier = Modifier
                    .fillMaxSize()
                    // 上下边缘渐隐，看起来更柔和
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.15f to Color.Black,
                                0.85f to Color.Black,
                                1f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
            ) {
                itemsIndexed(lyrics.lines) { index, line ->
                    val active = index == current
                    // 当前行放大（16sp → 20sp）并加粗，用动画平滑过渡
                    val fontSize by animateFloatAsState(
                        targetValue = if (active) ACTIVE_SIZE_SP else NORMAL_SIZE_SP,
                        animationSpec = tween(durationMillis = SCROLL_DURATION_MS, easing = FastOutSlowInEasing),
                        label = "lyricFontSize",
                    )
                    Text(
                        text = line.text.ifEmpty { "♪" },
                        style = MaterialTheme.typography.bodyLarge,
                        fontSize = fontSize.sp,
                        lineHeight = (fontSize * 1.4f).sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(line.timeMs) {
                                // 记下手指按下那一刻的播放位置：长按要等约半秒才触发，用按下时的位置更准
                                var pressedAt = 0L
                                detectTapGestures(
                                    onPress = {
                                        pressedAt = latestReadPosition()
                                        tryAwaitRelease()
                                    },
                                    onTap = { latestSeek(line.timeMs) },
                                    onLongPress = { latestLongPress(line.timeMs, pressedAt) },
                                )
                            }
                            .padding(vertical = 8.dp, horizontal = 8.dp),
                    )
                }
            }
        }

        // ---- 歌词快慢微调（默认隐藏，在 设置 → 歌词 中打开） ----
        if (showOffsetControls) Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { onSyncChange(sync.shifted(-500)) }) { Text("推后 0.5 秒") }
            Text(
                text = syncLabel(sync),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            TextButton(onClick = { onSyncChange(sync.shifted(500)) }) { Text("提前 0.5 秒") }
        }
    }
}

/** "同步" / "+1.5 秒" / "+1.5 秒 ×1.020" */
private fun syncLabel(sync: LyricSync): String {
    if (sync.isDefault) return "同步"
    val offset = String.format(Locale.US, "%+.1f 秒", sync.offsetMs / 1000f)
    return if (sync.scale != 1f) offset + String.format(Locale.US, " ×%.3f", sync.scale) else offset
}

private const val NORMAL_SIZE_SP = 16f
private const val ACTIVE_SIZE_SP = 20f
private const val SCROLL_DURATION_MS = 700
