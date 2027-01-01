package com.example.ticketocr.ui.components

import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.node.requireView

/**
 * 页面正文录制层：给 COUI 顶栏 / 导航胶囊 / 悬浮按钮提供实时模糊采样源，避免
 * drawSource 为空时模糊材质退化成整块黑底（GameMale 同款方案）。
 */
class PageBlur(val layer: GraphicsLayer) {
    var coordinates: LayoutCoordinates? = null
    // 可观察：录制层就绪后通知导航胶囊重新取层，避免冷启动首帧黑底一直残留。
    var ready by mutableStateOf(false)
    var recording: Boolean = false
    private val watchers = ArrayList<() -> Unit>()

    fun watch(block: () -> Unit): () -> Unit {
        watchers.add(block)
        return { watchers.remove(block) }
    }

    fun kick() {
        watchers.toList().forEach { it() }
    }
}

@Composable
fun rememberPageBlur(): PageBlur {
    val layer = rememberGraphicsLayer()
    return remember(layer) { PageBlur(layer) }
}

/**
 * 把当前内容录制进 [source] 的采样层。
 * [background] 非透明时只绘制在**离屏采样层**里作为不透明底，不改变节点在屏幕上的可见绘制；
 * Sheet 内按钮/玻璃卡用它拿到“面板表面色 + 正文”的完整采样，同时不遮挡 Sheet 原生材质。
 */
fun Modifier.capturePageBlur(source: PageBlur, background: Color = Color.Unspecified): Modifier =
    this.then(CaptureBlurElement(source, background))

private data class CaptureBlurElement(
    val source: PageBlur,
    val background: Color,
) : ModifierNodeElement<CaptureBlurNode>() {
    override fun create() = CaptureBlurNode(source, background)
    override fun update(node: CaptureBlurNode) {
        node.source = source
        node.background = background
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "capturePageBlur"
    }
}

private class CaptureBlurNode(
    var source: PageBlur,
    var background: Color,
) : Modifier.Node(), DrawModifierNode,
    GlobalPositionAwareModifierNode, ViewTreeObserver.OnPreDrawListener {
    private var observer: ViewTreeObserver? = null

    override fun onAttach() {
        observer = requireView().viewTreeObserver.also { it.addOnPreDrawListener(this) }
    }

    override fun onDetach() {
        val current = observer?.takeIf { it.isAlive } ?: requireView().viewTreeObserver
        current.removeOnPreDrawListener(this)
        observer = null
        source.coordinates = null
        source.ready = false
    }

    override fun onPreDraw(): Boolean {
        // 只通知材质在下一次绘制取最新录制层，避免整窗 invalidate 形成逐帧重绘。
        source.kick()
        return true
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        source.coordinates = coordinates
    }

    override fun ContentDrawScope.draw() {
        if (size.width <= 1f || size.height <= 1f) {
            drawContent()
            return
        }
        if (source.recording) {
            drawContent()
            return
        }
        source.recording = true
        try {
            source.layer.record {
                if (background != Color.Unspecified) {
                    drawRect(color = background, size = this.size)
                }
                this@draw.drawContent()
            }
        } finally {
            source.recording = false
        }
        source.ready = true
        drawContent()
    }
}
