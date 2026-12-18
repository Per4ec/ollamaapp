package io.zephyr.local.data

/**
 * Deterministic long-term memory helper. Small local models cannot reliably
 * decide what to store, so explicit personal facts and "запомни…" requests are
 * extracted here without a model call and merged into the persistent notes.
 */
object MemoryNotes {
    const val MAX_MEMORY_CHARS = 4000

    private val sentenceSplit = Regex("(?<=[.!?;\\n])\\s+")

    fun extractUserFacts(text: String): List<String> {
        val raw = text.trim()
        if (raw.isBlank()) return emptyList()
        val facts = LinkedHashSet<String>()

        Regex("(?:меня зовут|мо[её] имя|я зовусь|зови меня)\\s+([A-Za-zА-Яа-яЁё][A-Za-zА-Яа-яЁё0-9_-]{1,30})", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.let { name ->
                facts += "Имя пользователя: ${name.trim('.', ',', '!', '?')}"
            }
        Regex("\\b(?:я|мне)\\s+(\\d{1,3})\\s+(?:год|года|лет)\\b", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.let { age ->
                facts += "Возраст пользователя: $age"
            }

        val clauses = raw.split(sentenceSplit).map { it.trim() }.filter { it.isNotBlank() }
        for (clause in clauses) {
            val cleaned = clause.trimEnd('.', '!', '?', ';')
            fun remember(label: String, value: String) {
                val v = value.trim(' ', ',', '.', '!', '?', ';', ':', '«', '»', '"')
                if (v.length in 2..160) facts += "$label: $v"
            }
            // Explicit request: "запомни, что ..." / "запомни: ..."
            val rememberMatch = Regex("^\\s*(?:пожалуйста,?\\s+)?запомни\\b(?:\\s*,?\\s*(?:что|про)\\b)?\\s*[:,–—-]?\\s*(.+)$", RegexOption.IGNORE_CASE)
                .find(cleaned)
            val content = rememberMatch
                ?.groupValues?.get(1)?.trim()?.trimEnd('.', '!', '?', ';')
                ?: cleaned
            val alreadyStructured = Regex(
                "^(?:меня зовут|мо[её] имя|я люблю|мне нравится|я предпочитаю|я не люблю|мне не нравится|" +
                    "я работаю|я учусь|я живу|я занимаюсь|моя профессия|моя работа|моя цель|мой город|моя специальность)\\b",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(content)
            if (rememberMatch != null && !alreadyStructured && content.length in 3..200) {
                facts += "Запомнить: $content"
            }
            Regex("^(?:я люблю|мне нравится|я обожаю|я предпочитаю|мне больше нравится|мне удобнее)\\b\\s*(.+)$", RegexOption.IGNORE_CASE)
                .find(content)?.let { remember("Предпочтение", it.groupValues[1]) }
            Regex("^(?:я не люблю|мне не нравится|я ненавижу|не люблю)\\b\\s*(.+)$", RegexOption.IGNORE_CASE)
                .find(content)?.let { remember("Не нравится", it.groupValues[1]) }
            Regex("^(?:я работаю|я учусь|я живу|я занимаюсь|моя профессия|моя работа|моя цель|мой город|моя специальность)\\b\\s*(.*)$", RegexOption.IGNORE_CASE)
                .find(content)?.let {
                    if (content.length in 2..200) facts += "О пользователе: $content"
                }
        }
        return facts.toList()
    }

    fun merge(existing: String, additions: List<String>, maxChars: Int = MAX_MEMORY_CHARS): String {
        if (additions.isEmpty()) return existing.trim()
        val lines = existing.lines().map { it.trim() }.filter { it.isNotBlank() }.toMutableList()
        val seen = lines.map { it.lowercase() }.toMutableSet()
        for (raw in additions) {
            val line = raw.trim().replace(Regex("\\s+"), " ").take(220)
            if (line.isBlank()) continue
            val key = line.lowercase()
            if (key in seen) continue
            // Avoid near-duplicates such as "Имя пользователя: Иван" repeated with punctuation.
            if (seen.any { it.contains(key) || key.contains(it) }) continue
            lines += line
            seen += key
        }
        var result = lines.joinToString("\n")
        while (result.length > maxChars && lines.size > 1) {
            lines.removeAt(0)
            result = lines.joinToString("\n")
        }
        return result.takeLast(maxChars).trim()
    }

    fun mergeText(existing: String, addition: String, maxChars: Int = MAX_MEMORY_CHARS): String =
        merge(existing, addition.lines().map { it.trim() }.filter { it.isNotBlank() }, maxChars)

    fun combined(sessionMemory: String, globalMemory: String): String {
        val out = LinkedHashSet<String>()
        (sessionMemory + "\n" + globalMemory).lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isBlank()) return@forEach
            val key = trimmed.lowercase()
            if (out.none { it.lowercase().let { old -> old == key || old.contains(key) || key.contains(old) } }) {
                out += trimmed
            }
        }
        return out.joinToString("\n")
    }
}
