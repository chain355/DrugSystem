package com.example.ticketocr.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.textfield.UnderlinedTextField
import com.itos.coui.theme.CouiTheme

/**
 * 腾讯云密钥录入弹窗：冷启动检测到未配置时弹出。
 *
 * 密钥仅保存在本机私有目录；「暂不配置」关闭后本次以纯离线模式运行，下次冷启动仍会提示。
 */
@Composable
fun CloudCredentialDialog(
    initialId: String,
    initialKey: String,
    onSave: (secretId: String, secretKey: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    var secretId by remember { mutableStateOf(initialId) }
    var secretKey by remember { mutableStateOf(initialKey) }
    var keyVisible by remember { mutableStateOf(false) }
    val valid = secretId.isNotBlank() && secretKey.isNotBlank()
    val dark = CouiTheme.isDark

    Dialog(
        onDismissRequest = onDismiss,
        title = "配置云端识别",
        dark = dark,
        material = CouiDialogDefaults.material(dark),
        backdrop = rememberAppBackdrop(),
        confirmAction = CouiDialogAction(
            text = "保存",
            onClick = { onSave(secretId.trim(), secretKey.trim()) },
            enabled = valid,
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
        ),
        dismissAction = CouiDialogAction(
            text = "暂不配置",
            onClick = onDismiss,
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "填入腾讯云 API 密钥后启用云端优先识别；不填写则使用本地离线识别。密钥仅保存在本机。",
                fontSize = 13.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 16.dp),
            )

            CredentialField(
                label = "SecretId",
                value = secretId,
                onValueChange = { secretId = it },
                visualTransformation = VisualTransformation.None,
            )

            CredentialField(
                label = "SecretKey",
                value = secretKey,
                onValueChange = { secretKey = it },
                visualTransformation = if (keyVisible) VisualTransformation.None
                else PasswordVisualTransformation(),
                trailing = {
                    Text(
                        text = if (keyVisible) "隐藏" else "显示",
                        fontSize = 12.sp,
                        color = colors.accent,
                        modifier = Modifier
                            .clickable { keyVisible = !keyVisible }
                            .padding(start = 10.dp),
                    )
                },
            )
        }
    }
}

@Composable
private fun CredentialField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    visualTransformation: VisualTransformation,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    UnderlinedTextField(
        modifier = modifier.fillMaxWidth(),
        value = value,
        onValueChange = onValueChange,
        title = label,
        visualTransformation = visualTransformation,
        clearable = true,
        minLines = 1,
        maxLines = 1,
        keyboardOptions = KeyboardOptions.Default,
        trailing = trailing,
    )
}
