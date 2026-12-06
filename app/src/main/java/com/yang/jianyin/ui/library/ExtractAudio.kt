package com.yang.jianyin.ui.library

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.library.LocalVideos
import com.yang.jianyin.library.SaveTarget
import com.yang.jianyin.library.VideoAudioExtractor
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.AppMenuItem
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * "从视频提取音频"的入口：返回一个打开相册视频选择器的函数（不需要相册权限，只能看到选中的视频）。
 * 选好后弹出提取对话框。
 */
@Composable
fun rememberExtractAudio(vm: MainViewModel): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var showList by remember { mutableStateOf(false) }
    // 系统选择器（没有视频权限时，或在列表里点"用系统选择器"）：选来的再过滤一遍
    val systemPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_VIDEOS)) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val ok = LocalVideos.filterPicked(context, uris)
                if (ok.size < uris.size) {
                    android.widget.Toast.makeText(context, "已跳过 ${uris.size - ok.size} 个不是视频或小于 1 MB 的文件", android.widget.Toast.LENGTH_SHORT).show()
                }
                if (ok.isNotEmpty()) picked = ok
            }
        }
    }
    val openSystemPicker = { systemPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Permissions.hasVideo(context)) showList = true else openSystemPicker()
    }
    if (showList) {
        VideoPickerDialog(
            max = MAX_VIDEOS,
            onPicked = { uris ->
                showList = false
                picked = uris
            },
            onSystemPicker = {
                showList = false
                openSystemPicker()
            },
            onDismiss = { showList = false },
        )
    }
    if (picked.isNotEmpty()) {
        ExtractAudioDialog(uris = picked, vm = vm, onDismiss = { picked = emptyList() })
    }
    return {
        if (Permissions.hasVideo(context)) showList = true else permission.launch(Permissions.videoPermissions())
    }
}

private const val MAX_VIDEOS = 20

/** 对话框里的一行 */
private class Row0(val uri: Uri) {
    var info by mutableStateOf<VideoAudioExtractor.VideoInfo?>(null)
    var title by mutableStateOf("")
    var artist by mutableStateOf("")
    /** 封面取第几毫秒的画面（-1 = 还没读到时长） */
    var coverMs by mutableStateOf(-1L)
    /** 封面预览（对应 coverMs） */
    var preview by mutableStateOf<Bitmap?>(null)
    var previewLoading by mutableStateOf(false)
    /** 作者被单独改过（改"全部作者"时不跟着变） */
    var artistEdited = false
}

@Composable
private fun ExtractAudioDialog(uris: List<Uri>, vm: MainViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val rows = remember(uris) { mutableStateListOf<Row0>().apply { uris.forEach { add(Row0(it)) } } }
    var allArtist by remember { mutableStateOf(vm.extractLastArtist) }
    var cover by remember { mutableStateOf(vm.extractCover) }
    var target by remember { mutableStateOf(vm.extractTarget()) }
    var playlistId by remember { mutableStateOf(vm.extractLastPlaylistId) }
    var newPlaylist by remember { mutableStateOf<String?>(null) } // 非 null = 新建歌单
    var playlistMenu by remember { mutableStateOf(false) }
    var showLocation by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var current by remember { mutableIntStateOf(0) }
    var progress by remember { mutableStateOf(0f) }
    var summary by remember { mutableStateOf<MainViewModel.ExtractSummary?>(null) }

    // 读取每个视频的名称、时长、缩略图
    LaunchedEffect(uris) {
        for (r in rows) {
            val info = vm.videoInfo(r.uri)
            r.info = info
            if (info.hasAudio && info.durationMs > 0) {
                r.coverMs = VideoAudioExtractor.defaultCoverMs(info.durationMs)
                r.preview = VideoAudioExtractor.frameAt(context, r.uri, r.coverMs, 240)
            }
            r.title = VideoAudioExtractor.safeName(info.displayName.substringBeforeLast('.'))
            if (!r.artistEdited) r.artist = allArtist
        }
    }
    // 选过的歌单已被删除时改为不加入
    if (playlistId >= 0 && playlists.none { it.id == playlistId }) playlistId = -1L

    val ready = rows.all { it.info != null }
    val usable = rows.filter { it.info?.hasAudio == true }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text(if (summary != null) "提取完成" else "从视频提取音频") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val s = summary
                when {
                    s != null -> {
                        Text(
                            buildString {
                                append("已提取 ${s.saved} 个，保存在「${s.folder}」")
                                s.playlistName?.let { append("，加入歌单「$it」") }
                                append("。已标记为有声内容，AI 介绍会按内容来写。")
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (s.failed.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text("没有成功的：", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                            s.failed.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                        }
                    }

                    running -> {
                        Text("正在提取第 ${current + 1} / ${usable.size} 个：${usable.getOrNull(current)?.title.orEmpty()}", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { (current + progress) / usable.size.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
                    }

                    else -> {
                        // ---- 全部作者 ----
                        if (rows.size > 1) {
                            OutlinedTextField(
                                value = allArtist,
                                onValueChange = { v ->
                                    allArtist = v.take(60)
                                    rows.forEach { if (!it.artistEdited) it.artist = allArtist }
                                },
                                label = { Text("作者（全部）") },
                                placeholder = { Text("视频作者") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        // ---- 每个视频 ----
                        rows.forEach { r ->
                            VideoRow(r, single = rows.size == 1, cover = cover, onStep = { delta ->
                                val d = r.info?.durationMs ?: 0L
                                if (d > 0) {
                                    // 前进/后退 1 秒，越过结尾回到开头、越过开头到结尾；连点时只取最后停下的那一帧
                                    val last = ((d - 100) / 1000) * 1000
                                    val next = r.coverMs + delta
                                    r.coverMs = when {
                                        next > d - 100 -> 0L
                                        next < 0 -> last.coerceAtLeast(0)
                                        else -> next
                                    }
                                    if (!r.previewLoading) {
                                        r.previewLoading = true
                                        scope.launch {
                                            while (true) {
                                                val at = r.coverMs
                                                VideoAudioExtractor.frameAt(context, r.uri, at, 240)?.let { r.preview = it }
                                                if (r.coverMs == at) break
                                            }
                                            r.previewLoading = false
                                        }
                                    }
                                }
                            }, onArtistChange = { v ->
                                r.artist = v.take(60)
                                r.artistEdited = true
                                if (rows.size == 1) allArtist = r.artist
                            })
                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        }
                        // ---- 封面 ----
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { cover = !cover },
                        ) {
                            Checkbox(checked = cover, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                            Text("截取视频画面当封面", style = MaterialTheme.typography.bodyMedium)
                        }
                        // ---- 歌单 ----
                        Box {
                            SettingLine(
                                "加入歌单",
                                when {
                                    newPlaylist != null -> "新建：${newPlaylist!!.ifBlank { "（输入名称）" }}"
                                    playlistId >= 0 -> playlists.firstOrNull { it.id == playlistId }?.name ?: "不加入"
                                    else -> "不加入"
                                },
                            ) { playlistMenu = true }
                            DropdownMenu(expanded = playlistMenu, onDismissRequest = { playlistMenu = false }) {
                                AppMenuItem(text = { Text("不加入") }, onClick = { playlistId = -1L; newPlaylist = null; playlistMenu = false })
                                playlists.forEach { p ->
                                    AppMenuItem(text = { Text(p.name) }, onClick = { playlistId = p.id; newPlaylist = null; playlistMenu = false })
                                }
                                AppMenuItem(text = { Text("新建歌单…") }, onClick = { newPlaylist = ""; playlistMenu = false })
                            }
                        }
                        if (newPlaylist != null) {
                            OutlinedTextField(
                                value = newPlaylist!!,
                                onValueChange = { newPlaylist = it.take(40) },
                                label = { Text("新歌单名称") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        // ---- 保存位置 ----
                        SettingLine("保存位置", target.label) { showLocation = true }
                        if (ready && usable.size < rows.size) {
                            Text(
                                "${rows.size - usable.size} 个视频没有声音，会跳过",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                summary != null -> TextButton(onClick = onDismiss) { Text("完成") }
                running -> Unit
                else -> TextButton(
                    enabled = ready && usable.isNotEmpty() && usable.all { it.title.isNotBlank() } && (newPlaylist == null || newPlaylist!!.isNotBlank()),
                    onClick = {
                        running = true
                        scope.launch {
                            val items = usable.map { MainViewModel.ExtractItem(it.uri, it.title.trim(), it.artist.trim(), it.info?.durationMs ?: 0L, it.coverMs) }
                            summary = vm.extractAudio(items, target, playlistId, newPlaylist, cover) { i, p ->
                                current = i
                                progress = p
                            }
                            running = false
                        }
                    },
                ) { Text("开始提取") }
            }
        },
        dismissButton = {
            if (summary == null && !running) TextButton(onClick = onDismiss) { Text("取消") }
        },
    )

    if (showLocation) {
        SaveLocationDialog(vm = vm, onDismiss = {
            showLocation = false
            target = vm.extractTarget()
        })
    }
}

@Composable
private fun VideoRow(r: Row0, single: Boolean, cover: Boolean, onStep: (Long) -> Unit, onArtistChange: (String) -> Unit) {
    val info = r.info
    val canPick = cover && info != null && info.hasAudio && info.durationMs > 0
    Row(verticalAlignment = Alignment.Top) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 8.dp).width(64.dp)) {
            Box(
                Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(enabled = canPick, onClick = { onStep(1000) }),
                contentAlignment = Alignment.Center,
            ) {
                // 勾选了封面时显示选中的封面画面，否则显示缩略图
                val thumb: Bitmap? = (if (cover) r.preview else null) ?: info?.thumbnail
                if (thumb != null) {
                    Image(thumb.asImageBitmap(), contentDescription = "封面预览", contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp))
                }
                if (r.previewLoading) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                }
            }
            if (canPick) {
                Text(
                    mmss(r.coverMs.coerceAtLeast(0)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
                StepButton("+1秒") { onStep(1000) }
                StepButton("−1秒") { onStep(-1000) }
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            OutlinedTextField(
                value = r.title,
                onValueChange = { r.title = it.take(80) },
                label = { Text("名称") },
                singleLine = true,
                isError = info != null && r.title.isBlank(),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = r.artist,
                onValueChange = onArtistChange,
                label = { Text(if (single) "作者" else "作者（单独修改）") },
                placeholder = { Text("视频作者") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                when {
                    info == null -> "读取中…"
                    !info.hasAudio -> "这个视频没有声音，会跳过"
                    else -> "时长 " + mmss(info.durationMs)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (info != null && !info.hasAudio) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StepButton(label: String, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = Modifier
            .padding(top = 4.dp)
            .width(56.dp)
            .clip(RoundedCornerShape(4.dp))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
    )
}

@Composable
private fun SettingLine(title: String, value: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * 提取音频的保存位置：自动 / 曲库里已有的文件夹 / 在简音自己的文件夹浏览里选（Music、Podcasts、Audiobooks 下，可以新建）。
 * 设置页和提取对话框共用。不用系统文件夹选择器。
 */
@Composable
fun SaveLocationDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    val choices = remember { vm.extractFolderChoices() }
    var auto by remember { mutableStateOf(vm.extractTargetIsAuto) }
    var selected by remember { mutableStateOf(vm.extractTarget()) }
    var browsing by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("提取音频保存位置") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val autoTarget = choices.firstOrNull()?.first ?: SaveTarget.MediaFolder("Music/")
                Choice(auto, "自动：${autoTarget.label}", "曲库里歌最多、能直接保存的文件夹") {
                    auto = true
                    selected = autoTarget
                    vm.setExtractTarget(null)
                }
                choices.forEach { (folder, n) ->
                    Choice(!auto && selected == folder, folder.label, "$n 首") {
                        auto = false
                        selected = folder
                        vm.setExtractTarget(folder)
                    }
                }
                val music = SaveTarget.MediaFolder("Music/")
                if (choices.none { it.first == music }) {
                    Choice(!auto && selected == music, "Music", "手机自带的音乐文件夹") {
                        auto = false
                        selected = music
                        vm.setExtractTarget(music)
                    }
                }
                // 浏览里选的（不在上面列表里）、以前在系统选择器里选的
                val current = selected
                if (!auto && current != music && choices.none { it.first == current }) {
                    Choice(true, current.label, if (current is SaveTarget.Tree) "以前在系统选择器里选的" else "自己选的文件夹") {}
                }
                TextButton(onClick = { browsing = true }) { Text("浏览其他文件夹（可以新建）…") }
                Text(
                    "可以保存到 Music、Podcasts、Audiobooks 和它们下面的文件夹",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
    if (browsing) {
        AudioFolderDialog(
            start = (selected as? SaveTarget.MediaFolder)?.relativePath,
            onPick = { rel ->
                browsing = false
                val t = SaveTarget.MediaFolder(rel)
                vm.setExtractTarget(t)
                selected = t
                auto = false
            },
            onDismiss = { browsing = false },
        )
    }
}

/** 能直接保存音频的根文件夹（Recordings 里的会被当成录音过滤掉，不列出） */
private val SAVE_ROOTS = listOf("Music", "Podcasts", "Audiobooks")

/**
 * 简音自己的文件夹浏览（保存位置用）：只在 Music / Podcasts / Audiobooks 下浏览，可以新建文件夹。
 * [start]、返回值都是相对路径，如 "Music/抖音/"。
 */
@Composable
private fun AudioFolderDialog(start: String?, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    @Suppress("DEPRECATION")
    val storage = remember { android.os.Environment.getExternalStorageDirectory() }
    var rel by remember { mutableStateOf(start?.trim('/')?.takeIf { it.substringBefore('/') in SAVE_ROOTS }) }
    var subs by remember { mutableStateOf<List<String>>(emptyList()) }
    var newName by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(rel) {
        val r = rel
        subs = if (r == null) {
            SAVE_ROOTS
        } else {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                java.io.File(storage, r).listFiles()
                    ?.filter { it.isDirectory && !it.name.startsWith('.') }
                    ?.map { it.name }
                    ?.sortedBy { it.lowercase() }
                    .orEmpty()
            }
        }
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        androidx.activity.compose.BackHandler(enabled = rel != null) {
            rel = rel?.substringBeforeLast('/', "")?.ifEmpty { null }
        }
        androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding().imePadding()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Text("选择保存文件夹", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                    TextButton(enabled = rel != null, onClick = { newName = "" }) { Text("新建") }
                }
                // 路径：手机存储 › Music › 抖音
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState(Int.MAX_VALUE))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    val segs = rel?.split('/').orEmpty()
                    Text(
                        "手机存储",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (segs.isEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { rel = null },
                    )
                    segs.forEachIndexed { i, seg ->
                        Text(" › ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val last = i == segs.lastIndex
                        Text(
                            seg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                            modifier = if (last) Modifier else Modifier.clickable { rel = segs.take(i + 1).joinToString("/") },
                        )
                    }
                }
                androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f)) {
                    if (rel != null) {
                        item(key = "..") {
                            FolderPickRow("上一级", up = true) { rel = rel?.substringBeforeLast('/', "")?.ifEmpty { null } }
                        }
                    }
                    items(subs.size, key = { subs[it] }) { i ->
                        val name = subs[i]
                        FolderPickRow(name) { rel = if (rel == null) name else "$rel/$name" }
                    }
                    if (rel != null && subs.isEmpty()) {
                        item(key = "none") {
                            Text(
                                "没有子文件夹，可以点右上角\"新建\"",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
                androidx.compose.material3.Button(
                    enabled = rel != null,
                    onClick = { rel?.let { onPick("$it/") } },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(if (rel == null) "先选一个文件夹" else "保存到「${rel!!.substringAfterLast('/')}」", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    val name = newName
    if (name != null) {
        val bad = name.isBlank() || name.any { it in "\\/:*?\"<>|" } || name.startsWith('.')
        AlertDialog(
            onDismissRequest = { newName = null },
            title = { Text("新建文件夹") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { newName = it.take(40) },
                    label = { Text("文件夹名称") },
                    singleLine = true,
                    isError = name.isNotEmpty() && bad,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(enabled = !bad, onClick = {
                    val n = name.trim()
                    val r = rel ?: return@TextButton
                    // 能建就先建好；建不了也没关系，保存第一个文件时系统会自动建
                    runCatching { java.io.File(storage, "$r/$n").mkdirs() }
                    rel = "$r/$n"
                    newName = null
                }) { Text("新建") }
            },
            dismissButton = { TextButton(onClick = { newName = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun FolderPickRow(name: String, up: Boolean = false, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        com.yang.jianyin.ui.components.IconTile(if (up) com.yang.jianyin.R.drawable.ic_arrow_back else com.yang.jianyin.R.drawable.ic_folder)
        Spacer(Modifier.width(12.dp))
        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Choice(selected: Boolean, title: String, hint: String?, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 2.dp),
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(end = 8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun mmss(ms: Long) = String.format(Locale.US, "%d:%02d", ms / 60_000, (ms / 1000) % 60)
