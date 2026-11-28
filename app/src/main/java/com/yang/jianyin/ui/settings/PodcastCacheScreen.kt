package com.yang.jianyin.ui.settings

import android.media.MediaPlayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yang.jianyin.R
import com.yang.jianyin.ai.AiPodcast
import com.yang.jianyin.ai.PODCAST_NAME
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.ConfirmDialog
import java.util.Locale

/**
 * 已生成的 AI 播客：可以试听、看剧本，不满意的单独删除（下次播放这首歌会重新生成）。
 * 不同语音服务生成的统一按歌曲保存，换了服务照样能播。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastCacheScreen(
    vm: MainViewModel,
    snackbar: SnackbarHostState,
    bottomBar: @Composable () -> Unit,
    onBack: () -> Unit,
) {
    var refresh by remember { mutableIntStateOf(0) }
    val entries by produceState<List<AiPodcast.CacheEntry>?>(initialValue = null, refresh) { value = vm.podcastCacheList() }
    var playingKey by remember { mutableStateOf<String?>(null) }
    var expandedKey by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<AiPodcast.CacheEntry?>(null) }
    var confirmAll by remember { mutableStateOf(false) }

    val player = remember { MediaPlayer() }
    DisposableEffect(Unit) {
        onDispose { runCatching { player.release() } }
    }

    fun stopPreview() {
        runCatching { if (player.isPlaying) player.stop() }
        runCatching { player.reset() }
        playingKey = null
    }

    fun preview(entry: AiPodcast.CacheEntry) {
        val file = entry.audio ?: return
        if (playingKey == entry.key) {
            stopPreview()
            return
        }
        stopPreview()
        vm.pauseMusic() // 试听时先停音乐
        runCatching {
            player.setDataSource(file.path)
            player.setOnCompletionListener { playingKey = null }
            player.prepare()
            player.start()
            playingKey = entry.key
        }.onFailure { vm.toast("无法播放：${it.message ?: it.javaClass.simpleName}") }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("已生成的 $PODCAST_NAME") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回")
                    }
                },
                actions = {
                    if (!entries.isNullOrEmpty()) {
                        TextButton(onClick = { confirmAll = true }) { Text("全部删除") }
                    }
                },
            )
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val list = entries
        when {
            list == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            list.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("还没有生成过", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(list, key = { it.key }) { entry ->
                    CacheRow(
                        entry = entry,
                        playing = playingKey == entry.key,
                        expanded = expandedKey == entry.key,
                        onToggleExpand = { expandedKey = if (expandedKey == entry.key) null else entry.key },
                        onPlay = { preview(entry) },
                        onDelete = { deleting = entry },
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    deleting?.let { entry ->
        ConfirmDialog(
            title = "删除这段 $PODCAST_NAME",
            message = "《${entry.title}》的语音和剧本会被删除，下次播放这首歌时重新生成（重新计费）。",
            confirmLabel = "删除",
            onConfirm = {
                if (playingKey == entry.key) stopPreview()
                deleting = null
                vm.deletePodcastEntry(entry.key) { refresh++ }
            },
            onDismiss = { deleting = null },
        )
    }
    if (confirmAll) {
        ConfirmDialog(
            title = "全部删除",
            message = "删除全部 ${entries?.size ?: 0} 段 $PODCAST_NAME 的语音和剧本。以后再播这些歌会重新生成（重新计费）。",
            confirmLabel = "全部删除",
            onConfirm = {
                stopPreview()
                confirmAll = false
                vm.clearPodcastCache { refresh++ }
            },
            onDismiss = { confirmAll = false },
        )
    }
}

@Composable
private fun CacheRow(
    entry: AiPodcast.CacheEntry,
    playing: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleExpand)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    listOf(entry.title, entry.artist).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    summary(entry),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (entry.audio != null) {
                IconButton(onClick = onPlay) {
                    Icon(
                        painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = if (playing) "停止试听" else "试听",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "删除")
            }
        }
        if (expanded) {
            Spacer(Modifier.height(4.dp))
            if (entry.reason.isNotBlank()) {
                Text(
                    "AI：${entry.reason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            entry.lines.forEach { line ->
                Text(
                    "${if (line.speaker == "B") "B" else "A"}${if (line.tone.isNotBlank()) "（${line.tone}）" else ""}：${line.text}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 2.dp, end = 12.dp),
                )
            }
        }
    }
}

private fun summary(entry: AiPodcast.CacheEntry): String {
    if (entry.audio == null) return "不插播" + if (entry.reason.isNotBlank()) "（点开看原因）" else ""
    val parts = mutableListOf<String>()
    parts += when (entry.format) {
        "solo" -> "单人讲述"
        else -> "双人对谈"
    }
    if (entry.flavor.isNotBlank()) parts += entry.flavor
    if (entry.engine.isNotBlank()) parts += entry.engine
    if (entry.durationSec > 0) parts += "${entry.durationSec.toInt()} 秒"
    parts += if (entry.sizeBytes >= 1024 * 1024) {
        String.format(Locale.US, "%.1f MB", entry.sizeBytes / 1024f / 1024f)
    } else {
        "${(entry.sizeBytes + 1023) / 1024} KB"
    }
    return parts.joinToString(" · ")
}
