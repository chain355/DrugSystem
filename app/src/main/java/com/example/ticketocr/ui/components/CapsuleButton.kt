package com.example.ticketocr.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.button.Button as CouiButton
import com.itos.coui.button.CouiButtonDefaults
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.theme.CouiTheme

private val DeleteRed = Color(0xFFE5484D)

/**
 * 独立胶囊按钮：直接使用 COUI 原生 Button + backdrop 模糊材质。
 * 不再额外绘制不透明底色，主/次按钮的玻璃表面、轮廓光、跟手光、按压回弹均交给 COUI。
 */
@Composable
private fun ActionCapsuleButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier,
    colors: com.itos.coui.button.CouiButtonColors,
    style: CouiButtonStyle,
    themeTint: Color,
    backdrop: CouiBackdrop,
) {
    val dark = CouiTheme.isDark
    CouiButton(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        enabled = enabled,
        backdrop = backdrop,
        dark = dark,
        style = style,
        themeTint = themeTint,
        colors = colors,
    ) {
        Text(
            text = text,
            color = if (enabled) colors.content else colors.disabledContent,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            textAlign = TextAlign.Center,
        )
    }
}

/** COUI 一级胶囊按钮：主题色原生模糊材质；必填未齐或未选中时置灰不可点。 */
@Composable
fun PrimaryCapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    backdrop: CouiBackdrop = rememberAppBackdrop(),
) {
    val scheme = CouiTheme.colorScheme
    ActionCapsuleButton(
        text = text,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        style = CouiButtonStyle.Primary,
        themeTint = scheme.accent,
        colors = CouiButtonDefaults.primaryColors(scheme.accent),
        backdrop = backdrop,
    )
}

/** COUI 次级胶囊按钮：COUI 原生模糊材质，用于“取消 / 添加图片”等非主操作。 */
@Composable
fun SecondaryCapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    backdrop: CouiBackdrop = rememberAppBackdrop(),
) {
    ActionCapsuleButton(
        text = text,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        style = CouiButtonStyle.Secondary,
        themeTint = Color.Unspecified,
        colors = CouiButtonDefaults.secondaryColors(),
        backdrop = backdrop,
    )
}

/** COUI 次级（删除）胶囊按钮：红系原生模糊材质，未选中时置灰不可点。 */
@Composable
fun DestructiveCapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    backdrop: CouiBackdrop = rememberAppBackdrop(),
) {
    ActionCapsuleButton(
        text = text,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        style = CouiButtonStyle.Primary,
        themeTint = DeleteRed,
        colors = CouiButtonDefaults.primaryColors(DeleteRed),
        backdrop = backdrop,
    )
}

/** 结果页照片流最右侧的追加入口：添加图片 / 再拍一张，均为 COUI 次级胶囊按钮。 */
@Composable
fun PhotoStreamAppendButtons(
    backdrop: CouiBackdrop,
    onAddImage: () -> Unit,
    onRetakePhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.width(132.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SecondaryCapsuleButton(
            text = "添加图片",
            onClick = onAddImage,
            modifier = Modifier.fillMaxWidth(),
            backdrop = backdrop,
        )
        SecondaryCapsuleButton(
            text = "再拍一张",
            onClick = onRetakePhoto,
            modifier = Modifier.fillMaxWidth(),
            backdrop = backdrop,
        )
    }
}
