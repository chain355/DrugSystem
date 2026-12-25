package com.example.ticketocr.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.itos.coui.theme.CouiColorScheme
import com.itos.coui.theme.CouiPresets
import com.itos.coui.theme.CouiTheme

/**
 * 半屏 Sheet 内的卡片/分组底色：回到 COUI 默认 Sheet 配色，不跟随页面的莫奈主题。
 * 深色下 Dark.card 本身就是 COUI 的 10% 白色材质，天然半透明。
 */
val CouiColorScheme.sheetCard: Color
    @Composable get() = if (CouiTheme.isDark) CouiPresets.Dark.card else CouiPresets.Light.card

val CouiColorScheme.sheetContainer: Color
    @Composable get() = if (CouiTheme.isDark) CouiPresets.Dark.container else CouiPresets.Light.container
