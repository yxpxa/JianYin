package com.yang.jianyin.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yang.jianyin.ai.QwenAsrClient
import com.yang.jianyin.data.Track
import com.yang.jianyin.lyrics.AiLyrics
import com.yang.jianyin.lyrics.LyricSync
import com.yang.jianyin.lyrics.Lyrics
import com.yang.jianyin.ui.MainViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/** 提交什么音频 */
private enum class AiScope { CLIP_AUTO, CLIP_HERE, SONG }

/** 片段识别后怎么处理 */
private enum class ClipAction { SHOW, AUTO_FIND }

/** 整首识别后怎么处理 */
private enum class SongAction { PREVIEW, REPLACE, RETIME }

/** 对话框里的几个阶段 */
private sealed class AiStep {
    object Setup : AiStep()
    class Working(val stage: String) : AiStep()
    class Checked(val result: AiLyrics.CheckResult) : AiStep()
    class Candidates(val list: List<MainViewModel.AiLyricsCandidate>) : AiStep()
    class Preview(val generated: Lyrics) : AiStep()
    class Done(val message: String) : AiStep()
    class Failed(val message: String, val retry: () -> Unit) : AiStep()
}

/**
 * AI 识别歌词：先让用户选择提交片段还是整首、结果怎么处理，再提交。
 * - 片段 30 秒：核对现在的歌词是不是这首歌；不是时可以查找正确的歌词（DeepSeek 判断歌名 → 搜索 → 按相似度排序）
 * - 整首：生成带逐字时间的歌词，可以预览、直接替换，或只用 AI 的时间修正现在的歌词（文字不变）
 * 每一步显示本次识别的音频秒数、费用和 DeepSeek tokens，并累计到设置页。
 */
@Composable
fun AiLyricsDialog(
    track: Track,
    lyrics: Lyrics?,
    sync: LyricSync,
    /** 打开时的播放位置（"从当前位置"用） */
    positionMs: Long,
    vm: MainViewModel,
    /** 换了歌词或生成了歌词：重新加载 */
    onLyricsChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<AiStep>(AiStep.Setup) }
    var job by remember { mutableStateOf<Job?>(null) }
    var lastCheck by remember { mutableStateOf<AiLyrics.CheckResult?>(null) }
    var aiScope by remember { mutableStateOf(AiScope.CLIP_AUTO) }
    var clipAction by remember { mutableStateOf(ClipAction.SHOW) }
    var songAction by remember { mutableStateOf(SongAction.PREVIEW) }
    // 这首歌整首识别过：默认直接用上次的结果（不收费）
    val hasSaved = remember(track.id) { vm.hasAiSongResult(track) }
    var reuseSaved by remember { mutableStateOf(true) }
    var cacheNote by remember { mutableStateOf<String?>(null) }
    // 本次对话框里累计的用量
    var sessionSeconds by remember { mutableDoubleStateOf(0.0) }
    var sessionTokens by remember { mutableIntStateOf(0) }
    val hasLyrics = lyrics != null && lyrics.lines.any { it.text.isNotBlank() }
    val songYuan = track.durationMs / 1000.0 * QwenAsrClient.YUAN_PER_SECOND
    val clipYuan = AiLyrics.CLIP_MS / 1000.0 * QwenAsrClient.YUAN_PER_SECOND

    fun usageLine(): String {
        val parts = ArrayList<String>()
        if (sessionSeconds > 0) parts += "识别 ${duration(sessionSeconds)} · 约 ${yuan(sessionSeconds * QwenAsrClient.YUAN_PER_SECOND)}"
        if (sessionTokens > 0) parts += "DeepSeek ${String.format(Locale.US, "%,d", sessionTokens)} tokens"
        return if (parts.isEmpty()) "" else "本次消耗：" + parts.joinToString(" · ")
    }

    fun launchStep(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val retryBlock = block
                step = AiStep.Failed(e.message ?: e.javaClass.simpleName) { launchStep(retryBlock) }
            }
        }
    }

    fun find(transcript: String) = launchStep {
        step = AiStep.Working("准备搜索…")
        val (list, usage) = vm.aiFindLyrics(track, transcript) { step = AiStep.Working(it) }
        sessionTokens += usage?.totalTokens ?: 0
        step = AiStep.Candidates(list)
    }

    fun check(fromMs: Long?) = launchStep {
        val out = vm.aiCheckLyrics(track, lyrics, sync, fromMs) { step = AiStep.Working(it) }
        sessionSeconds += out.seconds
        lastCheck = out.result
        val r = out.result
        if (clipAction == ClipAction.AUTO_FIND &&
            (r.verdict == AiLyrics.Verdict.MISMATCH || r.verdict == AiLyrics.Verdict.NO_LYRICS || r.verdict == AiLyrics.Verdict.PARTIAL)
        ) {
            step = AiStep.Working("不是同一首，查找正确的歌词…")
            val (list, usage) = vm.aiFindLyrics(track, r.transcript) { step = AiStep.Working(it) }
            sessionTokens += usage?.totalTokens ?: 0
            step = AiStep.Candidates(list)
        } else {
            step = AiStep.Checked(r)
        }
    }

    /** 按选定方式处理整首识别的结果 */
    suspend fun applySong(generated: Lyrics, action: SongAction) {
        when (action) {
            SongAction.PREVIEW -> step = AiStep.Preview(generated)
            SongAction.REPLACE -> {
                vm.aiSaveLyrics(track, generated, "AI 识别（千问语音识别）")
                onLyricsChanged()
                step = AiStep.Done("已替换为 AI 识别的歌词（${generated.lines.size} 句，带逐字时间，卡拉OK 可直接用），保存为修改版。\n不满意可以在 ⋮ → 修改歌词 里修改，或恢复原来的歌词。")
            }
            SongAction.RETIME -> {
                val current = lyrics ?: throw IllegalStateException("现在没有歌词，不能只修正时间")
                val r = AiLyrics.retime(current, generated)
                    ?: throw IllegalStateException("现在的歌词和 AI 听到的差别太大（不像同一首），没法只修正时间，可以选择替换")
                vm.aiSaveLyrics(track, r.lyrics, "AI 修正时间（千问语音识别）")
                onLyricsChanged()
                step = AiStep.Done(
                    "已用 AI 听到的时间修正现在的歌词（文字不变，${(r.matchedRatio * 100).roundToInt()}% 的字对上了），" +
                        "每个字都有时间，卡拉OK 可直接用。保存为修改版，可以恢复原来的歌词。",
                )
            }
        }
    }

    fun transcribe(action: SongAction) = launchStep {
        step = AiStep.Working("准备整首识别…")
        val out = vm.aiTranscribeSong(track, reuse = reuseSaved) { step = AiStep.Working(it) }
        if (out.fromCache) {
            cacheNote = "用的是上次整首识别的结果，这次没有上传，也没有收费"
        } else {
            sessionSeconds += out.seconds
            cacheNote = null
        }
        applySong(out.lyrics, action)
    }

    fun start() {
        when (aiScope) {
            AiScope.CLIP_AUTO -> check(null)
            AiScope.CLIP_HERE -> check(positionMs)
            AiScope.SONG -> transcribe(songAction)
        }
    }

    AlertDialog(
        onDismissRequest = {
            job?.cancel()
            onDismiss()
        },
        title = { Text("AI 识别歌词") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                when (val s = step) {
                    AiStep.Setup -> {
                        Label("提交给 AI 的音频")
                        Choice(aiScope == AiScope.CLIP_AUTO, "片段 30 秒：自动选人声最多的一段", "核对歌词是不是这首歌，约 ${yuan(clipYuan)}") { aiScope = AiScope.CLIP_AUTO }
                        Choice(aiScope == AiScope.CLIP_HERE, "片段 30 秒：从当前位置 ${mmss(positionMs)} 开始", "适合人声集中在某一段的歌，约 ${yuan(clipYuan)}") { aiScope = AiScope.CLIP_HERE }
                        Choice(aiScope == AiScope.SONG, "整首歌（${mmss(track.durationMs)}）", "生成带逐字时间的歌词，约 ${yuan(songYuan)}") { aiScope = AiScope.SONG }

                        if (aiScope == AiScope.SONG && hasSaved) {
                            Label("这首歌整首识别过")
                            Choice(reuseSaved, "直接用上次的识别结果", "不上传、不收费") { reuseSaved = true }
                            Choice(!reuseSaved, "重新识别", "再上传一次，约 ${yuan(songYuan)}") { reuseSaved = false }
                        }
                        Label("返回的歌词怎么处理")
                        if (aiScope == AiScope.SONG) {
                            Choice(songAction == SongAction.PREVIEW, "先预览，再决定", null) { songAction = SongAction.PREVIEW }
                            Choice(songAction == SongAction.REPLACE, "直接替换现在的歌词", "保存为修改版，可以恢复原来的歌词") { songAction = SongAction.REPLACE }
                            Choice(
                                songAction == SongAction.RETIME,
                                "只修正时间，保留现在的歌词文字",
                                if (hasLyrics) "歌词内容对、时间不准时用；每个字都有时间" else "现在没有歌词，不能选",
                                enabled = hasLyrics,
                            ) { songAction = SongAction.RETIME }
                        } else {
                            Choice(clipAction == ClipAction.SHOW, "只显示核对结果", "看完结果再决定要不要找歌词或整首识别") { clipAction = ClipAction.SHOW }
                            Choice(clipAction == ClipAction.AUTO_FIND, "不是同一首时，自动查找正确的歌词", "开启了 AI 文字时先让 DeepSeek 判断歌名（消耗少量 tokens）") { clipAction = ClipAction.AUTO_FIND }
                        }
                        Text(
                            "音频会转成 16 kHz 单声道上传到阿里云百炼识别；费用按原价估算，由阿里云从你的账户扣除",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }

                    is AiStep.Working -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 12.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(s.stage, style = MaterialTheme.typography.bodyMedium)
                    }

                    is AiStep.Checked -> CheckedContent(
                        r = s.result,
                        songYuan = songYuan,
                        hasLyrics = hasLyrics,
                        onFind = { find(s.result.transcript) },
                        onSong = { transcribe(SongAction.PREVIEW) },
                    )

                    is AiStep.Candidates -> CandidatesContent(
                        list = s.list,
                        songYuan = songYuan,
                        onPick = { cand ->
                            vm.useLyricsCandidate(track.id, cand.candidate) {
                                onLyricsChanged()
                                onDismiss()
                            }
                        },
                        onSong = { transcribe(SongAction.PREVIEW) },
                    )

                    is AiStep.Preview -> PreviewContent(
                        generated = s.generated,
                        hasLyrics = hasLyrics,
                        onReplace = { launchStep { applySong(s.generated, SongAction.REPLACE) } },
                        onRetime = { launchStep { applySong(s.generated, SongAction.RETIME) } },
                    )

                    is AiStep.Done -> Text(s.message, style = MaterialTheme.typography.bodyMedium)

                    is AiStep.Failed -> {
                        Text(s.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                            OutlinedButton(onClick = s.retry) { Text("重试") }
                            OutlinedButton(onClick = { step = lastCheck?.let { AiStep.Checked(it) } ?: AiStep.Setup }) { Text("返回") }
                        }
                    }
                }
                cacheNote?.let {
                    if (step is AiStep.Preview || step is AiStep.Done) {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp))
                    }
                }
                val usage = usageLine()
                if (usage.isNotEmpty() && step !is AiStep.Setup) {
                    Text(
                        usage,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            if (step is AiStep.Setup) {
                TextButton(onClick = ::start) { Text("开始识别") }
            } else {
                TextButton(onClick = {
                    job?.cancel()
                    onDismiss()
                }) { Text(if (step is AiStep.Working) "取消" else "关闭") }
            }
        },
        dismissButton = {
            if (step is AiStep.Setup) TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun Label(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
}

/** 单选项：标题 + 一行说明 */
@Composable
private fun Choice(selected: Boolean, title: String, hint: String?, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 2.dp),
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled, modifier = Modifier.padding(end = 8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (hint != null) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CheckedContent(r: AiLyrics.CheckResult, songYuan: Double, hasLyrics: Boolean, onFind: () -> Unit, onSong: () -> Unit) {
    val pct = (r.score * 100).roundToInt()
    val (headline, color) = when (r.verdict) {
        AiLyrics.Verdict.MATCH -> "✓ 和现在的歌词是同一首（相似 $pct%）" to MaterialTheme.colorScheme.primary
        AiLyrics.Verdict.PARTIAL -> "部分相同（相似 $pct%）：可能是识别有误，或歌词版本不同" to MaterialTheme.colorScheme.tertiary
        AiLyrics.Verdict.MISMATCH -> "✗ 和现在的歌词不是同一首（相似 $pct%）" to MaterialTheme.colorScheme.error
        AiLyrics.Verdict.NO_LYRICS -> "现在没有歌词" to MaterialTheme.colorScheme.onSurface
        AiLyrics.Verdict.NO_VOICE -> "这一段几乎没识别出人声（可能是纯音乐，或人声太小）" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(headline, style = MaterialTheme.typography.titleSmall, color = color)
    if (r.verdict == AiLyrics.Verdict.MATCH && r.windowScore < 0.25f) {
        Text(
            "不过这一段的歌词时间对不上：可以整首识别后选\"只修正时间\"，或长按正在唱的那句\"从这句对齐\"",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
    if (r.transcript.isNotBlank()) {
        Text(
            "AI 听到的（${mmss(r.clipStartMs)} 起 30 秒）：",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
        )
        Text(
            r.transcript,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 140.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
        )
    }
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (r.verdict != AiLyrics.Verdict.MATCH && r.verdict != AiLyrics.Verdict.NO_VOICE) {
            OutlinedButton(onClick = onFind, modifier = Modifier.fillMaxWidth()) { Text("查找正确的歌词") }
        }
        OutlinedButton(onClick = onSong, modifier = Modifier.fillMaxWidth()) {
            Text((if (hasLyrics) "整首识别，预览后决定" else "整首识别生成歌词") + "（约 ${yuan(songYuan)}）")
        }
    }
}

@Composable
private fun CandidatesContent(
    list: List<MainViewModel.AiLyricsCandidate>,
    songYuan: Double,
    onPick: (MainViewModel.AiLyricsCandidate) -> Unit,
    onSong: () -> Unit,
) {
    val good = list.filter { it.similarity >= 0.2f }
    if (good.isEmpty()) {
        Text("网上没有找到和 AI 听到的内容相同的歌词", style = MaterialTheme.typography.bodyMedium)
    } else {
        Text("点一份换上（按相似度排序）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.heightIn(max = 300.dp).padding(top = 6.dp)) {
            items(good.take(12)) { c ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onPick(c) }
                        .padding(vertical = 8.dp),
                ) {
                    Text(
                        "${c.candidate.title} - ${c.candidate.artist}",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "相似 ${(c.similarity * 100).roundToInt()}% · ${c.candidate.provider} · ${c.candidate.lineCount} 句",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (c.similarity >= 0.45f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    OutlinedButton(onClick = onSong, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text("整首识别生成歌词（约 ${yuan(songYuan)}）")
    }
}

@Composable
private fun PreviewContent(generated: Lyrics, hasLyrics: Boolean, onReplace: () -> Unit, onRetime: () -> Unit) {
    Text("AI 识别出 ${generated.lines.size} 句（带逐字时间）", style = MaterialTheme.typography.titleSmall)
    Column(
        Modifier
            .padding(top = 8.dp)
            .fillMaxWidth()
            .heightIn(max = 260.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .verticalScroll(rememberScrollState())
            .padding(10.dp),
    ) {
        generated.lines.forEach { line ->
            Row {
                Text(
                    mmss(line.timeMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(40.dp).padding(top = 2.dp),
                )
                Text(line.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = onReplace, modifier = Modifier.fillMaxWidth()) { Text("替换现在的歌词") }
        if (hasLyrics) {
            OutlinedButton(onClick = onRetime, modifier = Modifier.fillMaxWidth()) { Text("只修正时间，保留现在的歌词文字") }
        }
    }
    Text(
        "都保存为修改版，可以恢复原来的歌词；不想用就点\"关闭\"",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
}

private fun mmss(ms: Long) = String.format(Locale.US, "%d:%02d", ms / 60_000, (ms / 1000) % 60)

private fun duration(seconds: Double): String {
    val s = seconds.roundToInt()
    return if (s >= 60) "${s / 60} 分 ${s % 60} 秒" else "$s 秒"
}

private fun yuan(v: Double) = when {
    v <= 0 -> "¥0"
    v < 0.01 -> String.format(Locale.US, "¥%.4f", v)
    else -> String.format(Locale.US, "¥%.2f", v)
}
