package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.database.AgentTaskRunEntity
import com.example.core.database.ChatMessageEntity
import com.example.core.model.AgentLiveTelemetry
import com.example.core.model.AgentStep
import com.example.core.model.EngineRuntimeState
import com.example.core.model.MessageRole
import com.example.core.model.WorkspaceAttachment
import com.example.engine.ThinkTagStreamFilter
import com.example.skills.SkillDefinition
import com.example.skills.SkillExecutionCardData
import com.example.tools.ProjectSummary
import com.example.ui.PreviewedFileState
import com.example.ui.components.AgentActivityBottomSheet
import com.example.ui.components.AgentActivityTriggerBar
import com.example.ui.components.FilePreviewBottomSheet
import com.example.ui.components.FormattedAssistantMessage
import com.example.ui.components.ProducedFilesCard
import com.example.ui.components.SkillExecutionResultCard
import com.example.ui.components.SkillsPickerBottomSheet
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import java.io.File

private val workspaceJson = Json { ignoreUnknownKeys = true }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkspaceScreen(
    runtimeState: EngineRuntimeState,
    activeProject: String,
    projects: List<ProjectSummary>,
    messages: List<ChatMessageEntity>,
    liveAgentSteps: List<AgentStep>,
    agentTelemetry: AgentLiveTelemetry?,
    lastProducedFiles: List<String>,
    pendingAttachments: List<WorkspaceAttachment>,
    previewedFile: PreviewedFileState?,
    streamingDraft: String,
    isModelThinking: Boolean,
    isBusy: Boolean,
    isBenchmarkRunning: Boolean = false,
    resolveWorkspaceFile: (String) -> File,
    onAttachUri: (Uri, Boolean) -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onOpenFilePreview: (String) -> Unit,
    onPreviewContentChange: (String) -> Unit,
    onSavePreviewedFile: () -> Unit,
    onRunPreviewedPython: () -> Unit,
    onCloseFilePreview: () -> Unit,
    onOpenFileInIde: (String) -> Unit,
    onSelectProject: (String) -> Unit,
    onClearChat: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onStopExecution: () -> Unit,
    onPauseExecution: () -> Unit = {},
    onResumePausedTask: (String) -> Unit = {},
    pausedTask: AgentTaskRunEntity? = null,
    onNavigateToModels: () -> Unit,
    onNavigateToTools: () -> Unit,
    onNavigateToBenchmark: () -> Unit = {},
    skills: List<SkillDefinition> = emptyList(),
    selectedSkillId: String? = null,
    onSelectSkill: (String?) -> Unit = {},
    onNavigateToSkills: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    var showProjectPicker by rememberSaveable { mutableStateOf(false) }
    var showPlusMenu by remember { mutableStateOf(false) }
    var showActivitySheet by rememberSaveable { mutableStateOf(false) }
    var showSkillsPicker by rememberSaveable { mutableStateOf(false) }
    val selectedSkill = remember(skills, selectedSkillId) {
        skills.firstOrNull { it.id == selectedSkillId && it.enabled }
    }

    val listState = rememberLazyListState()
    val visibleMessages = remember(messages) {
        messages.filter { it.role != MessageRole.TOOL }
    }

    var lastMessageCount by remember { mutableStateOf(0) }
    var pinnedToBottom by remember { mutableStateOf(true) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachUri(uri, true)
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onAttachUri(uri, false)
    }

    val showStreamingBlock = isBusy || streamingDraft.isNotEmpty() || isModelThinking
    val hasRealTelemetry = agentTelemetry != null &&
        (agentTelemetry.planSteps.isNotEmpty() || liveAgentSteps.isNotEmpty() || agentTelemetry.isPaused)

    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            if (total == 0) true else {
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= total - 1
            }
        }.collect { atBottom ->
            if (listState.isScrollInProgress || isBusy) {
                pinnedToBottom = atBottom
            }
        }
    }

    LaunchedEffect(visibleMessages.size, liveAgentSteps.size, hasRealTelemetry) {
        val extra = (if (hasRealTelemetry) 1 else 0) + (if (showStreamingBlock) 1 else 0)
        val total = visibleMessages.size + extra
        val isNewMessage = visibleMessages.size > lastMessageCount
        lastMessageCount = visibleMessages.size
        if (total > 0 && (isNewMessage || pinnedToBottom)) {
            listState.scrollToItem((total - 1).coerceAtLeast(0))
        }
    }

    LaunchedEffect(isBusy, streamingDraft.length) {
        if (!isBusy || !pinnedToBottom) return@LaunchedEffect
        delay(120L)
        val extra = (if (hasRealTelemetry) 1 else 0) + 1
        val total = visibleMessages.size + extra
        if (total > 0 && !listState.isScrollInProgress) {
            runCatching { listState.scrollBy(240f) }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            // IME inset is consumed exactly once (see MainActivity): the Scaffold
            // already consumed safeDrawing, so this only adds the keyboard height.
            .imePadding()
            .padding(horizontal = 18.dp)
    ) {
        Box(modifier = Modifier.weight(1f)) {
            if (visibleMessages.isEmpty() && !hasRealTelemetry && !showStreamingBlock) {
                AgentEmptyHome(
                    runtimeState = runtimeState,
                    onPickStarter = { sample -> inputText = sample },
                    onNavigateToModels = onNavigateToModels,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 20.dp)
                ) {
                    items(visibleMessages, key = { it.id }) { msg ->
                        EditorialMessageItem(
                            msg = msg,
                            resolveWorkspaceFile = resolveWorkspaceFile,
                            onOpenFilePreview = onOpenFilePreview
                        )
                    }

                    if (hasRealTelemetry && agentTelemetry != null) {
                        item(key = "live_agent_activity_${agentTelemetry.runId}") {
                            val resumeTargetId = agentTelemetry.runId ?: pausedTask?.id
                            AgentActivityTriggerBar(
                                telemetry = agentTelemetry,
                                isBusy = isBusy,
                                onOpenActivityPanel = { showActivitySheet = true },
                                onPause = onPauseExecution,
                                onResume = resumeTargetId?.let { id -> { onResumePausedTask(id) } }
                            )
                        }
                    }

                    if (showStreamingBlock) {
                        item(key = "streaming_assistant_turn") {
                            StreamingAssistantView(
                                streamingDraft = streamingDraft,
                                isModelThinking = isModelThinking
                            )
                        }
                    }
                }
            }
        }

        if (isBenchmarkRunning) {
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .testTag("chat_blocked_benchmark_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "قياس أداء النموذج قيد التشغيل — المحادثة معطّلة مؤقتاً.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onNavigateToBenchmark) {
                        Text("القياس")
                    }
                }
            }
        }

        if (!isBusy && pausedTask != null && !isBenchmarkRunning) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .testTag("paused_task_resume_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PauseCircleOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "مهمة متوقفة مؤقتاً (${pausedTask.currentStepIndex}/${pausedTask.maxSteps} • ${pausedTask.progressPercent}%)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = pausedTask.goal,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    FilledTonalButton(
                        onClick = { onResumePausedTask(pausedTask.id) },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("resume_paused_banner_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("استئناف")
                    }
                }
            }
        }

        // Large rounded pill composer (surface #F0EEE8 / #242424, borderless, + menu + Send/Stop)
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 12.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (selectedSkill != null || activeProject.isNotBlank() || pendingAttachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (selectedSkill != null) {
                            Surface(
                                onClick = { showSkillsPicker = true },
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("active_selected_skill_banner")
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Extension,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = selectedSkill.displayName,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    IconButton(
                                        onClick = { onSelectSkill(null) },
                                        modifier = Modifier.testTag("clear_selected_skill_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "إلغاء اختيار المهارة",
                                            modifier = Modifier.size(15.dp),
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                            }
                        }

                        if (activeProject.isNotBlank()) {
                            Surface(
                                onClick = { showProjectPicker = true },
                                color = MaterialTheme.colorScheme.background,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("composer_project_chip")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = activeProject,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        pendingAttachments.forEach { att ->
                            PendingAttachmentChip(
                                attachment = att,
                                file = resolveWorkspaceFile(att.workspaceRelativePath),
                                onRemove = { onRemoveAttachment(att.id) }
                            )
                        }
                    }
                }

                TextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    enabled = !isBenchmarkRunning,
                    placeholder = {
                        Text(
                            text = if (isBenchmarkRunning) {
                                "المحادثة معطّلة أثناء قياس الأداء..."
                            } else {
                                "اسأل أو اكتب مهمتك..."
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    maxLines = 6,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("prompt_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        Surface(
                            onClick = { showPlusMenu = true },
                            enabled = !isBenchmarkRunning,
                            color = MaterialTheme.colorScheme.background,
                            shape = CircleShape,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("attach_menu_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "المرفقات والمهارات",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showPlusMenu,
                            onDismissRequest = { showPlusMenu = false },
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            DropdownMenuItem(
                                text = { Text("اختيار مهارة") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Extension,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                modifier = Modifier.testTag("skills_picker_button"),
                                onClick = {
                                    showPlusMenu = false
                                    showSkillsPicker = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("إرفاق صورة") },
                                leadingIcon = { Icon(Icons.Default.Image, contentDescription = null) },
                                onClick = {
                                    showPlusMenu = false
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("إرفاق ملف أو شيفرة") },
                                leadingIcon = { Icon(Icons.Default.AttachFile, contentDescription = null) },
                                onClick = {
                                    showPlusMenu = false
                                    documentPickerLauncher.launch(arrayOf("*/*"))
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (activeProject.isBlank()) "تحديد المشروع"
                                        else "المشروع: $activeProject"
                                    )
                                },
                                leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                                onClick = {
                                    showPlusMenu = false
                                    showProjectPicker = true
                                }
                            )
                            if (visibleMessages.isNotEmpty() && !isBusy) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "مسح المحادثة الحالية",
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.DeleteSweep,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    modifier = Modifier.testTag("clear_chat_button"),
                                    onClick = {
                                        showPlusMenu = false
                                        onClearChat()
                                    }
                                )
                            }
                        }
                    }

                    AnimatedContent(
                        targetState = isBusy,
                        label = "send_stop_transition"
                    ) { busyNow ->
                        if (busyNow) {
                            Surface(
                                onClick = onStopExecution,
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("stop_generation_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Stop,
                                        contentDescription = "إيقاف التنفيذ",
                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        } else {
                            val canSend = !isBenchmarkRunning && (inputText.isNotBlank() || pendingAttachments.isNotEmpty())
                            Surface(
                                onClick = {
                                    if (canSend) {
                                        val toSend = inputText
                                        inputText = ""
                                        onSendPrompt(toSend)
                                    }
                                },
                                enabled = canSend,
                                color = if (canSend) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.background
                                },
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("send_prompt_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Send,
                                        contentDescription = "إرسال",
                                        tint = if (canSend) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showProjectPicker) {
        AlertDialog(
            onDismissRequest = { showProjectPicker = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("اختيار نطاق المشروع") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        onClick = {
                            onSelectProject("")
                            showProjectPicker = false
                        },
                        color = if (activeProject.isBlank()) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.background
                        },
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Text(
                            text = "مساحة العمل العامة (/agent_workspace)",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        )
                    }
                    projects.forEach { proj ->
                        Surface(
                            onClick = {
                                onSelectProject(proj.name)
                                showProjectPicker = false
                            },
                            color = if (activeProject == proj.name) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.background
                            },
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(proj.name, fontWeight = FontWeight.SemiBold)
                                Text("${proj.fileCount} ملف", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showProjectPicker = false
                    onNavigateToTools()
                }) {
                    Text("إدارة المشاريع")
                }
            },
            dismissButton = {
                TextButton(onClick = { showProjectPicker = false }) {
                    Text("إغلاق")
                }
            }
        )
    }

    if (showActivitySheet && agentTelemetry != null) {
        AgentActivityBottomSheet(
            telemetry = agentTelemetry,
            steps = liveAgentSteps,
            producedFiles = lastProducedFiles,
            isBusy = isBusy,
            onOpenFile = onOpenFilePreview,
            onDismiss = { showActivitySheet = false }
        )
    }

    if (previewedFile != null) {
        FilePreviewBottomSheet(
            fileState = previewedFile,
            resolvedFile = resolveWorkspaceFile(previewedFile.relativePath),
            onContentChange = onPreviewContentChange,
            onSave = onSavePreviewedFile,
            onRunPython = onRunPreviewedPython,
            onOpenInIde = onOpenFileInIde,
            onDismiss = onCloseFilePreview
        )
    }

    if (showSkillsPicker) {
        SkillsPickerBottomSheet(
            skills = skills,
            selectedSkillId = selectedSkillId,
            onSelectSkill = onSelectSkill,
            onManageSkills = onNavigateToSkills,
            onDismiss = { showSkillsPicker = false }
        )
    }
}

private data class StarterSuggestion(
    val text: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)

@Composable
private fun AgentEmptyHome(
    runtimeState: EngineRuntimeState,
    onPickStarter: (String) -> Unit,
    onNavigateToModels: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .padding(horizontal = 6.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(20.dp))

        Text(
            text = "كيف يمكنني مساعدتك اليوم؟",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onBackground
        )

        if (runtimeState.activeModelName == null) {
            Spacer(Modifier.height(10.dp))
            Surface(
                onClick = onNavigateToModels,
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("empty_go_models_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "اختر أو استورد نموذجاً للبدء",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Spacer(Modifier.height(28.dp))

        val starters = listOf(
            StarterSuggestion(
                text = "اشرح لي كيف تعمل نماذج اللغة الكبيرة محلياً",
                icon = Icons.Default.AutoAwesome
            ),
            StarterSuggestion(
                text = "أنشئ ملف hello.py يطبع جدول ضرب العدد 7",
                icon = Icons.Default.Code
            ),
            StarterSuggestion(
                text = "شغّل بايثون لحساب الأعداد الأولية حتى 50",
                icon = Icons.Default.Terminal
            ),
            StarterSuggestion(
                text = "اقرأ ملف hello.py ولخّص وظيفته باختصار",
                icon = Icons.Default.Description
            )
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            starters.forEach { item ->
                Surface(
                    onClick = { onPickStarter(item.text) },
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                        Text(
                            text = item.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun EditorialMessageItem(
    msg: ChatMessageEntity,
    resolveWorkspaceFile: (String) -> File,
    onOpenFilePreview: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val attachments = remember(msg.id, msg.attachmentsJson) {
        runCatching { workspaceJson.decodeFromString<List<WorkspaceAttachment>>(msg.attachmentsJson) }
            .getOrDefault(emptyList())
    }
    val producedFiles = remember(msg.id, msg.producedFilesJson) {
        runCatching { workspaceJson.decodeFromString<List<String>>(msg.producedFilesJson) }
            .getOrDefault(emptyList())
    }

    if (msg.role == MessageRole.USER) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (attachments.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    attachments.forEach { att ->
                        Surface(
                            onClick = { onOpenFilePreview(att.workspaceRelativePath) },
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            if (att.isImage) {
                                AsyncImage(
                                    model = resolveWorkspaceFile(att.workspaceRelativePath),
                                    contentDescription = att.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                )
                            } else {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(att.displayName, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(22.dp, 6.dp, 22.dp, 22.dp),
                modifier = Modifier.widthIn(max = 330.dp)
            ) {
                Text(
                    text = msg.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 13.dp)
                )
            }
        }
        return
    }

    if (msg.role == MessageRole.SYSTEM_NOTICE) {
        Surface(
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text(
                text = msg.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            )
        }
        return
    }

    val skillCardData = remember(msg.id, msg.toolName, msg.thoughtTrace) {
        if (msg.toolName?.startsWith("skill_card:") == true && !msg.thoughtTrace.isNullOrBlank()) {
            runCatching { workspaceJson.decodeFromString<SkillExecutionCardData>(msg.thoughtTrace) }.getOrNull()
        } else {
            null
        }
    }

    var copiedRecently by remember(msg.id) { mutableStateOf(false) }
    LaunchedEffect(copiedRecently) {
        if (copiedRecently) {
            delay(1500L)
            copiedRecently = false
        }
    }

    if (skillCardData != null) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SkillExecutionResultCard(
                card = skillCardData,
                onOpenFile = onOpenFilePreview
            )
            MessageFooterRow(
                copied = copiedRecently,
                onCopy = {
                    clipboard.setText(AnnotatedString(msg.content))
                    copiedRecently = true
                }
            )
        }
        return
    }

    // Assistant Response: Full-page width directly on background canvas (no bubble, no heavy border)
    val (cleanContent, extractedThought) = remember(msg.id, msg.content, msg.thoughtTrace) {
        val (visible, inlineThought) = ThinkTagStreamFilter.parseFinal(msg.content)
        val mergedThought = listOfNotNull(
            msg.thoughtTrace?.takeIf { it.isNotBlank() },
            inlineThought.takeIf { it.isNotBlank() }
        ).distinct().joinToString("\n")
        visible.ifBlank { msg.content } to mergedThought
    }
    var showThought by rememberSaveable(msg.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (extractedThought.isNotBlank()) {
            Surface(
                onClick = { showThought = !showThought },
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Psychology,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = if (showThought) "إخفاء التفكير" else "التفكير الداخلي",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Icon(
                        imageVector = if (showThought) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            AnimatedVisibility(visible = showThought) {
                Text(
                    text = extractedThought,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }

        FormattedAssistantMessage(content = cleanContent)

        if (producedFiles.isNotEmpty()) {
            ProducedFilesCard(
                files = producedFiles,
                onOpenFile = onOpenFilePreview
            )
        }

        MessageFooterRow(
            copied = copiedRecently,
            onCopy = {
                clipboard.setText(AnnotatedString(cleanContent))
                copiedRecently = true
            }
        )
    }
}

@Composable
private fun MessageFooterRow(
    copied: Boolean,
    onCopy: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onCopy,
            color = if (copied) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("copy_response_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                    contentDescription = "نسخ الرد",
                    modifier = Modifier.size(15.dp),
                    tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (copied) "تم النسخ" else "نسخ",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun StreamingAssistantView(
    streamingDraft: String,
    isModelThinking: Boolean
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
            Text(
                text = when {
                    isModelThinking -> "يفكّر..."
                    streamingDraft.isBlank() -> "يعمل..."
                    else -> "يكتب..."
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (streamingDraft.isNotBlank()) {
            Text(
                text = streamingDraft,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun PendingAttachmentChip(
    attachment: WorkspaceAttachment,
    file: File,
    onRemove: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (attachment.isImage) {
                AsyncImage(
                    model = file,
                    contentDescription = attachment.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Description,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = attachment.displayName,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 110.dp)
            )
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "إزالة المرفق",
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}
