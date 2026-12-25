package com.example.ticketocr.ui.history

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.ticketocr.R
import com.example.ticketocr.ui.components.GlassCircleButton
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.TicketOcrApp
import com.example.ticketocr.data.SearchMatcher
import com.example.ticketocr.ui.scan.ScanResultActivity
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.util.AnimUtil
import com.example.ticketocr.util.TimeFormat
import com.itos.coui.icons.CouiIcons
import com.itos.coui.messageinput.CouiMessageInputAction
import com.itos.coui.messageinput.MessageInputBar
import com.itos.coui.theme.CouiTheme

/**
 * 历史记录全局搜索：进入即聚焦搜索框并弹出输入法，输入实时跨票据 / 表格 / 追溯码匹配；
 * 结果按记录聚合列出，点击条目直达对应结果页并定位高亮命中项。
 */
class SearchActivity : ComponentActivity() {

    private var records by mutableStateOf<List<com.example.ticketocr.data.TicketRecord>>(emptyList())
    private var sessions by mutableStateOf<List<com.example.ticketocr.data.ScanSession>>(emptyList())
    private var submitted by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TicketOcrApp
        records = app.repository.listAll()
        sessions = app.scanRepository.listSessions()

        setContent {
            AppTheme {
                val colors = CouiTheme.colorScheme
                val state = remember { androidx.compose.foundation.text.input.TextFieldState() }
                val hits = remember(submitted, records, sessions) {
                    SearchMatcher.match(records, sessions, submitted)
                }

                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    SearchTopBar(
                        state = state,
                        onSubmit = { submitted = state.text.toString().trim() },
                        onBack = { finish() },
                    )

                    when {
                        submitted.isBlank() -> EmptyGuide(Modifier.weight(1f))
                        hits.isEmpty() -> NoResult(Modifier.weight(1f), submitted)
                        else -> LazyColumn(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 4.dp),
                        ) {
                            itemsIndexed(hits, key = { _, hit -> hit.recordId + hit.type.name }) { index, hit ->
                                SearchRow(
                                    hit = hit,
                                    query = submitted,
                                    showDivider = index < hits.lastIndex,
                                    onClick = { openHit(hit) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun openHit(hit: SearchMatcher.Hit) {
        when (hit.type) {
            SearchMatcher.Type.SCAN -> startActivity(
                Intent(this, ScanResultActivity::class.java)
                    .putExtra(ScanResultActivity.EXTRA_SESSION_ID, hit.recordId)
                    .putExtra(ScanResultActivity.EXTRA_ANCHOR_CODE, hit.anchor),
            )

            SearchMatcher.Type.TICKET, SearchMatcher.Type.TABLE -> startActivity(
                Intent(this, HistoryDetailActivity::class.java)
                    .putExtra(HistoryDetailActivity.EXTRA_ID, hit.recordId)
                    .putExtra(HistoryDetailActivity.EXTRA_ANCHOR, hit.anchor),
            )
        }
        AnimUtil.enterForward(this)
    }

    override fun onBackPressed() {
        super.onBackPressed()
        AnimUtil.exitBack(this)
    }
}

@Composable
private fun SearchTopBar(
    state: androidx.compose.foundation.text.input.TextFieldState,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val backdrop = rememberAppBackdrop()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlassCircleButton(onClick = onBack, size = 40.dp) {
            Icon(
                imageVector = CouiIcons.Filled.Back,
                contentDescription = "返回",
                tint = colors.onSurface,
            )
        }
        MessageInputBar(
            modifier = Modifier.weight(1f),
            state = state,
            onSubmit = onSubmit,
            backdrop = backdrop,
            placeholder = "药品名 / 供货商 / 批号 / 追溯码 / 备注",
            primaryAction = CouiMessageInputAction(
                icon = painterResource(R.drawable.ic_send),
                contentDescription = "搜索",
                onClick = onSubmit,
                enabled = state.text.isNotBlank(),
            ),
        )
    }
}

@Composable
internal fun SearchRow(
    hit: SearchMatcher.Hit,
    query: String,
    showDivider: Boolean,
    onClick: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val thumb = hit.imagePath
            if (thumb != null) {
                AsyncImage(
                    model = thumb,
                    contentDescription = "缩略图",
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp)),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.container),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.accent),
                    )
                }
            }

            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.container)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(hit.type.label, fontSize = 12.sp, color = colors.onSurfaceVariant)
                    }
                    Text(
                        text = TimeFormat.formatDateTime(hit.time),
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        fontSize = 15.sp,
                    )
                }
                Text(
                    text = highlight(hit.snippet, query, colors.accent),
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
                Text(
                    text = "命中字段：${hit.matchLabel}",
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                )
            }

            Icon(
                imageVector = CouiIcons.Filled.Next,
                contentDescription = "查看",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        if (showDivider) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 60.dp, end = 30.dp)
                    .height(1.dp)
                    .background(colors.outlineVariant),
            )
        }
    }
}

@Composable
internal fun EmptyGuide(modifier: Modifier) {
    val colors = CouiTheme.colorScheme
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_search),
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(40.dp),
            )
            Text("输入关键字搜索全部历史记录", fontSize = 14.sp, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun NoResult(modifier: Modifier, query: String) {
    val colors = CouiTheme.colorScheme
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("未找到与「$query」匹配的记录", fontSize = 14.sp, color = colors.onSurfaceVariant)
    }
}

/** 把摘要中与关键字相同的片段染为主色高亮。 */
internal fun highlight(text: String, query: String, accent: androidx.compose.ui.graphics.Color): AnnotatedString {
    val q = query.trim()
    if (q.isEmpty()) return AnnotatedString(text)
    val lowerText = text.lowercase()
    val lowerQ = q.lowercase()
    return buildAnnotatedString {
        var start = 0
        while (true) {
            val idx = lowerText.indexOf(lowerQ, start)
            if (idx < 0) {
                append(text.substring(start))
                break
            }
            append(text.substring(start, idx))
            withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) {
                append(text.substring(idx, idx + lowerQ.length))
            }
            start = idx + lowerQ.length
        }
    }
}
