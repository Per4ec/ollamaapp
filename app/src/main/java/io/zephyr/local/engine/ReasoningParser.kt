package io.zephyr.local.engine

/**
 * Streaming splitter for DeepSeek/Qwen-style reasoning and tool-call blocks.
 *
 * The parser is incremental: it holds back only the characters that could still
 * become the beginning of an opening tag, so text appears in the UI as fast as
 * the model emits it. `think` blocks and `<tool_call>` payloads never leak into
 * the visible answer — even when a tag is split across several tokens.
 *
 * Two families need special handling:
 *  - DeepSeek-R1 distills and Qwen3 distills may *pre-open* the reasoning block
 *    in the chat template (the model starts writing thoughts without emitting
 *    `<think>`). [startInThinking] puts the parser in that mode; a closing tag
 *    is still recognised.
 *  - Some templates open the block explicitly and may repeat `<think>` inside a
 *    pre-opened block. A leading opening tag is swallowed instead of being shown
 *    as thought text.
 */
class ReasoningParser(startInThinking: Boolean = false) {

    data class Delta(val content: String, val thinking: String)

    private enum class Mode { TEXT, THINKING, TOOL }

    private var mode: Mode = if (startInThinking) Mode.THINKING else Mode.TEXT
    private val buffer = StringBuilder()
    /** Visible characters emitted for the current unclosed think block. */
    private var thinkingChars = 0
    /** True until the first non-whitespace character of a pre-opened block. */
    private var thinkingStart = startInThinking

    /**
     * True when generation ended *inside* a thought block, i.e. the model never
     * emitted its closing tag. The caller uses this to promote the buffered text
     * to the visible answer instead of showing an empty bubble. A model that
     * never uses think tags at all leaves this false and streams normally.
     */
    var endedInThinking: Boolean = false
        private set

    private val openThink = listOf("<think>", "<thinking>", "<reasoning>", "<thought>")
    private val closeThink = listOf("</think>", "</thinking>", "</reasoning>", "</thought>")
    private val openTool = "<tool_call>"
    private val closeTool = "</tool_call>"

    fun feed(chunk: String): Delta {
        if (chunk.isEmpty()) return Delta("", "")
        buffer.append(chunk)

        val content = StringBuilder()
        val thinking = StringBuilder()

        while (true) {
            when (mode) {
                Mode.TEXT -> {
                    val hit = earliest(openThink + openTool)
                    if (hit == null) {
                        val hold = partialTail(openThink + openTool)
                        val safe = buffer.length - hold
                        if (safe > 0) {
                            content.append(buffer, 0, safe)
                            buffer.delete(0, safe)
                        }
                        break
                    }
                    if (hit.second > 0) {
                        content.append(buffer, 0, hit.second)
                        buffer.delete(0, hit.second)
                    }
                    buffer.delete(0, hit.first.length)
                    thinkingChars = 0
                    thinkingStart = true
                    mode = if (hit.first == openTool) Mode.TOOL else Mode.THINKING
                }

                Mode.THINKING -> {
                    // A pre-opened block may still print its own opening tag.
                    // Swallow it together with the following newline so the
                    // thought text starts cleanly, even when the tag is split
                    // across chunks. Hold the short prefix until it is certain
                    // whether a tag is coming.
                    if (thinkingStart) {
                        val leadingOpen = openThink
                            .map { buffer.indexOf(it) }
                            .filter { it >= 0 }
                            .minOrNull()
                        if (leadingOpen != null && leadingOpen <= 4) {
                            val tag = openThink.first { buffer.indexOf(it) == leadingOpen }
                            val after = leadingOpen + tag.length
                            buffer.delete(0, after)
                            if (buffer.startsWith("\n")) buffer.delete(0, 1)
                            thinkingStart = false
                        } else if (couldBecomeLeadingOpen()) {
                            break
                        } else {
                            thinkingStart = false
                        }
                    }
                    val hit = earliest(closeThink)
                    if (hit == null) {
                        // Stream thoughts while keeping a possible partial closing tag.
                        val hold = partialTail(closeThink)
                        val safe = buffer.length - hold
                        if (safe > 0) {
                            thinking.append(buffer, 0, safe)
                            thinkingChars += safe
                            buffer.delete(0, safe)
                        }
                        // Safety valve: a model that forgot to close the block must not
                        // swallow the answer.
                        if (thinkingChars + buffer.length > 6000) {
                            thinking.append(buffer)
                            thinkingChars = 0
                            buffer.clear()
                            thinkingStart = false
                            mode = Mode.TEXT
                        }
                        break
                    }
                    thinking.append(buffer, 0, hit.second)
                    thinkingChars = 0
                    buffer.delete(0, hit.second + hit.first.length)
                    mode = Mode.TEXT
                    thinkingStart = false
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
        endedInThinking = mode == Mode.THINKING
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

    /** Earliest occurrence of any tag: (tag, index), or null. */
    private fun earliest(tags: List<String>): Pair<String, Int>? {
        var best: String? = null
        var index = -1
        for (tag in tags) {
            val i = buffer.indexOf(tag)
            if (i >= 0 && (index < 0 || i < index)) {
                best = tag
                index = i
            }
        }
        val found = best ?: return null
        return found to index
    }

    /** Length of a suffix that could still become one of the tags. */
    private fun partialTail(tags: List<String>): Int {
        var max = 0
        for (tag in tags) {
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

    /** True while the thought prefix could still begin with an optional opening tag. */
    private fun couldBecomeLeadingOpen(): Boolean {
        if (buffer.length <= 4) return true
        for (tag in openThink) {
            val maxStart = minOf(4, buffer.length - 1)
            for (start in 0..maxStart) {
                val restLen = buffer.length - start
                if (restLen >= tag.length) continue
                var matches = true
                for (i in 0 until restLen) {
                    if (buffer[start + i] != tag[i]) {
                        matches = false
                        break
                    }
                }
                if (matches) return true
            }
        }
        return false
    }
}
