package com.yang.jianyin.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import com.yang.jianyin.ui.components.TrackEqDialog
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.R
import com.yang.jianyin.data.Track
import com.yang.jianyin.ui.MainViewModel
import kotlinx.coroutines.launch
import com.yang.jianyin.playback.SpectrumProcessor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/**
 * 播放队列：接下来要播的歌（按实际播放顺序，随机模式下是随机后的顺序）。
 * 点一首直接播放；× 从队列移除（不影响歌单和曲库）。
 * 歌曲菜单里的"下一首播放""添加到播放队列"可以往队列里加歌。
 * 顶部显示当前这首歌正在用的均衡器，点一下可以给这首歌单独指定。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(vm: MainViewModel, onDismiss: () -> Unit) {
    val queue by vm.queue.collectAsStateWithLifecycle()
    val trackMap by vm.trackMap.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val currentPos = queue.items.indexOfFirst { it.first == queue.currentIndex }
    val effects by vm.effectsState.collectAsStateWithLifecycle()
    val playerState by vm.playerState.collectAsStateWithLifecycle()
    val spectrumOn by vm.spectrumEnabled.collectAsStateWithLifecycle()
    val noAnimations = animationsDisabled()
    // 正在播放时，当前这首前面显示 3 根细频谱条
    val spectrum = if (playerState.isPlaying && spectrumOn && !noAnimations) vm.spectrum else null
    var eqFor by remember { mutableStateOf<Track?>(null) }

    // 打开时把当前这首放到第二行，前面一首也能看到
    LaunchedEffect(Unit) {
        if (currentPos > 0) listState.scrollToItem((currentPos - 1).coerceAtLeast(0))
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxHeight(0.85f)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("播放队列", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        buildString {
                            append("共 ${queue.items.size} 首")
                            if (currentPos >= 0) append("，还剩 ${queue.items.size - currentPos - 1} 首")
                            if (queue.shuffled) append(" · 随机顺序")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (currentPos >= 0) {
                    TextButton(onClick = { scope.launch { listState.animateScrollToItem((currentPos - 1).coerceAtLeast(0)) } }) {
                        Text("定位当前")
                    }
                }
            }
            // 当前这首歌正在用的均衡器（点一下给这首歌单独指定）
            val currentTrack = playerState.currentTrackId?.let { trackMap[it] }
            if (effects.available && effects.activeLabel.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = currentTrack != null) { eqFor = currentTrack }
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_equalizer),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        "均衡器　${effects.activeLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 6.dp),
                    )
                    Text("单曲指定 ›", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
                itemsIndexed(queue.items, key = { _, item -> item.first.toString() + "_" + item.second }) { pos, (index, id) ->
                    QueueRow(
                        number = pos + 1,
                        track = trackMap[id],
                        isCurrent = index == queue.currentIndex,
                        isPlayed = currentPos >= 0 && pos < currentPos,
                        spectrum = spectrum,
                        onClick = { vm.playQueueItem(index) },
                        onRemove = { vm.removeQueueItem(index) },
                    )
                }
            }
        }
    }
    eqFor?.let { t ->
        TrackEqDialog(trackId = t.id, trackTitle = t.title, vm = vm, onDismiss = { eqFor = null })
    }
}

@Composable
private fun QueueRow(
    number: Int,
    track: Track?,
    isCurrent: Boolean,
    isPlayed: Boolean,
    spectrum: SpectrumProcessor?,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isCurrent) Modifier.background(primary.copy(alpha = 0.10f)) else Modifier)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isCurrent) {
            Box(Modifier.width(32.dp), contentAlignment = Alignment.Center) {
                if (spectrum != null) {
                    SpectrumBars(
                        spectrum = spectrum,
                        color = primary,
                        barCount = 3,
                        gapRatio = 0.22f,
                        modifier = Modifier
                            .size(14.dp)
                            .semantics { contentDescription = "正在播放" },
                    )
                } else {
                    Icon(
                        painterResource(R.drawable.ic_play),
                        contentDescription = "正在播放",
                        tint = primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        } else {
            Text(
                "$number",
                style = MaterialTheme.typography.labelMedium,
                color = dim,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(32.dp),
            )
        }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(
                track?.title ?: "（已不在曲库）",
                style = MaterialTheme.typography.bodyLarge,
                color = when {
                    isCurrent -> primary
                    isPlayed -> dim
                    else -> MaterialTheme.colorScheme.onSurface
                },
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track?.subtitle.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = dim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onRemove) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = "从队列移除", tint = dim, modifier = Modifier.size(18.dp))
        }
    }
}
