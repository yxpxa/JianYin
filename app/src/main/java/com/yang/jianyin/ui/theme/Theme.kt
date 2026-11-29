package com.yang.jianyin.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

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

/**
 * 主题（皮肤）。id 存在设置里：0/1/2 与旧版"跟随系统/浅色/深色"一致，升级后保持原样。
 * 青白、青夜是简音原来的配色；其余主题由几个基础色推导出整套 Material 配色。
 */
enum class AppTheme(val id: Int, val label: String) {
    SYSTEM(0, "跟随系统"),
    CLASSIC_WHITE(1, "经典白"),
    TEAL_NIGHT(2, "青夜"),
    STARRY_NIGHT(3, "星光夜晚"),
    MYSTIC_PURPLE(4, "神秘紫"),
    SAKURA(5, "樱花粉"),
    BAMBOO(6, "竹林"),
    WARM_SUN(7, "暖阳"),
    PURE_BLACK(8, "纯黑"),
    ;

    /** 是否深色（跟随系统时由系统决定） */
    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        CLASSIC_WHITE, SAKURA, BAMBOO, WARM_SUN -> false
        else -> true
    }

    fun colors(systemDark: Boolean): ColorScheme = when (this) {
        SYSTEM -> if (systemDark) DarkColors else LightColors
        CLASSIC_WHITE -> LightColors
        TEAL_NIGHT -> DarkColors
        STARRY_NIGHT -> StarryNight
        MYSTIC_PURPLE -> MysticPurple
        SAKURA -> Sakura
        BAMBOO -> Bamboo
        WARM_SUN -> WarmSun
        PURE_BLACK -> PureBlack
    }

    companion object {
        fun fromId(id: Int): AppTheme = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

/**
 * 由主色、背景色、文字色推导一整套配色：容器色是背景往文字色方向逐级加深（深色主题是变亮），
 * 主色容器是背景和主色混合，保证菜单、卡片、底栏、选中态都和主题同一个色调。
 */
private fun derived(
    dark: Boolean,
    primary: Color,
    background: Color,
    onBackground: Color,
    tertiary: Color = primary,
): ColorScheme {
    fun mix(a: Color, b: Color, t: Float) = lerp(a, b, t)
    val onPrimary = if (primary.luminance() > 0.45f) Color(0xFF111111) else Color.White
    val primaryContainer = mix(background, primary, if (dark) 0.32f else 0.2f)
    val onPrimaryContainer = if (dark) mix(primary, Color.White, 0.55f) else mix(primary, Color.Black, 0.55f)
    val onSurfaceVariant = mix(onBackground, background, 0.3f)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        inversePrimary = mix(primary, if (dark) Color.Black else Color.White, 0.4f),
        secondary = mix(primary, onSurfaceVariant, 0.45f),
        onSecondary = onPrimary,
        secondaryContainer = mix(background, primary, if (dark) 0.22f else 0.14f),
        onSecondaryContainer = onBackground,
        tertiary = tertiary,
        onTertiary = if (tertiary.luminance() > 0.45f) Color(0xFF111111) else Color.White,
        tertiaryContainer = mix(background, tertiary, if (dark) 0.3f else 0.2f),
        onTertiaryContainer = onBackground,
        background = background,
        onBackground = onBackground,
        surface = background,
        onSurface = onBackground,
        surfaceVariant = mix(background, primary, 0.12f).let { mix(it, onBackground, 0.06f) },
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = primary,
        inverseSurface = onBackground,
        inverseOnSurface = background,
        outline = mix(onBackground, background, 0.5f),
        outlineVariant = mix(onBackground, background, 0.8f),
        surfaceDim = mix(background, if (dark) Color.Black else onBackground, if (dark) 0.3f else 0.08f),
        surfaceBright = mix(background, if (dark) onBackground else Color.White, if (dark) 0.12f else 0.5f),
        surfaceContainerLowest = mix(background, if (dark) Color.Black else Color.White, 0.5f),
        surfaceContainerLow = mix(background, onBackground, 0.03f),
        surfaceContainer = mix(background, onBackground, 0.05f),
        surfaceContainerHigh = mix(background, onBackground, 0.08f),
        surfaceContainerHighest = mix(background, onBackground, 0.11f),
    )
}

/** 星光夜晚：深夜蓝的底色，星光一样的金色点缀 */
private val StarryNight = derived(
    dark = true,
    primary = Color(0xFFF2C66D),
    background = Color(0xFF0D1330),
    onBackground = Color(0xFFE3E6F5),
    tertiary = Color(0xFF9DB7FF),
)

/** 神秘紫：深紫底色，薰衣草紫点缀 */
private val MysticPurple = derived(
    dark = true,
    primary = Color(0xFFCDB0FF),
    background = Color(0xFF1A1426),
    onBackground = Color(0xFFEAE1F5),
    tertiary = Color(0xFFFFB0D8),
)

/** 樱花粉：浅粉白底色，玫瑰色点缀 */
private val Sakura = derived(
    dark = false,
    primary = Color(0xFFB03A6A),
    background = Color(0xFFFFF7F9),
    onBackground = Color(0xFF2A1B21),
    tertiary = Color(0xFF8A5A2B),
)

/** 竹林：浅米绿底色，竹叶绿点缀 */
private val Bamboo = derived(
    dark = false,
    primary = Color(0xFF3D6B2E),
    background = Color(0xFFF7FAF1),
    onBackground = Color(0xFF1B2117),
    tertiary = Color(0xFF6B5B2E),
)

/** 暖阳：暖米色底色，琥珀橙点缀 */
private val WarmSun = derived(
    dark = false,
    primary = Color(0xFF9A5400),
    background = Color(0xFFFFF9F2),
    onBackground = Color(0xFF261A10),
    tertiary = Color(0xFF6A5F00),
)

/** 纯黑：OLED 屏幕省电，银白点缀 */
private val PureBlack = derived(
    dark = true,
    primary = Color(0xFFD8DEE6),
    background = Color(0xFF000000),
    onBackground = Color(0xFFE6E6E6),
    tertiary = Color(0xFF9CC7FF),
)

@Composable
fun JianYinTheme(
    theme: AppTheme = AppTheme.SYSTEM,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = theme.colors(isSystemInDarkTheme()),
        content = content,
    )
}
