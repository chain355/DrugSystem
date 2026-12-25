package com.example.ticketocr.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog as CouiDialog
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.CouiMenuAnchor
import com.itos.coui.menu.Menu as CouiMenu
import com.itos.coui.textfield.CouiTextFieldDefaults
import com.itos.coui.textfield.UnderlinedTextField
import com.itos.coui.theme.CouiTheme

/** 数量文案统一：数字与单位之间留一个空格。 */
fun qtyLabel(value: String, unit: String): String =
    if (unit.isBlank()) value else "$value $unit"

/**
 * 数量菜单：销库存面板与票据结果页共用，保证弹层样式、单位后缀、自定义入口完全一致。
 *
 * @param anchor 触发控件的 COUI 菜单锚点（销库存面板里即手指落点）。
 * @param presets 快捷数量；单位随 [unit] 显示。
 * @param stockLimit 当前来源的库存上限；非空且未出现在 [presets] 中时，在「自定义」上方补一条整库存选项。
 * @param onClearSelection 非空时在「自定义」上方补一条「撤销选货」，用于清除该来源已选数量。
 */
@Composable
fun QuantityMenuPopup(
    expanded: Boolean,
    anchor: CouiMenuAnchor,
    unit: String,
    presets: List<Double>,
    onDismiss: () -> Unit,
    onPick: (Double) -> Unit,
    onCustom: () -> Unit,
    stockLimit: Double? = null,
    onClearSelection: (() -> Unit)? = null,
    selectedQty: Double? = null,
) {
    val clearQty = stockLimit?.takeIf { limit ->
        limit > 0 && presets.none { kotlin.math.abs(it - limit) < 1e-9 }
    }
    CouiMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        items = presets.map { q ->
            CouiMenuItem(
                value = q,
                text = qtyLabel(trimQtyText(q), unit),
                enabled = true,
                selected = selectedQty != null && kotlin.math.abs(q - selectedQty) < 1e-9,
            )
        } + buildList {
            if (clearQty != null) {
                add(
                    CouiMenuItem(
                        value = clearQty,
                        text = "清空库存（${qtyLabel(trimQtyText(clearQty), unit)}）",
                        enabled = true,
                        selected = selectedQty != null && kotlin.math.abs(clearQty - selectedQty) < 1e-9,
                    ),
                )
            }
            if (onClearSelection != null) {
                add(CouiMenuItem(value = -2.0, text = "撤销选货", enabled = true))
            }
            add(CouiMenuItem(value = -1.0, text = "自定义…", enabled = true))
        },
        onItemClick = { picked ->
            onDismiss()
            when {
                picked.value == -2.0 -> onClearSelection?.invoke()
                picked.value < 0 -> onCustom()
                else -> onPick(picked.value)
            }
        },
        anchor = anchor,
        offset = DpOffset(0.dp, 2.dp),
        properties = PopupProperties(focusable = false),
        showSelectionCheckmark = false,
    )
}

/**
 * 自定义数量输入：复用 COUI 原生输入型确认弹窗，标题与占位文案保持精简。
 *
 * @param stockLabel 可用库存文案（已含单位）；null 时不显示。
 * @param decimals 允许的小数位：饮片 3，西药 2。
 */
@Composable
fun QuantityInputDialog(
    unit: String,
    stockLabel: String?,
    decimals: Int,
    title: String = "自定义数量",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val dialogColors = CouiDialogDefaults.themeColors(dark)
    val state = remember { TextFieldState("") }
    val raw = state.text.toString().trim()
    val value = raw.toDoubleOrNull()
    val valid = value != null && value > 0 &&
        raw.count { it == '.' } <= 1 &&
        raw.substringAfter('.', "").length <= decimals
    // COUI InputDialog 固定使用文本键盘且未暴露 keyboardOptions；这里复用同一套 COUI Dialog +
    // UnderlinedTextField 外壳，只把键盘类型改成 Decimal，保证弹窗外观与原生输入弹窗一致。
    CouiDialog(
        onDismissRequest = onDismiss,
        title = title,
        confirmAction = CouiDialogAction(
            text = "确认",
            onClick = {
                onConfirm(raw.let { if (it.endsWith(".0")) it.dropLast(2) else it })
            },
            enabled = valid,
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
        ),
        dismissAction = CouiDialogAction(text = "取消", onClick = onDismiss),
        dark = dark,
        colors = dialogColors,
        material = CouiDialogDefaults.material(dark),
        backdrop = rememberAppBackdrop(),
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = true),
    ) {
        UnderlinedTextField(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CouiDialogDefaults.contentPadding)
                .padding(bottom = 16.dp),
            state = state,
            autoFocus = true,
            clearable = true,
            minLines = 1,
            maxLines = 1,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done,
            ),
            colors = CouiTextFieldDefaults.underlinedColors(dark).copy(
                text = dialogColors.title,
                placeholder = dialogColors.message,
                cursor = colors.accent,
                focusedIndicator = colors.accent,
                clearIcon = dialogColors.message,
            ),
            contentPadding = PaddingValues(vertical = 15.dp),
            placeholder = stockLabel?.takeIf { it.isNotBlank() }?.let { "可用 $it" }
                ?: "输入数量（$unit）",
            clearContentDescription = "清空",
        )
    }
}

/**
 * 自定义规格输入弹窗：复用 COUI Dialog + UnderlinedTextField 外壳（与数量输入弹窗同一观感），
 * 文本键盘，非空即可确认。
 */
@Composable
fun SpecInputDialog(
    title: String = "自定义规格",
    initial: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val dialogColors = CouiDialogDefaults.themeColors(dark)
    val state = remember { TextFieldState(initial) }
    val raw = state.text.toString().trim()
    val valid = raw.isNotEmpty()
    CouiDialog(
        onDismissRequest = onDismiss,
        title = title,
        confirmAction = CouiDialogAction(
            text = "确认",
            onClick = { onConfirm(raw) },
            enabled = valid,
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
        ),
        dismissAction = CouiDialogAction(text = "取消", onClick = onDismiss),
        dark = dark,
        colors = dialogColors,
        material = CouiDialogDefaults.material(dark),
        backdrop = rememberAppBackdrop(),
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = true),
    ) {
        UnderlinedTextField(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CouiDialogDefaults.contentPadding)
                .padding(bottom = 16.dp),
            state = state,
            autoFocus = true,
            clearable = true,
            minLines = 1,
            maxLines = 1,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Done,
            ),
            colors = CouiTextFieldDefaults.underlinedColors(dark).copy(
                text = dialogColors.title,
                placeholder = dialogColors.message,
                cursor = colors.accent,
                focusedIndicator = colors.accent,
                clearIcon = dialogColors.message,
            ),
            contentPadding = PaddingValues(vertical = 15.dp),
            placeholder = "输入规格",
            clearContentDescription = "清空",
        )
    }
}

/** 数量去尾零：0.5 → "0.5"，1.0 → "1"。 */
fun trimQtyText(v: Double): String {
    val rounded = kotlin.math.round(v * 1000.0) / 1000.0
    return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString()
    else "%.3f".format(rounded).trimEnd('0').trimEnd('.')
}
