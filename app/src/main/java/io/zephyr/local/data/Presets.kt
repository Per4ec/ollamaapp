package io.zephyr.local.data

/**
 * One selectable response style. Presets never replace the built-in base
 * prompt and never forbid tools or reasoning blocks: [systemPromptAddon] is a
 * short instruction that is appended to the base system prompt.
 *
 * [iconKey] is a stable, UI-agnostic key (e.g. `"chat"`, `"code"`), not an
 * Android resource name; the UI layer maps it to an icon.
 */
data class ResponsePreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val iconKey: String,
    val systemPromptAddon: String,
    val temperature: Float? = null,
    val topP: Float? = null,
    val repeatPenalty: Float? = null
)

/** Fully resolved sampling values for one generation turn. */
data class SamplingParams(
    val temperature: Float,
    val topP: Float,
    val repeatPenalty: Float
)

/**
 * Built-in response style presets with stable ASCII ids and Russian UI strings.
 *
 * ### Hydration contract (for ChatViewModel / UI)
 * 1. Resolve the active preset with [byId] — `null` or an unknown id (for
 *    example, a preset removed in a future version) falls back to
 *    [defaultId] (`"standard"`), never throws.
 * 2. If [ResponsePreset.systemPromptAddon] is non-blank, append it **after**
 *    `Prefs.baseSystemPrompt` (and after the uncensored block, if enabled),
 *    separated by a blank line. The base prompt, identity rules and tool rules
 *    stay in force.
 * 3. Sampling overrides apply on top of [Prefs.temperature]:
 *    - effective temperature = `preset.temperature ?: prefs.temperature`,
 *      clamped to `0.1..1.2`;
 *    - effective topP = `preset.topP ?: 0.95f`, clamped to `0..1`;
 *    - effective repeatPenalty = `preset.repeatPenalty ?: 1.1f` (must be > 0).
 *    [effectiveSampling] implements exactly this arithmetic so callers do not
 *    need to duplicate it.
 */
object Presets {

    const val DEFAULT_ID = "standard"

    /** Id of the fallback preset; same as [DEFAULT_ID]. */
    val defaultId: String = DEFAULT_ID

    const val MIN_TEMPERATURE = 0.1f
    const val MAX_TEMPERATURE = 1.2f
    const val DEFAULT_TOP_P = 0.95f
    const val DEFAULT_REPEAT_PENALTY = 1.1f

    val all: List<ResponsePreset> = listOf(
        ResponsePreset(
            id = DEFAULT_ID,
            title = "Обычный",
            subtitle = "Сбалансированные ответы по умолчанию",
            iconKey = "chat",
            systemPromptAddon = ""
        ),
        ResponsePreset(
            id = "brief",
            title = "Кратко",
            subtitle = "Только суть, без лишних слов",
            iconKey = "bolt",
            systemPromptAddon = "Отвечай максимально кратко и по делу: без вступлений, повторов и воды. " +
                "Сначала суть, затем при необходимости короткие пункты. " +
                "Не опускай важные детали и не искажай смысл.",
            temperature = 0.4f
        ),
        ResponsePreset(
            id = "code",
            title = "Код",
            subtitle = "Инженерный стиль: минимум слов, точный код",
            iconKey = "code",
            systemPromptAddon = "Веди себя как опытный инженер-программист: давай минимум пояснений, " +
                "следи за корректностью кода, типами и граничными случаями. " +
                "Показывай готовый код сразу, без лишних предисловий.",
            temperature = 0.25f
        ),
        ResponsePreset(
            id = "creative",
            title = "Творчески",
            subtitle = "Образно, живо, нешаблонно",
            iconKey = "palette",
            systemPromptAddon = "Пиши образно и выразительно: используй метафоры, живые примеры и " +
                "разнообразные формулировки. Избегай шаблонных фраз, но сохраняй ясность и следуй запросу.",
            temperature = 0.95f
        ),
        ResponsePreset(
            id = "analyst",
            title = "Аналитик",
            subtitle = "Структурно, по шагам, с допущениями",
            iconKey = "insights",
            systemPromptAddon = "Отвечай как аналитик: структурируй ответ, разбивай решение на шаги, " +
                "указывай допущения, ограничения и риски. Опирайся на факты и проверяемые выводы; " +
                "если данных не хватает, прямо скажи об этом.",
            temperature = 0.3f
        )
    )

    /** Returns the preset with [id], or the default preset for `null`/unknown ids. */
    fun byId(id: String?): ResponsePreset =
        all.firstOrNull { it.id == id } ?: all.first { it.id == DEFAULT_ID }

    /**
     * Resolves effective sampling for [preset] on top of the user's base
     * temperature. Non-finite inputs fall back to safe defaults instead of
     * being passed to the engine.
     */
    fun effectiveSampling(preset: ResponsePreset, baseTemperature: Float): SamplingParams {
        val rawTemp = preset.temperature ?: baseTemperature
        val temp = if (rawTemp.isFinite()) rawTemp else 0.7f
        val rawTopP = preset.topP ?: DEFAULT_TOP_P
        val topP = if (rawTopP.isFinite()) rawTopP.coerceIn(0f, 1f) else DEFAULT_TOP_P
        val rawRepeat = preset.repeatPenalty ?: DEFAULT_REPEAT_PENALTY
        val repeatPenalty = if (rawRepeat.isFinite() && rawRepeat > 0f) rawRepeat else DEFAULT_REPEAT_PENALTY
        return SamplingParams(
            temperature = temp.coerceIn(MIN_TEMPERATURE, MAX_TEMPERATURE),
            topP = topP,
            repeatPenalty = repeatPenalty
        )
    }

    /** Convenience overload that resolves [presetId] via [byId] first. */
    fun effectiveSampling(presetId: String?, baseTemperature: Float): SamplingParams =
        effectiveSampling(byId(presetId), baseTemperature)
}

/**
 * One theme choice. [id] is persisted in `Prefs.themeId`; [title] and
 * [subtitle] are Russian UI strings. Actual colors live in the UI theme layer.
 */
data class ThemeOption(
    val id: String,
    val title: String,
    val subtitle: String
)

/**
 * Supported app themes with stable ids. The default is [OLED]; any stored id
 * that is not in [all] is coerced to [OLED] by [coerce].
 */
object AppThemes {

    const val OLED = "oled"
    const val MIDNIGHT = "midnight"
    const val LIGHT = "light"
    const val WARM = "warm"

    const val DEFAULT_ID = OLED

    val all: List<ThemeOption> = listOf(
        ThemeOption(
            id = OLED,
            title = "OLED-чёрная",
            subtitle = "Чистый чёрный фон, экономит батарею"
        ),
        ThemeOption(
            id = MIDNIGHT,
            title = "Тёмно-синяя",
            subtitle = "Глубокий синий фон для вечерних сессий"
        ),
        ThemeOption(
            id = LIGHT,
            title = "Светлая",
            subtitle = "Светлый фон для дневного света"
        ),
        ThemeOption(
            id = WARM,
            title = "Тёплая бумага",
            subtitle = "Тёплая бумажная подложка, мягкий контраст"
        )
    )

    fun isKnown(id: String?): Boolean = all.any { it.id == id }

    /** Returns [id] if supported, otherwise [OLED]. */
    fun coerce(id: String?): String = if (isKnown(id)) id!! else OLED

    fun byId(id: String?): ThemeOption = all.firstOrNull { it.id == id } ?: all.first { it.id == OLED }
}
