package io.zephyr.local.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Turns a picked document into text the local model can actually reason about:
 * plain text/code is read directly, images and PDF pages are OCR'd on device.
 */
object FileIngest {

    private const val MAX_TEXT = 16_000

    suspend fun ingest(context: Context, uri: Uri): Attachment = withContext(Dispatchers.IO) {
        val name = displayName(context, uri)
        val mime = context.contentResolver.getType(uri).orEmpty()
        val size = sizeOf(context, uri)

        when {
            mime.startsWith("image/") -> {
                val text = runCatching { ocrUri(context, uri) }.getOrNull()
                Attachment(
                    name = name,
                    kind = "image",
                    text = if (text.isNullOrBlank()) "[Изображение $name, текст не распознан]" else text,
                    sizeBytes = size
                )
            }
            mime == "application/pdf" || name.endsWith(".pdf", true) -> {
                val text = runCatching { ocrPdf(context, uri) }.getOrNull()
                Attachment(
                    name = name,
                    kind = "pdf",
                    text = if (text.isNullOrBlank()) "[PDF $name, текст не распознан]" else text,
                    sizeBytes = size
                )
            }
            else -> {
                val text = runCatching { readText(context, uri) }.getOrDefault("")
                Attachment(
                    name = name,
                    kind = "text",
                    text = text.take(MAX_TEXT),
                    sizeBytes = size
                )
            }
        }
    }

    private fun displayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) return c.getString(idx)
            }
        }
        return uri.lastPathSegment ?: "файл"
    }

    private fun sizeOf(context: Context, uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.SIZE)
            if (idx >= 0 && c.moveToFirst()) return c.getLong(idx)
        }
        0L
    }.getOrDefault(0L)

    private fun readText(context: Context, uri: Uri): String {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > 4 * 1024 * 1024) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: return ""
        return String(bytes, Charsets.UTF_8)
    }

    private suspend fun ocrUri(context: Context, uri: Uri): String =
        suspendCancellableCoroutine { cont ->
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val image = runCatching { InputImage.fromFilePath(context, uri) }.getOrElse {
                recognizer.close()
                cont.resumeWithException(it)
                return@suspendCancellableCoroutine
            }
            recognizer.process(image)
                .addOnSuccessListener {
                    recognizer.close()
                    cont.resume(it.text)
                }
                .addOnFailureListener {
                    recognizer.close()
                    cont.resumeWithException(it)
                }
        }

    private suspend fun ocrPdf(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: return@withContext ""
        PdfRenderer(pfd).use { renderer ->
            val pages = minOf(renderer.pageCount, 3)
            val builder = StringBuilder()
            for (i in 0 until pages) {
                renderer.openPage(i).use { page ->
                    val scale = 1.6f
                    val bitmap = Bitmap.createBitmap(
                        (page.width * scale).toInt().coerceAtLeast(1),
                        (page.height * scale).toInt().coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888
                    )
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val text = runCatching { ocrBitmap(bitmap) }.getOrDefault("")
                    if (text.isNotBlank()) {
                        builder.append("— Страница ${i + 1} —\n").append(text).append("\n\n")
                    }
                    bitmap.recycle()
                }
            }
            builder.toString().trim().take(MAX_TEXT)
        }
    }

    private suspend fun ocrBitmap(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener {
                recognizer.close()
                cont.resume(it.text)
            }
            .addOnFailureListener {
                recognizer.close()
                cont.resumeWithException(it)
            }
    }
}
