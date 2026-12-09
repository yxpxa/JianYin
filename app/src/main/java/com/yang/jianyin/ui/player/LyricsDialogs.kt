package com.yang.jianyin.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yang.jianyin.data.Track
import com.yang.jianyin.lyrics.AlignPoint
import com.yang.jianyin.lyrics.LyricSync
import com.yang.jianyin.lyrics.LyricsCandidate
import com.yang.jianyin.lyrics.LyricsMatcher
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.util.formatDuration
import kotlin.math.abs

/**
 * 长按一句歌词后弹出：
 * - 从这句对齐：整首歌词平移，让这句正好在按下时显示
 * - 两点对齐：和上一次对齐的那句一起，同时校正速度（解决"前面准、后面越来越偏"）
 */
@Composable
fun LyricAlignDialog(
    lineText: String,
    lineTimeMs: Long,
    pressPositionMs: Long,
    anchor: AlignPoint?,
    sync: LyricSync,
    onAlignOne: () -> Unit,
    onAlignTwo: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 上一次对齐的点要和这次隔开足够远，且不是同一句
    val twoPointReady = anchor != null &&
        anchor.lyricTimeMs != lineTimeMs &&
        abs(pressPositionMs - anchor.positionMs) >= LyricSync.MIN_TWO_POINT_GAP_MS

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("对齐歌词") },
        text = {
            Column {
                Text(
                    text = "「${lineText.ifEmpty { "♪" }}」",
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "在 ${formatDuration(pressPositionMs)} 唱到这句",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))

                AlignOption(
                    title = "从这句对齐",
                    hint = "整首歌词一起移动，让这句和演唱对上",
                    enabled = true,
                    onClick = onAlignOne,
                )
                AlignOption(
                    title = "两点对齐（校正速度）",
                    hint = when {
                        anchor == null -> "先在前面某句用一次\"从这句对齐\"，再到后面（隔 20 秒以上）长按另一句"
                        !twoPointReady -> "离上次对齐的那句太近，请到后面隔 20 秒以上的句子再试"
                        else -> "和上次对齐的那句（${formatDuration(anchor?.positionMs ?: 0L)}）一起计算，适合前面准、后面越来越偏"
                    },
                    enabled = twoPointReady,
                    onClick = onAlignTwo,
                )
                if (!sync.isDefault) {
                    AlignOption(
                        title = "恢复默认",
                        hint = "取消这首歌的所有对齐调整",
                        enabled = true,
                        onClick = onReset,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun AlignOption(title: String, hint: String, enabled: Boolean, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else 0.45f
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary.copy(alpha = alpha),
        )
        Text(
            hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
        )
    }
}

/**
 * 换一份歌词：在两个服务器上搜索，列出候选（时长接近的排前面），点一份就换上。
 * 歌名、歌手可以改（比如翻唱版把歌手改成原唱再搜）。
 */
@Composable
fun LyricsSearchDialog(
    track: Track,
    vm: MainViewModel,
    onPicked: () -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(track.id) { mutableStateOf(LyricsMatcher.cleanTitle(track.title)) }
    var artist by remember(track.id) { mutableStateOf(track.artist.orEmpty()) }
    var results by remember(track.id) { mutableStateOf<List<LyricsCandidate>?>(null) }
    var loading by remember(track.id) { mutableStateOf(false) }
    var error by remember(track.id) { mutableStateOf<String?>(null) }
    var searchCount by remember(track.id) { mutableIntStateOf(1) } // 打开就先搜一次

    LaunchedEffect(track.id, searchCount) {
        if (title.isBlank()) return@LaunchedEffect
        loading = true
        error = null
        try {
            results = vm.searchLyricsCandidates(track.id, title.trim(), artist.trim().ifEmpty { null })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // 换歌、重新搜索、关闭窗口时取消，不算失败
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("换一份歌词") },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(60) },
                    label = { Text("歌名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it.take(60) },
                    label = { Text("歌手（翻唱可改成原唱）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "本歌时长 ${formatDuration(track.durationMs)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = { searchCount++ },
                        enabled = !loading && title.isNotBlank(),
                    ) { Text("搜索") }
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 80.dp, max = 320.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val list = results
                    when {
                        loading -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                        error != null -> Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                        list == null -> Unit
                        list.isEmpty() -> Text("没有搜到，换个歌名或歌手试试")
                        else -> LazyColumn(Modifier.fillMaxWidth()) {
                            items(list) { c ->
                                CandidateRow(track, c) {
                                    vm.useLyricsCandidate(track.id, c) { onPicked() }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun CandidateRow(track: Track, c: LyricsCandidate, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(
            text = listOf(c.title, c.artist).filter { it.isNotBlank() }.joinToString(" - "),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val info = buildList {
            add(c.provider)
            val d = c.durationMs
            if (d != null) {
                val diffSec = abs(d - track.durationMs) / 1000
                add("时长 ${formatDuration(d)}" + if (track.durationMs > 0 && diffSec <= 2) " ✓" else "（差 $diffSec 秒）")
            } else {
                add("歌词到 ${formatDuration(c.lastLineMs)}")
            }
            add("${c.lineCount} 句")
        }
        Text(
            text = info.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val preview = c.lyrics?.lines?.firstOrNull { it.text.isNotBlank() }?.text
        if (preview != null) {
            Text(
                text = preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
