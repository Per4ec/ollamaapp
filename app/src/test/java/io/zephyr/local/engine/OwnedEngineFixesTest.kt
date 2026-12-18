package io.zephyr.local.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OwnedEngineFixesTest {

    private fun normalize(s: String) = s.replace(Regex("\\s+"), " ").trim()

    @Test
    fun splitLeadingOpeningTagIsSwallowed() {
        val parser = ReasoningParser(startInThinking = true)
        val content = StringBuilder()
        val thinking = StringBuilder()
        listOf("<thi", "nking>\nмысль</thi", "nking>", "Ответ").forEach { chunk ->
            val delta = parser.feed(chunk)
            content.append(delta.content)
            thinking.append(delta.thinking)
        }
        val tail = parser.finish()
        content.append(tail.content)
        thinking.append(tail.thinking)

        assertEquals("мысль", normalize(thinking.toString()))
        assertEquals("Ответ", normalize(content.toString()))
    }

    @Test
    fun leadingWhitespaceBeforeSplitOpeningTagIsSwallowed() {
        val parser = ReasoningParser(startInThinking = true)
        val content = StringBuilder()
        val thinking = StringBuilder()
        listOf("  <thi", "nking>\n  мысль", "</thinking>", " Ответ").forEach { chunk ->
            val delta = parser.feed(chunk)
            content.append(delta.content)
            thinking.append(delta.thinking)
        }
        val tail = parser.finish()
        content.append(tail.content)
        thinking.append(tail.thinking)

        assertEquals("мысль", normalize(thinking.toString()))
        assertEquals("Ответ", normalize(content.toString()))
    }

    @Test
    fun nonTagAngleTextIsStillThought() {
        val parser = ReasoningParser(startInThinking = true)
        val delta = parser.feed("<div>мысль</thinking>Ответ")
        val tail = parser.finish()
        assertEquals("<div>мысль", normalize(delta.thinking + tail.thinking))
        assertEquals("Ответ", normalize(delta.content + tail.content))
    }

    @Test
    fun stripToolBlocksHandlesFencedToolAndJsonToolCalls() {
        val fencedTool = "До\n```tool\n{\"tool\":\"calc\",\"args\":{\"expression\":\"2+2\",\"nested\":{\"a\":1}}}\n```\nпосле"
        assertEquals("До после", normalize(ToolCallParser.stripToolBlocks(fencedTool)))

        val fencedJsonTool = "До ```json {\"tool\":\"calc\",\"args\":{\"expression\":\"2+2\"}} ``` после"
        assertEquals("До после", normalize(ToolCallParser.stripToolBlocks(fencedJsonTool)))

        val bracesAndBackticks = "```tool {\"tool\":\"file_write\",\"args\":{\"text\":\"a}``` b\"}} ```"
        assertEquals("", ToolCallParser.stripToolBlocks(bracesAndBackticks).trim())

        val ordinaryJson = "```json\n{\"answer\":1}\n```"
        assertEquals(ordinaryJson, ToolCallParser.stripToolBlocks(ordinaryJson))
    }

    @Test
    fun pathContainmentHasSeparatorBoundary() {
        val parent = Files.createTempDirectory("lumen-paths").toFile()
        try {
            val root = File(parent, "projects").apply { mkdirs() }
            val sibling = File(parent, "projects2").apply { mkdirs() }
            assertTrue(isInsideDirectory(root, root))
            assertTrue(isInsideDirectory(root, File(root, "nested/file.txt")))
            assertFalse(isInsideDirectory(root, File(sibling, "file.txt")))
            assertFalse(isInsideDirectory(root, File(root, "../projects2/file.txt")))
        } finally {
            parent.deleteRecursively()
        }
    }
}
