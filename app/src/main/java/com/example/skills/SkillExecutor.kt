package com.example.skills

import com.example.agent.PythonCodeSafetyInspector
import com.example.core.database.AgentRepository
import com.example.core.model.PermissionDecision
import com.example.core.model.ToolKind
import com.example.core.model.ToolRiskLevel
import com.example.tools.ToolManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class SkillToolExecutionOutcome(
    val success: Boolean,
    val output: String,
    val errorMessage: String? = null,
    val durationMs: Long = 0L,
    val producedFiles: List<String> = emptyList(),
    val targetPath: String? = null,
    val didReadExternalWeb: Boolean = false
)

class SkillExecutor(
    private val repository: AgentRepository,
    private val toolManager: ToolManager
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseAndValidateParams(skill: SkillDefinition, rawJson: String): Result<JsonObject> {
        val candidate = extractFirstJsonObject(rawJson) ?: rawJson.trim()
        val parsed = runCatching { json.parseToJsonElement(candidate).jsonObject }
            .getOrElse { err ->
                return Result.failure(IllegalArgumentException("تعذر تحليل معاملات JSON للمهارة (${skill.displayName}): ${err.message}"))
            }

        for (param in skill.params) {
            if (param.required) {
                val value = parsed[param.name]
                val strVal = runCatching { value?.jsonPrimitive?.content }.getOrNull()
                if (value == null || strVal.isNullOrBlank()) {
                    return Result.failure(
                        IllegalArgumentException("المعامل المطلوب '${param.name}' غير موجود أو فارغ في مخرجات النموذج.")
                    )
                }
            }
        }
        return Result.success(parsed)
    }

    suspend fun execute(
        skill: SkillDefinition,
        args: JsonObject,
        taskRunId: String? = null,
        postWebReadTainted: Boolean = false
    ): SkillToolExecutionOutcome {
        val startMs = System.currentTimeMillis()
        val normalizedTool = skill.tool.trim().lowercase()
        return try {
            withTimeout(SKILL_TIMEOUT_MS) {
                executeInternal(skill, args, taskRunId, startMs, postWebReadTainted)
            }
        } catch (timeout: TimeoutCancellationException) {
            stopActiveTool(normalizedTool)
            val dur = System.currentTimeMillis() - startMs
            val msg = "تجاوز تنفيذ مهارة (${skill.displayName}) المهلة القصوى (${SKILL_TIMEOUT_MS / 1000} ثانية) وتم إيقافه."
            recordAudit(taskRunId, skill, args, msg, false, dur)
            SkillToolExecutionOutcome(
                success = false,
                output = "",
                errorMessage = msg,
                durationMs = dur,
                didReadExternalWeb = isWebReadTool(normalizedTool)
            )
        } catch (ce: CancellationException) {
            stopActiveTool(normalizedTool)
            throw ce
        } catch (e: Exception) {
            val dur = System.currentTimeMillis() - startMs
            val msg = e.message ?: "خطأ غير متوقع أثناء تنفيذ المهارة."
            recordAudit(taskRunId, skill, args, msg, false, dur)
            SkillToolExecutionOutcome(
                success = false,
                output = "",
                errorMessage = msg,
                durationMs = dur,
                didReadExternalWeb = isWebReadTool(normalizedTool)
            )
        }
    }

    private fun stopActiveTool(normalizedTool: String) {
        when (normalizedTool) {
            "shell_exec" -> toolManager.shellTool.stopActiveCommand()
            "web_search", "fetch_url", "download_file", "web_fetch", "file_download" -> {
                toolManager.webTools?.stopActiveRequest()
            }
            "webview_fetch", "webview" -> {
                toolManager.webViewExtractor?.stopActiveLoad()
            }
        }
    }

    private suspend fun executeInternal(
        skill: SkillDefinition,
        args: JsonObject,
        taskRunId: String?,
        startMs: Long,
        postWebReadTainted: Boolean
    ): SkillToolExecutionOutcome {
        val normalizedTool = skill.tool.trim().lowercase()
        val fileTool = toolManager.fileTool

        return when (normalizedTool) {
            "file_write", "write_file", "create_file" -> {
                val path = args.str("path")?.trim().orEmpty()
                val content = args.str("content") ?: ""
                require(path.isNotBlank()) { "المعامل 'path' مطلوب لكتابة الملف." }
                val message = fileTool.writeFile(path, content, append = false)
                val dur = System.currentTimeMillis() - startMs
                recordAudit(taskRunId, skill, args, message, true, dur)
                SkillToolExecutionOutcome(
                    success = true,
                    output = message,
                    durationMs = dur,
                    producedFiles = listOf(path),
                    targetPath = path
                )
            }

            "file_edit", "edit_file", "modify_file", "update_file" -> {
                val path = args.str("path")?.trim().orEmpty()
                val newText = args.str("new_text") ?: args.str("content") ?: args.str("new_content")
                    ?: throw IllegalArgumentException("المعامل 'new_text' مطلوب لتعديل الملف.")
                val oldText = args.str("old_text").orEmpty()
                val appendMode = args.bool("append") ?: false
                require(path.isNotBlank()) { "المعامل 'path' مطلوب لتعديل الملف." }
                val message = fileTool.editFile(
                    relativePath = path,
                    newText = newText,
                    oldText = oldText,
                    append = appendMode
                )
                val dur = System.currentTimeMillis() - startMs
                recordAudit(taskRunId, skill, args, message, true, dur)
                SkillToolExecutionOutcome(
                    success = true,
                    output = message,
                    durationMs = dur,
                    producedFiles = listOf(path),
                    targetPath = path
                )
            }

            "file_delete", "delete_file" -> {
                val forcedReason = if (postWebReadTainted) POST_WEB_DELETE_REASON else null
                val res = toolManager.executeTool(
                    toolKind = ToolKind.FILE_DELETE,
                    args = args,
                    taskRunId = taskRunId,
                    bypassGatekeeperForDirectUserAction = false,
                    forcedApprovalReason = forcedReason
                )
                SkillToolExecutionOutcome(res.success, res.output, res.errorMessage, res.durationMs)
            }

            "file_read", "read_file", "file_read_summarize", "read_summarize_file" -> {
                val path = args.str("path")?.trim().orEmpty()
                require(path.isNotBlank()) { "المعامل 'path' مطلوب لقراءة الملف." }
                val text = fileTool.readFile(path, maxChars = 24_000)
                val dur = System.currentTimeMillis() - startMs
                recordAudit(taskRunId, skill, args, "تمت قراءة $path (${text.length} حرف)", true, dur)
                SkillToolExecutionOutcome(
                    success = true,
                    output = text,
                    durationMs = dur,
                    targetPath = path
                )
            }

            "python_exec", "run_python" -> {
                val code = args.str("code").orEmpty()
                require(code.isNotBlank()) { "المعامل 'code' مطلوب لتشغيل Python." }
                val safety = PythonCodeSafetyInspector.inspect(code)
                if (safety.blockedReason != null) {
                    val dur = System.currentTimeMillis() - startMs
                    recordAudit(taskRunId, skill, args, safety.blockedReason, false, dur)
                    return SkillToolExecutionOutcome(
                        success = false,
                        output = "",
                        errorMessage = safety.blockedReason,
                        durationMs = dur
                    )
                }
                val hasNetworkSend = PythonCodeSafetyInspector.detectsNetworkSend(code)
                if (postWebReadTainted && (safety.requiresDeleteApproval || hasNetworkSend)) {
                    val reason = if (safety.requiresDeleteApproval) POST_WEB_DELETE_REASON else POST_WEB_SEND_REASON
                    val decision = toolManager.gatekeeper.requestForcedApproval(
                        toolKind = if (safety.requiresDeleteApproval) ToolKind.FILE_DELETE else ToolKind.PYTHON_EXEC,
                        actionTitle = if (safety.requiresDeleteApproval) "حذف ملف داخل Python" else "اتصال شبكي داخل Python",
                        actionSummary = safety.deletionReason ?: "يحتوي كود Python على إرسال/اتصال شبكي بعد قراءة موقع خارجي.",
                        rawPayload = code.take(1200),
                        reason = reason
                    )
                    if (decision == PermissionDecision.DENY) {
                        val dur = System.currentTimeMillis() - startMs
                        val deniedMsg = "تم رفض تنفيذ كود Python: $reason"
                        recordAudit(taskRunId, skill, args, deniedMsg, false, dur)
                        return SkillToolExecutionOutcome(false, "", deniedMsg, dur)
                    }
                }
                val pyRes = toolManager.pythonTool.runCode(code, timeoutMs = SKILL_TIMEOUT_MS)
                val dur = System.currentTimeMillis() - startMs
                val combined = buildString {
                    if (pyRes.stdout.isNotBlank()) append(pyRes.stdout.trimEnd())
                    if (pyRes.result.isNotBlank() && pyRes.stdout.isBlank()) append(pyRes.result)
                    if (pyRes.stderr.isNotBlank()) {
                        if (isNotEmpty()) append("\n")
                        append("[stderr]\n").append(pyRes.stderr.trimEnd())
                    }
                    if (isEmpty()) append("(تم التنفيذ بنجاح بدون مخرجات نصية)")
                }
                recordAudit(taskRunId, skill, args, combined, pyRes.success, dur)
                SkillToolExecutionOutcome(
                    success = pyRes.success,
                    output = if (pyRes.success) combined else "",
                    errorMessage = if (pyRes.success) null else combined,
                    durationMs = dur
                )
            }

            "file_list", "list_files" -> {
                val res = toolManager.executeTool(
                    toolKind = ToolKind.FILE_LIST,
                    args = args,
                    taskRunId = taskRunId,
                    bypassGatekeeperForDirectUserAction = true
                )
                SkillToolExecutionOutcome(res.success, res.output, res.errorMessage, res.durationMs)
            }

            "project_search", "search_files" -> {
                val res = toolManager.executeTool(
                    toolKind = ToolKind.PROJECT_SEARCH,
                    args = args,
                    taskRunId = taskRunId,
                    bypassGatekeeperForDirectUserAction = true
                )
                SkillToolExecutionOutcome(res.success, res.output, res.errorMessage, res.durationMs)
            }

            "test_run", "run_tests" -> {
                val res = toolManager.executeTool(
                    toolKind = ToolKind.TEST_RUN,
                    args = args,
                    taskRunId = taskRunId,
                    bypassGatekeeperForDirectUserAction = true
                )
                SkillToolExecutionOutcome(res.success, res.output, res.errorMessage, res.durationMs)
            }

            "shell_exec" -> {
                val cmd = args.str("command").orEmpty()
                val forcedReason = when {
                    postWebReadTainted && toolManager.shellTool.isDeletionCommand(cmd) -> POST_WEB_DELETE_REASON
                    postWebReadTainted && toolManager.shellTool.isNetworkSendCommand(cmd) -> POST_WEB_SEND_REASON
                    else -> null
                }
                val res = toolManager.executeTool(
                    toolKind = ToolKind.SHELL_EXEC,
                    args = args,
                    taskRunId = taskRunId,
                    bypassGatekeeperForDirectUserAction = forcedReason == null,
                    forcedApprovalReason = forcedReason
                )
                SkillToolExecutionOutcome(res.success, res.output, res.errorMessage, res.durationMs)
            }

            "web_search" -> {
                val res = toolManager.executeTool(
                    toolKind = ToolKind.WEB_SEARCH,
                    args = args,
                    taskRunId = taskRunId,
                    bypassGatekeeperForDirectUserAction = true
                )
                SkillToolExecutionOutcome(
                    success = res.success,
                    output = res.output,
                    errorMessage = res.errorMessage,
                    durationMs = res.durationMs,
                    didReadExternalWeb = true
                )
            }

            "fetch_url", "web_fetch" -> {
                val res = toolManager.executeTool(
                    toolKind = ToolKind.WEB_FETCH,
                    args = args,
                    taskRunId = taskRunId,
                    bypassGatekeeperForDirectUserAction = true
                )
                SkillToolExecutionOutcome(
                    success = res.success,
                    output = res.output,
                    errorMessage = res.errorMessage,
                    durationMs = res.durationMs,
                    targetPath = args.str("url"),
                    didReadExternalWeb = true
                )
            }

            "download_file", "file_download" -> {
                val res = toolManager.executeTool(
                    toolKind = ToolKind.FILE_DOWNLOAD,
                    args = args,
                    taskRunId = taskRunId,
                    bypassGatekeeperForDirectUserAction = true
                )
                val savedPath = args.str("path")?.trim()?.takeIf { it.isNotBlank() }
                SkillToolExecutionOutcome(
                    success = res.success,
                    output = res.output,
                    errorMessage = res.errorMessage,
                    durationMs = res.durationMs,
                    producedFiles = if (res.success && savedPath != null) listOf(savedPath) else emptyList(),
                    targetPath = savedPath,
                    didReadExternalWeb = true
                )
            }

            "webview_fetch", "webview" -> {
                val res = toolManager.executeTool(
                    toolKind = ToolKind.WEBVIEW_FETCH,
                    args = args,
                    taskRunId = taskRunId,
                    bypassGatekeeperForDirectUserAction = true
                )
                SkillToolExecutionOutcome(
                    success = res.success,
                    output = res.output,
                    errorMessage = res.errorMessage,
                    durationMs = res.durationMs,
                    targetPath = args.str("url"),
                    didReadExternalWeb = true
                )
            }

            else -> {
                val dur = System.currentTimeMillis() - startMs
                val err = "الأداة '${skill.tool}' غير مدعومة في منفّذ المهارات."
                recordAudit(taskRunId, skill, args, err, false, dur)
                SkillToolExecutionOutcome(false, "", err, dur)
            }
        }
    }

    private fun isWebReadTool(normalizedTool: String): Boolean {
        return normalizedTool in setOf(
            "web_search", "fetch_url", "web_fetch", "download_file", "file_download", "webview_fetch", "webview"
        )
    }

    private suspend fun recordAudit(
        taskRunId: String?,
        skill: SkillDefinition,
        args: JsonObject,
        outputSummary: String,
        success: Boolean,
        durationMs: Long
    ) {
        val kind = when (skill.tool.lowercase()) {
            "file_write", "write_file", "create_file",
            "file_edit", "edit_file", "modify_file", "update_file" -> ToolKind.FILE_WRITE
            "file_delete", "delete_file" -> ToolKind.FILE_DELETE
            "file_read", "read_file", "file_read_summarize", "read_summarize_file" -> ToolKind.FILE_READ
            "python_exec", "run_python" -> ToolKind.PYTHON_EXEC
            "file_list", "list_files" -> ToolKind.FILE_LIST
            "project_search", "search_files" -> ToolKind.PROJECT_SEARCH
            "test_run", "run_tests" -> ToolKind.TEST_RUN
            "shell_exec" -> ToolKind.SHELL_EXEC
            "web_search" -> ToolKind.WEB_SEARCH
            "fetch_url", "web_fetch" -> ToolKind.WEB_FETCH
            "download_file", "file_download" -> ToolKind.FILE_DOWNLOAD
            "webview_fetch", "webview" -> ToolKind.WEBVIEW_FETCH
            else -> ToolKind.PYTHON_EXEC
        }
        repository.recordToolAudit(
            taskRunId = taskRunId,
            toolKind = kind,
            riskLevel = toolManager.gatekeeper.classifyRisk(kind),
            actionSummary = "مهارة: ${skill.displayName}",
            inputPayload = args.toString(),
            outputSummary = outputSummary,
            success = success,
            permissionDecision = "تنفيذ مباشر للمهارة",
            durationMs = durationMs
        )
    }

    private fun extractFirstJsonObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inStr = false
        var esc = false
        for (i in start until text.length) {
            val c = text[i]
            if (esc) { esc = false; continue }
            if (c == '\\' && inStr) { esc = true; continue }
            if (c == '"') { inStr = !inStr; continue }
            if (!inStr) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }

    private fun JsonObject.str(key: String): String? = runCatching { this[key]?.jsonPrimitive?.content }.getOrNull()

    private fun JsonObject.bool(key: String): Boolean? = runCatching { this[key]?.jsonPrimitive?.booleanOrNull }.getOrNull()

    companion object {
        const val SKILL_TIMEOUT_MS = 30_000L
        const val POST_WEB_DELETE_REASON =
            "تمت قراءة محتوى خارجي من موقع ويب في هذه المهمة. يتطلب أي إجراء حذف موافقتك الصريحة لحمايتك من التعليمات المزروعة داخل الصفحات."
        const val POST_WEB_SEND_REASON =
            "تمت قراءة محتوى خارجي من موقع ويب في هذه المهمة. يتطلب أي إرسال بيانات أو اتصال شبكي موافقتك الصريحة لحمايتك من تسريب البيانات."
    }
}
