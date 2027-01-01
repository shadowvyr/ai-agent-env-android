package com.example.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.core.model.AgentRunStatus
import com.example.core.model.ToolKind
import com.example.core.model.ToolPermissionMode
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelDao {
    @Query("SELECT * FROM models ORDER BY lastUsedAt DESC, importedAt DESC")
    fun observeAllModels(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(model: ModelEntity)

    @Query("UPDATE models SET lastUsedAt = :timestamp WHERE id = :id")
    suspend fun touchLastUsed(id: String, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM models WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM conversation_sessions ORDER BY updatedAt DESC")
    fun observeSessions(): Flow<List<ConversationSessionEntity>>

    @Query("SELECT * FROM conversation_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSession(sessionId: String): ConversationSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: ConversationSessionEntity)

    @Query("UPDATE conversation_sessions SET updatedAt = :timestamp WHERE id = :sessionId")
    suspend fun touchSessionTimestamp(sessionId: String, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE conversation_sessions SET title = :title, updatedAt = :timestamp WHERE id = :sessionId")
    suspend fun renameSession(sessionId: String, title: String, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE conversation_sessions SET isAgentMode = :isAgentMode, updatedAt = :timestamp WHERE id = :sessionId")
    suspend fun updateSessionMode(sessionId: String, isAgentMode: Boolean, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE conversation_sessions SET modelId = :modelId, updatedAt = :timestamp WHERE id = :sessionId")
    suspend fun updateSessionModel(sessionId: String, modelId: String?, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE conversation_sessions SET contextSummary = :contextSummary, updatedAt = :timestamp WHERE id = :sessionId")
    suspend fun updateSessionContext(sessionId: String, contextSummary: String, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE conversation_sessions SET activeProject = :activeProject, updatedAt = :timestamp WHERE id = :sessionId")
    suspend fun updateSessionProject(sessionId: String, activeProject: String, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM conversation_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: String)

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAt ASC, id ASC")
    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun getRecentMessages(sessionId: String, limit: Int): List<ChatMessageEntity>

    @Insert
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId")
    suspend fun clearMessages(sessionId: String)
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM agent_memory ORDER BY updatedAt DESC")
    fun observeMemories(): Flow<List<AgentMemoryEntity>>

    @Query("SELECT * FROM agent_memory WHERE title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%' OR tags LIKE '%' || :query || '%' ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun searchMemories(query: String, limit: Int = 8): List<AgentMemoryEntity>

    @Query("SELECT * FROM agent_memory ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun getLatestMemories(limit: Int = 6): List<AgentMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMemory(entry: AgentMemoryEntity): Long

    @Query("DELETE FROM agent_memory WHERE id = :id")
    suspend fun deleteMemory(id: Long)
}

@Dao
interface AuditDao {
    @Query("SELECT * FROM agent_task_runs ORDER BY startedAt DESC LIMIT 50")
    fun observeTaskRuns(): Flow<List<AgentTaskRunEntity>>

    @Query("SELECT * FROM agent_task_runs WHERE id = :id LIMIT 1")
    suspend fun getTaskRunById(id: String): AgentTaskRunEntity?

    @Query("SELECT * FROM agent_task_runs WHERE sessionId = :sessionId AND status = 'PAUSED' ORDER BY startedAt DESC LIMIT 1")
    fun observeLatestPausedTaskForSession(sessionId: String): Flow<AgentTaskRunEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTaskRun(run: AgentTaskRunEntity)

    @Query(
        "UPDATE agent_task_runs SET status = :status, stepsSummary = :stepsSummary, " +
            "finalOutput = :finalOutput, planStepsJson = :planStepsJson, " +
            "progressPercent = :progressPercent, retryCount = :retryCount, " +
            "lastError = :lastError, currentStepIndex = :currentStepIndex, " +
            "maxSteps = :maxSteps, rollingSummary = :rollingSummary, " +
            "seenSignaturesJson = :seenSignaturesJson, producedFilesJson = :producedFilesJson, " +
            "completedAt = :completedAt WHERE id = :id"
    )
    suspend fun updateTaskRun(
        id: String,
        status: AgentRunStatus,
        stepsSummary: String,
        finalOutput: String,
        planStepsJson: String,
        progressPercent: Int,
        retryCount: Int,
        lastError: String,
        currentStepIndex: Int,
        maxSteps: Int,
        rollingSummary: String,
        seenSignaturesJson: String,
        producedFilesJson: String,
        completedAt: Long?
    )

    @Query("SELECT * FROM tool_audit_logs ORDER BY timestamp DESC LIMIT 100")
    fun observeToolAuditLogs(): Flow<List<ToolAuditLogEntity>>

    @Insert
    suspend fun insertAuditLog(log: ToolAuditLogEntity): Long

    @Query("DELETE FROM tool_audit_logs")
    suspend fun clearAuditLogs()
}

@Dao
interface PolicyDao {
    @Query("SELECT * FROM tool_permission_policies ORDER BY toolKind ASC")
    fun observePolicies(): Flow<List<ToolPermissionPolicyEntity>>

    @Query("SELECT * FROM tool_permission_policies WHERE toolKind = :toolKind LIMIT 1")
    suspend fun getPolicy(toolKind: ToolKind): ToolPermissionPolicyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPolicy(policy: ToolPermissionPolicyEntity)

    @Query("UPDATE tool_permission_policies SET mode = :mode, updatedAt = :updatedAt WHERE toolKind = :toolKind")
    suspend fun updateMode(toolKind: ToolKind, mode: ToolPermissionMode, updatedAt: Long = System.currentTimeMillis())
}

@Dao
interface BenchmarkDao {
    @Query("SELECT * FROM benchmark_results ORDER BY createdAt DESC LIMIT 100")
    fun observeAllResults(): Flow<List<BenchmarkResultEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertResult(result: BenchmarkResultEntity)

    @Query("DELETE FROM benchmark_results WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM benchmark_results")
    suspend fun clearAll()
}
