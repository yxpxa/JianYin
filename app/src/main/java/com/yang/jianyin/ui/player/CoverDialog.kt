package com.yang.jianyin.ui.player

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yang.jianyin.data.Track
import com.yang.jianyin.library.CoverCandidate
import com.yang.jianyin.lyrics.LyricsMatcher
import com.yang.jianyin.ui.MainViewModel

/**
 * 更换封面：在 iTunes、Deezer、MusicBrainz 上搜索，点一张就换上；
 * 也可以从相册选一张图片。手动选的封面优先级最高（比歌曲自带的封面还优先）。
 */
@Composable
fun CoverDialog(track: Track, vm: MainViewModel, onDismiss: () -> Unit) {
    var title by remember(track.id) { mutableStateOf(LyricsMatcher.cleanTitle(track.title)) }
    var artist by remember(track.id) { mutableStateOf(track.artist.orEmpty()) }
    var results by remember(track.id) { mutableStateOf<List<CoverCandidate>?>(null) }
    var loading by remember(track.id) { mutableStateOf(false) }
    var saving by remember(track.id) { mutableStateOf(false) }
    var error by remember(track.id) { mutableStateOf<String?>(null) }
    var searchCount by remember(track.id) { mutableIntStateOf(1) } // 打开就先搜一次
    val hasCustom by produceState(initialValue = false, track.id) { value = vm.hasCustomCover(track.id) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            saving = true
            vm.setCoverFromUri(track.id, uri) {
                saving = false
                onDismiss()
            }
        }
    }

    LaunchedEffect(track.id, searchCount) {
        if (title.isBlank()) return@LaunchedEffect
        loading = true
        error = null
        try {
            results = vm.searchCovers(title.trim(), artist.trim())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // 换歌、重新搜索、关闭窗口时取消，不算失败
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
        loading = false
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("更换封面") },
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
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { searchCount++ },
                        enabled = !loading && !saving && title.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) { Text("搜索") }
                    OutlinedButton(
                        onClick = {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        enabled = !saving,
                        modifier = Modifier.weight(1f),
                    ) { Text("从相册选") }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 340.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val list = results
                    when {
                        saving -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.height(8.dp))
                            Text("正在保存…", style = MaterialTheme.typography.bodySmall)
                        }

                        loading -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                        error != null -> Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                        list == null -> Unit
                        list.isEmpty() -> Text("没有搜到，换个歌名或歌手试试，或从相册选一张")
                        else -> LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            items(list, key = { it.imageUrl }) { c ->
                                CoverCell(c, vm) {
                                    saving = true
                                    vm.setCoverFromCandidate(track.id, c) {
                                        saving = false
                                        onDismiss()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (hasCustom) {
                TextButton(
                    onClick = { vm.removeCustomCover(track.id) { onDismiss() } },
                    enabled = !saving,
                ) { Text("恢复默认") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("关闭") }
        },
    )
}

@Composable
private fun CoverCell(c: CoverCandidate, vm: MainViewModel, onClick: () -> Unit) {
    // first = 是否加载完成，second = 图片（加载失败为 null）
    val image by produceState<Pair<Boolean, ImageBitmap?>>(initialValue = false to null, c.thumbUrl) {
        value = true to vm.loadCoverPreview(c.thumbUrl)
    }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            val (done, bmp) = image
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = c.album,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (done) {
                Text("无图", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        }
        Text(
            text = c.album.ifBlank { c.title },
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = c.provider,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
