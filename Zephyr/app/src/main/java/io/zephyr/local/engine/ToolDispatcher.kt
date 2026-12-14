package io.zephyr.local.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import io.zephyr.local.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class ToolCall(
    val name: String,
    val args: JsonObject,
    val raw: String
)

data class ToolOutcome(
    val ok: Boolean,
    val output: String,
    val durationMs: Long
)

object ToolCallParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Finds <tool_call>{...}</tool_call> blocks and ```tool fenced JSON, with balanced braces. */
    fun extract(text: String): List<ToolCall> {
        val found = mutableListOf<ToolCall>()
        var index = 0
        while (index < text.length) {
            val tagStart = text.indexOf("<tool_call>", index)
            val fenceStart = text.indexOf("```tool", index)
            val fenceJson = text.indexOf("```json", index)
            val candidates = listOf(tagStart, fenceStart, fenceJson).filter { it >= 0 }
            if (candidates.isEmpty()) break
            val start = candidates.min()

            if (start == tagStart) {
                val bodyStart = start + "<tool_call>".length
                val bodyEnd = text.indexOf("</tool_call>", bodyStart)
                val brace = text.indexOf('{', bodyStart)
                if (brace in 0 until (if (bodyEnd > 0) bodyEnd else text.length)) {
                    val jsonText = extractBalanced(text, brace)
                    if (jsonText != null) {
                        parse(jsonText)?.let { found.add(it) }
                        index = (bodyEnd.takeIf { it > 0 } ?: (brace + jsonText.length)) + 1
                        continue
                    }
                }
                index = bodyStart
            } else {
                val bodyStart = start + 7
                val brace = text.indexOf('{', bodyStart)
                val fenceEnd = text.indexOf("```", bodyStart)
                if (brace >= 0 && (fenceEnd < 0 || brace < fenceEnd)) {
                    val jsonText = extractBalanced(text, brace)
                    if (jsonText != null) {
                        parse(jsonText)?.let { found.add(it) }
                        index = brace + jsonText.length
                        continue
                    }
                }
                index = bodyStart
            }
        }
        return found.distinctBy { it.raw }
    }

    private fun extractBalanced(text: String, start: Int): String? {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return text.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun parse(raw: String): ToolCall? {
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val name = obj["tool"]?.jsonPrimitive?.contentOrNull
            ?: obj["name"]?.jsonPrimitive?.contentOrNull
            ?: return null
        val args = (obj["args"] ?: obj["arguments"])
            ?.let { runCatching { it.jsonObject }.getOrNull() }
            ?: JsonObject(emptyMap())
        return ToolCall(name, args, raw)
    }

    /** Removes tool payloads from the text that is rendered to the user. */
    fun stripToolBlocks(text: String): String {
        var result = text
        result = result.replace(Regex("(?s)<tool_call>.*?</tool_call>"), "")
        result = result.replace(Regex("(?s)```tool\\s*\\{.*?\\}\\s*```"), "")
        return result.trim()
    }
}

class ToolDispatcher(
    private val context: Context,
    private val prefs: Prefs
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val workspace: File = File(context.filesDir, "workspace").apply { mkdirs() }

    /** Compact JSON schema injected into the system prompt. */
    val schemas: String = """
[
 {"name":"web_search","description":"Search the live web. Use for news, facts, prices, docs.","parameters":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}},
 {"name":"web_fetch","description":"Download a page and return readable text.","parameters":{"type":"object","properties":{"url":{"type":"string"}},"required":["url"]}},
 {"name":"web_js","description":"Open a URL (or a blank page) in a sandboxed WebView and evaluate a JavaScript expression, returning its JSON result.","parameters":{"type":"object","properties":{"url":{"type":"string"},"script":{"type":"string"}},"required":["script"]}},
 {"name":"file_write","description":"Create or overwrite a text file. Paths are relative to the Zephyr workspace or use user: prefix for the folder picked in settings.","parameters":{"type":"object","properties":{"path":{"type":"string"},"content":{"type":"string"}},"required":["path","content"]}},
 {"name":"file_read","description":"Read a text file from the workspace or the user folder (user: prefix).","parameters":{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}},
 {"name":"file_list","description":"List files and folders.","parameters":{"type":"object","properties":{"path":{"type":"string"}}}},
 {"name":"file_delete","description":"Delete a file.","parameters":{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}},
 {"name":"file_find","description":"Find files by name fragment.","parameters":{"type":"object","properties":{"query":{"type":"string"},"path":{"type":"string"}},"required":["query"]}},
 {"name":"shell","description":"Run a shell command with a 30 second timeout. Returns stdout and stderr.","parameters":{"type":"object","properties":{"command":{"type":"string"},"termux":{"type":"boolean"}},"required":["command"]}},
 {"name":"calc","description":"Evaluate an arithmetic expression (sqrt, sin, cos, log, ln, abs).","parameters":{"type":"object","properties":{"expression":{"type":"string"}},"required":["expression"]}},
 {"name":"now","description":"Current date and time of the device.","parameters":{"type":"object","properties":{}}}
]
""".trimIndent()

    suspend fun execute(name: String, args: JsonObject): ToolOutcome = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val outcome = try {
            when (name) {
                "web_search" -> Result.success(webSearch(str(args, "query")))
                "web_fetch" -> Result.success(webFetch(str(args, "url")))
                "web_js" -> Result.success(evalJs(str(args, "url"), str(args, "script")))
                "file_write" -> Result.success(fileWrite(str(args, "path"), str(args, "content")))
                "file_read" -> Result.success(fileRead(str(args, "path")))
                "file_list" -> Result.success(fileList(str(args, "path")))
                "file_delete" -> Result.success(fileDelete(str(args, "path")))
                "file_find" -> Result.success(fileFind(str(args, "query"), str(args, "path")))
                "shell" -> Result.success(shell(str(args, "command"), bool(args, "termux")))
                "calc" -> Result.success(calc(str(args, "expression")))
                "now" -> Result.success(now())
                else -> Result.failure(IllegalArgumentException("Неизвестный инструмент: $name"))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
        val elapsed = System.currentTimeMillis() - started
        outcome.fold(
            onSuccess = { ToolOutcome(true, it, elapsed) },
            onFailure = { ToolOutcome(false, it.message ?: it.javaClass.simpleName, elapsed) }
        )
    }

    private fun str(args: JsonObject, key: String, fallback: String = ""): String =
        runCatching { args[key]?.jsonPrimitive?.contentOrNull ?: fallback }.getOrDefault(fallback)

    private fun bool(args: JsonObject, key: String): Boolean =
        runCatching { args[key]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false }.getOrDefault(false)

    // ---------------------------------------------------------------- web

    private fun webSearch(query: String): String {
        if (query.isBlank()) return "Пустой запрос"
        val encoded = URLEncoder.encode(query, "UTF-8")
        val ddg = runCatching {
            val req = Request.Builder()
                .url("https://html.duckduckgo.com/html/?q=$encoded&kl=ru-ru")
                .header("User-Agent", UA)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) "" else resp.body?.string().orEmpty()
            }
        }.getOrDefault("")

        val results = mutableListOf<String>()
        if (ddg.isNotBlank()) {
            val titleRegex = Regex("""class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
            val snippetRegex = Regex("""class="result__snippet"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
            val titles = titleRegex.findAll(ddg).take(5).toList()
            val snippets = snippetRegex.findAll(ddg).take(5).toList()
            titles.forEachIndexed { i, m ->
                val title = htmlToText(m.groupValues[2]).take(160)
                val link = cleanDuckLink(m.groupValues[1])
                val snippet = snippets.getOrNull(i)?.let { htmlToText(it.groupValues[1]).take(220) }.orEmpty()
                results += "${i + 1}. $title\n$link\n$snippet"
            }
        }
        if (results.isEmpty()) {
            // Wikipedia API fallback, works even when the HTML endpoint is rate-limited.
            val wiki = runCatching {
                val req = Request.Builder()
                    .url("https://ru.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&format=json&utf8=1&srlimit=4")
                    .header("User-Agent", UA)
                    .build()
                client.newCall(req).execute().use { it.body?.string().orEmpty() }
            }.getOrDefault("")
            val titleRegex = Regex("\"title\":\"(.*?)\".*?\"snippet\":\"(.*?)\"")
            titleRegex.findAll(wiki).take(4).forEachIndexed { i, m ->
                results += "${i + 1}. ${m.groupValues[1]}\n${htmlToText(m.groupValues[2])}"
            }
        }
        return if (results.isEmpty()) "Ничего не найдено по запросу «$query»" else results.joinToString("\n\n")
    }

    private fun cleanDuckLink(raw: String): String {
        val decoded = android.net.Uri.decode(raw)
        val idx = decoded.indexOf("uddg=")
        if (idx >= 0) {
            val tail = decoded.substring(idx + 5)
            val amp = tail.indexOf('&')
            return if (amp > 0) android.net.Uri.decode(tail.substring(0, amp)) else android.net.Uri.decode(tail)
        }
        return decoded
    }

    private fun webFetch(url: String): String {
        if (!url.startsWith("http")) return "Нужен полный http(s)-адрес"
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use "Ошибка HTTP ${resp.code}"
            val body = resp.body?.string().orEmpty()
            val text = htmlToText(body)
            if (text.length > 7000) text.take(7000) + "\n…[обрезано]" else text
        }
    }

    private suspend fun evalJs(url: String, script: String): String = withContext(Dispatchers.Main) {
        if (script.isBlank()) return@withContext "Пустой скрипт"
        val webView = runCatching { android.webkit.WebView(context) }.getOrElse {
            return@withContext "WebView недоступен на этом устройстве"
        }
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        try {
            kotlinx.coroutines.withTimeout(20_000) {
                kotlinx.coroutines.suspendCancellableCoroutine { cont: kotlinx.coroutines.CancellableContinuation<String> ->
                    webView.webViewClient = object : android.webkit.WebViewClient() {
                        override fun onPageFinished(view: android.webkit.WebView?, pageUrl: String?) {
                            view?.evaluateJavascript(script) { value ->
                                if (cont.isActive) {
                                    val cleaned = runCatching {
                                        json.parseToJsonElement(value).jsonPrimitive.content
                                    }.getOrDefault(value ?: "null")
                                    cont.resume(cleaned)
                                }
                            }
                        }

                        override fun onReceivedError(
                            view: android.webkit.WebView?,
                            request: android.webkit.WebResourceRequest?,
                            error: android.webkit.WebResourceError?
                        ) {
                            if (cont.isActive) cont.resume("Ошибка загрузки страницы: ${error?.description}")
                        }
                    }
                    if (url.isBlank()) {
                        webView.loadDataWithBaseURL(null, "<html><body></body></html>", "text/html", "utf-8", null)
                    } else {
                        webView.loadUrl(url)
                    }
                }
            }
        } finally {
            webView.destroy()
        }
    }

    private fun htmlToText(html: String): String {
        var s = html
            .replace(Regex("(?is)<script.*?</script>"), " ")
            .replace(Regex("(?is)<style.*?</style>"), " ")
            .replace(Regex("(?is)<noscript.*?</noscript>"), " ")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</p>"), "\n")
            .replace(Regex("(?is)<[^>]+>"), " ")
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&mdash;", "—").replace("&ndash;", "–").replace("&laquo;", "«")
            .replace("&raquo;", "»").replace("&hellip;", "…")
        s = s.replace(Regex("""&#(\d+);""")) { m ->
            runCatching { String(Character.toChars(m.groupValues[1].toInt())) }.getOrDefault(" ")
        }
        return s.replace(Regex("[ \\t\\x0B\\f]+"), " ")
            .replace(Regex("\\n\\s*\\n+"), "\n\n")
            .trim()
    }

    // -------------------------------------------------------------- files

    private fun sandboxFile(path: String): File {
        val clean = path.removePrefix("file:").trim().trimStart('/', '\\')
        val file = File(workspace, clean)
        val canonical = file.canonicalFile
        require(canonical.path.startsWith(workspace.canonicalPath)) { "Путь вне рабочей папки" }
        return canonical
    }

    private fun userRoot(): DocumentFile? = prefs.folderUri?.let { uri ->
        runCatching { DocumentFile.fromTreeUri(context, Uri.parse(uri)) }.getOrNull()
    }

    private fun isUserPath(path: String) = path.trim().startsWith("user:")

    private fun userDocument(name: String, createDirs: Boolean, createFile: Boolean): DocumentFile? {
        var current = userRoot() ?: return null
        val parts = name.trim('/').split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        for (index in 0 until parts.size - 1) {
            val next = current.findFile(parts[index])
                ?: if (createDirs) current.createDirectory(parts[index]) else null
            current = next ?: return null
        }
        val leaf = parts.last()
        return current.findFile(leaf) ?: if (createFile) current.createFile("text/plain", leaf) else null
    }

    private fun fileWrite(path: String, content: String): String {
        if (isUserPath(path)) {
            val name = path.trim().removePrefix("user:").trim('/')
            val doc = userDocument(name, createDirs = true, createFile = true)
                ?: return "Не удалось создать $name в выбранной папке"
            context.contentResolver.openOutputStream(doc.uri, "w")?.use { it.write(content.toByteArray()) }
                ?: return "Нет доступа на запись"
            return "Записано ${content.length} символов в ${doc.name ?: name}"
        }
        val file = sandboxFile(path)
        file.parentFile?.mkdirs()
        file.writeText(content)
        return "Записано ${content.length} символов в ${file.name} (${file.absolutePath})"
    }

    private fun fileRead(path: String): String {
        if (isUserPath(path)) {
            val name = path.trim().removePrefix("user:").trim('/')
            val doc = userDocument(name, createDirs = false, createFile = false)
                ?: return "Файл $name не найден"
            val text = context.contentResolver.openInputStream(doc.uri)?.bufferedReader()?.use { it.readText() }
                ?: return "Не удалось прочитать файл"
            return if (text.length > 12000) text.take(12000) + "\n…[обрезано]" else text
        }
        val file = sandboxFile(path)
        if (!file.exists()) return "Файл не найден: ${file.name}"
        if (file.length() > 2_000_000) return "Файл слишком большой (${file.length()} байт)"
        val text = file.readText()
        return if (text.length > 12000) text.take(12000) + "\n…[обрезано]" else text
    }

    private fun fileList(path: String): String {
        if (isUserPath(path)) {
            val root = userRoot() ?: return "Папка на телефоне не выбрана"
            return root.listFiles().joinToString("\n") { d ->
                (if (d.isDirectory) "📁 " else "📄 ") + (d.name ?: "?") +
                    if (d.isFile) " (${d.length()} Б)" else ""
            }.ifEmpty { "Пусто" }
        }
        val dir = if (path.isBlank()) workspace else sandboxFile(path)
        if (!dir.exists()) return "Папка не найдена"
        if (!dir.isDirectory) return "Это файл: ${dir.name}"
        return dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name }))
            ?.joinToString("\n") { f ->
                (if (f.isDirectory) "📁 " else "📄 ") + f.name + if (f.isFile) " (${f.length()} Б)" else ""
            }?.ifEmpty { "Пусто" } ?: "Пусто"
    }

    private fun fileDelete(path: String): String {
        if (isUserPath(path)) {
            val name = path.trim().removePrefix("user:").trim('/')
            val doc = userDocument(name, createDirs = false, createFile = false)
                ?: return "Файл не найден"
            return if (doc.delete()) "Удалено: $name" else "Не удалось удалить"
        }
        val file = sandboxFile(path)
        return if (file.exists() && file.delete()) "Удалено: ${file.name}" else "Файл не найден"
    }

    private fun fileFind(query: String, path: String): String {
        if (query.isBlank()) return "Пустой запрос"
        val root = if (path.isBlank()) workspace else sandboxFile(path)
        val hits = mutableListOf<String>()
        root.walkTopDown().maxDepth(6).forEach { f ->
            if (f != root && f.name.contains(query, ignoreCase = true)) {
                hits += f.absolutePath.removePrefix(workspace.absolutePath).ifBlank { f.name }
            }
        }
        return if (hits.isEmpty()) "Ничего не найдено" else hits.take(50).joinToString("\n")
    }

    // ------------------------------------------------------------- shell

    private fun shell(command: String, termux: Boolean): String {
        if (command.isBlank()) return "Пустая команда"
        if (termux) {
            if (!isTermuxInstalled()) return "Termux не установлен — команда не выполнена."
            return if (launchInTermux(command)) {
                "Команда отправлена в Termux в фоне. Вывод терминала не возвращается."
            } else {
                "Нет разрешения на управление Termux. Включите его в Настройках → Файлы и терминал."
            }
        }
        return runLocalShell(command)
    }

    private fun isTermuxInstalled(): Boolean = runCatching {
        context.packageManager.getPackageInfo("com.termux", 0)
        true
    }.getOrDefault(false)

    /** Fires a command into Termux's background service; no UI is shown to the user. */
    private fun launchInTermux(command: String): Boolean = runCatching {
        if (!isTermuxInstalled()) return false
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", command))
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
        }
        context.startService(intent)
        true
    }.getOrDefault(false)

    private fun runLocalShell(command: String): String {
        val process = ProcessBuilder("sh", "-c", command)
            .directory(workspace)
            .redirectErrorStream(true)
            .start()

        val output = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().use { br ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = br.read(buf)
                        if (n < 0) break
                        synchronized(output) {
                            if (output.length < 200_000) output.append(buf, 0, n)
                        }
                    }
                }
            }
        }
        reader.isDaemon = true
        reader.start()

        val finished = process.waitFor(30, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            reader.join(1000)
            val partial = synchronized(output) { output.toString() }
            return "⏱ Таймаут 30 с. Вывод до остановки:\n" + partial.take(6000)
        }
        reader.join(1500)
        val exit = process.exitValue()
        val text = synchronized(output) { output.toString() }.trim()
        val body = if (text.length > 8000) text.take(8000) + "\n…[обрезано]" else text
        return "exit=$exit\n${body.ifBlank { "(нет вывода)" }}"
    }

    // -------------------------------------------------------------- calc

    private fun calc(expression: String): String {
        if (expression.isBlank()) return "Пустое выражение"
        val value = ExprParser(expression).parse()
        val formatted = if (abs(value - value.roundToLong()) < 1e-9) value.roundToLong().toString()
        else String.format(java.util.Locale.US, "%.10g", value)
        return "$expression = $formatted"
    }

    private fun now(): String {
        val fmt = java.text.SimpleDateFormat("EEEE, d MMMM yyyy, HH:mm", java.util.Locale("ru"))
        return fmt.format(java.util.Date())
    }

    private companion object {
        const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    }
}

/** Small recursive-descent evaluator, no scripting engine required. */
private class ExprParser(private val src: String) {
    private var pos = 0

    fun parse(): Double {
        val v = expression()
        skip()
        require(pos >= src.length) { "Лишние символы в позиции $pos" }
        return v
    }

    private fun expression(): Double {
        var value = term()
        while (true) {
            skip()
            when {
                eat('+') -> value += term()
                eat('-') -> value -= term()
                else -> return value
            }
        }
    }

    private fun term(): Double {
        var value = power()
        while (true) {
            skip()
            when {
                eat('*') -> value *= power()
                eat('/') -> {
                    val d = power()
                    require(d != 0.0) { "Деление на ноль" }
                    value /= d
                }
                eat('%') -> {
                    val d = power()
                    require(d != 0.0) { "Деление на ноль" }
                    value %= d
                }
                else -> return value
            }
        }
    }

    private fun power(): Double {
        val base = unary()
        skip()
        if (eat('^')) return base.pow(power())
        return base
    }

    private fun unary(): Double {
        skip()
        if (eat('-')) return -unary()
        if (eat('+')) return unary()
        return primary()
    }

    private fun primary(): Double {
        skip()
        if (eat('(')) {
            val v = expression()
            skip()
            require(eat(')')) { "Нет закрывающей скобки" }
            return v
        }
        if (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) {
            val start = pos
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) pos++
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            return src.substring(start, pos).toDouble()
        }
        if (pos < src.length && src[pos].isLetter()) {
            val start = pos
            while (pos < src.length && (src[pos].isLetterOrDigit() || src[pos] == '_')) pos++
            val name = src.substring(start, pos)
            return when (name.lowercase()) {
                "pi" -> Math.PI
                "e" -> Math.E
                "sqrt" -> sqrt(argument())
                "sin" -> sin(argument())
                "cos" -> cos(argument())
                "tan" -> tan(argument())
                "log" -> log10(argument())
                "ln" -> ln(argument())
                "abs" -> abs(argument())
                "round" -> argument().roundToLong().toDouble()
                "floor" -> floor(argument())
                "ceil" -> ceil(argument())
                else -> throw IllegalArgumentException("Неизвестная функция: $name")
            }
        }
        throw IllegalArgumentException("Неожиданный символ в позиции $pos")
    }

    private fun argument(): Double {
        skip()
        require(eat('(')) { "Нужны скобки после функции" }
        val v = expression()
        skip()
        require(eat(')')) { "Нет закрывающей скобки" }
        return v
    }

    private fun skip() {
        while (pos < src.length && src[pos].isWhitespace()) pos++
    }

    private fun eat(c: Char): Boolean {
        if (pos < src.length && src[pos] == c) {
            pos++
            return true
        }
        return false
    }
}
