package io.zephyr.local.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Live Hugging Face GGUF catalogue for the store.
 *
 * The bundled catalogue is always available offline; this repository pulls the
 * most downloaded GGUF repositories plus a handful of reputable publishers,
 * then reads each repository tree for *real* quant file names and byte sizes.
 * The result is cached for 24 hours and registered in [ModelCatalog], so the
 * existing picker, downloader and sidecar logic work unchanged.
 */
class HuggingFaceStore(context: Context) {

    private val app = context.applicationContext
    private val cacheFile = File(app.filesDir, "hf_store_catalog.tsv")

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val publishers = listOf(
        "Qwen", "google", "microsoft", "mistralai", "deepseek-ai",
        "HuggingFaceTB", "ibm-granite", "bartowski", "unsloth",
        "lmstudio-community", "NousResearch", "meta-llama"
    )

    /** Parses the cache immediately (cheap, synchronous) and registers it. */
    fun registerCached(): List<ModelSpec> {
        val cached = readCache(maxAgeMs = Long.MAX_VALUE)
        if (cached.isNotEmpty()) ModelCatalog.registerDynamic(cached)
        return cached
    }

    suspend fun load(force: Boolean = false, onLine: (String) -> Unit = {}): List<ModelSpec> =
        withContext(Dispatchers.IO) {
            if (!force) {
                val cached = readCache(FRESH_MS)
                if (cached.size >= 12) {
                    ModelCatalog.registerDynamic(cached)
                    return@withContext cached
                }
            }
            val remote = runCatching { fetchRemote(onLine) }.getOrElse { error ->
                onLine("huggingface.co недоступен: ${error.message ?: "сеть"}")
                emptyList()
            }
            if (remote.isNotEmpty()) {
                writeCache(remote)
                ModelCatalog.registerDynamic(remote)
                onLine("каталог обновлён: ${remote.size} моделей GGUF")
                return@withContext remote
            }
            // Network failure: keep serving yesterday's verified list if it exists.
            val stale = readCache(maxAgeMs = Long.MAX_VALUE)
            if (stale.isNotEmpty()) {
                ModelCatalog.registerDynamic(stale)
                onLine("использую сохранённый каталог: ${stale.size} моделей")
            }
            stale
        }

    private suspend fun fetchRemote(onLine: (String) -> Unit): List<ModelSpec> = coroutineScope {
        onLine("запрашиваю список GGUF на huggingface.co…")
        val queries = buildList {
            add("https://huggingface.co/api/models?filter=gguf&sort=downloads&direction=-1&limit=70")
            publishers.forEach { author ->
                add(
                    "https://huggingface.co/api/models?author=$author&filter=gguf" +
                        "&sort=downloads&direction=-1&limit=12"
                )
            }
        }
        val searchEntries = LinkedHashMap<String, Entry>()
        queries.map { url ->
            async(Dispatchers.IO) {
                runCatching { getJson(url) }.getOrNull()
            }
        }.awaitAll().forEach { root ->
            val array = root as? JsonArray ?: return@forEach
            array.forEach { element ->
                val obj = element as? JsonObject ?: return@forEach
                val entry = parseEntry(obj) ?: return@forEach
                searchEntries.putIfAbsent(entry.repo, entry)
            }
        }
        onLine("найдено репозиториев: ${searchEntries.size}")
        if (searchEntries.isEmpty()) return@coroutineScope emptyList()

        // Prefer known publishers and popular repositories; cap the tree lookups.
        val ordered = searchEntries.values.sortedWith(
            compareByDescending<Entry> { it.reputable }
                .thenByDescending { it.downloads }
        ).take(MAX_DETAILS)

        val semaphore = Semaphore(4)
        val specs = ordered.map { entry ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    runCatching { fetchTree(entry) }.getOrNull()
                }
            }
        }.awaitAll().filterNotNull()

        onLine("проверено файлов: ${specs.size}")
        specs.distinctBy { it.id }
    }

    private fun fetchTree(entry: Entry): ModelSpec? {
        val root = getJson("https://huggingface.co/api/models/${entry.repo}/tree/main?recursive=true")
            as? JsonArray ?: return null
        val files = LinkedHashMap<String, Long>()
        root.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val path = obj["path"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val size = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L
            if (!path.endsWith(".gguf", ignoreCase = true) || size <= 0L) return@forEach
            files[path] = size
        }
        if (files.isEmpty()) return null

        val quants = files.mapNotNull { (path, size) ->
            val label = quantLabelOf(path) ?: return@mapNotNull null
            VerifiedQuant(label, path, size)
        }.distinctBy { it.label }
        if (quants.isEmpty()) return null

        // Prefer the usual Q4_K_M file; otherwise the closest known quant.
        val chosen = quants.firstOrNull { it.label == "Q4_K_M" }
            ?: quants.firstOrNull { it.label == "Q4_K_S" }
            ?: quants.minByOrNull { Quants.find(it.label).quality }
            ?: return null

        val name = displayName(entry.repo)
        val family = familyOf(entry.repo)
        val tags = entry.tags.lowercase()
        val lower = entry.repo.lowercase()
        val code = lower.contains("coder") || lower.contains("code") || tags.contains("code")
        val reasoning = lower.contains("r1") || lower.contains("reason") ||
            lower.contains("qwq") || lower.contains("think") || lower.contains("deepseek-r1") ||
            lower.contains("qwen3")
        val uncensored = lower.contains("abliterated") || lower.contains("uncensored") ||
            lower.contains("dolphin") || lower.contains("hermes")
        val tools = entry.tags.contains("tool", true) || entry.tags.contains("function", true) ||
            (lower.contains("instruct") && !reasoning)
        val params = paramsOf(entry.repo) ?: estimateParams(chosen.sizeBytes)
        val sizeGb = chosen.sizeBytes / 1_073_741_824.0
        val minRam = ceil(sizeGb * 1.55).roundToInt().coerceIn(3, 32)
        val traits = buildList {
            if (code) add("code")
            if (reasoning) add("reasoning")
            if (params <= 3.2) add("fast")
            if (params >= 7.0) add("smart")
            if (tools) add("tools")
            if (uncensored) add("uncensored")
            if (entry.downloads >= 100_000L) add("popular")
        }
        val id = "hf-" + entry.repo.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(96)

        return ModelSpec(
            id = id,
            name = name,
            family = family,
            vendor = vendorOf(entry.repo),
            paramsB = params,
            sizeBytes = chosen.sizeBytes,
            contextTrain = if (lower.contains("qwen2.5") || lower.contains("qwen3")) 32768 else 8192,
            kvBytesPerToken = (params * 22_000.0).toInt().coerceIn(12_288, 393_216),
            supportsTools = tools,
            reasoning = reasoning,
            baseTokPerSec = (48.0 / params.coerceAtLeast(0.4)).toFloat().coerceIn(2.5f, 60f),
            minRamGb = minRam,
            traits = traits,
            repo = entry.repo,
            file = chosen.file,
            sha256 = "",
            blurb = "Hugging Face · ${entry.repo} · ${entry.downloads} загрузок",
            quant = chosen.label,
            uncensored = uncensored,
            sizeExact = true,
            quants = quants,
            downloads = entry.downloads,
            gated = entry.gated
        )
    }

    private fun parseEntry(obj: JsonObject): Entry? {
        val repo = obj["id"]?.jsonPrimitive?.contentOrNull ?: return null
        if (repo.isBlank() || repo.count { it == '/' } != 1) return null
        val gated = runCatching {
            obj["gated"]?.jsonPrimitive?.booleanOrNull == true ||
                obj["gated"]?.jsonPrimitive?.contentOrNull == "auto" ||
                obj["gated"]?.jsonPrimitive?.contentOrNull == "manual"
        }.getOrDefault(false)
        val private = runCatching { obj["private"]?.jsonPrimitive?.booleanOrNull == true }.getOrDefault(false)
        if (gated || private) return null
        if (!repo.contains("gguf", true) && !repo.contains("GGUF")) return null
        val tags = runCatching {
            obj["tags"]?.jsonArray?.joinToString(" ") { it.jsonPrimitive.contentOrNull.orEmpty() }
        }.getOrNull().orEmpty()
        val downloads = runCatching { obj["downloads"]?.jsonPrimitive?.longOrNull ?: 0L }.getOrDefault(0L)
        val author = repo.substringBefore('/')
        val reputable = publishers.any { it.equals(author, ignoreCase = true) } ||
            listOf("bartowski", "unsloth", "lmstudio-community", "mradermacher")
                .any { author.contains(it, ignoreCase = true) }
        return Entry(repo, downloads, tags, gated, reputable)
    }

    private fun getJson(url: String): Any? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string().orEmpty()
            return json.parseToJsonElement(body)
        }
    }

    // --------------------------------------------------------------- cache

    private fun readCache(maxAgeMs: Long): List<ModelSpec> = runCatching {
        if (!cacheFile.isFile) return emptyList()
        if (maxAgeMs != Long.MAX_VALUE && System.currentTimeMillis() - cacheFile.lastModified() > maxAgeMs) {
            return emptyList()
        }
        cacheFile.readLines().drop(1).mapNotNull { line -> parseCacheLine(line) }
    }.getOrDefault(emptyList())

    private fun writeCache(models: List<ModelSpec>) {
        runCatching {
            val text = buildString {
                append("v1\n")
                models.forEach { m ->
                    append(
                        listOf(
                            m.id, m.name, m.family, m.vendor, m.paramsB.toString(), m.sizeBytes.toString(),
                            m.contextTrain.toString(), m.kvBytesPerToken.toString(), m.supportsTools.toString(),
                            m.reasoning.toString(), m.baseTokPerSec.toString(), m.minRamGb.toString(),
                            m.traits.joinToString("|"), m.repo, m.file, m.quant, m.uncensored.toString(),
                            m.downloads.toString(),
                            m.quants.joinToString(",") { "${it.label}:${it.file}:${it.sizeBytes}" }
                        ).joinToString("\t") { esc(it) }
                    ).append('\n')
                }
            }
            cacheFile.writeText(text)
        }
    }

    private fun parseCacheLine(line: String): ModelSpec? {
        val f = line.split('\t')
        if (f.size < 19) return null
        return runCatching {
            val quants = f[18].split(',').mapNotNull { part ->
                val bits = part.split(':')
                if (bits.size < 3) return@mapNotNull null
                val size = bits[2].toLongOrNull() ?: return@mapNotNull null
                VerifiedQuant(bits[0], bits[1], size)
            }
            ModelSpec(
                id = f[0], name = f[1], family = f[2], vendor = f[3],
                paramsB = f[4].toDouble(), sizeBytes = f[5].toLong(),
                contextTrain = f[6].toInt(), kvBytesPerToken = f[7].toInt(),
                supportsTools = f[8].toBoolean(), reasoning = f[9].toBoolean(),
                baseTokPerSec = f[10].toFloat(), minRamGb = f[11].toInt(),
                traits = f[12].split('|').filter { it.isNotBlank() },
                repo = f[13], file = f[14], sha256 = "", quant = f[15],
                uncensored = f[16].toBoolean(), downloads = f[17].toLong(),
                quants = quants, sizeExact = true,
                blurb = "Hugging Face · ${f[13]}"
            )
        }.getOrNull()
    }

    private fun esc(value: String): String =
        value.replace('\t', ' ').replace('\n', ' ').trim()

    private data class Entry(
        val repo: String,
        val downloads: Long,
        val tags: String,
        val gated: Boolean,
        val reputable: Boolean
    )

    private companion object {
        const val UA = "Lumen/2.0 (Android; local model store)"
        const val FRESH_MS = 24L * 60L * 60L * 1000L
        const val MAX_DETAILS = 72
    }
}

/** Pulls a known quant label out of a GGUF file name. */
internal fun quantLabelOf(path: String): String? {
    val name = path.substringAfterLast('/').uppercase()
    return Quants.all.map { it.label }.sortedByDescending { it.length }
        .firstOrNull { label ->
            name.contains("-$label.") || name.contains(".$label.") ||
                name.contains("_$label.") || name.endsWith("$label.GGUF")
        }
}

internal fun paramsOf(repo: String): Double? {
    val name = repo.substringAfterLast('/')
    val patterns = listOf(
        Regex("(?i)(\\d+(?:\\.\\d+)?)\\s*[bB](?:[-_.]|$)"),
        Regex("(?i)[-_.](\\d+(?:\\.\\d+)?)[bB](?:[-_.]|$)")
    )
    patterns.forEach { pattern ->
        val match = pattern.find(name) ?: return@forEach
        val value = match.groupValues[1].toDoubleOrNull() ?: return@forEach
        if (value in 0.2..120.0) return value
    }
    return null
}

private fun estimateParams(sizeBytes: Long): Double =
    (sizeBytes / 1_073_741_824.0 / 0.68).coerceIn(0.3, 80.0)

private fun familyOf(repo: String): String {
    val name = repo.substringAfterLast('/').lowercase()
    return when {
        name.startsWith("qwen") -> "Qwen"
        name.startsWith("llama") || name.startsWith("meta-llama") || name.startsWith("tinyllama") -> "Llama"
        name.startsWith("gemma") || name.startsWith("codegemma") -> "Gemma"
        name.startsWith("mistral") || name.startsWith("ministral") || name.startsWith("mixtral") -> "Mistral"
        name.startsWith("deepseek") -> "DeepSeek"
        name.startsWith("phi") -> "Phi"
        name.startsWith("smollm") -> "SmolLM"
        name.startsWith("granite") -> "Granite"
        name.startsWith("hermes") -> "Hermes"
        name.startsWith("yi-") || name.startsWith("yi") -> "Yi"
        name.startsWith("falcon") -> "Falcon"
        name.startsWith("olmo") -> "OLMo"
        name.startsWith("internlm") -> "InternLM"
        name.startsWith("nemotron") -> "NVIDIA"
        else -> repo.substringAfterLast('/').substringBefore('-').replaceFirstChar { it.uppercase() }
    }
}

private fun vendorOf(repo: String): String {
    val author = repo.substringBefore('/')
    return when {
        author.equals("bartowski", true) -> "bartowski"
        author.equals("unsloth", true) -> "unsloth"
        author.equals("lmstudio-community", true) -> "LM Studio"
        author.equals("mradermacher", true) -> "mradermacher"
        author.equals("Qwen", true) -> "Alibaba"
        author.equals("google", true) -> "Google"
        author.equals("microsoft", true) -> "Microsoft"
        author.equals("mistralai", true) -> "Mistral AI"
        author.equals("deepseek-ai", true) -> "DeepSeek"
        author.equals("HuggingFaceTB", true) -> "Hugging Face"
        author.equals("ibm-granite", true) -> "IBM"
        author.equals("NousResearch", true) -> "Nous Research"
        author.equals("meta-llama", true) -> "Meta"
        author.equals("TheBloke", true) -> "TheBloke"
        else -> author
    }
}

private fun displayName(repo: String): String {
    val raw = repo.substringAfterLast('/')
    return raw
        .removeSuffix("-GGUF")
        .removeSuffix("-gguf")
        .replace('-', ' ')
        .replace('_', ' ')
        .replace(Regex("\\s{2,}"), " ")
        .trim()
        .ifBlank { abs(repo.hashCode()).toString() }
}
