package com.example.ticketocr.ui.theme

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import com.itos.coui.theme.CouiColorScheme
import com.itos.coui.theme.CouiPresets

/**
 * 跟随系统取色（Android 12+ Monet 调色板）。
 *
 * 取 `system_accent1_500` 作为强调色，并用 `system_neutral2_500` 给背景做极浅染色；
 * 系统未提供调色板（低版本 / 定制 ROM）时回退到 COUI 默认明暗色板。
 * 未覆盖的色槽直接沿用对应 Preset，保证组件库配色完整。
 */
object SystemScheme {

    /** 系统强调色；取不到返回 null。 */
    fun systemAccent(context: Context): Color? = try {
        Color(context.getColor(android.R.color.system_accent1_500))
    } catch (e: Throwable) {
        null
    }

    private fun accentOnColor(accent: Color): Color =
        if (accent.luminance() > 0.55f) Color(0xFF101010) else Color.White

    fun build(context: Context, dark: Boolean, highContrast: Boolean = false): CouiColorScheme {
        val preset = if (dark) CouiPresets.Dark else CouiPresets.Light
        val accent = systemAccent(context) ?: return preset

        val neutral = try {
            Color(context.getColor(android.R.color.system_neutral2_500))
        } catch (e: Throwable) {
            Color(0xFF808080)
        }

        val background = when {
            dark && highContrast -> Color.Black
            dark -> androidx.compose.ui.graphics.lerp(Color.Black, neutral, 0.12f)
            else -> androidx.compose.ui.graphics.lerp(Color(0xFFF4F4F6), neutral, 0.10f)
        }

        // 位置参数，顺序与 CouiColorScheme 主构造一致：
        // accent, onAccent, surface, container, onSurface, onSurfaceVariant,
        // outlineVariant, accentOnSurface, menuSurface, checkboxAccent,
        // menuCheckboxAccent, background, card
        return CouiColorScheme(
            accent,
            accentOnColor(accent),
            preset.surface,
            preset.container,
            preset.onSurface,
            preset.onSurfaceVariant,
            preset.outlineVariant,
            preset.accentOnSurface,
            preset.menuSurface,
            preset.checkboxAccent,
            preset.menuCheckboxAccent,
            background,
            preset.card,
        )
    }

    @Composable
    fun remember(dark: Boolean, highContrast: Boolean = false): CouiColorScheme {
        val context = LocalContext.current
        return remember(dark, highContrast) { build(context, dark, highContrast) }
    }
}
