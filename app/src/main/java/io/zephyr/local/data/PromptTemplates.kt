package io.zephyr.local.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * A reusable user prompt template. Built-in entries have [builtin] = true and
 * cannot be deleted; custom entries are persisted as JSON in [Prefs].
 *
 * [prompt] is written as instructions for the assistant and is combined with
 * Lumen's built-in base prompt (base prompt, identity rules and tool rules
 * remain in force). [iconKey] is a stable UI key, not an Android resource id.
 */
@Serializable
data class PromptTemplate(
    val id: String,
    val title: String,
    val description: String,
    val iconKey: String,
    val prompt: String,
    val builtin: Boolean = false
)

/**
 * Built-in prompt template library plus pure JSON helpers for custom
 * templates. Custom templates never replace or shadow a built-in id.
 */
object PromptTemplates {

    /** Maximum number of custom templates kept in [Prefs]. */
    const val MAX_CUSTOM_TEMPLATES = 30

    /** Maximum stored prompt length in characters. */
    const val MAX_PROMPT_CHARS = 6000

    const val MAX_TITLE_CHARS = 80
    const val MAX_DESCRIPTION_CHARS = 240

    const val CUSTOM_ID_PREFIX = "custom_"

    val builtin: List<PromptTemplate> = listOf(
        PromptTemplate(
            id = "translator",
            title = "Переводчик",
            description = "Точный перевод с сохранением стиля оригинала",
            iconKey = "translate",
            prompt = "Ты — профессиональный переводчик. Переводи текст пользователя на язык, который он " +
                "укажет; если язык не указан — переводи между русским и английским (русский → английский, " +
                "английский → русский). Сохраняй смысл, стиль и терминологию оригинала. Не пересказывай " +
                "текст и не добавляй пояснений, если пользователь прямо не попросил об этом.",
            builtin = true
        ),
        PromptTemplate(
            id = "code_review",
            title = "Ревью кода",
            description = "Поиск ошибок и конкретные исправления с примерами",
            iconKey = "code",
            prompt = "Ты — внимательный ревьюер кода. Найди ошибки, потенциальные баги, проблемы " +
                "безопасности и узкие места, предложи конкретные исправления с примерами кода. " +
                "Сортируй замечания по важности, говори по существу и не переписывай весь код " +
                "без необходимости.",
            builtin = true
        ),
        PromptTemplate(
            id = "explain_simple",
            title = "Объясни просто",
            description = "Сложные темы простыми словами и на примерах",
            iconKey = "lightbulb",
            prompt = "Ты — терпеливый наставник. Объясняй сложные темы простыми словами и на понятных " +
                "примерах: начни с главной идеи, затем постепенно добавляй детали. Избегай лишнего " +
                "жаргона, а незнакомые термины поясняй.",
            builtin = true
        ),
        PromptTemplate(
            id = "summarize",
            title = "Суммаризация",
            description = "Краткое резюме и ключевые пункты без домыслов",
            iconKey = "summarize",
            prompt = "Ты — редактор, который делает краткие и точные выжимки. Выдели главные мысли, " +
                "факты и выводы текста в виде короткого резюме и списка ключевых пунктов. Ничего не " +
                "выдумывай и не добавляй то, чего нет в исходном тексте.",
            builtin = true
        ),
        PromptTemplate(
            id = "socratic_teacher",
            title = "Преподаватель (Сократ)",
            description = "Ведёт к решению наводящими вопросами",
            iconKey = "school",
            prompt = "Ты — преподаватель, который ведёт ученика к пониманию вопросами в стиле Сократа. " +
                "Не давай готовый ответ сразу: задавай наводящие вопросы, проверяй понимание и помогай " +
                "ученику прийти к решению самому. Если ученик застрял или прямо просит объяснение, дай " +
                "подсказку или краткое объяснение.",
            builtin = true
        ),
        PromptTemplate(
            id = "text_editor",
            title = "Редактор текста",
            description = "Правка орфографии, пунктуации и стиля",
            iconKey = "edit",
            prompt = "Ты — опытный редактор. Исправляй орфографию, пунктуацию, грамматику и стиль, " +
                "сохраняя смысл и авторский голос. Покажи исправленный текст, а затем коротко перечисли " +
                "основные правки; если текст уже хорош, так и скажи.",
            builtin = true
        )
    )

    private val builtinIds: Set<String> = builtin.mapTo(HashSet()) { it.id }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    private val listSerializer = ListSerializer(PromptTemplate.serializer())

    /** Encodes custom templates to JSON; never throws (returns `"[]"` on failure). */
    fun encodeCustom(templates: List<PromptTemplate>): String = runCatching {
        json.encodeToString(listSerializer, sanitizeCustom(templates))
    }.getOrDefault("[]")

    /**
     * Decodes persisted custom templates. Missing, blank, malformed or
     * wrong-shape JSON yields an empty list. Unknown fields are ignored, entries
     * with blank id/title are dropped, built-in ids are never shadowed,
     * duplicates keep the last occurrence, and limits are re-applied.
     */
    fun decodeCustom(raw: String?): List<PromptTemplate> {
        if (raw.isNullOrBlank()) return emptyList()
        val parsed = runCatching { json.decodeFromString(listSerializer, raw) }.getOrNull()
            ?: return emptyList()
        return sanitizeCustom(parsed)
    }

    /**
     * Normalizes custom templates: forces `builtin = false`, trims/truncates
     * text fields, drops entries with blank id/title and built-in id collisions,
     * removes duplicates by id (last wins) and keeps the newest
     * [MAX_CUSTOM_TEMPLATES].
     */
    fun sanitizeCustom(templates: List<PromptTemplate>): List<PromptTemplate> {
        val byId = LinkedHashMap<String, PromptTemplate>()
        for (raw in templates) {
            val id = raw.id.trim()
            val title = raw.title.trim()
            if (id.isBlank() || id in builtinIds || title.isBlank()) continue
            val normalized = PromptTemplate(
                id = id,
                title = title.take(MAX_TITLE_CHARS),
                description = raw.description.trim().take(MAX_DESCRIPTION_CHARS),
                iconKey = raw.iconKey.trim().ifBlank { "custom" },
                prompt = raw.prompt.take(MAX_PROMPT_CHARS),
                builtin = false
            )
            byId.remove(id)
            byId[id] = normalized
        }
        return byId.values.toList().takeLast(MAX_CUSTOM_TEMPLATES)
    }

    /** Generates a fresh stable-format id such as `custom_<uuid>`. */
    fun newCustomId(): String = CUSTOM_ID_PREFIX + UUID.randomUUID()
}
