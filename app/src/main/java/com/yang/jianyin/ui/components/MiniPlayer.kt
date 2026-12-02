package com.yang.jianyin.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yang.jianyin.R
import com.yang.jianyin.data.Track
import com.yang.jianyin.playback.PlayerUiState
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.size
import com.yang.jianyin.playback.SpectrumProcessor
import com.yang.jianyin.ui.player.SpectrumBars

/** 底部迷你播放条：封面、歌名、播放暂停/下一首/播放队列、细进度条。点空白处打开播放页。 */
@Composable
fun MiniPlayer(
    state: PlayerUiState,
    positionMs: Long,
    onOpen: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
    /** 不为 null 时，播放中的播放键里显示 3 根频谱条 */
    spectrum: SpectrumProcessor? = null,
) {
    val progress = if (state.durationMs > 0) {
        (positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }

    // 悬浮圆角卡片样式：四周留边，底部一条细进度线
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Surface(
            onClick = onOpen,
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 4.dp,
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                Row(
                    modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlbumArt(trackId = state.currentTrackId, size = 44.dp, cornerRadius = 10.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = state.title ?: "未在播放",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = state.artist ?: Track.UNKNOWN_ARTIST,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FilledTonalIconButton(
                        onClick = onTogglePlay,
                        modifier = Modifier.semantics { contentDescription = if (state.isPlaying) "暂停" else "播放" },
                    ) {
                        if (state.isPlaying && spectrum != null) {
                            // 播放中：3 根随音乐跳动的频谱条（低、中、高），按钮大小不变
                            SpectrumBars(
                                spectrum = spectrum,
                                color = LocalContentColor.current,
                                barCount = 3,
                                gapRatio = 0.18f, // 比默认细约 0.7dp（2 像素）
                                modifier = Modifier.size(width = 16.dp, height = 16.dp),
                            )
                        } else {
                            Icon(
                                painter = painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                                contentDescription = null,
                            )
                        }
                    }
                    IconButton(onClick = onNext) {
                        Icon(painterResource(R.drawable.ic_skip_next), contentDescription = "下一首")
                    }
                    IconButton(onClick = onQueue) {
                        Icon(painterResource(R.drawable.ic_queue), contentDescription = "播放队列")
                    }
                }
                // 细进度线
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .height(2.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}
