package com.example.ticketocr.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.drawLayer
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import kotlinx.coroutines.delay

/**
 * 页面级浮动控件（底部胶囊按钮 / 底部操作栏）的原生模糊采样状态。
 *
 * 采样源由正文层通过 [Modifier.capturePageBlur] 录制；浮动控件本身作为兄弟节点叠在正文之上，
 * 不参与录制，避免自采样。冷启动首帧录制层尚未就绪时，[rememberCouiBackdrop] 的回退绘制
 * 会先用页面底色兜底，并在短延迟后重建采样节点，防止空源黑块。
 */
@Stable
class PageGlassBackdrop internal constructor(
    val blur: PageBlur,
    val backdrop: CouiBackdrop,
) {
    internal var epoch by mutableIntStateOf(0)
}

@Composable
fun rememberPageGlassBackdrop(fallbackColor: Color): PageGlassBackdrop {
    val blur = rememberPageBlur()
    val backdrop = rememberCouiBackdrop(drawSource = {
        if (blur.ready) drawLayer(blur.layer) else drawRect(fallbackColor)
    })
    val state = remember(blur, backdrop) { PageGlassBackdrop(blur, backdrop) }
    val ready = blur.ready
    LaunchedEffect(ready) {
        if (!ready) {
            delay(150)
            state.epoch += 1
        }
    }
    return state
}

/** 在页面根 Box 里挂载全屏采样节点；必须放在正文录制层之前组合。 */
@Composable
fun BoxScope.PageGlassBackdropSource(state: PageGlassBackdrop) {
    val ready = state.blur.ready
    key(ready, state.epoch) {
        Box(Modifier.matchParentSize().couiBackdrop(state.backdrop))
    }
}
