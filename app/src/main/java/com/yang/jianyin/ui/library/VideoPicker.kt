package com.yang.jianyin.ui.library

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yang.jianyin.library.LocalVideo
import com.yang.jianyin.library.LocalVideos
import java.util.Locale

/**
 * 简音自己的视频列表：只列出视频文件，0 字节和小于 1 MB 的不显示；最新的在前，可按文件夹筛选，可多选。
 * 列表里找不到时可以改用系统选择器。
 */
@Composable
fun VideoPickerDialog(
    max: Int,
    onPicked: (List<Uri>) -> Unit,
    onSystemPicker: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var videos by remember { mutableStateOf<List<LocalVideo>?>(null) }
    var folder by remember { mutableStateOf<String?>(null) } // null = 全部
    val selected = remember { mutableStateListOf<Uri>() }
    val thumbs = remember { HashMap<Long, Bitmap?>() }

    LaunchedEffect(Unit) { videos = LocalVideos.query(context) }

    val all = videos.orEmpty()
    // 文件夹按视频数排序
    val folders = remember(videos) {
        all.groupingBy { it.folder }.eachCount().entries.sortedByDescending { it.value }.map { it.key to it.value }
    }
    val shown = if (folder == null) all else all.filter { it.folder == folder }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding().imePadding()) {
                // ---- 顶栏 ----
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Text(
                        if (selected.isEmpty()) "选择视频" else "已选 ${selected.size} 个",
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(enabled = selected.isNotEmpty(), onClick = { onPicked(selected.toList()) }) { Text("下一步") }
                }
                // ---- 文件夹筛选 ----
                if (folders.size > 1) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item {
                            FilterChip(selected = folder == null, onClick = { folder = null }, label = { Text("全部 ${all.size}") })
                        }
                        items(folders, key = { it.first }) { (name, n) ->
                            FilterChip(selected = folder == name, onClick = { folder = name }, label = { Text("$name $n") })
                        }
                    }
                }
                // ---- 视频宫格 ----
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        videos == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        all.isEmpty() -> Text(
                            "没有找到视频\n（小于 1 MB 的文件不显示）",
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center),
                        )
                        else -> LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            contentPadding = PaddingValues(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(shown, key = { it.uri.toString() }) { v ->
                                val index = selected.indexOf(v.uri)
                                VideoCell(v, index, thumbs) {
                                    when {
                                        index >= 0 -> selected.remove(v.uri)
                                        selected.size >= max -> Toast.makeText(context, "一次最多选 $max 个", Toast.LENGTH_SHORT).show()
                                        else -> selected.add(v.uri)
                                    }
                                }
                            }
                        }
                    }
                }
                // ---- 底部 ----
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                ) {
                    Text(
                        "只显示视频，小于 1 MB 的不显示",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onSystemPicker) { Text("找不到？用系统选择器") }
                }
            }
        }
    }
}

@Composable
private fun VideoCell(v: LocalVideo, index: Int, cache: HashMap<Long, Bitmap?>, onClick: () -> Unit) {
    val context = LocalContext.current
    val thumb by produceState(initialValue = cache[v.id], v.id) {
        if (!cache.containsKey(v.id)) {
            val b = LocalVideos.thumbnail(context, v)
            cache[v.id] = b
            value = b
        }
    }
    val picked = index >= 0
    Column(Modifier.clickable(onClick = onClick)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .then(if (picked) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier),
        ) {
            thumb?.let {
                Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            // 时长
            Text(
                mmss(v.durationMs),
                color = Color.White,
                fontSize = 11.sp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(3.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
            // 选中序号
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (picked) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.3f))
                    .border(1.5.dp, Color.White, CircleShape),
            ) {
                if (picked) {
                    Text("${index + 1}", color = MaterialTheme.colorScheme.onPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(
            v.name.substringBeforeLast('.'),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
        Text(
            sizeLabel(v.sizeBytes),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun mmss(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
    else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

private fun sizeLabel(bytes: Long): String =
    if (bytes >= 1L shl 30) String.format(Locale.US, "%.1f GB", bytes / 1073741824.0)
    else String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
