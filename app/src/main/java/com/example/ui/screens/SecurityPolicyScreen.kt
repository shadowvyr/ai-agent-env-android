package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.database.EngineSettings
import com.example.core.database.ToolPermissionPolicyEntity
import com.example.core.database.recommendedCpuThreads
import com.example.core.model.EngineRuntimeState
import com.example.core.model.ToolKind
import com.example.core.model.ToolPermissionMode
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SecurityPolicyScreen(
    policies: List<ToolPermissionPolicyEntity>,
    settings: EngineSettings,
    runtimeState: EngineRuntimeState,
    onUpdateToolPolicy: (ToolKind, ToolPermissionMode) -> Unit,
    onResetSessionApprovals: () -> Unit,
    onClearWorkspace: () -> Unit,
    onUpdateContextTokens: (Int) -> Unit,
    onUpdateThreadCount: (Int) -> Unit,
    onUpdateFlashAttention: (Boolean) -> Unit,
    onUpdateKvCacheQ8: (Boolean) -> Unit,
    onUpdateGpuAcceleration: (Boolean) -> Unit,
    onUpdateGpuOffloadLayers: (Int) -> Unit,
    onUpdateTemperature: (Float) -> Unit,
    onUpdateMaxSteps: (Int) -> Unit,
    onUpdateAutoInjectMemory: (Boolean) -> Unit,
    onUpdateDarkTheme: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val cpuCores = remember { Runtime.getRuntime().availableProcessors().coerceAtLeast(1) }
    val maxThreadsSlider = cpuCores.coerceIn(4, 16)
    val recommendedThreads = remember(cpuCores) { recommendedCpuThreads(cpuCores) }
    val threadPresets = remember(cpuCores, recommendedThreads) {
        listOf(2, 4, recommendedThreads, 6, 8, cpuCores)
            .filter { it in 1..maxThreadsSlider }
            .distinct()
            .sorted()
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Speed, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "تسريع الاستدلال وإعدادات المحرك المحلي",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Context Tokens
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "طول نافذة السياق (n_ctx): ${settings.contextTokens} رمز (الافتراضي الموصى به 2048–4096)",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(2048, 4096, 8192).forEach { preset ->
                                FilterChip(
                                    selected = settings.contextTokens == preset,
                                    onClick = { onUpdateContextTokens(preset) },
                                    label = { Text("$preset") }
                                )
                            }
                        }
                        Slider(
                            value = settings.contextTokens.toFloat(),
                            onValueChange = { onUpdateContextTokens((it / 512f).roundToInt() * 512) },
                            valueRange = 512f..8192f,
                            steps = 14
                        )
                    }

                    // Thread count with device-core awareness
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "خيوط المعالج (Threads): ${settings.threadCount} من أصل $cpuCores نواة (الموصى به لهاتفك: $recommendedThreads)",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            threadPresets.forEach { preset ->
                                val label = if (preset == recommendedThreads) "$preset (موصى به)" else "$preset"
                                FilterChip(
                                    selected = settings.threadCount == preset,
                                    onClick = { onUpdateThreadCount(preset) },
                                    label = { Text(label) }
                                )
                            }
                        }
                        Slider(
                            value = settings.threadCount.toFloat().coerceIn(1f, maxThreadsSlider.toFloat()),
                            onValueChange = { onUpdateThreadCount(it.roundToInt()) },
                            valueRange = 1f..maxThreadsSlider.toFloat(),
                            steps = (maxThreadsSlider - 2).coerceAtLeast(0)
                        )
                    }

                    // Flash Attention
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Flash Attention", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "تسريع الانتباه وتقليل الذاكرة الوسيطة (يُفعّل مع تحميل النموذج التالي)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.flashAttentionEnabled,
                            onCheckedChange = onUpdateFlashAttention,
                            modifier = Modifier.testTag("flash_attention_switch")
                        )
                    }

                    // KV Cache Q8_0
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("تكميم ذاكرة السياق KV Cache (Q8_0)", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "يخفض استهلاك RAM لذاكرة K/V بنحو النصف دون فقدان ملحوظ في الدقة",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.kvCacheQuantizedQ8,
                            onCheckedChange = onUpdateKvCacheQ8,
                            modifier = Modifier.testTag("kv_q8_switch")
                        )
                    }

                    // GPU acceleration (Vulkan) — Mali-G720 / Adreno etc.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("تسريع GPU عبر Vulkan", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (runtimeState.supportsGpuOffload) {
                                    "الوضع الجزئي الموصى به: سرعة أعلى من CPU بدون سخونة زائدة. الكل = أسرع لكن أثقل على الحرارة."
                                } else {
                                    "غير مدمج في هذه الحزمة — يعمل المحرك على CPU (SIMD)"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.gpuAccelerationEnabled && runtimeState.supportsGpuOffload,
                            onCheckedChange = onUpdateGpuAcceleration,
                            enabled = runtimeState.supportsGpuOffload,
                            modifier = Modifier.testTag("gpu_accel_switch")
                        )
                    }

                    if (settings.gpuAccelerationEnabled && runtimeState.supportsGpuOffload) {
                        Column {
                            Text(
                                text = "طبقات GPU المفروغة: ${if (settings.gpuOffloadLayers >= 999) "الكل" else settings.gpuOffloadLayers}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Slider(
                                value = settings.gpuOffloadLayers.toFloat().coerceIn(0f, 999f),
                                onValueChange = { onUpdateGpuOffloadLayers(it.roundToInt().coerceIn(0, 999)) },
                                valueRange = 0f..99f,
                                steps = 98,
                                modifier = Modifier.testTag("gpu_layers_slider")
                            )
                            Text(
                                text = "أعد تحميل النموذج لتطبيق تغيير الطبقات. النموذج الحالي: " +
                                    if (runtimeState.gpuAccelerationActive) {
                                        "GPU نشط (${runtimeState.gpuDeviceName}, ${runtimeState.activeGpuLayers} طبقة)"
                                    } else {
                                        "CPU"
                                    },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Honest Hardware & Vulkan GPU Status Summary
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (runtimeState.supportsGpuOffload) {
                                    "تسريع GPU (Vulkan): متاح ومفعّل"
                                } else {
                                    "تسريع GPU (Vulkan): غير مفعّل في هذه الحزمة"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = if (runtimeState.supportsGpuOffload) {
                                    runtimeState.nativeStatusMessage
                                } else {
                                    "يعتمد المحرك حالياً على حزم ARM64 CPU SIMD الديناميكية (DOTPROD / FP16 / I8MM)."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Temperature
                    Column {
                        Text(
                            text = "درجة الحرارة (Temperature): ${"%.2f".format(settings.temperature)}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Slider(
                            value = settings.temperature,
                            onValueChange = onUpdateTemperature,
                            valueRange = 0.0f..1.2f
                        )
                    }

                    // Max agent steps
                    Column {
                        Text(
                            text = "الحد الأقصى لخطوات الوكيل: ${settings.maxAgentSteps}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Slider(
                            value = settings.maxAgentSteps.toFloat(),
                            onValueChange = { onUpdateMaxSteps(it.roundToInt()) },
                            valueRange = 2f..12f,
                            steps = 9
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("حقن الذاكرة الدائمة تلقائياً", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "إدراج الحقائق ذات الصلة في موجه الوكيل",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.autoInjectMemory,
                            onCheckedChange = onUpdateAutoInjectMemory
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("المظهر الداكن الهندسي", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "تبديل بين المظهر الداكن والفاتح",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.darkThemeEnabled,
                            onCheckedChange = onUpdateDarkTheme,
                            modifier = Modifier.testTag("dark_theme_switch")
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onResetSessionApprovals,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("reset_session_approvals_button")
                ) {
                    Icon(Icons.Default.LockReset, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("تصفير أذونات الجلسة")
                }
                OutlinedButton(
                    onClick = onClearWorkspace,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("clear_workspace_button")
                ) {
                    Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("تنظيف مساحة العمل")
                }
            }
        }

        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                Text(
                    text = "سياسات الصلاحيات لكل أداة",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        items(policies, key = { it.toolKind.name }) { policy ->
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${policy.toolKind.arabicName} (${policy.toolKind.toolId})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToolPermissionMode.entries.forEach { mode ->
                            FilterChip(
                                selected = policy.mode == mode,
                                onClick = { onUpdateToolPolicy(policy.toolKind, mode) },
                                label = { Text(mode.arabicLabel) }
                            )
                        }
                    }
                }
            }
        }
    }
}
