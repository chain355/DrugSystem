package com.example.ticketocr.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.theme.CouiTheme

/**
 * 可折叠分组标题栏（票据分票头、历史按日分组头、库存流水按日分组头共用）。
 *
 * 统一交互：整行可点折叠 / 展开，右侧箭头 [ChevronIcon] 跟随状态旋转；
 * 调用方把它放进 `LazyColumn` 的 `stickyHeader` 即得到原生吸顶与推挤效果，
 * 组内容用 `AnimatedVisibility(expandVertically / shrinkVertically)` 包裹，
 * 与票据结果页同一套动画参数（300ms FastOutSlowIn + 220ms 淡入淡出）。
 *
 * @param title 主标题
 * @param subtitle 次标题（如条数），可为空
 * @param collapsed 当前是否折叠
 * @param onToggle 点击整行的回调
 * @param trailing 右侧箭头前的附加操作槽（如「+」「全选」）
 */
@Composable
fun CollapsibleSectionHeader(
    title: String,
    subtitle: String? = null,
    collapsed: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = CouiTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        trailing?.invoke(this)
        ChevronIcon(expanded = !collapsed, tint = colors.onSurfaceVariant)
    }
}

/** 吸顶头底色垫层：避免下方滚动内容从标题底下透出。 */
@Composable
fun StickyHeaderBackground(content: @Composable () -> Unit) {
    val colors = CouiTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.background)) { content() }
}
