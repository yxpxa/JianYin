package com.yang.jianyin.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yang.jianyin.R
import com.yang.jianyin.ai.AiService
import com.yang.jianyin.data.Track
import com.yang.jianyin.ui.MainViewModel
import kotlinx.coroutines.launch

/**
 * 编辑当前歌曲的标签：
 * - 词表里的标签点一下选中/取消
 * - 也可以输入自定义标签（比如"跑步"、"KTV"），自定义标签同样能用来搜索和生成自动歌单
 * - "AI 重新打标签"会让 AI 重新判断（结果先填到这里，点"保存"才生效）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagEditorDialog(
    track: Track,
    initialTags: List<String>,
    aiReady: Boolean,
    vm: MainViewModel,
    onDismiss: () -> Unit,
) {
    val selected = remember(track.id) {
        mutableStateListOf<String>().apply { addAll(initialTags.filter { it != AiService.UNKNOWN_TAG }) }
    }
    var input by remember(track.id) { mutableStateOf("") }
    var aiLoading by remember(track.id) { mutableStateOf(false) }
    var aiError by remember(track.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val vocabulary = remember { AiService.TAG_VOCABULARY.flatMap { it.second }.toSet() }

    fun toggle(tag: String) {
        if (tag in selected) selected.remove(tag) else selected.add(tag)
    }

    fun addInput() {
        val tag = input.trim().take(12)
        if (tag.isNotEmpty() && tag !in selected) selected.add(tag)
        input = ""
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "标签 · ${track.title}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((group, words) in AiService.TAG_VOCABULARY) {
                    Text(
                        text = group,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (word in words) {
                            FilterChip(
                                selected = word in selected,
                                onClick = { toggle(word) },
                                label = { Text(word) },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }

                // ---- 自定义标签 ----
                Text(
                    text = "自定义",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val custom = selected.filter { it !in vocabulary }
                if (custom.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (tag in custom) {
                            InputChip(
                                selected = true,
                                onClick = { selected.remove(tag) },
                                label = { Text(tag) },
                                trailingIcon = {
                                    Icon(
                                        painterResource(R.drawable.ic_close),
                                        contentDescription = "删除",
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it.take(12) },
                        placeholder = { Text("比如：跑步、KTV") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(4.dp))
                    TextButton(onClick = ::addInput, enabled = input.isNotBlank()) { Text("添加") }
                }

                // ---- AI 重新打标签 ----
                if (aiReady) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            enabled = !aiLoading,
                            onClick = {
                                aiLoading = true
                                aiError = null
                                scope.launch {
                                    try {
                                        val tags = vm.aiTagTrack(track)
                                        selected.clear()
                                        selected.addAll(tags.filter { it != AiService.UNKNOWN_TAG })
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e // 换歌、重新搜索、关闭窗口时取消，不算失败
                                    } catch (e: Exception) {
                                        aiError = e.message ?: e.javaClass.simpleName
                                    }
                                    aiLoading = false
                                }
                            },
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_ai),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("AI 重新打标签")
                        }
                        if (aiLoading) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        }
                    }
                    aiError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !aiLoading,
                onClick = {
                    if (input.isNotBlank()) addInput()
                    vm.saveTags(track.id, selected.toList())
                    onDismiss()
                },
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
