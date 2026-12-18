package io.zephyr.local.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Real GGUF catalogue. Sizes and SHA-256 digests were read from the Hugging Face
 * API (blobs=true) for the exact Q4_K_M file of every repository.
 */
/** One GGUF quantisation level with an approximate bits-per-weight. */
data class QuantOption(
    val label: String,
    val bitsPerWeight: Float,
    /** 1 (smallest) .. 7 (closest to full precision). */
    val quality: Int
)

object Quants {
    val all: List<QuantOption> = listOf(
        QuantOption("Q2_K", 2.95f, 1),
        QuantOption("Q3_K_M", 3.85f, 2),
        QuantOption("Q4_K_S", 4.45f, 3),
        QuantOption("Q4_K_M", 4.85f, 4),
        QuantOption("Q5_K_M", 5.65f, 5),
        QuantOption("Q6_K", 6.55f, 6),
        QuantOption("Q8_0", 8.50f, 7)
    )

    fun find(label: String?): QuantOption =
        all.firstOrNull { it.label.equals(label.orEmpty(), ignoreCase = true) } ?: all[3]

    fun labelOf(label: String?): String = find(label).label
}

@Serializable
data class ModelSpec(
    val id: String,
    val name: String,
    val family: String,
    val vendor: String,
    val paramsB: Double,
    val sizeBytes: Long,
    val contextTrain: Int,
    val kvBytesPerToken: Int,
    val supportsTools: Boolean,
    val reasoning: Boolean,
    val baseTokPerSec: Float,
    val minRamGb: Int,
    val traits: List<String>,
    val repo: String,
    val file: String,
    val sha256: String,
    val blurb: String,
    /** Quant this entry points at. The catalogue defaults to the verified Q4_K_M. */
    val quant: String = "Q4_K_M",
    /** Abliterated / uncensored weights of the same class. */
    val uncensored: Boolean = false,
    /** False for derived quants whose size is estimated until the server answers. */
    val sizeExact: Boolean = true,
    /** Real quant files discovered in a dynamic Hugging Face repository. */
    val quants: List<VerifiedQuant> = emptyList(),
    val downloads: Long = 0L,
    val gated: Boolean = false
) {
    val quality: Int get() = when {
        paramsB < 1.0 -> 1
        paramsB < 2.0 -> 2
        paramsB < 4.0 -> 3
        paramsB < 8.0 -> 4
        else -> 5
    }

    val isCoder: Boolean get() = traits.contains("code")
    val isFast: Boolean get() = paramsB <= 3.0
    val isSmart: Boolean get() = paramsB >= 7.0

    val downloadUrl: String
        get() = "https://huggingface.co/$repo/resolve/main/${file.replace(" ", "%20")}?download=true"

    /** Real, verified quantisation files for this model on Hugging Face. */
    val quantOptions: List<VerifiedQuant>
        get() = if (quants.isNotEmpty()) {
            quants
        } else {
            VerifiedQuants.forModel(id, quant, file, sizeBytes)
        }

    private fun exactQuant(label: String): VerifiedQuant? {
        val wanted = label.trim()
        if (wanted.isEmpty()) return null
        return quantOptions.firstOrNull { it.label.equals(wanted, ignoreCase = true) }
    }

    /** True only when the requested quant really exists in the repository. */
    fun hasQuant(label: String): Boolean = exactQuant(label) != null

    /** Exact byte size of a verified quant file; falls back to the catalogue file. */
    fun sizeAt(label: String): Long =
        exactQuant(label)?.sizeBytes
            ?: VerifiedQuants.find(id, label)?.sizeBytes
            ?: sizeBytes

    /** Exact GGUF filename of a verified quant file. */
    fun fileAt(label: String): String =
        exactQuant(label)?.file
            ?: VerifiedQuants.find(id, label)?.file
            ?: file

    /** Direct link to the verified file in the repository. */
    fun linkAt(label: String): String {
        val f = fileAt(label).replace(" ", "%20")
        return "https://huggingface.co/$repo/blob/main/$f"
    }

    /**
     * A catalog entry pointed at another verified quant. Known SHA-256 is kept
     * only for the catalogued Q4_K_M file; other real variants have exact sizes
     * from the HF API and let the downloader verify Content-Length.
     */
    fun withQuant(label: String): ModelSpec {
        val variant = exactQuant(label)
            ?: VerifiedQuants.find(id, label)
            ?: return this
        if (variant.label == quant && variant.file == file) return this
        return copy(
            quant = variant.label,
            file = variant.file,
            sizeBytes = variant.sizeBytes,
            sha256 = "",
            sizeExact = true
        )
    }

    val quantLabel: String get() = quant
    val uncensoredLabel: String get() = if (uncensored) "Без цензуры" else "С цензурой"
}

object ModelCatalog {

    /** The model that is offered on the very first launch: smallest useful Qwen with browser + tools. */
    val starter: ModelSpec get() = bundled.first { it.id == "qwen25-0.5b" }

    /** Models fetched live from Hugging Face (store / web search), keyed by id. */
    private val dynamicSpecs = java.util.concurrent.ConcurrentHashMap<String, ModelSpec>()

    fun registerDynamic(models: List<ModelSpec>) {
        models.forEach { spec ->
            if (spec.id.isNotBlank()) dynamicSpecs[spec.id] = spec
        }
    }

    fun dynamicAll(): List<ModelSpec> = dynamicSpecs.values.toList()

    private val persistenceJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    /**
     * Full-fidelity persistence for web-discovered models. The advisor only
     * stores ids, so without this snapshot a model found by the first-run
     * search disappears after a restart (and the chosen model silently falls
     * back to the starter). Keeping the whole spec also preserves the verified
     * quant list, exact file name and size.
     */
    fun encodePersisted(models: List<ModelSpec>): String = runCatching {
        persistenceJson.encodeToString(ListSerializer(ModelSpec.serializer()), models)
    }.getOrDefault("")

    /** Registers previously persisted dynamic specs; safe on null/blank/legacy data. */
    fun restorePersisted(raw: String?): List<ModelSpec> {
        if (raw.isNullOrBlank()) return emptyList()
        val models = runCatching {
            persistenceJson.decodeFromString(ListSerializer(ModelSpec.serializer()), raw)
        }.getOrDefault(emptyList())
        if (models.isNotEmpty()) registerDynamic(models)
        return models
    }

    /** Bundled catalogue first, then every verified dynamic entry, deduplicated by id. */
    val all: List<ModelSpec> get() {
        val bundledIds = bundled.mapTo(HashSet()) { it.id }
        return bundled + dynamicSpecs.values.filter { it.id !in bundledIds }
    }

    private val bundled: List<ModelSpec> = listOf(
        ModelSpec(
            id = "qwen25-0.5b",
            name = "Qwen2.5 0.5B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 0.5,
            sizeBytes = 397_808_192,
            contextTrain = 32768,
            kvBytesPerToken = 12_288,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 52f,
            minRamGb = 3,
            traits = listOf("fast", "tools", "light"),
            repo = "bartowski/Qwen2.5-0.5B-Instruct-GGUF",
            file = "Qwen2.5-0.5B-Instruct-Q4_K_M.gguf",
            sha256 = "6eb923e7d26e9cea28811e1a8e852009b21242fb157b26149d3b188f3a8c8653",
            blurb = "Мгновенный ответ даже на слабом железе. Стартовая модель."
        ),
        ModelSpec(
            id = "qwen25-1.5b",
            name = "Qwen2.5 1.5B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 1.5,
            sizeBytes = 986_048_768,
            contextTrain = 32768,
            kvBytesPerToken = 28_672,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 34f,
            minRamGb = 4,
            traits = listOf("fast", "tools", "balanced"),
            repo = "bartowski/Qwen2.5-1.5B-Instruct-GGUF",
            file = "Qwen2.5-1.5B-Instruct-Q4_K_M.gguf",
            sha256 = "1adf0b11065d8ad2e8123ea110d1ec956dab4ab038eab665614adba04b6c3370",
            blurb = "Быстрая модель: умная, лёгкая, с инструментами."
        ),
        ModelSpec(
            id = "qwen25-3b",
            name = "Qwen2.5 3B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 3.0,
            sizeBytes = 1_929_903_264,
            contextTrain = 32768,
            kvBytesPerToken = 36_864,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 21f,
            minRamGb = 6,
            traits = listOf("tools", "balanced"),
            repo = "bartowski/Qwen2.5-3B-Instruct-GGUF",
            file = "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            sha256 = "9c9f56a391a3abbd5b89d0245bf6106081bcc3173119d4229235dd9d23253f94",
            blurb = "Лучший баланс ума и скорости."
        ),
        ModelSpec(
            id = "qwen25-7b",
            name = "Qwen2.5 7B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 7.6,
            sizeBytes = 4_683_074_240,
            contextTrain = 32768,
            kvBytesPerToken = 57_344,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 11f,
            minRamGb = 10,
            traits = listOf("smart", "tools"),
            repo = "bartowski/Qwen2.5-7B-Instruct-GGUF",
            file = "Qwen2.5-7B-Instruct-Q4_K_M.gguf",
            sha256 = "65b8fcd92af6b4fefa935c625d1ac27ea29dcb6ee14589c55a8f115ceaaa1423",
            blurb = "Сильный универсал с длинным контекстом."
        ),
        ModelSpec(
            id = "qwen25-coder-1.5b",
            name = "Qwen2.5 Coder 1.5B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 1.5,
            sizeBytes = 986_048_800,
            contextTrain = 32768,
            kvBytesPerToken = 28_672,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 33f,
            minRamGb = 4,
            traits = listOf("code", "fast", "tools"),
            repo = "bartowski/Qwen2.5-Coder-1.5B-Instruct-GGUF",
            file = "Qwen2.5-Coder-1.5B-Instruct-Q4_K_M.gguf",
            sha256 = "f530705d447660a4336c329981af164b471b60b974b1d808d57e8ec9fe23b239",
            blurb = "Пишет и правит код прямо на телефоне."
        ),
        ModelSpec(
            id = "qwen25-coder-3b",
            name = "Qwen2.5 Coder 3B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 3.0,
            sizeBytes = 1_929_903_360,
            contextTrain = 32768,
            kvBytesPerToken = 36_864,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 20f,
            minRamGb = 6,
            traits = listOf("code", "tools"),
            repo = "bartowski/Qwen2.5-Coder-3B-Instruct-GGUF",
            file = "Qwen2.5-Coder-3B-Instruct-Q4_K_M.gguf",
            sha256 = "3da3afe6cf5c674ac195803ea0dd6fee7e1c228c2105c1ce8c66890d1d4ab460",
            blurb = "Компактный кодер с хорошим контекстом."
        ),
        ModelSpec(
            id = "qwen25-coder-7b",
            name = "Qwen2.5 Coder 7B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 7.6,
            sizeBytes = 4_683_074_336,
            contextTrain = 32768,
            kvBytesPerToken = 57_344,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 10.5f,
            minRamGb = 10,
            traits = listOf("code", "smart", "tools"),
            repo = "bartowski/Qwen2.5-Coder-7B-Instruct-GGUF",
            file = "Qwen2.5-Coder-7B-Instruct-Q4_K_M.gguf",
            sha256 = "1664fccab734674a50763490a8c6931b70e3f2f8ec10031b54806d30e5f956b6",
            blurb = "Сильнейший локальный кодер в Q4."
        ),
        ModelSpec(
            id = "llama32-1b",
            name = "Llama 3.2 1B",
            family = "Llama",
            vendor = "Meta",
            paramsB = 1.2,
            sizeBytes = 807_694_464,
            contextTrain = 131072,
            kvBytesPerToken = 32_768,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 40f,
            minRamGb = 4,
            traits = listOf("fast", "tools"),
            repo = "bartowski/Llama-3.2-1B-Instruct-GGUF",
            file = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            sha256 = "6f85a640a97cf2bf5b8e764087b1e83da0fdb51d7c9fab7d0fece9385611df83",
            blurb = "Очень быстрый, обучен на 9 языках."
        ),
        ModelSpec(
            id = "llama32-3b",
            name = "Llama 3.2 3B",
            family = "Llama",
            vendor = "Meta",
            paramsB = 3.2,
            sizeBytes = 2_019_377_696,
            contextTrain = 131072,
            kvBytesPerToken = 114_688,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 19f,
            minRamGb = 6,
            traits = listOf("tools", "balanced"),
            repo = "bartowski/Llama-3.2-3B-Instruct-GGUF",
            file = "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            sha256 = "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff",
            blurb = "Аккуратные ответы и поддержка tools."
        ),
        ModelSpec(
            id = "phi35-mini",
            name = "Phi-3.5 mini",
            family = "Phi",
            vendor = "Microsoft",
            paramsB = 3.8,
            sizeBytes = 2_393_232_672,
            contextTrain = 131072,
            kvBytesPerToken = 393_216,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 13f,
            minRamGb = 8,
            traits = listOf("smart", "tools"),
            repo = "bartowski/Phi-3.5-mini-instruct-GGUF",
            file = "Phi-3.5-mini-instruct-Q4_K_M.gguf",
            sha256 = "e4165e3a71af97f1b4820da61079826d8752a2088e313af0c7d346796c38eff5",
            blurb = "Плотные знания в 3.8B, отлично рассуждает."
        ),
        ModelSpec(
            id = "deepseek-r1-1.5b",
            name = "DeepSeek R1 1.5B",
            family = "DeepSeek",
            vendor = "DeepSeek",
            paramsB = 1.5,
            sizeBytes = 1_117_320_800,
            contextTrain = 32768,
            kvBytesPerToken = 28_672,
            supportsTools = false,
            reasoning = true,
            baseTokPerSec = 32f,
            minRamGb = 4,
            traits = listOf("reasoning", "fast"),
            repo = "bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF",
            file = "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            sha256 = "1741e5b2d062b07acf048bf0d2c514dadf2a48f94e2b4aa0cfe069af3838ee2f",
            blurb = "Рассуждает вслух, объясняет каждый шаг."
        ),
        ModelSpec(
            id = "deepseek-r1-7b",
            name = "DeepSeek R1 7B",
            family = "DeepSeek",
            vendor = "DeepSeek",
            paramsB = 7.6,
            sizeBytes = 4_683_073_504,
            contextTrain = 32768,
            kvBytesPerToken = 57_344,
            supportsTools = false,
            reasoning = true,
            baseTokPerSec = 10f,
            minRamGb = 10,
            traits = listOf("reasoning", "smart"),
            repo = "bartowski/DeepSeek-R1-Distill-Qwen-7B-GGUF",
            file = "DeepSeek-R1-Distill-Qwen-7B-Q4_K_M.gguf",
            sha256 = "731ece8d06dc7eda6f6572997feb9ee1258db0784827e642909d9b565641937b",
            blurb = "Глубокие пошаговые выводы на устройстве."
        ),
        ModelSpec(
            id = "deepseek-r1-8b",
            name = "DeepSeek R1 8B",
            family = "DeepSeek",
            vendor = "DeepSeek",
            paramsB = 8.0,
            sizeBytes = 4_920_736_608,
            contextTrain = 131072,
            kvBytesPerToken = 131_072,
            supportsTools = false,
            reasoning = true,
            baseTokPerSec = 9.5f,
            minRamGb = 12,
            traits = listOf("reasoning", "smart"),
            repo = "bartowski/DeepSeek-R1-Distill-Llama-8B-GGUF",
            file = "DeepSeek-R1-Distill-Llama-8B-Q4_K_M.gguf",
            sha256 = "87bcba20b4846d8dadf753d3ff48f9285d131fc95e3e0e7e934d4f20bc896f5d",
            blurb = "Рассуждения уровня 8B и длинный контекст."
        ),
        ModelSpec(
            id = "gemma2-2b",
            name = "Gemma 2 2B",
            family = "Gemma",
            vendor = "Google",
            paramsB = 2.0,
            sizeBytes = 1_708_582_752,
            contextTrain = 8192,
            kvBytesPerToken = 53_248,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 24f,
            minRamGb = 5,
            traits = listOf("balanced", "fast"),
            repo = "bartowski/gemma-2-2b-it-GGUF",
            file = "gemma-2-2b-it-Q4_K_M.gguf",
            sha256 = "e0aee85060f168f0f2d8473d7ea41ce2f3230c1bc1374847505ea599288a7787",
            blurb = "Живой, естественный стиль ответов."
        ),
        ModelSpec(
            id = "gemma2-9b",
            name = "Gemma 2 9B",
            family = "Gemma",
            vendor = "Google",
            paramsB = 9.0,
            sizeBytes = 5_761_057_728,
            contextTrain = 8192,
            kvBytesPerToken = 344_064,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 8f,
            minRamGb = 14,
            traits = listOf("smart"),
            repo = "bartowski/gemma-2-9b-it-GGUF",
            file = "gemma-2-9b-it-Q4_K_M.gguf",
            sha256 = "13b2a7b4115bbd0900162edcebe476da1ba1fc24e718e8b40d32f6e300f56dfe",
            blurb = "Богатый язык, но требует много памяти."
        ),
        ModelSpec(
            id = "mistral-7b",
            name = "Mistral 7B v0.3",
            family = "Mistral",
            vendor = "Mistral AI",
            paramsB = 7.2,
            sizeBytes = 4_372_812_000,
            contextTrain = 32768,
            kvBytesPerToken = 131_072,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 11f,
            minRamGb = 10,
            traits = listOf("smart", "tools"),
            repo = "bartowski/Mistral-7B-Instruct-v0.3-GGUF",
            file = "Mistral-7B-Instruct-v0.3-Q4_K_M.gguf",
            sha256 = "1270d22c0fbb3d092fb725d4d96c457b7b687a5f5a715abe1e818da303e562b6",
            blurb = "Проверенный универсал с function calling."
        ),
        ModelSpec(
            id = "smollm2-1.7b",
            name = "SmolLM2 1.7B",
            family = "SmolLM",
            vendor = "Hugging Face",
            paramsB = 1.7,
            sizeBytes = 1_055_609_824,
            contextTrain = 8192,
            kvBytesPerToken = 196_608,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 30f,
            minRamGb = 5,
            traits = listOf("fast", "light"),
            repo = "bartowski/SmolLM2-1.7B-Instruct-GGUF",
            file = "SmolLM2-1.7B-Instruct-Q4_K_M.gguf",
            sha256 = "77665ea4815999596525c636fbeb56ba8b080b46ae85efef4f0d986a139834d7",
            blurb = "Крошечная и шустрая, для заметок и чата."
        ),
        ModelSpec(
            id = "hermes3-8b",
            name = "Hermes 3 8B",
            family = "Hermes",
            vendor = "Nous Research",
            paramsB = 8.0,
            sizeBytes = 4_920_734_624,
            contextTrain = 131072,
            kvBytesPerToken = 131_072,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 9.5f,
            minRamGb = 12,
            traits = listOf("smart", "tools"),
            repo = "bartowski/Hermes-3-Llama-3.1-8B-GGUF",
            file = "Hermes-3-Llama-3.1-8B-Q4_K_M.gguf",
            sha256 = "44b5c529dffaf34657a4c44a7919e5958b4270fbd365eed3b87d3444b45a378a",
            blurb = "Лучший в вызове инструментов среди 8B.",
            uncensored = true
        ),
        ModelSpec(
            id = "granite31-2b",
            name = "Granite 3.1 2B",
            family = "Granite",
            vendor = "IBM",
            paramsB = 2.0,
            sizeBytes = 1_545_295_424,
            contextTrain = 131072,
            kvBytesPerToken = 81_920,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 24f,
            minRamGb = 5,
            traits = listOf("tools", "fast"),
            repo = "bartowski/granite-3.1-2b-instruct-GGUF",
            file = "granite-3.1-2b-instruct-Q4_K_M.gguf",
            sha256 = "774269c82fde2720ea18dcf457fb5bd028fe096139a0735f4ad59c0a270cfc9c",
            blurb = "Корпоративная надёжность и tools в 2B."
        ),
        ModelSpec(
            id = "tinyllama-1.1b",
            name = "TinyLlama 1.1B",
            family = "Llama",
            vendor = "TinyLlama",
            paramsB = 1.1,
            sizeBytes = 668_788_096,
            contextTrain = 2048,
            kvBytesPerToken = 180_224,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 40f,
            minRamGb = 3,
            traits = listOf("fast", "light"),
            repo = "TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF",
            file = "tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf",
            sha256 = "9fecc3b3cd76bba89d504f29b616eedf7da85b96540e490ca5824d3f7d2776a0",
            blurb = "Самый лёгкий вариант: 0.6 ГБ и мгновенный старт."
        ),
        ModelSpec(
            id = "qwen25-14b",
            name = "Qwen2.5 14B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 14.8,
            sizeBytes = 8_988_110_976,
            contextTrain = 32768,
            kvBytesPerToken = 196_608,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 5.5f,
            minRamGb = 16,
            traits = listOf("smart", "tools"),
            repo = "bartowski/Qwen2.5-14B-Instruct-GGUF",
            file = "Qwen2.5-14B-Instruct-Q4_K_M.gguf",
            sha256 = "e47ad95dad6ff848b431053b375adb5d39321290ea2c638682577dafca87c008",
            blurb = "Максимум ума, который ещё влезает в телефон."
        ),
        ModelSpec(
            id = "qwen25-coder-14b",
            name = "Qwen2.5 Coder 14B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 14.8,
            sizeBytes = 8_988_111_072,
            contextTrain = 32768,
            kvBytesPerToken = 196_608,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 5.5f,
            minRamGb = 16,
            traits = listOf("code", "smart", "tools"),
            repo = "bartowski/Qwen2.5-Coder-14B-Instruct-GGUF",
            file = "Qwen2.5-Coder-14B-Instruct-Q4_K_M.gguf",
            sha256 = "2946d28c9e1bb2bcae6d42e8678863a31775df6f740315c7d7e6d6b6411f5937",
            blurb = "Кодинг уровня настольного редактора."
        ),
        ModelSpec(
            id = "deepseek-r1-14b",
            name = "DeepSeek R1 14B",
            family = "DeepSeek",
            vendor = "DeepSeek",
            paramsB = 14.8,
            sizeBytes = 8_988_110_240,
            contextTrain = 32768,
            kvBytesPerToken = 196_608,
            supportsTools = false,
            reasoning = true,
            baseTokPerSec = 5.5f,
            minRamGb = 16,
            traits = listOf("reasoning", "smart"),
            repo = "bartowski/DeepSeek-R1-Distill-Qwen-14B-GGUF",
            file = "DeepSeek-R1-Distill-Qwen-14B-Q4_K_M.gguf",
            sha256 = "0b319bd0572f2730bfe11cc751defe82045fad5085b4e60591ac2cd2d9633181",
            blurb = "Длинные цепочки рассуждений на устройстве."
        ),
        ModelSpec(
            id = "phi3-mini-4k",
            name = "Phi-3 mini 4K",
            family = "Phi",
            vendor = "Microsoft",
            paramsB = 3.8,
            sizeBytes = 2_393_231_360,
            contextTrain = 4096,
            kvBytesPerToken = 393_216,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 13f,
            minRamGb = 8,
            traits = listOf("smart"),
            repo = "bartowski/Phi-3-mini-4k-instruct-GGUF",
            file = "Phi-3-mini-4k-instruct-Q4_K_M.gguf",
            sha256 = "28a89b4ddb5766355f24e362ae4078b4c35b9ca9568df5fc9e6d9aeee4dee834",
            blurb = "Компактная, но рассуждает как модель крупнее."
        ),
        ModelSpec(
            id = "mistral-nemo-12b",
            name = "Mistral Nemo 12B",
            family = "Mistral",
            vendor = "Mistral AI",
            paramsB = 12.2,
            sizeBytes = 7_477_208_192,
            contextTrain = 131072,
            kvBytesPerToken = 163_840,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 6.5f,
            minRamGb = 14,
            traits = listOf("smart", "tools"),
            repo = "bartowski/Mistral-Nemo-Instruct-2407-GGUF",
            file = "Mistral-Nemo-Instruct-2407-Q4_K_M.gguf",
            sha256 = "7c1a10d202d8788dbe5628dc962254d10654c853cae6aaeca0618f05490d4a46",
            blurb = "128K контекста и отличный русский язык."
        ),
        ModelSpec(
            id = "yi15-6b",
            name = "Yi 1.5 6B",
            family = "Yi",
            vendor = "01.AI",
            paramsB = 6.0,
            sizeBytes = 3_673_968_736,
            contextTrain = 32768,
            kvBytesPerToken = 65_536,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 12f,
            minRamGb = 8,
            traits = listOf("balanced", "smart"),
            repo = "bartowski/Yi-1.5-6B-Chat-GGUF",
            file = "Yi-1.5-6B-Chat-Q4_K_M.gguf",
            sha256 = "9187794e1be34335df42a2f82e80c9b4ca7131c0f634aa976e7d70c834afd69f",
            blurb = "Сильный двуязычный универсал на 6B."
        ),
        ModelSpec(
            id = "llama3-8b",
            name = "Llama 3 8B",
            family = "Llama",
            vendor = "Meta",
            paramsB = 8.0,
            sizeBytes = 4_920_734_272,
            contextTrain = 8192,
            kvBytesPerToken = 131_072,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 9.5f,
            minRamGb = 12,
            traits = listOf("smart"),
            repo = "bartowski/Meta-Llama-3-8B-Instruct-GGUF",
            file = "Meta-Llama-3-8B-Instruct-Q4_K_M.gguf",
            sha256 = "8ba9baf3a7345f705a11878397500fb25174034f0fd784e83aa4a96aaa47735f",
            blurb = "Классика Meta: аккуратные ответы и хороший тон."
        ),
        ModelSpec(
            id = "codegemma-7b",
            name = "CodeGemma 7B",
            family = "Gemma",
            vendor = "Google",
            paramsB = 8.5,
            sizeBytes = 5_329_759_232,
            contextTrain = 8192,
            kvBytesPerToken = 131_072,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 8.5f,
            minRamGb = 14,
            traits = listOf("code"),
            repo = "bartowski/codegemma-7b-it-GGUF",
            file = "codegemma-7b-it-Q4_K_M.gguf",
            sha256 = "71acf09271bd521ee11811d9c463781fdad49b202e6a72b22c816a0d0c6c1a6b",
            blurb = "Заточен на автодополнение и рефакторинг кода."
        ),

        // ---- second wave: other sizes, other jobs -------------------------

        ModelSpec(
            id = "smollm2-360m",
            name = "SmolLM2 360M",
            family = "SmolLM",
            vendor = "Hugging Face",
            paramsB = 0.36,
            sizeBytes = 270_590_880,
            contextTrain = 8192,
            kvBytesPerToken = 16_384,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 60f,
            minRamGb = 3,
            traits = listOf("fast", "light", "tiny"),
            repo = "bartowski/SmolLM2-360M-Instruct-GGUF",
            file = "SmolLM2-360M-Instruct-Q4_K_M.gguf",
            sha256 = "2fa3f013dcdd7b99f9b237717fa0b12d75bbb89984cc1274be1471a465bac9c2",
            blurb = "Черновики и быстрые заметки: 270 МБ."
        ),
        ModelSpec(
            id = "qwen25-coder-0.5b",
            name = "Qwen2.5 Coder 0.5B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 0.5,
            sizeBytes = 397_808_288,
            contextTrain = 32768,
            kvBytesPerToken = 12_288,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 50f,
            minRamGb = 3,
            traits = listOf("code", "fast", "tools", "light"),
            repo = "bartowski/Qwen2.5-Coder-0.5B-Instruct-GGUF",
            file = "Qwen2.5-Coder-0.5B-Instruct-Q4_K_M.gguf",
            sha256 = "0128e77564e43d40682f82d7ebe8a9abdf0c24c8f55fa85629f8cc156b1b6560",
            blurb = "Код и автодополнение там, где нет места."
        ),
        ModelSpec(
            id = "llama31-8b",
            name = "Llama 3.1 8B",
            family = "Llama",
            vendor = "Meta",
            paramsB = 8.0,
            sizeBytes = 4_920_739_232,
            contextTrain = 131072,
            kvBytesPerToken = 131_072,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 9.5f,
            minRamGb = 12,
            traits = listOf("smart", "tools", "multilingual", "long-context"),
            repo = "bartowski/Meta-Llama-3.1-8B-Instruct-GGUF",
            file = "Meta-Llama-3.1-8B-Instruct-Q4_K_M.gguf",
            sha256 = "7b064f5842bf9532c91456deda288a1b672397a54fa729aa665952863033557c",
            blurb = "128K контекста, восемь языков, крепкие tools."
        ),
        ModelSpec(
            id = "granite31-8b",
            name = "Granite 3.1 8B",
            family = "Granite",
            vendor = "IBM",
            paramsB = 8.2,
            sizeBytes = 4_942_858_720,
            contextTrain = 131072,
            kvBytesPerToken = 327_680,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 9.5f,
            minRamGb = 12,
            traits = listOf("smart", "tools", "multilingual", "long-context"),
            repo = "bartowski/granite-3.1-8b-instruct-GGUF",
            file = "granite-3.1-8b-instruct-Q4_K_M.gguf",
            sha256 = "b72cfca8e30f23af77f922ce18d6fe1a5d4925907dddf7249c0cabc2739d48c8",
            blurb = "Инструменты и цитаты из документов, корпоративная школа."
        ),
        ModelSpec(
            id = "hermes3-3b",
            name = "Hermes 3 3B",
            family = "Hermes",
            vendor = "Nous Research",
            paramsB = 3.2,
            sizeBytes = 2_019_374_176,
            contextTrain = 131072,
            kvBytesPerToken = 114_688,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 19f,
            minRamGb = 6,
            traits = listOf("tools", "balanced", "multilingual"),
            repo = "bartowski/Hermes-3-Llama-3.2-3B-GGUF",
            file = "Hermes-3-Llama-3.2-3B-Q4_K_M.gguf",
            sha256 = "2e220a14ba4328fee38cf36c2c068261560f999fadb5725ce5c6d977cb5126b5",
            blurb = "Лучший вызов инструментов в 3B.",
            uncensored = true
        ),
        ModelSpec(
            id = "gemma2-27b",
            name = "Gemma 2 27B",
            family = "Gemma",
            vendor = "Google",
            paramsB = 27.0,
            sizeBytes = 16_645_381_632,
            contextTrain = 8192,
            kvBytesPerToken = 1_032_192,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 3.5f,
            minRamGb = 24,
            traits = listOf("smart", "large", "multilingual"),
            repo = "bartowski/gemma-2-27b-it-GGUF",
            file = "gemma-2-27b-it-Q4_K_M.gguf",
            sha256 = "503a87ab47c9e7fb27545ec8592b4dc4493538bd47b397ceb3197e10a0370d23",
            blurb = "Только для флагманов: 16 ГБ весов и лучший язык."
        ),
        ModelSpec(
            id = "yi15-9b",
            name = "Yi 1.5 9B",
            family = "Yi",
            vendor = "01.AI",
            paramsB = 9.0,
            sizeBytes = 5_328_957_952,
            contextTrain = 32768,
            kvBytesPerToken = 98_304,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 8.5f,
            minRamGb = 14,
            traits = listOf("smart", "multilingual", "large"),
            repo = "bartowski/Yi-1.5-9B-Chat-GGUF",
            file = "Yi-1.5-9B-Chat-Q4_K_M.gguf",
            sha256 = "9bfda34f9343785f9cfb040dd63a215d0ca8781cb38d5b8825c12e6e1d8230f9",
            blurb = "Китайский и английский на уровне 9B."
        ),
        ModelSpec(
            id = "mistral-small-24b",
            name = "Mistral Small 24B",
            family = "Mistral",
            vendor = "Mistral AI",
            paramsB = 24.0,
            sizeBytes = 14_333_908_672,
            contextTrain = 32768,
            kvBytesPerToken = 327_680,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 4f,
            minRamGb = 20,
            traits = listOf("smart", "large", "tools", "multilingual"),
            repo = "bartowski/Mistral-Small-24B-Instruct-2501-GGUF",
            file = "Mistral-Small-24B-Instruct-2501-Q4_K_M.gguf",
            sha256 = "d1a6d049f09730c3f8ba26cf6b0b60c89790b5fdafa9a59c819acdfe93fffd1b",
            blurb = "Серьёзный инструментальный агент, если хватает ОЗУ."
        ),
        ModelSpec(
            id = "qwen25-math-7b",
            name = "Qwen2.5 Math 7B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 7.6,
            sizeBytes = 4_683_074_272,
            contextTrain = 32768,
            kvBytesPerToken = 57_344,
            supportsTools = false,
            reasoning = true,
            baseTokPerSec = 10.5f,
            minRamGb = 10,
            traits = listOf("math", "smart", "reasoning"),
            repo = "bartowski/Qwen2.5-Math-7B-Instruct-GGUF",
            file = "Qwen2.5-Math-7B-Instruct-Q4_K_M.gguf",
            sha256 = "7e03cee8c65b9ebf9ca14ddb010aca27b6b18e6c70f2779e94e7451d9529c091",
            blurb = "Пошаговые выкладки и проверка вычислений."
        ),
        ModelSpec(
            id = "internlm25-7b",
            name = "InternLM 2.5 7B",
            family = "Qwen",
            vendor = "Shanghai AI Lab",
            paramsB = 7.7,
            sizeBytes = 4_712_768_640,
            contextTrain = 32768,
            kvBytesPerToken = 131_072,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 10.5f,
            minRamGb = 10,
            traits = listOf("tools", "smart", "multilingual"),
            repo = "bartowski/internlm2_5-7b-chat-GGUF",
            file = "internlm2_5-7b-chat-Q4_K_M.gguf",
            sha256 = "97b4f99b2e342831e0f9220f64f2f056f8836cc4b17c018fcabcdd292d2a6076",
            blurb = "Сильный двуязычный чат с длинным контекстом."
        ),
        ModelSpec(
            id = "codeqwen15-7b",
            name = "CodeQwen 1.5 7B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 7.3,
            sizeBytes = 4_738_590_464,
            contextTrain = 65536,
            kvBytesPerToken = 57_344,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 10.5f,
            minRamGb = 10,
            traits = listOf("code", "smart", "long-context"),
            repo = "bartowski/CodeQwen1.5-7B-Chat-GGUF",
            file = "CodeQwen1.5-7B-Chat-Q4_K_M.gguf",
            sha256 = "377d950f7f0b42662f84b19308e1939fd39b0bac82f486c73c89327cff07403b",
            blurb = "64K контекста: читает целые файлы проекта."
        ),
        ModelSpec(
            id = "nemotron-mini-4b",
            name = "Nemotron Mini 4B",
            family = "Llama",
            vendor = "NVIDIA",
            paramsB = 4.0,
            sizeBytes = 2_697_387_072,
            contextTrain = 131072,
            kvBytesPerToken = 131_072,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 13f,
            minRamGb = 8,
            traits = listOf("tools", "balanced", "long-context"),
            repo = "bartowski/Nemotron-Mini-4B-Instruct-GGUF",
            file = "Nemotron-Mini-4B-Instruct-Q4_K_M.gguf",
            sha256 = "2bf02846dbd45e9580b9338b90505fb54e00d185713d4b7f06699e2d5d298e48",
            blurb = "Заточен на RAG и вызов функций."
        ),
        ModelSpec(
            id = "ministral-8b",
            name = "Ministral 8B",
            family = "Mistral",
            vendor = "Mistral AI",
            paramsB = 8.0,
            sizeBytes = 4_911_500_096,
            contextTrain = 131072,
            kvBytesPerToken = 131_072,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 9f,
            minRamGb = 12,
            traits = listOf("smart", "tools", "long-context"),
            repo = "bartowski/Ministral-8B-Instruct-2410-GGUF",
            file = "Ministral-8B-Instruct-2410-Q4_K_M.gguf",
            sha256 = "bbe8d91c196491b1802b20aba121d2ef38945a8e6c6c6a8710bfd2ef393fe73f",
            blurb = "Компактный агент с окном 128K."
        ),
        ModelSpec(
            id = "qwen25-32b",
            name = "Qwen2.5 32B",
            family = "Qwen",
            vendor = "Alibaba",
            paramsB = 32.0,
            sizeBytes = 19_851_336_576,
            contextTrain = 32768,
            kvBytesPerToken = 262_144,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 3f,
            minRamGb = 24,
            traits = listOf("smart", "large", "tools"),
            repo = "bartowski/Qwen2.5-32B-Instruct-GGUF",
            file = "Qwen2.5-32B-Instruct-Q4_K_M.gguf",
            sha256 = "2e5f6daea180dbc59f65a40641e94d3973b5dbaa32b3c0acf54647fa874e519e",
            blurb = "Потолок качества на телефоне: 20 ГБ и терпение."
        ),
        ModelSpec(
            id = "falcon3-7b",
            name = "Falcon3 7B",
            family = "Falcon",
            vendor = "TII",
            paramsB = 7.5,
            sizeBytes = 4_569_726_400,
            contextTrain = 32768,
            kvBytesPerToken = 65_536,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 11f,
            minRamGb = 10,
            traits = listOf("smart", "tools", "multilingual"),
            repo = "bartowski/Falcon3-7B-Instruct-GGUF",
            file = "Falcon3-7B-Instruct-Q4_K_M.gguf",
            sha256 = "f25718c3305af9a8b7b3298b6761c4fcc9eebabb5ac4fc3ddb07c8223b8204ea",
            blurb = "Открытая модель TII с хорошим JSON-режимом."
        ),
        ModelSpec(
            id = "olmo2-7b",
            name = "OLMo 2 7B",
            family = "Llama",
            vendor = "AI2",
            paramsB = 7.0,
            sizeBytes = 4_472_020_544,
            contextTrain = 4096,
            kvBytesPerToken = 131_072,
            supportsTools = false,
            reasoning = false,
            baseTokPerSec = 10f,
            minRamGb = 10,
            traits = listOf("smart", "balanced"),
            repo = "bartowski/OLMo-2-1124-7B-Instruct-GGUF",
            file = "OLMo-2-1124-7B-Instruct-Q4_K_M.gguf",
            sha256 = "88790198b8ab4f251b5b462756adc0265b3f6b9d9d87708d847645d9568bf168",
            blurb = "Полностью открытые данные и веса."
        ),

        // ---- abliterated / uncensored weights of the same classes ----------

        ModelSpec(
            id = "qwen25-1.5b-abliterated",
            name = "Qwen2.5 1.5B Abliterated",
            family = "Qwen",
            vendor = "Alibaba · дообучение",
            paramsB = 1.5,
            sizeBytes = 986_049_088,
            contextTrain = 32768,
            kvBytesPerToken = 28_672,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 33f,
            minRamGb = 4,
            traits = listOf("fast", "tools", "uncensored"),
            repo = "mradermacher/Qwen2.5-1.5B-Instruct-abliterated-GGUF",
            file = "Qwen2.5-1.5B-Instruct-abliterated.Q4_K_M.gguf",
            sha256 = "59aa9f44bde5349dbe292d7024d197db605f422b8baf65f3246a59abbde4e8e9",
            blurb = "Та же лёгкая Qwen, но без встроенных отказов.",
            uncensored = true
        ),
        ModelSpec(
            id = "qwen25-7b-abliterated",
            name = "Qwen2.5 7B Abliterated",
            family = "Qwen",
            vendor = "Alibaba · дообучение",
            paramsB = 7.6,
            sizeBytes = 4_683_074_560,
            contextTrain = 32768,
            kvBytesPerToken = 57_344,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 11f,
            minRamGb = 10,
            traits = listOf("smart", "tools", "uncensored"),
            repo = "mradermacher/Qwen2.5-7B-Instruct-abliterated-GGUF",
            file = "Qwen2.5-7B-Instruct-abliterated.Q4_K_M.gguf",
            sha256 = "72a55f16d3fe3647f5e4bd4a59bd3db000cc61f0e050f51993176e5bcbf0f93c",
            blurb = "Умный универсал без цензурных шаблонов.",
            uncensored = true
        ),
        ModelSpec(
            id = "llama31-8b-abliterated",
            name = "Llama 3.1 8B Abliterated",
            family = "Llama",
            vendor = "Meta · дообучение",
            paramsB = 8.0,
            sizeBytes = 4_920_734_720,
            contextTrain = 131072,
            kvBytesPerToken = 131_072,
            supportsTools = true,
            reasoning = false,
            baseTokPerSec = 9.5f,
            minRamGb = 12,
            traits = listOf("smart", "tools", "long-context", "uncensored"),
            repo = "bartowski/Meta-Llama-3.1-8B-Instruct-abliterated-GGUF",
            file = "Meta-Llama-3.1-8B-Instruct-abliterated-Q4_K_M.gguf",
            sha256 = "c6be866583f7bddb437b8ccd988fc499c98f1846934a1f3d48de7777313057cb",
            blurb = "Длинный контекст и снятые отказы.",
            uncensored = true
        )
    )

    private val index: Map<String, ModelSpec> = bundled.associateBy { it.id }

    fun byId(id: String?): ModelSpec =
        id?.let { dynamicSpecs[it] } ?: index[id] ?: starter

    fun find(id: String?): ModelSpec? =
        id?.let { dynamicSpecs[it] ?: index[it] }

    fun forTrait(trait: String): List<ModelSpec> = all.filter { it.traits.contains(trait) }

    /**
     * Same-class abliterated weights, used when the user asks for the uncensored
     * mode. Explicit ids are safer than guessing from a name: the download URL has
     * to exist, otherwise the picker would offer a model that cannot be fetched.
     */
    fun uncensoredAlternative(spec: ModelSpec): ModelSpec? {
        if (spec.uncensored) return spec
        val id = when (spec.id) {
            "qwen25-1.5b", "qwen25-coder-1.5b" -> "qwen25-1.5b-abliterated"
            "qwen25-3b" -> "qwen25-1.5b-abliterated"
            "qwen25-7b", "qwen25-coder-7b" -> "qwen25-7b-abliterated"
            "llama31-8b", "llama3-8b", "hermes3-8b" -> "llama31-8b-abliterated"
            else -> null
        }
        return id?.let { index[it] }
    }

    /** Reverse mapping: leave a censored class when the user turns the mode off. */
    fun censoredAlternative(spec: ModelSpec): ModelSpec? {
        if (!spec.uncensored) return spec
        val id = when (spec.id) {
            "qwen25-1.5b-abliterated" -> "qwen25-1.5b"
            "qwen25-7b-abliterated" -> "qwen25-7b"
            "llama31-8b-abliterated" -> "llama31-8b"
            else -> null
        }
        return id?.let { index[it] }
    }

    /** Applies the global censorship preference to any card or selected model. */
    fun applyCensorship(spec: ModelSpec, uncensored: Boolean): ModelSpec = when {
        uncensored && !spec.uncensored -> uncensoredAlternative(spec) ?: spec
        !uncensored && spec.uncensored -> censoredAlternative(spec) ?: spec
        else -> spec
    }

    /** True when the catalogue knows a same-class abliterated version. */
    fun hasUncensoredAlternative(spec: ModelSpec): Boolean =
        spec.uncensored || uncensoredAlternative(spec) != null

    /**
     * Closest real uncensored model when a same-class abliterated weight does not
     * exist. Used only as a visible hint/marker — the app never invents a variant.
     */
    fun nearestUncensoredAlternative(spec: ModelSpec): ModelSpec? {
        if (spec.uncensored) return spec
        uncensoredAlternative(spec)?.let { return it }
        val pool = all.filter { it.uncensored && it.id != starter.id }
        return pool.minByOrNull { kotlin.math.abs(it.paramsB - spec.paramsB) }
    }

    /** Verified quant labels in the UI order. */
    fun availableQuantLabels(spec: ModelSpec): List<String> =
        Quants.all.map { it.label }.filter { spec.hasQuant(it) }
}
