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

    @Query("UPDATE conversation_sessions SET updatedAt = :timestamp, modelId = :modelId, isAgentMode = :isAgentMode WHERE id = :sessionId")
    suspend fun updateSessionMeta(sessionId: String, modelId: String?, isAgentMode: Boolean, timestamp: Long = System.currentTimeMillis())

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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTaskRun(run: AgentTaskRunEntity)

    @Query("UPDATE agent_task_runs SET status = :status, stepsSummary = :stepsSummary, finalOutput = :finalOutput, completedAt = :completedAt WHERE id = :id")
    suspend fun updateTaskRun(
        id: String,
        status: AgentRunStatus,
        stepsSummary: String,
        finalOutput: String,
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
