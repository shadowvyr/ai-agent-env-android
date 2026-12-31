package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.agent.AgentExecutionEvent
import com.example.core.database.AgentMemoryEntity
import com.example.core.database.AgentRepository
import com.example.core.database.AgentTaskRunEntity
import com.example.core.database.ChatMessageEntity
import com.example.core.database.ConversationSessionEntity
import com.example.core.database.EngineSettings
import com.example.core.database.ModelEntity
import com.example.core.database.ToolAuditLogEntity
import com.example.core.database.ToolPermissionPolicyEntity
import com.example.core.model.AgentStep
import com.example.core.model.ChatMode
import com.example.core.model.CompatibilityStatus
import com.example.core.model.EngineRuntimeState
import com.example.core.model.MemoryCategory
import com.example.core.model.MessageRole
import com.example.core.model.NativeEngineAvailability
import com.example.core.model.PendingPermissionRequest
import com.example.core.model.PermissionDecision
import com.example.core.model.ToolKind
import com.example.core.model.ToolPermissionMode
import com.example.di.AppContainer
import com.example.engine.EngineStreamEvent
import com.example.engine.GgufInspector
import com.example.engine.ImportResult
import com.example.engine.PromptMessage
import com.example.tools.WorkspaceFileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class ImportProgressUi(
    val isImporting: Boolean = false,
    val progressPercent: Int = 0,
    val statusText: String = ""
)

data class SandboxUiState(
    val pythonCode: String = "import os, platform\nprint('Python runtime ready in:', os.getcwd())\nfiles = os.listdir('.')\nprint('Workspace files:', files)\n",
    val pythonOutput: String = "",
    val pythonRunning: Boolean = false,
    val shellInput: String = "",
    val shellHistory: List<String> = listOf("مرحبًا بك في الطرفية المقيدة (/workspace). اكتب help لعرض الأوامر المتاحة."),
    val workspaceFiles: List<WorkspaceFileItem> = emptyList(),
    val selectedFileName: String? = null,
    val selectedFileContent: String = ""
)

class AgentEnvironmentViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val repository = container.repository
    private val settingsStore = container.settingsStore
    private val gatekeeper = container.gatekeeper
    private val engineManager = container.engineManager
    private val toolManager = container.toolManager
    private val orchestrator = container.agentOrchestrator

    val models: StateFlow<List<ModelEntity>> = repository.models
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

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

    private val _activeSessionId = MutableStateFlow(AgentRepository.DEFAULT_SESSION_ID)
    val activeSessionId: StateFlow<String> = _activeSessionId.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<ChatMessageEntity>> = _activeSessionId
        .flatMapLatest { sid -> repository.observeMessages(sid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _chatMode = MutableStateFlow(ChatMode.AUTONOMOUS_AGENT)
    val chatMode: StateFlow<ChatMode> = _chatMode.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _streamingDraft = MutableStateFlow("")
    val streamingDraft: StateFlow<String> = _streamingDraft.asStateFlow()

    private val _liveAgentSteps = MutableStateFlow<List<AgentStep>>(emptyList())
    val liveAgentSteps: StateFlow<List<AgentStep>> = _liveAgentSteps.asStateFlow()

    private val _importState = MutableStateFlow(ImportProgressUi())
    val importState: StateFlow<ImportProgressUi> = _importState.asStateFlow()

    private val _verifyingModelId = MutableStateFlow<String?>(null)
    val verifyingModelId: StateFlow<String?> = _verifyingModelId.asStateFlow()

    private val _sandboxState = MutableStateFlow(SandboxUiState())
    val sandboxState: StateFlow<SandboxUiState> = _sandboxState.asStateFlow()

    private val _snackMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackMessages: SharedFlow<String> = _snackMessages.asSharedFlow()

    private var activeGenerationJob: Job? = null

    init {
        viewModelScope.launch {
            repository.ensureDefaultPolicies()
            val sid = repository.ensureDefaultSession(null)
            _activeSessionId.value = sid
            refreshWorkspaceFiles()
            reinspectLegacyModelsIfNeeded()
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

    fun setChatMode(mode: ChatMode) {
        _chatMode.value = mode
    }

    fun selectSession(sessionId: String) {
        _activeSessionId.value = sessionId
    }

    fun createNewSession() {
        viewModelScope.launch {
            val count = sessions.value.size + 1
            val id = repository.createNewSession(
                title = "جلسة #$count",
                modelId = runtimeState.value.activeModelId,
                isAgentMode = _chatMode.value == ChatMode.AUTONOMOUS_AGENT
            )
            _activeSessionId.value = id
            _liveAgentSteps.value = emptyList()
        }
    }

    fun clearActiveChat() {
        viewModelScope.launch {
            repository.clearSessionMessages(_activeSessionId.value)
            _liveAgentSteps.value = emptyList()
            _snackMessages.tryEmit("تم مسح سجل المحادثة الحالية.")
        }
    }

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
                    if (runtimeState.value.nativeAvailability == NativeEngineAvailability.AVAILABLE &&
                        result.model.compatibilityStatus == CompatibilityStatus.PENDING_VERIFICATION
                    ) {
                        _snackMessages.tryEmit("تم نسخ ${result.model.displayName}؛ جاري اختبار التحميل وتوليد النص...")
                        verifyModel(result.model)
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
        if (_verifyingModelId.value != null) return
        viewModelScope.launch {
            _verifyingModelId.value = model.id
            val currentSettings = settings.value
            val result = engineManager.verifyModelCompatibility(
                model = model,
                contextTokens = currentSettings.contextTokens,
                threadCount = currentSettings.threadCount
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
        viewModelScope.launch {
            val currentSettings = settings.value
            val result = engineManager.loadOrSwitchModel(
                model = model,
                contextTokens = currentSettings.contextTokens,
                threadCount = currentSettings.threadCount
            )
            result.onSuccess {
                settingsStore.updateLastActiveModelId(model.id)
                _snackMessages.tryEmit("تم تشغيل النموذج والتحقق منه: ${model.displayName}")
            }.onFailure { err ->
                _snackMessages.tryEmit(err.message ?: "تعذر تشغيل النموذج.")
            }
        }
    }

    fun unloadCurrentModel() {
        viewModelScope.launch {
            engineManager.unloadCurrentModel()
            _snackMessages.tryEmit("تم إيقاف النموذج وتحرير الذاكرة.")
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

    fun sendPrompt(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty() || _isBusy.value) return

        activeGenerationJob = viewModelScope.launch {
            val sessionId = _activeSessionId.value
            repository.appendMessage(sessionId, MessageRole.USER, text)
            _isBusy.value = true
            _streamingDraft.value = ""
            _liveAgentSteps.value = emptyList()

            val currentSettings = settings.value

            try {
                if (_chatMode.value == ChatMode.DIRECT_CHAT) {
                    val memories = if (currentSettings.autoInjectMemory) {
                        repository.searchRelevantMemories(text, limit = 4)
                    } else emptyList()
                    val sysPrompt = orchestrator.buildSystemPrompt(memories, agentMode = false)
                    val history = repository.getRecentMessages(sessionId, limit = 10)
                        .filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT }
                        .map {
                            PromptMessage(
                                role = if (it.role == MessageRole.USER) "user" else "assistant",
                                content = it.content
                            )
                        }

                    var finishedTps = 0f
                    var failedReason: String? = null
                    engineManager.streamCompletion(
                        systemPrompt = sysPrompt,
                        messages = history,
                        temperature = currentSettings.temperature
                    ).collect { ev ->
                        when (ev) {
                            is EngineStreamEvent.Token -> _streamingDraft.update { it + ev.text }
                            is EngineStreamEvent.Finished -> finishedTps = ev.tokensPerSecond
                            is EngineStreamEvent.Failed -> failedReason = ev.reason
                        }
                    }

                    val finalAnswer = _streamingDraft.value.trim()
                    if (failedReason != null) {
                        repository.appendMessage(sessionId, MessageRole.SYSTEM_NOTICE, failedReason.orEmpty())
                    } else if (finalAnswer.isNotEmpty()) {
                        repository.appendMessage(
                            sessionId = sessionId,
                            role = MessageRole.ASSISTANT,
                            content = finalAnswer,
                            tokensPerSecond = finishedTps
                        )
                    }
                } else {
                    orchestrator.runAutonomousTask(
                        sessionId = sessionId,
                        goal = text,
                        maxSteps = currentSettings.maxAgentSteps,
                        temperature = currentSettings.temperature,
                        autoInjectMemory = currentSettings.autoInjectMemory
                    ).collect { ev ->
                        when (ev) {
                            is AgentExecutionEvent.RunStarted -> Unit
                            is AgentExecutionEvent.TokenDelta -> _streamingDraft.update { it + ev.text }
                            is AgentExecutionEvent.StepUpdated -> {
                                _streamingDraft.value = ""
                                _liveAgentSteps.update { it + ev.step }
                                refreshWorkspaceFiles()
                            }
                            is AgentExecutionEvent.Completed -> _streamingDraft.value = ""
                            is AgentExecutionEvent.Failed -> {
                                _streamingDraft.value = ""
                                repository.appendMessage(sessionId, MessageRole.SYSTEM_NOTICE, ev.reason)
                            }
                        }
                    }
                }
            } finally {
                _streamingDraft.value = ""
                _isBusy.value = false
                refreshWorkspaceFiles()
            }
        }
    }

    fun stopActiveExecution() {
        engineManager.abortActiveGeneration()
        activeGenerationJob?.cancel()
        _isBusy.value = false
        _streamingDraft.value = ""
    }

    fun resolvePendingPermission(decision: PermissionDecision) {
        gatekeeper.resolvePendingRequest(decision)
    }

    fun resetSessionApprovals() {
        gatekeeper.resetSessionApprovals()
        _snackMessages.tryEmit("تمت إعادة تعيين أذونات الجلسة المؤقتة.")
    }

    // --- Sandbox Tools (User-callable directly) ---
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
            refreshWorkspaceFiles()
        }
    }

    fun updateShellInput(cmd: String) {
        _sandboxState.update { it.copy(shellInput = cmd) }
    }

    fun runShellCommand() {
        val cmd = _sandboxState.value.shellInput.trim()
        if (cmd.isEmpty()) return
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
                bypassGatekeeperForDirectUserAction = !toolManager.shellTool.isMutatingCommand(cmd)
            )
            val reply = if (result.success) result.output else "خطأ: ${result.errorMessage.orEmpty()}"
            _sandboxState.update {
                it.copy(shellHistory = (it.shellHistory + reply).takeLast(60))
            }
            refreshWorkspaceFiles()
        }
    }

    fun refreshWorkspaceFiles() {
        viewModelScope.launch {
            val files = toolManager.fileTool.listFiles()
            _sandboxState.update { it.copy(workspaceFiles = files) }
        }
    }

    fun openWorkspaceFile(relativePath: String) {
        viewModelScope.launch {
            runCatching { toolManager.fileTool.readFile(relativePath) }
                .onSuccess { content ->
                    _sandboxState.update {
                        it.copy(selectedFileName = relativePath, selectedFileContent = content)
                    }
                }
                .onFailure { err ->
                    _snackMessages.tryEmit(err.message ?: "تعذر قراءة الملف.")
                }
        }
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
            refreshWorkspaceFiles()
            openWorkspaceFile(relativePath)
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
                        it.copy(selectedFileName = null, selectedFileContent = "")
                    } else it
                }
                _snackMessages.tryEmit(res.output)
            } else {
                _snackMessages.tryEmit(res.errorMessage.orEmpty())
            }
            refreshWorkspaceFiles()
        }
    }

    fun clearWorkspace() {
        viewModelScope.launch {
            val count = toolManager.fileTool.clearWorkspace()
            _sandboxState.update { it.copy(selectedFileName = null, selectedFileContent = "") }
            refreshWorkspaceFiles()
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

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AgentEnvironmentViewModel(container) as T
        }
    }
}
