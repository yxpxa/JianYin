package com.yang.jianyin.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import com.yang.jianyin.ui.components.AlbumArt
import com.yang.jianyin.ui.components.ArtworkLoader

/** 转一圈的秒数（放慢一些，看着舒服） */
private const val SECONDS_PER_TURN = 24f

// 下面的位置都按整个区域的边长 S 的比例（0–1）
private const val DISC_CX = 0.45f
private const val DISC_CY = 0.55f
private const val DISC_R = 0.40f
private const val PIVOT_X = 0.86f
private const val PIVOT_Y = 0.11f
private const val ARM_LEN = 0.60f

/** 唱臂角度：播放时放到唱片上，暂停时移开（顺时针为正） */
private const val ARM_PLAY_DEG = 10f
private const val ARM_REST_DEG = -8f

/**
 * 唱机样式的封面：黑胶唱片（细纹、反光、中间圆形专辑封面）+ 右上角的唱臂。
 * 播放时唱臂落到唱片上、唱片匀速转动；暂停时唱臂慢慢移开、唱片停在当前角度，继续播放从这个角度接着转。
 * 点唱臂可以播放/暂停。
 */
@Composable
fun DiscCover(
    trackId: Long?,
    size: Dp,
    playing: Boolean,
    modifier: Modifier = Modifier,
    /** false = 手机关闭了动画：唱片不转，唱臂直接到位 */
    animate: Boolean = true,
    /** 点唱臂：播放 / 暂停（唱臂随之落下 / 移开） */
    onArmTap: () -> Unit = {},
) {
    val spinning = playing && animate
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(spinning) {
        if (!spinning) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            angle = (angle + (now - last) / 1_000_000_000f * 360f / SECONDS_PER_TURN) % 360f
            last = now
        }
    }
    val armDeg by animateFloatAsState(
        targetValue = if (playing) ARM_PLAY_DEG else ARM_REST_DEG,
        animationSpec = tween(durationMillis = if (animate) 700 else 0),
        label = "tonearm",
    )
    val disc = size * (DISC_R * 2)
    Box(modifier.size(size)) {
        // ---- 唱片（只有这一层转动；角度只在绘制阶段读，转动时不重组） ----
        Box(
            modifier = Modifier
                .offset(x = size * (DISC_CX - DISC_R), y = size * (DISC_CY - DISC_R))
                .size(disc)
                .shadow(elevation = size * 0.04f, shape = CircleShape)
                .graphicsLayer { rotationZ = angle }
                .clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) { drawVinyl() }
            AlbumArt(
                trackId = trackId,
                size = disc * 0.62f,
                large = true,
                cornerRadius = disc * 0.31f,
                pixels = ArtworkLoader.LARGE_PX,
            )
            // 封面外圈的细边和正中的小孔
            Canvas(Modifier.size(disc * 0.62f)) {
                drawCircle(Color.Black.copy(alpha = 0.35f), style = Stroke(width = this.size.minDimension * 0.012f))
            }
            Canvas(Modifier.size(disc * 0.06f)) {
                drawCircle(Color(0xFF111111))
                drawCircle(Color.White.copy(alpha = 0.35f), style = Stroke(width = this.size.minDimension * 0.08f))
            }
        }
        // ---- 唱臂（在唱片上面）：点唱臂播放/暂停；点别处交给外面（切到歌词） ----
        val tap by rememberUpdatedState(onArmTap)
        val deg by rememberUpdatedState(armDeg)
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!hitsArm(down.position, this.size.width.toFloat(), deg)) return@awaitEachGesture
                        down.consume()
                        val up = waitForUpOrCancellation()
                        if (up != null) {
                            up.consume()
                            tap()
                        }
                    }
                },
        ) { drawTonearm(armDeg) }
    }
}

/** 点的位置是不是在唱臂上（底座、臂杆、唱头附近，留一点余量好点中） */
private fun hitsArm(p: Offset, s: Float, deg: Float): Boolean {
    val pivot = Offset(s * PIVOT_X, s * PIVOT_Y)
    if ((p - pivot).getDistance() < s * 0.10f) return true
    val rad = Math.toRadians(deg.toDouble())
    val dir = Offset(-kotlin.math.sin(rad).toFloat(), kotlin.math.cos(rad).toFloat())
    val end = pivot + dir * (s * (ARM_LEN + 0.05f))
    // 点到线段的距离
    val seg = end - pivot
    val t = (((p - pivot).x * seg.x + (p - pivot).y * seg.y) / (seg.x * seg.x + seg.y * seg.y)).coerceIn(0f, 1f)
    val nearest = pivot + seg * t
    return (p - nearest).getDistance() < s * 0.06f
}

/** 黑胶：深色底、一圈圈细纹、两道斜向反光、外沿一圈亮边 */
private fun DrawScope.drawVinyl() {
    val r = size.minDimension / 2
    val c = center
    drawCircle(
        Brush.radialGradient(
            0f to Color(0xFF2A2A2A),
            0.6f to Color(0xFF161616),
            1f to Color(0xFF0B0B0B),
            center = c,
            radius = r,
        ),
        radius = r,
    )
    // 纹路：疏密不一更像真唱片
    var gr = r * 0.35f
    var i = 0
    while (gr < r * 0.965f) {
        val a = if (i % 5 == 0) 0.075f else 0.035f
        drawCircle(Color.White.copy(alpha = a), radius = gr, style = Stroke(width = 0.8f))
        gr += r * (if (i % 7 == 3) 0.028f else 0.017f)
        i++
    }
    // 反光：两道扇形高光（跟着唱片一起转，看起来就在动）
    drawCircle(
        Brush.sweepGradient(
            0.00f to Color.Transparent,
            0.08f to Color.White.copy(alpha = 0.13f),
            0.16f to Color.Transparent,
            0.50f to Color.Transparent,
            0.58f to Color.White.copy(alpha = 0.10f),
            0.66f to Color.Transparent,
            1.00f to Color.Transparent,
            center = c,
        ),
        radius = r,
    )
    drawCircle(Color.White.copy(alpha = 0.10f), radius = r * 0.99f, style = Stroke(width = r * 0.012f))
}

/** 唱臂：底座 + 配重 + 金属臂杆 + 唱头；[deg] 绕底座转动 */
private fun DrawScope.drawTonearm(deg: Float) {
    val s = size.minDimension
    val pivot = Offset(s * PIVOT_X, s * PIVOT_Y)
    val metal = Brush.linearGradient(listOf(Color(0xFFF2F2F2), Color(0xFFA8A8A8)), start = pivot, end = pivot + Offset(s * 0.05f, 0f))
    // 底座（不转）
    drawCircle(Color.Black.copy(alpha = 0.25f), radius = s * 0.075f, center = pivot + Offset(s * 0.006f, s * 0.008f))
    drawCircle(Color(0xFF3A3A3A), radius = s * 0.07f, center = pivot)
    drawCircle(Color(0xFF8E8E8E), radius = s * 0.05f, center = pivot)
    rotate(degrees = deg, pivot = pivot) {
        val end = pivot + Offset(0f, s * ARM_LEN)
        val bend = pivot + Offset(0f, s * ARM_LEN * 0.80f)
        val head = end + Offset(-s * 0.035f, s * 0.02f)
        // 配重（底座后面）
        drawRoundRect(
            Color(0xFF555555),
            topLeft = pivot + Offset(-s * 0.03f, -s * 0.11f),
            size = Size(s * 0.06f, s * 0.07f),
            cornerRadius = CornerRadius(s * 0.012f),
        )
        // 臂杆：直杆 + 末端往唱片方向弯一点
        val tube = s * 0.016f
        drawLine(Color.Black.copy(alpha = 0.25f), pivot + Offset(s * 0.008f, s * 0.01f), bend + Offset(s * 0.008f, s * 0.01f), tube, StrokeCap.Round)
        drawLine(metal, pivot, bend, tube, StrokeCap.Round)
        drawLine(metal, bend, head, tube, StrokeCap.Round)
        // 唱头
        rotate(degrees = 28f, pivot = head) {
            drawRoundRect(
                Color(0xFF2B2B2B),
                topLeft = head + Offset(-s * 0.026f, -s * 0.012f),
                size = Size(s * 0.052f, s * 0.085f),
                cornerRadius = CornerRadius(s * 0.01f),
            )
            drawRoundRect(
                Color(0xFFB0B0B0),
                topLeft = head + Offset(-s * 0.018f, s * 0.05f),
                size = Size(s * 0.036f, s * 0.012f),
                cornerRadius = CornerRadius(s * 0.004f),
            )
        }
        // 底座上的轴
        drawCircle(Color(0xFFDDDDDD), radius = s * 0.022f, center = pivot)
    }
}
