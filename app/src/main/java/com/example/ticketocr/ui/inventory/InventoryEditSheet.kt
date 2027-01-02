package com.example.ticketocr.ui.inventory

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ticketocr.data.ScanMode
import com.example.ticketocr.inventory.InventoryRepository
import com.example.ticketocr.ui.components.PrimaryCapsuleButton
import com.example.ticketocr.ui.components.SecondaryCapsuleButton
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.ui.components.SheetGlassBox
import com.example.ticketocr.ui.gallery.GalleryActivity
import androidx.compose.foundation.background
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.sheet.BottomSheet as CouiBottomSheet
import com.itos.coui.switch.Switch
import com.itos.coui.textfield.UnderlinedTextField
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.delay
import java.math.BigDecimal
import kotlin.math.roundToLong

/**
 * 库存明细编辑半屏 sheet：名称、规格、类型、常用属性、来源、批号、效期、库存和价格。
 * 保存后由调用方写回 InventoryRepository，当前库存页与后续各模块读取到的都是同一份数据。
 */
@Composable
fun InventoryEditSheet(
    item: InventoryRepository.Item,
    onDismiss: () -> Unit,
    onSave: (InventoryRepository.Item) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val context = LocalContext.current
    val backdrop = rememberAppBackdrop()
    val sheetVisible = remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { sheetVisible.value = true }
    LaunchedEffect(closing) {
        if (closing) {
            delay(320)
            onDismiss()
        }
    }

    fun requestClose() {
        if (closing) return
        closing = true
        sheetVisible.value = false
    }

    var name by remember(item) { mutableStateOf(item.name) }
    var spec by remember(item) { mutableStateOf(item.spec) }
    var herb by remember(item) { mutableStateOf(item.herb) }
    var common by remember(item) { mutableStateOf(item.common) }
    var supplier by remember(item) { mutableStateOf(item.supplier) }
    var manufacturer by remember(item) { mutableStateOf(item.manufacturer) }
    var batch by remember(item) { mutableStateOf(item.batch) }
    var expiry by remember(item) { mutableStateOf(item.expiry) }
    var stock by remember(item) { mutableStateOf(numText(item.stock)) }
    var cost by remember(item) { mutableStateOf(numText(item.costPrice)) }
    var retail50 by remember(item) { mutableStateOf(numText(item.retail50)) }
    var retail10 by remember(item) { mutableStateOf(numText(item.retail10)) }
    var codes by remember(item) { mutableStateOf(item.codes.distinct()) }
    var error by remember { mutableStateOf("") }

    val traceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val incoming = result.data
            ?.getStringArrayListExtra(GalleryActivity.EXTRA_RESULT_TRACE_CODES)
            .orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (incoming.isEmpty()) {
            Toast.makeText(context, "未识别到追溯码", Toast.LENGTH_SHORT).show()
        } else {
            codes = (codes + incoming).distinct()
            Toast.makeText(context, "已绑定 ${incoming.distinct().size} 个追溯码", Toast.LENGTH_SHORT).show()
        }
    }

    fun launchTraceBind() {
        traceLauncher.launch(
            Intent(context, GalleryActivity::class.java)
                .putExtra(GalleryActivity.EXTRA_MODE, ScanMode.BARCODE)
                .putExtra(GalleryActivity.EXTRA_TRACE_BIND, true)
                .putExtra(GalleryActivity.EXTRA_AUTO_CAMERA, true)
        )
    }

    fun buildEdited(): InventoryRepository.Item? {
        val stockValue = stock.trim().toDoubleOrNull()
        val costValue = cost.trim().toDoubleOrNull()
        if (name.isBlank()) {
            error = "药品名称不能为空"
            return null
        }
        if (stockValue == null || stockValue < 0) {
            error = "库存数量需为不小于 0 的数字"
            return null
        }
        if (costValue == null || costValue < 0) {
            error = "进货价需为不小于 0 的数字"
            return null
        }
        val r50Input = retail50.trim().toDoubleOrNull()
        val r10Input = retail10.trim().toDoubleOrNull()
        if (herb && ((r50Input != null && r50Input < 0) || (r10Input != null && r10Input < 0))) {
            error = "建议零售价需为不小于 0 的数字"
            return null
        }
        val r50 = if (herb) r50Input?.takeIf { it > 0 } ?: retailOf(costValue, 5.0) else 0.0
        val r10 = if (herb) r10Input?.takeIf { it > 0 } ?: retailOf(costValue, 25.0) else 0.0
        error = ""
        return item.copy(
            name = name.trim(),
            spec = spec.trim(),
            unit = if (herb) "kg" else "盒",
            herb = herb,
            common = common,
            supplier = supplier.trim(),
            manufacturer = if (herb) "" else manufacturer.trim(),
            batch = batch.trim(),
            expiry = expiry.trim(),
            stock = stockValue,
            costPrice = costValue,
            retail50 = r50,
            retail10 = r10,
            codes = if (herb) emptyList() else codes.distinct(),
        )
    }

    val unit = if (herb) "kg" else "盒"
    val showAddTraceButton = !herb && codes.isEmpty()
    val bottomInset = when {
        showAddTraceButton -> 158.dp
        !herb && codes.isNotEmpty() -> 108.dp
        else -> 76.dp
    }
    CouiBottomSheet(
        visible = sheetVisible,
        onDismissRequest = { requestClose() },
        sheetHeight = 640.dp,
        dark = dark,
        draggable = true,
        fullPageOverscroll = false,
        dismissOnClickOutside = true,
        colors = CouiDialogDefaults.themeColors(dark),
        backdrop = backdrop,
        material = CouiDialogDefaults.material(dark),
        titleContent = {
            Text("编辑库存药品", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        },
    ) {
        // BottomSheet 的内容槽是按内容高度测量的，weight(1f) 在里面会塌成 0；
        // 这里像字典编辑 sheet 一样给固定内容高度，字段区再用 weight 占满。
        // Sheet 原生表面材质照常透出；局部采样层只给底部按钮消费，隐藏预览不盖回面板。
        SheetGlassBox(
            background = CouiDialogDefaults.themeColors(dark).surface,
            modifier = Modifier.fillMaxWidth().height(580.dp),
        ) { sheetContentModifier, sheetBackdrop ->
        Box(sheetContentModifier) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp),
        ) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = bottomInset),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SheetField("药品名称", name, { name = it })
                SheetField("规格", spec, { spec = it }, placeholder = "如 10g×10袋 / 统货")
                SwitchRow(
                    title = "中药饮片",
                    subtitle = if (herb) "按 kg 管理，按饮片阈值预警" else "按盒管理，按西药阈值预警",
                    checked = herb,
                    onCheckedChange = { herb = it },
                )
                SwitchRow(
                    title = "常用药",
                    subtitle = if (common) "常用药，低库存阈值更高" else "普通药品",
                    checked = common,
                    onCheckedChange = { common = it },
                )
                SheetField("供货商", supplier, { supplier = it })
                if (!herb) {
                    SheetField("生产厂家", manufacturer, { manufacturer = it })
                }
                SheetField("批号", batch, { batch = it })
                SheetField("失效日期", expiry, { expiry = it }, placeholder = "yyyy-MM-dd")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        SheetField("库存（$unit）", stock, { stock = it }, KeyboardType.Decimal)
                    }
                    Column(Modifier.weight(1f)) {
                        SheetField("进货价（元/$unit）", cost, { cost = it }, KeyboardType.Decimal)
                    }
                }
                if (herb) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            SheetField("建议零售价（50g）", retail50, { retail50 = it }, KeyboardType.Decimal)
                        }
                        Column(Modifier.weight(1f)) {
                            SheetField("建议零售价（10g）", retail10, { retail10 = it }, KeyboardType.Decimal)
                        }
                    }
                }
                if (error.isNotBlank()) {
                    Text(error, fontSize = 12.sp, color = ErrorRed, modifier = Modifier.padding(top = 2.dp))
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showAddTraceButton) {
                PrimaryCapsuleButton(
                    "添加追溯码",
                    onClick = { launchTraceBind() },
                    modifier = Modifier.fillMaxWidth(),
                    backdrop = sheetBackdrop,
                )
            } else if (!herb && codes.isNotEmpty()) {
                Text(
                    "已绑定 ${codes.size} 个追溯码",
                    fontSize = 12.sp,
                    color = colors.accent,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SecondaryCapsuleButton(
                    "取消",
                    onClick = { requestClose() },
                    modifier = Modifier.weight(1f),
                    backdrop = sheetBackdrop,
                )
                PrimaryCapsuleButton(
                    "保存",
                    onClick = {
                        buildEdited()?.let {
                            onSave(it)
                            requestClose()
                        }
                    },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    backdrop = sheetBackdrop,
                )
            }
        }
        }
    }
}

@Composable
private fun SheetField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType = KeyboardType.Text,
    placeholder: String = "",
) {
    val colors = CouiTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 13.sp, color = colors.onSurfaceVariant)
        UnderlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = value,
            onValueChange = onValueChange,
            title = "",
            placeholder = placeholder,
            clearable = true,
            minLines = 1,
            maxLines = 1,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, color = colors.onSurface)
            Text(subtitle, fontSize = 11.sp, color = colors.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun numText(v: Double): String =
    BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()

private fun retailOf(price: Double, divisor: Double): Double {
    if (price <= 0) return 0.0
    return (price / divisor * 10).roundToLong() / 10.0
}

private val ErrorRed = androidx.compose.ui.graphics.Color(0xFFE5484D)
