package com.yang.jianyin.ui.player

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import com.yang.jianyin.ui.components.ArtworkLoader
import com.yang.jianyin.ui.components.EditTrackDialog
import com.yang.jianyin.ui.components.TrackDetailsDialog
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.R
import com.yang.jianyin.ai.PODCAST_NAME
import com.yang.jianyin.ai.PodcastStatus
import com.yang.jianyin.ai.AiService
import com.yang.jianyin.data.Track
import com.yang.jianyin.lyrics.Lyrics
import com.yang.jianyin.lyrics.LyricSync
import com.yang.jianyin.lyrics.LyricsResult
import com.yang.jianyin.lyrics.LyricsSource
import com.yang.jianyin.playback.PlayMode
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.AlbumArt
import com.yang.jianyin.ui.components.SleepTimerDialog
import com.yang.jianyin.ui.components.TagEditorDialog
import com.yang.jianyin.ui.components.rememberPlaybackPosition
import com.yang.jianyin.ui.components.sleepTimerLabel
import com.yang.jianyin.util.formatDuration
import com.yang.jianyin.ui.components.AppMenuItem
import kotlinx.coroutines.launch

/** 完整播放页：封面/歌词、歌名、可拖动进度条、播放控制、播放模式、收藏、睡眠定时 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NowPlayingScreen(
    vm: MainViewModel,
    onClose: () -> Unit,
    onOpenLyricsSettings: () -> Unit,
    /** 点顶部的歌单名：打开这个歌单 */
    onOpenPlaylist: (Long) -> Unit = {},
) {
    val state by vm.playerState.collectAsStateWithLifecycle()
    val spectrumOn by vm.spectrumEnabled.collectAsStateWithLifecycle()
    val noAnimations = animationsDisabled() || !spectrumOn
    val favorites by vm.favoriteIds.collectAsStateWithLifecycle()
    val sleepState by vm.sleepTimerState.collectAsStateWithLifecycle()
    val autoShowLyrics by vm.autoShowLyrics.collectAsStateWithLifecycle()
    val showOffsetControls by vm.showLyricOffsetControls.collectAsStateWithLifecycle()
    val karaoke by vm.karaokeLyrics.collectAsStateWithLifecycle()
    val karaokeSmart by vm.karaokeSmartAlign.collectAsStateWithLifecycle()
    val asrConfig by vm.asrConfig.collectAsStateWithLifecycle()
    val showTags by vm.showTags.collectAsStateWithLifecycle()
    val discCover by vm.discCover.collectAsStateWithLifecycle()
    var showAiLyrics by remember { mutableStateOf(false) }
    val aiConfig by vm.aiConfig.collectAsStateWithLifecycle()
    val queueSource by vm.queueSource.collectAsStateWithLifecycle()
    val podcastConfig by vm.podcastConfig.collectAsStateWithLifecycle()
    val podcastStatus by vm.podcastStatus.collectAsStateWithLifecycle()
    val podcastMuted by vm.podcastMuted.collectAsStateWithLifecycle()
    val trackMap by vm.trackMap.collectAsStateWithLifecycle()
    var showSleepDialog by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    // ⋮ 菜单 → AI 介绍：第三页收到后如果还没有介绍就生成，然后清掉
    var introRequested by remember { mutableStateOf(false) }
    // 当前歌已有 AI 介绍时，菜单项改为"重新生成 AI 介绍"
    var introExists by remember(state.currentTrackId) { mutableStateOf(false) }
    val introVersion by vm.aiIntroVersion.collectAsStateWithLifecycle()
    LaunchedEffect(state.currentTrackId, introVersion) {
        introExists = state.currentTrackId?.let { runCatching { vm.cachedAiIntro(it) }.getOrNull() } != null
    }
    var showTagEditor by remember { mutableStateOf(false) }
    val allTags by vm.aiTags.collectAsStateWithLifecycle()
    val taggingIds by vm.aiTaggingIds.collectAsStateWithLifecycle()

    // ---- 歌词：切歌时加载；偏移量每首歌单独保存 ----
    val trackId = state.currentTrackId
    // 歌词：本地优先，找不到再在线搜索（找到后自动保存到本地）。null = 正在加载
    var lyricsReload by remember { mutableIntStateOf(0) }
    val lyricsResult by produceState<LyricsResult?>(initialValue = null, trackId, lyricsReload) {
        value = null // 先清掉上一首的歌词，避免短暂显示错的
        value = if (trackId == null) LyricsResult.NOT_FOUND else vm.loadLyrics(trackId)
    }
    val lyrics: Lyrics? = lyricsResult?.lyrics

    // 中间区域分页：第一页封面、第二页歌词、第三页 AI 介绍（开启 AI 时才有），左右滑动切换
    val pageCount = if (aiConfig.enabled) 3 else 2
    val pager = rememberPagerState(pageCount = { pageCount })
    val scope = rememberCoroutineScope()
    val showLyrics = pager.currentPage == PAGE_LYRICS
    // 切歌、歌词加载完成时：找到歌词就自动翻到歌词页，否则回到封面（正在看 AI 介绍时不动）
    val lyricsLoaded = lyricsResult != null
    LaunchedEffect(trackId, lyricsLoaded) {
        if (!lyricsLoaded || pager.currentPage == PAGE_INTRO) return@LaunchedEffect
        val target = if (autoShowLyrics && lyrics != null) PAGE_LYRICS else PAGE_COVER
        if (pager.currentPage != target) pager.animateScrollToPage(target)
    }

    // 卡拉OK 智能对齐：看歌词时在后台分析这首歌的人声节奏（每首歌只分析一次，结果缓存）
    var vocalOnsets by remember(trackId) { mutableStateOf<com.yang.jianyin.lyrics.VocalOnsets?>(null) }
    var karaokeAnalyzing by remember(trackId) { mutableStateOf(false) }
    val needsVocal = karaoke && karaokeSmart && lyrics != null && lyrics.lines.any { it.words == null && it.text.isNotBlank() }
    LaunchedEffect(trackId, needsVocal, showLyrics) {
        if (!needsVocal || !showLyrics || vocalOnsets != null) return@LaunchedEffect
        val t = trackId?.let { trackMap[it] } ?: return@LaunchedEffect
        karaokeAnalyzing = true
        try {
            vocalOnsets = vm.vocalOnsets(t)
        } finally {
            karaokeAnalyzing = false
        }
    }

    val positionMs = rememberPlaybackPosition(
        state = state,
        readPosition = vm::currentPositionMs,
        intervalMs = if (showLyrics) 200L else 500L,
    )
    // 歌词对齐（平移 + 速度），每首歌单独保存；lyricsReload 变化（换了歌词）时重新读取
    var sync by remember(trackId, lyricsReload) { mutableStateOf(if (trackId == null) LyricSync() else vm.lyricSync(trackId)) }
    // 长按某句歌词：这句的歌词时间、手指按下时的播放位置
    var aligning by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var showLyricsSearch by remember { mutableStateOf(false) }

    // ---- 进度条：拖动时显示手指位置，松手后才真正跳转 ----
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val duration = state.durationMs
    val playedFraction = if (duration > 0) (positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val sliderValue = if (dragging) dragFraction else playedFraction
    val shownPosition = if (dragging) (dragFraction * duration).toLong() else positionMs

    val isFavorite = trackId != null && trackId in favorites
    val sleepLabel = sleepTimerLabel(sleepState)
    var menuOpen by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    var showCover by remember { mutableStateOf(false) }
    var showEditInfo by remember { mutableStateOf(false) }
    // 修改歌词：打开时记下歌曲和歌词。保存后会重新加载歌词（中间有一瞬间为 null）、编辑途中也可能切到下一首，
    // 都不能让弹窗关掉或换成别的歌
    var lyricsEditor by remember { mutableStateOf<LyricsEditorTarget?>(null) }
    val currentResult = lyricsResult
    // 本地 .lrc 优先级最高，换了也不生效，这时不提供"换歌词"
    val canChangeLyrics = currentResult?.source.let { it != LyricsSource.LOCAL_FILE && it != LyricsSource.LYRICS_FOLDER }

    // ---- 背景：取封面主色调，从上往下渐变到背景色 ----
    val context = LocalContext.current
    val artVersion by ArtworkLoader.version.collectAsState()
    val accent by produceState<Color?>(initialValue = null, trackId, artVersion) {
        value = trackId?.let { id -> ArtworkLoader.accentColor(context, id)?.let { Color(it) } }
    }
    val surface = MaterialTheme.colorScheme.surface
    val topColor by animateColorAsState(
        targetValue = accent?.let { lerp(surface, it, 0.45f) } ?: lerp(surface, MaterialTheme.colorScheme.primary, 0.12f),
        animationSpec = tween(600),
        label = "nowPlayingBackground",
    )

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0f to topColor, 0.75f to surface))
                .systemBarsPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // ---- 顶栏：收起 | （定时剩余） | 换歌词 | 歌词/封面 | 更多 ----
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose, modifier = Modifier.offset(x = (-12).dp)) {
                    Icon(
                        painterResource(R.drawable.ic_expand_more),
                        contentDescription = "收起",
                        modifier = Modifier.size(30.dp),
                    )
                }
                // 当前播放的列表（歌单名等）；来自歌单时点一下打开歌单
                val source = queueSource
                Box(Modifier.weight(1f)) {
                    if (source != null) {
                        Text(
                            text = if (source.isPlaylist) "歌单 · ${source.label}" else source.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .then(
                                    if (source.isPlaylist) {
                                        Modifier.clickable { onOpenPlaylist(source.playlistId) }
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                    }
                }
                // AI 播客：准备中 / 正在播（点一下跳过）
                val podcastLabel = when (val ps = podcastStatus) {
                    is PodcastStatus.Preparing -> if (ps.trackId == trackId) "准备中…" else null
                    is PodcastStatus.Playing -> if (ps.trackId == trackId) "跳过" else null
                    PodcastStatus.Idle -> null
                }
                if (podcastLabel != null) {
                    Surface(
                        onClick = vm::podcastSkip,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                        modifier = Modifier.padding(end = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_podcast),
                                contentDescription = PODCAST_NAME,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(podcastLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                if (sleepLabel != null) {
                    Surface(
                        onClick = { showSleepDialog = true },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_timer),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(sleepLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                // 右上角三个按钮：同样大小、同样往右挪 12dp，间距均匀且更紧凑
                IconButton(
                    onClick = { showLyricsSearch = true },
                    enabled = trackId != null && canChangeLyrics,
                    modifier = Modifier.offset(x = 12.dp).size(TOP_BUTTON),
                ) {
                    Icon(painterResource(R.drawable.ic_find_replace), contentDescription = "换歌词")
                }
                IconButton(
                    onClick = { scope.launch { pager.animateScrollToPage(if (showLyrics) PAGE_COVER else PAGE_LYRICS) } },
                    modifier = Modifier.offset(x = 12.dp).size(TOP_BUTTON),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_lyrics),
                        contentDescription = if (showLyrics) "显示封面" else "显示歌词",
                        tint = if (showLyrics) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.offset(x = 12.dp).size(TOP_BUTTON)) {
                        Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "更多")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (currentResult != null && currentResult.found) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        currentResult.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                onClick = {},
                                enabled = false,
                            )
                            HorizontalDivider()
                        }
                        if (aiConfig.enabled) {
                            AppMenuItem(
                                text = { Text(if (introExists && aiConfig.ready) "重新生成 AI 介绍" else "AI 介绍") },
                                leadingIcon = {
                                    Icon(
                                        painterResource(if (introExists && aiConfig.ready) R.drawable.ic_refresh else R.drawable.ic_ai),
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    introRequested = true
                                    scope.launch { pager.animateScrollToPage(PAGE_INTRO) }
                                },
                                enabled = trackId != null,
                            )
                            if (introExists && trackId != null) {
                                AppMenuItem(
                                    text = { Text("删除 AI 介绍") },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        vm.deleteAiIntro(trackId)
                                    },
                                )
                            }
                        }
                        if (aiConfig.enabled) {
                            AppMenuItem(
                                text = { Text("$PODCAST_NAME：讲讲这首歌") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_podcast), contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    vm.podcastPlayNow()
                                },
                                enabled = trackId != null && podcastConfig.ready,
                            )
                            // 单独关闭这首歌的 AI 播客（优先级最高）
                            val current = trackId?.let { trackMap[it] }
                            if (podcastConfig.enabled && current != null) {
                                val muted = current.id in podcastMuted
                                AppMenuItem(
                                    text = { Text(if (muted) "这首歌恢复 $PODCAST_NAME" else "这首歌不播 $PODCAST_NAME") },
                                    leadingIcon = {
                                        Icon(
                                            painterResource(if (muted) R.drawable.ic_podcast else R.drawable.ic_podcast_off),
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuOpen = false
                                        vm.setPodcastMuted(current, !muted)
                                    },
                                )
                            }
                        }
                        AppMenuItem(
                            text = { Text("更换封面") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_image), contentDescription = null) },
                            onClick = { menuOpen = false; showCover = true },
                            enabled = trackId != null,
                        )
                        AppMenuItem(
                            text = { Text("编辑歌曲信息") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
                            onClick = { menuOpen = false; showEditInfo = true },
                            enabled = trackId != null,
                        )
                        AppMenuItem(
                            text = { Text("编辑标签") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
                            onClick = { menuOpen = false; showTagEditor = true },
                            enabled = trackId != null,
                        )
                        if (lyrics != null) {
                            AppMenuItem(
                                text = { Text("修改歌词") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_lyrics), contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    val t = trackId?.let { trackMap[it] }
                                    if (t != null) {
                                        lyricsEditor = LyricsEditorTarget(
                                            track = t,
                                            lyrics = lyrics,
                                            raw = lyricsResult?.raw,
                                            isEdited = lyricsResult?.isEdited == true,
                                            startIndex = lyrics.indexAt(sync.lyricTimeAt(positionMs)).coerceAtLeast(0),
                                        )
                                    }
                                },
                            )
                        }
                        if (asrConfig.enabled && trackId != null && trackId > 0) {
                            AppMenuItem(
                                text = { Text("AI 识别歌词") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_ai), contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    if (asrConfig.ready) showAiLyrics = true else vm.toast("请先在 设置 → AI 识别歌词 中填写阿里云百炼 API Key")
                                },
                            )
                        }
                        AppMenuItem(
                            text = { Text("卡拉OK 效果") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_mic), contentDescription = null) },
                            trailingIcon = {
                                if (karaoke) Icon(painterResource(R.drawable.ic_check), contentDescription = "已打开", tint = MaterialTheme.colorScheme.primary)
                            },
                            onClick = {
                                menuOpen = false
                                vm.setKaraokeLyrics(!karaoke)
                                if (!karaoke) scope.launch { pager.animateScrollToPage(PAGE_LYRICS) }
                            },
                        )
                        if (!sync.isDefault) {
                            AppMenuItem(
                                text = { Text("恢复歌词对齐") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_refresh), contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    if (trackId != null) vm.resetLyricSync(trackId)
                                    sync = LyricSync()
                                },
                            )
                        }
                        if (currentResult?.isOnline == true) {
                            AppMenuItem(
                                text = { Text("删除网络歌词") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    if (trackId != null) vm.deleteDownloadedLyrics(trackId) { lyricsReload++ }
                                },
                            )
                        }
                        AppMenuItem(
                            text = { Text("歌曲详情") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_info), contentDescription = null) },
                            onClick = { menuOpen = false; showDetails = true },
                            enabled = trackId != null,
                        )
                    }
                }
            }

            // ---- 中间：封面 | 歌词 | AI 介绍，左右滑动切换 ----
            HorizontalPager(
                state = pager,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                beyondViewportPageCount = 1,
            ) { page ->
                when (page) {
                    PAGE_COVER -> {
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                // 点封面切换到歌词；长按封面更换封面
                                .combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onLongClick = { if (trackId != null) showCover = true },
                                    onClick = { scope.launch { pager.animateScrollToPage(PAGE_LYRICS) } },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            val artSize = minOf(maxWidth, maxHeight - 24.dp).coerceAtLeast(0.dp)
                            if (discCover) {
                                // CD 唱片：播放时转动，暂停停在当前角度
                                // 点唱臂播放/暂停，点唱片别处切到歌词
                                DiscCover(
                                    trackId = trackId,
                                    size = artSize,
                                    playing = state.isPlaying,
                                    animate = !animationsDisabled(),
                                    onArmTap = vm::togglePlay,
                                )
                                return@BoxWithConstraints
                            }
                            // 播放时封面正常大小，暂停时稍微缩小（常见播放器的效果）
                            val artScale by animateFloatAsState(
                                targetValue = if (state.isPlaying) 1f else 0.88f,
                                animationSpec = tween(400),
                                label = "artScale",
                            )
                            Box(
                                modifier = Modifier
                                    .graphicsLayer {
                                        scaleX = artScale
                                        scaleY = artScale
                                    }
                                    .shadow(elevation = 20.dp, shape = RoundedCornerShape(20.dp)),
                            ) {
                                AlbumArt(
                                    trackId = trackId,
                                    size = artSize,
                                    large = true,
                                    cornerRadius = 20.dp,
                                )
                            }
                        }
                    }

                    PAGE_LYRICS -> {
                        LyricsView(
                            lyrics = lyrics,
                            loading = lyricsResult == null,
                            onChangeLyrics = { showLyricsSearch = true },
                            positionMs = positionMs,
                            readPosition = vm::currentPositionMs,
                            sync = sync,
                            showOffsetControls = showOffsetControls,
                            onSyncChange = { newSync ->
                                sync = newSync
                                if (trackId != null) vm.setLyricSync(trackId, newSync)
                            },
                            onSeekToLine = { lineTime -> vm.seekTo(sync.positionOf(lineTime)) },
                            onLineLongPress = { lineTime, pressedAt -> aligning = lineTime to pressedAt },
                            onOpenLyricsSettings = onOpenLyricsSettings,
                            modifier = Modifier.fillMaxSize(),
                            karaoke = karaoke,
                            onToggleKaraoke = { vm.setKaraokeLyrics(!karaoke) },
                            isPlaying = state.isPlaying,
                            vocalOnsets = if (karaokeSmart) vocalOnsets else null,
                            karaokeAnalyzing = karaokeAnalyzing,
                            onAiRecognize = if (asrConfig.ready && trackId != null && trackId > 0) ({ showAiLyrics = true }) else null,
                        )
                    }

                    else -> AiIntroPage(
                        track = trackId?.let { trackMap[it] },
                        vm = vm,
                        aiReady = aiConfig.ready,
                        generateRequested = introRequested,
                        onGenerateHandled = { introRequested = false },
                        onIntroAvailable = { introExists = it },
                        onOpenAiSettings = onOpenLyricsSettings,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            // 页面指示点
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                repeat(pageCount) { i ->
                    val selected = pager.currentPage == i
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .size(if (selected) 7.dp else 5.dp)
                            .clip(CircleShape)
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                            ),
                    )
                }
            }

            // ---- 歌名 / 歌手 + 喜欢 ----
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = state.title ?: "未在播放",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(), // 歌名太长时滚动显示
                    )
                    Spacer(Modifier.height(2.dp))
                    // 未知歌手：点一下补充信息（有了歌手，歌词和封面更容易找到）
                    val unknownArtist = state.artist == null || state.artist == Track.UNKNOWN_ARTIST
                    Text(
                        text = if (unknownArtist && trackId != null) {
                            Track.UNKNOWN_ARTIST + " · 点此补充"
                        } else {
                            listOfNotNull(state.artist ?: Track.UNKNOWN_ARTIST, state.album).joinToString(" · ")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (unknownArtist && trackId != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (unknownArtist && trackId != null) {
                            Modifier.clickable { showEditInfo = true }
                        } else {
                            Modifier
                        },
                    )
                }
                // 喜欢
                IconButton(
                    onClick = { if (trackId != null) vm.toggleFavorite(trackId) },
                    enabled = trackId != null,
                    modifier = Modifier.offset(x = 12.dp),
                ) {
                    Icon(
                        painter = painterResource(if (isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border),
                        contentDescription = if (isFavorite) "取消喜欢" else "喜欢",
                        tint = if (isFavorite) Color(0xFFE5484D) else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(26.dp),
                    )
                }
                // 播放队列（最右边，和喜欢按钮对调过）
                IconButton(
                    onClick = { showQueue = true },
                    enabled = state.hasMedia,
                    modifier = Modifier.offset(x = 12.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_queue),
                        contentDescription = "播放队列",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // ---- 标签（点一下可修改；设置 → 外观 可关闭） ----
            if (trackId != null && showTags) {
                Spacer(Modifier.height(6.dp))
                TagLine(
                    tags = allTags[trackId].orEmpty(),
                    tagging = trackId in taggingIds,
                    onClick = { showTagEditor = true },
                )
            }
            // 封面模式下，在歌名下面显示当前一句歌词
            val currentLyrics = lyrics
            if (pager.currentPage == PAGE_COVER && currentLyrics != null) {
                val line = currentLyrics.lines.getOrNull(currentLyrics.indexAt(sync.lyricTimeAt(positionMs)))?.text.orEmpty()
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                )
            }

            // ---- 进度条 ----
            Spacer(Modifier.height(14.dp))
            SeekBar(
                fraction = sliderValue,
                enabled = duration > 0,
                onDrag = {
                    dragging = true
                    dragFraction = it
                },
                onDragEnd = {
                    vm.seekTo((dragFraction * duration).toLong())
                    dragging = false
                },
            )
            Row(Modifier.fillMaxWidth()) {
                Text(
                    text = formatDuration(shownPosition),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = formatDuration(duration),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ---- 控制按钮：模式 | 上一首 | 播放 | 下一首 | 定时 ----
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayModeButton(mode = state.playMode, onChange = { mode ->
                    vm.setPlayMode(mode)
                    vm.toast(mode.label)
                })
                IconButton(onClick = vm::previous, modifier = Modifier.size(60.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_skip_previous),
                        contentDescription = "上一首",
                        modifier = Modifier.size(40.dp),
                    )
                }
                // 深色主题用深色底 + 主题色图案，避免一个亮白的大圆刺眼；浅色主题保持实心主题色
                val scheme = MaterialTheme.colorScheme
                val darkScheme = scheme.background.luminance() < 0.5f
                val playColors = if (darkScheme) {
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = scheme.primaryContainer,
                        contentColor = scheme.primary,
                    )
                } else {
                    IconButtonDefaults.filledIconButtonColors()
                }
                FilledIconButton(
                    onClick = vm::togglePlay,
                    modifier = Modifier
                        .size(66.dp)
                        .semantics { contentDescription = if (state.isPlaying) "暂停" else "播放" },
                    shape = CircleShape,
                    colors = playColors,
                ) {
                    if (state.isPlaying && !noAnimations) {
                        // 播放中：中央是随音乐跳动的频谱条，点一下暂停
                        SpectrumBars(
                            spectrum = vm.spectrum,
                            color = LocalContentColor.current,
                            modifier = Modifier.size(width = 32.dp, height = 30.dp),
                        )
                    } else {
                        Icon(
                            painter = painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                            contentDescription = null,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }
                IconButton(onClick = vm::next, modifier = Modifier.size(60.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_skip_next),
                        contentDescription = "下一首",
                        modifier = Modifier.size(40.dp),
                    )
                }
                IconButton(onClick = { showSleepDialog = true }) {
                    Icon(
                        painterResource(R.drawable.ic_timer),
                        contentDescription = "睡眠定时",
                        tint = if (sleepState.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(28.dp))
        }
    }

    if (showAiLyrics) {
        val t = trackId?.let { trackMap[it] }
        if (t != null) {
            AiLyricsDialog(
                track = t,
                lyrics = lyrics,
                sync = sync,
                positionMs = positionMs,
                vm = vm,
                onLyricsChanged = { lyricsReload++ },
                onDismiss = { showAiLyrics = false },
            )
        }
    }

    lyricsEditor?.let { target ->
        LyricsEditorDialog(
            track = target.track,
            lyrics = target.lyrics,
            raw = target.raw,
            isEdited = target.isEdited,
            startIndex = target.startIndex,
            vm = vm,
            onDismiss = { lyricsEditor = null },
            onSaved = { lyricsReload++ },
        )
    }
    if (showEditInfo) {
        trackId?.let { trackMap[it] }?.let { t ->
            EditTrackDialog(
                track = t,
                vm = vm,
                onDismiss = { showEditInfo = false },
                onSaved = { lyricsReload++ }, // 按新信息重新找歌词
            )
        }
    }
    if (showCover) {
        trackId?.let { trackMap[it] }?.let { t ->
            CoverDialog(track = t, vm = vm, onDismiss = { showCover = false })
        }
    }
    if (showDetails) {
        trackId?.let { trackMap[it] }?.let { t ->
            TrackDetailsDialog(
                track = t,
                vm = vm,
                onDismiss = { showDetails = false },
                onEdited = { lyricsReload++ },
            )
        }
    }

    val introTrack = trackId?.let { trackMap[it] }
    val align = aligning
    if (align != null && trackId != null) {
        val (lineTime, pressedAt) = align
        LyricAlignDialog(
            lineText = lyrics?.lines?.firstOrNull { it.timeMs == lineTime }?.text.orEmpty(),
            lineTimeMs = lineTime,
            pressPositionMs = pressedAt,
            anchor = vm.lyricAnchor(trackId),
            sync = sync,
            onAlignOne = {
                sync = vm.alignLyricLine(trackId, lineTime, pressedAt)
                aligning = null
            },
            onAlignTwo = {
                val result = vm.alignLyricTwoPoints(trackId, lineTime, pressedAt)
                if (result != null) {
                    sync = result
                    vm.toast("已按两点校正速度和位置")
                } else {
                    vm.toast("两句之间算出的速度不合理，可能点错了句子，请重新对齐")
                }
                aligning = null
            },
            onReset = {
                vm.resetLyricSync(trackId)
                sync = LyricSync()
                aligning = null
            },
            onDismiss = { aligning = null },
        )
    }
    if (showLyricsSearch && introTrack != null) {
        LyricsSearchDialog(
            track = introTrack,
            vm = vm,
            onPicked = {
                showLyricsSearch = false
                lyricsReload++
            },
            onDismiss = { showLyricsSearch = false },
        )
    }
    if (showTagEditor && introTrack != null) {
        TagEditorDialog(
            track = introTrack,
            initialTags = allTags[introTrack.id].orEmpty(),
            aiReady = aiConfig.ready,
            vm = vm,
            onDismiss = { showTagEditor = false },
        )
    }

    if (showQueue) {
        QueueSheet(vm = vm, onDismiss = { showQueue = false })
    }
    if (showSleepDialog) {
        SleepTimerDialog(
            state = sleepState,
            customMinutes = vm.sleepCustomMinutes,
            onStart = vm::startSleepTimer,
            onStartCustom = vm::startCustomSleepTimer,
            onStopAfterCurrent = vm::stopAfterCurrentSong,
            onCancel = vm::cancelSleepTimer,
            onDismiss = { showSleepDialog = false },
        )
    }
}

/** 播放模式按钮：点一下切换到下一种模式（列表循环 → 单曲循环 → 随机播放） */
@Composable
private fun PlayModeButton(mode: PlayMode, onChange: (PlayMode) -> Unit) {
    val icon = when (mode) {
        PlayMode.LIST_LOOP -> R.drawable.ic_repeat
        PlayMode.SINGLE_LOOP -> R.drawable.ic_repeat_one
        PlayMode.SHUFFLE -> R.drawable.ic_shuffle
    }
    IconButton(onClick = { onChange(mode.next()) }) {
        Icon(painterResource(icon), contentDescription = mode.label, tint = MaterialTheme.colorScheme.primary)
    }
}

/**
 * 细进度条（常见播放器样式）：平时 4dp 细线 + 小圆点，按住拖动时变粗、圆点变大。
 * 点击某处直接跳过去。
 */
@Composable
private fun SeekBar(
    fraction: Float,
    enabled: Boolean,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    var active by remember { mutableStateOf(false) }
    val trackHeight by animateDpAsState(if (active) 6.dp else 4.dp, label = "seekTrack")
    val thumbRadius by animateDpAsState(if (active) 8.dp else 5.dp, label = "seekThumb")
    val played = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)
    val latestDrag by rememberUpdatedState(onDrag)
    val latestEnd by rememberUpdatedState(onDragEnd)

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                fun fractionAt(x: Float) = (x / size.width).coerceIn(0f, 1f)
                // 按下就跳到手指位置，按住拖动实时更新，松手后才真正跳转
                awaitEachGesture {
                    val down = awaitFirstDown()
                    active = true
                    latestDrag(fractionAt(down.position.x))
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        latestDrag(fractionAt(change.position.x))
                        change.consume()
                    }
                    active = false
                    latestEnd()
                }
            },
    ) {
        val y = size.height / 2
        val h = trackHeight.toPx()
        val x = size.width * fraction.coerceIn(0f, 1f)
        drawLine(rest, Offset(0f, y), Offset(size.width, y), strokeWidth = h, cap = StrokeCap.Round)
        if (x > 0f) drawLine(played, Offset(0f, y), Offset(x, y), strokeWidth = h, cap = StrokeCap.Round)
        drawCircle(played, radius = thumbRadius.toPx(), center = Offset(x, y))
    }
}

/** 播放页歌名下面的一行标签；没有标签时显示"添加标签"，点击打开编辑弹窗 */
@Composable
private fun TagLine(tags: List<String>, tagging: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .offset(x = (-6).dp),
        horizontalArrangement = Arrangement.Start,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val shown = tags.filter { it != AiService.UNKNOWN_TAG }.take(5)
            when {
                tagging && shown.isEmpty() -> Text(
                    "AI 打标签中…",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                shown.isEmpty() -> Text(
                    "+ 添加标签",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )

                else -> shown.forEachIndexed { i, tag ->
                    if (i > 0) Spacer(Modifier.width(4.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            if (shown.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    painterResource(R.drawable.ic_edit),
                    contentDescription = "修改标签",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/** 播放页右上角按钮的大小（比默认 48dp 小一点，三个按钮更靠近） */
private val TOP_BUTTON = 42.dp

private const val PAGE_COVER = 0
private const val PAGE_LYRICS = 1
private const val PAGE_INTRO = 2

/** 打开"修改歌词"时的快照 */
private class LyricsEditorTarget(
    val track: Track,
    val lyrics: Lyrics,
    val raw: String?,
    val isEdited: Boolean,
    val startIndex: Int,
)
