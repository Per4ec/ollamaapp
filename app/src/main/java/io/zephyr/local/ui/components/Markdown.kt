package io.zephyr.local.ui.components

import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.CodeBorder
import io.zephyr.local.ui.theme.CodeHeader
import io.zephyr.local.ui.theme.CodeSurface
import io.zephyr.local.ui.theme.CodeText
import io.zephyr.local.ui.theme.InlineCodeBg
import io.zephyr.local.ui.theme.LinkColor
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import kotlinx.coroutines.delay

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
        val lang = if (lineEnd < 0) "" else source.substring(start + 3, lineEnd).trim().lowercase()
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

private fun isPreviewable(lang: String, code: String): Boolean {
    val l = lang.lowercase()
    if (l == "html" || l == "htm" || l == "svg" || l == "xhtml") return true
    val trimmed = code.trimStart()
    return trimmed.startsWith("<!DOCTYPE html", ignoreCase = true) ||
        trimmed.startsWith("<html", ignoreCase = true) ||
        trimmed.startsWith("<svg", ignoreCase = true)
}

@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = TextPrimary,
    onOpenArtifact: ((Artifact) -> Unit)? = null
) {
    val parts = remember(text) { splitFences(text) }
    Column(modifier.fillMaxWidth()) {
        parts.forEachIndexed { i, part ->
            if (part.code) {
                CodeBlock(part.lang, part.text, onOpenArtifact)
                if (i != parts.lastIndex) Spacer(Modifier.height(10.dp))
            } else {
                val uriHandler = LocalUriHandler.current
                val annotated = remember(part.text, color) { inline(part.text, color) }
                val layoutResult = remember { mutableStateOf<TextLayoutResult?>(null) }
                Text(
                    text = annotated,
                    style = MaterialTheme.typography.bodyLarge,
                    color = color,
                    onTextLayout = { layoutResult.value = it },
                    modifier = Modifier.pointerInput(annotated) {
                        detectTapGestures { pos ->
                            val layout = layoutResult.value ?: return@detectTapGestures
                            val offset = layout.getOffsetForPosition(pos)
                            annotated.getStringAnnotations("URL", offset, offset)
                                .firstOrNull()
                                ?.let { runCatching { uriHandler.openUri(it.item) } }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun CodeBlock(lang: String, code: String, onOpenArtifact: ((Artifact) -> Unit)?) {
    val shape = RoundedCornerShape(14.dp)
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1400)
            copied = false
        }
    }
    val cleanCode = code.trimEnd()
    val previewable = isPreviewable(lang, cleanCode)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CodeSurface)
            .border(1.dp, CodeBorder, shape)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(CodeHeader)
                .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                lang.ifBlank { "code" },
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.weight(1f))
            if (onOpenArtifact != null && previewable) {
                Text(
                    "Открыть",
                    style = MaterialTheme.typography.labelSmall,
                    color = Accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .appleClickable(glowColor = Accent, grow = 2.dp) {
                            onOpenArtifact(
                                Artifact(
                                    title = when (lang) {
                                        "svg" -> "SVG-артефакт"
                                        "html", "htm", "xhtml" -> "HTML-артефакт"
                                        else -> "Артефакт"
                                    },
                                    language = lang.ifBlank { if (cleanCode.trimStart().startsWith("<svg")) "svg" else "html" },
                                    code = cleanCode
                                )
                            )
                        }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                )
                Spacer(Modifier.width(4.dp))
            }
            if (copied) {
                Text(
                    "Скопировано",
                    style = MaterialTheme.typography.labelSmall,
                    color = Accent,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .pointerInput(cleanCode) {
                    detectTapGestures(onTap = {
                        clipboard.setText(AnnotatedString(cleanCode))
                        copied = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    })
                }
                .padding(12.dp)
        ) {
            Text(
                text = cleanCode,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = CodeText
            )
        }
    }
}

private fun inline(source: String, color: Color): AnnotatedString {
    return run {
        buildAnnotatedString {
            var i = 0
            val text = source.replace(Regex("(?m)^#{1,4}\\s*"), "")
            while (i < text.length) {
                when {
                    text.startsWith("**", i) -> {
                        val end = text.indexOf("**", i + 2)
                        if (end > i + 2) {
                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = color)) {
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
                                    background = InlineCodeBg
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
                            val label = text.substring(i + 1, close)
                            val url = text.substring(close + 2, end).trim()
                            if (url.startsWith("http://") || url.startsWith("https://")) {
                                val start = length
                                withStyle(SpanStyle(color = LinkColor, fontWeight = FontWeight.Medium)) {
                                    append(label)
                                }
                                addStringAnnotation("URL", url, start, length)
                            } else {
                                append(text.substring(i + 1, end + 1))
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
    }
}
