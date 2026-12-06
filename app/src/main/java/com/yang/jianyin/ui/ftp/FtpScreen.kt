package com.yang.jianyin.ui.ftp

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.R
import com.yang.jianyin.data.QueueSource
import com.yang.jianyin.ftp.FtpEntry
import com.yang.jianyin.ftp.FtpFolder
import com.yang.jianyin.ftp.FtpSecurity
import com.yang.jianyin.ftp.FtpServer
import com.yang.jianyin.ftp.FtpServerStore
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.ConfirmDialog
import com.yang.jianyin.ui.components.TrackList
import com.yang.jianyin.ui.components.playAllHeader
import kotlinx.coroutines.launch
import android.net.Uri
import androidx.compose.material3.Checkbox
import com.yang.jianyin.data.Track
import com.yang.jianyin.ftp.CachedSong
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import com.yang.jianyin.ui.components.IconTile
import com.yang.jianyin.ui.components.AppMenuItem
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow

/**
 * FTP 音乐：服务器列表 → 选一台浏览文件夹 → 点歌播放。
 * 支持群晖 NAS、宝塔面板（Pure-FTPd）、路由器 U 盘共享、电脑上的 FileZilla Server 等标准 FTP / FTPS 服务。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FtpScreen(vm: MainViewModel, bottomBar: @Composable () -> Unit, onBack: () -> Unit) {
    val servers by vm.ftpServers.collectAsStateWithLifecycle()
    var serverId by rememberSaveable { mutableStateOf<Long?>(null) }
    // 当前所在目录的路径栈（返回键逐级返回）
    val pathStack = remember { mutableStateListOf<String>() }
    var editing by remember { mutableStateOf<FtpServer?>(null) }
    var deleting by remember { mutableStateOf<FtpServer?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var cacheBytes by remember { mutableStateOf(0L) }
    var showCache by remember { mutableStateOf(false) }
    // 菜单里的"刷新"：让当前文件夹重新从服务器读取
    var folderReload by remember { mutableIntStateOf(0) }
    val onlineOnly by vm.ftpOnlineOnly.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val server = serverId?.let { id -> servers.firstOrNull { it.id == id } }
    val path = pathStack.lastOrNull()

    fun goBack() {
        when {
            pathStack.size > 1 -> pathStack.removeAt(pathStack.lastIndex)
            serverId != null -> {
                serverId = null
                pathStack.clear()
            }
            else -> onBack()
        }
    }
    BackHandler(enabled = serverId != null) { goBack() }
    // 屏幕旋转等重建后路径栈是空的：回到服务器的起始目录
    LaunchedEffect(server?.id) {
        if (server != null && pathStack.isEmpty()) pathStack.add(FtpServerStore.normalizePath(server.rootPath))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = ::goBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回")
                    }
                },
                title = {
                    // 路径在下面的导航条里显示，这里只放名字（一行）
                    Text(server?.label ?: "FTP 音乐", maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                actions = {
                    if (server == null) {
                        IconButton(onClick = { editing = FtpServer(name = "", host = "") }) {
                            Icon(painterResource(R.drawable.ic_add), contentDescription = "添加服务器")
                        }
                    }
                    Box {
                        IconButton(onClick = {
                            menuOpen = true
                            scope.launch { cacheBytes = vm.ftpCacheBytes() }
                        }) {
                            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "更多")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            // 在文件夹里时：播放整个文件夹、刷新
                            if (server != null && path != null) {
                                AppMenuItem(
                                    text = { Text("播放整个文件夹（含子文件夹）") },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_play), contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        vm.playFtpFolder(server.id, path, vm.ftpSourceLabel(server, path))
                                    },
                                )
                                AppMenuItem(
                                    text = { Text("刷新") },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_refresh), contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        folderReload++
                                    },
                                )
                            }
                            AppMenuItem(
                                text = { Text("在线播放（不缓存）") },
                                leadingIcon = {
                                    Checkbox(checked = onlineOnly, onCheckedChange = null)
                                },
                                onClick = {
                                    menuOpen = false
                                    vm.setFtpOnlineOnly(!onlineOnly)
                                },
                            )
                            AppMenuItem(
                                text = { Text("查看缓存（%.0f MB）".format(cacheBytes / 1048576.0)) },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_download), contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    showCache = true
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = bottomBar,
    ) { padding ->
        if (server == null || path == null) {
            ServerList(
                servers = servers,
                padding = padding,
                onOpen = {
                    serverId = it.id
                    pathStack.clear()
                    pathStack.add(FtpServerStore.normalizePath(it.rootPath))
                },
                onEdit = { editing = it },
                onDelete = { deleting = it },
                onAdd = { editing = FtpServer(name = "", host = "") },
            )
        } else {
            FolderView(
                vm = vm,
                server = server,
                path = path,
                padding = padding,
                onOpenFolder = { pathStack.add(it.path) },
                onJump = { target ->
                    // 点导航条上的某一级：路径栈截到那一级（返回键照样逐级返回）
                    val root = FtpServerStore.normalizePath(server.rootPath)
                    pathStack.clear()
                    ancestors(root, target).forEach { pathStack.add(it) }
                },
                onServers = {
                    serverId = null
                    pathStack.clear()
                },
                onFolders = onBack,
                reloadKey = folderReload,
            )
        }
    }

    editing?.let { s ->
        ServerDialog(
            vm = vm,
            initial = s,
            onDismiss = { editing = null },
        )
    }
    if (showCache) {
        CacheDialog(vm) { showCache = false }
    }
    deleting?.let { s ->
        ConfirmDialog(
            title = "删除服务器",
            message = "删除「${s.label}」？歌单、我喜欢里来自这台服务器的歌会一起移除，服务器上的文件不受影响。",
            confirmLabel = "删除",
            onConfirm = {
                vm.deleteFtpServer(s.id)
                deleting = null
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun ServerList(
    servers: List<FtpServer>,
    padding: PaddingValues,
    onOpen: (FtpServer) -> Unit,
    onEdit: (FtpServer) -> Unit,
    onDelete: (FtpServer) -> Unit,
    onAdd: () -> Unit,
) {
    if (servers.isEmpty()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(32.dp))
            Icon(
                painterResource(R.drawable.ic_dns),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text("播放 NAS、服务器上的音乐", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text(
                "添加一台 FTP 服务器，就能像本地歌曲一样浏览、播放、收藏和加入歌单。\n" +
                    "群晖 NAS：控制面板 → 文件服务 → FTP，勾选\"启用 FTP 服务\"（建议同时启用 FTPS）\n" +
                    "宝塔面板：左侧\"FTP\"添加账号，在安全/防火墙里放行 21 端口和被动端口 39000–40000",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            Button(onClick = onAdd) { Text("添加服务器") }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        items(servers, key = { it.id }) { s ->
            var menu by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(s) }
                    .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(R.drawable.ic_dns)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            "${s.host}:${s.port}",
                            s.username.ifBlank { "匿名" },
                            if (s.security != FtpSecurity.NONE) "FTPS" else null,
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "更多", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        AppMenuItem(text = { Text("编辑") }, onClick = { menu = false; onEdit(s) })
                        AppMenuItem(text = { Text("删除") }, onClick = { menu = false; onDelete(s) })
                    }
                }
            }
        }
    }
}

/** 一个目录：子文件夹在上，歌曲在下（歌曲和本地歌曲一样有 ⋮ 菜单） */
@Composable
private fun FolderView(
    vm: MainViewModel,
    server: FtpServer,
    path: String,
    padding: PaddingValues,
    onOpenFolder: (FtpEntry) -> Unit,
    onJump: (String) -> Unit,
    onServers: () -> Unit,
    onFolders: () -> Unit,
    reloadKey: Int,
) {
    var folder by remember(server.id, path) { mutableStateOf<FtpFolder?>(null) }
    var error by remember(server.id, path) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val remote by vm.trackMap.collectAsStateWithLifecycle()

    LaunchedEffect(server.id, path, reload, reloadKey) {
        error = null
        // 先显示上次的内容（内存或数据库里的，重启 App 后也有），再从服务器刷新
        if (folder == null) folder = vm.cachedFtpFolder(server.id, path)
        vm.browseFtp(server.id, path)
            .onSuccess { folder = it }
            // 有上次的内容时只提示，不把列表换成错误页
            .onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) return@LaunchedEffect
                if (folder == null) error = e.message ?: "连接失败" else vm.toast("刷新失败：${e.message}")
            }
    }

    val innerPadding = PaddingValues(
        bottom = padding.calculateBottomPadding(),
    )
    Column(
        Modifier
            .fillMaxSize()
            .padding(top = padding.calculateTopPadding()),
    ) {
        Breadcrumb(
            server = server,
            path = path,
            onJump = onJump,
            onServers = onServers,
            onFolders = onFolders,
        )
        Box(Modifier.weight(1f)) {
            FolderContent(vm, server, path, folder, error, remote, innerPadding, onOpenFolder) { reload++ }
        }
    }
}

/** 路径导航条：文件夹 › FTP 音乐 › 服务器 › music › 2008，点哪一级跳到哪一级 */
@Composable
private fun Breadcrumb(
    server: FtpServer,
    path: String,
    onJump: (String) -> Unit,
    onServers: () -> Unit,
    onFolders: () -> Unit,
) {
    val root = FtpServerStore.normalizePath(server.rootPath)
    val levels = ancestors(root, path)
    val scroll = rememberScrollState()
    LaunchedEffect(path) { scroll.animateScrollTo(scroll.maxValue) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Crumb("文件夹", current = false, onClick = onFolders)
        CrumbArrow()
        Crumb("FTP 音乐", current = false, onClick = onServers)
        levels.forEachIndexed { i, p ->
            CrumbArrow()
            val label = if (i == 0) server.label else p.substringAfterLast('/')
            Crumb(label, current = i == levels.lastIndex) { onJump(p) }
        }
    }
}

@Composable
private fun Crumb(label: String, current: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = if (current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = !current, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
    )
}

@Composable
private fun CrumbArrow() {
    Text("›", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** 从起始目录到 [path] 的每一级（含两端）；[path] 不在起始目录下时从根目录算 */
private fun ancestors(root: String, path: String): List<String> {
    val target = FtpServerStore.normalizePath(path)
    val start = if (root == "/" || target == root || target.startsWith("$root/")) root else "/"
    val result = mutableListOf(start)
    val rest = if (start == "/") target.removePrefix("/") else target.removePrefix(start).removePrefix("/")
    var cur = start
    rest.split('/').filter { it.isNotEmpty() }.forEach { seg ->
        cur = if (cur == "/") "/$seg" else "$cur/$seg"
        result += cur
    }
    return result
}

/** 目录内容：出错页 / 加载中 / 文件夹和歌曲列表 */
@Composable
private fun FolderContent(
    vm: MainViewModel,
    server: FtpServer,
    path: String,
    folder: FtpFolder?,
    error: String?,
    remote: Map<Long, Track>,
    padding: PaddingValues,
    onOpenFolder: (FtpEntry) -> Unit,
    onReload: () -> Unit,
) {
    val current = folder
    when {
        error != null -> Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("打不开这个文件夹", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text(
                error.orEmpty() + "\n\n请检查：手机和服务器网络是否连通、地址端口和账号密码、被动端口是否放行；" +
                    "中文文件名乱码可在服务器设置里把编码改成 GBK。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onReload) { Text("重试") }
        }

        current == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }

        else -> {
            // 标签读到后歌名会更新：从 trackMap 取最新的
            val tracks = current.tracks.map { remote[it.id] ?: it }
            // 播放页顶部显示"服务器名 · 文件夹"
            val name = vm.ftpSourceLabel(server, path)
            val source = QueueSource(name)
            val grid by vm.gridMode(GRID_FTP).collectAsStateWithLifecycle()
            TrackList(
                tracks = tracks,
                vm = vm,
                contentPadding = padding,
                source = source,
                grid = grid,
                header = {
                    items(current.folders, key = { "dir:" + it.path }) { dir ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenFolder(dir) }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconTile(R.drawable.ic_folder)
                            Spacer(Modifier.width(12.dp))
                            Text(dir.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (tracks.isNotEmpty()) {
                        playAllHeader(tracks.size, grid = grid, onGridChange = { vm.setGridMode(GRID_FTP, it) }) {
                            vm.playAll(tracks, source)
                        }
                    } else if (current.folders.isEmpty()) {
                        item(key = "ftp_empty") {
                            Text(
                                "这个文件夹里没有歌曲（支持 mp3、flac、m4a、aac、ogg、opus、wav）",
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
    }
}

/** FTP 文件夹里歌曲的列表/宫格设置 */
private const val GRID_FTP = "ftp"

/** 添加 / 编辑服务器 */
@Composable
private fun ServerDialog(vm: MainViewModel, initial: FtpServer, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var host by remember { mutableStateOf(initial.host) }
    var port by remember { mutableStateOf(initial.port.toString()) }
    var username by remember { mutableStateOf(initial.username) }
    var password by remember { mutableStateOf(initial.password) }
    var security by remember { mutableStateOf(initial.security) }
    var trustAll by remember { mutableStateOf(initial.trustAll) }
    var encoding by remember { mutableStateOf(initial.encoding) }
    var rootPath by remember { mutableStateOf(initial.rootPath) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun build(): FtpServer? {
        // 允许直接粘贴 ftp://host:port/path
        var h = host.trim().removePrefix("ftp://").removePrefix("ftps://")
        var root = rootPath
        if ('/' in h) {
            root = "/" + h.substringAfter('/')
            h = h.substringBefore('/')
        }
        var p = port.trim().toIntOrNull()
        if (':' in h) {
            p = h.substringAfter(':').toIntOrNull() ?: p
            h = h.substringBefore(':')
        }
        if (h.isBlank()) return null
        return initial.copy(
            name = name.trim(),
            host = h,
            port = (p ?: if (security == FtpSecurity.IMPLICIT) 990 else 21).coerceIn(1, 65535),
            username = username.trim(),
            password = password,
            security = security,
            trustAll = trustAll,
            encoding = encoding,
            rootPath = FtpServerStore.normalizePath(root),
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "添加 FTP 服务器" else "编辑服务器") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(name, { name = it }, label = { Text("名称（选填，如\"家里的 NAS\"）") }, singleLine = true)
                OutlinedTextField(host, { host = it }, label = { Text("地址（IP 或域名）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("端口") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(username, { username = it }, label = { Text("用户名（留空为匿名）") }, singleLine = true)
                OutlinedTextField(password, { password = it }, label = { Text("密码") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                OutlinedTextField(rootPath, { rootPath = it }, label = { Text("起始目录（如 /music）") }, singleLine = true)

                Text("加密方式（FTPS）", style = MaterialTheme.typography.labelLarge)
                // 三段等宽按钮，文字短，不会换行
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val options = listOf(FtpSecurity.NONE to "不加密", FtpSecurity.EXPLICIT to "显式", FtpSecurity.IMPLICIT to "隐式")
                    options.forEachIndexed { i, (s, label) ->
                        SegmentedButton(
                            selected = security == s,
                            onClick = {
                                security = s
                                // 隐式 FTPS 默认 990 端口
                                if (s == FtpSecurity.IMPLICIT && port == "21") port = "990"
                                if (s != FtpSecurity.IMPLICIT && port == "990") port = "21"
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                            icon = {},
                        ) { Text(label, maxLines = 1) }
                    }
                }
                if (security != FtpSecurity.NONE) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("信任自签名证书（NAS、宝塔默认证书）", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(checked = trustAll, onCheckedChange = { trustAll = it })
                    }
                }
                Text("文件名编码", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val options = listOf("" to "自动", "UTF-8" to "UTF-8", "GBK" to "GBK")
                    options.forEachIndexed { i, (e, label) ->
                        SegmentedButton(
                            selected = encoding == e,
                            onClick = { encoding = e },
                            shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                            icon = {},
                        ) { Text(label, maxLines = 1) }
                    }
                }
                if (security == FtpSecurity.NONE) {
                    Text(
                        "不加密时账号密码以明文传输，建议只在家里的局域网使用；从外网连接请开启 FTPS。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                testResult?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(
                    enabled = !testing && host.isNotBlank(),
                    onClick = {
                        val s = build() ?: return@TextButton
                        testing = true
                        testResult = "正在连接…"
                        scope.launch {
                            testResult = vm.testFtpServer(s).fold({ it }, { "连接失败：${it.message}" })
                            testing = false
                        }
                    },
                ) { Text("测试") }
                TextButton(
                    enabled = host.isNotBlank(),
                    onClick = {
                        val s = build() ?: return@TextButton
                        scope.launch {
                            vm.saveFtpServer(s)
                            onDismiss()
                        }
                    },
                ) { Text("保存") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 缓存的 FTP 歌曲：逐首删除，或全部清除 */
@Composable
private fun CacheDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    var songs by remember { mutableStateOf<List<Pair<CachedSong, Track?>>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reload) { songs = vm.ftpCachedSongs() }
    val list = songs
    val total = list?.sumOf { it.first.bytes } ?: 0L

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("播放缓存") },
        text = {
            Column {
                Text(
                    if (list == null) "正在读取…" else "${list.size} 首 · ${mb(total)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                if (list != null && list.isEmpty()) {
                    Text("还没有缓存。播放 FTP 歌曲时会自动缓存播放过的部分。", style = MaterialTheme.typography.bodyMedium)
                }
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(list.orEmpty(), key = { it.first.key }) { (song, track) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    track?.title ?: Uri.decode(song.uri.substringAfterLast('/')),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    listOfNotNull(track?.artist, mb(song.bytes)).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = {
                                scope.launch { if (vm.removeFtpCache(song)) reload++ }
                            }) {
                                Icon(painterResource(R.drawable.ic_delete), contentDescription = "删除缓存", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        dismissButton = {
            TextButton(
                enabled = !list.isNullOrEmpty(),
                onClick = {
                    vm.clearFtpCache()
                    onDismiss()
                },
            ) { Text("全部清除") }
        },
    )
}

private fun mb(bytes: Long): String = "%.1f MB".format(bytes / 1048576.0)
