package com.yang.jianyin.ui.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.R
import com.yang.jianyin.ai.AiPlaylistResult
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.data.QueueSource
import com.yang.jianyin.ui.components.TrackList
import kotlinx.coroutines.launch

private val EXAMPLES = listOf(
    "适合开车听的快歌",
    "下雨天听的安静歌",
    "跑步时听的歌",
    "90年代经典老歌",
    "睡前放松",
    "伤感情歌",
)

private val COUNTS = listOf(10, 20, 30, 50)

/** 一句话生成歌单：AI 只从你的曲库里挑歌，预览满意后保存为歌单或直接播放 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiPlaylistScreen(
    vm: MainViewModel,
    snackbar: SnackbarHostState,
    bottomBar: @Composable () -> Unit,
    onBack: () -> Unit,
) {
    val config by vm.aiConfig.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var request by rememberSaveable { mutableStateOf("") }
    var count by rememberSaveable { mutableIntStateOf(20) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<AiPlaylistResult?>(null) }
    var name by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }

    fun generate() {
        scope.launch {
            loading = true
            error = null
            try {
                val r = vm.generateAiPlaylist(request.trim(), count)
                result = r
                name = r.name
                saved = false
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // 换歌、重新搜索、关闭窗口时取消，不算失败
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            }
            loading = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("自动歌单") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回")
                    }
                },
            )
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        TrackList(
            tracks = result?.tracks ?: emptyList(),
            vm = vm,
            contentPadding = padding,
            source = result?.let { QueueSource.autoPlaylist(it.name) },
            header = {
                // ---- 输入 ----
                item(key = "input") {
                    Column(Modifier.padding(16.dp)) {
                        OutlinedTextField(
                            value = request,
                            onValueChange = { request = it.take(200) },
                            label = { Text("想听什么样的歌？") },
                            placeholder = { Text("比如：适合开车听的快歌") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            EXAMPLES.forEach { example ->
                                SuggestionChip(onClick = { request = example }, label = { Text(example) })
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("数量", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.width(12.dp))
                            COUNTS.forEach { n ->
                                FilterChip(
                                    selected = count == n,
                                    onClick = { count = n },
                                    label = { Text("$n") },
                                    modifier = Modifier.padding(end = 6.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = ::generate,
                            enabled = !loading && request.isNotBlank() && config.ready,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (loading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("AI 正在挑选…")
                            } else {
                                Text(if (result == null) "生成歌单" else "重新生成")
                            }
                        }
                        if (!config.ready) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "请先在 设置 → AI 文字 中开启并填写 API Key",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        error?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                // ---- 结果：改名、保存、播放 ----
                result?.let { r ->
                    item(key = "result") {
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            HorizontalDivider()
                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it.take(30) },
                                label = { Text("歌单名称") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Button(
                                    onClick = {
                                        vm.createPlaylist(name.ifBlank { r.name }, r.tracks.map { it.id })
                                        saved = true
                                    },
                                    enabled = !saved,
                                ) { Text(if (saved) "已保存" else "保存为歌单") }
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(onClick = { vm.playAll(r.tracks, QueueSource.autoPlaylist(r.name)) }) { Text("直接播放") }
                            }
                            Text(
                                "共 ${r.tracks.size} 首，全部来自你的曲库",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                    }
                }
            },
        )
    }
}
