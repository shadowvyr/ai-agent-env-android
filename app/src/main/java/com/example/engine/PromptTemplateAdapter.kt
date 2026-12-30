package com.example.engine

import com.example.core.model.PromptTemplateFormat

data class PromptMessage(
    val role: String, // "system", "user", "assistant"
    val content: String
)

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
