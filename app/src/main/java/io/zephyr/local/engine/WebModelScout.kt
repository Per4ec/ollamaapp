package io.zephyr.local.engine

import io.zephyr.local.data.AppLog
import io.zephyr.local.data.HardwareProfile
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.ModelFit
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.PerformanceModel
import io.zephyr.local.data.Quants
import io.zephyr.local.data.VerifiedQuant
import io.zephyr.local.data.formatTokensPerSec
import io.zephyr.local.data.paramsOf
import io.zephyr.local.data.quantLabelOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.coroutines.coroutineContext

/**
 * Web model scout for the first-run "Подбираю модели" step.
 *
 * Pipeline: English device-targeted search queries → DuckDuckGo HTML (Bing HTML
 * fallback) → candidate names from titles/snippets/page text (regex plus the
 * starter model via a GBNF JSON schema) → real verification through the public
 * Hugging Face search + repository-tree APIs. Nothing is hard-coded as a search
 * result; if the web is unreachable the deterministic local catalogue is used
 * and labelled as an offline fallback.
 */
class WebModelScout(
    private val engine: LlamaEngine
) {

    data class Result(
        val speed: List<ModelSpec>,
        val brain: List<ModelSpec>,
        val coding: List<ModelSpec>,
        val note: String,
        val verified: Int,
        val fromWeb: Boolean
    ) {
        val everything: List<ModelSpec> get() = (speed + brain + coding).distinctBy { it.id }
    }

    private data class Hit(val title: String, val url: String, val snippet: String)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        // Hard ceiling for a whole call: no request may hang the whole search.
        .callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private var queriesUsed = 0
    private var fetchesUsed = 0
    private var deadline = 0L

    suspend fun search(
        hw: HardwareProfile,
        onLine: (String) -> Unit,
        onProgress: (Float, String) -> Unit = { _, _ -> },
        online: Boolean = true
    ): Result = withContext(Dispatchers.IO) {
        queriesUsed = 0
        fetchesUsed = 0
        deadline = System.currentTimeMillis() + TOTAL_BUDGET_MS
        val soc = socMarketingName(hw)
        fun step(progress: Float, stage: String, extra: String = "") {
            val left = (timeLeft() / 1000).coerceAtLeast(0)
            AppLog.log(
                "[ModelSearch] step=stage progress=${"%.2f".format(progress)} left=${left}s " +
                    "stage=$stage $extra".trim()
            )
            onProgress(progress.coerceIn(0f, 1f), stage)
        }
        step(0.18f, "Проверяю устройство", "soc=$soc ram=${hw.ramGb}")
        onLine("Устройство: $soc · ${hw.ramGb} ГБ ОЗУ")
        onLine("ищу реальные GGUF-модели в интернете…")

        // No radio, no DNS wait: the deterministic catalogue is the honest answer.
        if (!online) {
            AppLog.log("[ModelSearch] step=offline progress=0.50 fallback=catalog")
            onLine("сети нет — беру проверенный каталог")
            step(0.52f, "Подбираю модели из каталога")
            val result = offlineFallback(
                hw,
                Triple(emptyList(), emptyList(), emptyList()),
                "Нет сети"
            )
            step(0.96f, "Готово")
            AppLog.log("[ModelSearch] step=done progress=1.00 offline=true")
            return@withContext result
        }

        step(0.20f, "Готовлю запросы")
        val queries = buildQueries(soc, hw, onLine)
        val hits = mutableListOf<Hit>()
        val corpus = StringBuilder()
        for ((index, query) in queries.withIndex()) {
            if (queriesUsed >= MAX_QUERIES || timeLeft() < 8_000L) break
            queriesUsed++
            step(
                (0.25f + index * 0.025f).coerceAtMost(0.38f),
                "Ищу в интернете"
            )
            AppLog.log("[ModelSearch] step=query n=$queriesUsed q=${query.take(80)}")
            onLine("запрос: $query")
            val result = runCatching { searchHtml(query) }.getOrDefault(emptyList())
            if (result.isNotEmpty()) {
                hits += result
                onLine("результатов: ${result.size}")
            } else {
                onLine("результатов: 0")
            }
        }

        // Fetch a few result pages for family/size mentions the snippets missed.
        val pageUrls = hits.map { it.url }.distinct()
            .filter { it.startsWith("http") }
            .take(MAX_PAGES)
        for ((index, url) in pageUrls.withIndex()) {
            if (fetchesUsed >= MAX_FETCHES || timeLeft() < 10_000L) break
            fetchesUsed++
            step(
                (0.40f + index * 0.02f).coerceAtMost(0.46f),
                "Читаю страницы"
            )
            AppLog.log("[ModelSearch] step=fetch url=${urlLabel(url)}")
            onLine("открываю ${urlLabel(url)}…")
            val text = runCatching { fetchPage(url) }.getOrDefault("")
            if (text.isNotBlank()) {
                corpus.append('\n').append(text.take(6_000))
                onLine("прочитал страницу")
            } else {
                onLine("страница недоступна, продолжаю")
            }
        }
        hits.forEach {
            corpus.append('\n').append(it.title).append('\n').append(it.snippet)
        }

        step(0.50f, "Разбираю результаты")
        onLine("разбираю результаты…")
        val names = LinkedHashSet<String>()
        names += runCatching { extractNames(corpus.toString()) }.getOrDefault(emptyList())
        AppLog.log("[ModelSearch] step=extract regex=${names.size}")
        if (!engine.isBusy && timeLeft() > 12_000L) {
            step(0.54f, "Разбираю кандидатов")
            names += runCatching { modelExtraction(corpus.toString(), onLine) }.getOrDefault(emptyList())
        } else {
            AppLog.log("[ModelSearch] step=extract llm_skip busy=${engine.isBusy} left=${timeLeft() / 1000}s")
            onLine("разбор моделью пропущен — иду по каталогу")
        }
        AppLog.log("[ModelSearch] step=extract total=${names.size}")
        onLine("кандидатов из веба: ${names.size}")

        val verified = mutableListOf<ModelSpec>()
        val maxVerify = names.take(10)
        for ((index, name) in maxVerify.withIndex()) {
            if (timeLeft() < 8_000L || fetchesUsed >= MAX_FETCHES - 1) break
            step(
                (0.58f + index * 0.016f).coerceAtMost(0.76f),
                "Проверяю на huggingface.co"
            )
            AppLog.log("[ModelSearch] step=verify name=${name.take(60)} left=${timeLeft() / 1000}s")
            onLine("проверяю ${name.take(48)}…")
            val spec = runCatching { verifyCandidate(name) }.getOrNull()
            if (spec != null && verified.none { it.repo == spec.repo }) {
                val fit = PerformanceModel.fit(spec, hw)
                if (fit.fits && fit.tokPerSec >= 4f) {
                    verified += spec
                    onLine(
                        "${spec.name} · ${spec.repo} · ${spec.quant} · ~" +
                            "${formatTokensPerSec(fit.tokPerSec)} ток/с"
                    )
                } else if (!fit.fits) {
                    onLine("${spec.name}: не влезает в ${hw.ramGb} ГБ ОЗУ")
                } else {
                    onLine("${spec.name}: слишком медленная для этого телефона")
                }
            } else {
                onLine("проверка не дала результата, продолжаю")
            }
        }

        val webNote = if (verified.isEmpty()) {
            "Веб-поиск не дал проверенных моделей"
        } else {
            "Проверено на huggingface.co: ${verified.size}"
        }

        step(0.82f, "Выбираю три модели")
        val triple = runCatching { pickCategories(hw, verified) }
            .getOrDefault(Triple(emptyList(), emptyList(), emptyList()))
        val incomplete = triple.first.isEmpty() || triple.second.isEmpty() || triple.third.isEmpty()
        if (incomplete) {
            onLine("веб-подбор неполный — дополняю проверенным каталогом")
            AppLog.log("[ModelSearch] step=fallback progress=0.86 reason=incomplete")
            step(0.86f, "Дополняю из каталога")
            val fallback = offlineFallback(hw, triple, webNote)
            step(0.96f, "Готово")
            AppLog.log("[ModelSearch] step=done progress=1.00 verified=${verified.size} fallback=true")
            return@withContext fallback
        }
        step(0.96f, "Готово")
        AppLog.log("[ModelSearch] step=done progress=1.00 verified=${verified.size}")
        Result(
            speed = triple.first,
            brain = triple.second,
            coding = triple.third,
            note = webNote,
            verified = verified.size,
            fromWeb = verified.isNotEmpty()
        )
    }

    /**
     * Grammar generation is a blocking native call. A coroutine timeout cannot
     * interrupt it, so the call runs on its own thread and the wall clock owns
     * the result: at 20 s the engine is stopped and the search continues with
     * the deterministic parser even if the native thread is still unwinding.
     */
    private suspend fun generateConstrained(
        prompt: String,
        grammar: String,
        maxChars: Int,
        maxTokens: Int,
        onLine: (String) -> Unit
    ): String? {
        if (engine.isBusy) {
            AppLog.log("[ModelSearch] step=llm_parse skip reason=busy")
            return null
        }
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "lumen-model-parse").apply { isDaemon = true }
        }
        val heartbeat = kotlinx.coroutines.CoroutineScope(coroutineContext).launch {
            var seconds = 0
            while (isActive) {
                delay(3_000L)
                seconds += 3
                AppLog.log("[ModelSearch] step=llm_parse elapsed=${seconds}s")
                onLine("разбираю кандидатов… ${seconds.coerceAtLeast(3)} с")
            }
        }
        return try {
            val future = executor.submit<String?> {
                runCatching {
                    engine.generateGrammar(prompt, grammar, maxChars, maxTokens)
                }.onFailure {
                    AppLog.log("[ModelSearch] step=llm_parse error=${it.message}")
                }.getOrNull()
            }
            withContext(Dispatchers.IO) {
                try {
                    future.get(LLM_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                } catch (t: java.util.concurrent.TimeoutException) {
                    AppLog.log("[ModelSearch] step=llm_parse timeout=${LLM_TIMEOUT_MS}ms — stop")
                    onLine("разбор затянулся — переключаюсь на каталог")
                    runCatching { engine.stop() }
                    // Give the native loop a moment to notice the abort flag.
                    runCatching { future.get(2, TimeUnit.SECONDS) }
                    null
                } catch (t: Throwable) {
                    AppLog.log("[ModelSearch] step=llm_parse failed=${t.message}")
                    runCatching { engine.stop() }
                    null
                }
            }
        } finally {
            heartbeat.cancel()
            executor.shutdownNow()
        }
    }

    // ------------------------------------------------------------ queries

    private suspend fun buildQueries(soc: String, hw: HardwareProfile, onLine: (String) -> Unit): List<String> {
        val ram = hw.ramGb
        val base = mutableListOf(
            "best small local LLM Android phone $soc ${ram}GB RAM GGUF Q4",
            "fastest GGUF model tokens per second Android $soc benchmark",
            "smartest local LLM that fits ${ram}GB RAM phone GGUF",
            "best coding LLM for mobile GGUF Qwen coder small"
        )
        // Up to two query variants proposed by the model itself (grammar JSON).
        runCatching {
            if (!engine.isLoaded) return@runCatching
            val prompt = buildString {
                append("Device: ").append(soc).append(", ").append(ram).append(" GB RAM, ")
                append(hw.cores).append(" CPU cores. Suggest two short English web search queries ")
                append("to find the best small GGUF language models that run locally on this phone. ")
                append("Return JSON only.")
            }
            val raw = generateConstrained(prompt, QUERY_GRAMMAR, maxChars = 420, maxTokens = 80, onLine)
                ?: return@runCatching
            val root = json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching
            val arr = root["queries"] as? JsonArray ?: return@runCatching
            val proposed = arr.mapNotNull { it.jsonPrimitive.contentOrNull }
                .filter { it.length in 8..110 }
                .take(2)
            proposed.forEach {
                base += it
                onLine("вариант модели: $it")
            }
        }
        return base.distinct().take(MAX_QUERIES)
    }

    // ------------------------------------------------------------- search

    private fun searchHtml(query: String): List<Hit> {
        if (fetchesUsed >= MAX_FETCHES || timeLeft() < 4_000L) return emptyList()
        fetchesUsed++
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val ddg = runCatching {
            get("https://html.duckduckgo.com/html/?q=$encoded&kl=us-en")
        }.getOrNull()
        if (!ddg.isNullOrBlank()) {
            val hits = parseDuckDuckGo(ddg)
            if (hits.isNotEmpty()) return hits
        }
        if (fetchesUsed >= MAX_FETCHES || timeLeft() < 4_000L) return emptyList()
        fetchesUsed++
        val bing = runCatching {
            get("https://www.bing.com/search?q=$encoded&setlang=en&cc=us")
        }.getOrNull()
        return if (bing.isNullOrBlank()) emptyList() else parseBing(bing)
    }

    private fun parseDuckDuckGo(html: String): List<Hit> {
        val out = mutableListOf<Hit>()
        val link = Regex(
            "<a[^>]+class=\"result__a\"[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>",
            RegexOption.DOT_MATCHES_ALL
        )
        val snippet = Regex(
            "<(?:a|div)[^>]+class=\"result__snippet\"[^>]*>(.*?)</(?:a|div)>",
            RegexOption.DOT_MATCHES_ALL
        )
        val snippets = snippet.findAll(html).map { clean(it.groupValues[1]) }.toList()
        link.findAll(html).take(10).forEachIndexed { index, match ->
            val url = decodeDuckUrl(match.groupValues[1])
            val title = clean(match.groupValues[2])
            if (url.isNotBlank() && title.isNotBlank()) {
                out += Hit(title, url, snippets.getOrElse(index) { "" })
            }
        }
        return out
    }

    private fun parseBing(html: String): List<Hit> {
        val out = mutableListOf<Hit>()
        val block = Regex(
            "<li[^>]+class=\"b_algo\"[^>]*>(.*?)</li>",
            RegexOption.DOT_MATCHES_ALL
        )
        block.findAll(html).take(10).forEach { match ->
            val body = match.groupValues[1]
            val link = Regex("<h2[^>]*>\\s*<a[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>")
                .find(body) ?: return@forEach
            val snippet = Regex("<p[^>]*>(.*?)</p>", RegexOption.DOT_MATCHES_ALL)
                .find(body)?.groupValues?.get(1).orEmpty()
            val url = link.groupValues[1]
            val title = clean(link.groupValues[2])
            if (title.isNotBlank()) out += Hit(title, url, clean(snippet))
        }
        return out
    }

    private fun decodeDuckUrl(raw: String): String {
        val decoded = raw.replace("&amp;", "&")
        val target = decoded.substringAfter("uddg=", "")
        return if (target.isNotBlank()) {
            runCatching { URLDecoder.decode(target.substringBefore("&"), "UTF-8") }.getOrDefault(target)
        } else decoded
    }

    /** Host only, so the feed line stays short and readable. */
    private fun urlLabel(url: String): String = url
        .removePrefix("https://")
        .removePrefix("http://")
        .substringBefore('/')
        .take(32)

    private fun fetchPage(url: String): String =
        runCatching { get(url) }.getOrNull()
            ?.let { stripHtml(it).take(6_000) }
            .orEmpty()

    private fun get(url: String): String {
        if (timeLeft() < 2_000L) return ""
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) Lumen/2.0")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) ""
            else response.body?.string().orEmpty()
        }
    }

    // --------------------------------------------------------- candidates

    private fun extractNames(text: String): List<String> {
        val families = "Qwen(?:2\\.5|3)?(?:[- ]?Coder)?|Llama[- ]?[0-9.]+|Gemma[- ]?[0-9.]*|" +
            "Mistral(?:[- ]?Nemo)?|Ministral|DeepSeek[- ]?R1(?:[- ]?Distill)?|Phi[- ]?[0-9.]+|" +
            "SmolLM2?|Granite[- ]?[0-9.]*|Hermes[- ]?[0-9.]*|Yi[- ]?[0-9.]*|Falcon[- ]?[0-9.]*|" +
            "OLMo[- ]?[0-9.]*|InternLM[- ]?[0-9.]*|Nemotron(?:[- ]?Mini)?|TinyLlama|CodeQwen"
        val patterns = listOf(
            Regex("(?i)\\b($families)[\\s\\-_]?(\\d+(?:\\.\\d+)?)\\s*[bB]\\b"),
            Regex("(?i)\\b(\\d+(?:\\.\\d+)?)\\s*[bB]\\s+($families)\\b")
        )
        val out = LinkedHashSet<String>()
        patterns.forEachIndexed { index, pattern ->
            pattern.findAll(text).take(24).forEach { match ->
                val family: String
                val size: String
                if (index == 0) {
                    family = match.groupValues[1]
                    size = match.groupValues[2]
                } else {
                    size = match.groupValues[1]
                    family = match.groupValues[2]
                }
                val cleanFamily = family.replace(Regex("(?i)qwen25"), "Qwen2.5")
                out += "${cleanFamily.trim()} $size B"
            }
        }
        return out.toList()
    }

    private suspend fun modelExtraction(corpus: String, onLine: (String) -> Unit): List<String> {
        if (corpus.isBlank() || !engine.isLoaded || timeLeft() < 8_000L) return emptyList()
        return runCatching {
            val prompt = buildString {
                append("From the web text below, list every local LLM family and parameter size ")
                append("mentioned (for example \"Qwen2.5 7B\"). Only JSON matching the schema.\n")
                append(corpus.take(5_000))
            }
            val raw = generateConstrained(prompt, MODEL_GRAMMAR, maxChars = 900, maxTokens = 160, onLine)
                ?: return emptyList()
            val root = json.parseToJsonElement(raw) as? JsonObject ?: return emptyList()
            val models = root["models"] as? JsonArray ?: return emptyList()
            val names = models.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                obj["name"]?.jsonPrimitive?.contentOrNull
            }.filter { it.length in 3..70 }
            if (names.isNotEmpty()) onLine("модель предложила: ${names.take(3).joinToString(", ")}")
            names
        }.getOrDefault(emptyList())
    }

    // --------------------------------------------------------- verification

    private fun verifyCandidate(name: String): ModelSpec? {
        if (timeLeft() < 4_000L || fetchesUsed >= MAX_FETCHES) return null
        fetchesUsed++
        val query = java.net.URLEncoder.encode("$name GGUF", "UTF-8")
        val listUrl = "https://huggingface.co/api/models?search=$query&filter=gguf" +
            "&sort=downloads&direction=-1&limit=10"
        val root = runCatching { json.parseToJsonElement(get(listUrl)) }.getOrNull() as? JsonArray
            ?: return null
        val entries = root.mapNotNull { it as? JsonObject }
        val chosen = entries.firstOrNull { obj ->
            val repo = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val gated = obj["gated"]?.jsonPrimitive?.let {
                it.booleanOrNull == true || it.contentOrNull == "auto" || it.contentOrNull == "manual"
            } ?: false
            repo.count { it == '/' } == 1 && !gated && !repo.substringAfterLast('/').contains("mmproj", true)
        } ?: return null
        val repo = chosen["id"]!!.jsonPrimitive.contentOrNull!!
        val downloads = chosen["downloads"]?.jsonPrimitive?.longOrNull ?: 0L
        val tags = chosen["tags"]?.jsonArray?.joinToString(" ") {
            it.jsonPrimitive.contentOrNull.orEmpty()
        }.orEmpty()

        if (fetchesUsed >= MAX_FETCHES || timeLeft() < 4_000L) return null
        fetchesUsed++
        val tree = runCatching {
            json.parseToJsonElement(
                get("https://huggingface.co/api/models/$repo/tree/main?recursive=true")
            )
        }.getOrNull() as? JsonArray ?: return null
        val files = LinkedHashMap<String, Long>()
        tree.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val path = obj["path"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val size = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L
            if (path.endsWith(".gguf", true) && size > 0L) files[path] = size
        }
        val quants = files.mapNotNull { (path, size) ->
            val label = quantLabelOf(path) ?: return@mapNotNull null
            VerifiedQuant(label, path, size)
        }.distinctBy { it.label }
        if (quants.isEmpty()) return null
        val chosenQuant = quants.firstOrNull { it.label == "Q4_K_M" }
            ?: quants.firstOrNull { it.label == "Q4_K_S" }
            ?: quants.minByOrNull { Quants.find(it.label).quality }
            ?: return null

        val lower = repo.lowercase()
        val code = lower.contains("coder") || lower.contains("code") || tags.contains("code", true)
        val reasoning = lower.contains("r1") || lower.contains("reason") ||
            lower.contains("qwq") || lower.contains("qwen3")
        val uncensored = lower.contains("abliterated") || lower.contains("uncensored") ||
            lower.contains("dolphin") || lower.contains("hermes")
        val tools = tags.contains("tool", true) || tags.contains("function", true) ||
            (lower.contains("instruct") && !reasoning)
        val params = paramsOf(repo) ?: (chosenQuant.sizeBytes / 1_073_741_824.0 / 0.68)
        val sizeGb = chosenQuant.sizeBytes / 1_073_741_824.0
        val minRam = ceil(sizeGb * 1.55).roundToInt().coerceIn(3, 32)
        val family = repo.substringAfterLast('/').lowercase().let {
            when {
                it.startsWith("qwen") -> "Qwen"
                it.startsWith("llama") || it.startsWith("meta-llama") -> "Llama"
                it.startsWith("gemma") -> "Gemma"
                it.startsWith("mistral") || it.startsWith("ministral") -> "Mistral"
                it.startsWith("deepseek") -> "DeepSeek"
                it.startsWith("phi") -> "Phi"
                it.startsWith("smollm") -> "SmolLM"
                it.startsWith("granite") -> "Granite"
                it.startsWith("hermes") -> "Hermes"
                it.startsWith("yi") -> "Yi"
                it.startsWith("falcon") -> "Falcon"
                it.startsWith("olmo") -> "OLMo"
                it.startsWith("internlm") -> "InternLM"
                else -> repo.substringAfterLast('/').substringBefore('-')
            }
        }
        val name = repo.substringAfterLast('/')
            .removeSuffix("-GGUF").removeSuffix("-gguf")
            .replace('-', ' ').replace('_', ' ')
            .replace(Regex("\\s{2,}"), " ").trim()
        val traits = buildList {
            if (code) add("code")
            if (reasoning) add("reasoning")
            if (params <= 3.2) add("fast")
            if (params >= 7.0) add("smart")
            if (tools) add("tools")
            if (uncensored) add("uncensored")
            if (downloads >= 100_000L) add("popular")
        }
        val id = "web-" + repo.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(92)
        return ModelSpec(
            id = id,
            name = name.ifBlank { repo },
            family = family,
            vendor = repo.substringBefore('/'),
            paramsB = params.coerceAtLeast(0.3),
            sizeBytes = chosenQuant.sizeBytes,
            contextTrain = if (lower.contains("qwen2.5") || lower.contains("qwen3")) 32768 else 8192,
            kvBytesPerToken = (params * 22_000.0).toInt().coerceIn(12_288, 393_216),
            supportsTools = tools,
            reasoning = reasoning,
            baseTokPerSec = (48.0 / params.coerceAtLeast(0.4)).toFloat().coerceIn(2.5f, 60f),
            minRamGb = minRam,
            traits = traits,
            repo = repo,
            file = chosenQuant.file,
            sha256 = "",
            blurb = "Найдено в веб-поиске · $repo",
            quant = chosenQuant.label,
            uncensored = uncensored,
            sizeExact = true,
            quants = quants,
            downloads = downloads
        )
    }

    // ------------------------------------------------------------- picking

    private fun pickCategories(
        hw: HardwareProfile,
        verified: List<ModelSpec>
    ): Triple<List<ModelSpec>, List<ModelSpec>, List<ModelSpec>> {
        if (verified.isEmpty()) return Triple(emptyList(), emptyList(), emptyList())
        val fits = verified.map { PerformanceModel.fit(it, hw) }
            .filter { it.fits && it.tokPerSec >= 4f }
        if (fits.isEmpty()) return Triple(emptyList(), emptyList(), emptyList())
        val families = mutableSetOf<String>()

        fun choose(candidates: List<ModelFit>): List<ModelSpec> {
            val picked = candidates
                .sortedByDescending { it.score }
                .firstOrNull { families.add(it.spec.family) }
                ?: candidates.firstOrNull { families.add(it.spec.family) }
            return picked?.let { listOf(it.spec) } ?: emptyList()
        }

        val speed = choose(fits.filter { it.spec.paramsB <= 3.2 }
            .sortedByDescending { it.tokPerSec })
        val brain = choose(fits.filter { it.spec.paramsB >= 4.0 }
            .sortedByDescending { it.spec.paramsB * 2 + it.spec.quality })
        val coding = choose(fits.filter { it.spec.isCoder }
            .ifEmpty { fits.filter { it.spec.supportsTools } }
            .ifEmpty { fits }
            .sortedByDescending { (if (it.spec.isCoder) 100f else 0f) + it.score })
        val reasoning = fits.firstOrNull { it.spec.reasoning && it.spec.family !in families }
        return Triple(
            speed.ifEmpty { brain.ifEmpty { listOf(fits.first().spec) } },
            brain.ifEmpty { speed },
            coding.ifEmpty { reasoning?.let { listOf(it.spec) } ?: speed }
        )
    }

    private fun offlineFallback(
        hw: HardwareProfile,
        partial: Triple<List<ModelSpec>, List<ModelSpec>, List<ModelSpec>>,
        note: String
    ): Result {
        val pool = ModelCatalog.all.map { PerformanceModel.fit(it, hw) }
            .filter { it.fits }
            .ifEmpty { ModelCatalog.all.map { PerformanceModel.fit(it, hw) } }
        val (speed, brain, coding) = PerformanceModel.heuristicSelection(hw)
        fun fill(got: List<ModelSpec>, fallback: List<ModelSpec>): List<ModelSpec> =
            (got + fallback).distinctBy { it.family }.ifEmpty { fallback }
        val s = fill(partial.first, speed).take(1)
        val b = fill(partial.second, brain).distinctBy { it.family }.take(1)
        val c = fill(
            partial.third,
            coding.filter { spec -> spec.family !in (s + b).map { it.family } }
                .ifEmpty { pool.map { it.spec } }
        ).take(1)
        val result = Result(
            speed = s,
            brain = b,
            coding = c,
            note = "$note · офлайн-каталог",
            verified = partial.first.size + partial.second.size + partial.third.size,
            fromWeb = partial.first.isNotEmpty()
        )
        AppLog.log("[Scout] offline fallback: ${result.everything.joinToString { it.repo }}")
        return result
    }

    // -------------------------------------------------------------- utils

    private fun timeLeft(): Long = deadline - System.currentTimeMillis()

    private fun socMarketingName(hw: HardwareProfile): String {
        val raw = listOf(hw.soc, hw.hardware, hw.board)
            .firstOrNull { it.isNotBlank() && !it.equals("unknown", true) }
            .orEmpty()
            .replace('_', ' ')
            .replace(Regex("\\s{2,}"), " ")
            .trim()
        val maker = hw.socManufacturer
            .replace('_', ' ')
            .replaceFirstChar { it.uppercase() }
            .trim()
        return if (maker.isNotBlank() && !raw.startsWith(maker, true)) "$maker $raw" else raw
    }

    private fun stripHtml(html: String): String =
        html
            .replace(Regex("(?is)<script.*?</script>"), " ")
            .replace(Regex("(?is)<style.*?</style>"), " ")
            .replace(Regex("(?is)<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s{2,}"), " ")
            .trim()

    private fun clean(html: String): String = stripHtml(html)

    private companion object {
        const val MAX_QUERIES = 6
        const val MAX_FETCHES = 10
        const val MAX_PAGES = 2
        const val TOTAL_BUDGET_MS = 75_000L
        /** Hard wall-clock limit for one grammar-constrained extraction. */
        const val LLM_TIMEOUT_MS = 20_000L

        /** Two short English search queries proposed by the starter model. */
        const val QUERY_GRAMMAR = """
            root ::= "{\"queries\":[" query ("," query)? "]}"
            query ::= "\"" qchar{6,100} "\""
            qchar ::= [^"\\]
        """

        /** Real model names/sizes extracted from web text. Up to six entries. */
        const val MODEL_GRAMMAR = """
            root ::= "{\"models\":[" model ("," model)* "]}"
            model ::= "{\"name\":\"" name "\",\"tps\":" tps "}"
            name ::= nchar{3,64}
            nchar ::= [a-zA-Z0-9 ._-]
            tps ::= number | "null"
            number ::= [0-9]{1,3} ("." [0-9]{1,2})?
        """
    }
}
