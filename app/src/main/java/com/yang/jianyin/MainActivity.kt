package com.yang.jianyin

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.data.AppSettings
import com.yang.jianyin.ui.AppRoot
import com.yang.jianyin.ui.theme.JianYinTheme

class MainActivity : ComponentActivity() {
    private val container get() = (application as JianYinApp).container

    override fun onStart() {
        super.onStart()
        container.visibleActivities++
        container.autoExit.disarm()
    }

    override fun onStop() {
        container.visibleActivities = (container.visibleActivities - 1).coerceAtLeast(0)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as JianYinApp).container
        val settings = container.settings
        // 睡眠定时结束后自动退出时，界面如果还在后台，也一起关掉
        lifecycleScope.launch {
            container.autoExit.exitRequests.collect { finishAndRemoveTask() }
        }

        setContent {
            val themeMode by settings.themeMode.collectAsStateWithLifecycle()
            val dark = when (themeMode) {
                AppSettings.THEME_LIGHT -> false
                AppSettings.THEME_DARK -> true
                else -> isSystemInDarkTheme()
            }

            // 手动选了浅色/深色时，状态栏图标颜色也要跟着变，否则会看不清
            DisposableEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }

            JianYinTheme(darkTheme = dark) {
                AppRoot()
            }
        }
    }
}
