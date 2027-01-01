package com.example.agent

sealed interface PythonAgentAction {
    data class ExecutePython(
        val code: String,
        val explanation: String,
        val planSteps: List<String> = emptyList()
    ) : PythonAgentAction

    data class DirectAnswer(val text: String) : PythonAgentAction
}

data class PythonSafetyAssessment(
    val requiresDeleteApproval: Boolean = false,
    val deletionReason: String? = null,
    val blockedReason: String? = null
)

object PythonCodeSafetyInspector {
    private val deletePatterns = listOf(
        Regex("""\bos\s*\.\s*(remove|unlink|rmdir|removedirs)\s*\("""),
        Regex("""\bshutil\s*\.\s*rmtree\s*\("""),
        Regex("""\.\s*(unlink|rmdir)\s*\("""),
        Regex("""\b(delete_file|delete_path)\s*\(""")
    )

    private val externalPathPatterns = listOf(
        Regex("""['"]\.\./"""),
        Regex("""['"]/etc/"""),
        Regex("""['"]/system/"""),
        Regex("""['"]/data/"""),
        Regex("""['"]/sdcard/"""),
        Regex("""['"]/storage/""")
    )

    private val subprocessPatterns = listOf(
        Regex("""\bsubprocess\s*\."""),
        Regex("""\bfrom\s+subprocess\s+import\b"""),
        Regex("""\bimport\s+subprocess\b"""),
        Regex("""\bos\s*\.\s*(system|popen|exec[lv]p?e?)\s*\(""")
    )

    fun inspect(code: String): PythonSafetyAssessment {
        val codeWithoutComments = stripCommentLines(code)

        if (subprocessPatterns.any { it.containsMatchIn(codeWithoutComments) }) {
            return PythonSafetyAssessment(
                blockedReason = "استخدام subprocess أو os.system غير مدعوم في بيئة Android المعزولة. استخدم دوال Python القياسية أو الدوال المساعدة (list_files, read_file, write_file, search_files, run_unit_tests)."
            )
        }

        if (externalPathPatterns.any { it.containsMatchIn(codeWithoutComments) }) {
            return PythonSafetyAssessment(
                blockedReason = "تم حظر الوصول إلى مسار خارج مساحة العمل المعزولة (WORKSPACE_DIR). استخدم مسارات نسبية أو safe_path(...)."
            )
        }

        val matchedDelete = deletePatterns.firstOrNull { it.containsMatchIn(codeWithoutComments) }
        if (matchedDelete != null) {
            return PythonSafetyAssessment(
                requiresDeleteApproval = true,
                deletionReason = "يحتوي كود Python على عملية حذف ملف أو مجلد (${matchedDelete.find(codeWithoutComments)?.value?.trim().orEmpty()})."
            )
        }

        return PythonSafetyAssessment()
    }

    fun detectsFileWrite(code: String): Boolean {
        val stripped = stripCommentLines(code)
        return Regex("""\bwrite_file\s*\(|\bopen\s*\([^)]*['"][wa+x]['"]|Path\([^)]*\)\s*\.\s*write_(text|bytes)\s*\(|\bos\s*\.\s*makedirs\s*\(""").containsMatchIn(stripped)
    }

    fun detectsVerificationCall(code: String): Boolean {
        val stripped = stripCommentLines(code)
        return Regex("""\brun_unit_tests\s*\(|\bunittest\b|\bread_file\s*\(|\blist_files\s*\(|\bassert\b|\bsearch_files\s*\(""").containsMatchIn(stripped)
    }

    fun detectsNetworkSend(code: String): Boolean {
        val stripped = stripCommentLines(code)
        return Regex(
            """\b(urllib|requests|httpx|aiohttp|http\.client|socket|ftplib|smtplib|ssl|urlopen|post\s*\(|put\s*\(|send\s*\()""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(stripped)
    }

    private fun stripCommentLines(code: String): String {
        return code.lineSequence()
            .filterNot { it.trimStart().startsWith("#") }
            .joinToString("\n")
    }
}

object PythonCodeBlockParser {
    private val pythonFenceRegex = Regex("```(?:python3?|py)\\s*\\r?\\n([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
    private val planLineRegex = Regex("^#\\s*(?:plan|خطة)\\s*:\\s*(.+)$", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val nonExecutableDirectiveRegex = Regex("^\\s*#\\s*(?:no-run|example|demo|مثال|عرض فقط)\\b", RegexOption.IGNORE_CASE)

    fun parse(rawOutput: String): PythonAgentAction {
        val trimmed = rawOutput.trim()
        if (trimmed.isEmpty()) {
            return PythonAgentAction.DirectAnswer("")
        }

        val match = pythonFenceRegex.find(trimmed)
        if (match != null) {
            val code = match.groupValues[1].trim()
            val firstLine = code.lineSequence().firstOrNull().orEmpty()
            val isIllustrativeOnly = nonExecutableDirectiveRegex.containsMatchIn(firstLine)
            if (code.isNotBlank() && !isIllustrativeOnly) {
                val proseBefore = trimmed.substring(0, match.range.first).trim()
                val proseAfter = trimmed.substring(match.range.last + 1).trim()
                val explanation = listOf(proseBefore, proseAfter)
                    .filter { it.isNotBlank() }
                    .joinToString("\n")
                    .take(500)
                val planSteps = extractPlanSteps(code, proseBefore)
                return PythonAgentAction.ExecutePython(
                    code = code,
                    explanation = explanation,
                    planSteps = planSteps
                )
            }
        }

        return PythonAgentAction.DirectAnswer(trimmed)
    }

    private fun extractPlanSteps(code: String, proseBefore: String): List<String> {
        val planComment = planLineRegex.find(code)?.groupValues?.getOrNull(1)
        if (!planComment.isNullOrBlank()) {
            return planComment
                .split(Regex("[|؛;→]|->"))
                .map { it.trim().trimStart('-', '*', '•', ' ').trim() }
                .filter { it.length >= 2 }
                .take(8)
        }
        val numberedLines = proseBefore.lineSequence()
            .map { it.trim() }
            .filter { Regex("^\\d+[.)\\-]\\s+.+").matches(it) }
            .map { it.replace(Regex("^\\d+[.)\\-]\\s+"), "").trim() }
            .filter { it.length >= 2 }
            .take(8)
            .toList()
        return numberedLines
    }
}
