package com.example.ticketocr.ui.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.ticketocr.library.LibraryEntry
import com.example.ticketocr.library.LibrarySub
import com.example.ticketocr.library.LibraryText
import com.example.ticketocr.ui.components.SecondaryCapsuleButton
import com.itos.coui.theme.CouiTheme

/** 源数据标注红（#FFFF5D5D）。 */
private val MarkRed = Color(0xFFFF5D5D)

/** 卡片容器：统一圆角、卡片底色与内边距。 */
@Composable
private fun EntryCard(content: @Composable () -> Unit) {
    val colors = CouiTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.card)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        content()
    }
}

/** 条目卡片：按类型分发到对应渲染；主条目下方内嵌可点击的附方 / 附药子卡。 */
@Composable
fun LibraryEntryCard(
    entry: LibraryEntry,
    onViewed: (LibraryEntry) -> Unit,
    onOpenSub: ((LibrarySub) -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
) {
    val colors = CouiTheme.colorScheme
    EntryCard {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    entry.title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                if (entry.alias.isNotBlank()) {
                    Text(
                        "别名：${entry.alias}",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
                if (entry.categoryLabel.isNotBlank()) {
                    Text(
                        entry.categoryLabel,
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            // 次数标签与编辑钮整体与标题首行中线对齐；只给最小高度，不固定高度，
            // 系统字体放大后标签文本不会被裁掉下半部分。
            Row(
                Modifier.heightIn(min = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                FrequencyChip(entry.frequency)
                if (onEdit != null) {
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onEdit() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = androidx.compose.ui.res.painterResource(com.example.ticketocr.R.drawable.ic_edit),
                            contentDescription = "编辑",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
        }

        if (entry.summary.isNotBlank() && entry.kind == LibraryEntry.KIND_HERB) {
            Text(
                cleanMarkdown(LibraryText.stripMarkup(entry.summary)),
                fontSize = 15.sp,
                color = colors.onSurface,
            )
        }

        when (entry.kind) {
            LibraryEntry.KIND_POINT -> PointBody(entry)
            else -> GenericBody(entry)
        }

        // 主条目内嵌附方 / 附药子卡；子条目本身也可被单独检索到。
        if (entry.subs.isNotEmpty() && onOpenSub != null) {
            SubList(subs = entry.subs, onOpenSub = onOpenSub)
        }
    }
}

@Composable
private fun SubList(subs: List<LibrarySub>, onOpenSub: (LibrarySub) -> Unit) {
    val colors = CouiTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (subs.firstOrNull()?.let { it.title.isNotBlank() } == true) "附方 / 附药" else "",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurfaceVariant,
        )
        subs.forEach { sub ->
            Column(
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.container)
                    .clickable { onOpenSub(sub) }
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(sub.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                    if (sub.source.isNotBlank()) {
                        Text(sub.source, fontSize = 13.sp, color = colors.onSurfaceVariant)
                    }
                }
                if (sub.text.isNotBlank()) {
                    Text(
                        cleanMarkdown(LibraryText.stripMarkup(sub.text)),
                        fontSize = 14.sp,
                        color = colors.onSurfaceVariant,
                        lineHeight = 19.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun FrequencyChip(frequency: Int) {
    val colors = CouiTheme.colorScheme
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(colors.container)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            "搜 $frequency 次",
            fontSize = 12.sp,
            color = colors.onSurfaceVariant,
        )
    }
}

/** 中药 / 方剂正文段落；方剂方歌、中药功效提到最前，与摘要重复的段落去重。 */
@Composable
private fun GenericBody(entry: LibraryEntry) {
    val priorityLabel = when (entry.kind) {
        LibraryEntry.KIND_FORMULA -> "方歌"
        LibraryEntry.KIND_HERB -> "功效"
        else -> ""
    }
    val sections = remember(entry.sections, priorityLabel) {
        entry.sections.sortedByDescending { it.label == priorityLabel }
    }
    sections.forEach { section ->
        // 中药正文功效段与顶部摘要重复时去重；方剂方歌置顶，其余段落正常展示。
        if (entry.kind == LibraryEntry.KIND_HERB &&
            LibraryText.duplicatesSummary(section.label, section.text, entry.summary)
        ) return@forEach
        // 附药 / 附方子条目：说明文本不再套「附药 / 附方」关系标签重复展示。
        val shownLabel = if (entry.parentTitle.isNotBlank()) "" else section.label
        SectionBlock(label = shownLabel, text = section.text)
    }
}

/** 穴位正文：定位段置顶并带展开配图；其余段落常规展示；底部复制全文并提示。 */
@Composable
private fun PointBody(entry: LibraryEntry) {
    val colors = CouiTheme.colorScheme
    val context = androidx.compose.ui.platform.LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val locate = entry.sections.firstOrNull { it.label == "定位" }
    val rest = entry.sections.filterNot { it.label == "定位" }
    // 用户自选的多张定位图优先；没有设置时回退内置 assets 定位图。
    val imageModels = remember(entry.images, entry.image) {
        if (entry.images.isNotEmpty()) {
            entry.images.map { java.io.File(it) }
        } else {
            entry.image?.takeIf { it.isNotBlank() }
                ?.let { listOf("file:///android_asset/library/points/$it") }
                .orEmpty()
        }
    }

    locate?.let { section ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "【${section.label}】",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                Text(
                    cleanMarkdown(LibraryText.stripMarkup(section.text)),
                    fontSize = 14.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                com.example.ticketocr.ui.components.ChevronIcon(
                    expanded = expanded,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            AnimatedVisibility(
                visible = expanded && imageModels.isNotEmpty(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    imageModels.forEachIndexed { index, model ->
                        AsyncImage(
                            model = model,
                            contentDescription = "${entry.title}定位图 ${index + 1}",
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.container),
                            contentScale = androidx.compose.ui.layout.ContentScale.FillWidth,
                        )
                    }
                }
            }
        }
    }
    rest.forEach { section ->
        SectionBlock(label = section.label, text = section.text)
    }

    val clipboard = LocalClipboardManager.current
    SecondaryCapsuleButton(
        text = "复制全文",
        onClick = {
            clipboard.setText(AnnotatedString(fullText(entry)))
            android.widget.Toast.makeText(context, "已复制全文", android.widget.Toast.LENGTH_SHORT).show()
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SectionBlock(label: String, text: String) {
    val colors = CouiTheme.colorScheme
    if (text.isBlank()) return
    val paragraphs = cleanMarkdown(text).lineSequence().filter { it.isNotEmpty() }.toList()
    val red = LibraryText.RED_LABELS.contains(label)
    Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
        if (label.isNotBlank()) {
            Text(
                "【$label】",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (red) MarkRed else colors.onSurface,
            )
        }
        paragraphs.forEach { para ->
            Text(
                richText(para, red),
                fontSize = 14.sp,
                lineHeight = 19.sp,
                color = if (red) MarkRed else colors.onSurfaceVariant,
            )
        }
    }
}

/** 解析内联红标记〖R〗…〖/R〗；forceRed 时整段标红；任何未配对的残留标记符号不写入文本。 */
private fun richText(raw: String, forceRed: Boolean): AnnotatedString = buildAnnotatedString {
    if (forceRed) {
        withStyle(SpanStyle(color = MarkRed)) { append(LibraryText.stripMarkup(raw)) }
        return@buildAnnotatedString
    }
    var i = 0
    var red = false
    val buf = StringBuilder()
    fun flush() {
        if (buf.isNotEmpty()) {
            if (red) withStyle(SpanStyle(color = MarkRed)) { append(buf) } else append(buf)
            buf.clear()
        }
    }
    while (i < raw.length) {
        when {
            raw.startsWith("〖R〗", i) -> { flush(); red = true; i += 4 }
            raw.startsWith("〖/R〗", i) -> { flush(); red = false; i += 5 }
            else -> { buf.append(raw[i]); i++ }
        }
    }
    flush()
}

/** 拼接条目全文，供复制使用；摘要/亮点段落与正文重复时只保留正文一次。 */
private fun fullText(entry: LibraryEntry): String = buildList {
    add(entry.title)
    if (entry.categoryLabel.isNotBlank()) add(entry.categoryLabel)

    val bodySections = entry.sections.mapNotNull { section ->
        val text = cleanMarkdown(LibraryText.stripMarkup(section.text))
        if (text.isBlank()) null else section to text
    }
    val bodyParagraphKeys = bodySections
        .flatMap { (_, text) -> text.lineSequence().map { LibraryText.dedupeKey(it) } }
        .filter { it.isNotEmpty() }
        .toSet()
    // 摘要（中药功效 / 方剂功用 / 穴位定位）往往只是正文某段的一部分（例如穴位定位段
    // 先是一句摘要、随后还有「简便定位法」），按段落/包含关系判断重复，不能只比整段。
    val summary = cleanMarkdown(LibraryText.stripMarkup(entry.summary))
    val summaryKey = LibraryText.dedupeKey(summary)
    if (summary.isNotBlank() &&
        summaryKey !in bodyParagraphKeys &&
        bodySections.none { (_, text) -> LibraryText.dedupeKey(text).contains(summaryKey) }
    ) {
        add(summary)
    }
    // 正文逐段去重：同一段文字在多个章节 / 摘要中只保留首次出现（带标签的正文优先）。
    val seen = mutableSetOf<String>()
    bodySections.forEach { (section, text) ->
        val paragraphs = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { line ->
                val key = LibraryText.dedupeKey(line)
                key.isNotEmpty() && seen.add(key)
            }
            .toList()
        if (paragraphs.isNotEmpty()) {
            val joined = paragraphs.joinToString("\n")
            add(if (section.label.isNotBlank()) "【${section.label}】$joined" else joined)
        }
    }
}.joinToString("\n")

/** 清洗 markdown 残留：加粗星号、表格分隔行；管道符替换为分隔空格。 */
internal fun cleanMarkdown(raw: String): String {
    return raw.lineSequence()
        .filterNot { it.matches(Regex("^\\|[\\s:|-]+\\|?$")) }
        .map { line ->
            line.replace("**", "")
                .replace("|", "  ")
                .trim()
        }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
}
