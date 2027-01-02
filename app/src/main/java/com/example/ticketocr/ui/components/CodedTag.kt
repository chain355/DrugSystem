package com.example.ticketocr.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.theme.CouiTheme

/** 库存 / 销库存列表的「有码」标签：主题色文字 + 浅主题色底，紧跟在厂商右侧。 */
@Composable
fun CodedTag(modifier: Modifier = Modifier) {
    val colors = CouiTheme.colorScheme
    Text(
        text = "有码",
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        color = colors.accent,
        modifier = modifier
            .background(colors.accent.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}
