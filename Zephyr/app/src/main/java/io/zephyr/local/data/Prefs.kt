package io.zephyr.local.data

import android.content.Context

class Prefs(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences("zephyr_prefs", Context.MODE_PRIVATE)

    var systemPrompt: String
        get() = sp.getString("system_prompt", null) ?: DEFAULT_SYSTEM_PROMPT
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

    var threads: Int
        get() = sp.getInt("threads", 0)
        set(value) = sp.edit().putInt("threads", value).apply()

    var folderUri: String?
        get() = sp.getString("folder_uri", null)
        set(value) = sp.edit().putString("folder_uri", value).apply()

    var terminalUri: String?
        get() = sp.getString("terminal_uri", null)
        set(value) = sp.edit().putString("terminal_uri", value).apply()

    var memoryEnabled: Boolean
        get() = sp.getBoolean("memory_enabled", true)
        set(value) = sp.edit().putBoolean("memory_enabled", value).apply()

    var selectedModelId: String?
        get() = sp.getString("selected_model", null)
        set(value) = sp.edit().putString("selected_model", value).apply()

    var onboardingDone: Boolean
        get() = sp.getBoolean("onboarding_done", false)
        set(value) = sp.edit().putBoolean("onboarding_done", value).apply()

    var lastChatId: String?
        get() = sp.getString("last_chat", null)
        set(value) = sp.edit().putString("last_chat", value).apply()

    var advisorReady: Boolean
        get() = sp.getBoolean("advisor_ready", false)
        set(value) = sp.edit().putBoolean("advisor_ready", value).apply()

    var advisorJson: String?
        get() = sp.getString("advisor_json", null)
        set(value) = sp.edit().putString("advisor_json", value).apply()

    var tuningThreads: Int
        get() = sp.getInt("tune_threads", 4)
        set(value) = sp.edit().putInt("tune_threads", value).apply()

    var tuningBatch: Int
        get() = sp.getInt("tune_batch", 256)
        set(value) = sp.edit().putInt("tune_batch", value).apply()

    var tuningContext: Int
        get() = sp.getInt("tune_context", 8192)
        set(value) = sp.edit().putInt("tune_context", value).apply()

    var toolsEnabled: Boolean
        get() = sp.getBoolean("tools_enabled", true)
        set(value) = sp.edit().putBoolean("tools_enabled", value).apply()

    /** Показано ли объяснение/запрос разрешения на фоновую работу (первый запуск). */
    var backgroundAsked: Boolean
        get() = sp.getBoolean("background_asked", false)
        set(value) = sp.edit().putBoolean("background_asked", value).apply()

    /** Последний открытый экран (ONBOARD/ANALYZE/PICK/CHAT) — восстановление при входе. */
    var lastScreen: String?
        get() = sp.getString("last_screen", null)
        set(value) = sp.edit().putString("last_screen", value).apply()

    /** id чата, для которого сохранена позиция скролла. */
    var chatScrollId: String?
        get() = sp.getString("chat_scroll_id", null)
        set(value) = sp.edit().putString("chat_scroll_id", value).apply()

    /** Позиция скролла (firstVisibleItemIndex) последнего открытого чата. */
    var chatScrollPos: Int
        get() = sp.getInt("chat_scroll_pos", 0)
        set(value) = sp.edit().putInt("chat_scroll_pos", value).apply()

    /** Загрузки, шедшие в момент выхода, — продолжаем их при следующем запуске. */
    var activeDownloads: String?
        get() = sp.getString("active_downloads", null)
        set(value) = sp.edit().putString("active_downloads", value).apply()

    fun activeDownloadIds(): Set<String> =
        activeDownloads?.split(',')?.mapNotNull { it.trim().takeIf { s -> s.isNotEmpty() } }?.toSet()
            ?: emptySet()

    fun setActiveDownloadIds(ids: Set<String>) {
        activeDownloads = ids.joinToString(",").takeIf { it.isNotEmpty() }
    }

    companion object {
        val DEFAULT_SYSTEM_PROMPT = """
            Ты — Zephyr, локальный ИИ-ассистент, который работает прямо на телефоне пользователя.
            Отвечай на языке пользователя, кратко и по существу, без канцелярита.
            Ты умеешь пользоваться инструментами: веб-поиск, загрузка страниц, файлы, терминал, калькулятор.
            Если для ответа нужны свежие данные, файлы или вычисления — вызывай инструмент, а не выдумывай.
            Никогда не утверждай, что выполнил действие, если инструмент не вернул успешный результат.
        """.trimIndent()
    }
}
