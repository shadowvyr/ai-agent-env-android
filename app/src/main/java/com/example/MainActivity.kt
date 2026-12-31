package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.core.model.EnginePhase
import com.example.ui.AgentEnvironmentViewModel
import com.example.ui.components.ActiveModelStatusDialog
import com.example.ui.components.AgentDrawerSheetContent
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
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appContainer = (application as AiAgentApplication).appContainer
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
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()

    var showModelStatusDialog by rememberSaveable { mutableStateOf(false) }
    var notificationPermissionAsked by rememberSaveable { mutableStateOf(false) }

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
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val streamingDraft by viewModel.streamingDraft.collectAsStateWithLifecycle()
    val isModelThinking by viewModel.isModelThinking.collectAsStateWithLifecycle()
    val liveAgentSteps by viewModel.liveAgentSteps.collectAsStateWithLifecycle()
    val agentTelemetry by viewModel.agentTelemetry.collectAsStateWithLifecycle()
    val lastProducedFiles by viewModel.lastProducedFiles.collectAsStateWithLifecycle()
    val pendingAttachments by viewModel.pendingAttachments.collectAsStateWithLifecycle()
    val previewedFile by viewModel.previewedFile.collectAsStateWithLifecycle()
    val importState by viewModel.importState.collectAsStateWithLifecycle()
    val verifyingModelId by viewModel.verifyingModelId.collectAsStateWithLifecycle()
    val sandboxState by viewModel.sandboxState.collectAsStateWithLifecycle()
    val pendingPermission by viewModel.pendingPermission.collectAsStateWithLifecycle()

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Model continues running cleanly regardless of notification permission decision
    }

    LaunchedEffect(runtimeState.phase) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !notificationPermissionAsked &&
            (runtimeState.phase == EnginePhase.LOADING || runtimeState.phase == EnginePhase.READY)
        ) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            notificationPermissionAsked = true
            if (!granted) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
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

    fun isRouteActive(route: Any): Boolean = currentDestination?.hasRoute(route::class) == true

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val permanentDrawer = maxWidth >= 920.dp

        val drawerContent: @Composable () -> Unit = {
            AgentDrawerSheetContent(
                sessions = sessions,
                projects = sandboxState.projects,
                taskRuns = taskRuns,
                activeSessionId = activeSessionId,
                activeProject = sandboxState.activeProject,
                activeModelName = runtimeState.activeModelName,
                currentRouteCheck = ::isRouteActive,
                onNewSession = viewModel::createNewSession,
                onSelectSession = viewModel::selectSession,
                onRenameSession = viewModel::renameSession,
                onDeleteSession = viewModel::deleteSession,
                onSelectProject = viewModel::selectProject,
                onNavigateRoute = ::navigateTo,
                onCloseDrawer = {
                    if (!permanentDrawer) {
                        coroutineScope.launch { drawerState.close() }
                    }
                }
            )
        }

        val appScaffold: @Composable () -> Unit = {
            Scaffold(
                // safeDrawing already includes the IME inset. Consume it here so each
                // screen applies imePadding() exactly once — otherwise the keyboard
                // height is added twice and the whole UI jumps up by ~2x keyboard height.
                contentWindowInsets = WindowInsets.safeDrawing,
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    CenterAlignedTopAppBar(
                        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background
                        ),
                        navigationIcon = {
                            if (!permanentDrawer) {
                                IconButton(
                                    onClick = { coroutineScope.launch { drawerState.open() } },
                                    modifier = Modifier.testTag("open_drawer_button")
                                ) {
                                    Icon(Icons.Default.Menu, contentDescription = "القائمة")
                                }
                            }
                        },
                        title = {
                            val isModelLoaded = runtimeState.activeModelId != null &&
                                (runtimeState.phase == EnginePhase.READY || runtimeState.phase == EnginePhase.GENERATING)
                            val dotColor = when {
                                isModelLoaded -> MaterialTheme.colorScheme.primary
                                runtimeState.phase == EnginePhase.LOADING -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            }
                            Surface(
                                onClick = { showModelStatusDialog = true },
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                                modifier = Modifier.testTag("active_model_pill_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(dotColor)
                                    )
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = runtimeState.activeModelName ?: "اختر نموذجاً",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 180.dp)
                                        )
                                        if (isModelLoaded && (runtimeState.lastTokensPerSecond > 0f || runtimeState.processRamMb > 0L)) {
                                            val metaLine = buildList {
                                                if (runtimeState.lastTokensPerSecond > 0f) {
                                                    add("${"%.1f".format(runtimeState.lastTokensPerSecond)} t/s")
                                                }
                                                if (runtimeState.processRamMb > 0L) {
                                                    add("${runtimeState.processRamMb} MB")
                                                }
                                            }.joinToString(" • ")
                                            Text(
                                                text = metaLine,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = {
                                    viewModel.createNewSession()
                                    navigateTo(WorkspaceRoute)
                                },
                                modifier = Modifier.testTag("topbar_new_chat_button")
                            ) {
                                Icon(Icons.Default.AddComment, contentDescription = "محادثة جديدة")
                            }
                        }
                    )
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding),
                    contentAlignment = Alignment.TopCenter
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = WorkspaceRoute,
                        modifier = Modifier
                            .widthIn(max = 880.dp)
                            .fillMaxSize()
                    ) {
                        composable<WorkspaceRoute> {
                            WorkspaceScreen(
                                runtimeState = runtimeState,
                                activeProject = sandboxState.activeProject,
                                projects = sandboxState.projects,
                                messages = messages,
                                liveAgentSteps = liveAgentSteps,
                                agentTelemetry = agentTelemetry,
                                lastProducedFiles = lastProducedFiles,
                                pendingAttachments = pendingAttachments,
                                previewedFile = previewedFile,
                                streamingDraft = streamingDraft,
                                isModelThinking = isModelThinking,
                                isBusy = isBusy,
                                resolveWorkspaceFile = viewModel::resolveWorkspaceFile,
                                onAttachUri = viewModel::attachUri,
                                onRemoveAttachment = viewModel::removePendingAttachment,
                                onOpenFilePreview = viewModel::openFilePreview,
                                onPreviewContentChange = viewModel::updatePreviewedFileContent,
                                onSavePreviewedFile = viewModel::savePreviewedFile,
                                onRunPreviewedPython = viewModel::runPreviewedPythonFile,
                                onCloseFilePreview = viewModel::closeFilePreview,
                                onOpenFileInIde = { relPath ->
                                    viewModel.openWorkspaceFile(relPath)
                                    navigateTo(ToolsRoute)
                                },
                                onSelectProject = viewModel::selectProject,
                                onClearChat = viewModel::clearActiveChat,
                                onSendPrompt = viewModel::sendPrompt,
                                onStopExecution = viewModel::stopActiveExecution,
                                onNavigateToModels = { navigateTo(ModelsRoute) },
                                onNavigateToTools = { navigateTo(ToolsRoute) }
                            )
                        }
                        composable<ModelsRoute> {
                            ModelsScreen(
                                models = models,
                                runtimeState = runtimeState,
                                configuredContextTokens = settings.contextTokens,
                                kvCacheQuantizedQ8 = settings.kvCacheQuantizedQ8,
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
                                onCreateProject = viewModel::createProject,
                                onSelectProject = viewModel::selectProject,
                                onDeleteProject = viewModel::deleteProject,
                                onCreateFolder = viewModel::createWorkspaceFolder,
                                onRefreshFiles = viewModel::refreshWorkspaceAndProjects,
                                onOpenFile = viewModel::openWorkspaceFile,
                                onEditorContentChange = viewModel::updateEditorContent,
                                onSaveActiveEditorFile = viewModel::saveActiveEditorFile,
                                onRunEditorPythonFile = viewModel::runEditorPythonFile,
                                onSaveNewFile = viewModel::saveWorkspaceFile,
                                onDeleteFile = viewModel::deleteWorkspaceFile,
                                onPythonCodeChange = viewModel::updatePythonCode,
                                onRunPython = viewModel::runPythonScript,
                                onTestPatternChange = viewModel::updateTestPattern,
                                onRunTests = viewModel::runProjectTests,
                                onSearchQueryChange = viewModel::updateSearchQuery,
                                onRunProjectSearch = viewModel::runProjectSearch,
                                onShellInputChange = viewModel::updateShellInput,
                                onRunShell = viewModel::runShellCommand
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
                                runtimeState = runtimeState,
                                onUpdateToolPolicy = viewModel::updateToolPolicy,
                                onResetSessionApprovals = viewModel::resetSessionApprovals,
                                onClearWorkspace = viewModel::clearWorkspace,
                                onUpdateContextTokens = viewModel::updateContextTokens,
                                onUpdateThreadCount = viewModel::updateThreadCount,
                                onUpdateFlashAttention = viewModel::updateFlashAttentionEnabled,
                                onUpdateKvCacheQ8 = viewModel::updateKvCacheQuantizedQ8,
                                onUpdateGpuAcceleration = viewModel::updateGpuAccelerationEnabled,
                                onUpdateGpuOffloadLayers = viewModel::updateGpuOffloadLayers,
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

        if (permanentDrawer) {
            PermanentNavigationDrawer(drawerContent = drawerContent) {
                appScaffold()
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = drawerContent
            ) {
                appScaffold()
            }
        }
    }

    if (showModelStatusDialog) {
        ActiveModelStatusDialog(
            runtimeState = runtimeState,
            onUnloadModel = viewModel::unloadCurrentModel,
            onOpenModelsLibrary = { navigateTo(ModelsRoute) },
            onDismiss = { showModelStatusDialog = false }
        )
    }

    pendingPermission?.let { req ->
        PermissionApprovalDialog(
            request = req,
            onDecision = viewModel::resolvePendingPermission
        )
    }
}
