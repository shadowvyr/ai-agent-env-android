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

    suspend fun ensureDefaultPolicies() {
        val defaults = mapOf(
            ToolKind.FILE_LIST to ToolPermissionMode.ALLOW_ALWAYS,
            ToolKind.FILE_READ to ToolPermissionMode.ALLOW_ALWAYS,
            ToolKind.MEMORY_SEARCH to ToolPermissionMode.ALLOW_ALWAYS,
            ToolKind.MEMORY_SAVE to ToolPermissionMode.ALLOW_ALWAYS,
            ToolKind.FILE_WRITE to ToolPermissionMode.ASK_EVERY_TIME,
            ToolKind.FILE_DELETE to ToolPermissionMode.ASK_EVERY_TIME,
            ToolKind.SHELL_EXEC to ToolPermissionMode.ASK_EVERY_TIME,
            ToolKind.PYTHON_EXEC to ToolPermissionMode.ASK_EVERY_TIME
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
            title = "جلسة العمل الرئيسية",
            modelId = activeModelId,
            isAgentMode = true
        )
        db.chatDao().upsertSession(session)
        return session.id
    }

    suspend fun createNewSession(title: String, modelId: String?, isAgentMode: Boolean): String {
        val id = UUID.randomUUID().toString()
        db.chatDao().upsertSession(
            ConversationSessionEntity(
                id = id,
                title = title,
                modelId = modelId,
                isAgentMode = isAgentMode
            )
        )
        return id
    }

    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>> =
        db.chatDao().observeMessages(sessionId)

    suspend fun getRecentMessages(sessionId: String, limit: Int = 12): List<ChatMessageEntity> =
        db.chatDao().getRecentMessages(sessionId, limit).reversed()

    suspend fun appendMessage(
        sessionId: String,
        role: MessageRole,
        content: String,
        thoughtTrace: String? = null,
        toolName: String? = null,
        tokensPerSecond: Float = 0f
    ): Long {
        db.chatDao().updateSessionMeta(sessionId, null, true)
        return db.chatDao().insertMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                role = role,
                content = content,
                thoughtTrace = thoughtTrace,
                toolName = toolName,
                tokensPerSecond = tokensPerSecond
            )
        )
    }

    suspend fun clearSessionMessages(sessionId: String) = db.chatDao().clearMessages(sessionId)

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
        val hits = db.memoryDao().searchMemories(cleaned, limit)
        return hits.ifEmpty { db.memoryDao().getLatestMemories(limit) }
    }

    suspend fun startTaskRun(sessionId: String, goal: String, modelName: String): String {
        val id = UUID.randomUUID().toString()
        db.auditDao().upsertTaskRun(
            AgentTaskRunEntity(
                id = id,
                sessionId = sessionId,
                goal = goal,
                modelName = modelName,
                status = AgentRunStatus.PLANNING,
                stepsSummary = "بدء التخطيط للمهمة"
            )
        )
        return id
    }

    suspend fun updateTaskRun(
        runId: String,
        status: AgentRunStatus,
        stepsSummary: String,
        finalOutput: String = "",
        completed: Boolean = false
    ) {
        db.auditDao().updateTaskRun(
            id = runId,
            status = status,
            stepsSummary = stepsSummary,
            finalOutput = finalOutput,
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

    companion object {
        const val DEFAULT_SESSION_ID = "default_workspace_session"
    }
}
