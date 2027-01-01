package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.AgentLiveTelemetry
import com.example.core.model.AgentStep
import com.example.core.model.PlanStepStatus
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun AgentActivityTriggerBar(
    telemetry: AgentLiveTelemetry,
    isBusy: Boolean,
    onOpenActivityPanel: () -> Unit,
    onPause: (() -> Unit)? = null,
    onResume: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val progressPct = (telemetry.progressFraction * 100f).toInt().coerceIn(0, 100)
    val hasBudget = telemetry.maxSteps > 0
    val stepProgressText = if (hasBudget) {
        "خطوة ${telemetry.currentStepIndex}/${telemetry.maxSteps} • $progressPct%"
    } else if (telemetry.totalStepsCount > 0) {
        "${telemetry.completedStepsCount}/${telemetry.totalStepsCount} • $progressPct%"
    } else {
        null
    }

    Surface(
        onClick = onOpenActivityPanel,
        modifier = modifier
            .fillMaxWidth()
            .testTag("agent_execution_tracker"),
        color = if (telemetry.lastError != null && !telemetry.isPaused) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else if (telemetry.isPaused) {
                        Icon(
                            imageVector = Icons.Default.Pause,
                            contentDescription = "متوقف مؤقتاً",
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    } else if (telemetry.verifiedCompleted) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "مكتمل ومتحقق",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Build,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                isBusy -> telemetry.activeToolName?.let { "ينفّذ: $it" } ?: telemetry.currentStage.arabicLabel
                                telemetry.isPaused -> "مهمة متوقفة مؤقتاً"
                                else -> "نشاط الوكيل • ${telemetry.currentStage.arabicLabel}"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val activeStepTitle = telemetry.planSteps
                            .firstOrNull { it.status == PlanStepStatus.IN_PROGRESS }
                            ?.title
                            ?: telemetry.planSteps.lastOrNull { it.status == PlanStepStatus.COMPLETED }?.title
                        if (!activeStepTitle.isNullOrBlank()) {
                            Text(
                                text = activeStepTitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (stepProgressText != null) {
                        StatusPill(
                            text = stepProgressText,
                            containerColor = MaterialTheme.colorScheme.background,
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (isBusy && onPause != null) {
                        IconButton(
                            onClick = onPause,
                            modifier = Modifier.testTag("pause_agent_task_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Pause,
                                contentDescription = "إيقاف المهمة مؤقتاً",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else if (!isBusy && telemetry.isPaused && onResume != null) {
                        FilledTonalButton(
                            onClick = onResume,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("resume_agent_task_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("استئناف", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronLeft,
                        contentDescription = "فتح لوحة نشاط الوكيل",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (telemetry.totalStepsCount > 0 || telemetry.maxSteps > 0) {
                LinearProgressIndicator(
                    progress = { telemetry.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AgentActivityBottomSheet(
    telemetry: AgentLiveTelemetry,
    steps: List<AgentStep>,
    producedFiles: List<String>,
    isBusy: Boolean,
    onOpenFile: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val progressPct = (telemetry.progressFraction * 100f).toInt().coerceIn(0, 100)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "سجل نشاط الوكيل",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        StatusPill(
                            text = if (isBusy) "${telemetry.currentStage.arabicLabel} ($progressPct%)" else "${telemetry.currentStage.arabicLabel} • $progressPct%",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    if (telemetry.taskGoal.isNotBlank()) {
                        Text(
                            text = telemetry.taskGoal,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (telemetry.totalStepsCount > 0) {
                        LinearProgressIndicator(
                            progress = { telemetry.progressFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (telemetry.totalStepsCount > 0) {
                            StatusPill(
                                text = "الخطوات المنجزة: ${telemetry.completedStepsCount}/${telemetry.totalStepsCount}",
                                containerColor = MaterialTheme.colorScheme.surface,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (telemetry.retryCount > 0) {
                            StatusPill(
                                text = "محاولات الإصلاح: ${telemetry.retryCount}",
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }
            }

            if (telemetry.planSteps.isNotEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "الخطة المرحلية",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            telemetry.planSteps.forEach { step ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    when (step.status) {
                                        PlanStepStatus.COMPLETED -> Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        PlanStepStatus.IN_PROGRESS -> CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp
                                        )
                                        PlanStepStatus.FAILED -> Icon(
                                            Icons.Default.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        PlanStepStatus.PENDING -> Icon(
                                            Icons.Default.RadioButtonUnchecked,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${step.index}. ${step.title}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (step.note.isNotBlank()) {
                                            Text(
                                                text = step.note,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (producedFiles.isNotEmpty()) {
                item {
                    ProducedFilesCard(
                        files = producedFiles,
                        onOpenFile = { path ->
                            onDismiss()
                            onOpenFile(path)
                        }
                    )
                }
            }

            if (!telemetry.lastError.isNullOrBlank()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Text(
                                text = telemetry.lastError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            if (steps.isNotEmpty()) {
                item {
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "الأدوات والنتائج المنفّذة (${steps.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                items(steps, key = { "${it.stepIndex}_${it.phaseLabel}" }) { step ->
                    Surface(
                        color = if (step.isError) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "${step.stepIndex}. ${step.phaseLabel}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (step.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                            if (step.thought.isNotBlank()) {
                                Text(
                                    text = step.thought,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!step.toolArgs.isNullOrBlank()) {
                                LtrCodeSurface(code = step.toolArgs, label = step.toolId ?: "args")
                            }
                            if (!step.observation.isNullOrBlank()) {
                                LtrCodeSurface(code = step.observation.take(900), label = "النتيجة")
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProducedFilesCard(
    files: List<String>,
    onOpenFile: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (files.isEmpty()) return
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("produced_files_card"),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "الملفات الناتجة (${files.size})",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                files.forEach { relPath ->
                    val ext = relPath.substringAfterLast('.', "").lowercase()
                    val icon = when (ext) {
                        "py", "kt", "js", "ts", "json", "html", "css", "sql" -> Icons.Default.Code
                        "png", "jpg", "jpeg", "webp" -> Icons.Default.Image
                        else -> Icons.Default.Description
                    }
                    Surface(
                        onClick = { onOpenFile(relPath) },
                        color = MaterialTheme.colorScheme.background,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(
                                text = relPath,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

private sealed interface MessageSegment {
    data class Prose(val text: String) : MessageSegment
    data class CodeBlock(val language: String, val code: String) : MessageSegment
}

@Composable
fun FormattedAssistantMessage(
    content: String,
    modifier: Modifier = Modifier
) {
    val segments = remember(content) { parseMarkdownCodeSegments(content) }
    val primaryColor = MaterialTheme.colorScheme.primary
    val onBackgroundColor = MaterialTheme.colorScheme.onBackground
    val inlineCodeBg = MaterialTheme.colorScheme.surface
    val secondaryColor = MaterialTheme.colorScheme.primary

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        segments.forEach { seg ->
            when (seg) {
                is MessageSegment.Prose -> {
                    if (seg.text.isNotBlank()) {
                        val styledProse = remember(seg.text, primaryColor, onBackgroundColor, inlineCodeBg, secondaryColor) {
                            formatArabicMarkdownProse(
                                raw = seg.text,
                                headingColor = primaryColor,
                                bodyColor = onBackgroundColor,
                                inlineCodeBg = inlineCodeBg,
                                inlineCodeFg = secondaryColor
                            )
                        }
                        Text(
                            text = styledProse,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }
                is MessageSegment.CodeBlock -> {
                    LtrCodeSurface(
                        code = seg.code,
                        label = seg.language.ifBlank { "code" }
                    )
                }
            }
        }
    }
}

private fun formatArabicMarkdownProse(
    raw: String,
    headingColor: Color,
    bodyColor: Color,
    inlineCodeBg: Color,
    inlineCodeFg: Color
): AnnotatedString = buildAnnotatedString {
    val lines = raw.lines()
    lines.forEachIndexed { lineIdx, rawLine ->
        val trimmed = rawLine.trimStart()
        when {
            trimmed.startsWith("### ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp, color = headingColor)) {
                    appendInlineMarkdown(trimmed.removePrefix("### "), inlineCodeBg, inlineCodeFg)
                }
            }
            trimmed.startsWith("## ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 17.sp, color = headingColor)) {
                    appendInlineMarkdown(trimmed.removePrefix("## "), inlineCodeBg, inlineCodeFg)
                }
            }
            trimmed.startsWith("# ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 18.sp, color = headingColor)) {
                    appendInlineMarkdown(trimmed.removePrefix("# "), inlineCodeBg, inlineCodeFg)
                }
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = headingColor)) {
                    append("• ")
                }
                withStyle(SpanStyle(color = bodyColor)) {
                    appendInlineMarkdown(trimmed.drop(2), inlineCodeBg, inlineCodeFg)
                }
            }
            else -> {
                withStyle(SpanStyle(color = bodyColor)) {
                    appendInlineMarkdown(rawLine, inlineCodeBg, inlineCodeFg)
                }
            }
        }
        if (lineIdx < lines.lastIndex) append("\n")
    }
}

private fun AnnotatedString.Builder.appendInlineMarkdown(
    text: String,
    inlineCodeBg: Color,
    inlineCodeFg: Color
) {
    val tokenRegex = Regex("(\\*\\*[^*]+\\*\\*|`[^`]+`)")
    var cursor = 0
    for (match in tokenRegex.findAll(text)) {
        if (match.range.first > cursor) {
            append(text.substring(cursor, match.range.first))
        }
        val token = match.value
        if (token.startsWith("**") && token.endsWith("**") && token.length > 4) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append(token.substring(2, token.length - 2))
            }
        } else if (token.startsWith("`") && token.endsWith("`") && token.length > 2) {
            withStyle(
                SpanStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    background = inlineCodeBg,
                    color = inlineCodeFg,
                    fontSize = 13.sp
                )
            ) {
                append(" ${token.substring(1, token.length - 1)} ")
            }
        } else {
            append(token)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}

private fun parseMarkdownCodeSegments(input: String): List<MessageSegment> {
    val regex = Regex("```([a-zA-Z0-9_+-]*)\\n([\\s\\S]*?)```")
    val segments = mutableListOf<MessageSegment>()
    var cursor = 0
    for (match in regex.findAll(input)) {
        if (match.range.first > cursor) {
            val prose = input.substring(cursor, match.range.first).trim()
            if (prose.isNotEmpty()) segments.add(MessageSegment.Prose(prose))
        }
        val lang = match.groupValues[1].trim()
        val code = match.groupValues[2].trimEnd()
        segments.add(MessageSegment.CodeBlock(lang, code))
        cursor = match.range.last + 1
    }
    if (cursor < input.length) {
        val tail = input.substring(cursor).trim()
        if (tail.isNotEmpty()) segments.add(MessageSegment.Prose(tail))
    }
    if (segments.isEmpty()) {
        segments.add(MessageSegment.Prose(input))
    }
    return segments
}
