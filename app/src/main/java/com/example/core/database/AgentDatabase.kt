package com.example.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
        ToolPermissionPolicyEntity::class,
        BenchmarkResultEntity::class
    ],
    version = 5,
    exportSchema = false
)
@TypeConverters(AgentDatabaseConverters::class)
abstract class AgentDatabase : RoomDatabase() {
    abstract fun modelDao(): ModelDao
    abstract fun chatDao(): ChatDao
    abstract fun memoryDao(): MemoryDao
    abstract fun auditDao(): AuditDao
    abstract fun policyDao(): PolicyDao
    abstract fun benchmarkDao(): BenchmarkDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversation_sessions ADD COLUMN contextSummary TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE conversation_sessions ADD COLUMN activeProject TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE agent_task_runs ADD COLUMN planStepsJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE agent_task_runs ADD COLUMN progressPercent INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE agent_task_runs ADD COLUMN retryCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE agent_task_runs ADD COLUMN lastError TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN attachmentsJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN producedFilesJson TEXT NOT NULL DEFAULT '[]'")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `benchmark_results` (
                        `id` TEXT NOT NULL,
                        `modelId` TEXT NOT NULL,
                        `modelName` TEXT NOT NULL,
                        `accelerator` TEXT NOT NULL,
                        `contextTokens` INTEGER NOT NULL,
                        `prefillTokens` INTEGER NOT NULL,
                        `decodeTokens` INTEGER NOT NULL,
                        `runCount` INTEGER NOT NULL,
                        `modelLoadTimeMs` INTEGER NOT NULL,
                        `avgPrefillTps` REAL NOT NULL,
                        `minPrefillTps` REAL NOT NULL,
                        `maxPrefillTps` REAL NOT NULL,
                        `avgDecodeTps` REAL NOT NULL,
                        `minDecodeTps` REAL NOT NULL,
                        `maxDecodeTps` REAL NOT NULL,
                        `avgTtftMs` REAL NOT NULL,
                        `minTtftMs` REAL NOT NULL,
                        `maxTtftMs` REAL NOT NULL,
                        `avgPeakRamMb` REAL NOT NULL,
                        `minPeakRamMb` INTEGER NOT NULL,
                        `maxPeakRamMb` INTEGER NOT NULL,
                        `runsJson` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_task_runs ADD COLUMN currentStepIndex INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE agent_task_runs ADD COLUMN maxSteps INTEGER NOT NULL DEFAULT 20")
                db.execSQL("ALTER TABLE agent_task_runs ADD COLUMN rollingSummary TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE agent_task_runs ADD COLUMN seenSignaturesJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE agent_task_runs ADD COLUMN producedFilesJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE agent_task_runs ADD COLUMN activeProject TEXT NOT NULL DEFAULT ''")
            }
        }

        fun build(context: Context): AgentDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AgentDatabase::class.java,
                "ai_agent_environment.db"
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
        }
    }
}
