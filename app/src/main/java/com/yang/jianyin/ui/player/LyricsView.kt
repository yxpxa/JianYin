package com.yang.jianyin.ui.player

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yang.jianyin.R
import com.yang.jianyin.lyrics.KaraokeTimer
import com.yang.jianyin.lyrics.LyricSync
import com.yang.jianyin.lyrics.Lyrics
import com.yang.jianyin.lyrics.VocalOnsets
import kotlin.math.floor
import java.util.Locale

/**
 * 滚动歌词：当前行高亮放大并保持在中间，上下边缘渐隐；点某一行跳到那句；
 * 长按某一行 = "唱到这句了"，用来对齐歌词（点一句对齐 / 两点对齐）。
 * 歌词来源、换歌词、删除等操作在播放页顶栏；快慢微调按钮默认隐藏（设置里打开）。
 *
 * 卡拉OK 模式（[karaoke]）：当前句先显示为浅色，已唱的部分从左到右逐字平滑染色；
 * 染色边缘是一段渐变（不是一个字一个字突然变色），每一帧按播放位置重画，只重画不重新排版。
 * 逐字时间见 [KaraokeTimer]，右下角按钮切换。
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
    /** 卡拉OK 逐字效果 */
    karaoke: Boolean = false,
    onToggleKaraoke: (() -> Unit)? = null,
    isPlaying: Boolean = false,
    /** 本机分析的人声曲线（智能对齐），没有时按字数估计 */
    vocalOnsets: VocalOnsets? = null,
    /** 正在分析人声 */
    karaokeAnalyzing: Boolean = false,
    /** AI 识别歌词（开启并填了 Key 时才有） */
    onAiRecognize: (() -> Unit)? = null,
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
                    if (onAiRecognize != null) TextButton(onClick = onAiRecognize) { Text("AI 识别") }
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

    // ---- 卡拉OK：当前句的逐字时间 + 每帧的播放位置 ----
    val timing = remember(lyrics, current, vocalOnsets, karaoke) {
        if (karaoke && current >= 0) KaraokeTimer.timing(lyrics, current, vocalOnsets) else null
    }
    // 播放中每一帧读一次精确位置（只在绘制阶段读取，不会引起重组）
    val framePosition = remember { mutableLongStateOf(positionMs) }
    LaunchedEffect(karaoke, isPlaying) {
        if (!karaoke || !isPlaying) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            framePosition.longValue = latestReadPosition()
        }
    }
    val latestPosition by rememberUpdatedState(positionMs)
    val latestPlaying by rememberUpdatedState(isPlaying)
    val latestSync by rememberUpdatedState(sync)
    val sungColor = MaterialTheme.colorScheme.primary
    val unsungColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)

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
                    val karaokeLine = active && timing != null
                    // 最近一次排版结果，绘制时用来找每个字的位置
                    val layoutRef = remember { arrayOfNulls<TextLayoutResult>(1) }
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
                        // 卡拉OK 时整句不加粗，唱过的字在扫过时加粗（见 drawKaraokeSweep）
                        fontWeight = if (active && !karaokeLine) FontWeight.Bold else FontWeight.Normal,
                        color = when {
                            karaokeLine -> unsungColor
                            active -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                        },
                        textAlign = TextAlign.Center,
                        onTextLayout = { layoutRef[0] = it },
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
                            .padding(vertical = 8.dp, horizontal = 8.dp)
                            .then(
                                if (karaokeLine) Modifier.drawWithContent {
                                    drawContent()
                                    val layout = layoutRef[0] ?: return@drawWithContent
                                    val pos = if (latestPlaying) framePosition.longValue else latestPosition
                                    val progress = timing!!.progressAt(latestSync.lyricTimeAt(pos))
                                    drawKaraokeSweep(layout, progress, sungColor, 18.dp.toPx(), 0.9.dp.toPx())
                                } else Modifier,
                            ),
                    )
                }
            }

            // 右下角：卡拉OK 效果开关（分析人声时外圈转动）
            if (onToggleKaraoke != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 8.dp, bottom = 4.dp)
                        .size(40.dp)
                        .background(
                            if (karaoke) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            CircleShape,
                        ),
                ) {
                    if (karaoke && karaokeAnalyzing) {
                        CircularProgressIndicator(Modifier.size(40.dp), strokeWidth = 2.dp)
                    }
                    IconButton(onClick = onToggleKaraoke, modifier = Modifier.size(40.dp)) {
                        Icon(
                            painterResource(R.drawable.ic_mic),
                            contentDescription = if (karaoke) "关闭卡拉OK 效果" else "卡拉OK 效果",
                            tint = if (karaoke) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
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

/**
 * 卡拉OK 扫过：已唱完的视觉行整行染色；正在唱的视觉行从左边染到当前位置，边缘 [featherPx] 宽渐变过渡。
 * [progress] 是"唱到第几个字"（带小数），由 [com.yang.jianyin.lyrics.KaraokeTiming.progressAt] 给出。
 * 歌词换行成两行时也能正确地先扫完第一行再扫第二行。唱过的字描边 [boldPx] 显示为加粗。
 */
private fun DrawScope.drawKaraokeSweep(layout: TextLayoutResult, progress: Float, color: Color, featherPx: Float, boldPx: Float) {
    // 唱过的字加粗：同一份排版再描一圈边（不重新排版，字的位置不变）
    val bold = Stroke(width = boldPx, join = StrokeJoin.Round)
    val n = layout.layoutInput.text.length
    if (n == 0 || progress <= 0f) return
    val w = size.width
    if (w <= 0f) return
    val done = progress >= n
    val ci = floor(progress).toInt().coerceIn(0, n - 1)
    val frac = (progress - ci).coerceIn(0f, 1f)
    val curLine = if (done) layout.lineCount else layout.getLineForOffset(ci)
    for (li in 0 until layout.lineCount) {
        if (li > curLine) break
        val top = layout.getLineTop(li)
        val bottom = layout.getLineBottom(li)
        clipRect(left = 0f, top = top, right = w, bottom = bottom) {
            if (li < curLine) {
                drawText(layout, color = color)
                drawText(layout, color = color, drawStyle = bold)
            } else {
                val box = layout.getBoundingBox(ci)
                val x = box.left + (box.right - box.left) * frac
                // 渐变边缘：x 左边 feather/2 开始变淡，右边 feather/2 完全透明
                val a = ((x - featherPx / 2) / w).coerceIn(0f, 1f)
                val b = ((x + featherPx / 2) / w).coerceIn(a, 1f)
                val brush = Brush.horizontalGradient(
                    0f to color,
                    a to color,
                    b to Color.Transparent,
                    1f to Color.Transparent,
                    startX = 0f,
                    endX = w,
                )
                drawText(layout, brush = brush)
                drawText(layout, brush = brush, drawStyle = bold)
            }
        }
    }
}

private const val NORMAL_SIZE_SP = 16f
private const val ACTIVE_SIZE_SP = 20f
private const val SCROLL_DURATION_MS = 700
