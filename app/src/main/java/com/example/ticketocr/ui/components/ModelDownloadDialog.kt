package com.example.ticketocr.ui.components

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ticketocr.model.AppModel
import com.example.ticketocr.model.ModelDownloader
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.launch

/**
 * 扫描类功能缺少本地模型时的确认型弹窗。
 *
 * 主按钮初始为「下载」，点击后直接在按钮内显示下载进度；下载完成自动回调继续原操作。
 * 取消 / 关闭会中止下载并保留已完成的模型文件。
 */
@Composable
fun ModelDownloadDialog(
    missing: List<AppModel>,
    onDismiss: () -> Unit,
    onDownloaded: () -> Unit,
) {
    val context = LocalContext.current
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }

    fun startDownload() {
        if (downloading) return
        downloading = true
        progress = 0
        error = null
        scope.launch {
            val main = Handler(Looper.getMainLooper())
            val result = runCatching {
                ModelDownloader.downloadMissing(context) { p, _ -> main.post { progress = p } }
            }
            downloading = false
            result.onSuccess {
                progress = 100
                onDownloaded()
            }.onFailure {
                error = it.message ?: "未知错误"
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        title = "下载离线模型",
        dark = dark,
        material = CouiDialogDefaults.material(dark),
        backdrop = rememberAppBackdrop(),
        confirmAction = CouiDialogAction(
            text = when {
                downloading -> "下载中 $progress%"
                error != null -> "重试"
                else -> "下载"
            },
            onClick = { startDownload() },
            enabled = !downloading,
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
        ),
        dismissAction = CouiDialogAction(
            text = "取消",
            onClick = onDismiss,
            enabled = !downloading,
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "票据识别与追溯码扫码的离线文字识别需要本地模型，当前缺少：",
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colors.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                missing.forEach { model ->
                    Text(
                        text = "· ${model.title}（${model.sizeText}）",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                    )
                }
            }
            Text(
                text = "下载会保存到应用私有目录，不包含在备份数据中。下载完成后自动继续。",
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = colors.onSurfaceVariant,
            )
            if (downloading) {
                Text(
                    text = "正在下载 $progress%",
                    fontSize = 12.sp,
                    color = colors.accent,
                )
            }
            error?.let {
                Text(
                    text = "下载失败：$it",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = Color(0xFFE5484D),
                )
            }
        }
    }
}
