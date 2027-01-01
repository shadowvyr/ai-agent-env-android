package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.agent.AgentExecutionEvent
import com.example.agent.AgentOrchestrator
import com.example.core.database.AgentMemoryEntity
import com.example.core.database.AgentRepository
import com.example.core.database.AgentTaskRunEntity
import com.example.core.database.BenchmarkResultEntity
import com.example.core.database.ChatMessageEntity
import com.example.core.database.ConversationSessionEntity
import com.example.core.database.EngineSettings
import com.example.core.database.ModelEntity
import com.example.core.database.ToolAuditLogEntity
import com.example.core.database.ToolPermissionPolicyEntity
import com.example.core.model.AgentLiveTelemetry
import com.example.core.model.AgentStep
import com.example.core.model.BenchmarkAccelerator
import com.example.core.model.BenchmarkSingleRunResult
import com.example.core.model.CompatibilityStatus
import com.example.core.model.EngineRuntimeState
import com.example.core.model.MemoryCategory
import com.example.core.model.MessageRole
import com.example.core.model.NativeEngineAvailability
import com.example.core.model.PendingPermissionRequest
import com.example.core.model.PermissionDecision
import com.example.core.model.ToolKind
import com.example.core.model.ToolPermissionMode
import com.example.core.model.WorkspaceAttachment
import com.example.di.AppContainer
import com.example.engine.BenchmarkExecutionEvent
import com.example.engine.GgufInspector
import com.example.engine.ImportResult
import com.example.engine.ThermalSnapshot
import com.example.eval.AgentEvalSuite
import com.example.eval.AgentEvalTaskStatus
import com.example.eval.AgentEvalUiState
import com.example.skills.SkillDefinition
import com.example.tools.ProjectSearchHit
import com.example.tools.ProjectSummary
import com.example.tools.WorkspaceFileItem
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

data class ImportProgressUi(
    val isImporting: Boolean = false,
    val progressPercent: Int = 0,
    val statusText: String = ""
)

data class PreviewedFileState(
    val relativePath: String,
    val content: String,
    val isImage: Boolean = false,
    val sizeBytes: Long = 0L,
    val isPython: Boolean = false,
    val executionOutput: String? = null,
    val isRunning: Boolean = false
)

data class SandboxUiState(
    val activeProject: String = "",
    val projects: List<ProjectSummary> = emptyList(),
    val pythonCode: String = "import os\nprint('Python 3.11 in:', os.getcwd())\nprint('Files:', os.listdir('.'))\n",
    val pythonOutput: String = "",
    val pythonRunning: Boolean = false,
    val testPattern: String = "test*.py",
    val testTargetPath: String = "",
    val testOutput: String = "",
    val testRunning: Boolean = false,
    val testLastPassed: Boolean? = null,
    val shellInput: String = "",
    val shellHistory: List<String> = listOf("طرفية /system/bin/sh معزولة داخل مجلد التطبيق (بدون root • مهلة 30 ثانية • حد مخرجات 64KB)."),
    val workspaceFiles: List<WorkspaceFileItem> = emptyList(),
    val selectedFileName: String? = null,
    val selectedFileContent: String = "",
    val editorDirty: Boolean = false,
    val searchQuery: String = "",
    val searchHits: List<ProjectSearchHit> = emptyList(),
    val isSearching: Boolean = false
)

data class BenchmarkUiState(
    val selectedModelId: String? = null,
    val accelerator: BenchmarkAccelerator = BenchmarkAccelerator.CPU,
    val prefillTokens: Int = DEFAULT_PREFILL,
    val prefillInput: String = DEFAULT_PREFILL.toString(),
    val decodeTokens: Int = DEFAULT_DECODE,
    val decodeInput: String = DEFAULT_DECODE.toString(),
    val runCount: Int = DEFAULT_RUNS,
    val runCountInput: String = DEFAULT_RUNS.toString(),
    val isRunning: Boolean = false,
    val statusMessage: String = "",
    val currentRunIndex: Int = 0,
    val currentDecodedTokens: Int = 0,
    val progressFraction: Float = 0f,
    val modelLoadTimeMs: Long? = null,
    val livePeakRamMb: Long = 0L,
    val liveCompletedRuns: List<BenchmarkSingleRunResult> = emptyList(),
    val errorMessage: String? = null,
    val thermalSnapshot: ThermalSnapshot = ThermalSnapshot(0, "طبيعية", false),
    val stoppedByThermal: Boolean = false,
    val activeViewingResult: BenchmarkResultEntity? = null,
    val showResultsDialog: Boolean = false
) {
    companion object {
        const val MIN_PREFILL = 16
        const val MAX_PREFILL = 4000
        const val DEFAULT_PREFILL = 256
        const val MIN_DECODE = 16
        const val MAX_DECODE = 1024
        const val DEFAULT_DECODE = 256
        const val MIN_RUNS = 1
        const val MAX_RUNS = 10
        const val DEFAULT_RUNS = 3
    }
}

class AgentEnvironmentViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val repository = container.repository
    private val settingsStore = container.settingsStore
    private val gatekeeper = container.gatekeeper
    private val engineManager = container.engineManager
    private val thermalMonitor = container.thermalMonitor
    private val toolManager = container.toolManager
    private val attachmentIntake = container.attachmentIntakeManager
    private val skillRepository = container.skillRepository
    private val orchestrator: AgentOrchestrator = container.agentOrchestrator
    private val agentEvalRunner = container.agentEvalRunner
    private val jsonSerializer = Json { ignoreUnknownKeys = true }

    val models: StateFlow<List<ModelEntity>> = repository.models
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val skills: StateFlow<List<SkillDefinition>> = skillRepository.skills

    private val _selectedSkillId = MutableStateFlow<String?>(null)
    val selectedSkillId: StateFlow<String?> = _selectedSkillId.asStateFlow()

    val sessions: StateFlow<List<ConversationSessionEntity>> = repository.sessions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val memories: StateFlow<List<AgentMemoryEntity>> = repository.memories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val taskRuns: StateFlow<List<AgentTaskRunEntity>> = repository.taskRuns
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val auditLogs: StateFlow<List<ToolAuditLogEntity>> = repository.auditLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val policies: StateFlow<List<ToolPermissionPolicyEntity>> = repository.policies
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<EngineSettings> = settingsStore.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), EngineSettings())

    val runtimeState: StateFlow<EngineRuntimeState> = engineManager.runtimeState
    val pendingPermission: StateFlow<PendingPermissionRequest?> = gatekeeper.pendingRequest
    val shellRunning: StateFlow<Boolean> = toolManager.shellTool.isRunning

    private val _activeSessionId = MutableStateFlow(AgentRepository.DEFAULT_SESSION_ID)
    val activeSessionId: StateFlow<String> = _activeSessionId.asStateFlow()

    val activeSession: StateFlow<ConversationSessionEntity?> = combine(sessions, _activeSessionId) { list, id ->
        list.firstOrNull { it.id == id }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<ChatMessageEntity>> = _activeSessionId
        .flatMapLatest { sid -> repository.observeMessages(sid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val pausedTaskForSession: StateFlow<AgentTaskRunEntity?> = _activeSessionId
        .flatMapLatest { sid -> repository.observeLatestPausedTask(sid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _streamingDraft = MutableStateFlow("")
    val streamingDraft: StateFlow<String> = _streamingDraft.asStateFlow()

    private val _isModelThinking = MutableStateFlow(false)
    val isModelThinking: StateFlow<Boolean> = _isModelThinking.asStateFlow()

    private val _liveAgentSteps = MutableStateFlow<List<AgentStep>>(emptyList())
    val liveAgentSteps: StateFlow<List<AgentStep>> = _liveAgentSteps.asStateFlow()

    private val _agentTelemetry = MutableStateFlow<AgentLiveTelemetry?>(null)
    val agentTelemetry: StateFlow<AgentLiveTelemetry?> = _agentTelemetry.asStateFlow()

    private val _lastProducedFiles = MutableStateFlow<List<String>>(emptyList())
    val lastProducedFiles: StateFlow<List<String>> = _lastProducedFiles.asStateFlow()

    private val _pendingAttachments = MutableStateFlow<List<WorkspaceAttachment>>(emptyList())
    val pendingAttachments: StateFlow<List<WorkspaceAttachment>> = _pendingAttachments.asStateFlow()

    private val _previewedFile = MutableStateFlow<PreviewedFileState?>(null)
    val previewedFile: StateFlow<PreviewedFileState?> = _previewedFile.asStateFlow()

    private val _importState = MutableStateFlow(ImportProgressUi())
    val importState: StateFlow<ImportProgressUi> = _importState.asStateFlow()

    private val _verifyingModelId = MutableStateFlow<String?>(null)
    val verifyingModelId: StateFlow<String?> = _verifyingModelId.asStateFlow()

    private val _sandboxState = MutableStateFlow(SandboxUiState())
    val sandboxState: StateFlow<SandboxUiState> = _sandboxState.asStateFlow()

    val benchmarkResults: StateFlow<List<BenchmarkResultEntity>> = repository.benchmarkResults
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _benchmarkState = MutableStateFlow(
        BenchmarkUiState(thermalSnapshot = thermalMonitor.currentSnapshot())
    )
    val benchmarkState: StateFlow<BenchmarkUiState> = _benchmarkState.asStateFlow()

    private val _agentEvalState = MutableStateFlow(AgentEvalUiState())
    val agentEvalState: StateFlow<AgentEvalUiState> = _agentEvalState.asStateFlow()

    private val _snackMessages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val snackMessages: SharedFlow<String> = _snackMessages.asSharedFlow()

    private var activeGenerationJob: Job? = null
    private var activeBenchmarkJob: Job? = null
    private var activeAgentEvalJob: Job? = null
    private val benchmarkCancelSignal = AtomicBoolean(false)

    init {
        viewModelScope.launch {
            // One-time migration to the safe profile (4 threads, partial GPU)
            // for installs carrying the old aggressive defaults. Runs once;
            // later user changes in Settings are never overwritten.
            settingsStore.applySafeDefaultsOnceIfNeeded()
            repository.ensureDefaultPolicies()
            val sid = repository.ensureDefaultSession(engineManager.activeModelEntity()?.id)
            _activeSessionId.value = sid
            syncSessionPreferences(sid)
            refreshWorkspaceAndProjects()
            reinspectLegacyModelsIfNeeded()
        }
        viewModelScope.launch {
            engineManager.runtimeState.collect { st ->
                val notice = st.lastRuntimeNotice
                if (!notice.isNullOrBlank()) {
                    _snackMessages.tryEmit(notice)
                    engineManager.clearRuntimeNotice()
                }
            }
        }
        viewModelScope.launch {
            models.collect { list ->
                val currentSel = _benchmarkState.value.selectedModelId
                if (currentSel == null || list.none { it.id == currentSel }) {
                    val preferred = runtimeState.value.activeModelId
                        ?.takeIf { id -> list.any { it.id == id } }
                        ?: list.firstOrNull()?.id
                    _benchmarkState.update { it.copy(selectedModelId = preferred) }
                }
            }
        }
        viewModelScope.launch {
            benchmarkResults.collect { list ->
                val currentViewing = _benchmarkState.value.activeViewingResult
                if (currentViewing == null && list.isNotEmpty()) {
                    _benchmarkState.update { it.copy(activeViewingResult = list.first()) }
                } else if (currentViewing != null && list.none { it.id == currentViewing.id }) {
                    _benchmarkState.update { it.copy(activeViewingResult = list.firstOrNull()) }
                }
            }
        }
    }

    private suspend fun syncSessionPreferences(sessionId: String) {
        val session = repository.getSession(sessionId) ?: return
        if (session.activeProject != toolManager.fileTool.activeProjectName) {
            toolManager.fileTool.selectProject(session.activeProject)
            refreshWorkspaceAndProjects()
        }
    }

    private suspend fun reinspectLegacyModelsIfNeeded() {
        val currentModels = repository.models.first()
        val currentSettings = settingsStore.settings.first()
        val targetCtx = currentSettings.contextTokens.coerceIn(512, GgufInspector.MAX_RUNTIME_CONTEXT_TOKENS)
        for (model in currentModels) {
            val file = File(model.localPath)
            if (!file.exists()) continue
            val needsReinspect =
                model.compatibilityStatus == CompatibilityStatus.INCOMPATIBLE_ARCHITECTURE ||
                    model.contextLength > GgufInspector.MAX_RUNTIME_CONTEXT_TOKENS ||
                    model.contextLength <= 0
            if (needsReinspect) {
                val meta = container.modelImportManager.reinspectLocalFile(file, targetCtx)
                repository.upsertModel(
                    model.copy(
                        displayName = meta.modelName,
                        architecture = meta.architecture,
                        quantizationLabel = meta.quantizationLabel,
                        formatVersion = meta.formatVersion,
                        tensorCount = meta.tensorCount,
                        contextLength = meta.contextLength,
                        embeddingLength = meta.embeddingLength,
                        blockCount = meta.blockCount,
                        detectedTemplate = meta.detectedTemplate,
                        hasEmbeddedChatTemplate = meta.hasEmbeddedChatTemplate,
                        estimatedRamMb = meta.estimatedRamMb,
                        compatibilityStatus = meta.compatibilityStatus,
                        compatibilityMessage = meta.compatibilityMessage
                    )
                )
            }
        }
    }

    /**
     * Switches active conversation WITHOUT unloading or reloading the GGUF model session.
     */
    fun selectSession(sessionId: String) {
        if (sessionId == _activeSessionId.value) return
        _activeSessionId.value = sessionId
        _liveAgentSteps.value = emptyList()
        _agentTelemetry.value = null
        _lastProducedFiles.value = emptyList()
        viewModelScope.launch {
            syncSessionPreferences(sessionId)
        }
    }

    fun createNewSession() {
        viewModelScope.launch {
            val count = sessions.value.size + 1
            val currentProject = toolManager.fileTool.activeProjectName
            val id = repository.createNewSession(
                title = "محادثة جديدة #$count",
                modelId = runtimeState.value.activeModelId,
                isAgentMode = true,
                activeProject = currentProject
            )
            _activeSessionId.value = id
            _liveAgentSteps.value = emptyList()
            _agentTelemetry.value = null
            _lastProducedFiles.value = emptyList()
        }
    }

    fun renameSession(sessionId: String, newTitle: String) {
        viewModelScope.launch {
            repository.renameSession(sessionId, newTitle)
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            repository.deleteSession(sessionId)
            if (_activeSessionId.value == sessionId) {
                val remaining = sessions.value.firstOrNull { it.id != sessionId }
                val nextId = remaining?.id ?: repository.ensureDefaultSession(runtimeState.value.activeModelId)
                _activeSessionId.value = nextId
                syncSessionPreferences(nextId)
            }
            _snackMessages.tryEmit("تم حذف المحادثة.")
        }
    }

    fun clearActiveChat() {
        viewModelScope.launch {
            repository.clearSessionMessages(_activeSessionId.value)
            _liveAgentSteps.value = emptyList()
            _agentTelemetry.value = null
            _snackMessages.tryEmit("تم مسح سجل المحادثة الحالية.")
        }
    }

    /**
     * Imports a GGUF file, inspects compatibility, and automatically loads + activates it if compatible.
     */
    fun importGgufModel(uri: Uri) {
        if (_importState.value.isImporting) return
        viewModelScope.launch {
            val currentSettings = settings.value
            _importState.value = ImportProgressUi(true, 0, "جاري قراءة ونسخ ملف GGUF...")
            val result = container.modelImportManager.importFromUri(
                uri = uri,
                targetContextTokens = currentSettings.contextTokens
            ) { copied, total ->
                val pct = if (total > 0L) ((copied * 100L) / total).toInt().coerceIn(0, 100) else 0
                _importState.value = ImportProgressUi(
                    isImporting = true,
                    progressPercent = pct,
                    statusText = "جاري الاستيراد وفحص الترويسة والتنسورات (${copied / (1024 * 1024)} MB)..."
                )
            }
            when (result) {
                is ImportResult.Success -> {
                    repository.upsertModel(result.model)
                    _importState.value = ImportProgressUi(false, 100, "")
                    val isLoadCandidate =
                        runtimeState.value.nativeAvailability == NativeEngineAvailability.AVAILABLE &&
                            result.model.compatibilityStatus != CompatibilityStatus.INCOMPATIBLE_ARCHITECTURE &&
                            result.model.compatibilityStatus != CompatibilityStatus.UNSUPPORTED_FORMAT &&
                            result.model.compatibilityStatus != CompatibilityStatus.MISSING_FILE
                    if (isLoadCandidate) {
                        _snackMessages.tryEmit("تم استيراد ${result.model.displayName}؛ جاري التحقق والتحميل التلقائي...")
                        _verifyingModelId.value = result.model.id
                        val loadRes = engineManager.loadOrSwitchModel(
                            model = result.model,
                            contextTokens = currentSettings.contextTokens,
                            threadCount = currentSettings.threadCount,
                            flashAttention = currentSettings.flashAttentionEnabled,
                            kvCacheQ8 = currentSettings.kvCacheQuantizedQ8,
                            gpuLayers = if (currentSettings.gpuAccelerationEnabled) currentSettings.gpuOffloadLayers else 0
                        )
                        _verifyingModelId.value = null
                        loadRes.onSuccess {
                            settingsStore.updateLastActiveModelId(result.model.id)
                            repository.updateSessionModel(_activeSessionId.value, result.model.id)
                            _snackMessages.tryEmit("تم التحميل وتفعيل النموذج تلقائياً: ${result.model.displayName}")
                        }.onFailure { err ->
                            _snackMessages.tryEmit(err.message ?: "تعذر التحميل التلقائي للنموذج.")
                        }
                    } else {
                        _snackMessages.tryEmit(result.model.compatibilityMessage)
                    }
                }
                is ImportResult.Error -> {
                    _importState.value = ImportProgressUi(false, 0, "")
                    _snackMessages.tryEmit(result.message)
                }
            }
        }
    }

    fun verifyModel(model: ModelEntity) {
        if (_benchmarkState.value.isRunning) {
            _snackMessages.tryEmit("لا يمكن اختبار نموذج أثناء قياس الأداء.")
            return
        }
        if (_verifyingModelId.value != null) return
        viewModelScope.launch {
            _verifyingModelId.value = model.id
            val currentSettings = settings.value
            val result = engineManager.verifyModelCompatibility(
                model = model,
                contextTokens = currentSettings.contextTokens,
                threadCount = currentSettings.threadCount,
                flashAttention = currentSettings.flashAttentionEnabled,
                kvCacheQ8 = currentSettings.kvCacheQuantizedQ8,
                            gpuLayers = if (currentSettings.gpuAccelerationEnabled) currentSettings.gpuOffloadLayers else 0
            )
            _verifyingModelId.value = null
            result.onSuccess { verified ->
                _snackMessages.tryEmit("نجح اختبار التحميل والتوليد: ${verified.displayName}")
            }.onFailure { err ->
                _snackMessages.tryEmit(err.message ?: "فشل اختبار التوافق.")
            }
        }
    }

    fun loadOrSwitchModel(model: ModelEntity) {
        if (_benchmarkState.value.isRunning) {
            _snackMessages.tryEmit("لا يمكن تحميل أو تبديل النموذج أثناء قياس الأداء.")
            return
        }
        viewModelScope.launch {
            val currentSettings = settings.value
            val result = engineManager.loadOrSwitchModel(
                model = model,
                contextTokens = currentSettings.contextTokens,
                threadCount = currentSettings.threadCount,
                flashAttention = currentSettings.flashAttentionEnabled,
                kvCacheQ8 = currentSettings.kvCacheQuantizedQ8,
                            gpuLayers = if (currentSettings.gpuAccelerationEnabled) currentSettings.gpuOffloadLayers else 0
            )
            result.onSuccess {
                settingsStore.updateLastActiveModelId(model.id)
                repository.updateSessionModel(_activeSessionId.value, model.id)
                _snackMessages.tryEmit("تم تشغيل النموذج والتحقق منه: ${model.displayName}")
            }.onFailure { err ->
                _snackMessages.tryEmit(err.message ?: "تعذر تشغيل النموذج.")
            }
        }
    }

    fun unloadCurrentModel() {
        if (_benchmarkState.value.isRunning) {
            _snackMessages.tryEmit("استخدم زر إلغاء القياس لإيقاف التشغيل الحالي.")
            return
        }
        viewModelScope.launch {
            engineManager.unloadCurrentModel("تم إيقاف النموذج وتحرير الذاكرة.")
        }
    }

    fun deleteModel(model: ModelEntity) {
        viewModelScope.launch {
            if (runtimeState.value.activeModelId == model.id) {
                engineManager.unloadCurrentModel()
            }
            repository.deleteModel(model)
            _snackMessages.tryEmit("تم حذف النموذج: ${model.displayName}")
        }
    }

    fun refreshDeviceMemory() {
        engineManager.refreshDeviceMemory()
    }

    fun attachUri(uri: Uri, forceImage: Boolean) {
        viewModelScope.launch {
            attachmentIntake.ingestUri(uri, forceImage = forceImage)
                .onSuccess { attachment ->
                    _pendingAttachments.update { it + attachment }
                    refreshWorkspaceAndProjects()
                }
                .onFailure { err ->
                    _snackMessages.tryEmit(err.message ?: "تعذر إرفاق الملف.")
                }
        }
    }

    fun removePendingAttachment(attachmentId: String) {
        _pendingAttachments.update { list -> list.filterNot { it.id == attachmentId } }
    }

    fun resolveWorkspaceFile(relativePath: String): File {
        return toolManager.fileTool.resolveSafePath(relativePath)
    }

    fun openFilePreview(relativePath: String) {
        viewModelScope.launch {
            runCatching {
                val file = toolManager.fileTool.resolveSafePath(relativePath)
                if (!file.exists() || !file.isFile) {
                    throw IllegalArgumentException("الملف غير موجود: $relativePath")
                }
                val ext = file.extension.lowercase()
                val isImage = ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
                val content = if (isImage) "" else toolManager.fileTool.readFile(relativePath)
                PreviewedFileState(
                    relativePath = relativePath,
                    content = content,
                    isImage = isImage,
                    sizeBytes = file.length(),
                    isPython = ext == "py"
                )
            }.onSuccess { state ->
                _previewedFile.value = state
            }.onFailure { err ->
                _snackMessages.tryEmit(err.message ?: "تعذر فتح الملف للمعاينة.")
            }
        }
    }

    fun updatePreviewedFileContent(newContent: String) {
        _previewedFile.update { it?.copy(content = newContent) }
    }

    fun savePreviewedFile() {
        val current = _previewedFile.value ?: return
        if (current.isImage) return
        viewModelScope.launch {
            val res = toolManager.executeTool(
                toolKind = ToolKind.FILE_WRITE,
                args = buildJsonObject {
                    put("path", current.relativePath)
                    put("content", current.content)
                },
                taskRunId = null,
                bypassGatekeeperForDirectUserAction = true
            )
            _snackMessages.tryEmit(if (res.success) res.output else res.errorMessage.orEmpty())
            refreshWorkspaceAndProjects()
        }
    }

    fun runPreviewedPythonFile() {
        val current = _previewedFile.value ?: return
        if (!current.isPython || current.isRunning) return
        viewModelScope.launch {
            _previewedFile.update { it?.copy(isRunning = true, executionOutput = "جاري تشغيل ${current.relativePath}...") }
            toolManager.executeTool(
                toolKind = ToolKind.FILE_WRITE,
                args = buildJsonObject {
                    put("path", current.relativePath)
                    put("content", current.content)
                },
                taskRunId = null,
                bypassGatekeeperForDirectUserAction = true
            )
            val result = toolManager.executeTool(
                toolKind = ToolKind.PYTHON_EXEC,
                args = buildJsonObject { put("code", current.content) },
                taskRunId = null,
                bypassGatekeeperForDirectUserAction = true
            )
            val out = if (result.success) result.output else (result.errorMessage ?: "فشل التشغيل")
            _previewedFile.update { it?.copy(isRunning = false, executionOutput = out) }
            refreshWorkspaceAndProjects()
        }
    }

    fun closeFilePreview() {
        _previewedFile.value = null
    }

    fun sendPrompt(rawText: String) {
        if (_benchmarkState.value.isRunning) {
            _snackMessages.tryEmit("المحادثة معطّلة مؤقتاً أثناء قياس أداء النموذج.")
            return
        }
        val attachmentsToSend = _pendingAttachments.value
        val text = rawText.trim().ifEmpty {
            if (attachmentsToSend.isNotEmpty()) "حلّل المرفقات المرسلة ونفّذ المطلوب." else ""
        }
        if (text.isEmpty() || _isBusy.value) return

        val explicitSkillId = _selectedSkillId.value
        _selectedSkillId.value = null
        _pendingAttachments.value = emptyList()

        activeGenerationJob = viewModelScope.launch {
            val sessionId = _activeSessionId.value
            val serializedAttachments = runCatching {
                jsonSerializer.encodeToString(attachmentsToSend)
            }.getOrDefault("[]")

            repository.appendMessage(
                sessionId = sessionId,
                role = MessageRole.USER,
                content = text,
                attachmentsJson = serializedAttachments
            )
            _liveAgentSteps.value = emptyList()
            _agentTelemetry.value = null
            _lastProducedFiles.value = emptyList()

            val currentSettings = settings.value
            collectAgentEventStream(
                sessionId = sessionId,
                flow = orchestrator.runAutonomousTask(
                    sessionId = sessionId,
                    goal = text,
                    maxSteps = currentSettings.maxAgentSteps,
                    temperature = currentSettings.temperature,
                    autoInjectMemory = currentSettings.autoInjectMemory,
                    attachments = attachmentsToSend,
                    selectedSkillId = explicitSkillId
                )
            )
        }
    }

    fun resumeTaskRun(runId: String) {
        if (_benchmarkState.value.isRunning) {
            _snackMessages.tryEmit("المحادثة معطّلة مؤقتاً أثناء قياس أداء النموذج.")
            return
        }
        if (_isBusy.value) {
            _snackMessages.tryEmit("توجد مهمة قيد التنفيذ حالياً. أوقفها مؤقتاً أولاً.")
            return
        }
        activeGenerationJob = viewModelScope.launch {
            val saved = repository.getTaskRun(runId)
            if (saved == null) {
                _snackMessages.tryEmit("تعذر العثور على المهمة المحفوظة.")
                return@launch
            }
            _activeSessionId.value = saved.sessionId
            syncSessionPreferences(saved.sessionId)
            _liveAgentSteps.value = emptyList()
            _lastProducedFiles.value = emptyList()

            val currentSettings = settings.value
            collectAgentEventStream(
                sessionId = saved.sessionId,
                flow = orchestrator.resumeTask(
                    runId = runId,
                    temperature = currentSettings.temperature,
                    autoInjectMemory = currentSettings.autoInjectMemory
                )
            )
        }
    }

    private suspend fun collectAgentEventStream(
        sessionId: String,
        flow: kotlinx.coroutines.flow.Flow<AgentExecutionEvent>
    ) {
        _isBusy.value = true
        _streamingDraft.value = ""
        _isModelThinking.value = false

        val pendingDelta = StringBuilder()
        var lastFlushMs = 0L
        fun flushStreamingDraft(force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (!force && pendingDelta.isEmpty()) return
            if (!force && now - lastFlushMs < 50L) return
            if (pendingDelta.isNotEmpty()) {
                _streamingDraft.update { it + pendingDelta.toString() }
                pendingDelta.clear()
            }
            lastFlushMs = now
        }

        try {
            flow.collect { ev ->
                when (ev) {
                    is AgentExecutionEvent.RunStarted -> Unit
                    is AgentExecutionEvent.TelemetryUpdated -> _agentTelemetry.value = ev.telemetry
                    is AgentExecutionEvent.ThinkingState -> _isModelThinking.value = ev.isThinking
                    is AgentExecutionEvent.TokenDelta -> {
                        pendingDelta.append(ev.text)
                        flushStreamingDraft()
                    }
                    is AgentExecutionEvent.StepUpdated -> {
                        flushStreamingDraft(force = true)
                        _streamingDraft.value = ""
                        _isModelThinking.value = false
                        _liveAgentSteps.update { it + ev.step }
                        refreshWorkspaceAndProjects()
                    }
                    is AgentExecutionEvent.Paused -> {
                        flushStreamingDraft(force = true)
                        _streamingDraft.value = ""
                        _isModelThinking.value = false
                        _agentTelemetry.value = ev.telemetry
                        _snackMessages.tryEmit(
                            "تم إيقاف المهمة مؤقتاً عند الخطوة ${ev.currentStepIndex}/${ev.maxSteps} وحفظ الخطة."
                        )
                    }
                    is AgentExecutionEvent.Completed -> {
                        flushStreamingDraft(force = true)
                        _streamingDraft.value = ""
                        _isModelThinking.value = false
                        _agentTelemetry.value = ev.telemetry
                        _lastProducedFiles.value = ev.producedFiles
                    }
                    is AgentExecutionEvent.Failed -> {
                        flushStreamingDraft(force = true)
                        _streamingDraft.value = ""
                        _isModelThinking.value = false
                        _agentTelemetry.value = ev.telemetry
                        repository.appendMessage(sessionId, MessageRole.SYSTEM_NOTICE, ev.reason)
                    }
                }
            }
        } finally {
            flushStreamingDraft(force = true)
            _streamingDraft.value = ""
            _isModelThinking.value = false
            _isBusy.value = false
            refreshWorkspaceAndProjects()
        }
    }

    fun pauseActiveExecution() {
        val pausedRunId = orchestrator.requestPauseActiveTask()
        if (pausedRunId == null) {
            stopActiveExecution()
        } else {
            _snackMessages.tryEmit("جاري حفظ التقدم وإيقاف المهمة مؤقتاً...")
        }
    }

    fun stopActiveExecution() {
        engineManager.abortActiveGeneration()
        toolManager.shellTool.stopActiveCommand()
        container.stopActiveWebOperations()
        activeGenerationJob?.cancel()
        _isBusy.value = false
        _isModelThinking.value = false
        _streamingDraft.value = ""
    }

    fun selectSkillForNextPrompt(skillId: String?) {
        if (skillId == null) {
            _selectedSkillId.value = null
            return
        }
        val target = skills.value.firstOrNull { it.id == skillId || it.folderName == skillId }
        if (target != null && !target.enabled) {
            _snackMessages.tryEmit("المهارة '${target.displayName}' متوقفة حالياً. شغّلها من شاشة المهارات.")
            return
        }
        _selectedSkillId.value = target?.id ?: skillId
    }

    fun toggleSkillEnabled(skillId: String, enabled: Boolean) {
        viewModelScope.launch {
            skillRepository.setSkillEnabled(skillId, enabled)
            if (!enabled && _selectedSkillId.value == skillId) {
                _selectedSkillId.value = null
            }
        }
    }

    fun importSkillFolder(treeUri: Uri) {
        viewModelScope.launch {
            skillRepository.importSkillFolderFromUri(treeUri)
                .onSuccess { imported ->
                    _snackMessages.tryEmit("تم استيراد المهارة بنجاح: ${imported.displayName}")
                }
                .onFailure { err ->
                    _snackMessages.tryEmit(err.message ?: "تعذر استيراد مجلد المهارة.")
                }
        }
    }

    fun deleteCustomSkill(skillId: String) {
        viewModelScope.launch {
            skillRepository.deleteCustomSkill(skillId)
                .onSuccess {
                    if (_selectedSkillId.value == skillId) {
                        _selectedSkillId.value = null
                    }
                    _snackMessages.tryEmit("تم حذف المهارة المستوردة.")
                }
                .onFailure { err ->
                    _snackMessages.tryEmit(err.message ?: "تعذر حذف المهارة.")
                }
        }
    }

    fun resolvePendingPermission(decision: PermissionDecision) {
        gatekeeper.resolvePendingRequest(decision)
    }

    fun resetSessionApprovals() {
        gatekeeper.resetSessionApprovals()
        _snackMessages.tryEmit("تمت إعادة تعيين أذونات الجلسة المؤقتة.")
    }

    // --- Projects & Code Editor & Real Sandbox Tools ---
    fun refreshWorkspaceAndProjects() {
        viewModelScope.launch {
            val projects = toolManager.fileTool.listProjects()
            val files = toolManager.fileTool.listFiles()
            _sandboxState.update {
                it.copy(
                    activeProject = toolManager.fileTool.activeProjectName,
                    projects = projects,
                    workspaceFiles = files
                )
            }
        }
    }

    fun createProject(name: String) {
        val cleaned = name.trim()
        if (cleaned.isBlank()) return
        viewModelScope.launch {
            val res = toolManager.executeTool(
                toolKind = ToolKind.PROJECT_MANAGE,
                args = buildJsonObject {
                    put("action", "create")
                    put("name", cleaned)
                },
                taskRunId = null,
                bypassGatekeeperForDirectUserAction = true
            )
            if (res.success) {
                repository.updateSessionProject(_activeSessionId.value, toolManager.fileTool.activeProjectName)
                _sandboxState.update { it.copy(selectedFileName = null, selectedFileContent = "", editorDirty = false) }
                _snackMessages.tryEmit(res.output)
            } else {
                _snackMessages.tryEmit(res.errorMessage.orEmpty())
            }
            refreshWorkspaceAndProjects()
        }
    }

    fun selectProject(name: String) {
        viewModelScope.launch {
            val msg = toolManager.fileTool.selectProject(name)
            repository.updateSessionProject(_activeSessionId.value, toolManager.fileTool.activeProjectName)
            _sandboxState.update { it.copy(selectedFileName = null, selectedFileContent = "", editorDirty = false) }
            refreshWorkspaceAndProjects()
            _snackMessages.tryEmit(msg)
        }
    }

    fun deleteProject(name: String) {
        viewModelScope.launch {
            val res = toolManager.executeTool(
                toolKind = ToolKind.PROJECT_MANAGE,
                args = buildJsonObject {
                    put("action", "delete")
                    put("name", name)
                },
                taskRunId = null,
                bypassGatekeeperForDirectUserAction = false
            )
            if (res.success) {
                repository.updateSessionProject(_activeSessionId.value, toolManager.fileTool.activeProjectName)
                _sandboxState.update { it.copy(selectedFileName = null, selectedFileContent = "", editorDirty = false) }
                _snackMessages.tryEmit(res.output)
            } else {
                _snackMessages.tryEmit(res.errorMessage.orEmpty())
            }
            refreshWorkspaceAndProjects()
        }
    }

    fun createWorkspaceFolder(relativePath: String) {
        val cleaned = relativePath.trim()
        if (cleaned.isBlank()) return
        viewModelScope.launch {
            val res = toolManager.executeTool(
                toolKind = ToolKind.FILE_WRITE,
                args = buildJsonObject {
                    put("path", cleaned)
                    put("is_dir", true)
                },
                taskRunId = null,
                bypassGatekeeperForDirectUserAction = true
            )
            _snackMessages.tryEmit(if (res.success) res.output else res.errorMessage.orEmpty())
            refreshWorkspaceAndProjects()
        }
    }

    fun openWorkspaceFile(relativePath: String) {
        viewModelScope.launch {
            runCatching { toolManager.fileTool.readFile(relativePath) }
                .onSuccess { content ->
                    _sandboxState.update {
                        it.copy(
                            selectedFileName = relativePath,
                            selectedFileContent = content,
                            editorDirty = false
                        )
                    }
                }
                .onFailure { err ->
                    _snackMessages.tryEmit(err.message ?: "تعذر قراءة الملف.")
                }
        }
    }

    fun updateEditorContent(content: String) {
        _sandboxState.update {
            it.copy(selectedFileContent = content, editorDirty = true)
        }
    }

    fun saveActiveEditorFile() {
        val name = _sandboxState.value.selectedFileName ?: return
        saveWorkspaceFile(name, _sandboxState.value.selectedFileContent)
    }

    fun saveWorkspaceFile(relativePath: String, content: String) {
        viewModelScope.launch {
            val res = toolManager.executeTool(
                toolKind = ToolKind.FILE_WRITE,
                args = buildJsonObject {
                    put("path", relativePath)
                    put("content", content)
                },
                taskRunId = null,
                bypassGatekeeperForDirectUserAction = true
            )
            _snackMessages.tryEmit(if (res.success) res.output else res.errorMessage.orEmpty())
            refreshWorkspaceAndProjects()
            openWorkspaceFile(relativePath)
        }
    }

    fun runEditorPythonFile() {
        val name = _sandboxState.value.selectedFileName ?: return
        val content = _sandboxState.value.selectedFileContent
        if (content.isBlank()) return
        viewModelScope.launch {
            saveWorkspaceFile(name, content)
            _sandboxState.update {
                it.copy(pythonCode = content, pythonRunning = true, pythonOutput = "جاري تشغيل $name عبر Python 3.11...")
            }
            val result = toolManager.executeTool(
                toolKind = ToolKind.PYTHON_EXEC,
                args = buildJsonObject { put("code", content) },
                taskRunId = null,
                bypassGatekeeperForDirectUserAction = true
            )
            val text = if (result.success) result.output else (result.errorMessage ?: "فشل التنفيذ")
            _sandboxState.update { it.copy(pythonRunning = false, pythonOutput = text) }
            refreshWorkspaceAndProjects()
        }
    }

    fun deleteWorkspaceFile(relativePath: String) {
        viewModelScope.launch {
            val res = toolManager.executeTool(
                toolKind = ToolKind.FILE_DELETE,
                args = buildJsonObject { put("path", relativePath) },
                taskRunId = null,
                bypassGatekeeperForDirectUserAction = false
            )
            if (res.success) {
                _sandboxState.update {
                    if (it.selectedFileName == relativePath) {
                        it.copy(selectedFileName = null, selectedFileContent = "", editorDirty = false)
                    } else it
                }
                _snackMessages.tryEmit(res.output)
            } else {
                _snackMessages.tryEmit(res.errorMessage.orEmpty())
            }
            refreshWorkspaceAndProjects()
        }
    }

    fun updatePythonCode(code: String) {
        _sandboxState.update { it.copy(pythonCode = code) }
    }

    fun runPythonScript() {
        val code = _sandboxState.value.pythonCode
        if (code.isBlank() || _sandboxState.value.pythonRunning) return
        viewModelScope.launch {
            _sandboxState.update { it.copy(pythonRunning = true, pythonOutput = "جاري التشغيل في CPython 3.11...") }
            val result = toolManager.executeTool(
                toolKind = ToolKind.PYTHON_EXEC,
                args = buildJsonObject { put("code", code) },
                taskRunId = null,
                bypassGatekeeperForDirectUserAction = false
            )
            val text = if (result.success) result.output else (result.errorMessage ?: "فشل التنفيذ")
            _sandboxState.update { it.copy(pythonRunning = false, pythonOutput = text) }
            refreshWorkspaceAndProjects()
        }
    }

    fun updateTestPattern(pattern: String) {
        _sandboxState.update { it.copy(testPattern = pattern) }
    }

    fun runProjectTests() {
        if (_sandboxState.value.testRunning) return
        val pattern = _sandboxState.value.testPattern.ifBlank { "test*.py" }
        val targetPath = _sandboxState.value.testTargetPath
        viewModelScope.launch {
            _sandboxState.update {
                it.copy(
                    testRunning = true,
                    testOutput = "جاري تشغيل اختبارات unittest ($pattern)..."
                )
            }
            val result = toolManager.executeTool(
                toolKind = ToolKind.TEST_RUN,
                args = buildJsonObject {
                    put("pattern", pattern)
                    if (targetPath.isNotBlank()) put("path", targetPath)
                },
                taskRunId = null,
                bypassGatekeeperForDirectUserAction = true
            )
            _sandboxState.update {
                it.copy(
                    testRunning = false,
                    testLastPassed = result.success,
                    testOutput = if (result.success) result.output else (result.errorMessage ?: "فشلت الاختبارات")
                )
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _sandboxState.update { it.copy(searchQuery = query) }
    }

    fun runProjectSearch() {
        val query = _sandboxState.value.searchQuery.trim()
        if (query.isEmpty()) {
            _sandboxState.update { it.copy(searchHits = emptyList()) }
            return
        }
        viewModelScope.launch {
            _sandboxState.update { it.copy(isSearching = true) }
            val hits = toolManager.fileTool.searchInFiles(query)
            _sandboxState.update { it.copy(isSearching = false, searchHits = hits) }
        }
    }

    fun updateShellInput(cmd: String) {
        _sandboxState.update { it.copy(shellInput = cmd) }
    }

    fun runShellCommand() {
        val cmd = _sandboxState.value.shellInput.trim()
        if (cmd.isEmpty() || toolManager.shellTool.isRunning.value) return
        viewModelScope.launch {
            _sandboxState.update {
                it.copy(
                    shellInput = "",
                    shellHistory = it.shellHistory + "$ $cmd"
                )
            }
            val result = toolManager.executeTool(
                toolKind = ToolKind.SHELL_EXEC,
                args = buildJsonObject { put("command", cmd) },
                taskRunId = null,
                bypassGatekeeperForDirectUserAction = !toolManager.shellTool.isDeletionCommand(cmd)
            )
            val reply = if (result.success) result.output else "خطأ: ${result.errorMessage.orEmpty()}"
            _sandboxState.update {
                it.copy(shellHistory = (it.shellHistory + reply).takeLast(60))
            }
            refreshWorkspaceAndProjects()
        }
    }

    fun stopShellCommand() {
        val stopped = toolManager.shellTool.stopActiveCommand()
        if (stopped) {
            _snackMessages.tryEmit("تم إرسال أمر الإيقاف إلى عملية الطرفية.")
        }
    }

    fun clearWorkspace() {
        viewModelScope.launch {
            val count = toolManager.fileTool.clearWorkspace()
            repository.updateSessionProject(_activeSessionId.value, "")
            _sandboxState.update {
                it.copy(
                    selectedFileName = null,
                    selectedFileContent = "",
                    editorDirty = false,
                    searchHits = emptyList()
                )
            }
            refreshWorkspaceAndProjects()
            _snackMessages.tryEmit("تم تنظيف مساحة العمل ($count عنصر).")
        }
    }

    // --- Memory & Policies & Settings ---
    fun addMemory(title: String, content: String, category: MemoryCategory, tags: String) {
        if (title.isBlank() || content.isBlank()) return
        viewModelScope.launch {
            repository.saveMemory(title, content, category, tags)
            _snackMessages.tryEmit("تم حفظ السجل في الذاكرة الدائمة.")
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch { repository.deleteMemory(id) }
    }

    fun clearAuditLogs() {
        viewModelScope.launch {
            repository.clearAuditLogs()
            _snackMessages.tryEmit("تم مسح سجل تدقيق الأدوات.")
        }
    }

    fun updateToolPolicy(toolKind: ToolKind, mode: ToolPermissionMode) {
        viewModelScope.launch {
            repository.updateToolPolicy(toolKind, mode)
        }
    }

    fun updateContextTokens(tokens: Int) {
        viewModelScope.launch { settingsStore.updateContextTokens(tokens) }
    }

    fun updateThreadCount(threads: Int) {
        viewModelScope.launch { settingsStore.updateThreadCount(threads) }
    }

    fun updateFlashAttentionEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsStore.updateFlashAttentionEnabled(enabled) }
    }

    fun updateGpuAccelerationEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsStore.updateGpuAccelerationEnabled(enabled) }
    }

    fun updateGpuOffloadLayers(layers: Int) {
        viewModelScope.launch { settingsStore.updateGpuOffloadLayers(layers) }
    }

    fun updateKvCacheQuantizedQ8(enabled: Boolean) {
        viewModelScope.launch { settingsStore.updateKvCacheQuantizedQ8(enabled) }
    }

    fun updateTemperature(temp: Float) {
        viewModelScope.launch { settingsStore.updateTemperature(temp) }
    }

    fun updateMaxAgentSteps(steps: Int) {
        viewModelScope.launch { settingsStore.updateMaxAgentSteps(steps) }
    }

    fun updateAutoInjectMemory(enabled: Boolean) {
        viewModelScope.launch { settingsStore.updateAutoInjectMemory(enabled) }
    }

    fun updateDarkTheme(enabled: Boolean) {
        viewModelScope.launch { settingsStore.updateDarkTheme(enabled) }
    }

    fun updateInternetEnabled(enabled: Boolean) {
        container.setInternetEnabledImmediate(enabled)
        viewModelScope.launch {
            settingsStore.updateInternetEnabled(enabled)
            _snackMessages.tryEmit(
                if (enabled) "تم تفعيل إنترنت الوكيل (الاستدلال يبقى محلياً 100%)."
                else "تم إطفاء إنترنت الوكيل وإيقاف أي اتصال جارٍ."
            )
        }
    }

    // --- Benchmark Screen Controls ---
    fun refreshThermalStatus() {
        _benchmarkState.update { it.copy(thermalSnapshot = thermalMonitor.currentSnapshot()) }
    }

    fun selectBenchmarkModel(modelId: String) {
        if (_benchmarkState.value.isRunning) return
        _benchmarkState.update { it.copy(selectedModelId = modelId, errorMessage = null) }
    }

    fun selectBenchmarkAccelerator(accelerator: BenchmarkAccelerator) {
        if (_benchmarkState.value.isRunning) return
        _benchmarkState.update { it.copy(accelerator = accelerator, errorMessage = null) }
    }

    fun updateBenchmarkPrefill(tokens: Int) {
        if (_benchmarkState.value.isRunning) return
        val clamped = tokens.coerceIn(BenchmarkUiState.MIN_PREFILL, BenchmarkUiState.MAX_PREFILL)
        _benchmarkState.update {
            it.copy(prefillTokens = clamped, prefillInput = clamped.toString(), errorMessage = null)
        }
    }

    fun updateBenchmarkPrefillInput(raw: String) {
        if (_benchmarkState.value.isRunning) return
        val digits = raw.filter { it.isDigit() }.take(4)
        val parsed = digits.toIntOrNull()
        _benchmarkState.update { st ->
            st.copy(
                prefillInput = digits,
                prefillTokens = parsed?.coerceIn(BenchmarkUiState.MIN_PREFILL, BenchmarkUiState.MAX_PREFILL)
                    ?: st.prefillTokens,
                errorMessage = null
            )
        }
    }

    fun normalizeBenchmarkPrefillInput() {
        val st = _benchmarkState.value
        val clamped = (st.prefillInput.toIntOrNull() ?: st.prefillTokens)
            .coerceIn(BenchmarkUiState.MIN_PREFILL, BenchmarkUiState.MAX_PREFILL)
        _benchmarkState.update {
            it.copy(prefillTokens = clamped, prefillInput = clamped.toString())
        }
    }

    fun updateBenchmarkDecode(tokens: Int) {
        if (_benchmarkState.value.isRunning) return
        val clamped = tokens.coerceIn(BenchmarkUiState.MIN_DECODE, BenchmarkUiState.MAX_DECODE)
        _benchmarkState.update {
            it.copy(decodeTokens = clamped, decodeInput = clamped.toString(), errorMessage = null)
        }
    }

    fun updateBenchmarkDecodeInput(raw: String) {
        if (_benchmarkState.value.isRunning) return
        val digits = raw.filter { it.isDigit() }.take(4)
        val parsed = digits.toIntOrNull()
        _benchmarkState.update { st ->
            st.copy(
                decodeInput = digits,
                decodeTokens = parsed?.coerceIn(BenchmarkUiState.MIN_DECODE, BenchmarkUiState.MAX_DECODE)
                    ?: st.decodeTokens,
                errorMessage = null
            )
        }
    }

    fun normalizeBenchmarkDecodeInput() {
        val st = _benchmarkState.value
        val clamped = (st.decodeInput.toIntOrNull() ?: st.decodeTokens)
            .coerceIn(BenchmarkUiState.MIN_DECODE, BenchmarkUiState.MAX_DECODE)
        _benchmarkState.update {
            it.copy(decodeTokens = clamped, decodeInput = clamped.toString())
        }
    }

    fun updateBenchmarkRunCount(runs: Int) {
        if (_benchmarkState.value.isRunning) return
        val clamped = runs.coerceIn(BenchmarkUiState.MIN_RUNS, BenchmarkUiState.MAX_RUNS)
        _benchmarkState.update {
            it.copy(runCount = clamped, runCountInput = clamped.toString(), errorMessage = null)
        }
    }

    fun updateBenchmarkRunCountInput(raw: String) {
        if (_benchmarkState.value.isRunning) return
        val digits = raw.filter { it.isDigit() }.take(2)
        val parsed = digits.toIntOrNull()
        _benchmarkState.update { st ->
            st.copy(
                runCountInput = digits,
                runCount = parsed?.coerceIn(BenchmarkUiState.MIN_RUNS, BenchmarkUiState.MAX_RUNS)
                    ?: st.runCount,
                errorMessage = null
            )
        }
    }

    fun normalizeBenchmarkRunCountInput() {
        val st = _benchmarkState.value
        val clamped = (st.runCountInput.toIntOrNull() ?: st.runCount)
            .coerceIn(BenchmarkUiState.MIN_RUNS, BenchmarkUiState.MAX_RUNS)
        _benchmarkState.update {
            it.copy(runCount = clamped, runCountInput = clamped.toString())
        }
    }

    fun effectiveBenchmarkContextTokens(model: ModelEntity?): Int {
        val configured = settings.value.contextTokens.coerceIn(512, GgufInspector.MAX_RUNTIME_CONTEXT_TOKENS)
        val modelCap = model?.contextLength?.takeIf { it > 0 }?.coerceAtMost(GgufInspector.MAX_RUNTIME_CONTEXT_TOKENS)
        return if (modelCap != null) minOf(configured, modelCap) else configured
    }

    fun startBenchmark() {
        if (_benchmarkState.value.isRunning) return
        if (_isBusy.value) {
            _snackMessages.tryEmit("أوقف مهمة الوكيل الجارية قبل بدء قياس الأداء.")
            return
        }

        normalizeBenchmarkPrefillInput()
        normalizeBenchmarkDecodeInput()
        normalizeBenchmarkRunCountInput()

        val st = _benchmarkState.value
        val model = models.value.firstOrNull { it.id == st.selectedModelId }
        if (model == null) {
            _benchmarkState.update { it.copy(errorMessage = "يرجى اختيار نموذج GGUF مستورد أولاً.") }
            return
        }

        val thermalNow = thermalMonitor.currentSnapshot()
        if (thermalNow.isSevereOrHigher) {
            _benchmarkState.update {
                it.copy(
                    thermalSnapshot = thermalNow,
                    stoppedByThermal = true,
                    errorMessage = "تم منع التشغيل: حرارة الجهاز وصلت إلى مستوى حرج (${thermalNow.arabicLabel})."
                )
            }
            return
        }

        val effectiveCtx = effectiveBenchmarkContextTokens(model)
        if (st.prefillTokens + st.decodeTokens > effectiveCtx) {
            _benchmarkState.update {
                it.copy(
                    errorMessage = "مجموع Prefill (${st.prefillTokens}) + Decode (${st.decodeTokens}) يتجاوز حجم السياق ($effectiveCtx)."
                )
            }
            return
        }

        val currentSettings = settings.value
        benchmarkCancelSignal.set(false)

        activeBenchmarkJob = viewModelScope.launch {
            _benchmarkState.update {
                it.copy(
                    isRunning = true,
                    statusMessage = "جاري تهيئة القياس...",
                    currentRunIndex = 0,
                    currentDecodedTokens = 0,
                    progressFraction = 0.02f,
                    modelLoadTimeMs = null,
                    livePeakRamMb = 0L,
                    liveCompletedRuns = emptyList(),
                    errorMessage = null,
                    stoppedByThermal = false,
                    thermalSnapshot = thermalNow
                )
            }

            try {
                engineManager.runModelBenchmark(
                    model = model,
                    accelerator = st.accelerator,
                    contextTokens = effectiveCtx,
                    prefillTokens = st.prefillTokens,
                    decodeTokens = st.decodeTokens,
                    runCount = st.runCount,
                    flashAttention = currentSettings.flashAttentionEnabled,
                    kvCacheQ8 = currentSettings.kvCacheQuantizedQ8,
                    cancelSignal = benchmarkCancelSignal
                ).collect { ev ->
                    when (ev) {
                        is BenchmarkExecutionEvent.LoadingModel -> {
                            _benchmarkState.update {
                                it.copy(statusMessage = ev.status, progressFraction = 0.04f)
                            }
                        }
                        is BenchmarkExecutionEvent.ModelLoaded -> {
                            _benchmarkState.update {
                                it.copy(
                                    modelLoadTimeMs = ev.loadTimeMs,
                                    statusMessage = "تم تحميل النموذج خلال ${ev.loadTimeMs} ms — بدء القياس...",
                                    progressFraction = 0.08f
                                )
                            }
                        }
                        is BenchmarkExecutionEvent.RunStarted -> {
                            val base = ((ev.runIndex - 1).toFloat() / ev.totalRuns.toFloat()).coerceIn(0f, 1f)
                            _benchmarkState.update {
                                it.copy(
                                    currentRunIndex = ev.runIndex,
                                    currentDecodedTokens = 0,
                                    statusMessage = "التشغيل ${ev.runIndex} من ${ev.totalRuns}: مسح KV Cache ومعالجة Prefill...",
                                    progressFraction = (0.08f + base * 0.90f).coerceIn(0.08f, 0.98f),
                                    thermalSnapshot = thermalMonitor.currentSnapshot()
                                )
                            }
                        }
                        is BenchmarkExecutionEvent.RunProgress -> {
                            val runFraction = if (ev.totalDecodeTokens > 0) {
                                ev.decodedTokens.toFloat() / ev.totalDecodeTokens.toFloat()
                            } else 0f
                            val overall = 0.08f + (((ev.runIndex - 1) + runFraction) / ev.totalRuns.toFloat()) * 0.92f
                            _benchmarkState.update {
                                it.copy(
                                    currentRunIndex = ev.runIndex,
                                    currentDecodedTokens = ev.decodedTokens,
                                    livePeakRamMb = maxOf(it.livePeakRamMb, ev.peakRssMb),
                                    statusMessage = "التشغيل ${ev.runIndex}/${ev.totalRuns}: توليد ${ev.decodedTokens}/${ev.totalDecodeTokens} رمز",
                                    progressFraction = overall.coerceIn(0.08f, 0.99f),
                                    thermalSnapshot = thermalMonitor.currentSnapshot()
                                )
                            }
                        }
                        is BenchmarkExecutionEvent.RunCompleted -> {
                            val overall = 0.08f + (ev.run.runIndex.toFloat() / ev.totalRuns.toFloat()) * 0.92f
                            _benchmarkState.update {
                                it.copy(
                                    liveCompletedRuns = it.liveCompletedRuns + ev.run,
                                    livePeakRamMb = maxOf(it.livePeakRamMb, ev.run.peakRamMb),
                                    progressFraction = overall.coerceIn(0.1f, 0.99f)
                                )
                            }
                        }
                        is BenchmarkExecutionEvent.Completed -> {
                            _benchmarkState.update {
                                it.copy(
                                    isRunning = false,
                                    progressFraction = 1f,
                                    statusMessage = "اكتمل قياس الأداء وحُفظت النتائج.",
                                    activeViewingResult = ev.entity,
                                    showResultsDialog = true,
                                    thermalSnapshot = thermalMonitor.currentSnapshot()
                                )
                            }
                            _snackMessages.tryEmit("اكتمل قياس الأداء بنجاح وتم حفظ النتائج.")
                        }
                        is BenchmarkExecutionEvent.Cancelled -> {
                            _benchmarkState.update {
                                it.copy(
                                    isRunning = false,
                                    progressFraction = 0f,
                                    statusMessage = "",
                                    errorMessage = ev.reason,
                                    stoppedByThermal = ev.thermalSevere,
                                    thermalSnapshot = thermalMonitor.currentSnapshot()
                                )
                            }
                            _snackMessages.tryEmit(ev.reason)
                        }
                        is BenchmarkExecutionEvent.Failed -> {
                            _benchmarkState.update {
                                it.copy(
                                    isRunning = false,
                                    progressFraction = 0f,
                                    statusMessage = "",
                                    errorMessage = ev.reason,
                                    thermalSnapshot = thermalMonitor.currentSnapshot()
                                )
                            }
                            _snackMessages.tryEmit(ev.reason)
                        }
                    }
                }
            } finally {
                _benchmarkState.update { it.copy(isRunning = false) }
            }
        }
    }

    fun cancelBenchmark() {
        benchmarkCancelSignal.set(true)
        engineManager.abortActiveGeneration()
        activeBenchmarkJob?.cancel()
        _benchmarkState.update {
            it.copy(
                isRunning = false,
                progressFraction = 0f,
                statusMessage = "تم إلغاء القياس."
            )
        }
    }

    fun openBenchmarkResults(result: BenchmarkResultEntity? = null) {
        val target = result ?: _benchmarkState.value.activeViewingResult ?: benchmarkResults.value.firstOrNull()
        if (target == null) return
        _benchmarkState.update {
            it.copy(activeViewingResult = target, showResultsDialog = true)
        }
    }

    fun closeBenchmarkResults() {
        _benchmarkState.update { it.copy(showResultsDialog = false) }
    }

    fun deleteBenchmarkResult(id: String) {
        viewModelScope.launch {
            repository.deleteBenchmarkResult(id)
            _snackMessages.tryEmit("تم حذف سجل القياس.")
        }
    }

    fun startAgentEval() {
        if (_agentEvalState.value.isRunning) return
        if (_isBusy.value || _benchmarkState.value.isRunning) {
            _snackMessages.tryEmit("انتظر انتهاء المهمة أو القياس الحالي قبل بدء اختبار الوكيل.")
            return
        }
        val activeModel = engineManager.activeModelEntity()
        if (activeModel == null) {
            _snackMessages.tryEmit("حمّل نموذج GGUF أولاً لتشغيل اختبار الوكيل.")
            return
        }

        val initialResults = AgentEvalSuite.initialPendingResults()
        _agentEvalState.value = AgentEvalUiState(
            isRunning = true,
            currentTaskIndex = 0,
            modelName = activeModel.displayName,
            results = initialResults,
            errorMessage = null,
            completedAtMs = null
        )

        activeAgentEvalJob?.cancel()
        activeAgentEvalJob = viewModelScope.launch {
            _isBusy.value = true
            try {
                val evalTemp = settings.value.temperature.coerceAtMost(0.15f)
                agentEvalRunner.runSuite(temperature = evalTemp).collect { update ->
                    _agentEvalState.update { current ->
                        val updatedList = current.results.map { existing ->
                            if (existing.taskIndex == update.taskIndex) update else existing
                        }
                        current.copy(
                            currentTaskIndex = update.taskIndex,
                            results = updatedList
                        )
                    }
                }
                _agentEvalState.update { current ->
                    current.copy(
                        isRunning = false,
                        completedAtMs = System.currentTimeMillis()
                    )
                }
                _snackMessages.tryEmit("اكتمل اختبار الوكيل (10 مهام).")
            } catch (_: CancellationException) {
                _agentEvalState.update { current ->
                    val updatedList = current.results.map { item ->
                        if (item.status == AgentEvalTaskStatus.RUNNING) {
                            item.copy(
                                status = AgentEvalTaskStatus.CANCELLED,
                                verificationDetail = "تم إيقاف الاختبار بواسطة المستخدم."
                            )
                        } else item
                    }
                    current.copy(
                        isRunning = false,
                        results = updatedList,
                        completedAtMs = System.currentTimeMillis()
                    )
                }
                _snackMessages.tryEmit("تم إيقاف اختبار الوكيل.")
            } catch (e: Exception) {
                val msg = e.message ?: "حدث خطأ غير متوقع أثناء تشغيل اختبار الوكيل."
                _agentEvalState.update { current ->
                    current.copy(
                        isRunning = false,
                        errorMessage = msg,
                        completedAtMs = System.currentTimeMillis()
                    )
                }
                _snackMessages.tryEmit(msg)
            } finally {
                _isBusy.value = false
                refreshWorkspaceAndProjects()
            }
        }
    }

    fun stopAgentEval() {
        engineManager.abortActiveGeneration()
        activeAgentEvalJob?.cancel()
        _agentEvalState.update { current ->
            val updatedList = current.results.map { item ->
                if (item.status == AgentEvalTaskStatus.RUNNING) {
                    item.copy(
                        status = AgentEvalTaskStatus.CANCELLED,
                        verificationDetail = "تم إيقاف الاختبار بواسطة المستخدم."
                    )
                } else item
            }
            current.copy(
                isRunning = false,
                results = updatedList
            )
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AgentEnvironmentViewModel(container) as T
        }
    }
}
