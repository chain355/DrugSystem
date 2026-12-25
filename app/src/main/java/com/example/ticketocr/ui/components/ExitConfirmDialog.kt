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

/** 退出前未保存修改的确认弹窗：保存并退出（主）/ 不保存（中性）/ 取消（次）。 */
@Composable
fun ExitConfirmDialog(
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark

    Dialog(
        onDismissRequest = onCancel,
        title = "保存已编辑的结果？",
        dark = dark,
        material = CouiDialogDefaults.material(dark),
        backdrop = rememberAppBackdrop(),
        confirmAction = CouiDialogAction(
            text = "保存并退出",
            onClick = onSave,
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
        ),
        neutralAction = CouiDialogAction(
            text = "不保存",
            onClick = onDiscard,
        ),
        dismissAction = CouiDialogAction(
            text = "取消",
            onClick = onCancel,
        ),
    ) {
        Text(
            text = "本次修改尚未保存，退出前请选择处理方式。",
            fontSize = 13.sp,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        )
    }
}
