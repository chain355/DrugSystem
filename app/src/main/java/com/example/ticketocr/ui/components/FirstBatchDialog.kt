package com.example.ticketocr.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.theme.CouiTheme

/**
 * 首营资料确认弹窗：新增企业名后询问是否已收到首营材料。
 * 未收到时由调用方把「药品名_公司名」写入待收清单。
 */
@Composable
fun FirstBatchDialog(
    company: String,
    onReceived: () -> Unit,
    onMissing: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark

    Dialog(
        onDismissRequest = onCancel,
        title = "是否收到首营材料？",
        dark = dark,
        material = CouiDialogDefaults.material(dark),
        backdrop = rememberAppBackdrop(),
        confirmAction = CouiDialogAction(
            text = "已收到",
            onClick = onReceived,
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
        ),
        neutralAction = CouiDialogAction(
            text = "未收到",
            onClick = onMissing,
        ),
        dismissAction = CouiDialogAction(
            text = "取消",
            onClick = onCancel,
        ),
    ) {
        Text(
            text = "已新增企业「$company」。若尚未收到首营材料，请选择“未收到”，将记入待收首营资料清单。",
            fontSize = 13.sp,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        )
    }
}
