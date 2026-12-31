package com.example.di

import android.content.Context
import com.example.agent.AgentOrchestrator
import com.example.core.database.AgentDatabase
import com.example.core.database.AgentRepository
import com.example.core.database.SettingsPreferencesStore
import com.example.engine.LlamaEngineManager
import com.example.engine.ModelImportManager
import com.example.security.PermissionGatekeeper
import com.example.tools.AttachmentIntakeManager
import com.example.tools.PythonExecutionTool
import com.example.tools.RestrictedShellTool
import com.example.tools.ToolManager
import com.example.tools.WorkspaceFileTool

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: AgentDatabase by lazy { AgentDatabase.build(appContext) }
    val repository: AgentRepository by lazy { AgentRepository(database) }
    val settingsStore: SettingsPreferencesStore by lazy { SettingsPreferencesStore(appContext) }
    val gatekeeper: PermissionGatekeeper by lazy { PermissionGatekeeper(repository) }

    val modelImportManager: ModelImportManager by lazy { ModelImportManager(appContext) }
    val engineManager: LlamaEngineManager by lazy { LlamaEngineManager(appContext, repository) }

    val fileTool: WorkspaceFileTool by lazy { WorkspaceFileTool(appContext) }
    val attachmentIntakeManager: AttachmentIntakeManager by lazy {
        AttachmentIntakeManager(appContext, fileTool)
    }
    val pythonTool: PythonExecutionTool by lazy {
        PythonExecutionTool(appContext) { fileTool.activeWorkingDir }
    }
    val shellTool: RestrictedShellTool by lazy { RestrictedShellTool(fileTool) }
    val toolManager: ToolManager by lazy {
        ToolManager(
            repository = repository,
            gatekeeper = gatekeeper,
            fileTool = fileTool,
            pythonTool = pythonTool,
            shellTool = shellTool
        )
    }

    val agentOrchestrator: AgentOrchestrator by lazy {
        AgentOrchestrator(
            repository = repository,
            engineManager = engineManager,
            toolManager = toolManager
        )
    }
}
