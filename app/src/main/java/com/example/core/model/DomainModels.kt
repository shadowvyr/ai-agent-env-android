package com.example.core.model

import kotlinx.serialization.Serializable

enum class CompatibilityStatus {
    COMPATIBLE,
    PENDING_VERIFICATION,
    VERIFICATION_FAILED,
    WARNING_HIGH_MEMORY,
    UNSUPPORTED_FORMAT,
    INCOMPATIBLE_ARCHITECTURE,
    MISSING_FILE
}

enum class PromptTemplateFormat {
    CHAT_ML,
    LLAMA3,
    GEMMA,
    PHI3,
    GENERIC
}

@Serializable
data class GgufMetadata(
    val formatVersion: Int,
    val tensorCount: Long,
    val architecture: String,
    val modelName: String,
    val quantizationLabel: String,
    val contextLength: Int,
    val embeddingLength: Int,
    val blockCount: Int,
    val detectedTemplate: PromptTemplateFormat,
    val hasEmbeddedChatTemplate: Boolean,
    val estimatedRamMb: Long,
    val compatibilityStatus: CompatibilityStatus,
    val compatibilityMessage: String,
    val trainedContextLength: Int = contextLength
)

enum class EnginePhase {
    IDLE,
    LOADING,
    READY,
    GENERATING,
    UNLOADING,
    ERROR
}

enum class NativeEngineAvailability {
    AVAILABLE,
    NATIVE_LIBRARY_MISSING
}

data class EngineRuntimeState(
    val phase: EnginePhase = EnginePhase.IDLE,
    val activeModelId: String? = null,
    val activeModelName: String? = null,
    val nativeAvailability: NativeEngineAvailability = NativeEngineAvailability.NATIVE_LIBRARY_MISSING,
    val nativeStatusMessage: String = "",
    val activeContextTokens: Int = 4096,
    val activeThreads: Int = 4,
    val lastTokensPerSecond: Float = 0f,
    val availableRamMb: Long = 0L,
    val totalRamMb: Long = 0L
)

enum class MessageRole {
    USER,
    ASSISTANT,
    TOOL,
    SYSTEM_NOTICE
}

enum class ChatMode {
    DIRECT_CHAT,
    AUTONOMOUS_AGENT
}

enum class MemoryCategory(val arabicLabel: String) {
    FACT("حقيقة"),
    PREFERENCE("تفضيل"),
    PROCEDURE("إجراء"),
    PROJECT_NOTE("ملاحظة عمل")
}

enum class ToolRiskLevel(val arabicLabel: String) {
    LOW("منخفض الخطورة"),
    MEDIUM("تعديل مساحة العمل"),
    HIGH("تنفيذ حساس")
}

enum class ToolPermissionMode(val arabicLabel: String) {
    ASK_EVERY_TIME("سؤال كل مرة"),
    ALLOW_ALWAYS("سماح تلقائي"),
    DENY_ALWAYS("حظر دائم")
}

enum class ToolKind(val toolId: String, val arabicName: String) {
    FILE_READ("file_read", "قراءة ملف"),
    FILE_LIST("file_list", "استعراض المجلد"),
    FILE_WRITE("file_write", "كتابة ملف"),
    FILE_DELETE("file_delete", "حذف ملف"),
    SHELL_EXEC("shell_exec", "أمر طرفية مقيد"),
    PYTHON_EXEC("python_exec", "تشغيل كود بايثون"),
    MEMORY_SAVE("memory_save", "حفظ في الذاكرة"),
    MEMORY_SEARCH("memory_search", "بحث في الذاكرة")
}

enum class PermissionDecision(val arabicLabel: String) {
    ALLOW_ONCE("سماح لمرة واحدة"),
    ALLOW_FOR_SESSION("سماح لهذه الجلسة"),
    DENY("رفض")
}

data class PendingPermissionRequest(
    val requestId: String,
    val toolKind: ToolKind,
    val riskLevel: ToolRiskLevel,
    val actionTitle: String,
    val actionSummary: String,
    val rawPayload: String,
    val timestamp: Long = System.currentTimeMillis()
)

data class ToolExecutionResult(
    val toolKind: ToolKind,
    val success: Boolean,
    val output: String,
    val errorMessage: String? = null,
    val durationMs: Long = 0L,
    val permissionDecision: String = "مسموح"
)

enum class AgentRunStatus(val arabicLabel: String) {
    PLANNING("جاري التخطيط"),
    WAITING_APPROVAL("بانتظار موافقة المستخدم"),
    EXECUTING_TOOL("تنفيذ أداة"),
    COMPLETED("مكتمل"),
    FAILED("تعذّر الإكمال"),
    CANCELLED("تم الإلغاء")
}

data class AgentStep(
    val stepIndex: Int,
    val phaseLabel: String,
    val thought: String,
    val toolId: String? = null,
    val toolArgs: String? = null,
    val observation: String? = null,
    val isError: Boolean = false
)
