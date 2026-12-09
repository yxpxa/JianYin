package com.yang.jianyin.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import com.yang.jianyin.ui.components.DragDropState
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.HorizontalPager
import com.yang.jianyin.library.MusicFolder
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.yang.jianyin.library.ArtistGroup
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.BuildConfig
import com.yang.jianyin.R
import com.yang.jianyin.data.PlaylistSummary
import com.yang.jianyin.data.SortOrder
import com.yang.jianyin.data.Track
import com.yang.jianyin.library.ScanState
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.AlbumArt
import com.yang.jianyin.ui.components.CenterMessage
import com.yang.jianyin.ui.components.ConfirmDialog
import com.yang.jianyin.ui.components.EmptyState
import com.yang.jianyin.ui.components.TextInputDialog
import com.yang.jianyin.ui.components.TrackList
import com.yang.jianyin.ui.components.ViewModeToggle
import com.yang.jianyin.ui.components.playAllHeader
import com.yang.jianyin.data.QueueSource
import com.yang.jianyin.ui.components.PlaylistEqDialog
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import com.yang.jianyin.ui.components.ArtworkLoader
import com.yang.jianyin.ui.components.CompactTonalButton
import com.yang.jianyin.ui.components.GRID_COLUMNS
import com.yang.jianyin.ui.components.ListHeaderRow
import com.yang.jianyin.ui.components.IconTile
import com.yang.jianyin.ui.components.AppMenuItem

private val TABS = listOf("歌曲", "歌手", "歌单", "文件夹", "最近")

/** 首页：歌曲 / 歌手 / 歌单（第一个是"我喜欢"）/ 文件夹 / 最近 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: MainViewModel,
    snackbar: SnackbarHostState,
    bottomBar: @Composable () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onOpenAiPlaylist: () -> Unit,
    onOpenFtp: () -> Unit,
) {
    val context = LocalContext.current
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val scanState by vm.scanState.collectAsStateWithLifecycle()
    val sortOrder by vm.sortOrder.collectAsStateWithLifecycle()
    // 标签页：点标签或左右滑动切换
    val pagerState = rememberPagerState(pageCount = { TABS.size })
    val tab = pagerState.currentPage
    val scope = rememberCoroutineScope()

    // ---- 权限 ----
    var hasPermission by remember { mutableStateOf(Permissions.hasAudio(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        hasPermission = Permissions.hasAudio(context)
    }
    LaunchedEffect(Unit) {
        val missing = Permissions.missing(context)
        if (missing.isNotEmpty()) permissionLauncher.launch(missing)
    }
    // 从系统设置页手动开启权限后回到 App，重新检查一次
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasPermission = Permissions.hasAudio(context)
    }
    LaunchedEffect(hasPermission) {
        if (hasPermission) vm.onPermissionGranted()
    }

    // ---- 扫描结果提示 ----
    LaunchedEffect(scanState) {
        when (val s = scanState) {
            is ScanState.Done -> {
                val r = s.result
                // 重复歌曲的提示合并在同一条里（分开发会被后一条顶掉）
                val dup = vm.duplicates.value
                val dupText = buildList {
                    if (dup.exactCopyCount > 0) add("${dup.exactCopyCount} 首完全相同的已自动去重")
                    if (dup.unresolvedCount > 0) add("${dup.unresolvedCount} 组同名歌曲待选择（设置 › 重复歌曲）")
                    if (r.newlyIndexed > 0) add("找到 ${r.newlyIndexed} 个系统还没收录的音频文件，已收录")
                    if (r.stale > 0) add("${r.stale} 个已被移走或删除的文件已从列表去掉")
                    if (r.noMedia > 0) {
                        val where = r.noMediaFolders.joinToString("、") { it.trimEnd('/').substringAfterLast('/') }
                        add("${r.noMedia} 个音频文件所在文件夹有 .nomedia（$where），系统不收录，删掉 .nomedia 后再扫描")
                    }
                }.joinToString("；")
                vm.toast(
                    "扫描完成：共 ${r.total} 首（新增 ${r.added}，移除 ${r.removed}，过滤 ${r.filtered} 个非歌曲音频）" +
                        if (dupText.isEmpty()) "" else "。$dupText",
                )
                vm.consumeScanState()
            }
            is ScanState.Failed -> {
                vm.toast("扫描失败：${s.message}")
                vm.consumeScanState()
            }
            else -> Unit
        }
    }
    val scanning = scanState is ScanState.Scanning

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    // 比默认 64dp 矮 12dp，标签行跟着上移，首页更紧凑
                    expandedHeight = 52.dp,
                    title = {
                        Column {
                            Text("简音")
                            Text(
                                text = "${tracks.size} 首 · v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = onOpenSearch, enabled = hasPermission) {
                            Icon(painterResource(R.drawable.ic_search), contentDescription = "搜索")
                        }
                        if (tab == 3) {
                            // 文件夹页：重新扫描（扫描中显示转圈）
                            IconButton(onClick = vm::rescan, enabled = hasPermission && !scanning) {
                                if (scanning) {
                                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                                } else {
                                    Icon(painterResource(R.drawable.ic_refresh), contentDescription = "重新扫描")
                                }
                            }
                        }
                        if (tab == 0) {
                            val extractAudio = rememberExtractAudio(vm)
                            SortMenu(current = sortOrder, onSelect = vm::setSortOrder, onExtractAudio = extractAudio)
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(painterResource(R.drawable.ic_settings), contentDescription = "设置")
                        }
                    },
                )
                PrimaryTabRow(selectedTabIndex = tab) {
                    TABS.forEachIndexed { index, label ->
                        // 比默认 48dp 矮 4dp：文字和下面短横线的间距缩小 2dp
                        Tab(
                            selected = tab == index,
                            onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                            modifier = Modifier.height(44.dp),
                            selectedContentColor = MaterialTheme.colorScheme.primary,
                            unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ) {
                            Text(label, style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
                if (scanning) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (!hasPermission) {
            PermissionPrompt(
                padding = padding,
                onRequest = { permissionLauncher.launch(Permissions.missing(context)) },
                onOpenSettings = { Permissions.openAppSettings(context) },
            )
        } else {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                key = { it },
            ) { page ->
                when (page) {
                    0 -> SongsTab(vm, padding, scanning, onOpenSettings)
                    1 -> ArtistsTab(vm, padding, active = pagerState.currentPage == 1)
                    2 -> PlaylistsTab(vm, padding, onOpenPlaylist, onOpenAiPlaylist, active = pagerState.currentPage == 2)
                    3 -> FoldersTab(vm, padding, active = pagerState.currentPage == 3, onOpenFtp = onOpenFtp)
                    else -> RecentTab(vm, padding)
                }
            }
        }
    }
}

/** 歌单列表里第一个歌单的位置（前面是"新建歌单"行和"我喜欢"） */
private const val FIRST_PLAYLIST_INDEX = 2

/** 列表/宫格设置按标签页分别记 */
private const val GRID_SONGS = "songs"
private const val GRID_FAVORITES = "favorites"
private const val GRID_ARTIST = "artist"
private const val GRID_PLAYLISTS = "playlists"

// ======================= 歌曲 =======================

@Composable
private fun SongsTab(
    vm: MainViewModel,
    padding: PaddingValues,
    scanning: Boolean,
    onOpenSettings: () -> Unit,
) {
    val tracks by vm.sortedTracks.collectAsStateWithLifecycle()
    val showHint by vm.showBackgroundHint.collectAsStateWithLifecycle()
    val grid by vm.gridMode(GRID_SONGS).collectAsStateWithLifecycle()

    when {
        tracks.isEmpty() && scanning -> CenterMessage(padding) {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text("正在扫描手机里的音乐…")
        }

        tracks.isEmpty() -> EmptyState(
            padding = padding,
            title = "没有找到歌曲",
            message = "请确认 mp3 等音乐文件在手机存储里（如 Music、Download 文件夹），然后重新扫描。",
        ) {
            Button(onClick = vm::rescan) { Text("重新扫描") }
        }

        else -> TrackList(
            tracks = tracks,
            vm = vm,
            contentPadding = padding,
            source = QueueSource.ALL,
            grid = grid,
            header = {
                if (showHint) {
                    item(key = "bg_hint") {
                        BackgroundHintCard(
                            onOpen = onOpenSettings,
                            onDismiss = vm::dismissBackgroundHint,
                        )
                    }
                }
                playAllHeader(tracks.size, grid = grid, onGridChange = { vm.setGridMode(GRID_SONGS, it) }) {
                    vm.playAll(tracks, QueueSource.ALL)
                }
            },
        )
    }
}

@Composable
private fun SortMenu(current: SortOrder, onSelect: (SortOrder) -> Unit, onExtractAudio: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_sort), contentDescription = "排序")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SortOrder.entries.forEach { order ->
                AppMenuItem(
                    text = {
                        Text(
                            text = (if (order == current) "✓ " else "    ") + order.label,
                            color = if (order == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    onClick = {
                        open = false
                        onSelect(order)
                    },
                )
            }
            HorizontalDivider()
            AppMenuItem(
                text = { Text("    从视频提取音频") },
                onClick = {
                    open = false
                    onExtractAudio()
                },
            )
        }
    }
}

/** 华为/荣耀手机首次使用时的后台设置提示 */
@Composable
private fun BackgroundHintCard(onOpen: () -> Unit, onDismiss: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("建议设置后台播放权限", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text("防止锁屏后音乐被系统停止", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth()) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("不再提示") }
                TextButton(onClick = onOpen) { Text("去设置") }
            }
        }
    }
}

// ======================= 歌手 =======================

@Composable
private fun ArtistsTab(vm: MainViewModel, padding: PaddingValues, active: Boolean) {
    val artists by vm.artists.collectAsStateWithLifecycle()
    var openName by rememberSaveable { mutableStateOf<String?>(null) }
    val open = openName?.let { n -> artists.firstOrNull { it.name == n } }

    if (open != null) {
        BackHandler(enabled = active) { openName = null }
        val source = QueueSource("歌手 · ${open.name}")
        val grid by vm.gridMode(GRID_ARTIST).collectAsStateWithLifecycle()
        TrackList(
            tracks = open.tracks,
            vm = vm,
            contentPadding = padding,
            source = source,
            grid = grid,
            header = {
                // 第一行：← 歌手名，右侧列表/宫格切换（点歌曲就能播放，不放播放按钮）
                item(key = "artist_header") {
                    BackTitleRow(open.name, null, onBack = { openName = null }) {
                        ViewModeToggle(grid) { vm.setGridMode(GRID_ARTIST, it) }
                    }
                }
            },
        )
        return
    }

    if (artists.isEmpty()) {
        EmptyState(padding = padding, title = "还没有歌曲", message = "扫描到手机里的歌曲后，这里按歌手列出。")
        return
    }
    // 先排好每一行（字母分段 + 歌手），记下每个字母在列表里的位置，右侧字母条点一下直接跳过去
    val rows = remember(artists) {
        val out = ArrayList<Any>()
        var last: Char? = null
        for (a in artists) {
            if (a.name != Track.UNKNOWN_ARTIST && a.letter != last) {
                last = a.letter
                out += a.letter
            }
            out += a
        }
        out
    }
    val letterIndex = remember(rows) {
        rows.withIndex().filter { it.value is Char }.associate { (it.value as Char) to it.index }
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var activeLetter by remember { mutableStateOf<Char?>(null) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(modifier = Modifier.fillMaxSize(), state = listState, contentPadding = padding) {
            items(rows, key = { r -> if (r is Char) "letter_$r" else "artist_" + (r as ArtistGroup).name }) { r ->
                if (r is Char) {
                    Text(
                        r.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 2.dp),
                    )
                } else {
                    val a = r as ArtistGroup
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { openName = a.name }
                            // 右边留出字母条的位置
                            .padding(start = 16.dp, end = if (letterIndex.size > 1) 24.dp else 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AlbumArt(trackId = a.coverTrackId, size = 48.dp, cornerRadius = 24.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${a.tracks.size} 首",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { vm.playAll(a.tracks, QueueSource("歌手 · ${a.name}")) }) {
                            Icon(
                                painterResource(R.drawable.ic_play),
                                contentDescription = "播放${a.name}的歌",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        if (letterIndex.size > 1) {
            LetterBar(
                letters = letterIndex.keys.toList(),
                active = activeLetter,
                onActive = { activeLetter = it },
                // 从顶到底占满高度（上下各留一点），字母均匀分开，好点
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxHeight()
                    .padding(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 8.dp),
            ) { letter ->
                letterIndex[letter]?.let { scope.launch { listState.scrollToItem(it) } }
            }
        }
        // 拖动字母条时，在列表中间显示大字母（不遮住右边的按钮）
        activeLetter?.let { l ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(64.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)),
            ) {
                Text(l.toString(), color = MaterialTheme.colorScheme.onPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * 右侧竖排的字母条（只列出现有歌手的首字母）：从上到下均匀分布，点一下或上下滑动跳到那个字母。
 * 拖动时手指左右偏一点也不影响，字母条本身不动。
 */
@Composable
private fun LetterBar(
    letters: List<Char>,
    active: Char?,
    onActive: (Char?) -> Unit,
    modifier: Modifier = Modifier,
    onLetter: (Char) -> Unit,
) {
    val pick by rememberUpdatedState(onLetter)
    val setActive by rememberUpdatedState(onActive)
    val current by rememberUpdatedState(active)
    var barHeight by remember { mutableIntStateOf(1) }
    // 字母少时不拉得太开：每个字母最多占 36dp
    val maxHeight = (letters.size * 36).dp
    fun letterAt(y: Float): Char = letters[(y / barHeight * letters.size).toInt().coerceIn(0, letters.lastIndex)]
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly,
        modifier = modifier
            .heightIn(max = maxHeight)
            .width(24.dp)
            .onSizeChanged { barHeight = it.height.coerceAtLeast(1) }
            .pointerInput(letters) {
                detectTapGestures { o -> pick(letterAt(o.y)) }
            }
            .pointerInput(letters) {
                detectVerticalDragGestures(
                    onDragStart = { o -> letterAt(o.y).also { setActive(it); pick(it) } },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        val l = letterAt(change.position.y)
                        if (l != current) {
                            setActive(l)
                            pick(l)
                        }
                    },
                    onDragEnd = { setActive(null) },
                    onDragCancel = { setActive(null) },
                )
            },
    ) {
        letters.forEach { l ->
            Text(
                l.toString(),
                fontSize = 12.sp,
                fontWeight = if (l == active) FontWeight.Bold else FontWeight.Medium,
                color = if (l == active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 二级页面顶部：← 标题 / 副标题 */
@Composable
private fun BackTitleRow(
    title: String,
    subtitle: String?,
    onBack: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 8.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回")
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}

// ======================= 我喜欢（歌单页第一个，不能删除） =======================

@Composable
private fun FavoritesContent(vm: MainViewModel, padding: PaddingValues, onBack: () -> Unit) {
    val tracks by vm.favoriteTracks.collectAsStateWithLifecycle()
    val grid by vm.gridMode(GRID_FAVORITES).collectAsStateWithLifecycle()
    TrackList(
        tracks = tracks,
        vm = vm,
        contentPadding = padding,
        source = QueueSource.FAVORITES,
        grid = grid,
        header = {
            item(key = "favorites_header") { BackTitleRow("我喜欢", null, onBack) }
            playAllHeader(tracks.size, grid = grid, onGridChange = { vm.setGridMode(GRID_FAVORITES, it) }) {
                vm.playAll(tracks, QueueSource.FAVORITES)
            }
            if (tracks.isEmpty()) {
                item(key = "favorites_empty") {
                    Text(
                        "还没有喜欢的歌。在歌曲右侧的 ⋮ 菜单，或者播放页的 ♡ 按钮收藏歌曲。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                    )
                }
            }
        },
    )
}

/** 歌单列表里固定在第一个的"我喜欢" */
@Composable
private fun FavoritesRow(count: Int, coverTrackId: Long?, onClick: () -> Unit, onPlay: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 封面：第一首喜欢的歌的封面 + 右上角红心；还没有喜欢的歌时显示心形图标
        if (coverTrackId != null) {
            Box(Modifier.size(48.dp)) {
                AlbumArt(trackId = coverTrackId, size = 48.dp)
                HeartBadge(Modifier.align(Alignment.TopEnd), 16.dp)
            }
        } else {
            IconTile(R.drawable.ic_favorite)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("我喜欢", style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            Text("$count 首", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onPlay, enabled = count > 0) {
            Icon(painterResource(R.drawable.ic_play), contentDescription = "播放我喜欢", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 封面右上角的红心（白色描边，任何封面上都看得清） */
@Composable
private fun HeartBadge(modifier: Modifier, size: Dp) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_favorite), contentDescription = null, tint = Color.White, modifier = Modifier.size(size))
        Icon(painterResource(R.drawable.ic_favorite), contentDescription = null, tint = Color(0xFFE53935), modifier = Modifier.size(size * 0.78f))
    }
}

/** 宫格模式的"我喜欢" */
@Composable
private fun FavoritesGridCell(count: Int, coverTrackId: Long?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (coverTrackId != null) {
                AlbumArt(trackId = coverTrackId, size = maxWidth, cornerRadius = 10.dp, pixels = ArtworkLoader.MEDIUM_PX)
                HeartBadge(Modifier.align(Alignment.TopEnd).padding(6.dp), 24.dp)
            } else {
                Icon(
                    painterResource(R.drawable.ic_favorite),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(40.dp),
                )
            }
        }
        Text("我喜欢", style = MaterialTheme.typography.bodyMedium, maxLines = 1, modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp))
        Text(
            "$count 首",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 2.dp),
        )
    }
}

// ======================= 歌单 =======================

@Composable
private fun PlaylistsTab(
    vm: MainViewModel,
    padding: PaddingValues,
    onOpenPlaylist: (Long) -> Unit,
    onOpenAiPlaylist: () -> Unit,
    active: Boolean,
) {
    // "我喜欢"在歌单页里打开（返回键回到歌单列表）
    var openFavorites by rememberSaveable { mutableStateOf(false) }
    if (openFavorites) {
        BackHandler(enabled = active) { openFavorites = false }
        FavoritesContent(vm, padding, onBack = { openFavorites = false })
        return
    }
    val favorites by vm.favoriteTracks.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val aiConfig by vm.aiConfig.collectAsStateWithLifecycle()
    val grid by vm.gridMode(GRID_PLAYLISTS).collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<PlaylistSummary?>(null) }
    var eqFor by remember { mutableStateOf<PlaylistSummary?>(null) }
    var deleting by remember { mutableStateOf<PlaylistSummary?>(null) }

    // 长按歌单拖动排序：拖动时改本地列表，松手后保存
    val ordered = remember { mutableStateListOf<PlaylistSummary>().apply { addAll(playlists) } }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var moved by remember { mutableStateOf(false) }
    val dragState = remember(listState) {
        // 第 0 项是"新建歌单"那一行，第 1 项是固定的"我喜欢"，歌单从第 2 项开始；只有歌单（key 是 id）能拖动
        DragDropState(listState, canMove = { it.key is Long }) { from, to ->
            val a = from - FIRST_PLAYLIST_INDEX
            val b = to - FIRST_PLAYLIST_INDEX
            if (a in ordered.indices && b in ordered.indices) {
                ordered.add(b, ordered.removeAt(a))
                moved = true
            }
        }
    }
    LaunchedEffect(playlists) {
        if (dragState.draggingItemIndex == null) {
            ordered.clear()
            ordered.addAll(playlists)
        }
    }
    fun endDrag() {
        dragState.onDragInterrupted()
        if (moved) {
            moved = false
            vm.reorderPlaylists(ordered.map { it.id })
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            // 宫格模式不支持拖动排序（长按是弹出菜单）
            .pointerInput(dragState, grid) {
                if (grid) return@pointerInput
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset ->
                        if (dragState.onDragStart(offset)) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDrag = { change, dragAmount ->
                        if (dragState.draggingItemIndex == null) return@detectDragGesturesAfterLongPress
                        change.consume()
                        val overscroll = dragState.onDrag(dragAmount.y)
                        if (overscroll != 0f) scope.launch { listState.scrollBy(overscroll) }
                    },
                    onDragEnd = { endDrag() },
                    onDragCancel = { endDrag() },
                )
            },
        contentPadding = padding,
    ) {
        item(key = "new_playlist") {
            // 新建歌单 | 自动歌单（AI）……列表/宫格，和歌曲页顶部同一种样式
            ListHeaderRow(grid = grid, onGridChange = { vm.setGridMode(GRID_PLAYLISTS, it) }) {
                CompactTonalButton(icon = R.drawable.ic_add, label = "新建歌单", onClick = { creating = true })
                if (aiConfig.enabled) {
                    Spacer(Modifier.width(8.dp))
                    CompactTonalButton(icon = R.drawable.ic_ai, label = "自动歌单", onClick = onOpenAiPlaylist)
                }
            }
        }
        if (grid) {
            // 第一格是"我喜欢"（null）
            val cells: List<PlaylistSummary?> = listOf<PlaylistSummary?>(null) + ordered
            items(cells.chunked(GRID_COLUMNS), key = { "row_" + (it.first()?.id ?: "favorites") }) { row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    row.forEach { p ->
                        if (p == null) {
                            FavoritesGridCell(favorites.size, favorites.firstOrNull()?.id, Modifier.weight(1f)) { openFavorites = true }
                            return@forEach
                        }
                        PlaylistGridCell(
                            playlist = p,
                            modifier = Modifier.weight(1f),
                            onClick = { onOpenPlaylist(p.id) },
                        ) { close ->
                            PlaylistMenuItems(
                                playlist = p,
                                close = close,
                                onPlay = { vm.playPlaylist(p.id, p.name) },
                                onRename = { renaming = p },
                                onToggleHidden = { vm.setPlaylistHidden(p.id, !p.hiddenInLibrary) },
                                onEq = { eqFor = p },
                                onDelete = { deleting = p },
                            )
                        }
                    }
                    repeat(GRID_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        } else {
            item(key = "favorites") {
                FavoritesRow(
                    count = favorites.size,
                    coverTrackId = favorites.firstOrNull()?.id,
                    onClick = { openFavorites = true },
                    onPlay = { vm.playAll(favorites, QueueSource.FAVORITES) },
                )
            }
        }
        if (!grid) itemsIndexed(ordered, key = { _, p -> p.id }) { index, p ->
            val dragging = index + FIRST_PLAYLIST_INDEX == dragState.draggingItemIndex
            PlaylistRow(
                modifier = if (dragging) {
                    Modifier
                        .zIndex(1f)
                        .graphicsLayer { translationY = dragState.draggingItemOffset }
                        .shadow(8.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                } else {
                    Modifier.animateItem()
                },
                playlist = p,
                onClick = { onOpenPlaylist(p.id) },
                onPlay = { vm.playPlaylist(p.id, p.name) },
                onRename = { renaming = p },
                onToggleHidden = { vm.setPlaylistHidden(p.id, !p.hiddenInLibrary) },
                onEq = { eqFor = p },
                onDelete = { deleting = p },
            )
        }
        if (playlists.isEmpty()) {
            item(key = "empty_hint") {
                Text(
                    "新建歌单，然后在歌曲的 ⋮ 菜单里选择\"添加到歌单\"。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                )
            }
        }
    }

    if (creating) {
        TextInputDialog(
            title = "新建歌单",
            initial = "",
            confirmLabel = "创建",
            onConfirm = { name ->
                vm.createPlaylist(name)
                creating = false
            },
            onDismiss = { creating = false },
        )
    }
    eqFor?.let { p ->
        PlaylistEqDialog(playlistId = p.id, playlistName = p.name, vm = vm, onDismiss = { eqFor = null })
    }
    renaming?.let { p ->
        TextInputDialog(
            title = "重命名歌单",
            initial = p.name,
            confirmLabel = "保存",
            onConfirm = { name ->
                vm.renamePlaylist(p.id, name)
                renaming = null
            },
            onDismiss = { renaming = null },
        )
    }
    deleting?.let { p ->
        ConfirmDialog(
            title = "删除歌单",
            message = "确定删除歌单「${p.name}」吗？只删除歌单，不会删除手机里的歌曲文件。",
            confirmLabel = "删除",
            onConfirm = {
                vm.deletePlaylist(p.id)
                deleting = null
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun PlaylistRow(
    playlist: PlaylistSummary,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    onRename: () -> Unit,
    onToggleHidden: () -> Unit,
    onEq: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumArt(trackId = playlist.coverTrackId, size = 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(playlist.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${playlist.trackCount} 首" + if (playlist.hiddenInLibrary) " · 不在歌曲库显示" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    painterResource(R.drawable.ic_more_vert),
                    contentDescription = "更多",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                PlaylistMenuItems(
                    playlist = playlist,
                    close = { menuOpen = false },
                    onPlay = onPlay,
                    onRename = onRename,
                    onToggleHidden = onToggleHidden,
                    onEq = onEq,
                    onDelete = onDelete,
                )
            }
        }
    }
}

/** 歌单的 ⋮ 菜单（列表和宫格共用） */
@Composable
private fun PlaylistMenuItems(
    playlist: PlaylistSummary,
    close: () -> Unit,
    onPlay: () -> Unit,
    onRename: () -> Unit,
    onToggleHidden: () -> Unit,
    onEq: () -> Unit,
    onDelete: () -> Unit,
) {
    AppMenuItem(
        text = { Text("播放") },
        onClick = { close(); onPlay() },
        enabled = playlist.trackCount > 0,
    )
    AppMenuItem(text = { Text("重命名") }, onClick = { close(); onRename() })
    AppMenuItem(text = { Text("均衡器") }, onClick = { close(); onEq() })
    AppMenuItem(
        text = { Text(if (playlist.hiddenInLibrary) "在歌曲库中显示" else "在歌曲库中隐藏") },
        onClick = { close(); onToggleHidden() },
    )
    AppMenuItem(text = { Text("删除") }, onClick = { close(); onDelete() })
}

/** 宫格模式的一个歌单：正方形封面 + 名称 + 首数；长按弹出菜单 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlaylistGridCell(
    playlist: PlaylistSummary,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    menuContent: @Composable (close: () -> Unit) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClickLabel = "更多", onLongClick = { menuOpen = true }),
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
        ) {
            AlbumArt(
                trackId = playlist.coverTrackId,
                size = maxWidth,
                cornerRadius = 10.dp,
                pixels = ArtworkLoader.MEDIUM_PX,
            )
            Box(Modifier.align(Alignment.BottomEnd)) {
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    menuContent { menuOpen = false }
                }
            }
        }
        Text(
            playlist.name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
        Text(
            "${playlist.trackCount} 首" + if (playlist.hiddenInLibrary) " · 已隐藏" else "",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 2.dp),
        )
    }
}

// ======================= 文件夹 =======================

@Composable
private fun FoldersTab(vm: MainViewModel, padding: PaddingValues, active: Boolean, onOpenFtp: () -> Unit) {
    val folders by vm.folders.collectAsStateWithLifecycle()
    var openPath by rememberSaveable { mutableStateOf<String?>(null) }
    val open = openPath?.let { p -> folders.firstOrNull { it.path == p } }

    if (open != null) {
        // 只在当前就是"文件夹"标签时拦截返回键（滑到相邻标签时这一页可能还在）
        BackHandler(enabled = active) { openPath = null }
        val tracks = remember(open, folders) { vm.folderTracks(open.path) }
        val source = QueueSource("文件夹 · ${open.name}")
        TrackList(
            tracks = tracks,
            vm = vm,
            contentPadding = padding,
            source = source,
            header = {
                item(key = "folder_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 16.dp, top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { openPath = null }) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回文件夹列表")
                        }
                        Column(Modifier.weight(1f)) {
                            Text(open.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                open.parentLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        // 点歌曲就能播放，这里不放"播放"按钮，只显示首数（靠右）
                        Text(
                            "共 ${tracks.size} 首",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            },
        )
        return
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = padding) {
        // 第一行：FTP 上的音乐（NAS、服务器）
        item(key = "ftp_entry") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenFtp)
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 和下面本地文件夹一样的 48dp 方形图标
                IconTile(R.drawable.ic_dns)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("FTP 音乐", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "群晖 NAS、宝塔服务器等 FTP / FTPS 上的歌",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (folders.isEmpty()) {
            item(key = "folders_empty") {
                Text(
                    "扫描到手机里的歌曲后，这里按文件夹列出。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                )
            }
        }
        items(folders, key = { it.path }) { folder ->
            FolderRow(
                folder = folder,
                onClick = { openPath = folder.path },
                onToggleExcluded = { vm.setFolderExcluded(folder, !folder.excluded) },
                onRescan = { vm.rescanFolder(folder) },
            )
        }
    }
}

@Composable
private fun FolderRow(
    folder: MusicFolder,
    onClick: () -> Unit,
    onToggleExcluded: () -> Unit,
    onRescan: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(R.drawable.ic_folder)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                folder.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (folder.excluded) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "${folder.trackCount} 首" + (if (folder.excluded) " · 已排除" else "") + " · ${folder.parentLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    painterResource(R.drawable.ic_more_vert),
                    contentDescription = "更多",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                // 排除的文件夹不在曲库里显示，不需要重新扫描
                if (!folder.excluded) {
                    AppMenuItem(
                        text = { Text("重新扫描") },
                        onClick = { menuOpen = false; onRescan() },
                    )
                }
                AppMenuItem(
                    text = {
                        Text(
                            when {
                                !folder.excluded -> "排除这个文件夹"
                                folder.excludedSelf -> "取消排除"
                                else -> "上级文件夹已排除"
                            },
                        )
                    },
                    onClick = { menuOpen = false; onToggleExcluded() },
                    enabled = !folder.excluded || folder.excludedSelf,
                )
            }
        }
    }
}

// ======================= 最近播放 =======================

@Composable
private fun RecentTab(vm: MainViewModel, padding: PaddingValues) {
    val tracks by vm.recentTracks.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }

    if (tracks.isEmpty()) {
        EmptyState(
            padding = padding,
            title = "还没有播放记录",
            message = "播放过的歌会按时间顺序出现在这里（最多保留 200 首）。",
        )
    } else {
        TrackList(
            tracks = tracks,
            vm = vm,
            contentPadding = padding,
            source = QueueSource.RECENT,
            header = {
                item(key = "recent_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "最近播放 ${tracks.size} 首",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { confirmClear = true }) { Text("清空") }
                    }
                }
            },
        )
    }

    if (confirmClear) {
        ConfirmDialog(
            title = "清空最近播放",
            message = "清空后无法恢复，歌曲文件不受影响。",
            confirmLabel = "清空",
            onConfirm = {
                vm.clearHistory()
                confirmClear = false
            },
            onDismiss = { confirmClear = false },
        )
    }
}

// ======================= 权限 =======================

@Composable
private fun PermissionPrompt(
    padding: PaddingValues,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    CenterMessage(padding) {
        Text("需要\"音乐和音频\"权限", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "简音只读取手机里的音乐文件用于播放，不会上传你的音乐文件。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRequest) { Text("授予权限") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onOpenSettings) { Text("去系统设置开启") }
    }
}
