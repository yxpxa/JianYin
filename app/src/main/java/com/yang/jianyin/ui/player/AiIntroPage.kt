package com.yang.jianyin.ui.player

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.yang.jianyin.R
import com.yang.jianyin.ai.AiIntro
import com.yang.jianyin.data.Track
import com.yang.jianyin.ui.MainViewModel
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * 播放页第三页：AI 介绍（歌曲 / 歌手 / 专辑）。
 * - 生成过的直接显示（保存在本地，切歌回来、重开 App 都不用再生成）
 * - 没生成过的显示"生成 AI 介绍"按钮，点了才联网
 * - 重新生成在播放页 ⋮ 菜单里（有介绍时菜单项显示为"重新生成 AI 介绍"）
 */
@Composable
fun AiIntroPage(
    track: Track?,
    vm: MainViewModel,
    /** AI 已开启并填了 Key */
    aiReady: Boolean,
    /** ⋮ 菜单 → AI 介绍：没有介绍就生成，已有介绍就重新生成；处理后调用 onGenerateHandled 清掉 */
    generateRequested: Boolean,
    onGenerateHandled: () -> Unit,
    /** 这首歌现在有没有介绍（菜单据此显示"AI 介绍"或"重新生成 AI 介绍"） */
    onIntroAvailable: (Boolean) -> Unit,
    onOpenAiSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var intro by remember(track?.id) { mutableStateOf<AiIntro?>(null) }
    var checked by remember(track?.id) { mutableStateOf(false) } // 已经查过本地缓存
    var loading by remember(track?.id) { mutableStateOf(false) }
    var error by remember(track?.id) { mutableStateOf<String?>(null) }
    // 每次 +1 发起一次请求：1 = 生成，>1 = 重新生成（不读缓存）
    var request by remember(track?.id) { mutableIntStateOf(0) }

    var editingPrompt by remember { mutableStateOf(false) }
    val introVersion by vm.aiIntroVersion.collectAsStateWithLifecycle()

    // 切歌（或介绍被删除）：先看本地有没有保存过
    LaunchedEffect(track?.id, introVersion) {
        intro = track?.let { vm.cachedAiIntro(it.id) }
        checked = true
    }
    LaunchedEffect(intro, checked) { onIntroAvailable(checked && intro != null) }
    // ⋮ 菜单 → AI 介绍：没有就生成，有了就重新生成
    LaunchedEffect(generateRequested, checked) {
        if (!generateRequested || !checked) return@LaunchedEffect
        if (!loading && aiReady) {
            request = if (intro == null && request == 0) 1 else maxOf(request, 1) + 1
        }
        onGenerateHandled()
    }
    LaunchedEffect(track?.id, request) {
        val t = track ?: return@LaunchedEffect
        if (request == 0) return@LaunchedEffect
        loading = true
        error = null
        try {
            intro = vm.aiIntro(t, refresh = request > 1)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // 换歌、重新搜索、关闭窗口时取消，不算失败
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

            current != null -> SelectionContainer(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 12.dp),
                ) {
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                    }
                    if (track.spoken) {
                        // 有声内容：内容 / 作者 / 背景
                        Section("内容", current.song)
                        Section("作者 · ${track.displayArtist}", current.artist)
                        Section("背景", current.album)
                    } else {
                        Section("歌曲", current.song)
                        Section("歌手 · ${track.displayArtist}", current.artist)
                        Section("专辑" + (track.album?.let { " · $it" } ?: ""), current.album)
                    }
                    // 和正文隔一行，跟着一起滚动
                    Text(
                        "AI 生成，仅供参考" + (current.usage?.let { " · 消耗 ${it.label()}" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
                    )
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
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = { editingPrompt = true }) { Text("调整提示词") }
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
    if (editingPrompt) {
        IntroPromptDialog(vm) { editingPrompt = false }
    }
}

/** 修改 AI 介绍的提示词：返回格式固定，不用写；"恢复默认"填回默认提示词 */
@Composable
private fun IntroPromptDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    val saved by vm.aiIntroPrompt.collectAsStateWithLifecycle()
    var text by remember { mutableStateOf(saved ?: vm.defaultAiIntroPrompt) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI 介绍提示词") },
        // 编辑框：细边框、小内边距、正文字号（以前框太空、字太小）
        text = {
            androidx.compose.foundation.text.BasicTextField(
                value = text,
                onValueChange = { text = it.take(4000) },
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    lineHeight = 24.sp,
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 200.dp, max = 420.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                vm.setAiIntroPrompt(text)
                onDismiss()
            }) { Text("保存") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { text = vm.defaultAiIntroPrompt }) { Text("恢复默认") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

/** 一段介绍：小标题 + 正文。正文和歌词一样 16sp，1.5 倍行距，两端对齐 */
@Composable
private fun Section(title: String, body: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(4.dp))
    Text(
        body,
        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
        textAlign = TextAlign.Justify, // 两端对齐，段落右边缘整齐
    )
    Spacer(Modifier.height(16.dp))
}
