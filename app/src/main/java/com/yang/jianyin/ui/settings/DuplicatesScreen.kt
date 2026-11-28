package com.yang.jianyin.ui.settings

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.R
import com.yang.jianyin.data.Track
import com.yang.jianyin.library.ExactDuplicateGroup
import com.yang.jianyin.library.SameTitleGroup
import com.yang.jianyin.library.TrackDetailsLoader
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.ConfirmDialog
import com.yang.jianyin.ui.components.InfoDialog
import com.yang.jianyin.util.formatDuration

/**
 * 重复歌曲：
 * 1. 完全相同（大小、时长一致）：已自动只保留一份，可以删除多余的文件
 * 2. 同名歌曲（不同歌手/不同版本）：选择保留哪一首，或者全部保留
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicatesScreen(
    vm: MainViewModel,
    snackbar: SnackbarHostState,
    bottomBar: @Composable () -> Unit,
    onBack: () -> Unit,
) {
    val report by vm.duplicates.collectAsStateWithLifecycle()
    val playerState by vm.playerState.collectAsStateWithLifecycle()
    var showInfo by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<List<Track>?>(null) }
    var manualDelete by remember { mutableStateOf<List<Track>?>(null) }

    // 系统的"删除文件"确认对话框（Android 11+）
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        vm.onFilesDeleted(result.resultCode == Activity.RESULT_OK)
    }

    fun requestDelete(tracks: List<Track>) {
        val sender = runCatching { vm.deleteFilesRequest(tracks) }.getOrNull()
        if (sender != null) {
            deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
        } else {
            manualDelete = tracks
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("重复歌曲") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { showInfo = true }) {
                        Icon(painterResource(R.drawable.ic_info), contentDescription = "说明")
                    }
                },
            )
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (report.isEmpty) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("没有重复的歌曲 ✓", style = MaterialTheme.typography.titleMedium)
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = padding.calculateTopPadding() + 4.dp,
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // ---------------- 完全相同 ----------------
            if (report.exact.isNotEmpty()) {
                item(key = "exact_header") {
                    SectionHeader(
                        title = "完全相同（${report.exact.size} 组，已自动去重）",
                        action = "删除全部多余文件" to { confirmDelete = report.exact.flatMap { it.copies } },
                    )
                }
                items(report.exact, key = { "exact_" + it.kept.id }) { group ->
                    ExactGroupCard(group, onDelete = { confirmDelete = group.copies })
                }
            }

            // ---------------- 同名歌曲 ----------------
            if (report.sameTitle.isNotEmpty()) {
                item(key = "same_header") {
                    SectionHeader(
                        title = if (report.unresolvedCount > 0) {
                            "同名歌曲（${report.unresolvedCount} 组待选择）"
                        } else {
                            "同名歌曲（${report.sameTitle.size} 组）"
                        },
                        action = null,
                    )
                }
                items(report.sameTitle, key = { "same_" + it.key }) { group ->
                    SameTitleCard(
                        group = group,
                        playingId = playerState.currentTrackId,
                        onPlay = { t -> vm.play(t, listOf(t)) },
                        onKeep = { path -> vm.setDuplicateChoice(group.key, path) },
                        onUndo = { vm.setDuplicateChoice(group.key, null) },
                        onDeleteHidden = { confirmDelete = group.hidden },
                    )
                }
            }
        }
    }

    confirmDelete?.let { list ->
        ConfirmDialog(
            title = "删除 ${list.size} 个文件",
            message = "将从手机里永久删除这些文件（接着系统会再确认一次）：\n\n" +
                list.take(8).joinToString("\n") { "• " + it.path } +
                if (list.size > 8) "\n…等 ${list.size} 个" else "",
            confirmLabel = "删除",
            onConfirm = {
                confirmDelete = null
                requestDelete(list)
            },
            onDismiss = { confirmDelete = null },
        )
    }
    manualDelete?.let { list ->
        InfoDialog(
            title = "请手动删除",
            message = "当前系统版本不支持在简音里直接删除文件，请用\"文件管理\"删除以下文件，然后在设置里重新扫描：\n\n" +
                list.joinToString("\n") { it.path },
            onDismiss = { manualDelete = null },
        )
    }
    if (showInfo) {
        InfoDialog(
            title = "重复歌曲说明",
            message = "• 完全相同：文件大小和时长一模一样，是同一首歌的多份拷贝。曲库里自动只显示一份（保留路径最短的），多余的文件可以在这里删除，省空间\n\n" +
                "• 同名歌曲：歌名相同（会忽略\"(Live)\"\"_HQ\"等标记），但歌手或版本不同。点\"保留\"选择曲库里显示哪一首，其余的隐藏（文件不删除）；点\"都保留\"则全部显示、不再提示\n\n" +
                "• 隐藏的歌如果已经在歌单或\"我喜欢\"里，仍然可以播放\n\n" +
                "• 选错了可以点\"重新选择\"",
            onDismiss = { showInfo = false },
        )
    }
}

@Composable
private fun SectionHeader(title: String, action: Pair<String, () -> Unit>?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (action != null) {
            TextButton(onClick = action.second) { Text(action.first) }
        }
    }
}

@Composable
private fun GroupCard(content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) { content() }
    }
}

@Composable
private fun ExactGroupCard(group: ExactDuplicateGroup, onDelete: () -> Unit) {
    GroupCard {
        Text(
            "${group.kept.title} · ${group.kept.displayArtist}",
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${formatDuration(group.kept.durationMs)} · ${TrackDetailsLoader.formatSize(group.kept.size)} · 共 ${group.copies.size + 1} 份",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        PathLine("保留", group.kept.path, highlight = true)
        group.copies.forEach { PathLine("多余", it.path, highlight = false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onDelete) { Text("删除多余文件") }
        }
    }
}

@Composable
private fun PathLine(label: String, path: String, highlight: Boolean) {
    Row(verticalAlignment = Alignment.Top) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(32.dp),
        )
        Text(
            path,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SameTitleCard(
    group: SameTitleGroup,
    playingId: Long?,
    onPlay: (Track) -> Unit,
    onKeep: (String) -> Unit,
    onUndo: () -> Unit,
    onDeleteHidden: () -> Unit,
) {
    GroupCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                group.title,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    !group.resolved -> "待选择"
                    group.keepAll -> "都保留"
                    else -> "已选择"
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (group.resolved) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(4.dp))
        group.tracks.forEachIndexed { i, t ->
            if (i > 0) HorizontalDivider()
            val kept = group.keptPath == t.path
            val hidden = group.resolved && !group.keepAll && !kept
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onKeep(t.path) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = kept || group.keepAll, onClick = { onKeep(t.path) })
                Column(Modifier.weight(1f)) {
                    Text(
                        t.displayArtist + (if (hidden) "（已隐藏）" else ""),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (hidden) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(
                            t.album?.takeIf { it.isNotBlank() },
                            formatDuration(t.durationMs),
                            TrackDetailsLoader.formatSize(t.size),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        t.path,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { onPlay(t) }) {
                    Icon(
                        painterResource(R.drawable.ic_play),
                        contentDescription = "试听",
                        tint = if (t.id == playingId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            if (group.resolved) {
                TextButton(onClick = onUndo) { Text("重新选择") }
            }
            if (group.hidden.isNotEmpty()) {
                TextButton(onClick = onDeleteHidden) { Text("删除隐藏的文件") }
            }
            if (!group.keepAll) {
                OutlinedButton(onClick = { onKeep(SameTitleGroup.KEEP_ALL) }) { Text("都保留") }
            }
        }
    }
}
