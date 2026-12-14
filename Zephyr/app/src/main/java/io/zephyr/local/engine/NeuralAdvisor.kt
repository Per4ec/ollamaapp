package io.zephyr.local.engine

import io.zephyr.local.data.HardwareProfile
import io.zephyr.local.data.HardwareProfiler
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.ModelFit
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.PerformanceModel
import io.zephyr.local.data.formatGigabytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class AdvisorResult(
    val speed: List<ModelSpec>,
    val brain: List<ModelSpec>,
    val coding: List<ModelSpec>,
    val note: String,
    val neural: Boolean,
    val threads: Int,
    val batch: Int,
    val context: Int
) {
    val everything: List<ModelSpec> get() = (speed + brain + coding).distinctBy { it.id }

    fun section(key: String): List<ModelSpec> = when (key) {
        "speed" -> speed
        "brain" -> brain
        "coding" -> coding
        else -> emptyList()
    }

    fun toJson(): String = buildString {
        append("{\"speed\":[")
        append(speed.joinToString(",") { "\"${it.id}\"" })
        append("],\"brain\":[")
        append(brain.joinToString(",") { "\"${it.id}\"" })
        append("],\"coding\":[")
        append(coding.joinToString(",") { "\"${it.id}\"" })
        append("],\"note\":\"")
        append(note.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " "))
        append("\",\"neural\":").append(neural)
        append(",\"threads\":").append(threads)
        append(",\"batch\":").append(batch)
        append(",\"context\":").append(context)
        append("}")
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun fromJson(raw: String?): AdvisorResult? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val root = json.parseToJsonElement(raw).jsonObject
                fun ids(key: String) = (root[key] as? JsonArray)
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    ?.mapNotNull { ModelCatalog.find(it) }
                    // Дедупликация: дубли id в секции роняли LazyColumn
                    // ("Key was already used") на экране выбора моделей.
                    ?.distinctBy { it.id }
                    ?: emptyList()
                val speed = ids("speed")
                val brain = ids("brain")
                val coding = ids("coding")
                if (speed.isEmpty() || brain.isEmpty() || coding.isEmpty()) return null
                AdvisorResult(
                    speed = speed,
                    brain = brain,
                    coding = coding,
                    note = root["note"]?.jsonPrimitive?.contentOrNull ?: "",
                    neural = root["neural"]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false,
                    threads = root["threads"]?.jsonPrimitive?.intOrNull ?: 4,
                    batch = root["batch"]?.jsonPrimitive?.intOrNull ?: 256,
                    context = root["context"]?.jsonPrimitive?.intOrNull ?: 8192
                )
            }.getOrNull()
        }
    }
}

/**
 * Uses the already downloaded Qwen model to reason about the device and choose
 * models per section. Falls back to the deterministic performance model when the
 * native engine is unavailable or the answer is not valid JSON.
 */
class HardwareAdvisor(private val engine: LlamaEngine) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun analyze(
        hw: HardwareProfile,
        onStage: (Float, String) -> Unit
    ): AdvisorResult = withContext(Dispatchers.Default) {
        val fits = ModelCatalog.all.map { PerformanceModel.fit(it, hw) }
        val (hSpeed, hBrain, hCoding) = PerformanceModel.heuristicSelection(hw)
        val fallback = AdvisorResult(
            speed = hSpeed,
            brain = hBrain,
            coding = hCoding,
            note = "Подобрано по профилю ${hw.socLabel}",
            neural = false,
            threads = HardwareProfiler.recommendedThreads(hw),
            batch = 256,
            context = 8192
        )

        onStage(0.12f, "Читаю характеристики устройства")
        if (!engine.isLoaded) {
            delay(500)
            onStage(0.85f, "Применяю профиль производительности")
            delay(300)
            return@withContext fallback
        }

        val candidates = fits.filter { it.fits }
        if (candidates.isEmpty()) return@withContext fallback

        onStage(0.18f, "Строю карту памяти и ядер")
        delay(300)

        val table = candidates.joinToString("\n") { f ->
            val s = f.spec
            "${s.id}|${s.paramsB}B|${formatGigabytes(s.sizeBytes)}GB|ctx${s.contextTrain}|" +
                (if (s.supportsTools) "tools" else "-") + "|" +
                (if (s.reasoning) "reasoning" else "-") + "|~${f.tokPerSec.toInt()}tok/s"
        }

        val prompt = buildString {
            append("<|im_start|>system\n")
            append("Ты — инженер по оптимизации локальных LLM на Android. Ты выбираешь модели под конкретное железо.\n")
            append("Правила: выбирай только из списка; модели должны реально помещаться в ОЗУ; ")
            append("в секцию speed — лёгкие 1-3B с tools; в brain — самые умные 7-8B; в coding — лучшие для программирования.\n")
            append("Отвечай ТОЛЬКО компактным JSON без markdown и пояснений.\n")
            append("<|im_end|>\n<|im_start|>user\n")
            append("Устройство: SoC ${hw.socLabel}, ОЗУ ${hw.ramGb} ГБ, ядер ${hw.cores}, ${hw.abi}.\n")
            append("Кандидаты (id|параметры|размер|обученный контекст|инструменты|reasoning|прогноз):\n")
            append(table)
            append("\n\nВерни JSON строго такого вида:\n")
            append("{\"speed\":[\"id\",\"id\",\"id\"],\"brain\":[\"id\",\"id\",\"id\"],\"coding\":[\"id\",\"id\",\"id\"],")
            append("\"threads\":").append(HardwareProfiler.recommendedThreads(hw))
            append(",\"batch\":256,\"context\":8192,\"note\":\"короткий вывод на русском до 12 слов\"}")
            append("\n<|im_end|>\n<|im_start|>assistant\n")
        }

        onStage(0.28f, "Локальная модель изучает ${candidates.size} кандидатов")
        val output = StringBuilder()
        val stats = engine.generate(
            prompt = prompt,
            maxTokens = 380,
            temperature = 0.15f,
            topK = 40,
            topP = 0.9f,
            repeatPenalty = 1.05f
        ) { token ->
            output.append(token)
            val ratio = (output.length / 500f).coerceAtMost(1f)
            onStage(0.28f + ratio * 0.55f, "Модель подбирает модели под твой телефон")
        }

        onStage(0.9f, "Проверяю совместимость и настройки")
        delay(200)

        if (stats == null) return@withContext fallback
        val parsed = parseAnswer(output.toString())
        if (parsed == null) return@withContext fallback

        val speed = sanitize(parsed.speed, candidates, preferLight = true)
        val brain = sanitize(parsed.brain, candidates, preferLight = false)
        val coding = sanitize(parsed.coding, candidates, preferCoding = true, preferLight = false)

        AdvisorResult(
            speed = speed,
            brain = brain,
            coding = coding,
            note = parsed.note.ifBlank { "Модель учла ${hw.socLabel} и ${hw.ramGb} ГБ ОЗУ" },
            neural = true,
            threads = parsed.threads.coerceIn(1, hw.cores),
            batch = parsed.batch.coerceIn(64, 1024),
            context = parsed.context.coerceIn(2048, 32768)
        )
    }

    private data class Parsed(
        val speed: List<String>,
        val brain: List<String>,
        val coding: List<String>,
        val note: String,
        val threads: Int,
        val batch: Int,
        val context: Int
    )

    private fun parseAnswer(raw: String): Parsed? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val slice = raw.substring(start, end + 1)
        val root = runCatching { json.parseToJsonElement(slice).jsonObject }.getOrNull() ?: return null

        fun ids(key: String): List<String> {
            val arr = root[key] as? JsonArray ?: return emptyList()
            return arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        }

        return Parsed(
            speed = ids("speed"),
            brain = ids("brain"),
            coding = ids("coding"),
            note = root["note"]?.jsonPrimitive?.contentOrNull ?: "",
            threads = root["threads"]?.jsonPrimitive?.intOrNull ?: 4,
            batch = root["batch"]?.jsonPrimitive?.intOrNull ?: 256,
            context = root["context"]?.jsonPrimitive?.intOrNull ?: 8192
        )
    }

    private fun sanitize(
        ids: List<String>,
        candidates: List<ModelFit>,
        preferLight: Boolean = false,
        preferCoding: Boolean = false
    ): List<ModelSpec> {
        val pool = candidates.associateBy { it.spec.id }
        val chosen = ids.mapNotNull { pool[it]?.spec }
            .filter { spec ->
                when {
                    preferCoding -> spec.isCoder || spec.supportsTools
                    preferLight -> spec.paramsB <= 3.2
                    else -> spec.paramsB >= 3.8
                }
            }
            .distinctBy { it.id }
            .toMutableList()

        if (chosen.size >= 3) return chosen.take(3)

        val fallbackPool = when {
            preferCoding -> candidates.sortedWith(
                compareByDescending<ModelFit> { it.spec.isCoder }
                    .thenByDescending { it.spec.quality * 10f + it.tokPerSec }
            )
            preferLight -> candidates.sortedBy { it.spec.paramsB }
            else -> candidates.sortedByDescending { it.spec.quality * 10f + it.tokPerSec }
        }
        for (fit in fallbackPool) {
            if (chosen.none { it.id == fit.spec.id }) chosen.add(fit.spec)
            if (chosen.size >= 3) break
        }
        if (chosen.size < 3) {
            ModelCatalog.all.forEach { spec ->
                if (chosen.none { it.id == spec.id }) chosen.add(spec)
            }
        }
        return chosen.take(3)
    }
}
