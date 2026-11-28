package com.yang.jianyin.ui.settings

import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.R
import com.yang.jianyin.playback.EqBand
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.InfoDialog
import com.yang.jianyin.playback.presetLabel
import java.util.Locale

/** 均衡器与音效 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqualizerScreen(
    vm: MainViewModel,
    snackbar: SnackbarHostState,
    bottomBar: @Composable () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val s by vm.effectsState.collectAsStateWithLifecycle()
    var showInfo by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("均衡器") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回")
                    }
                },
                actions = {
                    if (s.available) {
                        TextButton(onClick = vm::resetEq) { Text("重置") }
                    }
                    IconButton(onClick = { showInfo = true }) {
                        Icon(painterResource(R.drawable.ic_info), contentDescription = "说明")
                    }
                },
            )
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            if (!s.available) {
                Spacer(Modifier.height(24.dp))
                Text(
                    text = s.error ?: "请先播放一首歌，再回到这里。",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(16.dp))
                OutlinedButton(onClick = { openSystemEffects(context, s.audioSessionId) }) {
                    Text("尝试打开系统音效设置")
                }
                return@Column
            }

            // ---- 正在调整的是哪个设置 ----
            val kind = s.editingKind
            if (kind != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (kind == "这首歌") {
                            "「${s.editingName}」单独指定了均衡器：这里调整的是这首歌自己的设置，立即生效"
                        } else {
                            "正在播放歌单「${s.editingName}」：这里调整的是这个歌单自己的均衡器，立即生效，不影响其他歌曲"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = vm::clearActiveEq) { Text(if (kind == "这首歌") "取消单曲" else "改用全局") }
                }
            } else if (s.activeLabel.isNotEmpty()) {
                Text(
                    text = "正在调整全局设置（没有单独指定均衡器的歌都用它）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (s.controlLost) {
                Text(
                    text = "系统音效（如华为 Histen 音效、杜比）正在占用均衡器，调整可能听不出效果。可以在手机 设置 → 声音 里关掉系统音效再试",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            // ---- 总开关 ----
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("启用均衡器", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Switch(checked = s.enabled, onCheckedChange = vm::setEqEnabled)
            }

            // ---- 预设 ----
            if (s.presets.isNotEmpty()) {
                Text("预设", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    s.presets.forEachIndexed { i, name ->
                        FilterChip(
                            selected = s.presetIndex == i,
                            onClick = { vm.useEqPreset(i) },
                            label = { Text(presetLabel(name)) },
                            enabled = s.enabled,
                        )
                    }
                    FilterChip(
                        selected = s.presetIndex < 0,
                        onClick = {},
                        label = { Text("自定义") },
                        enabled = s.enabled,
                    )
                }
            }

            // ---- 频段 ----
            Spacer(Modifier.height(8.dp))
            Text("频段", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            s.bands.forEach { band ->
                BandSlider(
                    band = band,
                    min = s.minLevelMb,
                    max = s.maxLevelMb,
                    enabled = s.enabled,
                    onChange = { vm.setEqBand(band.index, it) },
                )
            }

            // ---- 低音增强 ----
            if (s.bassSupported) {
                Spacer(Modifier.height(16.dp))
                Text("低音增强", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Slider(
                        value = s.bassStrength.toFloat(),
                        onValueChange = { vm.setBassStrength(it.toInt()) },
                        valueRange = 0f..1000f,
                        enabled = s.enabled,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${s.bassStrength / 10}%",
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(48.dp),
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showInfo) {
        InfoDialog(
            title = "均衡器说明",
            message = "• 只影响简音播放的声音，调整立即作用到正在播放的歌，设置自动保存\n\n" +
                "• 手动拖动频段后自动切换为\"自定义\"；调频段或低音时如果均衡器是关着的会自动打开\n\n" +
                "• 三级设置，优先级：单曲 > 歌单 > 全局。单曲在歌曲 ⋮ 菜单或播放队列顶部指定，歌单在歌单 ⋮ 菜单指定\n\n" +
                "• 这里调整的是当前生效的那一级（顶部有提示），单曲/歌单会保存为它们的\"自定义\"；点\"取消单曲\"/\"改用全局\"退回下一级\n\n" +
                "• 频段调整幅度大约 ±15 dB，用耳机听更明显；手机外放对低频（60Hz、230Hz）和低音增强的表现有限\n\n" +
                "• 如果手机自带音效（如华为 Histen）开着，可能会占用均衡器或和它叠加，效果不明显时可以先关掉系统音效",
            onDismiss = { showInfo = false },
        )
    }
}

@Composable
private fun BandSlider(band: EqBand, min: Int, max: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = frequencyLabel(band.centerHz),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.width(64.dp),
        )
        Slider(
            value = band.levelMb.toFloat().coerceIn(min.toFloat(), max.toFloat()),
            onValueChange = { onChange(it.toInt()) },
            valueRange = min.toFloat()..max.toFloat(),
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = String.format(Locale.US, "%+.1fdB", band.levelMb / 100f),
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.End,
            modifier = Modifier.width(64.dp),
        )
    }
}

private fun frequencyLabel(hz: Int): String =
    if (hz >= 1000) String.format(Locale.US, "%.1fkHz", hz / 1000f).replace(".0k", "k") else "${hz}Hz"

/** 手机不支持内置均衡器时，尝试打开系统/第三方音效面板 */
private fun openSystemEffects(context: Context, sessionId: Int) {
    val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
        .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
        .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
        .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        android.widget.Toast.makeText(context, "这台手机没有可用的系统音效设置", android.widget.Toast.LENGTH_SHORT).show()
    }
}
