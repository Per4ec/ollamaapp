package io.zephyr.local.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserTest {

    private fun normalize(s: String) = s.replace(Regex("\\s+"), " ").trim()

    @Test
    fun thinkingBlockSplitAcrossTokens() {
        val parser = ReasoningParser(startInThinking = false)
        val content = StringBuilder()
        val thinking = StringBuilder()
        listOf("Привет", " <thi", "nk> думаю", " ещё</thi", "nk> ответ").forEach { chunk ->
            val delta = parser.feed(chunk)
            content.append(delta.content)
            thinking.append(delta.thinking)
        }
        val tail = parser.finish()
        content.append(tail.content)
        thinking.append(tail.thinking)

        assertEquals("Привет ответ", normalize(content.toString()))
        assertEquals("думаю ещё", normalize(thinking.toString()))
    }

    @Test
    fun toolCallIsHiddenFromAnswer() {
        val parser = ReasoningParser(startInThinking = false)
        val content = StringBuilder()
        val raw = StringBuilder()
        listOf(
            "Сейчас ",
            "<tool_call>{\"tool\":\"calc\",\"args\":{\"expression\":\"2+2\"}}</tool_call>",
            " готово"
        ).forEach { chunk ->
            raw.append(chunk)
            content.append(parser.feed(chunk).content)
        }
        assertEquals("Сейчас готово", normalize(content.toString()))

        val calls = ToolCallParser.extract(raw.toString())
        assertEquals(1, calls.size)
        assertEquals("calc", calls[0].name)
        assertEquals("2+2", calls[0].args["expression"]?.toString()?.trim('"'))
    }

    @Test
    fun balancedBracesInsideStrings() {
        val text = "<tool_call>{\"tool\":\"file_write\",\"args\":{\"path\":\"a}b\",\"content\":\"x}y\\\"z\"}}</tool_call>"
        val calls = ToolCallParser.extract(text)
        assertEquals(1, calls.size)
        assertEquals("file_write", calls[0].name)
        val content = calls[0].args["content"]?.toString().orEmpty()
        assertTrue(content.contains("x}y"))
    }

    @Test
    fun reasoningModelStartsWithThink() {
        val parser = ReasoningParser(startInThinking = true)
        val d1 = parser.feed("сначала проверю")
        val d2 = parser.feed("</think>Готово.")
        val tail = parser.finish()
        assertEquals("", d1.content)
        assertEquals("сначала проверю", normalize(d1.thinking))
        assertEquals("Готово.", normalize(d2.content + tail.content))
    }

    @Test
    fun stripToolBlocksRemovesPayload() {
        val text = "До <tool_call>{\"tool\":\"now\",\"args\":{}}</tool_call> после"
        assertEquals("До после", normalize(ToolCallParser.stripToolBlocks(text)))
    }

    @Test
    fun plainAnswerNeverProducesThinking() {
        val parser = ReasoningParser(startInThinking = false)
        val content = StringBuilder()
        val thinking = StringBuilder()
        listOf("При", "вет", "!").forEach { chunk ->
            val delta = parser.feed(chunk)
            content.append(delta.content)
            thinking.append(delta.thinking)
        }
        val tail = parser.finish()
        content.append(tail.content)
        thinking.append(tail.thinking)
        assertEquals("Привет!", content.toString())
        assertTrue(thinking.toString().isBlank())
    }

    @Test
    fun unclosedThinkingBlockDoesNotSwallowAnswer() {
        val parser = ReasoningParser(startInThinking = false)
        val content = StringBuilder()
        val thinking = StringBuilder()
        val deltas = listOf("Ответ ", "<think>", "долго думаю ", "x".repeat(6100), " всё-таки ответ")
        deltas.forEach { chunk ->
            val delta = parser.feed(chunk)
            content.append(delta.content)
            thinking.append(delta.thinking)
        }
        val tail = parser.finish()
        content.append(tail.content)
        thinking.append(tail.thinking)
        assertTrue(content.toString().contains("всё-таки ответ"))
        assertTrue(thinking.toString().contains("долго думаю"))
    }
}
