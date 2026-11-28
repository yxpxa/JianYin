package com.yang.jianyin.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.data.PlaylistEq
import com.yang.jianyin.playback.presetLabel
import com.yang.jianyin.ui.MainViewModel

/**
 * 给歌单指定均衡器：播放这个歌单时自动使用（单曲指定的优先），换到别的列表时恢复全局设置。
 */
@Composable
fun PlaylistEqDialog(playlistId: Long, playlistName: String, vm: MainViewModel, onDismiss: () -> Unit) {
    EqChoiceDialog(
        title = "均衡器 · $playlistName",
        hint = null,
        followLabel = "跟随全局设置",
        current = remember(playlistId) { vm.playlistEq(playlistId) },
        vm = vm,
        onPick = { vm.setPlaylistEq(playlistId, it) },
        onDismiss = onDismiss,
    )
}

/**
 * 给某首歌单独指定均衡器：优先级最高（高于歌单和全局），不管从哪里播放都用它。
 */
@Composable
fun TrackEqDialog(trackId: Long, trackTitle: String, vm: MainViewModel, onDismiss: () -> Unit) {
    EqChoiceDialog(
        title = "均衡器 · $trackTitle",
        hint = null,
        followLabel = "跟随歌单或全局",
        current = remember(trackId) { vm.trackEq(trackId) },
        vm = vm,
        onPick = { vm.setTrackEq(trackId, it) },
        onDismiss = onDismiss,
    )
}

@Composable
private fun EqChoiceDialog(
    title: String,
    hint: String?,
    followLabel: String,
    current: PlaylistEq,
    vm: MainViewModel,
    onPick: (PlaylistEq) -> Unit,
    onDismiss: () -> Unit,
) {
    val effects by vm.effectsState.collectAsStateWithLifecycle()

    fun pick(eq: PlaylistEq) {
        onPick(eq)
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 2) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (hint != null) {
                    Text(
                        hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Option(followLabel, current is PlaylistEq.FollowGlobal) { pick(PlaylistEq.FollowGlobal) }
                Option("关闭均衡器", current is PlaylistEq.Off) { pick(PlaylistEq.Off) }
                effects.presets.forEachIndexed { i, name ->
                    Option(presetLabel(name), current is PlaylistEq.Preset && current.index == i) { pick(PlaylistEq.Preset(i, name)) }
                }
                val snapshot = vm.currentEqSnapshot()
                Option(
                    if (current is PlaylistEq.Custom) "自定义（已保存）" else "使用现在的均衡器设置",
                    current is PlaylistEq.Custom,
                    enabled = snapshot != null || current is PlaylistEq.Custom,
                ) {
                    if (snapshot != null) pick(snapshot) else onDismiss()
                }
                if (current is PlaylistEq.Custom && snapshot != null) {
                    TextButton(onClick = { pick(snapshot) }) { Text("用现在的均衡器设置更新") }
                }
                if (!effects.available) {
                    Text(
                        "均衡器暂时不可用（先播放一首歌再打开），预设列表会在可用后显示。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun Option(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
