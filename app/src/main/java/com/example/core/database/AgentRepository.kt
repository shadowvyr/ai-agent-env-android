package com.example.core.database

import com.example.core.model.AgentRunStatus
import com.example.core.model.MemoryCategory
import com.example.core.model.MessageRole
import com.example.core.model.ToolKind
import com.example.core.model.ToolPermissionMode
import com.example.core.model.ToolRiskLevel
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.util.UUID

class AgentRepository(
    private val db: AgentDatabase
) {
    val models: Flow<List<ModelEntity>> = db.modelDao().observeAllModels()
    val sessions: Flow<List<ConversationSessionEntity>> = db.chatDao().observeSessions()
    val memories: Flow<List<AgentMemoryEntity>> = db.memoryDao().observeMemories()
    val taskRuns: Flow<List<AgentTaskRunEntity>> = db.auditDao().observeTaskRuns()
    val auditLogs: Flow<List<ToolAuditLogEntity>> = db.auditDao().observeToolAuditLogs()
    val policies: Flow<List<ToolPermissionPolicyEntity>> = db.policyDao().observePolicies()
    val benchmarkResults: Flow<List<BenchmarkResultEntity>> = db.benchmarkDao().observeAllResults()

    suspend fun ensureDefaultPolicies() {
        val defaults = mapOf(
            ToolKind.FILE_LIST to ToolPermissionMode.ALLOW_ALWAYS,
            ToolKind.FILE_READ to ToolPermissionMode.ALLOW_ALWAYS,
            ToolKind.PROJECT_SEARCH to ToolPermissionMode.ALLOW_ALWAYS,
            ToolKind.MEMORY_SEARCH to ToolPermissionMode.ALLOW_ALWAYS,
            ToolKind.MEMORY_SAVE to ToolPermissionMode.ALLOW_ALWAYS,
            ToolKind.FILE_WRITE to ToolPermissionMode.ASK_EVERY_TIME,
            ToolKind.FILE_DELETE to ToolPermissionMode.ASK_EVERY_TIME,
            ToolKind.SHELL_EXEC to ToolPermissionMode.ASK_EVERY_TIME,
            ToolKind.PYTHON_EXEC to ToolPermissionMode.ASK_EVERY_TIME,
            ToolKind.TEST_RUN to ToolPermissionMode.ASK_EVERY_TIME,
            ToolKind.PROJECT_MANAGE to ToolPermissionMode.ASK_EVERY_TIME
        )
        defaults.forEach { (kind, defaultMode) ->
            if (db.policyDao().getPolicy(kind) == null) {
                db.policyDao().upsertPolicy(ToolPermissionPolicyEntity(kind, defaultMode))
            }
        }
    }

    suspend fun ensureDefaultSession(activeModelId: String?): String {
        val existing = db.chatDao().getSession(DEFAULT_SESSION_ID)
        if (existing != null) return existing.id
        val session = ConversationSessionEntity(
            id = DEFAULT_SESSION_ID,
            title = "المحادثة الرئيسية",
            modelId = activeModelId,
            isAgentMode = true
        )
        db.chatDao().upsertSession(session)
        return session.id
    }

    suspend fun getSession(sessionId: String): ConversationSessionEntity? =
        db.chatDao().getSession(sessionId)

    suspend fun createNewSession(
        title: String,
        modelId: String?,
        isAgentMode: Boolean = true,
        activeProject: String = ""
    ): String {
        val id = UUID.randomUUID().toString()
        db.chatDao().upsertSession(
            ConversationSessionEntity(
                id = id,
                title = title,
                modelId = modelId,
                isAgentMode = isAgentMode,
                activeProject = activeProject
            )
        )
        return id
    }

    suspend fun renameSession(sessionId: String, newTitle: String) {
        val cleaned = newTitle.trim().take(60)
        if (cleaned.isNotEmpty()) {
            db.chatDao().renameSession(sessionId, cleaned)
        }
    }

    suspend fun deleteSession(sessionId: String) {
        db.chatDao().deleteSession(sessionId)
    }

    suspend fun updateSessionMode(sessionId: String, isAgentMode: Boolean) {
        db.chatDao().updateSessionMode(sessionId, isAgentMode)
    }

    suspend fun updateSessionModel(sessionId: String, modelId: String?) {
        db.chatDao().updateSessionModel(sessionId, modelId)
    }

    suspend fun updateSessionContext(sessionId: String, contextSummary: String) {
        db.chatDao().updateSessionContext(sessionId, contextSummary.take(2400))
    }

    suspend fun updateSessionProject(sessionId: String, activeProject: String) {
        db.chatDao().updateSessionProject(sessionId, activeProject.trim())
    }

    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>> =
        db.chatDao().observeMessages(sessionId)

    suspend fun getRecentMessages(sessionId: String, limit: Int = 14): List<ChatMessageEntity> =
        db.chatDao().getRecentMessages(sessionId, limit).reversed()

    suspend fun appendMessage(
        sessionId: String,
        role: MessageRole,
        content: String,
        thoughtTrace: String? = null,
        toolName: String? = null,
        tokensPerSecond: Float = 0f,
        attachmentsJson: String = "[]",
        producedFilesJson: String = "[]"
    ): Long {
        val session = db.chatDao().getSession(sessionId)
        if (session != null) {
            val isGenericTitle = session.title == "المحادثة الرئيسية" ||
                session.title == "جلسة العمل الرئيسية" ||
                session.title.startsWith("جلسة #") ||
                session.title.startsWith("محادثة جديدة")
            if (role == MessageRole.USER && isGenericTitle) {
                val derived = content.trim().lineSequence().firstOrNull().orEmpty().take(38).trim()
                if (derived.isNotEmpty()) {
                    db.chatDao().renameSession(sessionId, derived)
                } else {
                    db.chatDao().touchSessionTimestamp(sessionId)
                }
            } else {
                db.chatDao().touchSessionTimestamp(sessionId)
            }
        }
        return db.chatDao().insertMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                role = role,
                content = content,
                thoughtTrace = thoughtTrace,
                toolName = toolName,
                tokensPerSecond = tokensPerSecond,
                attachmentsJson = attachmentsJson,
                producedFilesJson = producedFilesJson
            )
        )
    }

    suspend fun clearSessionMessages(sessionId: String) {
        db.chatDao().clearMessages(sessionId)
        db.chatDao().updateSessionContext(sessionId, "")
    }

    suspend fun upsertModel(model: ModelEntity) = db.modelDao().upsert(model)

    suspend fun getModel(id: String): ModelEntity? = db.modelDao().getById(id)

    suspend fun touchModelUsed(id: String) = db.modelDao().touchLastUsed(id)

    suspend fun deleteModel(model: ModelEntity) {
        runCatching { File(model.localPath).delete() }
        db.modelDao().deleteById(model.id)
    }

    suspend fun saveMemory(
        title: String,
        content: String,
        category: MemoryCategory,
        tags: String,
        sourceTask: String = "يدوي"
    ): Long {
        return db.memoryDao().upsertMemory(
            AgentMemoryEntity(
                title = title.trim(),
                content = content.trim(),
                category = category,
                tags = tags.trim(),
                sourceTask = sourceTask
            )
        )
    }

    suspend fun deleteMemory(id: Long) = db.memoryDao().deleteMemory(id)

    suspend fun searchRelevantMemories(query: String, limit: Int = 6): List<AgentMemoryEntity> {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return db.memoryDao().getLatestMemories(limit)
        val directHits = db.memoryDao().searchMemories(cleaned, limit)
        if (directHits.isNotEmpty()) return directHits
        val keywords = cleaned
            .split(Regex("[\\s،,.;:!?/\\\\()\\[\\]{}\"']+"))
            .map { it.trim() }
            .filter { it.length >= 3 }
            .distinct()
            .take(5)
        val aggregated = LinkedHashMap<Long, AgentMemoryEntity>()
        for (kw in keywords) {
            db.memoryDao().searchMemories(kw, limit).forEach { entry ->
                aggregated[entry.id] = entry
            }
            if (aggregated.size >= limit) break
        }
        return if (aggregated.isNotEmpty()) {
            aggregated.values.take(limit)
        } else {
            db.memoryDao().getLatestMemories(limit)
        }
    }

    suspend fun startTaskRun(
        sessionId: String,
        goal: String,
        modelName: String,
        maxSteps: Int = 20,
        activeProject: String = ""
    ): String {
        val id = UUID.randomUUID().toString()
        db.auditDao().upsertTaskRun(
            AgentTaskRunEntity(
                id = id,
                sessionId = sessionId,
                goal = goal,
                modelName = modelName,
                status = AgentRunStatus.PLANNING,
                stepsSummary = "تحليل الطلب وإعداد خطة العمل",
                maxSteps = maxSteps.coerceIn(1, 20),
                activeProject = activeProject
            )
        )
        return id
    }

    suspend fun getTaskRun(runId: String): AgentTaskRunEntity? =
        db.auditDao().getTaskRunById(runId)

    fun observeLatestPausedTask(sessionId: String): Flow<AgentTaskRunEntity?> =
        db.auditDao().observeLatestPausedTaskForSession(sessionId)

    suspend fun updateTaskRun(
        runId: String,
        status: AgentRunStatus,
        stepsSummary: String,
        finalOutput: String = "",
        planStepsJson: String = "[]",
        progressPercent: Int = 0,
        retryCount: Int = 0,
        lastError: String = "",
        currentStepIndex: Int = 0,
        maxSteps: Int = 20,
        rollingSummary: String = "",
        seenSignaturesJson: String = "[]",
        producedFilesJson: String = "[]",
        completed: Boolean = false
    ) {
        db.auditDao().updateTaskRun(
            id = runId,
            status = status,
            stepsSummary = stepsSummary,
            finalOutput = finalOutput,
            planStepsJson = planStepsJson,
            progressPercent = progressPercent.coerceIn(0, 100),
            retryCount = retryCount.coerceAtLeast(0),
            lastError = lastError.take(1000),
            currentStepIndex = currentStepIndex.coerceAtLeast(0),
            maxSteps = maxSteps.coerceIn(1, 20),
            rollingSummary = rollingSummary.take(2400),
            seenSignaturesJson = seenSignaturesJson,
            producedFilesJson = producedFilesJson,
            completedAt = if (completed) System.currentTimeMillis() else null
        )
    }

    suspend fun recordToolAudit(
        taskRunId: String?,
        toolKind: ToolKind,
        riskLevel: ToolRiskLevel,
        actionSummary: String,
        inputPayload: String,
        outputSummary: String,
        success: Boolean,
        permissionDecision: String,
        durationMs: Long
    ) {
        db.auditDao().insertAuditLog(
            ToolAuditLogEntity(
                taskRunId = taskRunId,
                toolKind = toolKind,
                riskLevel = riskLevel,
                actionSummary = actionSummary,
                inputPayload = inputPayload.take(1200),
                outputSummary = outputSummary.take(1500),
                success = success,
                permissionDecision = permissionDecision,
                durationMs = durationMs
            )
        )
    }

    suspend fun clearAuditLogs() = db.auditDao().clearAuditLogs()

    suspend fun getToolPermissionMode(toolKind: ToolKind): ToolPermissionMode {
        return db.policyDao().getPolicy(toolKind)?.mode ?: ToolPermissionMode.ASK_EVERY_TIME
    }

    suspend fun updateToolPolicy(toolKind: ToolKind, mode: ToolPermissionMode) {
        db.policyDao().updateMode(toolKind, mode)
    }

    suspend fun saveBenchmarkResult(result: BenchmarkResultEntity) {
        db.benchmarkDao().insertResult(result)
    }

    suspend fun deleteBenchmarkResult(id: String) {
        db.benchmarkDao().deleteById(id)
    }

    suspend fun clearBenchmarkResults() {
        db.benchmarkDao().clearAll()
    }

    companion object {
        const val DEFAULT_SESSION_ID = "default_workspace_session"
    }
}
