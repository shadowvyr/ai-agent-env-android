package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.model.EnginePhase
import com.example.core.model.EngineRuntimeState
import com.example.eval.AgentEvalReportFormatter
import com.example.eval.AgentEvalTaskResult
import com.example.eval.AgentEvalTaskStatus
import com.example.eval.AgentEvalUiState
import com.example.ui.components.LtrCodeSurface
import com.example.ui.components.StatusPill

@Composable
fun AgentEvalScreen(
    evalState: AgentEvalUiState,
    runtimeState: EngineRuntimeState,
    onStartEval: () -> Unit,
    onStopEval: () -> Unit,
    onNavigateToModels: () -> Unit,
    onReportCopied: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isModelReady = runtimeState.activeModelId != null &&
        (runtimeState.phase == EnginePhase.READY || runtimeState.phase == EnginePhase.GENERATING)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(vertical = 18.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "اختبار الوكيل",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "10 مهام ثابتة تشغّل النموذج الحقيقي داخل مجلد معزول وتتحقق بالكود من الأثر الفعلي لكل مهمة.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (!isModelReady && !evalState.isRunning) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "لا يوجد نموذج محمّل حالياً",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "حمّل نموذج GGUF أولاً لتشغيل الاختبار الفعلي.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        FilledTonalButton(
                            onClick = onNavigateToModels,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("eval_go_to_models_button")
                        ) {
                            Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("النماذج")
                        }
                    }
                }
            }
        }

        item {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "نسبة النجاح: ${evalState.passRatePercent}%",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = buildString {
                                    append("نجح ${evalState.passedCount} من ${evalState.totalTasks}")
                                    if (evalState.failedCount > 0) append(" • فشل ${evalState.failedCount}")
                                    val labelModel = evalState.modelName.ifBlank { runtimeState.activeModelName.orEmpty() }
                                    if (labelModel.isNotBlank()) append(" • $labelModel")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusPill(
                            text = if (evalState.isRunning) {
                                "مهمة ${evalState.currentTaskIndex}/${evalState.totalTasks}"
                            } else if (evalState.executedCount == evalState.totalTasks && evalState.totalTasks > 0) {
                                "مكتمل"
                            } else if (evalState.executedCount > 0) {
                                "${evalState.executedCount}/${evalState.totalTasks}"
                            } else {
                                "جاهز"
                            },
                            containerColor = if (evalState.isRunning) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.background
                            },
                            contentColor = if (evalState.isRunning) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    val progress = if (evalState.totalTasks == 0) 0f else {
                        evalState.executedCount.toFloat() / evalState.totalTasks.toFloat()
                    }
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.background
                    )

                    if (!evalState.errorMessage.isNullOrBlank()) {
                        Text(
                            text = evalState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (evalState.isRunning) {
                            Button(
                                onClick = onStopEval,
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("stop_agent_eval_button")
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("إيقاف الاختبار")
                            }
                        } else {
                            Button(
                                onClick = onStartEval,
                                enabled = isModelReady,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("start_agent_eval_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (evalState.executedCount > 0) "إعادة الاختبار" else "تشغيل 10 مهام")
                            }
                        }

                        FilledTonalButton(
                            onClick = {
                                val report = AgentEvalReportFormatter.formatReport(evalState)
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("agent_eval_report", report))
                                onReportCopied()
                            },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("copy_eval_report_button")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "نسخ التقرير", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("نسخ التقرير")
                        }
                    }
                }
            }
        }

        items(evalState.results, key = { it.taskId }) { result ->
            EvalTaskResultCard(result = result)
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun EvalTaskResultCard(
    result: AgentEvalTaskResult
) {
    val bgColor = when (result.status) {
        AgentEvalTaskStatus.FAILED -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
        AgentEvalTaskStatus.RUNNING -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
        else -> MaterialTheme.colorScheme.surface
    }
    val pillBg = when (result.status) {
        AgentEvalTaskStatus.PASSED -> MaterialTheme.colorScheme.primaryContainer
        AgentEvalTaskStatus.FAILED -> MaterialTheme.colorScheme.errorContainer
        AgentEvalTaskStatus.RUNNING -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.background
    }
    val pillFg = when (result.status) {
        AgentEvalTaskStatus.PASSED -> MaterialTheme.colorScheme.onPrimaryContainer
        AgentEvalTaskStatus.FAILED -> MaterialTheme.colorScheme.onErrorContainer
        AgentEvalTaskStatus.RUNNING -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("eval_task_card_${result.taskIndex}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (result.status) {
                        AgentEvalTaskStatus.RUNNING -> CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        AgentEvalTaskStatus.PASSED -> Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = "نجحت",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        AgentEvalTaskStatus.FAILED -> Icon(
                            Icons.Default.ErrorOutline,
                            contentDescription = "فشلت",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                        else -> Icon(
                            Icons.Default.Schedule,
                            contentDescription = "بانتظار التشغيل",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = "${result.taskIndex}. ${result.title}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }

                StatusPill(
                    text = if (result.durationMs > 0L) {
                        "${result.status.arabicLabel} • ${result.durationMs}ms"
                    } else {
                        result.status.arabicLabel
                    },
                    containerColor = pillBg,
                    contentColor = pillFg
                )
            }

            Text(
                text = result.prompt,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = "المتوقع: ${result.expectedToolLabel}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val hasDetails = result.status == AgentEvalTaskStatus.PASSED ||
                result.status == AgentEvalTaskStatus.FAILED ||
                result.status == AgentEvalTaskStatus.CANCELLED

            if (hasDetails) {
                // 1) Code verification of real side effect
                Surface(
                    color = if (result.verificationPassed) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                    },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = if (result.verificationPassed) "تحقق الكود: نجح" else "تحقق الكود: فشل",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (result.verificationPassed) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            }
                        )
                        Text(
                            text = result.verificationDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (result.verificationPassed) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            }
                        )
                    }
                }

                // 2) Selected tool & skill
                Text(
                    text = "الأداة المختارة: ${result.selectedSkillId.ifBlank { "-" }} (${result.selectedTool.ifBlank { "-" }})",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                // 3) Parameters JSON
                LtrCodeSurface(
                    code = result.paramsJson.ifBlank { "{}" },
                    label = "المعاملات (JSON)"
                )

                // 4) Execution result
                LtrCodeSurface(
                    code = result.executionOutput.ifBlank { "(لا توجد مخرجات)" },
                    label = if (result.executionSucceeded) "نتيجة التنفيذ (نجح)" else "نتيجة التنفيذ (فشل)"
                )

                // 5) Raw model output
                LtrCodeSurface(
                    code = result.rawModelOutput.ifBlank { "(فارغ)" },
                    label = "المخرج الخام للنموذج"
                )
            }
        }
    }
}
