package com.example.ticketocr.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ticketocr.inventory.InventoryImporter
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.switch.Switch
import com.itos.coui.theme.CouiTheme

/**
 * 导入库存前的企业字典确认：列出本次会用到、但企业字典中没有的供货商 / 生产厂家。
 *
 * 每个企业都有「添加到字典」开关，默认开；供货商额外有「收到首营资料」开关，默认关。
 * 关闭“添加到字典”只影响是否写入字典，不影响本次库存导入。
 */
@Composable
fun InventoryCompanyDialog(
    companies: List<InventoryImporter.PendingCompany>,
    onConfirm: (Map<String, InventoryImporter.CompanyDecision>) -> Unit,
    onCancel: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val addStates = remember(companies) {
        mutableStateMapOf<String, Boolean>().apply {
            companies.forEach { put(it.name, true) }
        }
    }
    val receivedStates = remember(companies) {
        mutableStateMapOf<String, Boolean>().apply {
            companies.forEach { put(it.name, false) }
        }
    }

    Dialog(
        onDismissRequest = onCancel,
        title = "发现未收录企业",
        dark = dark,
        material = CouiDialogDefaults.material(dark),
        backdrop = rememberAppBackdrop(),
        confirmAction = CouiDialogAction(
            text = "继续导入",
            onClick = {
                onConfirm(
                    companies.associate { company ->
                        company.name to InventoryImporter.CompanyDecision(
                            addToDictionary = addStates[company.name] ?: true,
                            receivedFirstBatch = receivedStates[company.name] ?: false,
                        )
                    },
                )
            },
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
        ),
        dismissAction = CouiDialogAction(
            text = "取消",
            onClick = onCancel,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                text = "本次导入用到 ${companies.size} 家字典中没有的企业。可在这里决定是否写入企业字典；“收到首营资料”开关独立记录。",
                fontSize = 13.sp,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                companies.forEach { company ->
                    key(company.name) {
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = company.name,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.onSurface,
                                    )
                                    Text(
                                        text = buildString {
                                            if (company.supplier) append("供货商")
                                            if (company.supplier && company.manufacturer) append(" · ")
                                            if (company.manufacturer) append("生产厂家")
                                        },
                                        fontSize = 11.sp,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    text = "添加到字典",
                                    fontSize = 12.sp,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                                Switch(
                                    checked = addStates[company.name] ?: true,
                                    onCheckedChange = { addStates[company.name] = it },
                                )
                            }
                            if (company.supplier) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = "收到首营资料",
                                            fontSize = 12.sp,
                                            color = colors.onSurfaceVariant,
                                        )
                                        Text(
                                            text = if (receivedStates[company.name] == true) {
                                                "已收到，不写入待收清单"
                                            } else {
                                                "未收到，导入时记入待收清单"
                                            },
                                            fontSize = 10.sp,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                    Switch(
                                        checked = receivedStates[company.name] == true,
                                        onCheckedChange = { receivedStates[company.name] = it },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
