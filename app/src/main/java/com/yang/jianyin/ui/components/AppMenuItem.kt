package com.yang.jianyin.ui.components

import androidx.compose.foundation.layout.height
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** App 里所有下拉菜单项的高度（Material 默认 48dp，紧凑 6dp） */
val MenuItemHeight = 42.dp

/**
 * 紧凑的下拉菜单项：和 [DropdownMenuItem] 用法相同，只是行高从 48dp 降到 [MenuItemHeight]。
 * 文字可能换行的菜单项（例如歌词来源说明）继续用 [DropdownMenuItem]。
 */
@Composable
fun AppMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    DropdownMenuItem(
        text = text,
        onClick = onClick,
        modifier = modifier.height(MenuItemHeight),
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        enabled = enabled,
    )
}
