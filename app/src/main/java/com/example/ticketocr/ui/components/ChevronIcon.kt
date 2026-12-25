package com.example.ticketocr.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 折叠箭头：展开态向上 ∧，折叠态向下 ∨，带 180° 旋转过渡。
 */
@Composable
fun ChevronIcon(expanded: Boolean, tint: Color, modifier: Modifier = Modifier) {
    val angle by animateFloatAsState(if (expanded) 0f else 180f, label = "chevron")
    Box(
        modifier = modifier.size(18.dp).rotate(angle),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val stroke = 1.5.dp.toPx()
            drawLine(
                color = tint,
                start = Offset(w * 0.2f, h * 0.66f),
                end = Offset(w * 0.5f, h * 0.34f),
                strokeWidth = stroke,
            )
            drawLine(
                color = tint,
                start = Offset(w * 0.5f, h * 0.34f),
                end = Offset(w * 0.8f, h * 0.66f),
                strokeWidth = stroke,
            )
        }
    }
}
