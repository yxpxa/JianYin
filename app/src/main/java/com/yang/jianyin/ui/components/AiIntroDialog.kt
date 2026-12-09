package com.yang.jianyin.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yang.jianyin.ai.AiIntro
import com.yang.jianyin.data.Track
import com.yang.jianyin.ui.MainViewModel

/** AI 介绍弹窗：歌曲 / 歌手 / 专辑 三段介绍。首次生成后缓存，可"重新生成"。 */
@Composable
fun AiIntroDialog(track: Track, vm: MainViewModel, onDismiss: () -> Unit) {
    var intro by remember(track.id) { mutableStateOf<AiIntro?>(null) }
    var error by remember(track.id) { mutableStateOf<String?>(null) }
    var loading by remember(track.id) { mutableStateOf(true) }
    // 每次 +1 触发一次请求；> 0 时表示"重新生成"（不读缓存）
    var requestCount by remember(track.id) { mutableIntStateOf(0) }

    LaunchedEffect(track.id, requestCount) {
        loading = true
        error = null
        try {
            intro = vm.aiIntro(track, refresh = requestCount > 0)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // 换歌、重新搜索、关闭窗口时取消，不算失败
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "AI 介绍 · ${track.title}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            val current = intro
            when {
                loading -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }

                error != null -> Text(
                    text = error.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                )

                current != null -> SelectionContainer {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        IntroSection("歌曲", current.song)
                        IntroSection("歌手 · ${track.displayArtist}", current.artist)
                        IntroSection("专辑" + (track.album?.let { " · $it" } ?: ""), current.album)
                        Text(
                            text = "以上内容由 AI 生成，仅供参考",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        dismissButton = {
            TextButton(onClick = { requestCount++ }, enabled = !loading) { Text("重新生成") }
        },
    )
}

@Composable
private fun IntroSection(title: String, body: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(4.dp))
    Text(body, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp))
    Spacer(Modifier.height(14.dp))
}
