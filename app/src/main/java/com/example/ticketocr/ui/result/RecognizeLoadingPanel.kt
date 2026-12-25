package com.example.ticketocr.ui.result

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.LoadingDialog
import com.itos.coui.theme.CouiTheme

/** 从 stage 文案里抽取「当前页/总页」。 */
private val PAGE_PATTERN = Regex("(\\d+)\\s*/\\s*(\\d+)")

/**
 * 识别中进度浮层：结果页与历史详情页共用同一套 COUI 加载弹窗。
 * 进度文案统一为「百分比 · 当前页/总页」，stage 里带页码时自动抽取，缺省按 1/1 兜底。
 * 弹窗由库内绘制锥形发光进度环与模糊材质；底层铺不透明背景避免停止态透出桌面。
 */
@Composable
fun RecognizeLoadingPanel(progress: Int, stage: String) {
    val scheme = CouiTheme.colorScheme
    val dark = scheme.onSurface.luminance() > 0.5f
    val backdrop = rememberAppBackdrop()
    // 无全屏黑/白底罩：底层不再铺不透明整屏背景，弹窗窗口遮罩强度设为 0，仅保留居中的加载弹窗。
    Box(Modifier.fillMaxSize()) {
        val page = PAGE_PATTERN.find(stage)?.let { "${it.groupValues[1]}/${it.groupValues[2]}" } ?: "1/1"
        val message = "$progress% · $page"
        LoadingDialog(
            visible = true,
            message = message,
            onDismissRequest = {},
            dark = dark,
            colors = CouiDialogDefaults.themeColors(dark).copy(dimAmount = 0f),
            material = CouiDialogDefaults.material(dark),
            backdrop = backdrop,
            dismissOnClickOutside = false,
        )
    }
}
