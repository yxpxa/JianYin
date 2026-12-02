package com.yang.jianyin.ui.search

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.R
import com.yang.jianyin.library.SearchIndex
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.EmptyState
import com.yang.jianyin.data.QueueSource
import com.yang.jianyin.ui.components.TrackList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import com.yang.jianyin.lyrics.LyricsHit
import kotlinx.coroutines.withContext

/** 搜索：歌名、歌手、专辑（支持拼音全拼和首字母），以及歌词（繁简互通） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    vm: MainViewModel,
    snackbar: SnackbarHostState,
    bottomBar: @Composable () -> Unit,
    onBack: () -> Unit,
) {
    // 手机里的歌 + FTP 上浏览过的歌
    val tracks by vm.searchableTracks.collectAsStateWithLifecycle()
    val tags by vm.aiTags.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }

    // 搜索索引（含拼音）在后台线程建立，歌曲列表变化时重建
    val index by produceState<SearchIndex?>(initialValue = null, tracks, tags) {
        value = withContext(Dispatchers.Default) { SearchIndex(tracks, tags) }
    }
    val titleResults = remember(query, index) { index?.search(query) ?: emptyList() }

    // 歌词搜索：停止输入 300ms 后再查；索引在后台增量建立，建好一批就刷新一次
    val indexProgress by vm.lyricsIndexProgress.collectAsStateWithLifecycle()
    val indexVersion by vm.lyricsIndexVersion.collectAsStateWithLifecycle()
    val lyricHits by produceState(initialValue = emptyList<LyricsHit>(), query, indexVersion) {
        if (query.isBlank()) {
            value = emptyList()
            return@produceState
        }
        delay(300)
        value = runCatching { vm.searchLyrics(query) }.getOrDefault(emptyList())
    }

    // 歌名匹配的在前；只有歌词匹配的接在后面，并显示命中的那句
    val titleIds = remember(titleResults) { titleResults.mapTo(HashSet()) { it.id } }
    val lyricOnly = remember(lyricHits, titleIds) { lyricHits.filter { it.track.id !in titleIds } }
    val results = remember(titleResults, lyricOnly) { titleResults + lyricOnly.map { it.track } }
    val extraLines = remember(lyricHits) { lyricHits.associate { it.track.id to it.line } }
    val labels = remember(titleResults, lyricOnly) {
        buildMap {
            if (lyricOnly.isNotEmpty()) {
                titleResults.firstOrNull()?.let { put(it.id, "歌名、歌手、专辑") }
                put(lyricOnly.first().track.id, "歌词里包含")
            }
        }
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回")
                    }
                },
                title = {
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text("歌名、歌手、歌词，或拼音如 zjl") },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(painterResource(R.drawable.ic_close), contentDescription = "清除")
                                }
                            }
                        },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus),
                    )
                },
            )
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            query.isBlank() -> EmptyState(
                padding = padding,
                title = "搜索本地音乐",
                message = "可以输入歌名、歌手、专辑；也支持拼音全拼（zhoujielun）和首字母（zjl）。\n" +
                    "只记得一句歌词也行，繁体、简体都能搜到。",
            )

            results.isEmpty() -> EmptyState(
                padding = padding,
                title = "没有找到",
                message = indexProgress?.let { "歌词还在整理中（${it.done}/${it.total}），稍后再搜一次试试。" }
                    ?: "换个关键字试试。歌词搜索只查手机里已有的歌词（播放过、下载过的，或 .lrc 文件）。",
            )

            else -> TrackList(
                tracks = results,
                vm = vm,
                contentPadding = padding,
                source = QueueSource.SEARCH,
                extraLines = extraLines,
                labelsBefore = labels,
                header = {
                    item(key = "result_count") {
                        val progressText = indexProgress?.let { "，歌词整理中 ${it.done}/${it.total}" }.orEmpty()
                        Text(
                            "找到 ${results.size} 首" +
                                (if (lyricOnly.isNotEmpty()) "（${lyricOnly.size} 首按歌词）" else "") + progressText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                },
            )
        }
    }
}
