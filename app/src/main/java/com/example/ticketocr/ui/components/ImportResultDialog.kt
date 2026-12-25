package com.example.ticketocr.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.theme.CouiTheme

/**
 * 「导入库存」结论弹窗：明确告诉用户成功条数或失败原因，替代原先一闪而过的 Toast。
 */
@Composable
fun ImportResultDialog(
    title: String,
    message: String,
    success: Boolean,
    onDismiss: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    Dialog(
        onDismissRequest = onDismiss,
        title = title,
        dark = dark,
        material = CouiDialogDefaults.material(dark),
        backdrop = rememberAppBackdrop(),
        confirmAction = CouiDialogAction(
            text = "知道了",
            onClick = onDismiss,
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(
                if (success) colors.accent else androidx.compose.ui.graphics.Color(0xFFE5484D),
            ),
        ),
    ) {
        Text(
            text = message,
            fontSize = 13.sp,
            fontWeight = FontWeight.Normal,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        )
    }
}
