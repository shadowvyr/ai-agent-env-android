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
    private val gatekeeper: PermissionGatekeeper,
    val fileTool: WorkspaceFileTool,
    val pythonTool: PythonExecutionTool,
    val shellTool: RestrictedShellTool
) {
    suspend fun executeTool(
        toolKind: ToolKind,
        args: JsonObject,
        taskRunId: String?,
        bypassGatekeeperForDirectUserAction: Boolean = false
    ): ToolExecutionResult {
        val startMs = System.currentTimeMillis()
        val (summary, payload) = describeAction(toolKind, args)

        val decision = if (bypassGatekeeperForDirectUserAction) {
            PermissionDecision.ALLOW_ONCE
        } else {
            gatekeeper.requestApprovalIfNeeded(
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
                    output = if (items.isEmpty()) "(مساحة العمل فارغة)"
                    else items.joinToString("\n") {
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
                    val content = args.str("content") ?: throw IllegalArgumentException("المعامل 'content' مطلوب.")
                    val append = args["append"]?.jsonPrimitive?.booleanOrNull ?: false
                    output = fileTool.writeFile(path, content, append)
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
            ToolKind.FILE_WRITE -> "كتابة/تعديل الملف: ${args.str("path").orEmpty()}" to (args.str("content")?.take(500) ?: args.toString())
            ToolKind.FILE_DELETE -> "حذف نهائي للمسار: ${args.str("path").orEmpty()}" to args.toString()
            ToolKind.SHELL_EXEC -> "تنفيذ أمر طرفية: ${args.str("command").orEmpty()}" to (args.str("command").orEmpty())
            ToolKind.PYTHON_EXEC -> "تشغيل سكربت Python محلياً" to (args.str("code").orEmpty())
            ToolKind.MEMORY_SAVE -> "حفظ في الذاكرة الدائمة: ${args.str("title").orEmpty()}" to args.toString()
            ToolKind.MEMORY_SEARCH -> "بحث في الذاكرة: ${args.str("query").orEmpty()}" to args.toString()
        }
    }

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.content
}
