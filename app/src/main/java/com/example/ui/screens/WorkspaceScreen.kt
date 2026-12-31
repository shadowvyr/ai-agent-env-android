package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.database.ChatMessageEntity
import com.example.core.model.AgentLiveTelemetry
import com.example.core.model.AgentStep
import com.example.core.model.EngineRuntimeState
import com.example.core.model.MessageRole
import com.example.core.model.WorkspaceAttachment
import com.example.engine.ThinkTagStreamFilter
import com.example.tools.ProjectSummary
import com.example.ui.PreviewedFileState
import com.example.ui.components.AgentActivityBottomSheet
import com.example.ui.components.AgentActivityTriggerBar
import com.example.ui.components.FilePreviewBottomSheet
import com.example.ui.components.FormattedAssistantMessage
import com.example.ui.components.ProducedFilesCard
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
    onNavigateToModels: () -> Unit,
    onNavigateToTools: () -> Unit,
    modifier: Modifier = Modifier
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    var showProjectPicker by rememberSaveable { mutableStateOf(false) }
    var showAttachMenu by remember { mutableStateOf(false) }
    var showActivitySheet by rememberSaveable { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val visibleMessages = remember(messages) {
        messages.filter { it.role != MessageRole.TOOL }
    }

    // Smooth auto-follow: only scroll while the user is pinned to the bottom.
    // Remember the last message count so we can jump instantly on new messages,
    // and nudge by a small amount while streaming instead of hard-jumping.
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
        (agentTelemetry.planSteps.isNotEmpty() || liveAgentSteps.isNotEmpty())

    // Track whether the user is at (or near) the bottom; stop auto-scrolling
    // as soon as they scroll up to read earlier messages.
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            if (total == 0) true else {
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= total - 1
            }
        }.collect { atBottom ->
            // Only update while a scroll is in progress or streaming is active
            // to avoid fighting the programmatic scroll below.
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

    // While streaming, gently nudge toward the bottom every 120ms instead of
    // a hard scrollToItem jump on every token batch.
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
            .padding(horizontal = 14.dp)
    ) {
        // Live model status strip (Edge Gallery style): loaded model, tok/s,
        // GPU/CPU and RAM at a glance. Nothing auto-starts; loading is manual
        // from the Models screen.
        if (runtimeState.activeModelName != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
                Text(
                    text = runtimeState.activeModelName ?: "",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    text = buildList {
                        if (runtimeState.lastTokensPerSecond > 0f) {
                            add("${"%.1f".format(runtimeState.lastTokensPerSecond)} tok/s")
                        }
                        add(
                            when {
                                runtimeState.gpuAccelerationActive ->
                                    "GPU • ${runtimeState.activeGpuLayers} طبقة"
                                runtimeState.supportsGpuOffload -> "GPU متاح"
                                else -> "CPU"
                            }
                        )
                        if (runtimeState.processRamMb > 0L) {
                            add("${runtimeState.processRamMb} MB RAM")
                        }
                    }.joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Conversation or Clean Zero-State Home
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
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(top = 10.dp, bottom = 16.dp)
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
                            AgentActivityTriggerBar(
                                telemetry = agentTelemetry,
                                isBusy = isBusy,
                                onOpenActivityPanel = { showActivitySheet = true }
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

        // Floating ChatGPT / Claude / Manus Composer
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.75f)),
            tonalElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 10.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (pendingAttachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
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
                    placeholder = {
                        Text(
                            text = "اسأل أو كلّف الوكيل بمهمة...",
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box {
                            IconButton(
                                onClick = { showAttachMenu = true },
                                modifier = Modifier.testTag("attach_menu_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "إرفاق صورة أو ملف",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            DropdownMenu(
                                expanded = showAttachMenu,
                                onDismissRequest = { showAttachMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("إرفاق صورة") },
                                    leadingIcon = { Icon(Icons.Default.Image, contentDescription = null) },
                                    onClick = {
                                        showAttachMenu = false
                                        photoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("إرفاق ملف أو شيفرة") },
                                    leadingIcon = { Icon(Icons.Default.AttachFile, contentDescription = null) },
                                    onClick = {
                                        showAttachMenu = false
                                        documentPickerLauncher.launch(arrayOf("*/*"))
                                    }
                                )
                            }
                        }

                        Surface(
                            onClick = { showProjectPicker = true },
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("composer_project_chip")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = if (activeProject.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = activeProject.ifBlank { "مساحة العمل" },
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 120.dp)
                                )
                            }
                        }

                        if (visibleMessages.isNotEmpty() && !isBusy) {
                            IconButton(
                                onClick = onClearChat,
                                modifier = Modifier.testTag("clear_chat_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = "مسح المحادثة الحالية",
                                    modifier = Modifier.size(19.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (isBusy) {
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
                        val canSend = inputText.isNotBlank() || pendingAttachments.isNotEmpty()
                        Surface(
                            onClick = {
                                if (canSend) {
                                    val toSend = inputText
                                    inputText = ""
                                    onSendPrompt(toSend)
                                }
                            },
                            enabled = canSend,
                            color = if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            shape = CircleShape,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("send_prompt_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "إرسال",
                                    tint = if (canSend) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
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
            title = { Text("اختيار نطاق المشروع") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        onClick = {
                            onSelectProject("")
                            showProjectPicker = false
                        },
                        color = if (activeProject.isBlank()) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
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
                            color = if (activeProject == proj.name) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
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
}

@Composable
private fun AgentEmptyHome(
    runtimeState: EngineRuntimeState,
    onPickStarter: (String) -> Unit,
    onNavigateToModels: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary

    Column(
        modifier = modifier.padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(modifier = Modifier.size(56.dp)) {
            val radius = size.minDimension / 2f
            drawCircle(
                color = primaryColor.copy(alpha = 0.22f),
                radius = radius,
                style = Stroke(width = 2.dp.toPx())
            )
            drawCircle(
                color = primaryColor,
                radius = radius * 0.56f,
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
            )
            drawCircle(
                color = secondaryColor,
                radius = 4.dp.toPx(),
                center = Offset(size.width * 0.78f, size.height * 0.24f)
            )
        }

        Spacer(Modifier.height(18.dp))

        Text(
            text = "كيف يمكنني مساعدتك اليوم؟",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(6.dp))

        if (runtimeState.activeModelName != null) {
            Text(
                text = "يعمل محلياً عبر ${runtimeState.activeModelName} • بدون اتصال",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        } else {
            Text(
                text = "استورد نموذج GGUF وفعّله من صفحة النماذج، ثم عُد هنا للدردشة أو تكليف الوكيل. لن يبدأ النموذج تلقائياً.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp)
            )
            Spacer(Modifier.height(8.dp))
            Surface(
                onClick = onNavigateToModels,
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("empty_go_models_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                    Text(
                        text = "فتح مكتبة النماذج",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }

        Spacer(Modifier.height(26.dp))

        val starters = listOf(
            "أنشئ مشروع بايثون باسم calc مع اختبارات unittest وشغّلها",
            "اشرح الفرق بين البرمجة المتزامنة وغير المتزامنة باختصار",
            "اكتب سكريبت Python يحلل بيانات مبيعات ويحفظ تقريراً في report.txt"
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            starters.forEach { prompt ->
                Surface(
                    onClick = { onPickStarter(prompt) },
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
            }
        }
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
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (attachments.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    attachments.forEach { att ->
                        Surface(
                            onClick = { onOpenFilePreview(att.workspaceRelativePath) },
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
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
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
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
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(20.dp, 6.dp, 20.dp, 20.dp),
                modifier = Modifier.widthIn(max = 360.dp)
            ) {
                Text(
                    text = msg.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
        return
    }

    if (msg.role == MessageRole.SYSTEM_NOTICE) {
        Surface(
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(
                text = msg.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
            )
        }
        return
    }

    // Editorial Assistant Response directly on open canvas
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
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (extractedThought.isNotBlank()) {
            Surface(
                onClick = { showThought = !showThought },
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Psychology,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = if (showThought) "إخفاء التفكير" else "عرض التفكير الداخلي",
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

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = { clipboard.setText(AnnotatedString(cleanContent)) }
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "نسخ الرد",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (msg.tokensPerSecond > 0f) {
                Text(
                    text = "${"%.1f".format(msg.tokensPerSecond)} tok/s",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f))
    }
}

@Composable
private fun StreamingAssistantView(
    streamingDraft: String,
    isModelThinking: Boolean
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
            Text(
                text = when {
                    isModelThinking -> "يفكّر النموذج..."
                    streamingDraft.isBlank() -> "يعمل الوكيل..."
                    else -> "يكتب الوكيل..."
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (streamingDraft.isNotBlank()) {
            // While streaming, render plain text: re-parsing markdown code fences
            // on every token batch is a major source of jank / char-by-char lag.
            // The final saved message still goes through FormattedAssistantMessage.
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
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (attachment.isImage) {
                AsyncImage(
                    model = file,
                    contentDescription = attachment.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Description,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.secondary
                )
            }
            Text(
                text = attachment.displayName,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 110.dp)
            )
            IconButton(
                onClick = onRemove
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "إزالة المرفق",
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}
