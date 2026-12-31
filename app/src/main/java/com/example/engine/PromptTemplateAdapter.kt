package com.example.engine

import com.example.core.model.PromptTemplateFormat

data class PromptMessage(
    val role: String, // "system", "user", "assistant"
    val content: String
)

data class ThinkStreamChunk(
    val visibleDelta: String,
    val thoughtDelta: String,
    val isThinking: Boolean
)

/**
 * Stateful streaming parser that strips `<think>...</think>` tags cleanly across chunk boundaries,
 * routing internal reasoning into [thoughtDelta] and user-facing reply into [visibleDelta].
 */
class ThinkTagStreamFilter {
    private val pending = StringBuilder()
    private var inThinkBlock = false
    private var trimNextVisibleLeading = false

    val isThinkingNow: Boolean
        get() = inThinkBlock

    fun processChunk(chunk: String): ThinkStreamChunk {
        if (chunk.isEmpty()) {
            return ThinkStreamChunk(visibleDelta = "", thoughtDelta = "", isThinking = inThinkBlock)
        }
        pending.append(chunk)
        val visibleOut = StringBuilder()
        val thoughtOut = StringBuilder()

        while (pending.isNotEmpty()) {
            val current = pending.toString()
            if (inThinkBlock) {
                val closeIdx = current.indexOf(CLOSE_TAG, ignoreCase = true)
                if (closeIdx >= 0) {
                    if (closeIdx > 0) {
                        thoughtOut.append(current, 0, closeIdx)
                    }
                    pending.delete(0, closeIdx + CLOSE_TAG.length)
                    inThinkBlock = false
                    trimNextVisibleLeading = true
                    continue
                }
                val partialLen = longestTagPrefixSuffix(current, CLOSE_TAG)
                val safeEnd = current.length - partialLen
                if (safeEnd > 0) {
                    thoughtOut.append(current, 0, safeEnd)
                    pending.delete(0, safeEnd)
                }
                break
            } else {
                val openIdx = current.indexOf(OPEN_TAG, ignoreCase = true)
                val strayCloseIdx = current.indexOf(CLOSE_TAG, ignoreCase = true)
                when {
                    openIdx >= 0 && (strayCloseIdx < 0 || openIdx < strayCloseIdx) -> {
                        if (openIdx > 0) {
                            appendVisible(visibleOut, current.substring(0, openIdx))
                        }
                        pending.delete(0, openIdx + OPEN_TAG.length)
                        inThinkBlock = true
                    }
                    strayCloseIdx >= 0 -> {
                        // Some chat templates inject `<think>` in the prompt so model starts directly with reasoning + `</think>`.
                        if (strayCloseIdx > 0 && visibleOut.isEmpty()) {
                            thoughtOut.append(current, 0, strayCloseIdx)
                        } else if (strayCloseIdx > 0) {
                            appendVisible(visibleOut, current.substring(0, strayCloseIdx))
                        }
                        pending.delete(0, strayCloseIdx + CLOSE_TAG.length)
                        trimNextVisibleLeading = true
                    }
                    else -> {
                        val partialOpen = longestTagPrefixSuffix(current, OPEN_TAG)
                        val partialClose = longestTagPrefixSuffix(current, CLOSE_TAG)
                        val partialLen = maxOf(partialOpen, partialClose)
                        val safeEnd = current.length - partialLen
                        if (safeEnd > 0) {
                            appendVisible(visibleOut, current.substring(0, safeEnd))
                            pending.delete(0, safeEnd)
                        }
                        break
                    }
                }
            }
        }

        return ThinkStreamChunk(
            visibleDelta = visibleOut.toString(),
            thoughtDelta = thoughtOut.toString(),
            isThinking = inThinkBlock
        )
    }

    fun flush(): ThinkStreamChunk {
        if (pending.isEmpty()) {
            return ThinkStreamChunk(visibleDelta = "", thoughtDelta = "", isThinking = false)
        }
        val rem = pending.toString()
        pending.clear()
        val visibleOut = StringBuilder()
        val thoughtOut = StringBuilder()
        if (inThinkBlock) {
            thoughtOut.append(rem)
        } else {
            appendVisible(visibleOut, rem)
        }
        inThinkBlock = false
        return ThinkStreamChunk(
            visibleDelta = visibleOut.toString(),
            thoughtDelta = thoughtOut.toString(),
            isThinking = false
        )
    }

    private fun appendVisible(target: StringBuilder, text: String) {
        if (text.isEmpty()) return
        if (trimNextVisibleLeading) {
            val trimmed = text.trimStart('\r', '\n', ' ')
            if (trimmed.isNotEmpty()) {
                trimNextVisibleLeading = false
                target.append(trimmed)
            }
        } else {
            target.append(text)
        }
    }

    private fun longestTagPrefixSuffix(text: String, tag: String): Int {
        val maxCheck = minOf(text.length, tag.length - 1)
        for (len in maxCheck downTo 1) {
            val suffix = text.substring(text.length - len)
            if (tag.startsWith(suffix, ignoreCase = true)) {
                return len
            }
        }
        return 0
    }

    companion object {
        private const val OPEN_TAG = "<think>"
        private const val CLOSE_TAG = "</think>"

        fun parseFinal(rawText: String): Pair<String, String> {
            val filter = ThinkTagStreamFilter()
            val first = filter.processChunk(rawText)
            val tail = filter.flush()
            val visible = (first.visibleDelta + tail.visibleDelta).trim()
            val thought = (first.thoughtDelta + tail.thoughtDelta).trim()
            return visible to thought
        }
    }
}

object PromptTemplateAdapter {
    fun formatConversation(
        format: PromptTemplateFormat,
        systemPrompt: String,
        messages: List<PromptMessage>
    ): String {
        val sb = StringBuilder()
        when (format) {
            PromptTemplateFormat.CHAT_ML -> {
                sb.append("<|im_start|>system\n").append(systemPrompt).append("<|im_end|>\n")
                messages.forEach { msg ->
                    sb.append("<|im_start|>").append(msg.role).append("\n")
                        .append(msg.content).append("<|im_end|>\n")
                }
                sb.append("<|im_start|>assistant\n")
            }
            PromptTemplateFormat.LLAMA3 -> {
                sb.append("<|begin_of_text|><|start_header_id|>system<|end_header_id|>\n\n")
                    .append(systemPrompt).append("<|eot_id|>")
                messages.forEach { msg ->
                    sb.append("<|start_header_id|>").append(msg.role).append("<|end_header_id|>\n\n")
                        .append(msg.content).append("<|eot_id|>")
                }
                sb.append("<|start_header_id|>assistant<|end_header_id|>\n\n")
            }
            PromptTemplateFormat.GEMMA -> {
                val merged = buildString {
                    append(systemPrompt)
                    if (messages.isNotEmpty() && messages.first().role == "user") {
                        append("\n\n").append(messages.first().content)
                    }
                }
                if (messages.isNotEmpty() && messages.first().role == "user") {
                    sb.append("<start_of_turn>user\n").append(merged).append("<end_of_turn>\n")
                    messages.drop(1).forEach { msg ->
                        val role = if (msg.role == "assistant") "model" else "user"
                        sb.append("<start_of_turn>").append(role).append("\n")
                            .append(msg.content).append("<end_of_turn>\n")
                    }
                } else {
                    sb.append("<start_of_turn>user\n").append(systemPrompt).append("<end_of_turn>\n")
                }
                sb.append("<start_of_turn>model\n")
            }
            PromptTemplateFormat.PHI3 -> {
                sb.append("<|system|>\n").append(systemPrompt).append("<|end|>\n")
                messages.forEach { msg ->
                    val tag = if (msg.role == "assistant") "<|assistant|>" else "<|user|>"
                    sb.append(tag).append("\n").append(msg.content).append("<|end|>\n")
                }
                sb.append("<|assistant|>\n")
            }
            PromptTemplateFormat.GENERIC -> {
                sb.append("### System:\n").append(systemPrompt).append("\n\n")
                messages.forEach { msg ->
                    val label = if (msg.role == "assistant") "Assistant" else "User"
                    sb.append("### ").append(label).append(":\n").append(msg.content).append("\n\n")
                }
                sb.append("### Assistant:\n")
            }
        }
        return sb.toString()
    }

    fun stopTokensFor(format: PromptTemplateFormat): Array<String> = when (format) {
        PromptTemplateFormat.CHAT_ML -> arrayOf("<|im_end|>", "<|endoftext|>")
        PromptTemplateFormat.LLAMA3 -> arrayOf("<|eot_id|>", "<|end_of_text|>")
        PromptTemplateFormat.GEMMA -> arrayOf("<end_of_turn>", "<eos>")
        PromptTemplateFormat.PHI3 -> arrayOf("<|end|>", "<|endoftext|>")
        PromptTemplateFormat.GENERIC -> arrayOf("### User:", "</s>")
    }
}
