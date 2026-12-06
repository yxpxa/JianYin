package com.yang.jianyin.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.activity.compose.BackHandler
import com.yang.jianyin.R
import com.yang.jianyin.library.MediaScan
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.IconTile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 文件夹浏览时的一行 */
private class SubFolder(val file: File, val audio: Int)

/** 当前文件夹的情况 */
private class FolderInfo(
    val subFolders: List<SubFolder>,
    /** 直接在这个文件夹里的音乐文件数 */
    val audio: Int,
    /** 其中系统已收录的 */
    val indexed: Int,
    /** 这个文件夹或上级里有 .nomedia 的那个文件夹 */
    val noMedia: File?,
)

/**
 * 简音自己的文件夹浏览（不用系统文件夹选择器，不会每次弹"允许访问"）：
 * 显示每个文件夹里有几首音乐、系统收录了几首、有没有 .nomedia，选好后扫描这个文件夹（含子文件夹）。
 * 浏览不了时（个别系统不让直接读文件夹）调用 [onSystemPicker]。
 */
@Composable
fun ScanFolderDialog(vm: MainViewModel, onScan: (String) -> Unit, onSystemPicker: () -> Unit, onDismiss: () -> Unit) {
    FolderBrowserDialog(
        vm = vm,
        lyricsMode = false,
        startPath = vm.lastScanFolder.value,
        onPick = onScan,
        onSystemPicker = onSystemPicker,
        onDismiss = onDismiss,
    )
}

/** 选歌词文件夹：同样的浏览，显示每个文件夹里有几个 .lrc（需要所有文件访问权限） */
@Composable
fun LyricsFolderDialog(vm: MainViewModel, startPath: String?, onPick: (String) -> Unit, onSystemPicker: () -> Unit, onDismiss: () -> Unit) {
    FolderBrowserDialog(vm, lyricsMode = true, startPath = startPath, onPick = onPick, onSystemPicker = onSystemPicker, onDismiss = onDismiss)
}

private fun isLrc(f: File) = f.isFile && f.name.endsWith(".lrc", ignoreCase = true)

@Composable
private fun FolderBrowserDialog(
    vm: MainViewModel,
    lyricsMode: Boolean,
    startPath: String?,
    onPick: (String) -> Unit,
    onSystemPicker: () -> Unit,
    onDismiss: () -> Unit,
) {
    val onScan = onPick
    val context = LocalContext.current
    val roots = remember { MediaScan.storageRoots(context) }
    val start = remember {
        startPath?.let(::File)?.takeIf { it.isDirectory } ?: roots.firstOrNull()
    }
    // 歌词模式数 .lrc，扫描模式数音乐文件
    val counts: (File) -> Boolean = if (lyricsMode) ::isLrc else MediaScan::isAudio
    var current by remember { mutableStateOf(start) }
    var info by remember { mutableStateOf<FolderInfo?>(null) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(current) {
        val dir = current ?: return@LaunchedEffect
        info = null
        val loaded = withContext(Dispatchers.IO) {
            val children = dir.listFiles() ?: return@withContext null
            val subs = children
                .filter { it.isDirectory && !it.name.startsWith('.') }
                .sortedBy { it.name.lowercase() }
                .map { d -> SubFolder(d, d.listFiles()?.count(counts) ?: 0) }
            FolderInfo(
                subFolders = subs,
                audio = children.count(counts),
                indexed = 0,
                noMedia = if (lyricsMode) null else MediaScan.noMediaFolder(context, dir),
            )
        }
        if (loaded == null) {
            failed = true
        } else {
            val indexed = if (loaded.audio > 0 && !lyricsMode) vm.indexedCountIn(dir.absolutePath) else 0
            info = FolderInfo(loaded.subFolders, loaded.audio, indexed, loaded.noMedia)
        }
    }

    val root = roots.firstOrNull { r -> current?.absolutePath?.startsWith(r.absolutePath) == true }
    val atRoot = current == null || current?.absolutePath == root?.absolutePath
    val goUp: () -> Unit = {
        current = if (atRoot) null else current?.parentFile
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler(enabled = current != null && !(atRoot && roots.size <= 1)) { goUp() }
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Text(if (lyricsMode) "选择歌词文件夹" else "选择要扫描的文件夹", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(64.dp))
                }
                if (failed) {
                    Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "这台手机不允许简音直接浏览文件夹，请用系统文件夹选择器选（会弹出\"允许访问\"，点允许即可）。",
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = onSystemPicker) { Text("用系统文件夹选择器") }
                    }
                    return@Column
                }
                // ---- 路径导航 ----
                Breadcrumb(current, root, roots.size > 1, onJump = { current = it })
                // ---- 当前文件夹情况 ----
                val i = info
                val dir = current
                if (dir != null && i != null) {
                    if (lyricsMode) LyricsStatus(i) else StatusCard(i)
                }
                // ---- 子文件夹 ----
                Column(Modifier.weight(1f)) {
                    when {
                        dir == null -> LazyColumn {
                            items(roots, key = { it.absolutePath }) { r ->
                                FolderLine(if (r == roots.first()) "手机存储" else "SD 卡（${r.name}）", null) { current = r }
                            }
                        }
                        i == null -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                        }
                        else -> LazyColumn {
                            if (!atRoot || roots.size > 1) {
                                item(key = "..") { FolderLine("上一级", null, up = true, onClick = goUp) }
                            }
                            items(i.subFolders, key = { it.file.absolutePath }) { s ->
                                FolderLine(s.file.name, s.audio, unit = if (lyricsMode) "个歌词" else "首") { current = s.file }
                            }
                            if (i.subFolders.isEmpty()) {
                                item(key = "none") {
                                    Text(
                                        "没有子文件夹",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                // ---- 扫描 ----
                Button(
                    enabled = dir != null && i != null,
                    onClick = { dir?.let { onScan(it.absolutePath) } },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    val name = if (atRoot) "手机存储" else dir?.name.orEmpty()
                    Text(
                        when {
                            dir == null -> "先选一个文件夹"
                            lyricsMode -> "用「$name」作为歌词文件夹"
                            else -> "扫描「$name」（含子文件夹）"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun Breadcrumb(current: File?, root: File?, multiRoot: Boolean, onJump: (File?) -> Unit) {
    // 手机存储 › Music › qqmusic
    val parts = ArrayList<Pair<String, File?>>()
    if (multiRoot) parts += "存储" to null
    if (current != null && root != null) {
        parts += (if (root.absolutePath.contains("/emulated/")) "手机存储" else "SD 卡") to root
        val rel = current.absolutePath.removePrefix(root.absolutePath).trim('/')
        var f = root
        if (rel.isNotEmpty()) rel.split('/').forEach { seg ->
            f = File(f, seg)
            parts += seg to f
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState(Int.MAX_VALUE))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        parts.forEachIndexed { index, (name, file) ->
            if (index > 0) Text(" › ", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            val last = index == parts.lastIndex
            Text(
                name,
                style = MaterialTheme.typography.bodyMedium,
                color = if (last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                modifier = if (last) Modifier else Modifier.clickable { onJump(file) },
            )
        }
    }
}

@Composable
private fun StatusCard(i: FolderInfo) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                when {
                    i.audio == 0 -> "这个文件夹里没有音乐文件（子文件夹里的也会一起扫描）"
                    i.indexed >= i.audio -> "这里有 ${i.audio} 个音乐文件，系统都已收录"
                    else -> "这里有 ${i.audio} 个音乐文件，系统收录了 ${i.indexed} 个"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (i.noMedia != null) {
                Text(
                    "「${i.noMedia.name}」里有 .nomedia 文件：系统不收录它下面的音频，简音也就看不到。用文件管理器删掉这个 .nomedia 文件后再扫描",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun LyricsStatus(i: FolderInfo) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Text(
            if (i.audio == 0) "这个文件夹里没有 .lrc 歌词文件（子文件夹里的也会用）" else "这里有 ${i.audio} 个 .lrc 歌词文件（子文件夹里的也会用）",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun FolderLine(name: String, audio: Int?, up: Boolean = false, unit: String = "首", onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        IconTile(if (up) R.drawable.ic_arrow_back else R.drawable.ic_folder)
        Spacer(Modifier.width(12.dp))
        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (audio != null && audio > 0) {
            Text("$audio $unit", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
