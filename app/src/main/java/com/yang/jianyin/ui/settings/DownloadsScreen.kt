package com.yang.jianyin.ui.settings

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yang.jianyin.R
import com.yang.jianyin.data.Track
import com.yang.jianyin.library.CoverEntry
import com.yang.jianyin.lyrics.DownloadedLyrics
import com.yang.jianyin.lyrics.Lyrics
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.ConfirmDialog
import com.yang.jianyin.ui.player.LyricsEditorDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 已下载的封面和歌词：点一项是"查看"，删除在查看里单独操作；右上角可以全部删除（需确认）。
 * 歌词可以在这里修改（改错别字）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    vm: MainViewModel,
    initialTab: Int,
    snackbar: SnackbarHostState,
    bottomBar: @Composable () -> Unit,
    onBack: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    var refresh by remember { mutableIntStateOf(0) }
    val covers by produceState<List<CoverEntry>?>(initialValue = null, refresh) { value = vm.downloadedCovers() }
    val lyrics by produceState<List<DownloadedLyrics>?>(initialValue = null, refresh) { value = vm.downloadedLyricsList() }
    var confirmClearAll by remember { mutableStateOf(false) }
    var viewingCover by remember { mutableStateOf<CoverEntry?>(null) }
    var viewingLyrics by remember { mutableStateOf<DownloadedLyrics?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("已下载的封面和歌词") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回")
                    }
                },
                actions = {
                    val count = if (tab == 0) covers?.size ?: 0 else lyrics?.size ?: 0
                    if (count > 0) {
                        TextButton(onClick = { confirmClearAll = true }) { Text("全部删除") }
                    }
                },
            )
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding()),
        ) {
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("封面（${covers?.size ?: "…"}）") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("歌词（${lyrics?.size ?: "…"}）") })
            }
            val bottom = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = padding.calculateBottomPadding() + 16.dp)
            if (tab == 0) {
                val list = covers
                when {
                    list == null -> Loading()
                    list.isEmpty() -> Empty("还没有下载过封面")
                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        contentPadding = bottom,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(list, key = { it.file.name }) { entry ->
                            CoverCell(entry) { viewingCover = entry }
                        }
                    }
                }
            } else {
                val list = lyrics
                when {
                    list == null -> Loading()
                    list.isEmpty() -> Empty("还没有下载过歌词")
                    else -> LazyColumn(contentPadding = bottom, modifier = Modifier.fillMaxSize()) {
                        items(list, key = { it.key }) { entry ->
                            LyricsRow(entry) { viewingLyrics = entry }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }

    viewingCover?.let { entry ->
        CoverPreviewDialog(
            entry = entry,
            onDelete = { vm.deleteCover(entry) { refresh++ }; viewingCover = null },
            onDismiss = { viewingCover = null },
        )
    }
    viewingLyrics?.let { entry ->
        LyricsPreviewDialog(
            entry = entry,
            vm = vm,
            onDelete = { vm.deleteLyricsEntry(entry) { refresh++ }; viewingLyrics = null },
            onChanged = { refresh++ },
            onDismiss = { viewingLyrics = null },
        )
    }
    if (confirmClearAll) {
        val isCovers = tab == 0
        ConfirmDialog(
            title = if (isCovers) "删除全部封面" else "删除全部歌词",
            message = if (isCovers) {
                "将删除 ${covers?.size ?: 0} 张从网上下载或手动更换的封面，以后播放时会重新下载。歌曲文件自带的封面不受影响。"
            } else {
                "将删除 ${lyrics?.size ?: 0} 首从网上下载或手动修改的歌词，下次播放时会重新搜索。本地 .lrc 文件不受影响。"
            },
            confirmLabel = "全部删除",
            onConfirm = {
                confirmClearAll = false
                if (isCovers) vm.clearDownloadedArtwork { refresh++ } else vm.clearDownloadedLyrics { refresh++ }
            },
            onDismiss = { confirmClearAll = false },
        )
    }
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun Empty(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 读取本地封面文件（缩小解码，省内存） */
@Composable
private fun rememberFileImage(file: File, sizePx: Int): ImageBitmap? {
    val image by produceState<ImageBitmap?>(initialValue = null, file.path, file.lastModified()) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= sizePx) sample *= 2
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
    }
    return image
}

private fun trackLabel(track: Track?): String =
    track?.let { "${it.title} · ${it.displayArtist}" } ?: "（歌曲已不在曲库）"

@Composable
private fun CoverCell(entry: CoverEntry, onClick: () -> Unit) {
    val image = rememberFileImage(entry.file, 240)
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
            if (image != null) {
                Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            if (entry.custom) {
                Text(
                    "手动",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp),
                )
            }
        }
        Text(
            entry.track?.title ?: "（歌曲已不在曲库）",
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun CoverPreviewDialog(entry: CoverEntry, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val image = rememberFileImage(entry.file, 800)
    var confirm by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(trackLabel(entry.track), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    if (image != null) {
                        Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        CircularProgressIndicator()
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (entry.custom) "手动更换的封面" else "自动下载的封面",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (confirm) {
                    Text(
                        if (entry.custom) "删除后恢复为歌曲自带的或自动下载的封面。" else "删除后这首歌 7 天内不再自动下载封面；想换一张请用播放页的\"更换封面\"。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        dismissButton = {
            TextButton(onClick = { if (confirm) onDelete() else confirm = true }) {
                Text(if (confirm) "确认删除" else "删除", color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
private fun LyricsRow(entry: DownloadedLyrics, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
    ) {
        Text(trackLabel(entry.track), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            listOfNotNull(
                if (entry.edited) "已手动修改" else null,
                entry.provider,
                "${entry.lineCount} 句",
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LyricsPreviewDialog(
    entry: DownloadedLyrics,
    vm: MainViewModel,
    onDelete: () -> Unit,
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    var reload by remember { mutableIntStateOf(0) }
    val lyrics by produceState<Lyrics?>(initialValue = null, entry.key, reload) { value = vm.readDownloadedLyrics(entry.key) }
    val rawText by produceState<String?>(initialValue = null, entry.key, reload) { value = vm.readDownloadedLyricsRaw(entry.key) }
    var confirm by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }

    val track = entry.track
    val current = lyrics
    if (editing && track != null && current != null) {
        LyricsEditorDialog(
            track = track,
            lyrics = current,
            raw = rawText,
            isEdited = entry.edited,
            startIndex = 0,
            vm = vm,
            onDismiss = { editing = false },
            onSaved = {
                reload++
                onChanged()
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(trackLabel(track), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 380.dp),
                ) {
                    if (current == null) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    } else {
                        LazyColumn {
                            items(current.lines) { line ->
                                Row(Modifier.padding(vertical = 2.dp)) {
                                    Text(
                                        "%02d:%02d".format(line.timeMs / 60000, line.timeMs / 1000 % 60),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.width(44.dp),
                                    )
                                    Text(line.text.ifEmpty { "♪" }, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                if (confirm) {
                    Text(
                        "删除后这首歌 7 天内不再自动下载歌词；想换一份请用播放页的换歌词按钮。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            Row {
                if (track != null && current != null) {
                    TextButton(onClick = { editing = true }) { Text("修改") }
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
        dismissButton = {
            TextButton(onClick = { if (confirm) onDelete() else confirm = true }) {
                Text(if (confirm) "确认删除" else "删除", color = MaterialTheme.colorScheme.error)
            }
        },
    )
}
