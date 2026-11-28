package com.yang.jianyin.ui.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yang.jianyin.R
import com.yang.jianyin.data.Track
import com.yang.jianyin.lyrics.LrcParser
import com.yang.jianyin.lyrics.LyricLine
import com.yang.jianyin.lyrics.Lyrics
import com.yang.jianyin.ui.MainViewModel
import java.util.Locale

/**
 * 修改歌词，两种方式：
 * - 逐句：只改每句的文字（时间不变），也可以删掉某一句
 * - 原文：直接编辑整份 LRC，可以改开头的说明文字、[ti:] 等标签、时间，增删行
 * 保存为单独的"修改版"，优先级最高，不改动原来的歌词文件；可以随时恢复原来的歌词。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsEditorDialog(
    track: Track,
    lyrics: Lyrics,
    /** 歌词原文（含标签和没有时间的文字）；没有时"原文"页用逐句内容生成 */
    raw: String?,
    /** 已经是修改版（显示"恢复原来的歌词"） */
    isEdited: Boolean,
    /** 打开时滚到这一句（一般是正在唱的那句） */
    startIndex: Int,
    vm: MainViewModel,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val texts = remember(track.id, lyrics) { mutableStateListOf<String>().apply { addAll(lyrics.lines.map { it.text }) } }
    // 逐句模式下被删掉的行（按序号）
    val deleted = remember(track.id, lyrics) { mutableStateListOf<Int>() }
    var rawMode by remember(track.id) { mutableStateOf(false) }
    var rawText by remember(track.id, lyrics) {
        mutableStateOf(TextFieldValue(raw?.trim() ?: LrcParser.toStandardLrc(lyrics).trim()))
    }
    val listState = rememberLazyListState()
    LaunchedEffect(Unit) {
        if (startIndex > 2) listState.scrollToItem(startIndex - 2)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .imePadding(),
            ) {
                // ---- 顶栏：取消 | 标题 | 保存 ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("修改歌词", style = MaterialTheme.typography.titleMedium)
                        Text(
                            track.title,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    TextButton(onClick = {
                        if (rawMode) {
                            // 原文格式不对时不关闭，方便继续改
                            vm.saveEditedLyricsRaw(track.id, rawText.text) {
                                onSaved()
                                onDismiss()
                            }
                        } else {
                            val edited = Lyrics(
                                lyrics.lines.mapIndexedNotNull { i, line ->
                                    if (i in deleted) null else LyricLine(line.timeMs, texts[i].trim())
                                },
                            )
                            vm.saveEditedLyrics(track.id, edited) { onSaved() }
                            onDismiss()
                        }
                    }) { Text("保存") }
                }

                // ---- 两种方式切换 ----
                PrimaryTabRow(selectedTabIndex = if (rawMode) 1 else 0) {
                    Tab(selected = !rawMode, onClick = { rawMode = false }, text = { Text("逐句修改") })
                    Tab(selected = rawMode, onClick = { rawMode = true }, text = { Text("原文") })
                }
                Text(
                    if (rawMode) {
                        "整份歌词原文：可以改开头的说明（作词、作曲等）、[ti:] 等标签和时间，也可以增删行。" +
                            "带时间的行格式：[分:秒.百分秒]歌词"
                    } else {
                        "只改文字，时间不变；点 × 删除这一句。"
                    } + "两种方式分别保存，以当前页为准；不会改动原来的歌词文件。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                HorizontalDivider()

                if (rawMode) {
                    OutlinedTextField(
                        value = rawText,
                        onValueChange = { rawText = it },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(12.dp),
                    )
                } else {
                // ---- 逐句编辑 ----
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    itemsIndexed(lyrics.lines) { i, line ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 2.dp),
                        ) {
                            Text(
                                formatTime(line.timeMs),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = if (i == startIndex) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.width(56.dp),
                            )
                            val removed = i in deleted
                            OutlinedTextField(
                                value = texts[i],
                                onValueChange = { texts[i] = it.replace("\n", "") },
                                singleLine = true,
                                enabled = !removed,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    textDecoration = if (removed) TextDecoration.LineThrough else null,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { if (removed) deleted.remove(i) else deleted.add(i) }) {
                                Icon(
                                    painterResource(if (removed) R.drawable.ic_refresh else R.drawable.ic_close),
                                    contentDescription = if (removed) "恢复这一句" else "删除这一句",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                }

                if (isEdited) {
                    HorizontalDivider()
                    TextButton(
                        onClick = {
                            vm.removeEditedLyrics(track.id) { onSaved() }
                            onDismiss()
                        },
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(4.dp),
                    ) { Text("恢复原来的歌词") }
                }
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = ms / 1000
    return String.format(Locale.US, "%02d:%02d.%d", totalSec / 60, totalSec % 60, (ms % 1000) / 100)
}
