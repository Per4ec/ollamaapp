package io.zephyr.local.ui.components

import io.zephyr.local.ui.theme.Accent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.zephyr.local.ui.theme.CodeSurface
import io.zephyr.local.ui.theme.CodeText
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.PanelHigh
import io.zephyr.local.ui.theme.StrokeStrong
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import io.zephyr.local.ui.theme.wash
import kotlinx.coroutines.delay

/** One code artifact rendered from a fenced block in an assistant message. */
data class Artifact(
    val title: String,
    val language: String,
    val code: String
)

private fun artifactHtml(artifact: Artifact): String {
    val lang = artifact.language.lowercase()
    val code = artifact.code
    return when {
        lang == "svg" || (lang !in setOf("html", "htm", "xhtml") && code.trimStart().startsWith("<svg", ignoreCase = true)) -> {
            """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
               |<style>html,body{margin:0;height:100%;background:#0c0c0c;display:flex;align-items:center;justify-content:center;overflow:hidden}svg{max-width:100%;max-height:100%}</style>
               |</head><body>$code</body></html>""".trimMargin()
        }
        else -> {
            if (code.contains("<html", ignoreCase = true) || code.contains("<!DOCTYPE", ignoreCase = true)) code
            else """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1"></head><body>$code</body></html>"""
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ArtifactDialog(artifact: Artifact?, onDismiss: () -> Unit) {
    if (artifact == null) return
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    var copied by remember(artifact) { mutableStateOf(false) }
    var showPreview by remember(artifact) { mutableStateOf(true) }
    val previewable = artifact.language.lowercase() in setOf("html", "htm", "xhtml", "svg") ||
        artifact.code.trimStart().startsWith("<svg", ignoreCase = true) ||
        artifact.code.trimStart().startsWith("<html", ignoreCase = true) ||
        artifact.code.trimStart().startsWith("<!DOCTYPE", ignoreCase = true)
    LaunchedEffect(copied) {
        if (copied) {
            delay(1400)
            copied = false
        }
    }
    var webView by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { webView?.stopLoading() }
            runCatching { webView?.destroy() }
            webView = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Ink)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        artifact.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        maxLines = 1
                    )
                    Text(
                        artifact.language.ifBlank { "code" } + " · ${artifact.code.length} симв.",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = TextTertiary
                    )
                }
                if (previewable) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Panel)
                            .border(1.dp, StrokeStrong.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                    ) {
                        listOf(true to "Просмотр", false to "Код").forEach { (preview, label) ->
                            val active = showPreview == preview
                            Text(
                                label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) TextPrimary else TextSecondary,
                                modifier = Modifier
                                    .background(if (active) PanelHigh else Color.Transparent)
                                    .appleClickable(glowColor = Accent, grow = 2.dp) { showPreview = preview }
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                }
                if (copied) {
                    Text(
                        "Скопировано",
                        style = MaterialTheme.typography.labelSmall,
                        color = Accent,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    "✕",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .appleClickable(glowColor = Accent, grow = 2.dp, onClick = onDismiss)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            if (previewable && showPreview) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(CodeSurface)
                        .border(1.dp, StrokeStrong.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.loadWithOverviewMode = true
                                settings.useWideViewPort = true
                                // Artifacts are self-contained: block remote loads.
                                runCatching { settings.blockNetworkLoads = true }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                        val url = request?.url?.toString().orEmpty()
                                        return !url.startsWith("about:") && !url.startsWith("data:")
                                    }

                                    @Deprecated("Deprecated in Java")
                                    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                                        return url == null || (!url.startsWith("about:") && !url.startsWith("data:"))
                                    }
                                }
                                loadDataWithBaseURL(null, artifactHtml(artifact), "text/html", "utf-8", null)
                                webView = this
                            }
                        }
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(CodeSurface)
                        .border(1.dp, StrokeStrong.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .pointerInput(artifact.code) {
                            detectTapGestures(onTap = {
                                clipboard.setText(AnnotatedString(artifact.code))
                                copied = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            })
                        }
                        .padding(14.dp)
                ) {
                    Text(
                        artifact.code,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        color = CodeText
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.End
            ) {
                Text(
                    "Закрыть",
                    style = MaterialTheme.typography.labelLarge,
                    color = TextPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(wash(0.07f))
                        .appleClickable(glowColor = Accent, grow = 2.dp, onClick = onDismiss)
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                )
            }
        }
    }
}
