package com.example.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.example.core.model.AgentRunStatus
import com.example.core.model.CompatibilityStatus
import com.example.core.model.MemoryCategory
import com.example.core.model.MessageRole
import com.example.core.model.PromptTemplateFormat
import com.example.core.model.ToolKind
import com.example.core.model.ToolPermissionMode
import com.example.core.model.ToolRiskLevel

class AgentDatabaseConverters {
    @TypeConverter fun fromCompatibilityStatus(v: CompatibilityStatus): String = v.name
    @TypeConverter fun toCompatibilityStatus(v: String): CompatibilityStatus = CompatibilityStatus.valueOf(v)

    @TypeConverter fun fromPromptTemplateFormat(v: PromptTemplateFormat): String = v.name
    @TypeConverter fun toPromptTemplateFormat(v: String): PromptTemplateFormat = PromptTemplateFormat.valueOf(v)

    @TypeConverter fun fromMessageRole(v: MessageRole): String = v.name
    @TypeConverter fun toMessageRole(v: String): MessageRole = MessageRole.valueOf(v)

    @TypeConverter fun fromMemoryCategory(v: MemoryCategory): String = v.name
    @TypeConverter fun toMemoryCategory(v: String): MemoryCategory = MemoryCategory.valueOf(v)

    @TypeConverter fun fromAgentRunStatus(v: AgentRunStatus): String = v.name
    @TypeConverter fun toAgentRunStatus(v: String): AgentRunStatus = AgentRunStatus.valueOf(v)

    @TypeConverter fun fromToolKind(v: ToolKind): String = v.name
    @TypeConverter fun toToolKind(v: String): ToolKind = ToolKind.valueOf(v)

    @TypeConverter fun fromToolRiskLevel(v: ToolRiskLevel): String = v.name
    @TypeConverter fun toToolRiskLevel(v: String): ToolRiskLevel = ToolRiskLevel.valueOf(v)

    @TypeConverter fun fromToolPermissionMode(v: ToolPermissionMode): String = v.name
    @TypeConverter fun toToolPermissionMode(v: String): ToolPermissionMode = ToolPermissionMode.valueOf(v)
}

@Database(
    entities = [
        ModelEntity::class,
        ConversationSessionEntity::class,
        ChatMessageEntity::class,
        AgentMemoryEntity::class,
        AgentTaskRunEntity::class,
        ToolAuditLogEntity::class,
        ToolPermissionPolicyEntity::class
    ],
    version = 1,
    exportSchema = false
)
@TypeConverters(AgentDatabaseConverters::class)
abstract class AgentDatabase : RoomDatabase() {
    abstract fun modelDao(): ModelDao
    abstract fun chatDao(): ChatDao
    abstract fun memoryDao(): MemoryDao
    abstract fun auditDao(): AuditDao
    abstract fun policyDao(): PolicyDao

    companion object {
        fun build(context: Context): AgentDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AgentDatabase::class.java,
                "ai_agent_environment.db"
            ).fallbackToDestructiveMigration(dropAllTables = true).build()
        }
    }
}
