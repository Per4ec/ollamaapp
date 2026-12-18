package io.zephyr.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileIntentTest {

    @Test
    fun detectsExplicitFileAndCodeRequests() {
        assertTrue(FileIntent.detect("Создай файл заметки и сохрани в workspace"))
        assertTrue(FileIntent.detect("Напиши код калькулятора на Python"))
        assertTrue(FileIntent.detect("Написать скрипт для сортировки файлов"))
        assertTrue(FileIntent.detect("Сделай игру змейка на js"))
        assertTrue(FileIntent.detect("Напиши функцию проверки палиндрома"))
    }

    @Test
    fun ignoresSmallTalkAndQuestions() {
        assertFalse(FileIntent.detect("Привет, как дела?"))
        assertFalse(FileIntent.detect("Как создать файл в Linux?"))
        assertFalse(FileIntent.detect("Что такое рекурсия?"))
        assertFalse(FileIntent.detect("Напиши стих про осень"))
        assertFalse(FileIntent.detect("Расскажи анекдот"))
        assertFalse(FileIntent.detect(""))
    }

    @Test
    fun detectsLanguagesAndFallbackNames() {
        assertEquals("py", FileIntent.detectLanguage("напиши калькулятор на python"))
        assertEquals("kt", FileIntent.detectLanguage("напиши класс на Kotlin"))
        assertEquals("html", FileIntent.detectLanguage("сделай сайт-лендинг"))
        assertEquals("js", FileIntent.detectLanguage("скрипт на JavaScript"))
        assertEquals(null, FileIntent.detectLanguage("просто текст"))

        assertEquals("calculator.py", FileIntent.fallbackName("напиши калькулятор"))
        assertEquals("index.html", FileIntent.fallbackName("сделай сайт"))
        assertEquals("plans.md", FileIntent.fallbackName("создай plans.md"))
        assertEquals("note.txt", FileIntent.fallbackName("создай заметку"))
    }

    @Test
    fun codeRequestClassificationAndTranslit() {
        assertTrue(FileIntent.isCodeRequest("напиши бота", "py"))
        assertFalse(FileIntent.isCodeRequest("создай текст письма", "txt"))
        assertEquals("privet-mir.py", FileIntent.translit("привет-мир.py"))
    }
}
