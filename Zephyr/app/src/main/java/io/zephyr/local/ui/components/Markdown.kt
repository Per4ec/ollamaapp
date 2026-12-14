package io.zephyr.local.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.PanelHigh
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary

private data class Segment(val text: String, val code: Boolean, val lang: String)

private fun splitFences(source: String): List<Segment> {
    val result = mutableListOf<Segment>()
    var index = 0
    while (index < source.length) {
        val start = source.indexOf("```", index)
        if (start < 0) {
            result += Segment(source.substring(index), false, "")
            break
        }
        if (start > index) result += Segment(source.substring(index, start), false, "")
        val lineEnd = source.indexOf('\n', start)
        val bodyStart = if (lineEnd < 0) source.length else lineEnd + 1
        val lang = if (lineEnd < 0) "" else source.substring(start + 3, lineEnd).trim()
        val end = source.indexOf("```", bodyStart)
        if (end < 0) {
            result += Segment(source.substring(bodyStart), true, lang)
            break
        }
        result += Segment(source.substring(bodyStart, end), true, lang)
        index = end + 3
    }
    return result.filter { it.code || it.text.isNotBlank() }
}

@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = TextPrimary
) {
    val parts = remember(text) { splitFences(text) }
    Column(modifier.fillMaxWidth()) {
        parts.forEachIndexed { i, part ->
            if (part.code) {
                CodeBlock(part.lang, part.text)
                if (i != parts.lastIndex) Spacer(Modifier.height(10.dp))
            } else {
                Text(
                    text = remember(part.text, color) { inline(part.text, color) },
                    style = MaterialTheme.typography.bodyLarge,
                    color = color
                )
            }
        }
    }
}

@Composable
private fun CodeBlock(lang: String, code: String) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xFF090C0F))
            .border(1.dp, Color.White.copy(alpha = 0.07f), shape)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(Color.White.copy(alpha = 0.03f))
                .padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                lang.ifBlank { "code" },
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.weight(1f))
            Text("•••", style = MaterialTheme.typography.labelSmall, color = Color(0xFF4A535E))
        }
        Text(
            text = code.trimEnd(),
            fontFamily = FontFamily.Monospace,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            color = Color(0xFFD6E2EA),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(11.dp)
        )
    }
}

private fun inline(source: String, color: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    val text = source.replace(Regex("(?m)^#{1,4}\\s*"), "")
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = Color.White)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append("**")
                    i += 2
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            color = Accent,
                            background = Color(0xFF12211E)
                        )
                    ) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append('`')
                    i++
                }
            }
            text.startsWith("*", i) || text.startsWith("_", i) -> {
                val marker = text[i]
                val end = text.indexOf(marker, i + 1)
                if (end > i + 1 && !text.substring(i + 1, end).contains('\n')) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = color)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(marker)
                    i++
                }
            }
            text.startsWith("[", i) -> {
                val close = text.indexOf("](", i)
                val end = if (close > 0) text.indexOf(')', close + 2) else -1
                if (close > 0 && end > close) {
                    withStyle(SpanStyle(color = Color(0xFF7CC4FF))) {
                        append(text.substring(i + 1, close))
                    }
                    i = end + 1
                } else {
                    append('[')
                    i++
                }
            }
            else -> {
                append(text[i])
                i++
            }
        }
    }
}
