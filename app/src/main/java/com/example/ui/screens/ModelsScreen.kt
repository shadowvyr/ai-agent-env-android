package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.database.ModelEntity
import com.example.core.model.CompatibilityStatus
import com.example.core.model.EnginePhase
import com.example.core.model.EngineRuntimeState
import com.example.core.model.NativeEngineAvailability
import com.example.engine.GgufInspector
import com.example.ui.ImportProgressUi
import com.example.ui.components.StatusPill

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelsScreen(
    models: List<ModelEntity>,
    runtimeState: EngineRuntimeState,
    configuredContextTokens: Int,
    kvCacheQuantizedQ8: Boolean,
    verifyingModelId: String?,
    importState: ImportProgressUi,
    onImportModelUri: (Uri) -> Unit,
    onVerifyModel: (ModelEntity) -> Unit,
    onLoadOrSwitchModel: (ModelEntity) -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteModel: (ModelEntity) -> Unit,
    onRefreshMemory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val openGgufLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportModelUri(uri)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        // Engine & Memory Diagnostics Card
        item {
            val isNativeReady = runtimeState.nativeAvailability == NativeEngineAvailability.AVAILABLE
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(
                    1.dp,
                    if (isNativeReady) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                    else MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f)
                )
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
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (isNativeReady) Icons.Default.CheckCircle else Icons.Default.Warning,
                                contentDescription = null,
                                tint = if (isNativeReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                            )
                            Text(
                                text = "حالة محرك llama.cpp (arm64-v8a)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(
                            onClick = onRefreshMemory,
                            modifier = Modifier.testTag("refresh_ram_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "تحديث الذاكرة")
                        }
                    }

                    Text(
                        text = runtimeState.nativeStatusMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusPill(
                            text = when {
                                runtimeState.gpuAccelerationActive -> "Vulkan GPU: نشط (${runtimeState.gpuDeviceName}, ${runtimeState.activeGpuLayers} طبقة)"
                                runtimeState.supportsGpuOffload -> "Vulkan GPU: متاح (فعّله من الإعدادات)"
                                else -> "Vulkan GPU: غير مدمج (CPU SIMD)"
                            },
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.secondary
                        )
                        if (runtimeState.processRamMb > 0L) {
                            StatusPill(
                                text = "استهلاك التطبيق: ${runtimeState.processRamMb} MB",
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        if (runtimeState.lastTokensPerSecond > 0f) {
                            StatusPill(
                                text = "${"%.1f".format(runtimeState.lastTokensPerSecond)} tok/s",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "الذاكرة المتاحة: ${runtimeState.availableRamMb} MB",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "الإجمالي: ${runtimeState.totalRamMb} MB",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (runtimeState.totalRamMb > 0L) {
                        val usedFraction = ((runtimeState.totalRamMb - runtimeState.availableRamMb).toFloat() / runtimeState.totalRamMb.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { usedFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                        )
                    }
                }
            }
        }

        // Import Action Card
        item {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "استيراد نموذج GGUF من الهاتف",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "يتم نسخ الملف إلى مساحة التطبيق الخاصة وفحص الترويسة السحرية (GGUF) والمعمارية والتكميم وقالب المحادثة تلقائياً.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (importState.isImporting) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LinearProgressIndicator(
                                progress = { (importState.progressPercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = importState.statusText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    } else {
                        Button(
                            onClick = { openGgufLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("import_gguf_button")
                        ) {
                            Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("اختيار ملف .gguf من ذاكرة الهاتف")
                        }
                    }
                }
            }
        }

        if (models.isEmpty()) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Memory,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "لا توجد نماذج مستوردة بعد",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "اضغط على زر الاستيراد أعلاه لإضافة نموذج GGUF مثل Qwen2.5 أو Llama-3 أو Gemma (يفضّل 1B–3B بترميز Q4_K_M).",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(models, key = { it.id }) { model ->
                val isActive = runtimeState.activeModelId == model.id &&
                    (runtimeState.phase == EnginePhase.READY || runtimeState.phase == EnginePhase.GENERATING)
                val isLoading = runtimeState.activeModelId == model.id && runtimeState.phase == EnginePhase.LOADING
                val isVerifying = verifyingModelId == model.id
                val effectiveCtx = configuredContextTokens.coerceIn(512, GgufInspector.MAX_RUNTIME_CONTEXT_TOKENS)
                val liveEstimatedRamMb = GgufInspector.estimateMemoryForModel(model, effectiveCtx, kvCacheQuantizedQ8)

                val (badgeBg, badgeFg, badgeLabel) = when (model.compatibilityStatus) {
                    CompatibilityStatus.COMPATIBLE -> Triple(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.onPrimaryContainer,
                        "متوافق ومختبَر"
                    )
                    CompatibilityStatus.PENDING_VERIFICATION -> Triple(
                        MaterialTheme.colorScheme.secondaryContainer,
                        MaterialTheme.colorScheme.onSecondaryContainer,
                        "بانتظار الاختبار"
                    )
                    CompatibilityStatus.WARNING_HIGH_MEMORY -> Triple(
                        MaterialTheme.colorScheme.tertiaryContainer,
                        MaterialTheme.colorScheme.onTertiaryContainer,
                        "ذاكرة مرتفعة"
                    )
                    CompatibilityStatus.VERIFICATION_FAILED -> Triple(
                        MaterialTheme.colorScheme.errorContainer,
                        MaterialTheme.colorScheme.onErrorContainer,
                        "فشل الاختبار"
                    )
                    else -> Triple(
                        MaterialTheme.colorScheme.errorContainer,
                        MaterialTheme.colorScheme.onErrorContainer,
                        "غير متوافق"
                    )
                }

                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.large,
                    border = BorderStroke(
                        1.dp,
                        if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    )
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = model.displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${model.fileName} • ${model.fileSizeBytes / (1024 * 1024)} MB",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            StatusPill(text = badgeLabel, containerColor = badgeBg, contentColor = badgeFg)
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatusPill(
                                text = "المعمارية: ${model.architecture}",
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            )
                            StatusPill(
                                text = "التكميم: ${model.quantizationLabel}",
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.secondary
                            )
                            StatusPill(
                                text = "السياق الفعلي: $effectiveCtx",
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            )
                            StatusPill(
                                text = "RAM المقدرة: ~${liveEstimatedRamMb}MB",
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            StatusPill(
                                text = "القالب: ${model.detectedTemplate.name}",
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Text(
                            text = if (isVerifying) "جاري اختبار تحميل التنسورات وتوليد النص عبر llama.cpp..." else model.compatibilityMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (isVerifying) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isActive) {
                                OutlinedButton(
                                    onClick = onUnloadModel,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("unload_model_button_${model.id}")
                                ) {
                                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("إيقاف النموذج")
                                }
                            } else {
                                Button(
                                    onClick = { onLoadOrSwitchModel(model) },
                                    enabled = !isLoading && !isVerifying,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("load_model_button_${model.id}")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        when {
                                            isLoading -> "جاري التحميل..."
                                            isVerifying -> "جاري الاختبار..."
                                            runtimeState.activeModelId != null -> "تبديل وتشغيل"
                                            else -> "تشغيل النموذج"
                                        }
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onVerifyModel(model) },
                                    enabled = !isLoading && !isVerifying &&
                                        model.compatibilityStatus != CompatibilityStatus.INCOMPATIBLE_ARCHITECTURE &&
                                        model.compatibilityStatus != CompatibilityStatus.UNSUPPORTED_FORMAT &&
                                        model.compatibilityStatus != CompatibilityStatus.MISSING_FILE,
                                    modifier = Modifier.testTag("verify_model_button_${model.id}")
                                ) {
                                    Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("اختبار")
                                }
                            }
                            IconButton(
                                onClick = { onDeleteModel(model) },
                                enabled = !isVerifying,
                                modifier = Modifier.testTag("delete_model_button_${model.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "حذف النموذج",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
