package com.example.skills

object SkillMarkdownParser {

    fun parse(
        markdown: String,
        folderName: String,
        skillDirPath: String = "",
        enabled: Boolean = true,
        isBuiltIn: Boolean = false
    ): Result<SkillDefinition> {
        val normalized = markdown.replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) {
            return Result.failure(IllegalArgumentException("ملف SKILL.md فارغ في المجلد $folderName."))
        }

        val (frontmatterLines, body) = splitFrontmatter(normalized)
        if (frontmatterLines.isEmpty()) {
            return Result.failure(IllegalArgumentException("يجب أن يبدأ SKILL.md بترويسة YAML بين علامتي --- ($folderName)."))
        }

        val scalars = linkedMapOf<String, String>()
        val triggers = mutableListOf<String>()
        val params = mutableListOf<SkillParamSpec>()
        val customGbnfBuilder = StringBuilder()

        var currentListKey: String? = null
        var inGbnfBlock = false
        var gbnfIndent = 0

        for (rawLine in frontmatterLines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                if (inGbnfBlock && rawLine.isBlank()) customGbnfBuilder.append("\n")
                continue
            }

            val leadingSpaces = rawLine.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) rawLine.length else it }

            if (inGbnfBlock) {
                if (leadingSpaces >= gbnfIndent && gbnfIndent > 0) {
                    customGbnfBuilder.append(rawLine.drop(gbnfIndent.coerceAtMost(rawLine.length))).append("\n")
                    continue
                } else {
                    inGbnfBlock = false
                }
            }

            if (trimmed.startsWith("- ")) {
                val itemValue = trimmed.removePrefix("- ").trim()
                when (currentListKey) {
                    "triggers" -> {
                        val cleaned = unquote(itemValue)
                        if (cleaned.isNotEmpty()) triggers.add(cleaned)
                    }
                    "params" -> {
                        parseParamLine(itemValue)?.let { params.add(it) }
                    }
                }
                continue
            }

            if (leadingSpaces >= 2 && currentListKey == "params" && trimmed.contains(":")) {
                parseParamLine(trimmed)?.let { params.add(it) }
                continue
            }

            val colonIdx = trimmed.indexOf(':')
            if (colonIdx <= 0) continue

            val key = trimmed.substring(0, colonIdx).trim().lowercase()
            val value = trimmed.substring(colonIdx + 1).trim()
            currentListKey = key

            when (key) {
                "triggers" -> {
                    if (value.isNotEmpty()) {
                        parseInlineList(value).forEach { if (it.isNotEmpty()) triggers.add(it) }
                        currentListKey = null
                    }
                }
                "params" -> {
                    if (value.isNotEmpty() && value != "[]") {
                        parseInlineList(value).forEach { entry ->
                            parseParamLine(entry)?.let { params.add(it) }
                        }
                    }
                }
                "gbnf" -> {
                    if (value == "|" || value == ">") {
                        inGbnfBlock = true
                        gbnfIndent = leadingSpaces + 2
                    } else if (value.isNotEmpty()) {
                        customGbnfBuilder.append(unquote(value)).append("\n")
                    }
                }
                else -> {
                    scalars[key] = unquote(value)
                }
            }
        }

        val name = scalars["name"].orEmpty().trim()
        if (name.isEmpty()) {
            return Result.failure(IllegalArgumentException("حقل name مطلوب داخل SKILL.md ($folderName)."))
        }

        val tool = scalars["tool"].orEmpty().trim().lowercase()
        if (tool.isEmpty()) {
            return Result.failure(IllegalArgumentException("حقل tool مطلوب داخل SKILL.md ($folderName)."))
        }

        val displayName = scalars["display_name"]?.takeIf { it.isNotBlank() } ?: name
        val description = scalars["description"].orEmpty().trim()
            .ifBlank { "مهارة محلية ($displayName)" }

        val requiresSummary = scalars["requires_summary"]?.equals("true", ignoreCase = true) == true ||
            scalars["summarize"]?.equals("true", ignoreCase = true) == true ||
            tool in setOf("file_read_summarize", "read_summarize_file")

        val bodyGbnf = extractGbnfCodeBlock(body)
        val cleanedInstructions = removeGbnfCodeBlock(body).trim()
            .ifBlank { description }

        val finalGbnf = customGbnfBuilder.toString().trim().ifBlank { bodyGbnf?.trim() }

        val safeId = sanitizeId(folderName.ifBlank { name })

        return Result.success(
            SkillDefinition(
                id = safeId,
                folderName = folderName,
                name = name,
                displayName = displayName,
                description = description,
                triggers = triggers.distinct(),
                tool = tool,
                params = params,
                instructions = cleanedInstructions,
                requiresSummary = requiresSummary,
                customGbnf = finalGbnf?.takeIf { it.isNotBlank() },
                enabled = enabled,
                isBuiltIn = isBuiltIn,
                skillDirPath = skillDirPath
            )
        )
    }

    private fun splitFrontmatter(text: String): Pair<List<String>, String> {
        val lines = text.lines()
        if (lines.firstOrNull()?.trim() != "---") {
            return emptyList<String>() to text
        }
        var endIdx = -1
        for (i in 1 until lines.size) {
            if (lines[i].trim() == "---") {
                endIdx = i
                break
            }
        }
        if (endIdx < 0) return emptyList<String>() to text
        val front = lines.subList(1, endIdx)
        val body = lines.subList(endIdx + 1, lines.size).joinToString("\n")
        return front to body
    }

    private fun parseParamLine(raw: String): SkillParamSpec? {
        val line = raw.trim()
        val colonIdx = line.indexOf(':')
        if (colonIdx <= 0) {
            val clean = sanitizeParamName(line)
            return if (clean.isNotEmpty()) SkillParamSpec(name = clean) else null
        }
        val paramName = sanitizeParamName(line.substring(0, colonIdx))
        if (paramName.isEmpty()) return null
        val rest = line.substring(colonIdx + 1).trim()

        val optional = rest.contains("optional", ignoreCase = true) ||
            rest.contains("اختياري")
        val type = when {
            rest.startsWith("integer", ignoreCase = true) || rest.startsWith("int", ignoreCase = true) -> SkillParamType.INTEGER
            rest.startsWith("number", ignoreCase = true) || rest.startsWith("float", ignoreCase = true) -> SkillParamType.NUMBER
            rest.startsWith("boolean", ignoreCase = true) || rest.startsWith("bool", ignoreCase = true) -> SkillParamType.BOOLEAN
            else -> SkillParamType.STRING
        }

        val desc = rest
            .replace(Regex("^(string|integer|int|number|float|boolean|bool)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\((required|optional|مطلوب|اختياري)\\)", RegexOption.IGNORE_CASE), "")
            .trim()
            .trimStart('-', ':', '—')
            .trim()

        return SkillParamSpec(
            name = paramName,
            type = type,
            required = !optional,
            description = unquote(desc)
        )
    }

    private fun parseInlineList(value: String): List<String> {
        val trimmed = value.trim()
        val inner = if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            trimmed.substring(1, trimmed.length - 1)
        } else {
            trimmed
        }
        return inner.split(',', '،').map { unquote(it.trim()) }.filter { it.isNotEmpty() }
    }

    private fun extractGbnfCodeBlock(body: String): String? {
        val match = Regex("```gbnf\\s*\\n([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(body)
        return match?.groupValues?.getOrNull(1)
    }

    private fun removeGbnfCodeBlock(body: String): String {
        return body.replace(Regex("```gbnf\\s*\\n[\\s\\S]*?```", RegexOption.IGNORE_CASE), "")
    }

    private fun unquote(s: String): String {
        val trimmed = s.trim()
        if (trimmed.length >= 2 &&
            ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) ||
                (trimmed.startsWith("'") && trimmed.endsWith("'")))
        ) {
            return trimmed.substring(1, trimmed.length - 1)
        }
        return trimmed
    }

    private fun sanitizeParamName(raw: String): String {
        return unquote(raw).replace(Regex("[^a-zA-Z0-9_\\-]"), "").trim()
    }

    private fun sanitizeId(raw: String): String {
        return raw.trim().lowercase().replace(Regex("[^a-z0-9_\\-]"), "_").trim('_').ifBlank { "skill" }
    }
}
