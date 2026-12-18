package io.zephyr.local.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryNotesTest {

    @Test
    fun extractsNameAgePreferencesAndExplicitRemember() {
        val facts = MemoryNotes.extractUserFacts(
            "Привет! Меня зовут Иван, мне 27 лет. Я люблю кофе с молоком. Запомни, что я живу в Казани."
        )
        assertTrue(facts.any { it.contains("Иван") })
        assertTrue(facts.any { it.contains("27") })
        assertTrue(facts.any { it.contains("кофе с молоком") })
        assertTrue(facts.any { it.contains("Казани") })
    }

    @Test
    fun explicitRememberOfPreferenceUsesPreferenceNotRawDuplicate() {
        val facts = MemoryNotes.extractUserFacts("Запомни, что я предпочитаю тёмную тему")
        assertTrue(facts.any { it == "Предпочтение: тёмную тему" })
        assertFalse(facts.any { it.startsWith("Запомнить:") })
    }

    @Test
    fun plainPhraseDoesNotProduceMemory() {
        assertTrue(MemoryNotes.extractUserFacts("Какая сегодня погода?").isEmpty())
        assertTrue(MemoryNotes.extractUserFacts("").isEmpty())
    }

    @Test
    fun mergeDeduplicatesAndKeepsNewestWithinLimit() {
        val merged = MemoryNotes.merge(
            "Имя пользователя: Иван\nПредпочтение: кофе",
            listOf("Имя пользователя: Иван", "Предпочтение: тёмная тема", "О пользователе: я работаю программистом"),
            maxChars = 220
        )
        assertEquals(1, Regex("Иван").findAll(merged).count())
        assertTrue(merged.contains("О пользователе"))
        assertTrue(merged.contains("тёмная тема"))
        assertTrue(merged.length <= 220)
    }

    @Test
    fun combinedSessionAndGlobalMemoryDeduplicates() {
        val combined = MemoryNotes.combined(
            "Имя пользователя: Иван\nПредпочтение: кофе",
            "Имя пользователя: Иван"
        )
        assertEquals("Имя пользователя: Иван\nПредпочтение: кофе", combined)
    }
}
