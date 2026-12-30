package com.nucdroid.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nucdroid.app.ui.theme.BorderGreen
import com.nucdroid.app.ui.theme.NeonGreen
import com.nucdroid.app.ui.theme.SurfaceDark
import com.nucdroid.app.ui.theme.TextPrimary
import com.nucdroid.app.ui.theme.TextSecondary

sealed class MarkdownBlock {
    data class Heading(val text: String) : MarkdownBlock()
    data class Bullet(val text: String) : MarkdownBlock()
    data class Numbered(val number: Int, val text: String) : MarkdownBlock()
    data class Code(val code: String) : MarkdownBlock()
    data class Paragraph(val text: String) : MarkdownBlock()
}

sealed class MarkdownInline {
    data class Text(val text: String) : MarkdownInline()
    data class Bold(val text: String) : MarkdownInline()
    data class Italic(val text: String) : MarkdownInline()
    data class Code(val text: String) : MarkdownInline()
}

/**
 * Parser markdown sederhana tanpa library eksternal: heading ##, **tebal**,
 * *miring*, `kode` inline, bullet "- ", daftar bernomor "1. ", dan blok kode
 * ```. Cukup untuk jawaban analisis AI.
 */
object SimpleMarkdown {

    private val numberedRegex = Regex("^(\\d+)[.)]\\s+(.*)$")

    fun parse(raw: String): List<MarkdownBlock> {
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = mutableListOf<MarkdownBlock>()
        val paragraph = mutableListOf<String>()
        val code = mutableListOf<String>()
        var inCode = false

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                blocks.add(MarkdownBlock.Paragraph(paragraph.joinToString(" ").trim()))
                paragraph.clear()
            }
        }

        lines.forEach { line ->
            val trimmed = line.trim()
            if (inCode) {
                if (trimmed.startsWith("```")) {
                    blocks.add(MarkdownBlock.Code(code.joinToString("\n")))
                    code.clear()
                    inCode = false
                } else {
                    code.add(line)
                }
                return@forEach
            }
            when {
                trimmed.startsWith("```") -> {
                    flushParagraph()
                    inCode = true
                    code.clear()
                }
                trimmed.startsWith("## ") -> {
                    flushParagraph()
                    blocks.add(MarkdownBlock.Heading(trimmed.removePrefix("## ").trim()))
                }
                trimmed.startsWith("# ") -> {
                    flushParagraph()
                    blocks.add(MarkdownBlock.Heading(trimmed.removePrefix("# ").trim()))
                }
                trimmed.startsWith("- ") -> {
                    flushParagraph()
                    blocks.add(MarkdownBlock.Bullet(trimmed.removePrefix("- ").trim()))
                }
                trimmed.startsWith("* ") -> {
                    flushParagraph()
                    blocks.add(MarkdownBlock.Bullet(trimmed.removePrefix("* ").trim()))
                }
                trimmed.startsWith("• ") -> {
                    flushParagraph()
                    blocks.add(MarkdownBlock.Bullet(trimmed.removePrefix("• ").trim()))
                }
                numberedRegex.matches(trimmed) -> {
                    flushParagraph()
                    val match = numberedRegex.matchEntire(trimmed)!!
                    val number = match.groupValues[1].toIntOrNull() ?: 1
                    blocks.add(MarkdownBlock.Numbered(number, match.groupValues[2].trim()))
                }
                trimmed.isEmpty() -> flushParagraph()
                else -> paragraph.add(trimmed)
            }
        }
        if (inCode && code.isNotEmpty()) {
            blocks.add(MarkdownBlock.Code(code.joinToString("\n")))
        }
        flushParagraph()
        return blocks
    }

    /**
     * Inline markdown: **tebal**, *miring*, dan `kode` (backtick dibuang).
     * Penanda yang tidak berpasangan ditampilkan apa adanya.
     */
    fun parseInline(text: String): List<MarkdownInline> {
        val result = mutableListOf<MarkdownInline>()
        val plain = StringBuilder()
        fun flushPlain() {
            if (plain.isNotEmpty()) {
                result.add(MarkdownInline.Text(plain.toString()))
                plain.clear()
            }
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    flushPlain()
                    result.add(MarkdownInline.Code(text.substring(i + 1, end)))
                    i = end + 1
                    continue
                }
            } else if (c == '*' && i + 1 < text.length && text[i + 1] == '*') {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    flushPlain()
                    result.add(MarkdownInline.Bold(text.substring(i + 2, end)))
                    i = end + 2
                    continue
                }
            } else if (c == '*') {
                val end = text.indexOf('*', i + 1)
                if (end > i + 1 && !text[i + 1].isWhitespace() && !text[end - 1].isWhitespace()) {
                    flushPlain()
                    result.add(MarkdownInline.Italic(text.substring(i + 1, end)))
                    i = end + 1
                    continue
                }
            }
            plain.append(c)
            i++
        }
        flushPlain()
        return result
    }

    fun inlineBold(text: String): AnnotatedString {
        return buildAnnotatedString {
            parseInline(text).forEach { part ->
                when (part) {
                    is MarkdownInline.Text -> append(part.text)
                    is MarkdownInline.Bold ->
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part.text) }
                    is MarkdownInline.Italic ->
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(part.text) }
                    is MarkdownInline.Code ->
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                color = NeonGreen,
                                background = SurfaceDark
                            )
                        ) { append(part.text) }
                }
            }
        }
    }
}

@Composable
fun AnalysisMarkdown(
    markdown: String,
    modifier: Modifier = Modifier
) {
    val blocks = remember(markdown) { SimpleMarkdown.parse(markdown) }
    SelectionContainer {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            blocks.forEach { block ->
                when (block) {
                    is MarkdownBlock.Heading -> {
                        Text(
                            text = block.text,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = NeonGreen
                        )
                    }
                    is MarkdownBlock.Bullet -> {
                        Row {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.bodyMedium,
                                color = NeonGreen,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = SimpleMarkdown.inlineBold(block.text),
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary,
                                lineHeight = 21.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    is MarkdownBlock.Numbered -> {
                        Row(modifier = Modifier.padding(start = 4.dp)) {
                            Text(
                                text = "${block.number}.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = NeonGreen,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(24.dp)
                            )
                            Text(
                                text = SimpleMarkdown.inlineBold(block.text),
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary,
                                lineHeight = 21.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    is MarkdownBlock.Code -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = SurfaceDark,
                            border = BorderStroke(1.dp, BorderGreen)
                        ) {
                            Box(
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = block.code,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = TextSecondary,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp
                                    )
                                )
                            }
                        }
                    }
                    is MarkdownBlock.Paragraph -> {
                        Text(
                            text = SimpleMarkdown.inlineBold(block.text),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary,
                            lineHeight = 21.sp
                        )
                    }
                }
            }
        }
    }
}
