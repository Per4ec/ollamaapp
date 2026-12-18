package io.zephyr.local.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.util.Locale
import kotlin.math.ln

/**
 * One retrieved fragment of a local file.
 *
 * [path] is a guest path (`/workspace/docs/guide.md`) that can be passed straight
 * to the existing `file_read` tool; [chunkIndex] is zero-based internally and is
 * shown to the model as a one-based fragment number.
 */
data class RagHit(
    val path: String,
    val chunkIndex: Int,
    val score: Double,
    val snippet: String,
    val title: String? = null
)

data class RagStats(
    val files: Int,
    val chunks: Int,
    val bytes: Long,
    val updatedAt: Long
)

/**
 * Android entry point for the offline file RAG ("RAG по файлам").
 *
 * The index lives in `<filesDir>/rag_index.json`. All heavy methods are
 * synchronous and safe to call from `Dispatchers.IO`; every public method is
 * guarded by the same lock, so a refresh and a search never see each other's
 * half-written state.
 */
class RagIndex(context: Context) {

    private val appContext = context.applicationContext
    private val engine = RagEngine(File(appContext.filesDir, RAG_INDEX_FILE_NAME))

    /** Rebuilds/updates the index for [root] (the workspace by default). */
    fun refresh(
        root: File = Folders.workspace(appContext),
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): RagStats {
        // A single-file root needs its parent's guest path as the base,
        // otherwise the file name would be appended twice.
        val baseDir = if (root.isFile) root.parentFile ?: root else root
        val guestBase = runCatching { Workspace.guestPath(appContext, baseDir) }
            .getOrNull()
            ?.let { Workspace.normalize(it) }
            ?: baseDir.absolutePath.replace('\\', '/')
        return engine.refresh(root, onProgress, guestBase)
    }

    fun search(query: String, k: Int = 5): List<RagHit> = engine.search(query, k)

    fun stats(): RagStats = engine.stats()

    fun clear() = engine.clear()

    fun formatForTool(hits: List<RagHit>): String = engine.formatForTool(hits)
}

/**
 * Pure-JVM implementation of the index. Tests use this class directly with a
 * temporary [indexFile], so no Android [Context] is needed for the search and
 * persistence logic.
 */
class RagEngine(
    private val indexFile: File,
    private val defaultGuestBase: String = "/workspace"
) {

    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val entries = LinkedHashMap<String, FileEntry>()
    private val vocab = HashMap<String, Int>()
    private val terms = ArrayList<String>()
    private var df = IntArray(0)
    private var docs: List<Doc> = emptyList()
    private var docCount = 0
    private var avgLength = 0.0
    private var indexedBytes = 0L
    private var updatedAt = 0L
    private var rootKey = ""
    private var guestBase = normalizeGuestBase(defaultGuestBase)
    private var loaded = false

    fun refresh(
        root: File,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): RagStats = refresh(root, onProgress, null)

    fun refresh(
        root: File,
        onProgress: (done: Int, total: Int) -> Unit,
        guestBase: String?
    ): RagStats = synchronized(lock) {
        refreshLocked(root, onProgress, normalizeGuestBase(guestBase ?: defaultGuestBase))
    }

    fun search(query: String, k: Int = 5): List<RagHit> = synchronized(lock) {
        searchLocked(query, k)
    }

    fun stats(): RagStats = synchronized(lock) {
        ensureLoadedLocked()
        statsLocked()
    }

    fun clear() {
        synchronized(lock) {
            loaded = true
            clearStateLocked()
            runCatching { indexFile.delete() }
        }
    }

    fun formatForTool(hits: List<RagHit>): String = formatHits(hits)

    // ------------------------------------------------------------- refresh

    private fun refreshLocked(
        root: File,
        onProgress: (done: Int, total: Int) -> Unit,
        base: String
    ): RagStats {
        ensureLoadedLocked()

        val rootFile = runCatching { root.canonicalFile }.getOrElse { root.absoluteFile }
        val key = rootFile.path
        if (key != rootKey || base != guestBase) {
            clearStateLocked()
            rootKey = key
            guestBase = base
        }

        if (!rootFile.exists()) {
            dropEntriesLocked()
            updatedAt = System.currentTimeMillis()
            persistLocked()
            safeProgress(onProgress, 0, 0)
            return statsLocked()
        }

        val candidates = collectCandidates(rootFile)
        val total = candidates.size
        safeProgress(onProgress, 0, total)

        val next = LinkedHashMap<String, FileEntry>()
        var done = 0
        var bytesSoFar = 0L

        for (file in candidates) {
            done++
            val relative = if (file == rootFile) {
                file.name
            } else {
                runCatching { file.relativeTo(rootFile).path }.getOrDefault(file.name)
            }.replace('\\', '/')
            val guestPath = joinGuest(guestBase, relative)

            val size = runCatching { file.length() }.getOrDefault(-1L)
            val mtime = runCatching { file.lastModified() }.getOrDefault(0L)
            if (size <= 0L || size > MAX_FILE_BYTES) {
                safeProgress(onProgress, done, total)
                continue
            }
            if (bytesSoFar + size > MAX_TOTAL_BYTES) {
                safeProgress(onProgress, done, total)
                continue
            }

            val old = entries[guestPath]
            if (old != null && old.mtime == mtime && old.size == size) {
                next[guestPath] = old
                bytesSoFar += size
                safeProgress(onProgress, done, total)
                continue
            }

            val text = runCatching { readTextFile(file) }.getOrNull()
            if (text.isNullOrBlank()) {
                safeProgress(onProgress, done, total)
                continue
            }
            val chunks = chunkRagText(text)
            if (chunks.isEmpty()) {
                safeProgress(onProgress, done, total)
                continue
            }
            val fileDocs = ArrayList<Doc>(chunks.size)
            for ((chunkIndex, chunk) in chunks.withIndex()) {
                if (chunk.isBlank()) continue
                fileDocs += makeDoc(guestPath, chunkIndex, file.name, chunk)
            }
            if (fileDocs.isEmpty()) {
                safeProgress(onProgress, done, total)
                continue
            }
            next[guestPath] = FileEntry(guestPath, mtime, size, file.name, fileDocs)
            bytesSoFar += size
            safeProgress(onProgress, done, total)
        }

        entries.clear()
        for ((path, entry) in next.entries.sortedBy { it.key }) entries[path] = entry
        indexedBytes = entries.values.sumOf { it.size }
        updatedAt = System.currentTimeMillis()
        rebuildDocsLocked()
        persistLocked()
        safeProgress(onProgress, total, total)
        return statsLocked()
    }

    private fun safeProgress(onProgress: (Int, Int) -> Unit, done: Int, total: Int) {
        runCatching { onProgress(done, total) }
    }

    private fun collectCandidates(root: File): List<File> {
        if (root.isFile) return if (isSupportedFile(root)) listOf(root) else emptyList()
        if (!root.isDirectory) return emptyList()

        val found = ArrayList<File>()
        val dirs = ArrayDeque<Pair<File, Int>>()
        dirs.add(root to 0)

        while (dirs.isNotEmpty() && found.size < MAX_FILES * 4) {
            val (dir, depth) = dirs.removeFirst()
            if (depth > MAX_DEPTH) continue
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            children.sortWith(compareBy({ it.name.lowercase(Locale.ROOT) }, { it.name }))
            for (child in children) {
                val name = child.name
                if (name.isBlank()) continue
                if (runCatching { Files.isSymbolicLink(child.toPath()) }.getOrDefault(false)) continue

                if (child.isDirectory) {
                    if (name.startsWith(".")) continue
                    if (name.lowercase(Locale.ROOT) in SKIP_DIRS) continue
                    if (depth < MAX_DEPTH) dirs.add(child to (depth + 1))
                } else if (child.isFile) {
                    if (name.startsWith(".")) continue
                    if (!isSupportedFile(child)) continue
                    found += child
                    if (found.size >= MAX_FILES * 4) break
                }
            }
        }

        found.sortBy { file ->
            runCatching { file.relativeTo(root).path }.getOrDefault(file.name).replace('\\', '/')
        }
        return found.take(MAX_FILES)
    }

    private fun isSupportedFile(file: File): Boolean {
        val size = runCatching { file.length() }.getOrDefault(-1L)
        if (size <= 0L || size > MAX_FILE_BYTES) return false
        val name = file.name
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return size <= MAX_EXTENSIONLESS_BYTES
        val ext = name.substring(dot + 1).lowercase(Locale.ROOT)
        if (ext in TEXT_EXTENSIONS) return true
        return ext.isEmpty() && size <= MAX_EXTENSIONLESS_BYTES
    }

    private fun readTextFile(file: File): String? {
        val size = runCatching { file.length() }.getOrDefault(-1L)
        if (size <= 0L || size > MAX_FILE_BYTES) return null
        val bytes = file.readBytes()
        if (bytes.isEmpty()) return null
        if (looksBinary(bytes)) return null
        return decodeText(bytes).removePrefix("\uFEFF")
    }

    private fun looksBinary(bytes: ByteArray): Boolean {
        val n = minOf(bytes.size, 4096)
        if (n <= 0) return true
        var zeros = 0
        for (i in 0 until n) if (bytes[i] == 0.toByte()) zeros++
        return zeros * 100 > n
    }

    private fun decodeText(bytes: ByteArray): String {
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charsets.ISO_8859_1)
        }
    }

    // ------------------------------------------------------------- search

    private fun searchLocked(query: String, k: Int): List<RagHit> {
        if (query.isBlank() || k <= 0) return emptyList()
        ensureLoadedLocked()
        if (docs.isEmpty()) return emptyList()

        val queryStems = tokenizeStems(query)
        if (queryStems.isEmpty()) return emptyList()
        val uniqueStems = LinkedHashSet(queryStems)
        val queryIds = ArrayList<Int>(uniqueStems.size)
        for (stem in uniqueStems) {
            val id = vocab[stem] ?: continue
            if (id in df.indices && df[id] > 0) queryIds += id
        }
        if (queryIds.isEmpty()) return emptyList()

        val n = docCount
        val average = if (avgLength > 1e-9) avgLength else 1.0
        val scores = DoubleArray(docs.size)
        var anyMatch = false

        for (id in queryIds) {
            val frequency = df[id]
            if (frequency <= 0) continue
            val idf = ln(1.0 + (n - frequency + 0.5) / (frequency + 0.5))
            for (i in docs.indices) {
                val doc = docs[i]
                val tf = countOccurrences(doc.tokens, id)
                if (tf <= 0) continue
                val denom = tf + BM25_K1 * (1.0 - BM25_B + BM25_B * doc.length / average)
                if (denom <= 0.0) continue
                scores[i] += idf * tf * (BM25_K1 + 1.0) / denom
                anyMatch = true
            }
        }
        if (!anyMatch) return emptyList()

        val limit = k.coerceAtMost(100)
        val phrase = if (uniqueStems.size >= 2) normalizeForPhrase(query) else ""
        val candidates = scores.indices
            .asSequence()
            .filter { scores[it] > 0.0 }
            .sortedWith(
                compareByDescending<Int> { scores[it] }
                    .thenBy { docs[it].path }
                    .thenBy { docs[it].chunkIndex }
            )
            .take(maxOf(limit * 8, 32))
            .toList()

        val ranked = ArrayList<Pair<Doc, Double>>(candidates.size)
        for (index in candidates) {
            val doc = docs[index]
            var score = scores[index]
            if (phrase.length >= 3 && normalizeForPhrase(doc.text).contains(phrase)) {
                score += PHRASE_BONUS
            }
            val title = doc.title?.lowercase(Locale.ROOT).orEmpty()
            val path = doc.path.lowercase(Locale.ROOT)
            if (uniqueStems.any { title.contains(it) }) score += TITLE_BONUS
            if (uniqueStems.any { path.contains(it) }) score += PATH_BONUS
            ranked += doc to score
        }

        ranked.sortWith(
            compareByDescending<Pair<Doc, Double>> { it.second }
                .thenBy { it.first.path }
                .thenBy { it.first.chunkIndex }
        )

        val result = ArrayList<RagHit>(minOf(limit, ranked.size))
        for ((doc, score) in ranked) {
            if (result.size >= limit) break
            if (score <= 0.0) continue
            result += RagHit(
                path = doc.path,
                chunkIndex = doc.chunkIndex,
                score = score,
                snippet = makeSnippet(doc.text, uniqueStems),
                title = doc.title
            )
        }
        return result
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        if (!indexFile.isFile) return
        val raw = runCatching { indexFile.readText() }.getOrNull() ?: return
        if (raw.isBlank()) return
        val dto = runCatching { json.decodeFromString(IndexDto.serializer(), raw) }.getOrNull()
        if (dto == null || dto.version != INDEX_VERSION) {
            runCatching { indexFile.delete() }
            return
        }

        rootKey = dto.root
        guestBase = normalizeGuestBase(dto.guestBase)
        updatedAt = dto.updatedAt
        for (file in dto.files) {
            if (file.path.isBlank() || file.chunks.isEmpty()) continue
            val fileDocs = ArrayList<Doc>(file.chunks.size)
            for ((chunkIndex, chunk) in file.chunks.withIndex()) {
                if (chunk.isBlank()) continue
                fileDocs += makeDoc(file.path, chunkIndex, file.title, chunk)
            }
            if (fileDocs.isEmpty()) continue
            entries[file.path] = FileEntry(file.path, file.mtime, file.size, file.title, fileDocs)
        }
        indexedBytes = entries.values.sumOf { it.size }
        rebuildDocsLocked()
    }

    private fun rebuildDocsLocked() {
        if (entries.isEmpty()) {
            vocab.clear()
            terms.clear()
        }
        val list = ArrayList<Doc>()
        var length = 0L
        for (entry in entries.values) {
            for (doc in entry.docs) {
                list += doc
                length += doc.length
            }
        }
        docs = list
        docCount = list.size
        avgLength = if (docCount > 0) length.toDouble() / docCount else 0.0

        val frequencies = IntArray(vocab.size)
        for (doc in list) {
            var previous = -1
            for (id in doc.tokens) {
                if (id != previous) {
                    if (id in frequencies.indices) frequencies[id]++
                    previous = id
                }
            }
        }
        df = frequencies
    }

    private fun statsLocked(): RagStats {
        var chunks = 0
        for (entry in entries.values) chunks += entry.docs.size
        return RagStats(
            files = entries.size,
            chunks = chunks,
            bytes = indexedBytes,
            updatedAt = updatedAt
        )
    }

    // --------------------------------------------------------- persistence

    private fun persistLocked() {
        val dto = IndexDto(
            version = INDEX_VERSION,
            root = rootKey,
            guestBase = guestBase,
            updatedAt = updatedAt,
            files = entries.values.map { entry ->
                FileDto(
                    path = entry.path,
                    mtime = entry.mtime,
                    size = entry.size,
                    title = entry.title,
                    chunks = entry.docs.map { it.text }
                )
            }
        )
        val raw = runCatching { json.encodeToString(IndexDto.serializer(), dto) }.getOrNull() ?: return
        runCatching {
            indexFile.parentFile?.mkdirs()
            val tmp = File(indexFile.absolutePath + ".tmp")
            tmp.writeText(raw)
            if (!tmp.renameTo(indexFile)) {
                indexFile.writeText(raw)
                tmp.delete()
            }
        }
    }

    private fun clearStateLocked() {
        dropEntriesLocked()
        updatedAt = 0L
        rootKey = ""
        guestBase = normalizeGuestBase(defaultGuestBase)
    }

    private fun dropEntriesLocked() {
        entries.clear()
        docs = emptyList()
        docCount = 0
        avgLength = 0.0
        vocab.clear()
        terms.clear()
        df = IntArray(0)
        indexedBytes = 0L
    }

    // ------------------------------------------------------------- helpers

    private fun makeDoc(path: String, chunkIndex: Int, title: String?, text: String): Doc {
        val stems = tokenizeStems(text)
        val ids = IntArray(stems.size)
        for (i in stems.indices) {
            val term = stems[i]
            val id = vocab.getOrPut(term) {
                val next = terms.size
                terms.add(term)
                next
            }
            ids[i] = id
        }
        ids.sort()
        return Doc(path, chunkIndex, title, text, ids, ids.size)
    }

    private fun tokenizeStems(text: String): List<String> {
        val result = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            if (!Character.isLetterOrDigit(text[i])) {
                i++
                continue
            }
            val start = i
            i++
            while (i < text.length && Character.isLetterOrDigit(text[i])) i++
            val raw = text.substring(start, i).lowercase(Locale.ROOT).replace('ё', 'е')
            if (raw.length < 2 || raw in STOPWORDS) continue
            val stem = stem(raw)
            if (stem.length >= 2) result += stem
        }
        return result
    }

    private fun normalizeForPhrase(text: String): String {
        val lowered = text.lowercase(Locale.ROOT).replace('ё', 'е')
        val out = StringBuilder(minOf(lowered.length, 2048))
        var pendingSpace = false
        for (ch in lowered) {
            if (Character.isLetterOrDigit(ch)) {
                out.append(ch)
                pendingSpace = false
            } else if (!pendingSpace) {
                out.append(' ')
                pendingSpace = true
            }
        }
        return out.toString().trim()
    }

    private fun makeSnippet(text: String, queryStems: Set<String>): String {
        if (text.isBlank()) return ""
        val window = 300
        var matchStart = -1
        var matchEnd = -1

        var i = 0
        while (i < text.length) {
            if (!Character.isLetterOrDigit(text[i])) {
                i++
                continue
            }
            val start = i
            i++
            while (i < text.length && Character.isLetterOrDigit(text[i])) i++
            val token = text.substring(start, i).lowercase(Locale.ROOT).replace('ё', 'е')
            if (token.length >= 2 && stem(token) in queryStems) {
                matchStart = start
                matchEnd = i
                break
            }
        }

        val center = if (matchStart >= 0) (matchStart + matchEnd) / 2 else 0
        var start = (center - window / 3).coerceAtLeast(0)
        var end = (start + window).coerceAtMost(text.length)
        if (end - start < window) start = (end - window).coerceAtLeast(0)

        var guard = 0
        while (start > 0 && start < end && !text[start - 1].isWhitespace() && guard < 40) {
            start++
            guard++
        }
        guard = 0
        while (end < text.length && end > start && !text[end - 1].isWhitespace() && guard < 40) {
            end++
            guard++
        }
        if (end <= start) {
            start = 0
            end = minOf(text.length, window)
        }

        var snippet = text.substring(start, end).replace(Regex("\\s+"), " ").trim()
        if (start > 0) snippet = "…$snippet"
        if (end < text.length) snippet = "$snippet…"
        return snippet
    }

    private fun countOccurrences(sorted: IntArray, value: Int): Int {
        val first = lowerBound(sorted, value)
        if (first >= sorted.size || sorted[first] != value) return 0
        return upperBound(sorted, value) - first
    }

    private fun lowerBound(array: IntArray, value: Int): Int {
        var low = 0
        var high = array.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (array[mid] < value) low = mid + 1 else high = mid
        }
        return low
    }

    private fun upperBound(array: IntArray, value: Int): Int {
        var low = 0
        var high = array.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (array[mid] <= value) low = mid + 1 else high = mid
        }
        return low
    }

    private class FileEntry(
        val path: String,
        val mtime: Long,
        val size: Long,
        val title: String?,
        val docs: List<Doc>
    )

    private class Doc(
        val path: String,
        val chunkIndex: Int,
        val title: String?,
        val text: String,
        val tokens: IntArray,
        val length: Int
    )

    private companion object {
        const val INDEX_VERSION = 1
        const val BM25_K1 = 1.2
        const val BM25_B = 0.75
        const val PHRASE_BONUS = 0.60
        const val TITLE_BONUS = 0.35
        const val PATH_BONUS = 0.20

        const val MAX_FILE_BYTES = 512L * 1024
        const val MAX_EXTENSIONLESS_BYTES = 128L * 1024
        const val MAX_TOTAL_BYTES = 24L * 1024 * 1024
        const val MAX_FILES = 4000
        const val MAX_DEPTH = 24

        val TEXT_EXTENSIONS = setOf(
            "txt", "md", "markdown", "json", "csv", "kt", "java", "py", "js", "ts",
            "html", "htm", "xml", "yaml", "yml", "toml", "ini", "log", "rst", "tex",
            "c", "cpp", "cc", "cxx", "h", "hpp", "hh", "go", "rs", "sh", "sql",
            "gradle", "kts", "properties", "org", "conf", "bat", "ps1", "rb", "php",
            "swift", "lua", "r", "pl", "scala", "dart", "vue", "svelte", "graphql", "proto"
        )

        val SKIP_DIRS = setOf(
            "node_modules", "build", ".gradle", "__pycache__", ".venv", "venv",
            "target", "dist", "out", ".idea", ".cache", "pods", "jnilibs",
            ".kotlin", ".m2", ".npm", ".cxx", "cmakefiles", "rootfs", "proc",
            "sys", "dev", "run", "captures", ".externalnativebuild"
        )

        val STOPWORDS = setOf(
            "и", "в", "во", "не", "что", "он", "на", "я", "с", "со", "как", "а",
            "то", "все", "она", "так", "его", "но", "да", "ты", "к", "у", "же",
            "вы", "за", "бы", "по", "только", "ее", "мне", "было", "вот", "от",
            "меня", "еще", "нет", "о", "из", "ему", "теперь", "когда", "даже",
            "ну", "вдруг", "ли", "если", "уже", "или", "ни", "быть", "был",
            "него", "до", "вас", "нибудь", "опять", "уж", "вам", "ведь", "там",
            "потом", "себя", "ничего", "ей", "может", "они", "тут", "где", "есть",
            "надо", "ней", "для", "мы", "тебя", "их", "чем", "была", "сам",
            "чтоб", "без", "будто", "чего", "раз", "тоже", "себе", "под",
            "будет", "тогда", "кто", "этот", "того", "потому", "этого", "какой",
            "совсем", "ним", "здесь", "этом", "один", "почти", "мой", "тем",
            "чтобы", "нее", "сейчас", "были", "куда", "зачем", "всех", "никогда",
            "можно", "при", "наконец", "два", "об", "другой", "хоть", "после",
            "над", "больше", "тот", "через", "эти", "нас", "про", "всего", "них",
            "какая", "много", "разве", "три", "эту", "моя", "впрочем", "хорошо",
            "свою", "этой", "перед", "иногда", "лучше", "чуть", "том", "нельзя",
            "такой", "им", "более", "всегда", "конечно", "всю", "между", "также",
            "который", "которая", "которые", "которого", "которой", "которых",
            "которым", "которыми", "это",
            "the", "a", "an", "and", "or", "but", "if", "then", "else", "for",
            "of", "to", "in", "on", "at", "by", "with", "from", "as", "is",
            "are", "was", "were", "be", "been", "being", "this", "that", "these",
            "those", "it", "its", "we", "you", "they", "he", "she", "his", "her",
            "their", "our", "your", "my", "me", "him", "them", "us", "not", "no",
            "do", "does", "did", "so", "such", "can", "could", "will", "would",
            "should", "may", "might", "must", "have", "has", "had", "than", "too",
            "very", "just", "about", "into", "over", "under", "again", "also",
            "there", "here", "what", "which", "who", "whom", "whose", "when",
            "where", "why", "how"
        )
    }
}

// ---------------------------------------------------------------- chunking

/**
 * Splits text into overlapping chunks of at most [maxChars] characters. Lines
 * are kept whole whenever possible; only a single line longer than the limit is
 * hard-split. The overlap is taken at a line boundary, so a chunk never starts
 * in the middle of a line.
 */
internal fun chunkRagText(
    text: String,
    maxChars: Int = 1100,
    overlapChars: Int = 120
): List<String> {
    if (text.isBlank()) return emptyList()
    if (maxChars < 200) return listOf(text.trim().take(maxChars.coerceAtLeast(1)))

    val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
    val sourceLines = normalized.split('\n')
    val lines = ArrayList<String>(sourceLines.size)
    for (line in sourceLines) {
        if (line.length <= maxChars) lines += line else lines += splitLongLine(line, maxChars)
    }

    val chunks = ArrayList<String>()
    val current = StringBuilder()

    fun emit() {
        val value = current.toString().trim()
        if (value.isNotEmpty() && (chunks.isEmpty() || chunks.last() != value)) chunks += value
        current.setLength(0)
    }

    fun carry(): String {
        if (chunks.isEmpty() || overlapChars <= 0) return ""
        val last = chunks.last()
        if (last.length <= overlapChars) return ""
        val from = last.length - overlapChars
        val cut = last.indexOf('\n', from)
        if (cut >= 0) return last.substring(cut).trimStart('\n')
        // No line boundary in the overlap window (a very long single line):
        // take a word-aligned suffix so adjacent chunks still share context.
        val space = last.indexOf(' ', from)
        val start = if (space in 1 until last.length - 1) space + 1 else from
        val tail = last.substring(start).trim()
        return if (tail.length <= overlapChars) tail else ""
    }

    for (line in lines) {
        val separator = if (current.isEmpty()) 0 else 1
        if (current.length + separator + line.length > maxChars && current.isNotEmpty()) {
            emit()
            val tail = carry()
            if (tail.isNotEmpty() && tail.length + 1 + line.length <= maxChars) {
                current.append(tail).append('\n')
            }
        }
        if (current.isNotEmpty()) current.append('\n')
        current.append(line)
    }
    emit()

    if (chunks.size <= 1) return chunks
    val merged = ArrayList<String>(chunks.size)
    for (chunk in chunks) {
        if (merged.isNotEmpty() && chunk.length < 300 &&
            merged.last().length + 1 + chunk.length <= maxChars
        ) {
            merged[merged.lastIndex] = merged.last() + "\n" + chunk
        } else {
            merged += chunk
        }
    }
    return merged
}

private fun splitLongLine(line: String, maxChars: Int): List<String> {
    if (line.length <= maxChars) return listOf(line)
    val parts = ArrayList<String>()
    var start = 0
    while (start < line.length) {
        var end = minOf(start + maxChars, line.length)
        if (end < line.length) {
            val space = line.lastIndexOf(' ', end - 1)
            if (space > start + maxChars / 2) end = space
        }
        val piece = line.substring(start, end).trim()
        if (piece.isNotEmpty()) parts += piece
        start = end
        while (start < line.length && line[start].isWhitespace()) start++
    }
    return parts
}

// --------------------------------------------------------------- formatting

private fun formatHits(hits: List<RagHit>): String {
    if (hits.isEmpty()) {
        return "Ничего не найдено. Уточните запрос или обновите индекс файлов (/workspace)."
    }
    val limit = 4000
    val out = StringBuilder()
    var number = 0
    for (hit in hits) {
        number++
        val score = String.format(Locale.US, "%.2f", hit.score)
        val header = "[$number] ${hit.path} (фрагмент ${hit.chunkIndex + 1}, score $score) — "
        val remaining = limit - out.length
        if (remaining <= 0) break
        if (header.length >= remaining) {
            out.append(header.take(remaining))
            break
        }
        out.append(header)
        val room = limit - out.length - 1
        if (room <= 0) break
        val snippet = hit.snippet.replace(Regex("\\s+"), " ").trim()
        if (snippet.length <= room) {
            out.append(snippet)
        } else {
            out.append(snippet.take(room).trimEnd()).append('…')
        }
        if (out.length < limit) out.append('\n')
    }
    return out.toString().trimEnd().take(limit)
}

// ------------------------------------------------------------- normalization

private fun joinGuest(base: String, relative: String): String {
    val cleanBase = normalizeGuestBase(base)
    val cleanRelative = relative.trim('/').replace('\\', '/')
    if (cleanRelative.isEmpty()) return cleanBase
    return if (cleanBase == "/") "/$cleanRelative" else "$cleanBase/$cleanRelative"
}

private fun normalizeGuestBase(base: String): String {
    val clean = base.trim().replace('\\', '/')
    if (clean.isEmpty()) return "/workspace"
    return "/" + clean.trim('/')
}

private fun stem(word: String): String {
    if (word.length <= 3) return word
    if (word.any { it in 'а'..'я' }) {
        for (suffix in RU_SUFFIXES) {
            if (word.length - suffix.length >= 3 && word.endsWith(suffix)) {
                return word.dropLast(suffix.length)
            }
        }
        return word
    }

    var result = word
    if (result.length > 4 && result.endsWith("ies")) return result.dropLast(3) + "y"
    if (result.length > 4 && result.endsWith("ied")) return result.dropLast(3) + "y"
    if (result.length > 4 && result.endsWith("es")) {
        val before = result[result.length - 3]
        if (before == 's' || before == 'x' || before == 'z' ||
            result.endsWith("ches") || result.endsWith("shes")
        ) {
            return result.dropLast(2)
        }
    }
    for (suffix in EN_SUFFIXES) {
        if (result.length - suffix.length >= 3 && result.endsWith(suffix)) {
            result = result.dropLast(suffix.length)
            if ((suffix == "ing" || suffix == "ed") && result.length >= 4 &&
                result[result.length - 1] == result[result.length - 2] &&
                result[result.length - 1] !in "aeiou"
            ) {
                result = result.dropLast(1)
            }
            return result
        }
    }
    if (result.length > 3 && result.endsWith("s") &&
        !result.endsWith("ss") && !result.endsWith("us") && !result.endsWith("is")
    ) {
        result = result.dropLast(1)
    }
    return result
}

private val RU_SUFFIXES = listOf(
    "ыми", "ими", "ого", "ему", "ому", "ами", "ями",
    "ах", "ях", "ам", "ям", "ом", "ем", "ой", "ей", "ий", "ый",
    "ая", "яя", "ое", "ее", "ые", "ие", "ую", "юю", "ою", "ею", "ью",
    "ов", "ев", "ых", "им", "ым",
    "а", "я", "о", "е", "ы", "и", "у", "ю", "ь", "й"
)

private val EN_SUFFIXES = listOf(
    "ingly", "edly", "ations", "ation", "ings", "ing", "ied", "ies", "ed", "s"
)

private const val RAG_INDEX_FILE_NAME = "rag_index.json"

// Serialization DTOs are internal so the pure engine stays self-contained.

@Serializable
internal data class IndexDto(
    val version: Int = 1,
    val root: String = "",
    val guestBase: String = "/workspace",
    val updatedAt: Long = 0L,
    val files: List<FileDto> = emptyList()
)

@Serializable
internal data class FileDto(
    val path: String,
    val mtime: Long,
    val size: Long,
    val title: String? = null,
    val chunks: List<String> = emptyList()
)
