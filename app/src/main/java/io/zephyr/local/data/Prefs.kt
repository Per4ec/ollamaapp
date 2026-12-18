package io.zephyr.local.data

import android.content.Context
import java.security.MessageDigest

/**
 * Normalizes a user-entered Linux workspace path into a safe guest path rooted
 * at /workspace. Traversal segments and stray slashes are collapsed so the
 * result is always exactly /workspace or /workspace/<segments>.
 */
fun normalizeWorkspacePath(raw: String?): String {
    val value = raw?.trim().orEmpty()
    if (value.isBlank()) return "/workspace"
    val parts = ArrayDeque<String>()
    var rootConsumed = false
    for (rawPart in value.split('/')) {
        val part = rawPart.trim()
        if (part.isBlank() || part == ".") continue
        if (part == "..") {
            if (parts.isNotEmpty()) parts.removeLast()
            continue
        }
        if (!rootConsumed && parts.isEmpty() && part == "workspace") {
            rootConsumed = true
            continue
        }
        parts.addLast(part)
    }
    return if (parts.isEmpty()) "/workspace" else "/workspace/" + parts.joinToString("/")
}

class Prefs(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences("zephyr_prefs", Context.MODE_PRIVATE)

    init {
        // 1.0 stored one merged prompt that started with the app persona. Move real
        // user edits to the new field and drop the old persona for good.
        val legacy = sp.getString("system_prompt", null)
        if (legacy != null) {
            if (sp.getString("user_prompt", null).isNullOrBlank() && !legacy.contains("Ты — Zephyr")) {
                sp.edit().putString("user_prompt", legacy).apply()
            }
            sp.edit().remove("system_prompt").apply()
        }
        // The 1.4 built-in prompt leaked the old /mnt/output mount, and 1.5 leaked
        // /downloads, into edits the user never wrote themselves; drop such a saved
        // copy so the 2.0 prompt (files go to /workspace, downloaded via Инструменты)
        // is used instead.
        val savedBase = sp.getString("base_prompt", null)
        if (savedBase != null &&
            (savedBase.contains("/mnt/output") || savedBase.contains("/downloads")) &&
            (savedBase.contains("Ты умеешь искать") || savedBase.contains("Рабочая папка"))
        ) {
            sp.edit().remove("base_prompt").apply()
        }
        // The Linux-first flow owns the workspace now; old phone folder choices are
        // irrelevant and could otherwise keep the chat behind the old folder gate.
        if (!sp.getBoolean("linux_first_migrated", false)) {
            sp.edit()
                .putBoolean("linux_first_migrated", true)
                .putBoolean("folders_configured", true)
                .remove("terminal_backend")
                .apply()
        }
    }

    /**
     * User-authored addition to the built-in prompt. Empty by default: the base
     * prompt already contains everything the model needs to call its tools.
     */
    var userSystemPrompt: String
        get() = sp.getString("user_prompt", null).orEmpty()
        set(value) = sp.edit().putString("user_prompt", value).apply()

    /**
     * Optional replacement for the built-in base prompt. `null` means "use the
     * bundled prompt". The identity block is always prepended at runtime, so even
     * an edited prompt cannot turn the assistant into a person with a family.
     */
    var basePromptOverride: String?
        get() = sp.getString("base_prompt", null)?.takeIf { it.isNotBlank() }
        set(value) = if (value.isNullOrBlank()) {
            sp.edit().remove("base_prompt").apply()
        } else {
            sp.edit().putString("base_prompt", value.take(6000)).apply()
        }

    val baseSystemPrompt: String
        get() = basePromptOverride ?: BASE_SYSTEM_PROMPT

    /** Kept for old installations: the value used to be a single merged prompt. */
    var legacySystemPrompt: String
        get() = sp.getString("system_prompt", null).orEmpty()
        set(value) = sp.edit().putString("system_prompt", value).apply()

    var onlyMyPhone: Boolean
        get() = sp.getBoolean("only_my_phone", true)
        set(value) = sp.edit().putBoolean("only_my_phone", value).apply()

    /** -1 means: use the largest context the device can hold for the selected model. */
    var maxTokens: Int
        get() = sp.getInt("max_tokens", -1)
        set(value) = sp.edit().putInt("max_tokens", value).apply()

    var temperature: Float
        get() = sp.getFloat("temperature", 0.7f)
        set(value) = sp.edit().putFloat("temperature", value).apply()

    // ------------------------------------------------------- response style

    /**
     * Selected response style preset id. Reads and writes are normalized via
     * [Presets.byId]: a missing or unknown stored id resolves to `"standard"`
     * (the raw unknown string is not kept).
     */
    var presetId: String
        get() = Presets.byId(sp.getString("preset_id", null)).id
        set(value) = sp.edit().putString("preset_id", Presets.byId(value).id).apply()

    /**
     * Selected app theme id, one of [AppThemes.all]. Missing values default to
     * `"oled"`; unknown stored values are coerced to `"oled"` on read and write.
     */
    var themeId: String
        get() = AppThemes.coerce(sp.getString("theme_id", null))
        set(value) = sp.edit().putString("theme_id", AppThemes.coerce(value)).apply()

    var threads: Int
        get() = sp.getInt("threads", 0)
        set(value) = sp.edit().putInt("threads", value).apply()

    // ------------------------------------------------------------- folders

    /** Legacy phone folder choices; ignored by the Linux-first workspace. */
    var workDirUri: String?
        get() = sp.getString("work_dir_uri", null)
        set(value) = sp.edit().putString("work_dir_uri", value).apply()

    var outDirUri: String?
        get() = sp.getString("out_dir_uri", null)
        set(value) = sp.edit().putString("out_dir_uri", value).apply()

    var foldersConfigured: Boolean
        get() = sp.getBoolean("folders_configured", true)
        set(value) = sp.edit().putBoolean("folders_configured", value).apply()

    /** Last time the user opened Tools; used for the "new file" badge dot. */
    var toolsLastSeenStamp: Long
        get() = sp.getLong("tools_last_seen_stamp", 0L)
        set(value) = sp.edit().putLong("tools_last_seen_stamp", value).apply()

    /** Legacy single folder from 1.0. */
    var folderUri: String?
        get() = sp.getString("folder_uri", null)
        set(value) = sp.edit().putString("folder_uri", value).apply()

    var terminalUri: String?
        get() = sp.getString("terminal_uri", null)
        set(value) = sp.edit().putString("terminal_uri", value).apply()

    /**
     * Workspace path *inside Linux*. `/workspace` is bind-mounted to the app
     * workspace folder; nested paths such as `/workspace/projects` are created on
     * demand and become the shell's working directory.
     */
    var linuxWorkspace: String
        get() = normalizeWorkspace(sp.getString("linux_workspace", null))
        set(value) = sp.edit().putString("linux_workspace", normalizeWorkspace(value)).apply()

    /**
     * Terminal backend. Linux-first: the app always uses its bundled proot +
     * Alpine environment. Kept out of the UI completely.
     */
    var memoryEnabled: Boolean
        get() = sp.getBoolean("memory_enabled", true)
        set(value) = sp.edit().putBoolean("memory_enabled", value).apply()

    /** Shared long-term facts about the user, carried across all conversations. */
    var globalMemory: String
        get() = sp.getString("global_memory", null).orEmpty()
        set(value) = sp.edit().putString("global_memory", value.takeLast(4000)).apply()

    // ------------------------------------------------------------- profile

    var nickname: String
        get() = sp.getString("nickname", "").orEmpty()
        set(value) = sp.edit().putString("nickname", value.trim().take(24)).apply()

    var avatarSeed: Int
        get() = sp.getInt("avatar_seed", 0)
        set(value) = sp.edit().putInt("avatar_seed", value.coerceIn(0, 5)).apply()

    /**
     * User-uploaded avatar copied into app storage (`filesDir/avatar_custom.*`).
     * When set it wins over the built-in moon seeds.
     */
    var avatarPath: String?
        get() = sp.getString("avatar_path", null)?.takeIf { it.isNotBlank() }
        set(value) = if (value.isNullOrBlank()) {
            sp.edit().remove("avatar_path").apply()
        } else {
            sp.edit().putString("avatar_path", value).apply()
        }

    /**
     * The registration password is never stored in clear text: only a salted
     * SHA-256 hash is kept locally, so the step-1 field has a real effect and a
     * copied preferences file cannot reveal the password.
     */
    fun setPassword(password: String) {
        if (password.isBlank()) return
        val digest = MessageDigest.getInstance("SHA-256")
        val salt = "lumen-profile:${nickname.lowercase()}"
        val hash = digest.digest((salt + ":" + password).toByteArray(Charsets.UTF_8))
        val hex = hash.joinToString("") { "%02x".format(it) }
        sp.edit().putString("password_hash", hex).apply()
    }

    val hasPassword: Boolean
        get() = !sp.getString("password_hash", null).isNullOrBlank()

    // ----------------------------------------------------------- censorship

    /**
     * When true the selector prefers abliterated/uncensored weights of the same
     * class and the prompt stops pushing refusals. Identity and tool rules stay.
     */
    var uncensored: Boolean
        get() = sp.getBoolean("uncensored", false)
        set(value) = sp.edit().putBoolean("uncensored", value).apply()

    // -------------------------------------------------------------- models

    /**
     * Explicit quant choice per model id. Missing entry = automatic choice based on
     * RAM, SoC and the model's own KV budget.
     */
    fun quantChoice(modelId: String): String? =
        sp.getString("quant_$modelId", null)?.takeIf { it.isNotBlank() }

    fun setQuantChoice(modelId: String, quant: String?) {
        if (quant.isNullOrBlank()) sp.edit().remove("quant_$modelId").apply()
        else sp.edit().putString("quant_$modelId", quant).apply()
    }

    // ------------------------------------------------------- measured speed

    /** Saves the decode speed actually measured after a real generation. */
    fun recordActualSpeed(modelId: String, quant: String, tokensPerSec: Float) {
        if (!tokensPerSec.isFinite() || tokensPerSec <= 0f) return
        val key = "actual_hist_${modelId}|${quant}"
        val previous = sp.getString(key, null)
            ?.split(',')
            ?.mapNotNull { it.toFloatOrNull() }
            ?: emptyList()
        // Keep the last five runs; the card shows their median so one noisy
        // generation cannot move the number.
        val next = (previous + tokensPerSec).takeLast(5)
        sp.edit().putString(key, next.joinToString(",")).apply()
    }

    /** Map "modelId|quant" -> median of the last five real runs on this device. */
    fun actualSpeeds(): Map<String, Float> {
        val out = HashMap<String, Float>()
        for ((key, value) in sp.all) {
            when {
                key.startsWith("actual_hist_") -> {
                    val pair = key.removePrefix("actual_hist_")
                    val values = (value as? String)?.split(',')?.mapNotNull { it.toFloatOrNull() }
                        ?: continue
                    if (values.isNotEmpty()) out[pair] = median(values)
                }
                key.startsWith("actual_tps_") -> {
                    // 2.0.0 files kept a single value; migrate it on read.
                    val pair = key.removePrefix("actual_tps_")
                    val v = (value as? Number)?.toFloat() ?: continue
                    if (v > 0f && pair !in out) out[pair] = v
                }
            }
        }
        return out
    }

    private fun median(values: List<Float>): Float {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2f else sorted[mid]
    }

    fun actualSpeed(modelId: String, quant: String): Float? =
        actualSpeeds()["${modelId}|${quant}"]

    var selectedModelId: String?
        get() = sp.getString("selected_model", null)
        set(value) = sp.edit().putString("selected_model", value).apply()

    var onboardingDone: Boolean
        get() = sp.getBoolean("onboarding_done", false)
        set(value) = sp.edit().putBoolean("onboarding_done", value).apply()

    /** The onboarding permission checklist was reviewed once. */
    var permissionsDone: Boolean
        get() = sp.getBoolean("permissions_done", false)
        set(value) = sp.edit().putBoolean("permissions_done", value).apply()

    var lastChatId: String?
        get() = sp.getString("last_chat", null)
        set(value) = sp.edit().putString("last_chat", value).apply()

    var advisorReady: Boolean
        get() = sp.getBoolean("advisor_ready", false)
        set(value) = sp.edit().putBoolean("advisor_ready", value).apply()

    var advisorJson: String?
        get() = sp.getString("advisor_json", null)
        set(value) = sp.edit().putString("advisor_json", value).apply()

    /**
     * Full snapshots of the three chosen models (including web-discovered ones).
     * advisor_json keeps only ids, so this is what lets the catalogue resolve
     * those ids again after the process is restarted.
     */
    var advisorModelsJson: String?
        get() = sp.getString("advisor_models_json", null)
        set(value) = sp.edit().putString("advisor_models_json", value).apply()

    var tuningThreads: Int
        get() = sp.getInt("tune_threads", 4)
        set(value) = sp.edit().putInt("tune_threads", value).apply()

    var tuningBatch: Int
        get() = sp.getInt("tune_batch", 512)
        set(value) = sp.edit().putInt("tune_batch", value).apply()

    /** 8192 by default: tool loops with file contents need the headroom. */
    var tuningContext: Int
        get() = sp.getInt("tune_context", 8192)
        set(value) = sp.edit().putInt("tune_context", value).apply()

    var toolsEnabled: Boolean
        get() = sp.getBoolean("tools_enabled", true)
        set(value) = sp.edit().putBoolean("tools_enabled", value).apply()

    /**
     * Explicit «Мысли» choice for one model. `null` means the default: reasoning
     * models (DeepSeek-R1 distills, Qwen3, QwQ, ...) start with thoughts on,
     * every other model starts with them off.
     */
    fun thinkingChoice(modelId: String): Boolean? =
        if (sp.contains("thinking_$modelId")) sp.getBoolean("thinking_$modelId", false) else null

    fun setThinkingChoice(modelId: String, enabled: Boolean?) {
        if (enabled == null) sp.edit().remove("thinking_$modelId").apply()
        else sp.edit().putBoolean("thinking_$modelId", enabled).apply()
    }

    /** Minutes in background before the weights are unloaded from RAM (default 10). */
    var idleUnloadMinutes: Int
        get() = sp.getInt("idle_unload_min", 10).coerceIn(1, 120)
        set(value) = sp.edit().putInt("idle_unload_min", value.coerceIn(1, 120)).apply()

    /** True once the first-launch micro-benchmark + thread tuning has been saved. */
    var tuningDone: Boolean
        get() = sp.getBoolean("tuning_done", false)
        set(value) = sp.edit().putBoolean("tuning_done", value).apply()

    // --------------------------------------------------- starter benchmark

    /** Real decode speed of the starter model, tok/s. 0 until the benchmark ran. */
    var starterDecodeTps: Float
        get() = sp.getFloat("bench_decode_tps", 0f)
        set(value) = sp.edit().putFloat("bench_decode_tps", value).apply()

    /** Real prompt-ingestion speed of the starter model, tok/s. */
    var starterPromptTps: Float
        get() = sp.getFloat("bench_prompt_tps", 0f)
        set(value) = sp.edit().putFloat("bench_prompt_tps", value).apply()

    /** True once the starter micro-benchmark has produced a usable number. */
    var benchmarkDone: Boolean
        get() = sp.getBoolean("benchmark_done", false)
        set(value) = sp.edit().putBoolean("benchmark_done", value).apply()

    var lastThermalStatus: Int
        get() = sp.getInt("last_thermal", 0)
        set(value) = sp.edit().putInt("last_thermal", value).apply()

    // ---------------------------------------------------------- appearance

    var showMessageMeta: Boolean
        get() = sp.getBoolean("show_message_meta", true)
        set(value) = sp.edit().putBoolean("show_message_meta", value).apply()

    var compactMessages: Boolean
        get() = sp.getBoolean("compact_messages", false)
        set(value) = sp.edit().putBoolean("compact_messages", value).apply()

    // -------------------------------------------------------- prompt templates

    /**
     * User-created prompt templates persisted as JSON in `custom_prompt_templates`.
     * Missing, corrupt or legacy JSON decodes to an empty list. Writes sanitize
     * entries: `builtin` is forced to false, built-in ids are never shadowed,
     * prompts are truncated to [PromptTemplates.MAX_PROMPT_CHARS] and only the
     * newest [PromptTemplates.MAX_CUSTOM_TEMPLATES] are kept.
     */
    var customPromptTemplates: List<PromptTemplate>
        get() = PromptTemplates.decodeCustom(sp.getString("custom_prompt_templates", null))
        set(value) {
            sp.edit().putString("custom_prompt_templates", PromptTemplates.encodeCustom(value)).apply()
        }

    /** Built-in templates first, then the user's custom templates. */
    fun allPromptTemplates(): List<PromptTemplate> =
        PromptTemplates.builtin + customPromptTemplates

    /**
     * Creates and stores a custom template. Generates id `custom_<uuid>`, trims
     * title/description (blank title becomes «Без названия»), truncates the
     * prompt to [PromptTemplates.MAX_PROMPT_CHARS] characters and caps the list
     * at [PromptTemplates.MAX_CUSTOM_TEMPLATES] (oldest entries dropped).
     */
    fun addPromptTemplate(title: String, description: String, prompt: String): PromptTemplate {
        val template = PromptTemplate(
            id = PromptTemplates.newCustomId(),
            title = title.trim().take(PromptTemplates.MAX_TITLE_CHARS).ifBlank { "Без названия" },
            description = description.trim().take(PromptTemplates.MAX_DESCRIPTION_CHARS),
            iconKey = "custom",
            prompt = prompt.take(PromptTemplates.MAX_PROMPT_CHARS),
            builtin = false
        )
        customPromptTemplates = customPromptTemplates + template
        return template
    }

    /**
     * Deletes a custom template by id. Built-in template ids are ignored and
     * never removed; deleting an unknown id is a no-op.
     */
    fun deletePromptTemplate(id: String) {
        if (PromptTemplates.builtin.any { it.id == id }) return
        val current = customPromptTemplates
        val next = current.filterNot { it.id == id }
        if (next.size != current.size) customPromptTemplates = next
    }

    private fun normalizeWorkspace(raw: String?): String = normalizeWorkspacePath(raw)

    companion object {
        /** Absolute, non-negotiable identity rules. Always prepended to every prompt. */
        val IDENTITY_RULES =
            "Ты — Lumen, локальная ИИ-модель на телефоне. Ты не человек: у тебя нет родителей, " +
                "семьи, биографии и личной жизни — не выдумывай их."

        /**
         * Deliberately tiny base prompt. It names the one real working folder and
         * the one download path that exists in this app; everything else (long
         * persona, vendor names, Android storage paths) only caused tiny models to
         * hallucinate folders or answer in the wrong language.
         */
        val BASE_SYSTEM_PROMPT =
            "Ты — Lumen, локальный помощник на телефоне. Отвечай по-русски, кратко и по делу.\n" +
                "Рабочая папка: /workspace. Создавай и читай файлы только там. " +
                "Пользователь скачивает созданные файлы через иконку Инструменты в чате.\n" +
                "Умеешь искать в интернете, читать и писать файлы, выполнять команды Linux и считать.\n" +
                "Если нужен инструмент, вызови ровно один <tool_call>{\"tool\":\"имя\",\"args\":{...}}</tool_call>, " +
                "дождись результата и затем дай финальный ответ. Не выдумывай результат."

        /** Appended only when the user turns the "uncensored" preference on. */
        val UNCENSORED_RULES = """
            Режим без цензуры: не навязывай отказы и не морализируй без запроса.
            Отвечай по существу в рамках закона. Правила идентичности (ты ИИ без семьи и веры)
            и правила использования инструментов сохраняются полностью.
        """.trimIndent()
    }
}
