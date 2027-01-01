package com.example.di

import android.content.Context
import com.example.agent.AgentOrchestrator
import com.example.core.database.AgentDatabase
import com.example.core.database.AgentRepository
import com.example.core.database.SettingsPreferencesStore
import com.example.engine.LlamaEngineManager
import com.example.engine.ModelImportManager
import com.example.engine.ThermalMonitor
import com.example.security.PermissionGatekeeper
import com.example.skills.SkillExecutor
import com.example.skills.SkillRepository
import com.example.tools.AttachmentIntakeManager
import com.example.tools.PythonExecutionTool
import com.example.tools.RestrictedShellTool
import com.example.tools.ToolManager
import com.example.tools.WebTools
import com.example.tools.WebViewJsExtractor
import com.example.tools.WorkspaceFileTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val containerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: AgentDatabase by lazy { AgentDatabase.build(appContext) }
    val repository: AgentRepository by lazy { AgentRepository(database) }
    val settingsStore: SettingsPreferencesStore by lazy { SettingsPreferencesStore(appContext) }
    val gatekeeper: PermissionGatekeeper by lazy { PermissionGatekeeper(repository) }

    private val webToolsLazy: Lazy<WebTools> = lazy {
        WebTools(
            fileTool = fileTool,
            isInternetEnabled = { internetEnabledFlag.get() }
        )
    }
    val webTools: WebTools get() = webToolsLazy.value

    private val webViewExtractorLazy: Lazy<WebViewJsExtractor> = lazy {
        WebViewJsExtractor(
            context = appContext,
            isInternetEnabled = { internetEnabledFlag.get() }
        )
    }
    val webViewExtractor: WebViewJsExtractor get() = webViewExtractorLazy.value

    val internetEnabledFlag: AtomicBoolean = AtomicBoolean(true).also { flag ->
        runCatching {
            val initial = runBlocking { settingsStore.settings.first().internetEnabled }
            flag.set(initial)
        }
        containerScope.launch {
            settingsStore.settings.collect { settings ->
                val enabled = settings.internetEnabled
                flag.set(enabled)
                if (!enabled) {
                    if (webToolsLazy.isInitialized()) webToolsLazy.value.stopActiveRequest()
                    if (webViewExtractorLazy.isInitialized()) webViewExtractorLazy.value.stopActiveLoad()
                }
            }
        }
    }

    fun setInternetEnabledImmediate(enabled: Boolean) {
        internetEnabledFlag.set(enabled)
        if (!enabled) {
            stopActiveWebOperations()
        }
    }

    fun stopActiveWebOperations() {
        if (webToolsLazy.isInitialized()) webToolsLazy.value.stopActiveRequest()
        if (webViewExtractorLazy.isInitialized()) webViewExtractorLazy.value.stopActiveLoad()
    }

    val modelImportManager: ModelImportManager by lazy { ModelImportManager(appContext) }
    val thermalMonitor: ThermalMonitor by lazy { ThermalMonitor(appContext) }
    val engineManager: LlamaEngineManager by lazy { LlamaEngineManager(appContext, repository, thermalMonitor) }

    val fileTool: WorkspaceFileTool by lazy { WorkspaceFileTool(appContext) }
    val attachmentIntakeManager: AttachmentIntakeManager by lazy {
        AttachmentIntakeManager(appContext, fileTool)
    }
    val pythonTool: PythonExecutionTool by lazy {
        PythonExecutionTool(appContext) { fileTool.activeWorkingDir }
    }
    val shellTool: RestrictedShellTool by lazy {
        RestrictedShellTool(
            fileTool = fileTool,
            sandboxTempDir = File(appContext.cacheDir, "shell_tmp").apply { mkdirs() }
        )
    }
    val toolManager: ToolManager by lazy {
        ToolManager(
            repository = repository,
            gatekeeper = gatekeeper,
            fileTool = fileTool,
            pythonTool = pythonTool,
            shellTool = shellTool,
            webTools = webTools,
            webViewExtractor = webViewExtractor
        )
    }

    val skillRepository: SkillRepository by lazy { SkillRepository(appContext) }
    val skillExecutor: SkillExecutor by lazy { SkillExecutor(repository, toolManager) }

    val agentOrchestrator: AgentOrchestrator by lazy {
        AgentOrchestrator(
            repository = repository,
            engineManager = engineManager,
            toolManager = toolManager,
            skillRepository = skillRepository,
            skillExecutor = skillExecutor
        )
    }

    val agentEvalRunner: com.example.eval.AgentEvalRunner by lazy {
        com.example.eval.AgentEvalRunner(
            engineManager = engineManager,
            orchestrator = agentOrchestrator,
            skillRepository = skillRepository,
            skillExecutor = skillExecutor,
            toolManager = toolManager
        )
    }
}
