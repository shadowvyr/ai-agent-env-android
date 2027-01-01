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
    val supportsGpuOffload: Boolean = false,
    val gpuAccelerationActive: Boolean = false,
    val activeGpuLayers: Int = 0,
    val gpuDeviceName: String = "",
    val flashAttentionActive: Boolean = false,
    val kvCacheQ8Active: Boolean = false,
    val activeContextTokens: Int = 4096,
    val activeThreads: Int = 4,
    val lastTokensPerSecond: Float = 0f,
    val generatedTokensCount: Int = 0,
    val processRamMb: Long = 0L,
    val availableRamMb: Long = 0L,
    val totalRamMb: Long = 0L,
    val foregroundServiceActive: Boolean = false,
    val lastRuntimeNotice: String? = null
)

enum class MessageRole {
    USER,
    ASSISTANT,
    TOOL,
    SYSTEM_NOTICE
}

@Serializable
data class WorkspaceAttachment(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val isImage: Boolean,
    val workspaceRelativePath: String,
    val previewText: String = "",
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val sizeBytes: Long = 0L
)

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
    MEMORY_SEARCH("memory_search", "بحث في الذاكرة"),
    PROJECT_SEARCH("project_search", "بحث داخل المشروع"),
    TEST_RUN("test_run", "تشغيل الاختبارات"),
    PROJECT_MANAGE("project_manage", "إدارة المشاريع"),
    WEB_SEARCH("web_search", "بحث في الويب"),
    WEB_FETCH("fetch_url", "جلب نص صفحة"),
    FILE_DOWNLOAD("download_file", "تنزيل ملف"),
    WEBVIEW_FETCH("webview_fetch", "فتح صفحة بـ JavaScript")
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
    val forcedApprovalReason: String? = null,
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
    PAUSED("متوقف مؤقتاً"),
    COMPLETED("مكتمل"),
    FAILED("تعذّر الإكمال"),
    CANCELLED("تم الإلغاء")
}

enum class AgentStage(val arabicLabel: String) {
    ANALYZING("تحليل الطلب"),
    PLANNING("التخطيط وتقسيم المهام"),
    SELECTING_TOOL("اختيار الأداة المناسبة"),
    EXECUTING_TOOL("تنفيذ الأداة"),
    OBSERVING("قراءة النتيجة"),
    RECOVERING("اكتشاف الخطأ وإعادة المحاولة"),
    PAUSED("متوقف مؤقتاً"),
    VERIFYING("التحقق من اكتمال المهمة"),
    FINALIZING("إعداد التقرير النهائي")
}

enum class PlanStepStatus(val arabicLabel: String) {
    PENDING("قيد الانتظار"),
    IN_PROGRESS("قيد التنفيذ"),
    COMPLETED("مكتمل"),
    FAILED("فشل")
}

@Serializable
data class AgentPlanStep(
    val index: Int,
    val title: String,
    val expectedTool: String? = null,
    val status: PlanStepStatus = PlanStepStatus.PENDING,
    val note: String = ""
)

data class AgentLiveTelemetry(
    val runId: String? = null,
    val taskGoal: String = "",
    val currentStage: AgentStage = AgentStage.ANALYZING,
    val planSteps: List<AgentPlanStep> = emptyList(),
    val activeToolName: String? = null,
    val activeToolArgs: String? = null,
    val lastToolResult: String? = null,
    val lastError: String? = null,
    val retryCount: Int = 0,
    val completedStepsCount: Int = 0,
    val totalStepsCount: Int = 0,
    val currentStepIndex: Int = 0,
    val maxSteps: Int = 20,
    val progressFraction: Float = 0f,
    val verifiedCompleted: Boolean = false,
    val isPaused: Boolean = false
)

data class AgentTaskNotificationState(
    val runId: String,
    val goal: String,
    val currentStep: Int,
    val maxSteps: Int,
    val progressPercent: Int,
    val statusLabel: String,
    val activeToolName: String? = null,
    val isPaused: Boolean = false,
    val isActive: Boolean = true
)

data class AgentStep(
    val stepIndex: Int,
    val phaseLabel: String,
    val thought: String,
    val stage: AgentStage = AgentStage.EXECUTING_TOOL,
    val toolId: String? = null,
    val toolArgs: String? = null,
    val observation: String? = null,
    val isError: Boolean = false,
    val retryAttempt: Int = 0
)
