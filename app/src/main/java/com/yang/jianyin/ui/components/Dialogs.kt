package com.yang.jianyin.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.rotate
import kotlin.math.roundToInt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yang.jianyin.R
import com.yang.jianyin.data.PlaylistSummary
import com.yang.jianyin.playback.SleepTimer
import com.yang.jianyin.playback.SleepTimerState
import com.yang.jianyin.util.formatDuration
import kotlinx.coroutines.delay

/** 输入一行文字的对话框（新建/重命名歌单、填写 API Key 等） */
@Composable
fun TextInputDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    placeholder: String = "歌单名称",
    maxLength: Int = 40,
    allowEmpty: Boolean = false,
) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(maxLength) },
                singleLine = true,
                placeholder = { Text(placeholder) },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text.trim()) }, enabled = allowEmpty || text.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 说明弹窗：把较长的说明文字放在这里，页面上只放一个 ⓘ 按钮，避免拥挤 */
@Composable
fun InfoDialog(title: String, message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } },
    )
}

/** 确认对话框（删除歌单、清空记录） */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirmLabel, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 选择要加入的歌单；也可以新建 */
@Composable
fun AddToPlaylistDialog(
    playlists: List<PlaylistSummary>,
    onPick: (Long) -> Unit,
    onCreateNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加到歌单") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onCreateNew)
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text("新建歌单", color = MaterialTheme.colorScheme.primary)
                    }
                    HorizontalDivider()
                }
                items(playlists, key = { it.id }) { p ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(p.id) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(p.name, modifier = Modifier.weight(1f))
                        Text(
                            "${p.trackCount} 首",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 睡眠定时器剩余时间（每秒刷新） */
@Composable
fun rememberSleepRemaining(state: SleepTimerState): Long {
    var remaining by remember { mutableLongStateOf(state.remainingMs()) }
    LaunchedEffect(state) {
        while (true) {
            remaining = state.remainingMs()
            if (state.endAtElapsed == null) break
            delay(1000)
        }
    }
    return remaining
}

/** 睡眠定时器的文字说明，例如"28:15 后停止"；未开启时返回 null */
@Composable
fun sleepTimerLabel(state: SleepTimerState): String? {
    val remaining = rememberSleepRemaining(state)
    return when {
        state.stopAfterCurrent -> "播完本首后停止"
        state.endAtElapsed != null -> "${formatDuration(remaining)} 后停止"
        else -> null
    }
}

/** 睡眠定时时长文字：45 分钟 / 2 小时 / 1 小时 20 分钟 */
fun sleepMinutesLabel(minutes: Int): String = when {
    minutes < 60 -> "$minutes 分钟"
    minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
}

/** 睡眠定时器设置；"自定义"展开后用滑块选时长（5 分钟一档，−/+ 按 1 分钟微调），记住上次的值 */
@Composable
fun SleepTimerDialog(
    state: SleepTimerState,
    customMinutes: Int,
    onStart: (Int) -> Unit,
    onStartCustom: (Int) -> Unit,
    onStopAfterCurrent: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val label = sleepTimerLabel(state)
    var customOpen by remember { mutableStateOf(false) }
    var custom by remember { mutableIntStateOf(customMinutes.coerceIn(1, SLEEP_CUSTOM_MAX)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("睡眠定时") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (label != null) {
                    Text(
                        "当前：$label",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                SleepTimer.OPTIONS.forEach { minutes ->
                    DialogOption(sleepMinutesLabel(minutes)) { onStart(minutes); onDismiss() }
                }
                DialogOption("播完当前歌曲后停止") { onStopAfterCurrent(); onDismiss() }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { customOpen = !customOpen }
                        .padding(vertical = 12.dp),
                ) {
                    Text(
                        "自定义",
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (customOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (!customOpen) {
                        Text(
                            sleepMinutesLabel(custom),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        painterResource(R.drawable.ic_expand_more),
                        contentDescription = null,
                        modifier = Modifier.rotate(if (customOpen) 180f else 0f),
                    )
                }
                if (customOpen) {
                    val endAt = remember(custom) {
                        java.time.LocalTime.now().plusMinutes(custom.toLong())
                            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(sleepMinutesLabel(custom), style = MaterialTheme.typography.titleMedium)
                        Text(
                            "  约 $endAt 停止",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 2.dp),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { custom = (custom - 1).coerceAtLeast(1) }, modifier = Modifier.size(36.dp)) {
                            Text("−", style = MaterialTheme.typography.titleLarge)
                        }
                        Slider(
                            value = custom.toFloat(),
                            onValueChange = { v ->
                                // 拖动时按 5 分钟一档
                                custom = ((v / 5f).roundToInt() * 5).coerceIn(5, SLEEP_CUSTOM_MAX)
                            },
                            valueRange = 1f..SLEEP_CUSTOM_MAX.toFloat(),
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { custom = (custom + 1).coerceAtMost(SLEEP_CUSTOM_MAX) }, modifier = Modifier.size(36.dp)) {
                            Text("+", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    TextButton(
                        onClick = { onStartCustom(custom); onDismiss() },
                        modifier = Modifier.align(Alignment.End),
                    ) { Text("开始定时") }
                }
                Text(
                    "到时间后音量会在 10 秒内逐渐减小再暂停。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            if (state.active) {
                TextButton(onClick = { onCancel(); onDismiss() }) { Text("取消定时") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** 自定义睡眠定时最长 8 小时 */
private const val SLEEP_CUSTOM_MAX = 480

@Composable
private fun DialogOption(text: String, onClick: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
    )
}

/** 居中显示的提示（空列表、无权限等） */
@Composable
fun CenterMessage(
    padding: PaddingValues,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            content()
        }
    }
}

/** 空状态：图标 + 标题 + 说明 */
@Composable
fun EmptyState(
    padding: PaddingValues,
    title: String,
    message: String,
    action: (@Composable () -> Unit)? = null,
) {
    CenterMessage(padding) {
        Icon(
            painter = painterResource(R.drawable.ic_music_note),
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.padding(top = 12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.padding(top = 6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (action != null) {
            Spacer(Modifier.padding(top = 20.dp))
            action()
        }
    }
}
