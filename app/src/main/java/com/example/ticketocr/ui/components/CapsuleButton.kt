package com.example.ticketocr.ui.components

import android.graphics.Paint
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.button.CouiButtonColors
import com.itos.coui.button.CouiButtonDefaults
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.effect.CouiContour
import com.itos.coui.effect.CouiContourStyle
import com.itos.coui.effect.SpotlightPreset
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.effect.rememberCouiSpotlight
import com.itos.coui.motion.couiPressMotion
import com.itos.coui.motion.couiTouchMotion
import com.itos.coui.motion.rememberCouiPressMotion
import com.itos.coui.motion.rememberCouiTouchMotion
import com.itos.coui.theme.CouiTheme

private val DeleteRed = Color(0xFFE5484D)

/**
 * 独立胶囊按钮：纯色实心表面 + COUI 轮廓光 + 跟手光，与官方 `ButtonContent`（无 backdrop）路径一致。
 *
 * 不接窗口背景采样源、不使用离屏模糊采样层——离屏层会额外压出暗底，且该材质链路在部分设备触发 native 崩溃。
 * 保留平滑胶囊、按压回弹、拖拽位移；API 33 以下仅省略轮廓光。
 */
@Composable
private fun ActionCapsuleButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier,
    colors: CouiButtonColors,
    primary: Boolean,
) {
    val dark = CouiTheme.isDark
    val source = remember { MutableInteractionSource() }
    val motion = rememberCouiTouchMotion(enabled)
    val press = rememberCouiPressMotion()
    val (lightInput, drawLight) = rememberCouiSpotlight(
        interactive = enabled,
        dark = dark,
        preset = if (primary) SpotlightPreset.OpaqueMedium1 else SpotlightPreset.OpaqueMedium2,
        cancelOnConsumedMove = false,
    )

    val surfaceColor = if (enabled) colors.surface else colors.disabledSurface
    val contentColor = if (enabled) colors.content else colors.disabledContent

    Box(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = CouiButtonDefaults.minHeight)
            .graphicsLayer {
                scaleX = motion.scaleX.value + press.scale.value - 1f
                scaleY = motion.scaleY.value + press.scale.value - 1f
                translationX = motion.translationX.value
                translationY = motion.translationY.value
            }
            .couiTouchMotion(motion, enabled)
            .couiPressMotion(press, enabled, true)
            .then(lightInput)
            .clip(CouiButtonDefaults.shape)
            .drawWithContent {
                drawContent()
                drawLight?.invoke(this)
            }
            .buttonSurface(dark, enabled, surfaceColor, primary)
            .couiButtonFeedback(dark, source, enabled, pressFeedback = false)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = CouiButtonDefaults.horizontalPadding, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = contentColor,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            textAlign = TextAlign.Center,
        )
    }
}

/** 胶囊表面底色 + API 33+ 轮廓光，与官方 ButtonContent 的 buttonSurface 同源实现。 */
private fun Modifier.buttonSurface(
    dark: Boolean,
    enabled: Boolean,
    surfaceColor: Color,
    primary: Boolean,
): Modifier {
    val contour = if (Build.VERSION.SDK_INT >= 33) CouiContour(style = CouiContourStyle.Button) else null
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    return drawWithContent {
        drawRect(surfaceColor)
        if (contour != null) {
            val alpha = if (primary) {
                if (dark) (if (enabled) .25f else .05f) else .3f
            } else if (dark) {
                if (enabled) .1f else .03f
            } else {
                if (enabled) .8f else .24f
            }
            val inner = if (primary) {
                if (enabled) .1f else if (dark) .06f else .04f
            } else if (dark) .01f else .05f
            paint.shader = contour.shader(
                size,
                density,
                size.minDimension / 2f,
                if (size.width == size.height) 2f else 1f,
                Color.Transparent,
                inner,
                alpha,
                1f,
                (if (primary) 2.5f else 3f) * density,
            )
            drawIntoCanvas { it.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint) }
        }
        drawContent()
    }
}

/** COUI 一级胶囊按钮：主题色实心表面；必填未齐或未选中时置灰不可点。 */
@Composable
fun PrimaryCapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val scheme = CouiTheme.colorScheme
    ActionCapsuleButton(
        text = text,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        primary = true,
        colors = CouiDialogDefaults.primaryActionColors(scheme.accent),
    )
}

/** COUI 次级胶囊按钮：中性半透明表面，用于“取消 / 添加图片”等非主操作。 */
@Composable
fun SecondaryCapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    ActionCapsuleButton(
        text = text,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        primary = false,
        colors = CouiButtonDefaults.secondaryColors(),
    )
}

/** COUI 次级（删除）胶囊按钮：红系主键，未选中时置灰不可点。 */
@Composable
fun DestructiveCapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    ActionCapsuleButton(
        text = text,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        primary = true,
        colors = CouiDialogDefaults.primaryActionColors(DeleteRed),
    )
}
