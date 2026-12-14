package io.zephyr.local.engine

/**
 * Streaming splitter for DeepSeek-style reasoning and tool-call blocks.
 *
 * The parser is incremental: it holds back only the bytes that could be the
 * beginning of an opening tag, so text appears in the UI as fast as the model
 * emits it. `think` blocks and `<tool_call>` payloads never leak into the
 * visible answer.
 */
class ReasoningParser(startInThinking: Boolean = false) {

    data class Delta(val content: String, val thinking: String)

    private enum class Mode { TEXT, THINKING, TOOL }

    private var mode: Mode = if (startInThinking) Mode.THINKING else Mode.TEXT
    private val buffer = StringBuilder()

    private val openThink = "<think>"
    private val closeThink = "</think>"
    private val openTool = "<tool_call>"
    private val closeTool = "</tool_call>"

    private val openTags = listOf(openThink, openTool)

    fun feed(chunk: String): Delta {
        if (chunk.isEmpty()) return Delta("", "")
        buffer.append(chunk)

        val content = StringBuilder()
        val thinking = StringBuilder()

        while (true) {
            when (mode) {
                Mode.TEXT -> {
                    val index = earliestOpenTag()
                    if (index < 0) {
                        val hold = partialTagTail()
                        val safe = buffer.length - hold
                        if (safe > 0) {
                            content.append(buffer, 0, safe)
                            buffer.delete(0, safe)
                        }
                        break
                    }
                    if (index > 0) {
                        content.append(buffer, 0, index)
                        buffer.delete(0, index)
                    }
                    val matched = openTags.firstOrNull { buffer.startsWith(it) }
                    if (matched == null) break
                    buffer.delete(0, matched.length)
                    mode = if (matched == openThink) Mode.THINKING else Mode.TOOL
                }

                Mode.THINKING -> {
                    val end = buffer.indexOf(closeThink)
                    if (end < 0) {
                        // Stream thoughts while keeping a possible partial closing tag.
                        val hold = partialSuffix(closeThink)
                        val safe = buffer.length - hold
                        if (safe > 0) {
                            thinking.append(buffer, 0, safe)
                            buffer.delete(0, safe)
                        }
                        // Safety valve: a model that forgot to close the block must not swallow the answer.
                        if (buffer.length > 6000) {
                            thinking.append(buffer)
                            buffer.clear()
                            mode = Mode.TEXT
                        }
                        break
                    }
                    thinking.append(buffer, 0, end)
                    buffer.delete(0, end + closeThink.length)
                    mode = Mode.TEXT
                }

                Mode.TOOL -> {
                    val end = buffer.indexOf(closeTool)
                    if (end < 0) break
                    buffer.delete(0, end + closeTool.length)
                    mode = Mode.TEXT
                }
            }
        }

        return Delta(content.toString(), thinking.toString())
    }

    /** Flush whatever is still buffered when generation stopped. */
    fun finish(): Delta {
        val content = StringBuilder()
        val thinking = StringBuilder()
        when (mode) {
            Mode.TEXT -> content.append(buffer)
            Mode.THINKING -> thinking.append(buffer)
            Mode.TOOL -> Unit
        }
        buffer.clear()
        return Delta(content.toString(), thinking.toString())
    }

    private fun earliestOpenTag(): Int {
        var best = -1
        for (tag in openTags) {
            val i = buffer.indexOf(tag)
            if (i >= 0 && (best < 0 || i < best)) best = i
        }
        return best
    }

    /** Length of a suffix that could still become one of the opening tags. */
    private fun partialTagTail(): Int {
        var max = 0
        for (tag in openTags) {
            val limit = minOf(tag.length - 1, buffer.length)
            for (len in limit downTo 1) {
                if (buffer.regionMatches(buffer.length - len, tag, 0, len)) {
                    if (len > max) max = len
                    break
                }
            }
        }
        return max
    }

    private fun partialSuffix(tag: String): Int {
        val limit = minOf(tag.length - 1, buffer.length)
        for (len in limit downTo 1) {
            if (buffer.regionMatches(buffer.length - len, tag, 0, len)) return len
        }
        return 0
    }
}
