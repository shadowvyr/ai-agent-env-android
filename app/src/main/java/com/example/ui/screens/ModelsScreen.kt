package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
    onOpenBenchmark: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val openGgufLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportModelUri(uri)
    }

    val activeModel = models.firstOrNull { it.id == runtimeState.activeModelId }
    val isAnyLoading = runtimeState.phase == EnginePhase.LOADING

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(vertical = 18.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "النماذج المحلية",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onOpenBenchmark,
                            modifier = Modifier.testTag("models_open_benchmark_button")
                        ) {
                            Icon(Icons.Default.Speed, contentDescription = "قياس أداء النموذج")
                        }
                        IconButton(
                            onClick = onRefreshMemory,
                            modifier = Modifier.testTag("refresh_ram_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "تحديث الذاكرة")
                        }
                    }
                }
                Text(
                    text = when {
                        runtimeState.nativeAvailability != NativeEngineAvailability.AVAILABLE ->
                            "محرك llama.cpp غير متاح في هذه الحزمة."
                        isAnyLoading -> "جاري تحميل النموذج… قد يستغرق قليلاً حسب حجمه."
                        activeModel != null -> "يعمل الآن: ${activeModel.displayName}"
                        else -> "اختر نموذجاً واضغط تشغيل. لن يبدأ أي نموذج تلقائياً."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Dedicated Live Performance & RAM Telemetry Block (moved here from chat topbar)
        item {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "سرعة التوليد",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (runtimeState.lastTokensPerSecond > 0f) {
                                    "${"%.1f".format(runtimeState.lastTokensPerSecond)} tok/s"
                                } else {
                                    "— tok/s"
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "ذاكرة التطبيق (RAM)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${runtimeState.processRamMb} MB",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (runtimeState.totalRamMb > 0L) {
                            StatusPill(
                                text = "المتاح: ${runtimeState.availableRamMb} / ${runtimeState.totalRamMb} MB",
                                containerColor = MaterialTheme.colorScheme.background,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusPill(
                            text = when {
                                runtimeState.gpuAccelerationActive ->
                                    "GPU • ${runtimeState.gpuDeviceName} • ${runtimeState.activeGpuLayers} طبقة"
                                runtimeState.supportsGpuOffload -> "GPU متاح"
                                else -> "CPU"
                            },
                            containerColor = MaterialTheme.colorScheme.background,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                        if (activeModel != null) {
                            StatusPill(
                                text = "سياق ${runtimeState.activeContextTokens} • خيوط ${runtimeState.activeThreads}",
                                containerColor = MaterialTheme.colorScheme.background,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        item {
            if (importState.isImporting) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        progress = { (importState.progressPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = importState.statusText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                FilledTonalButton(
                    onClick = { openGgufLauncher.launch(arrayOf("*/*")) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("import_gguf_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("استيراد نموذج GGUF")
                }
            }
        }

        if (models.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp, horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "لا توجد نماذج بعد",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "استورد ملف .gguf (يفضّل Q4_K_M بحجم 1B–4B) وسيظهر هنا للتشغيل بضغطة واحدة.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(models, key = { it.id }) { model ->
                ModelItemBlock(
                    model = model,
                    runtimeState = runtimeState,
                    configuredContextTokens = configuredContextTokens,
                    kvCacheQuantizedQ8 = kvCacheQuantizedQ8,
                    isVerifying = verifyingModelId == model.id,
                    onVerifyModel = onVerifyModel,
                    onLoadOrSwitchModel = onLoadOrSwitchModel,
                    onUnloadModel = onUnloadModel,
                    onDeleteModel = onDeleteModel
                )
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelItemBlock(
    model: ModelEntity,
    runtimeState: EngineRuntimeState,
    configuredContextTokens: Int,
    kvCacheQuantizedQ8: Boolean,
    isVerifying: Boolean,
    onVerifyModel: (ModelEntity) -> Unit,
    onLoadOrSwitchModel: (ModelEntity) -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteModel: (ModelEntity) -> Unit
) {
    val isActive = runtimeState.activeModelId == model.id &&
        (runtimeState.phase == EnginePhase.READY || runtimeState.phase == EnginePhase.GENERATING)
    val isLoading = runtimeState.activeModelId == model.id && runtimeState.phase == EnginePhase.LOADING
    val effectiveCtx = configuredContextTokens.coerceIn(512, GgufInspector.MAX_RUNTIME_CONTEXT_TOKENS)
    val estimatedRamMb = GgufInspector.estimateMemoryForModel(model, effectiveCtx, kvCacheQuantizedQ8)
    val sizeMb = model.fileSizeBytes / (1024 * 1024)
    val isCompatible = model.compatibilityStatus == CompatibilityStatus.COMPATIBLE ||
        model.compatibilityStatus == CompatibilityStatus.PENDING_VERIFICATION

    Surface(
        color = if (isActive) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.36f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${model.quantizationLabel} • $sizeMb MB • RAM ~$estimatedRamMb MB",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isActive) {
                    StatusPill(
                        text = "يعمل الآن",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        dotColor = MaterialTheme.colorScheme.primary
                    )
                } else if (model.compatibilityStatus == CompatibilityStatus.COMPATIBLE) {
                    StatusPill(
                        text = "جاهز",
                        containerColor = MaterialTheme.colorScheme.background,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        dotColor = MaterialTheme.colorScheme.primary
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusPill(
                    text = model.architecture,
                    containerColor = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
                StatusPill(
                    text = "سياق $effectiveCtx",
                    containerColor = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (runtimeState.supportsGpuOffload) {
                    StatusPill(
                        text = "Vulkan GPU",
                        containerColor = MaterialTheme.colorScheme.background,
                        contentColor = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (model.compatibilityStatus != CompatibilityStatus.COMPATIBLE &&
                model.compatibilityStatus != CompatibilityStatus.PENDING_VERIFICATION
            ) {
                Text(
                    text = model.compatibilityMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (isVerifying || isLoading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = if (isLoading) "جاري تحميل النموذج…" else "جاري اختبار النموذج…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isActive) {
                    FilledTonalButton(
                        onClick = onUnloadModel,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("unload_model_button_${model.id}")
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("إيقاف النموذج")
                    }
                } else {
                    Button(
                        onClick = { onLoadOrSwitchModel(model) },
                        enabled = !isLoading && !isVerifying && isCompatible,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("load_model_button_${model.id}")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when {
                                isLoading -> "جاري التحميل…"
                                runtimeState.activeModelId != null -> "تبديل وتشغيل"
                                else -> "تشغيل النموذج"
                            }
                        )
                    }
                    IconButton(
                        onClick = { onVerifyModel(model) },
                        enabled = !isLoading && !isVerifying && isCompatible,
                        modifier = Modifier.testTag("verify_model_button_${model.id}")
                    ) {
                        Icon(Icons.Default.VerifiedUser, contentDescription = "اختبار النموذج")
                    }
                }
                IconButton(
                    onClick = { onDeleteModel(model) },
                    enabled = !isVerifying && !isActive,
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
