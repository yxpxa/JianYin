package com.yang.jianyin.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.yang.jianyin.data.Track
import com.yang.jianyin.ui.MainViewModel

/** 歌曲详情弹窗：标签、码率、采样率、文件大小、路径等。文字可长按选择复制；可以编辑歌名、歌手、专辑。 */
@Composable
fun TrackDetailsDialog(
    track: Track,
    vm: MainViewModel,
    onDismiss: () -> Unit,
    onEdited: () -> Unit = {},
) {
    val context = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    if (editing) {
        EditTrackDialog(track = track, vm = vm, onDismiss = onDismiss, onSaved = onEdited)
        return
    }
    val rows by produceState<List<Pair<String, String>>?>(initialValue = null, track.id) {
        value = vm.trackDetails(track)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("歌曲详情") },
        text = {
            val loaded = rows
            if (loaded == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            } else {
                SelectionContainer {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        loaded.forEach { (label, value) ->
                            Row(Modifier.padding(vertical = 4.dp)) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(72.dp),
                                )
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { editing = true }) { Text("编辑信息") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    copyToClipboard(context, track.path)
                    vm.toast("已复制文件路径")
                },
            ) { Text("复制路径") }
        },
    )
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("path", text))
}
