package com.example.ticketocr.ui.viewer

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import coil.compose.AsyncImage
import com.example.ticketocr.ui.components.AppTopBar
import com.example.ticketocr.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 独立图片查看器 Activity。
 *
 * 交互照搬 GameMale（https://github.com/chain355/GameMale）的图片查看器：
 *  - 横向分页滑动，每张图独立记忆缩放 / 位移；
 *  - 双指缩放（锚定手指中点，范围 1~6）；
 *  - 放大后单指拖动，越界带 1/3 阻尼；
 *  - 双击在 1x ↔ 2.6x 间切换（锚定点击处）；
 *  - 单击关闭；横向越界超阈值切页；松手回弹；
 *  - 底部圆点页标、左上角圆形返回按钮。
 */
class ImageViewerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_PATHS = "extra_paths"
        const val EXTRA_START = "extra_start"

        fun launch(context: Context, paths: List<String>, start: Int) {
            val intent = Intent(context, ImageViewerActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_PATHS, ArrayList(paths))
                putExtra(EXTRA_START, start)
            }
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val paths = intent.getStringArrayListExtra(EXTRA_PATHS).orEmpty()
        val start = intent.getIntExtra(EXTRA_START, 0)

        setContent {
            AppTheme {
                ViewerContent(paths = paths, startIndex = start, onClose = { finish() })
            }
        }
    }
}

/** 每张图各自记住的缩放 / 位移状态。 */
private class ZState {
    val scale = mutableStateOf(1f)
    val ox = mutableStateOf(0f)
    val oy = mutableStateOf(0f)
    val overX = mutableStateOf(0f)
}

@androidx.compose.runtime.Composable
private fun ViewerContent(
    paths: List<String>,
    startIndex: Int,
    onClose: () -> Unit,
) {
    val list = paths
    val start = startIndex.coerceIn(0, list.size - 1)
    val pagerState = rememberPagerState(initialPage = start) { list.size }
    val scope = rememberCoroutineScope()
    val zstates = remember(list) { mutableStateMapOf<Int, ZState>() }

    Box(Modifier.fillMaxSize().background(Color.Black).clipToBounds()) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 1,
        ) { page ->
            ZoomableImage(
                path = list[page],
                st = remember(page) { zstates.getOrPut(page) { ZState() } },
                onClose = onClose,
                onSwipeOut = { dir ->
                    val target = page + dir
                    if (target in list.indices) {
                        scope.launch { pagerState.animateScrollToPage(target) }
                    }
                },
            )
        }

        // 底部圆点页标：当前页更大。
        if (list.size > 1) {
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 22.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                for (i in list.indices) {
                    val active = i == pagerState.currentPage
                    Box(
                        Modifier
                            .size(if (active) 9.dp else 5.dp)
                            .clip(CircleShape)
                            .background(if (active) Color.White else Color.White.copy(alpha = 0.42f)),
                    )
                }
            }
        }

        // 顶部渐变遮罩：由深到透明，衬托顶栏按钮与页码（空采样源下库内顶栏不自带模糊）。
        Box(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .height(130.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.55f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        // 顶部 COUI 原生顶栏：返回 + 页码。
        AppTopBar(
            title = if (list.size > 1) "${pagerState.currentPage + 1} / ${list.size}" else "",
            onBack = onClose,
            // 查看器整屏是黑底，浅色模式下顶栏仍保持深色材质与深色投影，
            // 避免白底顶栏盖在照片上；仍使用 COUI 原生 TopAppBar。
            dark = true,
        )
    }
}

/** 单页图片：双击缩放（锚定点击处）、双指缩放（锚定手指中点）、放大后拖动。 */
@androidx.compose.runtime.Composable
private fun ZoomableImage(
    path: String,
    st: ZState,
    onClose: () -> Unit,
    onSwipeOut: (Int) -> Unit = {},
) {
    var scale by st.scale
    var box by remember(path) { mutableStateOf(IntSize.Zero) }
    var ratio by remember(path) { mutableStateOf(1f) }
    var oxv by st.ox
    var oyv by st.oy
    var overX by st.overX
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    fun displaySize(sc: Float): FloatArray {
        val cw = box.width.toFloat(); val ch = box.height.toFloat()
        if (cw <= 0f || ch <= 0f || ratio <= 0f) return floatArrayOf(0f, 0f)
        return if (cw / ch > ratio) floatArrayOf(ch * ratio, ch) else floatArrayOf(cw, cw / ratio)
    }

    fun boundsFor(sc: Float): Pair<Float, Float> {
        val d = displaySize(sc)
        val cw = box.width.toFloat(); val ch = box.height.toFloat()
        return Pair(((d[0] * sc - cw) / 2f).coerceAtLeast(0f), ((d[1] * sc - ch) / 2f).coerceAtLeast(0f))
    }

    Box(
        Modifier.fillMaxSize().clipToBounds().onSizeChanged { box = it },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = path,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            onSuccess = { state ->
                val d = state.result.drawable
                if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                    ratio = d.intrinsicWidth.toFloat() / d.intrinsicHeight.toFloat()
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(path) {
                    awaitEachGesture {
                        var hadGesture = false
                        do {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                hadGesture = true
                                val p0 = pressed[0]; val p1 = pressed[1]
                                val curDist = (p0.position - p1.position).getDistance()
                                val prevDist = (p0.previousPosition - p1.previousPosition).getDistance()
                                val zoom = if (prevDist > 1f) curDist / prevDist else 1f
                                val oldScale = scale
                                val newScale = (oldScale * zoom).coerceIn(1f, 6f)
                                val cx = box.width / 2f; val cy = box.height / 2f
                                val focal = Offset(
                                    (p0.position.x + p1.position.x) / 2f - cx,
                                    (p0.position.y + p1.position.y) / 2f - cy,
                                )
                                val k = newScale / oldScale
                                val (bmaxX, bmaxY) = boundsFor(newScale)
                                scale = newScale
                                if (newScale <= 1.02f) {
                                    oxv = 0f; oyv = 0f
                                } else {
                                    oxv = (focal.x - k * (focal.x - oxv)).coerceIn(-bmaxX, bmaxX)
                                    oyv = (focal.y - k * (focal.y - oyv)).coerceIn(-bmaxY, bmaxY)
                                }
                                pressed.forEach { it.consume() }
                            } else if (pressed.size == 1 && scale > 1.02f) {
                                val delta = pressed[0].position - pressed[0].previousPosition
                                val mx = boundsFor(scale).first
                                val my = boundsFor(scale).second
                                if (delta != Offset.Zero) {
                                    hadGesture = true
                                    val nx = oxv + delta.x
                                    val cxOver = when {
                                        nx > mx -> { overX += nx - oxv; mx + (nx - mx) / 3f }
                                        nx < -mx -> { overX += nx - oxv; -mx + (nx + mx) / 3f }
                                        else -> { overX = 0f; nx }
                                    }
                                    val ny = oyv + delta.y
                                    val cyOver = when {
                                        ny > my -> my + (ny - my) / 3f
                                        ny < -my -> -my + (ny + my) / 3f
                                        else -> ny
                                    }
                                    oxv = cxOver
                                    oyv = cyOver
                                    // 只有真正发生拖动才消费事件；静止单指必须留给双击手势，
                                    // 否则放大状态下 onDoubleTap 永远收不到。
                                    pressed[0].consume()
                                }
                            }
                        } while (pressed.any { it.pressed })

                        if (hadGesture) {
                            val over = overX
                            overX = 0f
                            val threshold = with(density) { 72.dp.toPx() }
                            if (abs(over) > threshold) {
                                onSwipeOut(if (over > 0f) -1 else 1)
                            }
                            val (mx, my) = boundsFor(scale)
                            val tx = oxv.coerceIn(-mx, mx)
                            val ty = oyv.coerceIn(-my, my)
                            scope.launch { animate(oxv, tx) { v, _ -> oxv = v } }
                            scope.launch { animate(oyv, ty) { v, _ -> oyv = v } }
                        }
                    }
                }
                .pointerInput(path) {
                    detectTapGestures(
                        onDoubleTap = { pos ->
                            val old = scale
                            val target = if (old > 1.05f) 1f else 2.6f
                            val cx = box.width / 2f; val cy = box.height / 2f
                            val anchor = Offset(pos.x - cx, pos.y - cy)
                            val k = target / old
                            val (mx, my) = boundsFor(target)
                            val tx = if (target <= 1.02f) 0f else (anchor.x - k * (anchor.x - oxv)).coerceIn(-mx, mx)
                            val ty = if (target <= 1.02f) 0f else (anchor.y - k * (anchor.y - oyv)).coerceIn(-my, my)
                            scope.launch {
                                animate(scale, target, animationSpec = tween(280)) { v, _ -> scale = v }
                            }
                            scope.launch { animate(oxv, tx, animationSpec = tween(280)) { v, _ -> oxv = v } }
                            scope.launch { animate(oyv, ty, animationSpec = tween(280)) { v, _ -> oyv = v } }
                        },
                        onTap = { if (scale <= 1.05f) onClose() },
                    )
                }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = oxv
                    translationY = oyv
                },
        )
    }
}
