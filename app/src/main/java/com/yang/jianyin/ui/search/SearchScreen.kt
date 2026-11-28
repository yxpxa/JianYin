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
import kotlinx.coroutines.withContext

/** 搜索：歌名、歌手、专辑，支持拼音全拼和首字母 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    vm: MainViewModel,
    snackbar: SnackbarHostState,
    bottomBar: @Composable () -> Unit,
    onBack: () -> Unit,
) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val tags by vm.aiTags.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }

    // 搜索索引（含拼音）在后台线程建立，歌曲列表变化时重建
    val index by produceState<SearchIndex?>(initialValue = null, tracks, tags) {
        value = withContext(Dispatchers.Default) { SearchIndex(tracks, tags) }
    }
    val results = remember(query, index) { index?.search(query) ?: emptyList() }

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
                        placeholder = { Text("歌名、歌手、标签，或拼音如 zjl") },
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
                message = "可以输入歌名、歌手、专辑；也支持拼音全拼（zhoujielun）和首字母（zjl）。",
            )

            results.isEmpty() -> EmptyState(
                padding = padding,
                title = "没有找到",
                message = "换个关键字试试。",
            )

            else -> TrackList(
                tracks = results,
                vm = vm,
                contentPadding = padding,
                source = QueueSource.SEARCH,
                header = {
                    item(key = "result_count") {
                        Text(
                            "找到 ${results.size} 首",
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
