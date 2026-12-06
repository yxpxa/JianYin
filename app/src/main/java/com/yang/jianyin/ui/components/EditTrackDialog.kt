package com.yang.jianyin.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yang.jianyin.data.Track
import com.yang.jianyin.library.TagFixer
import com.yang.jianyin.ui.MainViewModel

/**
 * 编辑歌曲信息（歌名、歌手、专辑）。
 * 只保存在简音里，不改动音乐文件；改完后歌词、封面会按新信息重新查找。
 * 常用于"未知歌手"的歌：补上歌手后，在线歌词和封面更容易找到。
 */
@Composable
fun EditTrackDialog(
    track: Track,
    vm: MainViewModel,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {},
) {
    val original = remember(track.id) { vm.originalTrack(track.id) ?: track }
    val edited = remember(track.id) { vm.isTrackEdited(track) }
    var title by remember(track.id) { mutableStateOf(track.title) }
    var artist by remember(track.id) { mutableStateOf(track.artist.orEmpty()) }
    var album by remember(track.id) { mutableStateOf(track.album.orEmpty()) }
    var spoken by remember(track.id) { mutableStateOf(track.spoken) }
    // 版权：文件里的（异步读）和当前显示的（手动填的优先）
    var fileCopyright by remember(track.id) { mutableStateOf<String?>(null) }
    var copyright by remember(track.id) { mutableStateOf(track.copyright.orEmpty()) }
    var copyrightLoaded by remember(track.id) { mutableStateOf(false) }
    LaunchedEffect(track.id) {
        val f = vm.fileCopyright(track)
        fileCopyright = f
        if (track.copyright == null) copyright = f.orEmpty()
        copyrightLoaded = true
    }

    // 文件名里的"歌手 - 歌名"，一键填入
    val fileName = remember(track.path) { track.path.substringAfterLast('/').substringBeforeLast('.') }
    val parsed = remember(fileName) { TagFixer.parseFileName(fileName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (spoken) "编辑信息" else "编辑歌曲信息") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(100) },
                    label = { Text(if (spoken) "标题" else "歌名") },
                    singleLine = true,
                    isError = title.isBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it.take(100) },
                    label = { Text(if (spoken) "作者" else "歌手") },
                    placeholder = { Text(Track.UNKNOWN_ARTIST) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = album,
                    onValueChange = { album = it.take(100) },
                    label = { Text("专辑（可不填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = copyright,
                    onValueChange = { copyright = it.take(200) },
                    label = { Text("版权（可不填）") },
                    placeholder = { Text(if (copyrightLoaded) "如 ℗ 1991 新艺宝唱片" else "读取中…") },
                    singleLine = true,
                    enabled = copyrightLoaded,
                    modifier = Modifier.fillMaxWidth(),
                )

                // 类型：歌曲 / 有声内容（讲解、朗读等；AI 介绍按内容写、不插播 AI 播客、不在线搜歌词）
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("类型", style = MaterialTheme.typography.bodyMedium)
                    FilterChip(selected = !spoken, onClick = { spoken = false }, label = { Text("歌曲") })
                    FilterChip(selected = spoken, onClick = { spoken = true }, label = { Text("有声内容") })
                }
                if (spoken) {
                    Text(
                        "讲解、朗读、访谈等：AI 介绍按内容来写，不插播 AI 播客，不在线搜歌词",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // 文件名能解析出"歌手 - 歌名"时，提供一键填入
                val parsedArtist = parsed.first
                if (parsedArtist != null && (parsedArtist != artist || parsed.second != title)) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip(
                            onClick = {
                                artist = parsedArtist
                                title = parsed.second
                            },
                            label = { Text("按文件名填入：$parsedArtist - ${parsed.second}", maxLines = 1) },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    "文件：$fileName",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (edited) {
                    Text(
                        "原始信息：${original.title} · ${original.artist ?: Track.UNKNOWN_ARTIST}" +
                            (original.album?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "只保存在简音里，不会改动音乐文件。保存后歌词和封面会按新信息重新查找。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() && copyrightLoaded,
                onClick = {
                    // 和文件里的一样 → 不另存；清空了文件里有的 → 存 ""（不显示）
                    val c = copyright.trim()
                    val copyrightOverride = when {
                        c == fileCopyright.orEmpty() -> null
                        else -> c
                    }
                    vm.editTrackInfo(track.id, title, artist, album, spoken, copyrightOverride) {
                        onSaved()
                    }
                    onDismiss()
                },
            ) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (edited) {
                    TextButton(onClick = {
                        vm.restoreTrackInfo(track.id) { onSaved() }
                        onDismiss()
                    }) { Text("恢复原始") }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}
