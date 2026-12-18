package io.zephyr.local.ui

import io.zephyr.local.ui.components.appleClickable
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.zephyr.local.LumenApp
import io.zephyr.local.data.Exports
import io.zephyr.local.data.Folders
import io.zephyr.local.data.Workspace
import io.zephyr.local.data.formatBytes
import io.zephyr.local.ui.components.GlassPanel
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.ErrorText
import io.zephyr.local.ui.theme.AccentInk
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.PanelHigh
import io.zephyr.local.ui.theme.wash
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Linux file browser over the rootfs. It reads the physical tree directly, so
 * no proot process is started. /workspace is the only writable folder; every
 * other Linux folder opens read-only. New files created by the model appear
 * within a second thanks to the 1 s directory poll.
 */
@Composable
fun ToolsScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val app = context.applicationContext as LumenApp
    val prefs = app.container.prefs
    val scope = rememberCoroutineScope()

    var current by remember { mutableStateOf(Folders.GUEST_WORKSPACE) }
    var entries by remember { mutableStateOf<List<Workspace.Entry>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var preview by remember { mutableStateOf<Workspace.Entry?>(null) }
    var confirmDelete by remember { mutableStateOf<List<Workspace.Entry>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var exported by remember {
        mutableStateOf<Exports.ExportResult?>(null)
    }
    val openedAt = remember { System.currentTimeMillis() }

    LaunchedEffect(current) {
        while (true) {
            val list = withContext(Dispatchers.IO) { Workspace.list(context, current) }
            if (list != entries) entries = list
            delay(1000)
        }
    }

    LaunchedEffect(message) {
        if (message != null) {
            prefs.toolsLastSeenStamp = System.currentTimeMillis()
            delay(3200)
            message = null
        }
    }

    /** Exports one entry (folder -> zip) and reports it. */
    fun download(items: List<Workspace.Entry>) {
        if (items.isEmpty() || busy) return
        busy = true
        scope.launch {
            val results = withContext(Dispatchers.IO) {
                items.mapNotNull { entry ->
                    runCatching {
                        val file = Workspace.resolve(context, entry.guestPath)
                            ?: return@runCatching null
                        if (entry.isDir) Exports.exportFolderZip(context, file)
                        else Exports.exportFile(context, file, entry.name)
                    }.getOrNull()
                }
            }
            busy = false
            if (results.isEmpty()) {
                message = "Не удалось сохранить файл"
            } else {
                exported = results.last()
                message = if (results.size == 1) {
                    "Сохранено в Загрузки/Lumen"
                } else {
                    "Сохранено файлов: ${results.size} · Загрузки/Lumen"
                }
            }
        }
    }

    fun delete(items: List<Workspace.Entry>) {
        if (items.isEmpty() || busy) return
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                items.count { entry ->
                    if (!entry.isWorkspace) return@count false
                    val file = Workspace.resolve(context, entry.guestPath) ?: return@count false
                    // Never delete /workspace itself.
                    if (entry.guestPath == Folders.GUEST_WORKSPACE) return@count false
                    runCatching { file.deleteRecursively() }.getOrDefault(false)
                }
            }
            busy = false
            selected = emptySet()
            message = if (ok > 0) "Удалено: $ok" else "Не удалось удалить"
            entries = withContext(Dispatchers.IO) { Workspace.list(context, current) }
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(io.zephyr.local.ui.theme.Ink)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(Modifier.fillMaxSize()) {
            ToolsHeader(
                current = current,
                writable = Workspace.isWritableGuest(current),
                onBack = {
                    if (current == Folders.GUEST_WORKSPACE || current == Workspace.ROOT) onClose()
                    else current = parentOf(current)
                },
                onRoot = { current = Workspace.ROOT },
                onClose = onClose
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val crumbs = Workspace.crumbs(current)
                crumbs.forEachIndexed { index, crumb ->
                    if (index > 0) {
                        Text(
                            "›",
                            color = TextTertiary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )
                    }
                    Text(
                        text = crumb.label,
                        color = if (index == crumbs.lastIndex) TextPrimary else TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = if (index == crumbs.lastIndex) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .appleClickable {
                                selected = emptySet()
                                current = crumb.guestPath
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }

            if (selected.isNotEmpty()) {
                SelectionBar(
                    count = selected.size,
                    canDelete = selected.all { Workspace.isWritableGuest(it) } &&
                        selected.none { it == Folders.GUEST_WORKSPACE },
                    busy = busy,
                    onDownload = { download(entries.filter { it.guestPath in selected }) },
                    onDelete = { confirmDelete = entries.filter { it.guestPath in selected } },
                    onClear = { selected = emptySet() }
                )
            }

            if (entries.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 36.dp)
                    ) {
                        Text(
                            if (Workspace.isWritableGuest(current)) "Пока пусто" else "Папка пуста",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextSecondary
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Попроси модель создать файл в /workspace — он появится здесь автоматически.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextTertiary,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(entries, key = { it.guestPath }) { entry ->
                        val isSelected = entry.guestPath in selected
                        val isNew = entry.modified > openedAt - 8000
                        EntryRow(
                            entry = entry,
                            selected = isSelected,
                            fresh = isNew,
                            onTap = {
                                if (selected.isNotEmpty()) {
                                    selected = toggle(selected, entry.guestPath)
                                } else if (entry.isDir) {
                                    selected = emptySet()
                                    current = entry.guestPath
                                } else {
                                    preview = entry
                                }
                            },
                            onLongPress = {
                                selected = toggle(selected, entry.guestPath)
                            }
                        )
                    }
                }
            }
        }

        if (busy) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Сохраняю…",
                    style = MaterialTheme.typography.labelLarge,
                    color = TextPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(PanelHigh)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }

        message?.let { text ->
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = 28.dp),
                contentAlignment = Alignment.BottomCenter
            ) {
                Row(
                    Modifier
                        .padding(horizontal = 18.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Panel)
                        .border(1.dp, wash(0.08f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    if (exported != null && text.startsWith("Сохранено")) {
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "Открыть",
                            style = MaterialTheme.typography.labelLarge,
                            color = Accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .appleClickable {
                                    exported?.let { r ->
                                        Exports.openExported(context, r.uri, Exports.mimeOf(r.displayName))
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }

    preview?.let { entry ->
        FilePreviewSheet(
            entry = entry,
            onClose = { preview = null },
            onDownload = {
                download(listOf(entry))
                preview = null
            }
        )
    }

    confirmDelete?.let { items ->
        ConfirmDialog(
            title = if (items.size == 1) "Удалить «${items.first().name}»?" else "Удалить файлов: ${items.size}?",
            body = "Действие необратимо. Восстановить файлы не получится.",
            confirm = "Удалить",
            onConfirm = {
                confirmDelete = null
                delete(items)
            },
            onDismiss = { confirmDelete = null }
        )
    }
}

private fun parentOf(path: String): String {
    val p = Workspace.normalize(path)
    val cut = p.trimEnd('/').substringBeforeLast('/', "")
    return if (cut.isBlank()) Workspace.ROOT else cut
}

private fun toggle(set: Set<String>, path: String): Set<String> =
    if (path in set) set - path else set + path

@Composable
private fun ToolsHeader(
    current: String,
    writable: Boolean,
    onBack: () -> Unit,
    onRoot: () -> Unit,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(wash(0.06f))
                .appleClickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.ArrowBack,
                contentDescription = "Назад",
                tint = TextSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Инструменты", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text(
                if (writable) "Файлы модели · /workspace" else "Только просмотр",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary
            )
        }
        Text(
            "Linux /",
            style = MaterialTheme.typography.labelLarge,
            color = TextSecondary,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(wash(0.05f))
                .appleClickable(onClick = onRoot)
                .padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun SelectionBar(
    count: Int,
    canDelete: Boolean,
    busy: Boolean,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    onClear: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(PanelHigh)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Выбрано: $count", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
        Spacer(Modifier.weight(1f))
        Text(
            "Скачать",
            style = MaterialTheme.typography.labelLarge,
            color = Accent,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .appleClickable(enabled = !busy, onClick = onDownload)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
        if (canDelete) {
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.Filled.Delete,
                contentDescription = "Удалить",
                tint = ErrorText,
                modifier = Modifier
                    .clip(CircleShape)
                    .appleClickable(enabled = !busy, onClick = onDelete)
                    .padding(6.dp)
                    .size(18.dp)
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            "Отмена",
            style = MaterialTheme.typography.labelLarge,
            color = TextTertiary,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .appleClickable(onClick = onClear)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun EntryRow(
    entry: Workspace.Entry,
    selected: Boolean,
    fresh: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                when {
                    selected -> Accent.copy(alpha = 0.12f)
                    fresh -> Accent.copy(alpha = 0.06f)
                    else -> Color.Transparent
                }
            )
            .then(
                if (selected) Modifier.border(1.dp, Accent.copy(alpha = 0.35f), shape) else Modifier
            )
            .pointerInput(entry.guestPath) {
                detectTapGestures(onTap = { onTap() }, onLongPress = { onLongPress() })
            }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EntryGlyph(entry)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (entry.broken) TextTertiary else TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (entry.isSymlink) {
                    Spacer(Modifier.width(6.dp))
                    Text("↗", color = TextTertiary, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                buildString {
                    if (entry.isDir) append("папка") else append(formatBytes(entry.size))
                    if (entry.modified > 0) {
                        append(" · ")
                        append(SimpleDateFormat("dd.MM HH:mm", Locale("ru")).format(Date(entry.modified)))
                    }
                    if (entry.broken) append(" · ссылка недоступна")
                },
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary
            )
        }
        if (entry.isDir) {
            Text("›", color = TextTertiary, fontSize = 18.sp)
        }
    }
}

@Composable
private fun EntryGlyph(entry: Workspace.Entry) {
    Canvas(Modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 1.5.dp.toPx()
        if (entry.isDir) {
            val path = Path().apply {
                moveTo(w * 0.08f, h * 0.26f)
                lineTo(w * 0.40f, h * 0.26f)
                lineTo(w * 0.48f, h * 0.36f)
                lineTo(w * 0.92f, h * 0.36f)
                lineTo(w * 0.92f, h * 0.80f)
                lineTo(w * 0.08f, h * 0.80f)
                close()
            }
            drawPath(path, Accent.copy(alpha = 0.78f), style = Stroke(stroke))
        } else {
            drawRoundRect(
                color = Accent.copy(alpha = 0.66f),
                topLeft = Offset(w * 0.18f, h * 0.10f),
                size = Size(w * 0.64f, h * 0.80f),
                cornerRadius = CornerRadius(2.dp.toPx()),
                style = Stroke(stroke)
            )
            drawLine(
                color = Accent.copy(alpha = 0.35f),
                start = Offset(w * 0.30f, h * 0.40f),
                end = Offset(w * 0.70f, h * 0.40f),
                strokeWidth = stroke
            )
            drawLine(
                color = Accent.copy(alpha = 0.25f),
                start = Offset(w * 0.30f, h * 0.56f),
                end = Offset(w * 0.62f, h * 0.56f),
                strokeWidth = stroke
            )
        }
    }
}

@Composable
private fun FilePreviewSheet(
    entry: Workspace.Entry,
    onClose: () -> Unit,
    onDownload: () -> Unit
) {
    val context = LocalContext.current
    val file = remember(entry.guestPath) { Workspace.resolve(context, entry.guestPath) }
    val isImage = Exports.mimeOf(entry.name).startsWith("image/")
    val text by produceState<String?>(initialValue = null, entry.guestPath) {
        value = withContext(Dispatchers.IO) {
            if (file != null && !isImage) Workspace.readText(file) else null
        }
    }
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, entry.guestPath) {
        value = withContext(Dispatchers.IO) {
            if (file != null && isImage) decodePreview(file) else null
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(top = 72.dp)
                .padding(horizontal = 10.dp)
                .padding(bottom = 14.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            GlassPanel(
                modifier = Modifier.fillMaxWidth(),
                corner = 22.dp,
                borderColor = wash(0.10f)
            ) {
                Column(
                    Modifier
                        .padding(18.dp)
                        .heightIn(max = 620.dp)
                ) {
                    Text(entry.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        entry.guestPath + " · " + formatBytes(entry.size),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(14.dp))

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(min = 60.dp, max = 430.dp),
                        contentAlignment = Alignment.TopStart
                    ) {
                        when {
                            bitmap != null -> Image(
                                bitmap = bitmap!!.asImageBitmap(),
                                contentDescription = entry.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 400.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                            text != null -> Column(
                                Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text!!,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontStyle = FontStyle.Normal,
                                        fontSize = 11.sp
                                    ),
                                    color = TextSecondary
                                )
                            }
                            isImage -> Text(
                                "Не удалось показать изображение",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextTertiary
                            )
                            else -> Text(
                                "Предпросмотр недоступен — скачай файл, чтобы открыть его.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextTertiary
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Закрыть",
                            style = MaterialTheme.typography.labelLarge,
                            color = TextTertiary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .appleClickable(onClick = onClose)
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "Скачать",
                            style = MaterialTheme.typography.labelLarge,
                            color = AccentInk,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Accent)
                                .appleClickable(onClick = onDownload)
                                .padding(horizontal = 18.dp, vertical = 10.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun decodePreview(file: File): android.graphics.Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 1800 || bounds.outHeight / sample > 1800) sample *= 2
    BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

@Composable
private fun ConfirmDialog(
    title: String,
    body: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        GlassPanel(
            modifier = Modifier.fillMaxWidth(),
            corner = 20.dp,
            borderColor = wash(0.10f)
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                Text(body, style = MaterialTheme.typography.bodySmall, color = TextTertiary)
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        "Отмена",
                        style = MaterialTheme.typography.labelLarge,
                        color = TextTertiary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .appleClickable(onClick = onDismiss)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        confirm,
                        style = MaterialTheme.typography.labelLarge,
                        color = AccentInk,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(ErrorText)
                            .appleClickable(onClick = onConfirm)
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}
