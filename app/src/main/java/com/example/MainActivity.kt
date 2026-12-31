package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.di.AppContainer
import com.example.ui.AgentEnvironmentViewModel
import com.example.ui.components.PermissionApprovalDialog
import com.example.ui.navigation.MemoryRoute
import com.example.ui.navigation.ModelsRoute
import com.example.ui.navigation.SecurityRoute
import com.example.ui.navigation.ToolsRoute
import com.example.ui.navigation.WorkspaceRoute
import com.example.ui.screens.MemoryAndLogsScreen
import com.example.ui.screens.ModelsScreen
import com.example.ui.screens.SecurityPolicyScreen
import com.example.ui.screens.ToolsSandboxScreen
import com.example.ui.screens.WorkspaceScreen
import com.example.ui.theme.AiAgentEnvironmentTheme

private data class TopNavItem<T : Any>(
    val route: T,
    val label: String,
    val icon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {
    private val appContainer by lazy { AppContainer(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: AgentEnvironmentViewModel = viewModel(
                factory = AgentEnvironmentViewModel.Factory(appContainer)
            )
            val settings by viewModel.settings.collectAsStateWithLifecycle()

            AiAgentEnvironmentTheme(darkTheme = settings.darkThemeEnabled) {
                AgentEnvironmentAppShell(viewModel = viewModel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentEnvironmentAppShell(viewModel: AgentEnvironmentViewModel) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val models by viewModel.models.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val activeSessionId by viewModel.activeSessionId.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val taskRuns by viewModel.taskRuns.collectAsStateWithLifecycle()
    val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val policies by viewModel.policies.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val runtimeState by viewModel.runtimeState.collectAsStateWithLifecycle()
    val chatMode by viewModel.chatMode.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val streamingDraft by viewModel.streamingDraft.collectAsStateWithLifecycle()
    val liveAgentSteps by viewModel.liveAgentSteps.collectAsStateWithLifecycle()
    val importState by viewModel.importState.collectAsStateWithLifecycle()
    val verifyingModelId by viewModel.verifyingModelId.collectAsStateWithLifecycle()
    val sandboxState by viewModel.sandboxState.collectAsStateWithLifecycle()
    val pendingPermission by viewModel.pendingPermission.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.snackMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val navItems = remember {
        listOf(
            TopNavItem(WorkspaceRoute, "الوكيل", Icons.Default.Chat, "nav_workspace"),
            TopNavItem(ModelsRoute, "النماذج", Icons.Default.Memory, "nav_models"),
            TopNavItem(ToolsRoute, "الأدوات", Icons.Default.Build, "nav_tools"),
            TopNavItem(MemoryRoute, "الذاكرة", Icons.Default.History, "nav_memory"),
            TopNavItem(SecurityRoute, "الأمان", Icons.Default.Security, "nav_security")
        )
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    fun navigateTo(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 840.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = "AI Agent Environment",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        navItems.forEach { item ->
                            val selected = currentDestination?.hasRoute(item.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = { Icon(item.icon, contentDescription = item.label) },
                                label = { Text(item.label) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(modifier = Modifier.fillMaxHeight()) {
                        navItems.forEach { item ->
                            val selected = currentDestination?.hasRoute(item.route::class) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = { Icon(item.icon, contentDescription = item.label) },
                                label = { Text(item.label) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = WorkspaceRoute,
                        modifier = Modifier
                            .widthIn(max = 960.dp)
                            .fillMaxSize()
                    ) {
                        composable<WorkspaceRoute> {
                            WorkspaceScreen(
                                runtimeState = runtimeState,
                                chatMode = chatMode,
                                sessions = sessions,
                                activeSessionId = activeSessionId,
                                messages = messages,
                                liveAgentSteps = liveAgentSteps,
                                streamingDraft = streamingDraft,
                                isBusy = isBusy,
                                onModeChange = viewModel::setChatMode,
                                onSelectSession = viewModel::selectSession,
                                onNewSession = viewModel::createNewSession,
                                onClearChat = viewModel::clearActiveChat,
                                onSendPrompt = viewModel::sendPrompt,
                                onStopExecution = viewModel::stopActiveExecution,
                                onNavigateToModels = { navigateTo(ModelsRoute) }
                            )
                        }
                        composable<ModelsRoute> {
                            ModelsScreen(
                                models = models,
                                runtimeState = runtimeState,
                                configuredContextTokens = settings.contextTokens,
                                verifyingModelId = verifyingModelId,
                                importState = importState,
                                onImportModelUri = viewModel::importGgufModel,
                                onVerifyModel = viewModel::verifyModel,
                                onLoadOrSwitchModel = viewModel::loadOrSwitchModel,
                                onUnloadModel = viewModel::unloadCurrentModel,
                                onDeleteModel = viewModel::deleteModel,
                                onRefreshMemory = viewModel::refreshDeviceMemory
                            )
                        }
                        composable<ToolsRoute> {
                            ToolsSandboxScreen(
                                sandboxState = sandboxState,
                                onPythonCodeChange = viewModel::updatePythonCode,
                                onRunPython = viewModel::runPythonScript,
                                onShellInputChange = viewModel::updateShellInput,
                                onRunShell = viewModel::runShellCommand,
                                onRefreshFiles = viewModel::refreshWorkspaceFiles,
                                onOpenFile = viewModel::openWorkspaceFile,
                                onSaveFile = viewModel::saveWorkspaceFile,
                                onDeleteFile = viewModel::deleteWorkspaceFile
                            )
                        }
                        composable<MemoryRoute> {
                            MemoryAndLogsScreen(
                                memories = memories,
                                taskRuns = taskRuns,
                                auditLogs = auditLogs,
                                onAddMemory = viewModel::addMemory,
                                onDeleteMemory = viewModel::deleteMemory,
                                onClearAuditLogs = viewModel::clearAuditLogs
                            )
                        }
                        composable<SecurityRoute> {
                            SecurityPolicyScreen(
                                policies = policies,
                                settings = settings,
                                onUpdateToolPolicy = viewModel::updateToolPolicy,
                                onResetSessionApprovals = viewModel::resetSessionApprovals,
                                onClearWorkspace = viewModel::clearWorkspace,
                                onUpdateContextTokens = viewModel::updateContextTokens,
                                onUpdateThreadCount = viewModel::updateThreadCount,
                                onUpdateTemperature = viewModel::updateTemperature,
                                onUpdateMaxSteps = viewModel::updateMaxAgentSteps,
                                onUpdateAutoInjectMemory = viewModel::updateAutoInjectMemory,
                                onUpdateDarkTheme = viewModel::updateDarkTheme
                            )
                        }
                    }
                }
            }
        }
    }

    pendingPermission?.let { req ->
        PermissionApprovalDialog(
            request = req,
            onDecision = viewModel::resolvePendingPermission
        )
    }
}
