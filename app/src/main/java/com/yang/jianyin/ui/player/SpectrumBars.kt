package com.yang.jianyin.ui.player

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.yang.jianyin.playback.SpectrumProcessor

/**
 * 播放键中央随音乐跳动的频谱条（低音在左，高音在右）。
 * 每帧读一次最新频谱：上升快、回落慢，看起来更像真实的电平表；
 * 系统关闭了动画时（无障碍"移除动画"）由调用方显示普通的暂停图标（见 animationsDisabled）。
 */
@Composable
fun SpectrumBars(spectrum: SpectrumProcessor, color: Color, modifier: Modifier = Modifier) {
    val bars = remember { mutableStateListOf(*Array(SpectrumProcessor.BANDS) { MIN_BAR }) }

    // 只在显示时让处理器计算，离开播放页就停
    DisposableEffect(spectrum) {
        spectrum.enabled = true
        onDispose { spectrum.enabled = false }
    }
    LaunchedEffect(spectrum) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
                last = now
                val target = spectrum.levels
                for (i in bars.indices) {
                    val goal = target.getOrElse(i) { 0f }.coerceAtLeast(MIN_BAR)
                    val current = bars[i]
                    // 上升：约 40ms 追上；回落：约 150ms，鼓点之间能落下去
                    val speed = if (goal > current) 25f else 7f
                    bars[i] = current + (goal - current) * (speed * dt).coerceAtMost(1f)
                }
            }
        }
    }

    Canvas(modifier) {
        val n = bars.size
        val gap = size.width * 0.12f
        val barWidth = (size.width - gap * (n - 1)) / n
        val radius = CornerRadius(barWidth / 2, barWidth / 2)
        for (i in 0 until n) {
            val h = (size.height * bars[i]).coerceAtLeast(barWidth)
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (barWidth + gap), (size.height - h) / 2),
                size = Size(barWidth, h),
                cornerRadius = radius,
            )
        }
    }
}

/** 最矮时的高度（占比），安静时也留一点，看得出是频谱 */
private const val MIN_BAR = 0.08f

/** 系统是否关闭了动画（开发者选项或无障碍里的"移除动画"） */
@Composable
fun animationsDisabled(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}
