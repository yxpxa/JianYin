package com.yang.jianyin.ui.player

import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.R
import com.yang.jianyin.data.Track
import com.yang.jianyin.lyrics.LrcParser
import com.yang.jianyin.lyrics.LyricLine
import com.yang.jianyin.lyrics.Lyrics
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.ThinSeekBar
import com.yang.jianyin.ui.components.rememberPlaybackPosition
import com.yang.jianyin.ui.components.AppMenuItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale

/** 修改歌词的说明：编辑页 ? 和 设置 → 使用说明 → 修改歌词 共用 */
internal val LYRICS_EDIT_HELP = listOf(
    "打开：播放页 ⋮ → 修改歌词；或 设置 → 歌词 → 已下载的歌词 → 修改",
    "修改版单独保存、优先使用，不改动原来的歌词文件；不满意可以点标签栏右侧 ⋮ →\"恢复原来的歌词\"",
    "点\"保存\"后留在编辑页，可以接着改；改完点左上角\"退出\"。没保存就退出会提醒",
    "\"逐句修改\"和\"原文修改\"内容是同步的：在一页改过，切到另一页时自动带过去；逐句页的改动会保留原文开头的说明（作词、作曲等）和标签",
    "逐句修改：只改文字；点 × 删除这一句（再点一次恢复）；输入完点键盘上的\"完成\"收起键盘",
    "左侧时间分两行：上面是分:秒，下面是百分秒（LRC 歌词的时间精确到百分之一秒）；点时间从这一句开始播放。改过时间的句子时间换一种颜色",
    "正在唱的那句时间显示为彩色，列表自动跟着滚动；正在输入或手动滚到别处时不跟随",
    "某一句时间不准：先点一下这句（底色变深表示选中），唱到这句时点底部\"同步\"，只把这一句的时间改成当前时间，其他句不动；选中自动移到下一句，可以接着点。点错了再同步一次，或退出不保存",
    "漏了一句：听到那句开始唱时点底部\"插入\"，在当前时间加一句空歌词；音乐继续播 5 秒让你听清，然后自动暂停，输入完点键盘上的\"完成\"或 ▶ 接着播",
    "底部播放条：上方细进度条可以点或拖动改进度（拖动时左边显示拖到的时间）；后退 5 秒、播放/暂停、前进 5 秒；只有修改正在播放的歌时才显示（从播放页打开）",
    "原文修改：整份歌词原文，可以改开头的说明、[ti:] 等标签和时间，也可以增删行；正在唱的那一行高亮，自动跟着滚动（正在输入时不滚动）",
    "带时间的行格式：[分:秒.百分秒]歌词，例如 [01:23.45]晴天；同一句可以有多个时间 [00:12.00][01:30.00]副歌",
    "原文里的\"打点\"：把光标放在某一行，唱到这句时点\"打点\"，这一行开头的时间换成当前时间（没有时间就加上），光标自动跳到下一行。可以把整首纯文字歌词粘贴进来，从第一句开始边听边点，一遍就同步好",
    "插入、同步和打点的时间会按这首歌当前的\"歌词对齐\"换算，保存后和播放页显示一致",
    "整首歌词都偏早或偏晚，不用逐句改时间：在播放页长按正在唱的那句 →\"从这句对齐\"更快",
    "分享：标签栏右侧分享按钮，可以把歌词文字（不带时间，聊天里直接看）或 LRC 文件（带时间）发给微信好友；发的是编辑页里现在的内容，没保存的改动也包括在内。没装微信时用系统分享",
    "编辑最后几句时，输入法弹出后会自动把正在输入的那句移到上面；最后留有空白，可以继续往上滚",
    "原文里没有任何带时间的行时不会保存",
)

/** 逐句修改里的一行 */
private class EditLine(
    val key: Int,
    initialTime: Long,
    text: String,
    val inserted: Boolean,
    /** 原来的那一行（带逐字时间）：文字和时间都没改时原样保存，卡拉OK 逐字时间不丢 */
    val source: LyricLine? = null,
) {
    /** 打开（或上次保存）时的时间，用来标出改过时间的句子 */
    val originalTimeMs = initialTime
    var timeMs by mutableLongStateOf(initialTime)
    var text by mutableStateOf(text)
    var deleted by mutableStateOf(false)
}

/** 原文里的一个时间标签：所在行的字符范围、时间（已减去 [offset:]） */
private class RawTime(val start: Int, val end: Int, val timeMs: Long)

private class RawIndex(val times: List<RawTime>, val offsetMs: Long)

/** 原文当前行高亮 */
private data class LineHighlight(val start: Int, val end: Int, val background: Color, val color: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (start < 0 || end > text.length || end <= start) return TransformedText(text, OffsetMapping.Identity)
        val styled = AnnotatedString.Builder(text).apply {
            addStyle(SpanStyle(background = background, color = color), start, end)
        }.toAnnotatedString()
        return TransformedText(styled, OffsetMapping.Identity)
    }
}

/** 行首的时间标签 [mm:ss.xx]（也兼容千古八方的 [mm:ss:mmm,mm:ss:mmm]） */
private val LEADING_TIME = Regex("""^\s*\[\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?(?:,[^\]]*)?]""")

/** 时间标签（取分、秒、小数） */
private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?(?:,[^\]]*)?]""")

private val OFFSET_TAG = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)

/** [ti:]、[ar:]、[offset:] 等信息标签行 */
private val META_LINE = Regex("""^\s*\[[A-Za-z]+:[^\]]*]\s*$""")

private const val SEEK_STEP_MS = 5_000L
private const val AUTO_PAUSE_MS = 5_000L

/**
 * 修改歌词，两种方式：
 * - 逐句：改每句的文字（时间不变）、删除某一句、在当前播放时间插入一句
 * - 原文：直接编辑整份 LRC；正在唱的行高亮跟随；"打点"把当前时间写到光标所在行
 * 保存为单独的"修改版"，优先级最高，不改动原来的歌词文件；保存后不关闭，两页同步。
 * 修改的是正在播放的歌时，底部显示播放控制（后退/前进 5 秒、播放暂停、插入/打点）。
 *
 * 内部状态只按 track.id 记住：保存后调用方重新加载歌词时，编辑中的内容、光标、滚动位置都不受影响。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsEditorDialog(
    track: Track,
    lyrics: Lyrics,
    /** 歌词原文（含标签和没有时间的文字）；没有时用逐句内容生成 */
    raw: String?,
    /** 已经是修改版（显示"恢复原来的歌词"） */
    isEdited: Boolean,
    /** 打开时滚到这一句（一般是正在唱的那句） */
    startIndex: Int,
    vm: MainViewModel,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val colors = MaterialTheme.colorScheme

    // ---- 已保存的内容（判断有没有改动）----
    val initialRaw = remember(track.id) {
        raw?.replace("\r\n", "\n")?.trim()?.takeIf { it.isNotEmpty() } ?: LrcParser.toStandardLrc(lyrics).trim()
    }
    var savedRaw by remember(track.id) { mutableStateOf(initialRaw) }
    var savedLines by remember(track.id) { mutableStateOf(lyrics.lines.map { it.copy(text = it.text.trim()) }) }
    var savedOnce by remember(track.id) { mutableStateOf(false) }

    // ---- 逐句 ----
    val lines = remember(track.id) {
        mutableStateListOf<EditLine>().apply {
            lyrics.lines.forEachIndexed { i, l -> add(EditLine(i, l.timeMs, l.text, inserted = false, source = l.copy(text = l.text.trim()))) }
        }
    }
    var nextKey by remember(track.id) { mutableIntStateOf(lyrics.lines.size) }
    // 刚插入的那一行，出现在屏幕上后获得焦点
    var focusKey by remember { mutableStateOf<Int?>(null) }
    // 正在输入的那一行（输入时列表不自动跟随）
    var focusedKey by remember { mutableStateOf<Int?>(null) }
    // 选中的那一行（最后点过的输入框）："同步"改它的时间；收起键盘后仍保持选中
    var selectedKey by remember(track.id) { mutableStateOf<Int?>(null) }
    val context = LocalContext.current

    // ---- 原文 ----
    var rawMode by remember(track.id) { mutableStateOf(false) }
    var rawText by remember(track.id) { mutableStateOf(TextFieldValue(initialRaw)) }
    val rawIndex = remember(rawText.text) { indexRaw(rawText.text) }

    var showHelp by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var shareOpen by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    fun currentLines(): List<LyricLine> =
        lines.filter { !it.deleted }.sortedBy { it.timeMs }.map { el ->
            val src = el.source
            if (src != null && src.timeMs == el.timeMs && src.text == el.text.trim()) src else LyricLine(el.timeMs, el.text.trim())
        }

    val linesDirty = currentLines() != savedLines
    val rawDirty = rawText.text.trim() != savedRaw
    val dirty = linesDirty || rawDirty
    val requestDismiss: () -> Unit = {
        if (dirty) {
            confirmDiscard = true
        } else {
            onDismiss()
        }
    }

    // ---- 播放控制：只在修改正在播放的歌时可用 ----
    val state by vm.playerState.collectAsStateWithLifecycle()
    val onTrack = state.hasMedia && state.currentTrackId == track.id
    val sync = remember(track.id) { vm.lyricSync(track.id) }
    val positionMs = rememberPlaybackPosition(state = state, readPosition = vm::currentPositionMs, intervalMs = 200L)
    val lyricNow = if (onTrack) sync.lyricTimeAt(positionMs) else -1L
    // 拖动进度条时的预览位置
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    val currentKey = if (onTrack) lines.lastOrNull { !it.deleted && it.timeMs <= lyricNow }?.key else null
    val currentRaw = if (onTrack) rawIndex.times.lastOrNull { it.timeMs <= lyricNow } else null

    // 插入后继续播 AUTO_PAUSE_MS 再自动暂停（让用户听清这句），输入完按"完成"接着播
    var autoPauseAt by remember { mutableStateOf<Long?>(null) }
    var countdown by remember { mutableIntStateOf(0) }
    var pausedByInsert by remember { mutableStateOf(false) }
    LaunchedEffect(autoPauseAt) {
        val deadline = autoPauseAt ?: return@LaunchedEffect
        while (true) {
            val left = deadline - SystemClock.uptimeMillis()
            if (left <= 0) break
            countdown = ((left + 999) / 1000).toInt()
            delay(minOf(left, 200L))
        }
        val s = vm.playerState.value
        if (s.isPlaying && s.currentTrackId == track.id) {
            vm.togglePlay()
            pausedByInsert = true
        }
        autoPauseAt = null
    }

    val listState = rememberLazyListState()
    // 输入法是否弹出（在弹窗里读取后写到这里，给事件处理用）
    var imeShown by remember { mutableStateOf(false) }
    fun imeOpenNow() = imeShown
    LaunchedEffect(Unit) {
        if (startIndex > 2) listState.scrollToItem(startIndex - 2)
    }

    /** 当前播放位置对应的歌词时间（取整到百分秒，和 LRC 精度一致） */
    fun nowLyricTime(): Long = sync.lyricTimeAt(vm.currentPositionMs()).coerceAtLeast(0L) / 10 * 10

    fun togglePlay() {
        autoPauseAt = null
        pausedByInsert = false
        vm.togglePlay()
    }

    fun seekBy(delta: Long) {
        val target = vm.currentPositionMs() + delta
        val max = if (state.durationMs > 0) state.durationMs - 500 else Long.MAX_VALUE
        vm.seekTo(target.coerceIn(0L, max.coerceAtLeast(0L)))
    }

    /** 逐句：在当前时间插入一句空歌词 */
    fun insertLine() {
        val t = nowLyricTime()
        val idx = lines.indexOfFirst { it.timeMs > t }.let { if (it < 0) lines.size else it }
        val line = EditLine(nextKey++, t, "", inserted = true)
        lines.add(idx, line)
        focusKey = line.key
        scope.launch { listState.scrollToItem((idx - 2).coerceAtLeast(0)) }
        if (vm.playerState.value.isPlaying) {
            autoPauseAt = SystemClock.uptimeMillis() + AUTO_PAUSE_MS
            pausedByInsert = false
        }
    }

    /** 原文：把当前时间写到光标所在行的开头，光标跳到下一行 */
    fun stampRawLine() {
        // 原文里有 [offset:] 时，写进去的时间要加回偏移
        val tag = lrcTag((nowLyricTime() + rawIndex.offsetMs).coerceAtLeast(0L))
        val text = rawText.text
        var lineStart = text.lastIndexOf('\n', rawText.selection.start - 1) + 1
        var lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
        // 跳过 [ti:] 等信息标签行
        while (META_LINE.matches(text.substring(lineStart, lineEnd)) && lineEnd < text.length) {
            lineStart = lineEnd + 1
            lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
        }
        val line = text.substring(lineStart, lineEnd)
        val m = LEADING_TIME.find(line)
        val newLine = if (m != null) tag + line.substring(m.range.last + 1) else tag + line.trimStart()
        val newText = text.substring(0, lineStart) + newLine + text.substring(lineEnd)
        val afterLine = lineStart + newLine.length
        val cursor = if (afterLine < newText.length) afterLine + 1 else afterLine
        rawText = TextFieldValue(newText, TextRange(cursor))
    }

    /** 逐句：把选中那一句的时间改成当前时间（只改这一句），选中移到下一句 */
    fun syncSelectedLine() {
        val key = selectedKey
        val idx = lines.indexOfFirst { it.key == key }
        val line = lines.getOrNull(idx)
        if (line == null || line.deleted) {
            vm.toast("先点一下要同步的那一句")
            return
        }
        line.timeMs = nowLyricTime()
        // 时间变了可能要换位置（保持按时间排序）
        lines.removeAt(idx)
        val newIdx = lines.indexOfFirst { it.timeMs > line.timeMs }.let { if (it < 0) lines.size else it }
        lines.add(newIdx, line)
        val nextIdx = (newIdx + 1 until lines.size).firstOrNull { !lines[it].deleted }
        if (nextIdx != null) {
            val next = lines[nextIdx]
            selectedKey = next.key
            if (focusedKey != null && imeOpenNow()) focusKey = next.key
            scope.launch {
                val visible = listState.layoutInfo.visibleItemsInfo.map { it.index }
                if (nextIdx !in visible.drop(1).dropLast(2)) listState.animateScrollToItem((nextIdx - 2).coerceAtLeast(0))
            }
        }
    }

    /** 切换标签：当前页有改动就带到另一页，两页始终一致 */
    fun switchTab(toRaw: Boolean) {
        if (toRaw == rawMode) return
        focusManager.clearFocus()
        if (toRaw) {
            if (linesDirty) rawText = TextFieldValue(mergeIntoRaw(rawText.text, currentLines()))
        } else if (rawDirty) {
            val parsed = LrcParser.parse(rawText.text)?.lines.orEmpty()
            if (parsed.isEmpty()) {
                vm.toast("原文里没有带时间的行，逐句页保持原样")
            } else {
                lines.clear()
                parsed.forEach { lines.add(EditLine(nextKey++, it.timeMs, it.text, inserted = false, source = it.copy(text = it.text.trim()))) }
                selectedKey = null
            }
        }
        rawMode = toRaw
    }

    /** 编辑页里现在的内容（含没保存的改动）：LRC 原文 */
    fun currentLrc(): String =
        if (rawMode || !linesDirty) rawText.text.trim() else mergeIntoRaw(rawText.text, currentLines())

    fun shareToWeChat(asFile: Boolean) {
        val lrc = currentLrc()
        val name = songName(track)
        if (asFile) {
            LyricsShare.shareFile(context, LyricsShare.safeFileName(name) + ".lrc", lrc + "\n")
        } else {
            val words = LrcParser.parse(lrc)?.lines?.map { it.text.trim() }?.filter { it.isNotEmpty() }
                ?: lrc.lineSequence().map { it.replace(TIME_TAG, "").trim() }.filter { it.isNotEmpty() && !META_LINE.matches(it) }.toList()
            LyricsShare.shareText(context, buildString {
                append(name).append("\n\n")
                words.forEach { append(it).append('\n') }
            }.trim())
        }
    }

    fun onFieldDone() {
        focusManager.clearFocus()
        if (pausedByInsert && !vm.playerState.value.isPlaying) vm.togglePlay()
        pausedByInsert = false
    }

    /** 保存成功：两页都换成保存后的内容，留在编辑页 */
    fun applySaved(text: String) {
        val clean = text.replace("\r\n", "\n").trim()
        savedRaw = clean
        val sel = rawText.selection
        rawText = TextFieldValue(clean, TextRange(sel.start.coerceAtMost(clean.length), sel.end.coerceAtMost(clean.length)))
        val parsed = LrcParser.parse(clean)?.lines.orEmpty()
        lines.clear()
        parsed.forEach { lines.add(EditLine(nextKey++, it.timeMs, it.text, inserted = false, source = it.copy(text = it.text.trim()))) }
        savedLines = parsed.map { it.copy(text = it.text.trim()) }
        selectedKey = null
        savedOnce = true
        onSaved()
    }

    fun save() {
        focusManager.clearFocus()
        // 逐句页：把逐句内容合并进上次保存的原文（保留开头说明和标签），统一按原文保存
        val text = currentLrc()
        vm.saveEditedLyricsRaw(track.id, text) { applySaved(text) }
    }

    Dialog(
        onDismissRequest = requestDismiss,
        // decorFitsSystemWindows = false 才能拿到输入法高度（imePadding），否则输入法会盖住下面几句
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { dialogWindow?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) }
        val imeOpen = WindowInsets.ime.getBottom(density) > 0
        SideEffect { imeShown = imeOpen }
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .imePadding(),
            ) {
                // ---- 顶栏：退出 | 标题 | 保存 ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = requestDismiss) { Text("退出") }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("修改歌词", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Text(
                            songName(track),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    TextButton(onClick = ::save, enabled = dirty) { Text("保存") }
                }

                // ---- 标签（左对齐）+ 右侧：分享、说明、更多 ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .padding(start = 4.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EditorTab("逐句修改", selected = !rawMode) { switchTab(false) }
                    EditorTab("原文修改", selected = rawMode) { switchTab(true) }
                    Spacer(Modifier.weight(1f))
                    Box {
                        IconButton(onClick = { shareOpen = true }, modifier = Modifier.size(40.dp)) {
                            Icon(
                                painterResource(R.drawable.ic_share),
                                contentDescription = "分享到微信",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        DropdownMenu(expanded = shareOpen, onDismissRequest = { shareOpen = false }) {
                            AppMenuItem(
                                text = { Text("发给微信好友：歌词文字") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_share), contentDescription = null) },
                                onClick = {
                                    shareOpen = false
                                    shareToWeChat(asFile = false)
                                },
                            )
                            AppMenuItem(
                                text = { Text("发给微信好友：LRC 文件") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_share), contentDescription = null) },
                                onClick = {
                                    shareOpen = false
                                    shareToWeChat(asFile = true)
                                },
                            )
                        }
                    }
                    IconButton(onClick = { showHelp = true }, modifier = Modifier.size(40.dp)) {
                        Icon(
                            painterResource(R.drawable.ic_help),
                            contentDescription = "修改歌词说明",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (isEdited || savedOnce) {
                        Box {
                            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                                Icon(
                                    painterResource(R.drawable.ic_more_vert),
                                    contentDescription = "更多",
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                AppMenuItem(
                                    text = { Text("恢复原来的歌词") },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_refresh), contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        confirmRestore = true
                                    },
                                )
                            }
                        }
                    }
                }
                HorizontalDivider()

                if (rawMode) {
                    // ---- 原文：整份可编辑，正在唱的行高亮并跟随 ----
                    val rawScroll = rememberScrollState()
                    var rawLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
                    var rawBoxHeight by remember { mutableIntStateOf(0) }
                    var prevRawStart by remember { mutableIntStateOf(-1) }
                    val rawInteraction = remember { MutableInteractionSource() }
                    val rawFocused by rawInteraction.collectIsFocusedAsState()
                    val padPx = with(density) { 10.dp.toPx() }

                    LaunchedEffect(currentRaw?.start) {
                        val start = currentRaw?.start ?: return@LaunchedEffect
                        val layout = snapshotFlow { rawLayout }.filterNotNull().first()
                        if ((!rawFocused || !imeOpen) && rawBoxHeight > 0) {
                            val length = layout.layoutInput.text.length
                            fun topOf(offset: Int): Float =
                                layout.getLineTop(layout.getLineForOffset(offset.coerceIn(0, length))) + padPx
                            val viewTop = rawScroll.value.toFloat()
                            val viewBottom = viewTop + rawBoxHeight
                            // 用户手动滚到别处（上一行不在屏幕上）时不跟随
                            val following = prevRawStart < 0 || topOf(prevRawStart) in viewTop..viewBottom
                            val top = topOf(start)
                            if (following && top !in (viewTop + rawBoxHeight * 0.1f)..(viewTop + rawBoxHeight * 0.75f)) {
                                rawScroll.animateScrollTo((top - rawBoxHeight / 3f).toInt().coerceAtLeast(0))
                            }
                        }
                        prevRawStart = start
                    }

                    // 输入法弹出（编辑区变矮）、光标移动时：光标所在行太靠下就滚到编辑区上部
                    LaunchedEffect(rawFocused, imeOpen, rawBoxHeight, rawText.selection) {
                        if (!rawFocused || rawBoxHeight <= 0) return@LaunchedEffect
                        val layout = snapshotFlow { rawLayout }.filterNotNull().first()
                        val offset = rawText.selection.end.coerceIn(0, layout.layoutInput.text.length)
                        val rect = layout.getCursorRect(offset)
                        val top = rect.top + padPx
                        val bottom = rect.bottom + padPx
                        val viewTop = rawScroll.value
                        if (bottom > viewTop + rawBoxHeight * 0.8f || top < viewTop) {
                            rawScroll.animateScrollTo((top - rawBoxHeight / 3f).toInt().coerceAtLeast(0))
                        }
                    }

                    val highlight = currentRaw?.let {
                        LineHighlight(it.start, it.end, colors.primary.copy(alpha = 0.14f), colors.primary)
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .border(
                                width = if (rawFocused) 1.5.dp else 1.dp,
                                color = if (rawFocused) colors.primary else colors.outlineVariant,
                                shape = RoundedCornerShape(6.dp),
                            )
                            .onSizeChanged { rawBoxHeight = it.height }
                            .verticalScroll(rawScroll),
                    ) {
                        BasicTextField(
                            value = rawText,
                            onValueChange = { rawText = it },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurface,
                            ),
                            cursorBrush = SolidColor(colors.primary),
                            interactionSource = rawInteraction,
                            visualTransformation = highlight ?: VisualTransformation.None,
                            onTextLayout = { rawLayout = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = with(density) { rawBoxHeight.toDp() })
                                // 底部多留空白，最后几行也能滚到输入法上方
                                .padding(start = 10.dp, top = 10.dp, end = 10.dp, bottom = 160.dp),
                        )
                    }
                } else {
                    // ---- 逐句编辑 ----
                    var prevIndex by remember { mutableIntStateOf(-1) }
                    val currentIndex = lines.indexOfFirst { it.key == currentKey }
                    LaunchedEffect(currentIndex) {
                        if (currentIndex >= 0 && (focusedKey == null || !imeOpen)) {
                            val visible = listState.layoutInfo.visibleItemsInfo.map { it.index }
                            // 用户手动滚到别处（上一句不在屏幕上）时不跟随
                            val following = prevIndex < 0 || prevIndex in visible
                            val comfortable = visible.drop(1).dropLast(2)
                            if (following && currentIndex !in comfortable) {
                                listState.animateScrollToItem((currentIndex - 2).coerceAtLeast(0))
                            }
                        }
                        prevIndex = currentIndex
                    }
                    // 输入法弹出时，正在输入的那句如果在列表下部（被盖住或贴着输入法），滚到上部
                    LaunchedEffect(focusedKey, imeOpen) {
                        val key = focusedKey ?: return@LaunchedEffect
                        if (!imeOpen) return@LaunchedEffect
                        delay(250) // 等输入法动画和列表变矮
                        val idx = lines.indexOfFirst { it.key == key }
                        if (idx < 0) return@LaunchedEffect
                        val visible = listState.layoutInfo.visibleItemsInfo.map { it.index }
                        if (idx !in visible.dropLast(3)) {
                            listState.animateScrollToItem((idx - 2).coerceAtLeast(0))
                        }
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f),
                        // 底部多留空白，最后几句也能滚到输入法上方
                        contentPadding = PaddingValues(start = 4.dp, end = 0.dp, top = 4.dp, bottom = 160.dp),
                    ) {
                        itemsIndexed(lines, key = { _, l -> l.key }) { _, line ->
                            val focusRequester = remember { FocusRequester() }
                            LaunchedEffect(focusKey) {
                                if (focusKey == line.key) {
                                    runCatching { focusRequester.requestFocus() }
                                    focusKey = null
                                }
                            }
                            val isCurrent = line.key == currentKey
                            val isSelected = line.key == selectedKey
                            val timeColor = when {
                                isCurrent -> colors.primary
                                line.inserted || line.timeMs != line.originalTimeMs -> colors.tertiary
                                else -> colors.onSurfaceVariant
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .padding(vertical = 1.dp)
                                    .background(
                                        if (isSelected) colors.primary.copy(alpha = 0.10f) else Color.Transparent,
                                        RoundedCornerShape(8.dp),
                                    ),
                            ) {
                                // 时间两行：分:秒 / 百分秒
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .width(48.dp)
                                        .clickable(enabled = onTrack) {
                                            vm.seekTo(sync.positionOf(line.timeMs).coerceAtLeast(0L))
                                        }
                                        .padding(vertical = 2.dp),
                                ) {
                                    Text(
                                        formatMinSec(line.timeMs),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = if (isCurrent) FontWeight.Bold else null,
                                        color = timeColor,
                                        maxLines = 1,
                                    )
                                    Text(
                                        formatCenti(line.timeMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = timeColor,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                    )
                                }
                                CompactField(
                                    value = line.text,
                                    onValueChange = { line.text = it.replace("\n", "") },
                                    enabled = !line.deleted,
                                    strike = line.deleted,
                                    placeholder = if (line.inserted) "输入这句歌词" else null,
                                    onDone = ::onFieldDone,
                                    modifier = Modifier
                                        .weight(1f)
                                        .focusRequester(focusRequester)
                                        .onFocusChanged {
                                            if (it.isFocused) {
                                                focusedKey = line.key
                                                selectedKey = line.key
                                            } else if (focusedKey == line.key) {
                                                focusedKey = null
                                            }
                                        },
                                )
                                IconButton(
                                    onClick = {
                                        if (line.inserted) {
                                            lines.remove(line)
                                            if (selectedKey == line.key) selectedKey = null
                                        } else {
                                            line.deleted = !line.deleted
                                        }
                                    },
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        painterResource(if (line.deleted) R.drawable.ic_refresh else R.drawable.ic_close),
                                        contentDescription = if (line.deleted) "恢复这一句" else "删除这一句",
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // ---- 播放控制条 ----
                if (onTrack) {
                    // 顶部细进度条：点或拖动改播放进度（拖动时左边时间显示拖到的位置）
                    ThinSeekBar(
                        positionMs = positionMs,
                        durationMs = state.durationMs,
                        onSeek = { vm.seekTo(it.coerceIn(0L, (state.durationMs - 500).coerceAtLeast(0L))) },
                        onPreview = { scrubMs = it },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.width(76.dp)) {
                            Text(
                                formatTime((scrubMs?.let { sync.lyricTimeAt(it) } ?: lyricNow).coerceAtLeast(0L)),
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                            )
                            if (autoPauseAt != null) {
                                Text(
                                    "$countdown 秒后暂停",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.primary,
                                    maxLines = 1,
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        SeekButton(forward = false, onClick = { seekBy(-SEEK_STEP_MS) })
                        IconButton(onClick = ::togglePlay, modifier = Modifier.size(44.dp)) {
                            Icon(
                                painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                                contentDescription = if (state.isPlaying) "暂停" else "播放",
                                modifier = Modifier.size(30.dp),
                            )
                        }
                        SeekButton(forward = true, onClick = { seekBy(SEEK_STEP_MS) })
                        Spacer(Modifier.weight(1f))
                        if (rawMode) {
                            TextButton(onClick = ::stampRawLine, contentPadding = PaddingValues(horizontal = 10.dp)) {
                                Icon(painterResource(R.drawable.ic_timer), contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("打点")
                            }
                        } else {
                            TextButton(onClick = ::syncSelectedLine, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Icon(painterResource(R.drawable.ic_timer), contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("同步")
                            }
                            TextButton(onClick = ::insertLine, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("插入")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHelp) {
        LyricsHelpDialog(onDismiss = { showHelp = false })
    }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text("恢复原来的歌词？") },
            text = { Text("修改版会被删除，改回原来的歌词。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = false
                    vm.removeEditedLyrics(track.id) { onSaved() }
                    onDismiss()
                }) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("取消") } },
        )
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("退出修改？") },
            text = { Text("还有改动没有保存。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    onDismiss()
                }) { Text("不保存退出") }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续修改") } },
        )
    }
}

/** 修改歌词说明：满屏，和"使用说明"同样的样式 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyricsHelpDialog(onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding(),
            ) {
                TopAppBar(
                    title = { Text("修改歌词说明") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回")
                        }
                    },
                    windowInsets = WindowInsets(0, 0, 0, 0),
                )
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                ) {
                    items(LYRICS_EDIT_HELP) { line ->
                        Row(Modifier.padding(vertical = 3.dp)) {
                            Text("•  ", style = MaterialTheme.typography.bodyMedium)
                            Text(line, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

/** 左对齐的标签：选中的文字加粗变色，下面一条短横线 */
@Composable
private fun EditorTab(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxHeight()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) colors.primary else colors.onSurfaceVariant,
            maxLines = 1,
        )
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .width(24.dp)
                    .height(3.dp)
                    .background(colors.primary, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)),
            )
        }
    }
}

/** 紧凑的单行输入框（OutlinedTextField 最小 56dp 高，逐句列表里太占地方） */
@Composable
private fun CompactField(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    strike: Boolean,
    placeholder: String?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        interactionSource = interaction,
        textStyle = MaterialTheme.typography.bodyMedium.copy(
            color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
            textDecoration = if (strike) TextDecoration.LineThrough else null,
        ),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier,
        decorationBox = { inner ->
            Box(
                Modifier
                    .border(
                        width = if (focused) 1.5.dp else 1.dp,
                        color = if (focused) colors.primary else colors.outlineVariant,
                        shape = RoundedCornerShape(6.dp),
                    )
                    .padding(horizontal = 10.dp, vertical = 9.dp),
            ) {
                if (value.isEmpty() && placeholder != null) {
                    Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                inner()
            }
        },
    )
}

/** 后退 / 前进 5 秒：圆形箭头中间写 5 */
@Composable
private fun SeekButton(forward: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(44.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_refresh),
                contentDescription = if (forward) "前进 5 秒" else "后退 5 秒",
                modifier = Modifier
                    .size(28.dp)
                    .graphicsLayer { if (!forward) scaleX = -1f },
            )
            Text("5", fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * 把逐句内容合并进原文：保留原文里第一句之前的说明和标签（去掉 [offset:]，逐句里的时间已经算过偏移），
 * 中间和末尾没有时间的文字放到最后，带时间的行全部换成逐句内容。
 */
private fun mergeIntoRaw(base: String, lines: List<LyricLine>): String {
    val header = ArrayList<String>()
    val tail = ArrayList<String>()
    var seenTimed = false
    for (l in base.lineSequence()) {
        val t = l.trim()
        if (t.isEmpty()) continue
        if (LEADING_TIME.find(t) != null) {
            seenTimed = true
            continue
        }
        if (OFFSET_TAG.matches(t)) continue
        if (seenTimed) tail += t else header += t
    }
    return buildString {
        header.forEach { append(it).append('\n') }
        append(LrcParser.toStandardLrc(Lyrics(lines)))
        tail.forEach { append(it).append('\n') }
    }.trim()
}

/** 找出原文里每个时间标签所在的行（按时间排序），以及 [offset:] */
private fun indexRaw(text: String): RawIndex {
    var offset = 0L
    val found = ArrayList<Pair<IntRange, Long>>()
    var pos = 0
    while (pos <= text.length) {
        val nl = text.indexOf('\n', pos).let { if (it < 0) text.length else it }
        val line = text.substring(pos, nl)
        OFFSET_TAG.find(line)?.let { offset = it.groupValues[1].toLongOrNull() ?: 0L }
        var rest = line.trimStart()
        while (true) {
            val m = TIME_TAG.find(rest) ?: break
            if (m.range.first != 0) break
            found += (pos until nl) to tagMillis(m)
            rest = rest.substring(m.range.last + 1)
        }
        pos = nl + 1
    }
    val times = found
        .map { (range, t) -> RawTime(range.first, range.last + 1, (t - offset).coerceAtLeast(0L)) }
        .sortedBy { it.timeMs }
    return RawIndex(times, offset)
}

private fun tagMillis(m: MatchResult): Long {
    val min = m.groupValues[1].toLong()
    val sec = m.groupValues[2].toLong()
    val frac = m.groupValues[3]
    val fracMs = when (frac.length) {
        0 -> 0L
        1 -> frac.toLong() * 100
        2 -> frac.toLong() * 10
        else -> frac.take(3).toLong()
    }
    return min * 60_000 + sec * 1000 + fracMs
}

/** "歌名 - 歌手" */
private fun songName(track: Track): String =
    track.title + (track.artist?.takeIf { it.isNotBlank() }?.let { " - $it" } ?: "")

/** 01:23.45 */
private fun formatTime(ms: Long): String = formatMinSec(ms) + formatCenti(ms)

/** 01:23 */
private fun formatMinSec(ms: Long): String {
    val totalSec = ms / 1000
    return String.format(Locale.US, "%02d:%02d", totalSec / 60, totalSec % 60)
}

/** .45（百分秒） */
private fun formatCenti(ms: Long): String = String.format(Locale.US, ".%02d", (ms % 1000) / 10)

/** 标准 LRC 时间标签 [mm:ss.xx] */
private fun lrcTag(ms: Long): String =
    String.format(Locale.US, "[%02d:%02d.%02d]", ms / 60_000, (ms / 1000) % 60, (ms % 1000) / 10)
