package com.example.ticketocr.ui.theme

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.CompositionLocalProvider
import com.example.ticketocr.settings.AppSettings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowInsetsControllerCompat
import com.itos.coui.material3.CouiMaterial3Style
import com.itos.coui.menu.ProvideCouiMenuBackdrop
import com.itos.coui.theme.CouiTheme

/**
 * 全局主题包装：
 * - 深色模式跟随系统；强调色 / 背景跟随系统调色板（Android 12+ Monet）；
 * - 状态栏、导航栏背景透明，图标深浅随明暗主题切换；
 * - 内容不再强制预留状态栏高度，交由各页面布局自行处理，避免相机预览被压出黑底。
 */
@Composable
fun AppTheme(menuBackdrop: Boolean = true, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val dark = when (AppSettings.darkMode(context)) {
        AppSettings.DARK_LIGHT -> false
        AppSettings.DARK_NIGHT -> true
        else -> systemDark
    }
    val baseDensity = LocalDensity.current
    val fontScale = AppSettings.fontScale(context)
    val activity = LocalActivity.current
    val highContrast = dark && AppSettings.highContrast(context)
    val lightScheme = SystemScheme.remember(false)
    // 深色走 AndroidX Material 3 的 Monet 动态深色色板（COUI 的 CouiMaterial3Style 直接消费它）；
    // 浅色保持现有系统强调色方案。
    val materialColors = if (dark) dynamicDarkColorScheme(context) else lightColorScheme()

    CompositionLocalProvider(
        LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * fontScale),
    ) {
        MaterialTheme(colorScheme = materialColors) {
            val materialDefaults = if (dark) {
                CouiMaterial3Style().themeDefaults(true)
            } else {
                null
            }
            val scheme = when {
                materialDefaults == null -> lightScheme
                highContrast -> materialDefaults.colorScheme.copy(
                    background = Color.Black,
                    card = MaterialTheme.colorScheme.surfaceContainerHigh,
                )
                else -> materialDefaults.colorScheme.copy(
                    // Material3 的 dynamicDark 背景在部分 ROM 上接近纯黑，这里用莫奈色板里
                    // 比卡片低一层的 surfaceContainerLow，形成图三那种深灰蓝页面底色。
                    background = MaterialTheme.colorScheme.surfaceContainerLow,
                    card = MaterialTheme.colorScheme.surfaceContainerHigh,
                )
            }

            SideEffect {
                if (activity != null) {
                    // 窗口层级铺不透明背景，避免进入多任务 / 停止态时底层透出系统桌面。
                    activity.window.setBackgroundDrawable(
                        android.graphics.drawable.ColorDrawable(scheme.background.toArgb())
                    )
                    activity.window.statusBarColor = android.graphics.Color.TRANSPARENT
                    activity.window.navigationBarColor = android.graphics.Color.TRANSPARENT
                    WindowInsetsControllerCompat(activity.window, activity.window.decorView)
                        .isAppearanceLightStatusBars = !dark
                    WindowInsetsControllerCompat(activity.window, activity.window.decorView)
                        .isAppearanceLightNavigationBars = !dark
                }
            }

            CouiTheme(
                darkTheme = dark,
                colorScheme = scheme,
                materialTint = if (dark) materialDefaults!!.materialTint else Color.Transparent,
            ) {
                if (menuBackdrop) {
                    // COUI 17.0.2 菜单的毛玻璃材质读取 LocalCouiMenuBackdrop：
                    // 在根部统一提供窗口采样源，Menu / 子菜单自动启用原生材质。
                    ProvideCouiMenuBackdrop { windowSource ->
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(scheme.background)
                                .then(windowSource)
                        ) {
                            content()
                        }
                    }
                } else {
                    // 相机等自带页面采样源的入口可关闭整窗录制层，避免叠加采样。
                    Box(Modifier.fillMaxSize().background(scheme.background)) {
                        content()
                    }
                }
            }
        }
    }
}
