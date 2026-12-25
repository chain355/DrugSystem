package com.example.ticketocr.ui.inventory

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.example.ticketocr.inventory.InventoryRepository
import com.example.ticketocr.ui.components.AppTopBar
import com.example.ticketocr.ui.components.CollapsibleSectionHeader
import com.example.ticketocr.ui.components.StickyHeaderBackground
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.util.AnimUtil
import com.example.ticketocr.util.CompanyNames
import com.example.ticketocr.util.TimeFormat
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 进货 / 销售流水：按日期分组，日期标题吸顶，与票据结果页同一套折叠交互。
 * 入库（IN）与销售出库（OUT）都带日期，供盘查追溯。
 */
class InventoryLogActivity : ComponentActivity() {

    private var logs by mutableStateOf<List<InventoryRepository.LogEntry>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                InventoryLogScreen(
                    logs = logs,
                    onBack = { finish() },
                    onUndo = { saleId ->
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { InventoryRepository.undoSale(this@InventoryLogActivity, saleId) }
                                    .getOrDefault(false)
                            }
                            android.widget.Toast.makeText(
                                this@InventoryLogActivity,
                                if (ok) "已撤销并回滚库存" else "撤销失败：记录已失效",
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                            reload()
                        }
                    },
                )
            }
        }
        reload()
    }

    private fun reload() {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                InventoryRepository.logs(this@InventoryLogActivity)
            }
            logs = loaded
        }
    }

    override fun onBackPressed() {
        super.onBackPressed()
        AnimUtil.exitBack(this)
    }
}

@Composable
private fun InventoryLogScreen(
    logs: List<InventoryRepository.LogEntry>,
    onBack: () -> Unit,
    onUndo: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        AppTopBar(title = "进货销售记录", onBack = onBack)
        if (logs.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    "还没有进货或销售记录。",
                    fontSize = 14.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            return@Column
        }
        val collapsed = remember { mutableStateMapOf<String, Boolean>() }
        val groups = remember(logs) {
            logs.groupBy { TimeFormat.formatDate(it.at) }.toSortedMap(compareByDescending { it })
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            groups.forEach { (date, entries) ->
                val isCollapsed = collapsed[date] == true
                stickyHeader(key = "log_date_$date") {
                    StickyHeaderBackground {
                        CollapsibleSectionHeader(
                            title = TimeFormat.dateLabel(date),
                            subtitle = "进货 ${entries.count { it.isIn }} 条 · 销售 ${entries.count { !it.isIn }} 条",
                            collapsed = isCollapsed,
                            onToggle = { collapsed[date] = !isCollapsed },
                        )
                    }
                }
                item(key = "log_body_$date") {
                    AnimatedVisibility(
                        visible = !isCollapsed,
                        enter = expandVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) +
                            fadeIn(tween(220)),
                        exit = shrinkVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) +
                            fadeOut(tween(200)),
                    ) {
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = colors.card),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        ) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                                entries.forEach { entry -> LogRow(entry, onUndo) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogRow(entry: InventoryRepository.LogEntry, onUndo: (String) -> Unit) {
    val colors = CouiTheme.colorScheme
    val tint = if (entry.isIn) Color(0xFF1F6B52) else Color(0xFFE07B39)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (entry.isIn) "进货" else "销售",
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = tint,
        )
        Column(Modifier.weight(1f)) {
            Text(
                entry.name + if (entry.spec.isNotBlank()) " · ${entry.spec}" else "",
                fontSize = 14.sp,
                color = colors.onSurface,
            )
            val meta = buildList {
                add(TimeFormat.formatDateTime(entry.at))
                if (entry.supplier.isNotBlank()) add(CompanyNames.shortName(entry.supplier))
                if (entry.manufacturer.isNotBlank()) add(CompanyNames.shortName(entry.manufacturer))
                if (entry.note.isNotBlank()) add(entry.note)
            }
            Text(
                meta.joinToString(" · "),
                fontSize = 11.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                "× ${trimQty(entry.qty)} ${entry.unit}".trimEnd() + if (entry.undone) " · 已撤销" else "",
                fontSize = 13.sp,
                color = if (entry.undone) colors.onSurfaceVariant else colors.onSurface,
            )
            if (entry.price > 0) {
                Text(
                    "单价 ${trimQty(entry.price)}",
                    fontSize = 11.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            if (!entry.isIn && entry.saleId.isNotBlank() && !entry.undone) {
                Text(
                    "撤销",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.accent,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .clickable { onUndo(entry.saleId) },
                )
            }
        }
    }
}

private fun trimQty(v: Double): String =
    if (v == v.toLong().toDouble()) v.toLong().toString() else "%.2f".format(v).trimEnd('0').trimEnd('.')
