package com.example.tools

import com.example.core.database.AgentRepository
import com.example.core.model.MemoryCategory
import com.example.core.model.PermissionDecision
import com.example.core.model.ToolExecutionResult
import com.example.core.model.ToolKind
import com.example.security.PermissionGatekeeper
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

class ToolManager(
    private val repository: AgentRepository,
    val gatekeeper: PermissionGatekeeper,
    val fileTool: WorkspaceFileTool,
    val pythonTool: PythonExecutionTool,
    val shellTool: RestrictedShellTool,
    val webTools: WebTools? = null,
    val webViewExtractor: WebViewJsExtractor? = null
) {
    suspend fun executeTool(
        toolKind: ToolKind,
        args: JsonObject,
        taskRunId: String?,
        bypassGatekeeperForDirectUserAction: Boolean = false,
        forcedApprovalReason: String? = null
    ): ToolExecutionResult {
        val startMs = System.currentTimeMillis()
        val (summary, payload) = describeAction(toolKind, args)

        val isReadOnlyProjectOp = toolKind == ToolKind.PROJECT_MANAGE &&
            (args.str("action")?.lowercase() in setOf("list", "status", "current", null))

        val decision = when {
            !forcedApprovalReason.isNullOrBlank() -> {
                gatekeeper.requestForcedApproval(
                    toolKind = toolKind,
                    actionTitle = toolKind.arabicName,
                    actionSummary = summary,
                    rawPayload = payload,
                    reason = forcedApprovalReason
                )
            }
            bypassGatekeeperForDirectUserAction || isReadOnlyProjectOp -> PermissionDecision.ALLOW_ONCE
            else -> gatekeeper.requestApprovalIfNeeded(
                toolKind = toolKind,
                actionTitle = toolKind.arabicName,
                actionSummary = summary,
                rawPayload = payload
            )
        }

        if (decision == PermissionDecision.DENY) {
            val duration = System.currentTimeMillis() - startMs
            repository.recordToolAudit(
                taskRunId = taskRunId,
                toolKind = toolKind,
                riskLevel = gatekeeper.classifyRisk(toolKind),
                actionSummary = summary,
                inputPayload = payload,
                outputSummary = "مرفوض بواسطة المستخدم أو سياسة الأمان.",
                success = false,
                permissionDecision = decision.arabicLabel,
                durationMs = duration
            )
            return ToolExecutionResult(
                toolKind = toolKind,
                success = false,
                output = "",
                errorMessage = "تم رفض تنفيذ (${toolKind.arabicName}) بواسطة نظام الصلاحيات.",
                durationMs = duration,
                permissionDecision = decision.arabicLabel
            )
        }

        var success = true
        var output = ""
        var errorMsg: String? = null

        try {
            when (toolKind) {
                ToolKind.FILE_LIST -> {
                    val dir = args.str("path").orEmpty()
                    val items = fileTool.listFiles(dir)
                    val projectPrefix = if (fileTool.activeProjectName.isBlank()) "/agent_workspace"
                    else "/agent_workspace/${fileTool.activeProjectName}"
                    output = if (items.isEmpty()) "($projectPrefix فارغ)"
                    else "المسار النشط: $projectPrefix\n" + items.joinToString("\n") {
                        if (it.isDirectory) "[DIR] ${it.relativePath}/"
                        else "[FILE] ${it.relativePath} (${it.sizeBytes} B)"
                    }
                }
                ToolKind.FILE_READ -> {
                    val path = args.str("path") ?: throw IllegalArgumentException("المعامل 'path' مطلوب.")
                    output = fileTool.readFile(path)
                }
                ToolKind.FILE_WRITE -> {
                    val path = args.str("path") ?: throw IllegalArgumentException("المعامل 'path' مطلوب.")
                    val isDir = args["is_dir"]?.jsonPrimitive?.booleanOrNull ?: false
                    if (isDir) {
                        output = fileTool.createDirectory(path)
                    } else {
                        val content = args.str("content") ?: throw IllegalArgumentException("المعامل 'content' مطلوب.")
                        val append = args["append"]?.jsonPrimitive?.booleanOrNull ?: false
                        output = fileTool.writeFile(path, content, append)
                    }
                }
                ToolKind.FILE_DELETE -> {
                    val path = args.str("path") ?: throw IllegalArgumentException("المعامل 'path' مطلوب.")
                    output = fileTool.deletePath(path)
                }
                ToolKind.SHELL_EXEC -> {
                    val cmd = args.str("command") ?: throw IllegalArgumentException("المعامل 'command' مطلوب.")
                    val (ok, res) = shellTool.execute(cmd)
                    success = ok
                    if (ok) output = res else errorMsg = res
                }
                ToolKind.PYTHON_EXEC -> {
                    val code = args.str("code") ?: throw IllegalArgumentException("المعامل 'code' مطلوب.")
                    val pyRes = pythonTool.runCode(code)
                    success = pyRes.success
                    val combined = buildString {
                        if (pyRes.stdout.isNotBlank()) append(pyRes.stdout.trimEnd())
                        if (pyRes.result.isNotBlank() && pyRes.stdout.isBlank()) {
                            append(pyRes.result)
                        }
                        if (pyRes.stderr.isNotBlank()) {
                            if (isNotEmpty()) append("\n")
                            append("[stderr]\n").append(pyRes.stderr.trimEnd())
                        }
                        if (isEmpty()) append("(تم التنفيذ دون مخرجات نصية)")
                    }
                    if (pyRes.success) output = combined else errorMsg = combined
                }
                ToolKind.MEMORY_SAVE -> {
                    val title = args.str("title") ?: "معلومة مهمة"
                    val content = args.str("content") ?: throw IllegalArgumentException("المعامل 'content' مطلوب.")
                    val tags = args.str("tags").orEmpty()
                    val catName = args.str("category")?.uppercase()
                    val category = MemoryCategory.entries.firstOrNull { it.name == catName } ?: MemoryCategory.FACT
                    val id = repository.saveMemory(title, content, category, tags, sourceTask = "الوكيل")
                    output = "تم حفظ الذاكرة #$id بنجاح ($title)."
                }
                ToolKind.MEMORY_SEARCH -> {
                    val query = args.str("query").orEmpty()
                    val hits = repository.searchRelevantMemories(query)
                    output = if (hits.isEmpty()) "لا توجد ذكريات مطابقة."
                    else hits.joinToString("\n") { "- [${it.category.arabicLabel}] ${it.title}: ${it.content}" }
                }
                ToolKind.PROJECT_SEARCH -> {
                    val query = args.str("query") ?: throw IllegalArgumentException("المعامل 'query' مطلوب.")
                    val dir = args.str("path").orEmpty()
                    val hits = fileTool.searchInFiles(query, dir)
                    output = if (hits.isEmpty()) {
                        "لا توجد نتائج مطابقة للبحث عن '$query' في المشروع النشط."
                    } else {
                        hits.joinToString("\n") { "${it.relativePath}:${it.lineNumber}: ${it.lineText}" }
                    }
                }
                ToolKind.TEST_RUN -> {
                    val pattern = args.str("pattern").orEmpty().ifBlank { "test*.py" }
                    val targetPath = args.str("path").orEmpty()
                    val testRes = pythonTool.runTests(pattern = pattern, targetPath = targetPath)
                    if (testRes.testsRun == 0) {
                        success = false
                        errorMsg = buildString {
                            append("لم يتم العثور على اختبارات مطابقة ($pattern).")
                            if (testRes.output.isNotBlank()) {
                                append("\n").append(testRes.output)
                            }
                        }
                    } else {
                        success = testRes.success
                        val summaryLine = "نتائج الاختبارات (Python ${testRes.pythonVersion}): " +
                            "الإجمالي=${testRes.testsRun} | فشل=${testRes.failures} | أخطاء=${testRes.errors} | متخطّى=${testRes.skipped}"
                        val body = if (testRes.output.isNotBlank()) "$summaryLine\n\n${testRes.output}" else summaryLine
                        if (success) output = body else errorMsg = body
                    }
                }
                ToolKind.PROJECT_MANAGE -> {
                    val action = args.str("action")?.lowercase()?.ifBlank { "list" } ?: "list"
                    val name = args.str("name").orEmpty()
                    output = when (action) {
                        "list", "status", "current" -> {
                            val projects = fileTool.listProjects()
                            val active = fileTool.activeProjectName.ifBlank { "(الجذر العام)" }
                            if (projects.isEmpty()) "المشروع النشط: $active\nلا توجد مشاريع فرعية منشأة بعد."
                            else "المشروع النشط: $active\nالمشاريع المتاحة:\n" +
                                projects.joinToString("\n") { "- ${it.name} (${it.fileCount} ملفات)" }
                        }
                        "create" -> {
                            if (name.isBlank()) throw IllegalArgumentException("المعامل 'name' مطلوب لإنشاء مشروع.")
                            fileTool.createProject(name)
                        }
                        "switch", "select" -> fileTool.selectProject(name)
                        "delete" -> {
                            if (name.isBlank()) throw IllegalArgumentException("المعامل 'name' مطلوب لحذف المشروع.")
                            fileTool.deleteProject(name)
                        }
                        else -> throw IllegalArgumentException("الإجراء '$action' غير مدعوم. المتاح: list, create, switch, delete.")
                    }
                }
                ToolKind.WEB_SEARCH -> {
                    val wt = webTools ?: throw IllegalStateException("أدوات الويب غير مهيأة.")
                    val query = args.str("query") ?: throw IllegalArgumentException("المعامل 'query' مطلوب.")
                    val maxResults = args.str("max_results")?.toIntOrNull() ?: WebTools.DEFAULT_MAX_SEARCH_RESULTS
                    output = wt.webSearch(query, maxResults)
                }
                ToolKind.WEB_FETCH -> {
                    val wt = webTools ?: throw IllegalStateException("أدوات الويب غير مهيأة.")
                    val url = args.str("url") ?: throw IllegalArgumentException("المعامل 'url' مطلوب.")
                    output = wt.fetchUrl(url)
                }
                ToolKind.FILE_DOWNLOAD -> {
                    val wt = webTools ?: throw IllegalStateException("أدوات الويب غير مهيأة.")
                    val url = args.str("url") ?: throw IllegalArgumentException("المعامل 'url' مطلوب.")
                    val path = args.str("path") ?: throw IllegalArgumentException("المعامل 'path' مطلوب.")
                    output = wt.downloadFile(url, path)
                }
                ToolKind.WEBVIEW_FETCH -> {
                    val extractor = webViewExtractor ?: throw IllegalStateException("متصفح WebView غير مهيأ.")
                    val url = args.str("url") ?: throw IllegalArgumentException("المعامل 'url' مطلوب.")
                    output = extractor.fetchRenderedText(url)
                }
            }
        } catch (e: Exception) {
            success = false
            errorMsg = e.message ?: "خطأ أثناء تشغيل الأداة."
        }

        val duration = System.currentTimeMillis() - startMs
        repository.recordToolAudit(
            taskRunId = taskRunId,
            toolKind = toolKind,
            riskLevel = gatekeeper.classifyRisk(toolKind),
            actionSummary = summary,
            inputPayload = payload,
            outputSummary = if (success) output else (errorMsg ?: "فشل"),
            success = success,
            permissionDecision = decision.arabicLabel,
            durationMs = duration
        )

        return ToolExecutionResult(
            toolKind = toolKind,
            success = success,
            output = output,
            errorMessage = errorMsg,
            durationMs = duration,
            permissionDecision = decision.arabicLabel
        )
    }

    private fun describeAction(kind: ToolKind, args: JsonObject): Pair<String, String> {
        return when (kind) {
            ToolKind.FILE_LIST -> "استعراض ملفات (${args.str("path").orEmpty().ifEmpty { "/" }})" to args.toString()
            ToolKind.FILE_READ -> "قراءة الملف: ${args.str("path").orEmpty()}" to args.toString()
            ToolKind.FILE_WRITE -> "كتابة/تعديل المسار: ${args.str("path").orEmpty()}" to (args.str("content")?.take(500) ?: args.toString())
            ToolKind.FILE_DELETE -> "حذف نهائي للمسار: ${args.str("path").orEmpty()}" to args.toString()
            ToolKind.SHELL_EXEC -> "تنفيذ أمر طرفية: ${args.str("command").orEmpty()}" to (args.str("command").orEmpty())
            ToolKind.PYTHON_EXEC -> "تشغيل سكربت Python محلياً" to (args.str("code").orEmpty())
            ToolKind.MEMORY_SAVE -> "حفظ في الذاكرة الدائمة: ${args.str("title").orEmpty()}" to args.toString()
            ToolKind.MEMORY_SEARCH -> "بحث في الذاكرة: ${args.str("query").orEmpty()}" to args.toString()
            ToolKind.PROJECT_SEARCH -> "بحث داخل ملفات المشروع عن: ${args.str("query").orEmpty()}" to args.toString()
            ToolKind.TEST_RUN -> "تشغيل اختبارات Python (unittest): ${args.str("path").orEmpty().ifBlank { args.str("pattern").orEmpty().ifBlank { "test*.py" } }}" to args.toString()
            ToolKind.PROJECT_MANAGE -> "إدارة المشاريع (${args.str("action").orEmpty()}): ${args.str("name").orEmpty()}" to args.toString()
            ToolKind.WEB_SEARCH -> "بحث في الويب عن: ${args.str("query").orEmpty()}" to args.toString()
            ToolKind.WEB_FETCH -> "جلب نص الصفحة: ${args.str("url").orEmpty()}" to args.toString()
            ToolKind.FILE_DOWNLOAD -> "تنزيل ملف إلى '${args.str("path").orEmpty()}' من: ${args.str("url").orEmpty()}" to args.toString()
            ToolKind.WEBVIEW_FETCH -> "فتح صفحة بـ JavaScript: ${args.str("url").orEmpty()}" to args.toString()
        }
    }

    suspend fun requestPythonDeleteApproval(
        summary: String,
        code: String,
        taskRunId: String?,
        forcedApprovalReason: String? = null
    ): PermissionDecision {
        val decision = if (!forcedApprovalReason.isNullOrBlank()) {
            gatekeeper.requestForcedApproval(
                toolKind = ToolKind.FILE_DELETE,
                actionTitle = "حذف ملف داخل Python",
                actionSummary = summary,
                rawPayload = code.take(1200),
                reason = forcedApprovalReason
            )
        } else {
            gatekeeper.requestApprovalIfNeeded(
                toolKind = ToolKind.FILE_DELETE,
                actionTitle = "حذف ملف داخل Python",
                actionSummary = summary,
                rawPayload = code.take(1200)
            )
        }
        if (decision == PermissionDecision.DENY) {
            repository.recordToolAudit(
                taskRunId = taskRunId,
                toolKind = ToolKind.FILE_DELETE,
                riskLevel = gatekeeper.classifyRisk(ToolKind.FILE_DELETE),
                actionSummary = summary,
                inputPayload = code.take(1200),
                outputSummary = "تم رفض تنفيذ كود Python يتضمن حذف ملفات.",
                success = false,
                permissionDecision = decision.arabicLabel,
                durationMs = 0L
            )
        }
        return decision
    }

    private fun JsonObject.str(key: String): String? = runCatching { this[key]?.jsonPrimitive?.content }.getOrNull()
}
