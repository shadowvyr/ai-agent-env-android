package com.example.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.core.model.AgentRunStatus
import com.example.core.model.CompatibilityStatus
import com.example.core.model.MemoryCategory
import com.example.core.model.MessageRole
import com.example.core.model.PromptTemplateFormat
import com.example.core.model.ToolKind
import com.example.core.model.ToolPermissionMode
import com.example.core.model.ToolRiskLevel

@Entity(tableName = "models")
data class ModelEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val fileName: String,
    val localPath: String,
    val fileSizeBytes: Long,
    val sha256Prefix: String,
    val architecture: String,
    val quantizationLabel: String,
    val formatVersion: Int,
    val tensorCount: Long,
    val contextLength: Int,
    val embeddingLength: Int,
    val blockCount: Int,
    val detectedTemplate: PromptTemplateFormat,
    val hasEmbeddedChatTemplate: Boolean,
    val estimatedRamMb: Long,
    val compatibilityStatus: CompatibilityStatus,
    val compatibilityMessage: String,
    val importedAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long = 0L
)

@Entity(tableName = "conversation_sessions")
data class ConversationSessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val modelId: String?,
    val isAgentMode: Boolean,
    val contextSummary: String = "",
    val activeProject: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sessionId")]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: String,
    val role: MessageRole,
    val content: String,
    val thoughtTrace: String? = null,
    val toolName: String? = null,
    val tokensPerSecond: Float = 0f,
    val attachmentsJson: String = "[]",
    val producedFilesJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "agent_memory")
data class AgentMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val content: String,
    val category: MemoryCategory,
    val tags: String,
    val sourceTask: String = "يدوي",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "agent_task_runs")
data class AgentTaskRunEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val goal: String,
    val modelName: String,
    val status: AgentRunStatus,
    val stepsSummary: String,
    val finalOutput: String = "",
    val planStepsJson: String = "[]",
    val progressPercent: Int = 0,
    val retryCount: Int = 0,
    val lastError: String = "",
    val currentStepIndex: Int = 0,
    val maxSteps: Int = 20,
    val rollingSummary: String = "",
    val seenSignaturesJson: String = "[]",
    val producedFilesJson: String = "[]",
    val activeProject: String = "",
    val startedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null
)

@Entity(tableName = "tool_audit_logs")
data class ToolAuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val taskRunId: String?,
    val toolKind: ToolKind,
    val riskLevel: ToolRiskLevel,
    val actionSummary: String,
    val inputPayload: String,
    val outputSummary: String,
    val success: Boolean,
    val permissionDecision: String,
    val durationMs: Long,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "tool_permission_policies")
data class ToolPermissionPolicyEntity(
    @PrimaryKey val toolKind: ToolKind,
    val mode: ToolPermissionMode,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "benchmark_results")
data class BenchmarkResultEntity(
    @PrimaryKey val id: String,
    val modelId: String,
    val modelName: String,
    val accelerator: String,
    val contextTokens: Int,
    val prefillTokens: Int,
    val decodeTokens: Int,
    val runCount: Int,
    val modelLoadTimeMs: Long,
    val avgPrefillTps: Double,
    val minPrefillTps: Double,
    val maxPrefillTps: Double,
    val avgDecodeTps: Double,
    val minDecodeTps: Double,
    val maxDecodeTps: Double,
    val avgTtftMs: Double,
    val minTtftMs: Double,
    val maxTtftMs: Double,
    val avgPeakRamMb: Double,
    val minPeakRamMb: Long,
    val maxPeakRamMb: Long,
    val runsJson: String,
    val createdAt: Long = System.currentTimeMillis()
)
