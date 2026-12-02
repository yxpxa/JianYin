package com.yang.jianyin.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.BuildConfig
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.update.AppUpdate
import com.yang.jianyin.update.UpdateInfo
import com.yang.jianyin.update.UpdateUiState
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay

/**
 * 检查更新弹窗：检查中 → 已是最新（3 秒后自动关闭）/ 发现新版本 → 下载中 → 安装。
 * 状态在 ViewModel 里，关掉弹窗再打开不会重新下载。
 */
@Composable
fun UpdateDialog(vm: MainViewModel) {
    val state by vm.updateState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val openGitHub = {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdate.GITHUB_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        Unit
    }

    when (val s = state) {
        UpdateUiState.Idle -> Unit

        UpdateUiState.Checking -> AlertDialog(
            onDismissRequest = vm::dismissUpdate,
            title = { Text("检查更新") },
            text = {
                Column {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("正在查询最新版本…")
                }
            },
            confirmButton = { TextButton(onClick = vm::dismissUpdate) { Text("取消") } },
        )

        is UpdateUiState.UpToDate -> {
            // 3 秒后自动关闭，不用再点
            LaunchedEffect(s) {
                delay(3_000)
                vm.dismissUpdate()
            }
            AlertDialog(
                onDismissRequest = vm::dismissUpdate,
                title = { Text("当前已经是最新版本") },
                text = { Text("v${BuildConfig.VERSION_NAME}") },
                confirmButton = { TextButton(onClick = vm::dismissUpdate) { Text("好的") } },
            )
        }

        is UpdateUiState.Available -> AlertDialog(
            onDismissRequest = vm::dismissUpdate,
            title = { Text("发现新版本 v${s.info.versionName}") },
            text = { ReleaseNotes(s.info) },
            confirmButton = { TextButton(onClick = { vm.downloadUpdate(s.info) }) { Text("下载并安装") } },
            dismissButton = { TextButton(onClick = vm::dismissUpdate) { Text("以后再说") } },
        )

        is UpdateUiState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("正在下载 v${s.info.versionName}") },
            text = {
                Column {
                    if (s.total > 0) {
                        LinearProgressIndicator(progress = { (s.done.toFloat() / s.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "从${s.label}下载：${mb(s.done)}" + if (s.total > 0) " / ${mb(s.total)}" else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "太慢或失败会自动换下一个地址",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { TextButton(onClick = vm::dismissUpdate) { Text("取消") } },
        )

        is UpdateUiState.Downloaded -> AlertDialog(
            onDismissRequest = vm::dismissUpdate,
            title = { Text("下载完成") },
            text = {
                Text(
                    "v${s.info.versionName} 已下载" + (if (s.info.sha256.isNotEmpty()) "并通过校验" else "") +
                        "。点\"安装\"后按系统提示完成更新，歌单、设置都会保留。",
                )
            },
            confirmButton = { TextButton(onClick = { vm.installUpdate(s.file) }) { Text("安装") } },
            dismissButton = { TextButton(onClick = vm::dismissUpdate) { Text("稍后") } },
        )

        is UpdateUiState.Failed -> AlertDialog(
            onDismissRequest = vm::dismissUpdate,
            title = { Text("更新失败") },
            text = { Text(s.message) },
            confirmButton = {
                val info = s.info
                if (info != null) {
                    TextButton(onClick = { vm.downloadUpdate(info) }) { Text("重试") }
                } else {
                    TextButton(onClick = vm::checkUpdate) { Text("重试") }
                }
            },
            dismissButton = { TextButton(onClick = openGitHub) { Text("去 GitHub 下载") } },
        )
    }
}

@Composable
private fun ReleaseNotes(info: UpdateInfo) {
    Column(
        Modifier
            .heightIn(max = 360.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            "当前 v${BuildConfig.VERSION_NAME}" + (if (info.size > 0) " · 安装包 ${mb(info.size)}" else "") + " · 来自${info.checkedFrom}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (info.notes.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(info.notes.trim(), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun mb(bytes: Long): String = "%.1f MB".format(bytes / 1048576.0)
