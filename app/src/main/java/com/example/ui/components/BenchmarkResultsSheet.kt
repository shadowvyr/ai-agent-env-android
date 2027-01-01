package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.database.BenchmarkResultEntity
import com.example.core.model.BenchmarkAccelerator
import com.example.core.model.BenchmarkComparisonPair
import com.example.core.model.BenchmarkStatsCalculator
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BenchmarkResultsBottomSheet(
    result: BenchmarkResultEntity,
    comparison: BenchmarkComparisonPair,
    onCopied: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    val runs = remember(result.runsJson) { BenchmarkStatsCalculator.decodeRuns(result.runsJson) }
    val accel = BenchmarkAccelerator.fromId(result.accelerator)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "نتائج قياس أداء النموذج",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = result.modelName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        text = accel.shortLabel,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusPill(
                        text = "زمن التحميل: ${result.modelLoadTimeMs} ms",
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                    StatusPill(
                        text = "Prefill: ${result.prefillTokens}",
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                    StatusPill(
                        text = "Decode: ${result.decodeTokens}",
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                    StatusPill(
                        text = "التكرارات: ${result.runCount}",
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                    StatusPill(
                        text = "السياق: ${result.contextTokens}",
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "الإحصائيات الإجمالية (المتوسط / الأدنى / الأعلى)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        AggregateStatRow(
                            label = "سرعة Prefill",
                            unit = "tok/s",
                            avg = formatDecimal(result.avgPrefillTps, 2),
                            min = formatDecimal(result.minPrefillTps, 2),
                            max = formatDecimal(result.maxPrefillTps, 2)
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                        AggregateStatRow(
                            label = "سرعة Decode",
                            unit = "tok/s",
                            avg = formatDecimal(result.avgDecodeTps, 2),
                            min = formatDecimal(result.minDecodeTps, 2),
                            max = formatDecimal(result.maxDecodeTps, 2)
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                        AggregateStatRow(
                            label = "زمن أول رمز (TTFT)",
                            unit = "ms",
                            avg = formatDecimal(result.avgTtftMs, 1),
                            min = formatDecimal(result.minTtftMs, 1),
                            max = formatDecimal(result.maxTtftMs, 1)
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                        AggregateStatRow(
                            label = "أعلى استهلاك ذاكرة (RAM)",
                            unit = "MB",
                            avg = formatDecimal(result.avgPeakRamMb, 1),
                            min = result.minPeakRamMb.toString(),
                            max = result.maxPeakRamMb.toString()
                        )
                    }
                }
            }

            item {
                GpuVsCpuComparisonCard(comparison = comparison)
            }

            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Timer,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "تفاصيل كل تشغيل (${runs.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            items(runs, key = { it.runIndex }) { run ->
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "التشغيل #${run.runIndex}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "أعلى RAM: ${run.peakRamMb} MB",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Prefill: ${formatDecimal(run.prefillTokensPerSec, 2)} tok/s",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = "Decode: ${formatDecimal(run.decodeTokensPerSec, 2)} tok/s",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "زمن أول رمز (TTFT): ${formatDecimal(run.ttftMs, 1)} ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            val report = BenchmarkStatsCalculator.formatShareableReport(result, comparison)
                            clipboard.setText(AnnotatedString(report))
                            onCopied()
                        },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("copy_benchmark_results_button")
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("نسخ النتائج")
                    }
                    FilledTonalButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("إغلاق")
                    }
                }
            }
        }
    }
}

@Composable
fun GpuVsCpuComparisonCard(
    comparison: BenchmarkComparisonPair,
    modifier: Modifier = Modifier
) {
    val cpu = comparison.cpuResult
    val gpu = comparison.gpuResult

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CompareArrows,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "مقارنة GPU (Vulkan) مع CPU",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            if (cpu == null && gpu == null) {
                Text(
                    text = "أجرِ قياساً على CPU أو GPU لبدء المقارنة.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                ComparisonRow(
                    metric = "تحميل النموذج",
                    cpuValue = cpu?.let { "${it.modelLoadTimeMs} ms" } ?: "—",
                    gpuValue = gpu?.let { "${it.modelLoadTimeMs} ms" } ?: "غير مسجّل"
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                ComparisonRow(
                    metric = "Prefill (tok/s)",
                    cpuValue = cpu?.let { formatDecimal(it.avgPrefillTps, 2) } ?: "—",
                    gpuValue = gpu?.let {
                        val ratio = if (cpu != null && cpu.avgPrefillTps > 0.0) {
                            " (${formatDecimal(it.avgPrefillTps / cpu.avgPrefillTps, 2)}x)"
                        } else ""
                        "${formatDecimal(it.avgPrefillTps, 2)}$ratio"
                    } ?: "غير مسجّل"
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                ComparisonRow(
                    metric = "Decode (tok/s)",
                    cpuValue = cpu?.let { formatDecimal(it.avgDecodeTps, 2) } ?: "—",
                    gpuValue = gpu?.let {
                        val ratio = if (cpu != null && cpu.avgDecodeTps > 0.0) {
                            " (${formatDecimal(it.avgDecodeTps / cpu.avgDecodeTps, 2)}x)"
                        } else ""
                        "${formatDecimal(it.avgDecodeTps, 2)}$ratio"
                    } ?: "غير مسجّل"
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                ComparisonRow(
                    metric = "TTFT (ms)",
                    cpuValue = cpu?.let { formatDecimal(it.avgTtftMs, 1) } ?: "—",
                    gpuValue = gpu?.let { formatDecimal(it.avgTtftMs, 1) } ?: "غير مسجّل"
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                ComparisonRow(
                    metric = "أعلى RAM (MB)",
                    cpuValue = cpu?.let { "${it.maxPeakRamMb}" } ?: "—",
                    gpuValue = gpu?.let { "${it.maxPeakRamMb}" } ?: "غير مسجّل"
                )

                if (gpu == null) {
                    Text(
                        text = "ملاحظة: لا توجد نتيجة GPU (Vulkan) مسجلة لهذا النموذج؛ لا تُحسب نتائج CPU كـ GPU أبداً.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun AggregateStatRow(
    label: String,
    unit: String,
    avg: String,
    min: String,
    max: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "$label ($unit)",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "المتوسط: $avg",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "الأدنى: $min",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "الأعلى: $max",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun ComparisonRow(
    metric: String,
    cpuValue: String,
    gpuValue: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = metric,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1.1f)
        )
        Text(
            text = "CPU: $cpuValue",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "GPU: $gpuValue",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1.1f)
        )
    }
}

private fun formatDecimal(value: Double, decimals: Int): String =
    String.format(Locale.US, "%.${decimals}f", value)
