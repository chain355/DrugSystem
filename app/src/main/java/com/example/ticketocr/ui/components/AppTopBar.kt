package com.example.ticketocr.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.sp
import com.itos.coui.icons.CouiIcons
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu as CouiMenu
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import com.itos.coui.topappbar.TopAppBar
import com.itos.coui.topappbar.TopAppBarButton
import com.itos.coui.topappbar.LargeTopAppBar
import com.itos.coui.topappbar.CouiTopAppBarScrollBehavior
import com.example.ticketocr.R

/**
 * 通用顶栏（接入 COUI 原生 TopAppBar 容器，毛玻璃渐变背景由库内绘制）。
 * 子页面左侧为返回按钮；主拍照页不传 [onBack] 即不显示返回键。
 */
@Composable
fun AppTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    titleStartPadding: Dp = 0.dp,
    dark: Boolean = CouiTheme.isDark,
    actions: @Composable () -> Unit = {},
    useScaffoldBackdrop: Boolean = false,
) {
    val contentColor = if (dark) Color.White else CouiTheme.colorScheme.onSurface
    val colors = CouiTopAppBarDefaults.colors(dark = dark)
    val titleContent: @Composable () -> Unit = {
        Text(
            text = title,
            fontWeight = FontWeight.SemiBold,
            fontSize = 18.sp,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = titleStartPadding),
        )
    }
    val navigation: @Composable () -> Unit = {
        if (onBack != null) {
            TopAppBarButton(onClick = onBack) {
                Icon(
                    imageVector = CouiIcons.Filled.Back,
                    contentDescription = "返回",
                    tint = contentColor,
                )
            }
        }
    }
    if (useScaffoldBackdrop) {
        // 不传 backdrop，由 COUI TopAppBar 读取外层 Scaffold 提供的正文源，启用原生渐变模糊。
        TopAppBar(
            modifier = modifier,
            dark = dark,
            colors = colors,
            title = titleContent,
            navigationIcon = navigation,
            actions = { actions() },
        )
    } else {
        TopAppBar(
            modifier = modifier,
            backdrop = rememberAppBackdrop(),
            dark = dark,
            colors = colors,
            title = titleContent,
            navigationIcon = navigation,
            actions = { actions() },
        )
    }
}

/**
 * 顶栏右上角图标动作钮：复用原生 TopAppBarButton 的容器、按压反馈与轮廓光，
 * 只能挂在 [AppTopBar] 的 actions 槽内使用。
 */
@Composable
fun TopBarActionButton(
    onClick: () -> Unit,
    contentDescription: String,
    painter: Painter,
    modifier: Modifier = Modifier,
    tint: Color = CouiTheme.colorScheme.onSurface,
) {
    TopAppBarButton(onClick = onClick, modifier = modifier) {
        Icon(painter = painter, contentDescription = contentDescription, tint = tint)
    }
}

/** 顶栏动作钮的内容槽重载：用于自绘图标 / 状态指示的场景。 */
@Composable
fun TopBarActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    TopAppBarButton(onClick = onClick, modifier = modifier) {
        content()
    }
}

/** 顶栏溢出菜单条目：key 用于回传选择，label 为菜单文案。 */
data class TopBarMenuAction(val key: String, val label: String)

/**
 * 顶栏“三个点”溢出按钮：点击后在按钮正下方弹出 COUI 原生菜单（磨砂材质 + 进出场动画）。
 * 锚点挂在真正接收点击的按钮容器上，菜单项由 COUI 自己处理点击外部关闭与定位。
 */
@Composable
fun TopBarOverflowButton(
    actions: List<TopBarMenuAction>,
    onAction: (String) -> Unit,
) {
    val anchor = rememberCouiMenuAnchor()
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.couiMenuAnchor(anchor)) {
        TopBarActionButton(
            onClick = { anchor.open { expanded = true } },
            contentDescription = "更多",
            painter = painterResource(R.drawable.ic_more),
        )
        CouiMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            items = actions.map { CouiMenuItem(value = it.key, text = it.label, enabled = true) },
            onItemClick = { picked ->
                expanded = false
                onAction(picked.value)
            },
            anchor = anchor,
            offset = DpOffset(0.dp, 2.dp),
            properties = PopupProperties(focusable = false),
            showSelectionCheckmark = false,
        )
    }
}

/**
 * COUI 一级页面大标题顶栏：随正文上滑由大字号连续缩小为固定小标题。
 * [scrollBehavior] 的 nestedScrollConnection 必须挂到正文滚动容器的祖先上。
 */
@Composable
fun AppLargeTopBar(
    title: String,
    scrollBehavior: CouiTopAppBarScrollBehavior,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    dark: Boolean = CouiTheme.isDark,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    useScaffoldBackdrop: Boolean = false,
) {
    val contentColor = if (dark) Color.White else CouiTheme.colorScheme.onSurface
    val titleContent: @Composable () -> Unit = {
        Text(
            text = title,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    val navigation: @Composable () -> Unit = {
        if (onBack != null) {
            TopAppBarButton(onClick = onBack) {
                Icon(
                    imageVector = CouiIcons.Filled.Back,
                    contentDescription = "返回",
                    tint = contentColor,
                )
            }
        }
    }
    if (useScaffoldBackdrop) {
        // 放在 COUI Scaffold.topBar 槽位时不传 backdrop，改用 Scaffold 自动录制的正文源，
        // 由 COUI LargeTopAppBar 原生绘制渐变模糊，避免空源/自采样导致黑块或闪退。
        LargeTopAppBar(
            modifier = modifier,
            title = titleContent,
            navigationIcon = navigation,
            actions = actions,
            scrollBehavior = scrollBehavior,
            dark = dark,
            colors = CouiTopAppBarDefaults.colors(dark = dark),
        )
    } else {
        LargeTopAppBar(
            modifier = modifier,
            title = titleContent,
            navigationIcon = navigation,
            actions = actions,
            scrollBehavior = scrollBehavior,
            dark = dark,
            colors = CouiTopAppBarDefaults.colors(dark = dark),
            backdrop = rememberAppBackdrop(),
        )
    }
}
