package com.yang.jianyin.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yang.jianyin.R
import com.yang.jianyin.ai.AiIntro
import com.yang.jianyin.data.Track
import com.yang.jianyin.ui.MainViewModel

/**
 * 播放页第三页：AI 介绍（歌曲 / 歌手 / 专辑）。
 * - 生成过的直接显示（保存在本地，切歌回来、重开 App 都不用再生成）
 * - 没生成过的显示"生成 AI 介绍"按钮，点了才联网
 * - 底部"重新生成"
 */
@Composable
fun AiIntroPage(
    track: Track?,
    vm: MainViewModel,
    /** AI 已开启并填了 Key */
    aiReady: Boolean,
    /** ⋮ 菜单 → AI 介绍：如果还没有介绍就生成；处理后调用 onGenerateHandled 清掉 */
    generateRequested: Boolean,
    onGenerateHandled: () -> Unit,
    onOpenAiSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var intro by remember(track?.id) { mutableStateOf<AiIntro?>(null) }
    var checked by remember(track?.id) { mutableStateOf(false) } // 已经查过本地缓存
    var loading by remember(track?.id) { mutableStateOf(false) }
    var error by remember(track?.id) { mutableStateOf<String?>(null) }
    // 每次 +1 发起一次请求：1 = 生成，>1 = 重新生成（不读缓存）
    var request by remember(track?.id) { mutableIntStateOf(0) }

    // 切歌：先看本地有没有保存过
    LaunchedEffect(track?.id) {
        intro = track?.let { vm.cachedAiIntro(it.id) }
        checked = true
    }
    // ⋮ 菜单 → AI 介绍：没有就生成
    LaunchedEffect(generateRequested, checked) {
        if (!generateRequested || !checked) return@LaunchedEffect
        if (intro == null && !loading && aiReady && request == 0) request = 1
        onGenerateHandled()
    }
    LaunchedEffect(track?.id, request) {
        val t = track ?: return@LaunchedEffect
        if (request == 0) return@LaunchedEffect
        loading = true
        error = null
        try {
            intro = vm.aiIntro(t, refresh = request > 1)
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
        loading = false
    }

    Box(modifier.fillMaxSize()) {
        val current = intro
        when {
            track == null -> Unit

            loading -> Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                Spacer(Modifier.height(12.dp))
                Text("AI 正在写介绍…", style = MaterialTheme.typography.bodyMedium)
            }

            current != null -> Column(Modifier.fillMaxSize()) {
                SelectionContainer(Modifier.weight(1f)) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp),
                    ) {
                        Section("歌曲", current.song)
                        Section("歌手 · ${track.displayArtist}", current.artist)
                        Section("专辑" + (track.album?.let { " · $it" } ?: ""), current.album)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "AI 生成，仅供参考",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (aiReady) {
                        TextButton(onClick = { request = if (request < 1) 2 else request + 1 }) {
                            Icon(painterResource(R.drawable.ic_refresh), contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("重新生成")
                        }
                    }
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }

            else -> Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_ai),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp),
                )
                Spacer(Modifier.height(12.dp))
                Text("AI 介绍", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (aiReady) {
                        "由 AI 介绍这首歌、歌手和专辑。生成一次后保存在手机上，下次直接显示。"
                    } else {
                        "需要先在 设置 → AI 文字 里开启并填写 DeepSeek Key。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                if (aiReady) {
                    FilledTonalButton(onClick = { request = 1 }, enabled = checked) { Text("生成 AI 介绍") }
                } else {
                    FilledTonalButton(onClick = onOpenAiSettings) { Text("去设置") }
                }
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, body: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(4.dp))
    Text(body, style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(16.dp))
}
