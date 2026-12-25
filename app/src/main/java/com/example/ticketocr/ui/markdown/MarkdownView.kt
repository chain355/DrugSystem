package com.example.ticketocr.ui.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.theme.CouiColorScheme
import com.itos.coui.theme.CouiTheme

/**
 * 轻量 Markdown 渲染：支持标题、段落、引用、列表与表格。
 * 仅覆盖本应用生成的 Markdown 子集，便于在结果页与历史详情页复用。
 */
@Composable
fun MarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { parse(markdown) }
    val colors = CouiTheme.colorScheme

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is Block.H1 -> Text(
                    text = block.text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                )
                is Block.H2 -> Text(
                    text = block.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                is Block.Para -> Text(
                    text = block.text,
                    fontSize = 14.sp,
                    color = colors.onSurface,
                )
                is Block.Quote -> Text(
                    text = block.text,
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant,
                )
                is Block.Bullet -> Text(
                    text = "• ${block.text}",
                    fontSize = 14.sp,
                    color = colors.onSurface,
                )
                is Block.Table -> TableBlock(block)
            }
        }
    }
}

@Composable
private fun TableBlock(table: Block.Table) {
    val colors = CouiTheme.colorScheme
    val columns = table.header.size.coerceAtLeast(table.rows.maxOfOrNull { it.size } ?: 0)

    // 表格限制在屏宽内：列宽按权重均分，单元格内容自动换行，不再横向滚动。
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(12.dp))
            .background(colors.card),
    ) {
        Row(Modifier.fillMaxWidth()) {
            table.header.forEach { cell ->
                TableCell(cell, true, colors, Modifier.weight(1f))
            }
            repeat(columns - table.header.size) {
                TableCell("", true, colors, Modifier.weight(1f))
            }
        }
        table.rows.forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                repeat(columns) { i ->
                    TableCell(row.getOrElse(i) { "" }, false, colors, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun TableCell(
    text: String,
    header: Boolean,
    colors: CouiColorScheme,
    modifier: Modifier,
) {
    Text(
        text = text,
        modifier = modifier
            .background(if (header) colors.container else colors.card)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        fontSize = 12.sp,
        fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
        color = colors.onSurface,
        textAlign = if (header) androidx.compose.ui.text.style.TextAlign.Center
        else androidx.compose.ui.text.style.TextAlign.Start,
        softWrap = true,
        overflow = TextOverflow.Clip,
        lineHeight = 16.sp,
    )
}

private sealed class Block {
    data class H1(val text: String) : Block()
    data class H2(val text: String) : Block()
    data class Para(val text: String) : Block()
    data class Quote(val text: String) : Block()
    data class Bullet(val text: String) : Block()
    data class Table(val header: List<String>, val rows: List<List<String>>) : Block()
}

private fun parse(markdown: String): List<Block> {
    val lines = markdown.lines()
    val blocks = mutableListOf<Block>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        when {
            line.isBlank() -> i++
            line.startsWith("# ") -> blocks.add(Block.H1(line.removePrefix("# ").trim()))
            line.startsWith("## ") -> blocks.add(Block.H2(line.removePrefix("## ").trim()))
            line.startsWith("> ") -> blocks.add(Block.Quote(line.removePrefix("> ").trim()))
            line.startsWith("- ") -> blocks.add(Block.Bullet(line.removePrefix("- ").trim()))
            line.contains("|") && i + 1 < lines.size && isSeparator(lines[i + 1]) -> {
                val header = splitRow(line)
                val rows = mutableListOf<List<String>>()
                var j = i + 2
                while (j < lines.size && lines[j].contains("|")) {
                    rows.add(splitRow(lines[j]))
                    j++
                }
                blocks.add(Block.Table(header, rows))
                i = j
                continue
            }
            else -> blocks.add(Block.Para(line.trim()))
        }
        i++
    }
    return blocks
}

private fun isSeparator(line: String): Boolean =
    line.trim().removePrefix("|").removeSuffix("|")
        .split("|").all { it.trim().matches(Regex("^:?-{2,}:?$")) }

private fun splitRow(line: String): List<String> =
    line.trim().removePrefix("|").removeSuffix("|")
        .split("|").map { it.trim().replace("\\|", "|") }
