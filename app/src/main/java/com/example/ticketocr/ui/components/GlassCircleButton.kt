package com.example.ticketocr.ui.components

import com.itos.coui.theme.CouiTheme
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.backdrop.drawCouiBackdrop
import com.itos.coui.motion.couiPressMotion
import com.itos.coui.motion.rememberCouiPressMotion

/**
 * 取页面级背景采样源：自建局部 backdrop 兜底（库内 LocalCouiBackdrop 为 internal，不跨模块访问）。
 */
@Composable
fun rememberAppBackdrop(): CouiBackdrop =
    rememberCouiBackdrop(null, "app", drawSource = {})

/**
 * 悬浮圆形按钮：API 33+ 走 COUI 实时毛玻璃圆环；低版本回退半透明实底。
 * [transparent] 为 true 时容器透明、仅保留毛玻璃圆环与凝光渐变轮廓（相机页悬浮钮使用）。
 * 用于返回、日志、历史、选图等左上角 / 右上角 / 侧边圆形操作钮。
 */
@Composable
fun GlassCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    backdrop: CouiBackdrop = rememberAppBackdrop(),
    dark: Boolean = CouiTheme.isDark,
    transparent: Boolean = false,
    content: @Composable () -> Unit,
) {
    val press = rememberCouiPressMotion()

    val glass = if (Build.VERSION.SDK_INT >= 33) {
        Modifier.drawCouiBackdrop(
            backdrop = backdrop,
            shape = { CircleShape },
            effects = { blur(18.dp.toPx()) },
            onDrawSurface = {
                if (!transparent) {
                    drawRect(Color.Black.copy(alpha = if (dark) 0.28f else 0.16f))
                }
            },
        )
    } else {
        Modifier.background(
            if (transparent) Color.Transparent
            else Color.Black.copy(alpha = if (dark) 0.45f else 0.35f),
            CircleShape,
        )
    }

    val glowBorder = if (transparent) {
        Modifier.border(
            1.dp,
            Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0.50f), Color.White.copy(alpha = 0.05f)),
            ),
            CircleShape,
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .then(glass)
            .graphicsLayer(
                scaleX = press.scale.value,
                scaleY = press.scale.value,
            )
            .couiPressMotion(press, true, true)
            .then(glowBorder)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
