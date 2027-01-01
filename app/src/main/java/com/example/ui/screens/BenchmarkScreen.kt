package com.example.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.database.BenchmarkResultEntity
import com.example.core.database.ModelEntity
import com.example.core.model.BenchmarkAccelerator
import com.example.core.model.BenchmarkStatsCalculator
import com.example.core.model.EngineRuntimeState
import com.example.ui.BenchmarkUiState
import com.example.ui.components.BenchmarkResultsBottomSheet
import com.example.ui.components.GpuVsCpuComparisonCard
import com.example.ui.components.StatusPill
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BenchmarkScreen(
    models: List<ModelEntity>,
    savedResults: List<BenchmarkResultEntity>,
    runtimeState: EngineRuntimeState,
    benchmarkState: BenchmarkUiState,
    effectiveContextTokens: Int,
    onNavigateBack: () -> Unit,
    onOpenModelsLibrary: () -> Unit,
    onRefreshThermal: () -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectAccelerator: (BenchmarkAccelerator) -> Unit,
    onPrefillSliderChange: (Int) -> Unit,
    onPrefillInputChange: (String) -> Unit,
    onNormalizePrefill: () -> Unit,
    onDecodeSliderChange: (Int) -> Unit,
    onDecodeInputChange: (String) -> Unit,
    onNormalizeDecode: () -> Unit,
    onRunCountSliderChange: (Int) -> Unit,
    onRunCountInputChange: (String) -> Unit,
    onNormalizeRunCount: () -> Unit,
    onStartBenchmark: () -> Unit,
    onCancelBenchmark: () -> Unit,
    onOpenResults: (BenchmarkResultEntity?) -> Unit,
    onDismissResults: () -> Unit,
    onDeleteResult: (String) -> Unit,
    onCopySuccess: () -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(Unit) {
        onRefreshThermal()
    }

    val selectedModel = remember(models, benchmarkState.selectedModelId) {
        models.firstOrNull { it.id == benchmarkState.selectedModelId }
    }

    val currentPrefill = benchmarkState.prefillInput.toIntOrNull() ?: benchmarkState.prefillTokens
    val currentDecode = benchmarkState.decodeInput.toIntOrNull() ?: benchmarkState.decodeTokens
    val totalRequestedTokens = currentPrefill + currentDecode
    val exceedsContext = selectedModel != null && totalRequestedTokens > effectiveContextTokens

    val hasAnyResult = benchmarkState.activeViewingResult != null || savedResults.isNotEmpty()
    val canStart = !benchmarkState.isRunning &&
        selectedModel != null &&
        !exceedsContext &&
        !benchmarkState.thermalSnapshot.isSevereOrHigher

    val comparisonPair = remember(savedResults, selectedModel?.id, benchmarkState.prefillTokens, benchmarkState.decodeTokens) {
        BenchmarkStatsCalculator.findComparisonPair(
            results = savedResults,
            modelId = selectedModel?.id,
            prefillTokens = benchmarkState.prefillTokens,
            decodeTokens = benchmarkState.decodeTokens
        )
    }

    var modelMenuExpanded by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            CenterAlignedTopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("benchmark_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع"
                        )
                    }
                },
                title = {
                    Text(
                        text = "قياس أداء النموذج",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    val thermal = benchmarkState.thermalSnapshot
                    StatusPill(
                        text = thermal.arabicLabel,
                        containerColor = if (thermal.isSevereOrHigher) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        contentColor = if (thermal.isSevereOrHigher) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(vertical = 14.dp)
        ) {
            // Model Picker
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
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Memory,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "النموذج المستورد",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "السياق: $effectiveContextTokens",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        if (models.isEmpty()) {
                            Text(
                                text = "لا توجد نماذج GGUF مستوردة بعد. استورد نموذجاً لقياس أدائه.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FilledTonalButton(
                                onClick = onOpenModelsLibrary,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("فتح مكتبة النماذج")
                            }
                        } else {
                            ExposedDropdownMenuBox(
                                expanded = modelMenuExpanded && !benchmarkState.isRunning,
                                onExpandedChange = {
                                    if (!benchmarkState.isRunning) modelMenuExpanded = it
                                }
                            ) {
                                TextField(
                                    value = selectedModel?.displayName ?: "اختر نموذجاً",
                                    onValueChange = {},
                                    readOnly = true,
                                    enabled = !benchmarkState.isRunning,
                                    supportingText = selectedModel?.let { m ->
                                        {
                                            Text(
                                                text = "${m.architecture} • ${m.quantizationLabel} • سياق النموذج: ${m.contextLength}",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    },
                                    trailingIcon = {
                                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = modelMenuExpanded)
                                    },
                                    shape = RoundedCornerShape(16.dp),
                                    colors = TextFieldDefaults.colors(
                                        focusedContainerColor = MaterialTheme.colorScheme.background,
                                        unfocusedContainerColor = MaterialTheme.colorScheme.background,
                                        disabledContainerColor = MaterialTheme.colorScheme.background,
                                        focusedIndicatorColor = Color.Transparent,
                                        unfocusedIndicatorColor = Color.Transparent,
                                        disabledIndicatorColor = Color.Transparent
                                    ),
                                    modifier = Modifier
                                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                        .fillMaxWidth()
                                        .testTag("benchmark_model_dropdown")
                                )
                                ExposedDropdownMenu(
                                    expanded = modelMenuExpanded && !benchmarkState.isRunning,
                                    onDismissRequest = { modelMenuExpanded = false },
                                    containerColor = MaterialTheme.colorScheme.surface
                                ) {
                                    models.forEach { m ->
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(m.displayName, fontWeight = FontWeight.SemiBold)
                                                    Text(
                                                        text = "${m.architecture} • ${m.quantizationLabel} • ${m.estimatedRamMb} MB RAM",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            },
                                            onClick = {
                                                onSelectModel(m.id)
                                                modelMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Accelerator Selector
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
                        Text(
                            text = "المسرّع (Accelerator)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            val options = BenchmarkAccelerator.entries
                            options.forEachIndexed { idx, accel ->
                                SegmentedButton(
                                    selected = benchmarkState.accelerator == accel,
                                    onClick = { onSelectAccelerator(accel) },
                                    enabled = !benchmarkState.isRunning,
                                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = options.size),
                                    modifier = Modifier.testTag("benchmark_accel_${accel.id.lowercase()}")
                                ) {
                                    Text(accel.shortLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        Text(
                            text = if (benchmarkState.accelerator == BenchmarkAccelerator.GPU) {
                                if (runtimeState.supportsGpuOffload) {
                                    "سيتم نقل طبقات النموذج إلى مسرّع Vulkan GPU لقياس الأداء الفعلي."
                                } else {
                                    "تنبيه: محرك llama.cpp الحالي مبني بدون دعم Vulkan (GGML_VULKAN=OFF). سيظهر سبب الفشل عند التشغيل ولن تُسجّل نتيجة CPU على أنها GPU."
                                }
                            } else {
                                "التشغيل على CPU: نقل 0 طبقات إلى GPU مع استخدام 4 خيوط معالجة."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Three Synchronized Slider + Numeric Controls
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        SynchronizedSliderNumberControl(
                            title = "Prefill tokens",
                            subtitle = "معالجة الإدخال (16 – 4000)",
                            value = benchmarkState.prefillTokens,
                            textValue = benchmarkState.prefillInput,
                            min = BenchmarkUiState.MIN_PREFILL,
                            max = BenchmarkUiState.MAX_PREFILL,
                            enabled = !benchmarkState.isRunning,
                            sliderTag = "benchmark_prefill_slider",
                            inputTag = "benchmark_prefill_input",
                            onSliderChange = onPrefillSliderChange,
                            onTextChange = onPrefillInputChange,
                            onNormalize = onNormalizePrefill
                        )

                        SynchronizedSliderNumberControl(
                            title = "Decode tokens",
                            subtitle = "توليد الرموز مع تجاهل EOG (16 – 1024)",
                            value = benchmarkState.decodeTokens,
                            textValue = benchmarkState.decodeInput,
                            min = BenchmarkUiState.MIN_DECODE,
                            max = BenchmarkUiState.MAX_DECODE,
                            enabled = !benchmarkState.isRunning,
                            sliderTag = "benchmark_decode_slider",
                            inputTag = "benchmark_decode_input",
                            onSliderChange = onDecodeSliderChange,
                            onTextChange = onDecodeInputChange,
                            onNormalize = onNormalizeDecode
                        )

                        SynchronizedSliderNumberControl(
                            title = "Number of runs",
                            subtitle = "التكرارات مع مسح KV Cache قبل كل تشغيل (1 – 10)",
                            value = benchmarkState.runCount,
                            textValue = benchmarkState.runCountInput,
                            min = BenchmarkUiState.MIN_RUNS,
                            max = BenchmarkUiState.MAX_RUNS,
                            enabled = !benchmarkState.isRunning,
                            sliderTag = "benchmark_runs_slider",
                            inputTag = "benchmark_runs_input",
                            onSliderChange = onRunCountSliderChange,
                            onTextChange = onRunCountInputChange,
                            onNormalize = onNormalizeRunCount
                        )

                        Text(
                            text = "إجمالي الرموز المطلوبة: $totalRequestedTokens / $effectiveContextTokens رمز",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (exceedsContext) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            if (exceedsContext) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("benchmark_context_warning")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "تحذير: مجموع Prefill ($currentPrefill) + Decode ($currentDecode) = $totalRequestedTokens يتجاوز حجم السياق الفعلي ($effectiveContextTokens). قلل القيم لتفعيل زر Benchmark.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            if (benchmarkState.thermalSnapshot.isSevereOrHigher) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Thermostat,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "تم إيقاف/تعطيل القياس لأن حرارة الجهاز وصلت إلى مستوى حرج: ${benchmarkState.thermalSnapshot.arabicLabel}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onStartBenchmark,
                        enabled = canStart,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("start_benchmark_button")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Benchmark", fontWeight = FontWeight.Bold)
                    }

                    FilledTonalButton(
                        onClick = { onOpenResults(null) },
                        enabled = hasAnyResult,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("show_benchmark_results_button")
                    ) {
                        Icon(Icons.Default.Assessment, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("عرض النتائج")
                    }
                }
            }

            if (benchmarkState.isRunning) {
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
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "جاري تنفيذ القياس (المحادثة متوقفة مؤقتاً)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "${(benchmarkState.progressFraction * 100f).roundToInt()}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            LinearProgressIndicator(
                                progress = { benchmarkState.progressFraction.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                            )

                            Text(
                                text = benchmarkState.statusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                benchmarkState.modelLoadTimeMs?.let { loadMs ->
                                    StatusPill(
                                        text = "التحميل: $loadMs ms",
                                        containerColor = MaterialTheme.colorScheme.background,
                                        contentColor = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                if (benchmarkState.livePeakRamMb > 0L) {
                                    StatusPill(
                                        text = "RAM: ${benchmarkState.livePeakRamMb} MB",
                                        containerColor = MaterialTheme.colorScheme.background,
                                        contentColor = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }

                            Button(
                                onClick = onCancelBenchmark,
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cancel_benchmark_button")
                            ) {
                                Icon(Icons.Default.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("إلغاء القياس", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            benchmarkState.errorMessage?.let { err ->
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("benchmark_error_card")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            if (savedResults.isNotEmpty()) {
                item {
                    GpuVsCpuComparisonCard(comparison = comparisonPair)
                }
            }

            item {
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
                        text = "سجل النتائج المحفوظة (${savedResults.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (savedResults.isEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Text(
                            text = "لا توجد نتائج قياس محفوظة بعد. اضبط المعاملات واضغط Benchmark للبدء.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        )
                    }
                }
            } else {
                items(savedResults, key = { it.id }) { itemResult ->
                    Surface(
                        onClick = { onOpenResults(itemResult) },
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = itemResult.modelName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    StatusPill(
                                        text = BenchmarkAccelerator.fromId(itemResult.accelerator).shortLabel,
                                        containerColor = MaterialTheme.colorScheme.background,
                                        contentColor = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = "Prefill: ${String.format(Locale.US, "%.1f", itemResult.avgPrefillTps)} tok/s • Decode: ${String.format(Locale.US, "%.1f", itemResult.avgDecodeTps)} tok/s • TTFT: ${String.format(Locale.US, "%.0f", itemResult.avgTtftMs)} ms",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "التحميل: ${itemResult.modelLoadTimeMs} ms • RAM: ${itemResult.maxPeakRamMb} MB • التكرارات: ${itemResult.runCount} (${itemResult.prefillTokens}+${itemResult.decodeTokens})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onDeleteResult(itemResult.id) }) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "حذف نتيجة القياس",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        if (benchmarkState.showResultsDialog && benchmarkState.activeViewingResult != null) {
            val viewing = benchmarkState.activeViewingResult
            val sheetComparison = remember(savedResults, viewing) {
                BenchmarkStatsCalculator.findComparisonPair(
                    results = savedResults,
                    modelId = viewing.modelId,
                    prefillTokens = viewing.prefillTokens,
                    decodeTokens = viewing.decodeTokens
                )
            }
            BenchmarkResultsBottomSheet(
                result = viewing,
                comparison = sheetComparison,
                onCopied = onCopySuccess,
                onDismiss = onDismissResults
            )
        }
    }
}

@Composable
private fun SynchronizedSliderNumberControl(
    title: String,
    subtitle: String,
    value: Int,
    textValue: String,
    min: Int,
    max: Int,
    enabled: Boolean,
    sliderTag: String,
    inputTag: String,
    onSliderChange: (Int) -> Unit,
    onTextChange: (String) -> Unit,
    onNormalize: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(10.dp))
            TextField(
                value = textValue,
                onValueChange = onTextChange,
                enabled = enabled,
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.background,
                    unfocusedContainerColor = MaterialTheme.colorScheme.background,
                    disabledContainerColor = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent
                ),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        onNormalize()
                        focusManager.clearFocus()
                    }
                ),
                modifier = Modifier
                    .width(96.dp)
                    .onFocusChanged { focusState ->
                        if (!focusState.isFocused) {
                            onNormalize()
                        }
                    }
                    .testTag(inputTag)
            )
        }
        Slider(
            value = value.coerceIn(min, max).toFloat(),
            onValueChange = { onSliderChange(it.roundToInt()) },
            valueRange = min.toFloat()..max.toFloat(),
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(sliderTag)
        )
    }
}
