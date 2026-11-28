package com.yang.jianyin.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// 青绿色系配色。不用系统动态取色：华为非纯血鸿蒙不支持，统一用固定配色效果更稳定。
private val LightColors = lightColorScheme(
    primary = Color(0xFF00696E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF9CF0F5),
    onPrimaryContainer = Color(0xFF002022),
    secondary = Color(0xFF4A6365),
    secondaryContainer = Color(0xFFCCE8E9),
    background = Color(0xFFFAFDFC),
    surface = Color(0xFFFAFDFC),
    surfaceVariant = Color(0xFFDAE4E4),
    onSurfaceVariant = Color(0xFF3F4949),
    onSecondaryContainer = Color(0xFF051F21),
    tertiary = Color(0xFF4C5F7C),
    tertiaryContainer = Color(0xFFD4E3FF),
    onBackground = Color(0xFF171D1D),
    onSurface = Color(0xFF171D1D),
    outline = Color(0xFF6F7979),
    outlineVariant = Color(0xFFBEC8C9),
    inverseSurface = Color(0xFF2B3132),
    inverseOnSurface = Color(0xFFECF2F2),
    inversePrimary = Color(0xFF80D4D9),
    // 不设置的话这些"容器色"会用 Material 默认的淡紫色，菜单、卡片、底栏会和青绿色主题不协调
    surfaceDim = Color(0xFFD5DBDB),
    surfaceBright = Color(0xFFF5FBFB),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFF5F5),
    surfaceContainer = Color(0xFFE9EFEF),
    surfaceContainerHigh = Color(0xFFE3E9E9),
    surfaceContainerHighest = Color(0xFFDEE4E4),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF80D4D9),
    onPrimary = Color(0xFF003739),
    primaryContainer = Color(0xFF004F53),
    onPrimaryContainer = Color(0xFF9CF0F5),
    secondary = Color(0xFFB0CCCD),
    secondaryContainer = Color(0xFF324B4D),
    background = Color(0xFF191C1C),
    surface = Color(0xFF191C1C),
    surfaceVariant = Color(0xFF3F4949),
    onSurfaceVariant = Color(0xFFBEC8C9),
    onSecondaryContainer = Color(0xFFCCE8E9),
    tertiary = Color(0xFFB4C8E9),
    tertiaryContainer = Color(0xFF344863),
    onBackground = Color(0xFFDEE4E4),
    onSurface = Color(0xFFDEE4E4),
    outline = Color(0xFF899393),
    outlineVariant = Color(0xFF3F4949),
    inverseSurface = Color(0xFFDEE4E4),
    inverseOnSurface = Color(0xFF2B3132),
    inversePrimary = Color(0xFF00696E),
    surfaceDim = Color(0xFF0E1415),
    surfaceBright = Color(0xFF343A3A),
    surfaceContainerLowest = Color(0xFF090F0F),
    surfaceContainerLow = Color(0xFF171D1D),
    surfaceContainer = Color(0xFF1B2121),
    surfaceContainerHigh = Color(0xFF252B2B),
    surfaceContainerHighest = Color(0xFF303636),
)

/** 浅色/深色由设置里的太阳/月亮开关决定（MainActivity 传入） */
@Composable
fun JianYinTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
