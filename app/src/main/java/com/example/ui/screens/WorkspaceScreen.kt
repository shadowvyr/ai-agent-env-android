package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.database.ChatMessageEntity
import com.example.core.database.ConversationSessionEntity
import com.example.core.model.AgentStep
import com.example.core.model.ChatMode
import com.example.core.model.EnginePhase
import com.example.core.model.EngineRuntimeState
import com.example.core.model.MessageRole
import com.example.core.model.NativeEngineAvailability
import com.example.ui.components.HeroRuntimeBanner
import com.example.ui.components.LtrCodeSurface
import com.example.ui.components.StatusPill

@Composable
fun WorkspaceScreen(
    runtimeState: EngineRuntimeState,
    chatMode: ChatMode,
    sessions: List<ConversationSessionEntity>,
    activeSessionId: String,
    messages: List<ChatMessageEntity>,
    liveAgentSteps: List<AgentStep>,
    streamingDraft: String,
    isBusy: Boolean,
    onModeChange: (ChatMode) -> Unit,
    onSelectSession: (String) -> Unit,
    onNewSession: () -> Unit,
    onClearChat: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onStopExecution: () -> Unit,
    onNavigateToModels: () -> Unit,
    modifier: Modifier = Modifier
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, streamingDraft.length, liveAgentSteps.size) {
        val total = messages.size + liveAgentSteps.size
        if (total > 0) {
            listState.animateScrollToItem((total - 1).coerceAtLeast(0))
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Active Engine & Mode Header
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = runtimeState.activeModelName ?: "لا يوجد نموذج نشط حالياً",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sub = when {
                            runtimeState.nativeAvailability != NativeEngineAvailability.AVAILABLE ->
                                "المحرك الأصيل libllama_android.so غير مدمج — أدر النماذج أو اختبر أدوات Sandbox"
                            runtimeState.phase == EnginePhase.READY ->
                                "جاهز محلياً • سياق ${runtimeState.activeContextTokens} • ${runtimeState.activeThreads} خيوط"
                            runtimeState.phase == EnginePhase.GENERATING ->
                                "جاري الاستدلال المحلي..."
                            else -> "اختر نموذج GGUF متوافقاً من المكتبة لتشغيله"
                        }
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onNavigateToModels,
                            modifier = Modifier.testTag("switch_model_shortcut")
                        ) {
                            Icon(Icons.Default.Memory, contentDescription = "تبديل النموذج")
                        }
                        IconButton(
                            onClick = onClearChat,
                            modifier = Modifier.testTag("clear_chat_button")
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = "مسح المحادثة")
                        }
                    }
                }

                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = chatMode == ChatMode.DIRECT_CHAT,
                        onClick = { onModeChange(ChatMode.DIRECT_CHAT) },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        icon = { Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.testTag("mode_direct_chat")
                    ) {
                        Text("محادثة مباشرة")
                    }
                    SegmentedButton(
                        selected = chatMode == ChatMode.AUTONOMOUS_AGENT,
                        onClick = { onModeChange(ChatMode.AUTONOMOUS_AGENT) },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.testTag("mode_autonomous_agent")
                    ) {
                        Text("وكيل مستقل")
                    }
                }
            }
        }

        // Session Selector Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onNewSession,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.testTag("new_session_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("جلسة جديدة")
            }
            sessions.forEach { session ->
                FilterChip(
                    selected = session.id == activeSessionId,
                    onClick = { onSelectSession(session.id) },
                    label = { Text(session.title) }
                )
            }
        }

        // Messages & Agent Steps Area
        Box(modifier = Modifier.weight(1f)) {
            if (messages.isEmpty() && liveAgentSteps.isEmpty() && streamingDraft.isEmpty()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    item {
                        HeroRuntimeBanner(
                            title = "بيئة الوكيل الذكي المحلية",
                            subtitle = "تشغيل نماذج GGUF محلياً مع أدوات الملفات والطرفية وبايثون 3.11 وبوابة موافقة أمنية.",
                            badgeText = if (runtimeState.activeModelName != null) "نموذج محمّل" else "عمل محلي 100%",
                            badgeContainer = MaterialTheme.colorScheme.primaryContainer,
                            badgeContent = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.medium,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "ابدأ خطوتك الأولى",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "1. استورد ملف GGUF متوافقاً من ذاكرة هاتفك وتحقق من توافقه.\n2. فعّل النموذج واختر وضع المحادثة أو الوكيل المستقل.\n3. يمكنك أيضاً تجربة أدوات بايثون والملفات والطرفية مباشرة من تبويب الأدوات.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = onNavigateToModels,
                                    modifier = Modifier.testTag("empty_go_models_button")
                                ) {
                                    Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("فتح مكتبة النماذج")
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        ChatBubbleCard(msg)
                    }
                    items(liveAgentSteps, key = { "step_${it.stepIndex}_${it.phaseLabel}" }) { step ->
                        AgentStepCard(step)
                    }
                    if (streamingDraft.isNotEmpty()) {
                        item(key = "streaming_draft") {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                        Text(
                                            text = "جاري التوليد المحلي...",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Text(text = streamingDraft, style = MaterialTheme.typography.bodyLarge)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Composer Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = {
                    Text(
                        if (chatMode == ChatMode.AUTONOMOUS_AGENT) "أعطِ الوكيل مهمة لتخطيطها وتنفيذها..."
                        else "اكتب رسالتك للنموذج المحلي..."
                    )
                },
                maxLines = 4,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .weight(1f)
                    .testTag("prompt_input")
            )
            if (isBusy) {
                IconButton(
                    onClick = onStopExecution,
                    modifier = Modifier.testTag("stop_generation_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.StopCircle,
                        contentDescription = "إيقاف التوليد",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(30.dp)
                    )
                }
            } else {
                Button(
                    onClick = {
                        val toSend = inputText
                        inputText = ""
                        onSendPrompt(toSend)
                    },
                    enabled = inputText.isNotBlank(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    modifier = Modifier.testTag("send_prompt_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "إرسال")
                }
            }
        }
    }
}

@Composable
private fun ChatBubbleCard(msg: ChatMessageEntity) {
    val isUser = msg.role == MessageRole.USER
    val isTool = msg.role == MessageRole.TOOL
    val isNotice = msg.role == MessageRole.SYSTEM_NOTICE

    val bgColor = when {
        isUser -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        isTool -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
        isNotice -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f)
        else -> MaterialTheme.colorScheme.surface
    }
    val borderColor = when {
        isUser -> MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
        isTool -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)
        isNotice -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.outline
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = bgColor,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val roleLabel = when (msg.role) {
                    MessageRole.USER -> "أنت"
                    MessageRole.ASSISTANT -> "المساعد المحلي"
                    MessageRole.TOOL -> "مخرجات أداة: ${msg.toolName.orEmpty()}"
                    MessageRole.SYSTEM_NOTICE -> "تنبيه النظام"
                }
                Text(
                    text = roleLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (msg.tokensPerSecond > 0f) {
                    StatusPill(
                        text = "${"%.1f".format(msg.tokensPerSecond)} tok/s",
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.secondary
                    )
                }
            }
            if (!msg.thoughtTrace.isNullOrBlank()) {
                Text(
                    text = "التفكير: ${msg.thoughtTrace}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isTool) {
                LtrCodeSurface(code = msg.content)
            } else {
                Text(
                    text = msg.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun AgentStepCard(step: AgentStep) {
    var expanded by rememberSaveable(step.stepIndex) { mutableStateOf(true) }
    Surface(
        onClick = { expanded = !expanded },
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            1.dp,
            if (step.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (step.toolId != null) Icons.Default.Build else Icons.Default.Psychology,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "خطوة ${step.stepIndex}: ${step.phaseLabel}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = step.thought,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            AnimatedVisibility(visible = expanded && !step.observation.isNullOrBlank()) {
                LtrCodeSurface(
                    code = step.observation.orEmpty(),
                    label = step.toolId ?: "observation"
                )
            }
        }
    }
}
