package com.example.engine

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.core.database.AgentRepository
import com.example.core.database.BenchmarkResultEntity
import com.example.core.database.ModelEntity
import com.example.service.ModelRuntimeService
import com.example.core.model.AgentTaskNotificationState
import com.example.core.model.BenchmarkAccelerator
import com.example.core.model.BenchmarkSingleRunResult
import com.example.core.model.BenchmarkStatsCalculator
import com.example.core.model.CompatibilityStatus
import com.example.core.model.EnginePhase
import com.example.core.model.EngineRuntimeState
import com.example.core.model.NativeEngineAvailability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

sealed interface EngineStreamEvent {
    data class Token(val text: String) : EngineStreamEvent
    data class Finished(val fullText: String, val tokensPerSecond: Float) : EngineStreamEvent
    data class Failed(val reason: String) : EngineStreamEvent
}

sealed interface BenchmarkExecutionEvent {
    data class LoadingModel(val status: String) : BenchmarkExecutionEvent
    data class ModelLoaded(val loadTimeMs: Long) : BenchmarkExecutionEvent
    data class RunStarted(val runIndex: Int, val totalRuns: Int) : BenchmarkExecutionEvent
    data class RunProgress(
        val runIndex: Int,
        val totalRuns: Int,
        val decodedTokens: Int,
        val totalDecodeTokens: Int,
        val peakRssMb: Long
    ) : BenchmarkExecutionEvent
    data class RunCompleted(val run: BenchmarkSingleRunResult, val totalRuns: Int) : BenchmarkExecutionEvent
    data class Completed(val entity: BenchmarkResultEntity) : BenchmarkExecutionEvent
    data class Cancelled(val reason: String, val thermalSevere: Boolean = false) : BenchmarkExecutionEvent
    data class Failed(val reason: String) : BenchmarkExecutionEvent
}

class LlamaEngineManager(
    private val context: Context,
    private val repository: AgentRepository,
    val thermalMonitor: ThermalMonitor = ThermalMonitor(context)
) {
    private val engineMutex = Mutex()
    private val jsonSerializer = Json { ignoreUnknownKeys = true }
    private var nativeHandle: Long = 0L
    @Volatile
    private var activeBenchmarkHandle: Long = 0L
    private var loadedModel: ModelEntity? = null

    private val _runtimeState = MutableStateFlow(refreshInitialState())
    val runtimeState: StateFlow<EngineRuntimeState> = _runtimeState.asStateFlow()

    private val _taskNotificationState = MutableStateFlow<AgentTaskNotificationState?>(null)
    val taskNotificationState: StateFlow<AgentTaskNotificationState?> = _taskNotificationState.asStateFlow()

    private fun refreshInitialState(): EngineRuntimeState {
        LlamaJniBridge.initializeForApp(context)
        val (availRam, totalRam) = GgufInspector.queryDeviceMemoryMb(context)
        val rssMb = LlamaJniBridge.queryProcessRssMb()
        return EngineRuntimeState(
            phase = EnginePhase.IDLE,
            nativeAvailability = LlamaJniBridge.availability,
            nativeStatusMessage = LlamaJniBridge.statusDescription,
            supportsGpuOffload = LlamaJniBridge.supportsGpuOffload,
            processRamMb = rssMb,
            availableRamMb = availRam,
            totalRamMb = totalRam
        )
    }

    fun refreshDeviceMemory() {
        val (availRam, totalRam) = GgufInspector.queryDeviceMemoryMb(context)
        val rssMb = LlamaJniBridge.queryProcessRssMb()
        _runtimeState.update {
            it.copy(
                processRamMb = rssMb,
                availableRamMb = availRam,
                totalRamMb = totalRam
            )
        }
    }

    fun setForegroundServiceActive(active: Boolean) {
        _runtimeState.update { it.copy(foregroundServiceActive = active) }
    }

    fun updateTaskNotificationState(state: AgentTaskNotificationState?) {
        _taskNotificationState.value = state
        if (state != null && state.isActive) {
            runCatching {
                val serviceIntent = Intent(context, ModelRuntimeService::class.java).apply {
                    action = ModelRuntimeService.ACTION_UPDATE_TASK_PROGRESS
                }
                ContextCompat.startForegroundService(context, serviceIntent)
            }
        }
    }

    fun clearTaskNotificationState() {
        _taskNotificationState.value = null
    }

    fun clearRuntimeNotice() {
        _runtimeState.update { it.copy(lastRuntimeNotice = null) }
    }

    suspend fun handleSystemMemoryPressure(level: Int, isLowMemory: Boolean) {
        val critical = isLowMemory || level >= 80 || level == 15
        refreshDeviceMemory()
        if (!critical) return
        if (nativeHandle != 0L || loadedModel != null) {
            abortActiveGeneration()
            unloadCurrentModel(
                noticeMessage = "تم إيقاف النموذج وتحرير الذاكرة تلقائياً استجابةً لنفاد ذاكرة النظام (OOM)."
            )
        }
    }

    suspend fun verifyModelCompatibility(
        model: ModelEntity,
        contextTokens: Int,
        threadCount: Int,
        flashAttention: Boolean = true,
        kvCacheQ8: Boolean = true,
        gpuLayers: Int = 99
    ): Result<ModelEntity> = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            refreshDeviceMemory()
            val file = File(model.localPath)
            if (!file.exists()) {
                val updated = model.copy(
                    compatibilityStatus = CompatibilityStatus.MISSING_FILE,
                    compatibilityMessage = "ملف النموذج غير موجود في ذاكرة التطبيق."
                )
                repository.upsertModel(updated)
                return@withLock Result.failure(IllegalStateException(updated.compatibilityMessage))
            }

            if (LlamaJniBridge.availability != NativeEngineAvailability.AVAILABLE) {
                return@withLock Result.failure(
                    IllegalStateException("لا يمكن إعلان التوافق: ${LlamaJniBridge.statusDescription}")
                )
            }

            val safeCtx = contextTokens.coerceIn(512, GgufInspector.MAX_RUNTIME_CONTEXT_TOKENS)
            val safeThreads = threadCount.coerceIn(1, Runtime.getRuntime().availableProcessors().coerceAtLeast(2))
            val estimatedRamMb = GgufInspector.estimateMemoryForModel(model, safeCtx, kvCacheQ8)
            val (availRamMb, _) = GgufInspector.queryDeviceMemoryMb(context)
            if (availRamMb > 0L && estimatedRamMb > (availRamMb * 1.15).toLong()) {
                val msg = "الذاكرة المتاحة (${availRamMb}MB) أقل من المطلوب للاختبار على سياق $safeCtx (~${estimatedRamMb}MB)."
                val updated = model.copy(
                    contextLength = safeCtx,
                    estimatedRamMb = estimatedRamMb,
                    compatibilityStatus = CompatibilityStatus.WARNING_HIGH_MEMORY,
                    compatibilityMessage = msg
                )
                repository.upsertModel(updated)
                return@withLock Result.failure(IllegalStateException(msg))
            }

            if (nativeHandle != 0L) {
                _runtimeState.update { it.copy(phase = EnginePhase.UNLOADING) }
                LlamaJniBridge.nativeAbortGeneration(nativeHandle)
                LlamaJniBridge.nativeUnloadModel(nativeHandle)
                nativeHandle = 0L
                loadedModel = null
            }

            _runtimeState.update {
                it.copy(
                    phase = EnginePhase.LOADING,
                    activeModelId = model.id,
                    activeModelName = model.displayName,
                    activeContextTokens = safeCtx,
                    activeThreads = safeThreads
                )
            }

            val handle = LlamaJniBridge.nativeLoadModel(
                modelPath = model.localPath,
                contextTokens = safeCtx,
                threadCount = safeThreads,
                useMmap = true,
                flashAttention = flashAttention,
                kvCacheQ8 = kvCacheQ8,
                gpuLayers = gpuLayers.coerceIn(0, 999)
            )

            if (handle == 0L) {
                val nativeErr = runCatching { LlamaJniBridge.nativeGetLastError() }
                    .getOrDefault("")
                    .ifBlank { "فشل تحميل النموذج داخل llama.cpp؛ قد تكون المعمارية أو التنسورات أو الذاكرة غير متوافقة." }
                val failedModel = model.copy(
                    contextLength = safeCtx,
                    estimatedRamMb = estimatedRamMb,
                    compatibilityStatus = CompatibilityStatus.VERIFICATION_FAILED,
                    compatibilityMessage = "فشل اختبار التحميل: $nativeErr"
                )
                repository.upsertModel(failedModel)
                _runtimeState.update {
                    it.copy(phase = EnginePhase.ERROR, activeModelId = null, activeModelName = null)
                }
                return@withLock Result.failure(IllegalStateException(failedModel.compatibilityMessage))
            }

            val actualCtx = runCatching { LlamaJniBridge.nativeGetContextLength(handle) }
                .getOrDefault(safeCtx).takeIf { it > 0 } ?: safeCtx
            val actualFootprintMb = runCatching { LlamaJniBridge.nativeGetModelMemoryFootprintMb(handle) }
                .getOrDefault(estimatedRamMb).takeIf { it > 0L } ?: estimatedRamMb
            val faActive = runCatching { LlamaJniBridge.nativeIsFlashAttentionActive(handle) }.getOrDefault(false)
            val kvQ8Active = runCatching { LlamaJniBridge.nativeIsKvCacheQuantized(handle) }.getOrDefault(false)

            val smokeResult = runGenerationSmokeTest(handle, model)
            LlamaJniBridge.nativeUnloadModel(handle)
            refreshDeviceMemory()

            if (smokeResult.isFailure) {
                val errMsg = smokeResult.exceptionOrNull()?.message ?: "فشل اختبار توليد النص."
                val failedModel = model.copy(
                    contextLength = actualCtx,
                    estimatedRamMb = actualFootprintMb,
                    compatibilityStatus = CompatibilityStatus.VERIFICATION_FAILED,
                    compatibilityMessage = "تم تحميل الملف لكن فشل توليد النص: $errMsg"
                )
                repository.upsertModel(failedModel)
                _runtimeState.update {
                    it.copy(phase = EnginePhase.ERROR, activeModelId = null, activeModelName = null)
                }
                return@withLock Result.failure(IllegalStateException(failedModel.compatibilityMessage))
            }

            val tps = smokeResult.getOrDefault(0f)
            val accelNotes = buildList {
                if (faActive) add("FA")
                if (kvQ8Active) add("KV-Q8")
            }.joinToString("+").ifBlank { "F16" }
            val verifiedModel = model.copy(
                contextLength = actualCtx,
                estimatedRamMb = actualFootprintMb,
                compatibilityStatus = CompatibilityStatus.COMPATIBLE,
                compatibilityMessage = "تم التحقق عملياً بنجاح (${model.architecture} • ${model.quantizationLabel} • $accelNotes • سياق $actualCtx • RAM ~${actualFootprintMb}MB • ${"%.1f".format(tps)} tok/s): نجح تحميل التنسورات وتوليد النص."
            )
            repository.upsertModel(verifiedModel)
            _runtimeState.update {
                it.copy(
                    phase = EnginePhase.IDLE,
                    activeModelId = null,
                    activeModelName = null,
                    activeContextTokens = actualCtx,
                    flashAttentionActive = faActive,
                    kvCacheQ8Active = kvQ8Active,
                    lastTokensPerSecond = tps
                )
            }
            Result.success(verifiedModel)
        }
    }

    suspend fun loadOrSwitchModel(
        model: ModelEntity,
        contextTokens: Int,
        threadCount: Int,
        flashAttention: Boolean = true,
        kvCacheQ8: Boolean = true,
        gpuLayers: Int = 99
    ): Result<Unit> = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            refreshDeviceMemory()
            val file = File(model.localPath)
            if (!file.exists()) {
                _runtimeState.update { it.copy(phase = EnginePhase.ERROR) }
                return@withLock Result.failure(IllegalStateException("ملف النموذج غير موجود في ذاكرة التطبيق."))
            }

            if (model.compatibilityStatus == CompatibilityStatus.UNSUPPORTED_FORMAT ||
                model.compatibilityStatus == CompatibilityStatus.INCOMPATIBLE_ARCHITECTURE ||
                model.compatibilityStatus == CompatibilityStatus.MISSING_FILE
            ) {
                return@withLock Result.failure(IllegalStateException(model.compatibilityMessage))
            }

            if (LlamaJniBridge.availability != NativeEngineAvailability.AVAILABLE) {
                return@withLock Result.failure(
                    IllegalStateException("تعذر تحميل النموذج للتشغيل: ${LlamaJniBridge.statusDescription}")
                )
            }

            val safeCtx = contextTokens.coerceIn(512, GgufInspector.MAX_RUNTIME_CONTEXT_TOKENS)
            val safeThreads = threadCount.coerceIn(1, Runtime.getRuntime().availableProcessors().coerceAtLeast(2))
            val dynamicEstimatedRam = GgufInspector.estimateMemoryForModel(model, safeCtx, kvCacheQ8)

            val (availRamMb, _) = GgufInspector.queryDeviceMemoryMb(context)
            if (availRamMb > 0L && dynamicEstimatedRam > (availRamMb * 1.15).toLong()) {
                return@withLock Result.failure(
                    IllegalStateException(
                        "الذاكرة المتاحة حالياً (${availRamMb}MB) غير كافية لتشغيل النموذج على سياق $safeCtx (يتطلب ~${dynamicEstimatedRam}MB). قلّل n_ctx أو أغلق تطبيقات أخرى."
                    )
                )
            }

            if (nativeHandle != 0L) {
                _runtimeState.update { it.copy(phase = EnginePhase.UNLOADING) }
                LlamaJniBridge.nativeAbortGeneration(nativeHandle)
                LlamaJniBridge.nativeUnloadModel(nativeHandle)
                nativeHandle = 0L
                loadedModel = null
            }

            _runtimeState.update {
                it.copy(
                    phase = EnginePhase.LOADING,
                    activeModelId = model.id,
                    activeModelName = model.displayName,
                    activeContextTokens = safeCtx,
                    activeThreads = safeThreads
                )
            }

            val handle = LlamaJniBridge.nativeLoadModel(
                modelPath = model.localPath,
                contextTokens = safeCtx,
                threadCount = safeThreads,
                useMmap = true,
                flashAttention = flashAttention,
                kvCacheQ8 = kvCacheQ8,
                gpuLayers = gpuLayers.coerceIn(0, 999)
            )

            if (handle == 0L) {
                val nativeErr = runCatching { LlamaJniBridge.nativeGetLastError() }
                    .getOrDefault("")
                    .ifBlank { "فشل محرك llama.cpp في تهيئة سياق النموذج؛ تأكد من كفاية الذاكرة وتوافق التنسورات." }
                repository.upsertModel(
                    model.copy(
                        contextLength = safeCtx,
                        estimatedRamMb = dynamicEstimatedRam,
                        compatibilityStatus = CompatibilityStatus.VERIFICATION_FAILED,
                        compatibilityMessage = "فشل التحميل: $nativeErr"
                    )
                )
                _runtimeState.update {
                    it.copy(phase = EnginePhase.ERROR, activeModelId = null, activeModelName = null)
                }
                return@withLock Result.failure(IllegalStateException(nativeErr))
            }

            val actualCtx = runCatching { LlamaJniBridge.nativeGetContextLength(handle) }
                .getOrDefault(safeCtx).takeIf { it > 0 } ?: safeCtx
            val actualFootprintMb = runCatching { LlamaJniBridge.nativeGetModelMemoryFootprintMb(handle) }
                .getOrDefault(dynamicEstimatedRam).takeIf { it > 0L } ?: dynamicEstimatedRam
            val faActive = runCatching { LlamaJniBridge.nativeIsFlashAttentionActive(handle) }.getOrDefault(false)
            val kvQ8Active = runCatching { LlamaJniBridge.nativeIsKvCacheQuantized(handle) }.getOrDefault(false)
            val activeGpuLayers = runCatching { LlamaJniBridge.nativeGetActiveGpuLayers(handle) }.getOrDefault(0)
            val activeGpuDevice = runCatching { LlamaJniBridge.nativeGetActiveGpuDevice(handle) }.getOrDefault("")

            var finalModel = model
            if (model.compatibilityStatus != CompatibilityStatus.COMPATIBLE) {
                val smokeResult = runGenerationSmokeTest(handle, model)
                if (smokeResult.isFailure) {
                    val errMsg = smokeResult.exceptionOrNull()?.message ?: "فشل اختبار توليد النص الأولي."
                    LlamaJniBridge.nativeUnloadModel(handle)
                    repository.upsertModel(
                        model.copy(
                            contextLength = actualCtx,
                            estimatedRamMb = actualFootprintMb,
                            compatibilityStatus = CompatibilityStatus.VERIFICATION_FAILED,
                            compatibilityMessage = "تم تحميل التنسورات لكن فشل توليد النص: $errMsg"
                        )
                    )
                    refreshDeviceMemory()
                    _runtimeState.update {
                        it.copy(phase = EnginePhase.ERROR, activeModelId = null, activeModelName = null)
                    }
                    return@withLock Result.failure(IllegalStateException(errMsg))
                }
                val tps = smokeResult.getOrDefault(0f)
                finalModel = model.copy(
                    contextLength = actualCtx,
                    estimatedRamMb = actualFootprintMb,
                    compatibilityStatus = CompatibilityStatus.COMPATIBLE,
                    compatibilityMessage = "تم التحقق عملياً بنجاح (${model.architecture} • ${model.quantizationLabel} • سياق $actualCtx • RAM ~${actualFootprintMb}MB • ${"%.1f".format(tps)} tok/s): نجح تحميل التنسورات وتوليد النص."
                )
                repository.upsertModel(finalModel)
            }

            nativeHandle = handle
            loadedModel = finalModel
            repository.touchModelUsed(finalModel.id)
            val (availAfter, totalAfter) = GgufInspector.queryDeviceMemoryMb(context)
            val rssAfter = LlamaJniBridge.queryProcessRssMb().takeIf { it > 0L } ?: actualFootprintMb
            _runtimeState.update {
                it.copy(
                    phase = EnginePhase.READY,
                    activeModelId = finalModel.id,
                    activeModelName = finalModel.displayName,
                    flashAttentionActive = faActive,
                    kvCacheQ8Active = kvQ8Active,
                    gpuAccelerationActive = activeGpuLayers > 0,
                    activeGpuLayers = activeGpuLayers,
                    gpuDeviceName = activeGpuDevice,
                    activeContextTokens = actualCtx,
                    activeThreads = safeThreads,
                    processRamMb = rssAfter,
                    availableRamMb = availAfter,
                    totalRamMb = totalAfter,
                    lastRuntimeNotice = null
                )
            }
            runCatching {
                val serviceIntent = Intent(context, ModelRuntimeService::class.java)
                ContextCompat.startForegroundService(context, serviceIntent)
            }
            Result.success(Unit)
        }
    }

    private fun runGenerationSmokeTest(handle: Long, model: ModelEntity): Result<Float> {
        val formattedPrompt = PromptTemplateAdapter.formatConversation(
            format = model.detectedTemplate,
            systemPrompt = "Reply concisely.",
            messages = listOf(PromptMessage(role = "user", content = "Say OK"))
        )
        val stopTokens = PromptTemplateAdapter.stopTokensFor(model.detectedTemplate)
        val output = StringBuilder()
        var errorMsg: String? = null
        var generatedTokens = 0
        var tps = 0f

        LlamaJniBridge.nativeGenerateCompletion(
            handle = handle,
            formattedPrompt = formattedPrompt,
            stopTokens = stopTokens,
            temperature = 0.0f,
            maxTokens = 6,
            callback = object : TokenStreamCallback {
                override fun onToken(token: String) {
                    output.append(token)
                }

                override fun onProgress(tokensGenerated: Int, tokensPerSecond: Float, processRssMb: Long) = Unit

                override fun onCompleted(tokensGenerated: Int, tokensPerSecond: Float) {
                    generatedTokens = tokensGenerated
                    tps = tokensPerSecond
                }

                override fun onError(errorMessage: String) {
                    errorMsg = errorMessage
                }
            }
        )

        if (!errorMsg.isNullOrBlank()) {
            return Result.failure(IllegalStateException(errorMsg))
        }
        if (generatedTokens <= 0 && output.isBlank()) {
            return Result.failure(IllegalStateException("لم يولّد النموذج أي رموز نصية صالحة أثناء اختبار التشغيل."))
        }
        return Result.success(tps)
    }

    suspend fun unloadCurrentModel(noticeMessage: String? = null) = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            if (nativeHandle != 0L) {
                _runtimeState.update { it.copy(phase = EnginePhase.UNLOADING) }
                LlamaJniBridge.nativeAbortGeneration(nativeHandle)
                LlamaJniBridge.nativeUnloadModel(nativeHandle)
                nativeHandle = 0L
            }
            loadedModel = null
            refreshDeviceMemory()
            _runtimeState.update {
                it.copy(
                    phase = EnginePhase.IDLE,
                    activeModelId = null,
                    activeModelName = null,
                    flashAttentionActive = false,
                    kvCacheQ8Active = false,
                    gpuAccelerationActive = false,
                    activeGpuLayers = 0,
                    gpuDeviceName = "",
                    generatedTokensCount = 0,
                    foregroundServiceActive = false,
                    lastRuntimeNotice = noticeMessage ?: it.lastRuntimeNotice
                )
            }
            runCatching {
                context.stopService(Intent(context, ModelRuntimeService::class.java))
            }
        }
    }

    fun abortActiveGeneration() {
        val h = nativeHandle
        if (h != 0L && LlamaJniBridge.availability == NativeEngineAvailability.AVAILABLE) {
            LlamaJniBridge.nativeAbortGeneration(h)
        }
        val bh = activeBenchmarkHandle
        if (bh != 0L && LlamaJniBridge.availability == NativeEngineAvailability.AVAILABLE) {
            LlamaJniBridge.nativeAbortGeneration(bh)
        }
    }

    fun activeModelEntity(): ModelEntity? = loadedModel

    fun runModelBenchmark(
        model: ModelEntity,
        accelerator: BenchmarkAccelerator,
        contextTokens: Int,
        prefillTokens: Int,
        decodeTokens: Int,
        runCount: Int,
        flashAttention: Boolean,
        kvCacheQ8: Boolean,
        cancelSignal: AtomicBoolean
    ): Flow<BenchmarkExecutionEvent> = callbackFlow {
        val emitBlocking: (BenchmarkExecutionEvent) -> Unit = { event ->
            trySend(event)
        }

        if (thermalMonitor.isSevereOrHigher()) {
            val snap = thermalMonitor.currentSnapshot()
            emitBlocking(
                BenchmarkExecutionEvent.Cancelled(
                    reason = "لا يمكن بدء قياس الأداء: حرارة الجهاز وصلت إلى مستوى حرج (${snap.arabicLabel}).",
                    thermalSevere = true
                )
            )
            close()
            return@callbackFlow
        }

        val file = File(model.localPath)
        if (!file.exists()) {
            emitBlocking(BenchmarkExecutionEvent.Failed("ملف النموذج غير موجود على الجهاز: ${model.fileName}"))
            close()
            return@callbackFlow
        }

        if (LlamaJniBridge.availability != NativeEngineAvailability.AVAILABLE) {
            emitBlocking(BenchmarkExecutionEvent.Failed("محرك llama.cpp الأصيل غير متاح: ${LlamaJniBridge.statusDescription}"))
            close()
            return@callbackFlow
        }

        val safeCtx = contextTokens.coerceIn(512, GgufInspector.MAX_RUNTIME_CONTEXT_TOKENS)
        if (prefillTokens + decodeTokens > safeCtx) {
            emitBlocking(
                BenchmarkExecutionEvent.Failed(
                    "مجموع Prefill ($prefillTokens) + Decode ($decodeTokens) يتجاوز حجم السياق ($safeCtx)."
                )
            )
            close()
            return@callbackFlow
        }

        if (accelerator == BenchmarkAccelerator.GPU) {
            val vulkanReady = runCatching {
                LlamaJniBridge.nativeSupportsGpuOffload() && LlamaJniBridge.nativeIsVulkanDeviceAvailable()
            }.getOrDefault(false)
            if (!vulkanReady) {
                emitBlocking(
                    BenchmarkExecutionEvent.Failed(
                        "تعذّر تشغيل القياس على GPU (Vulkan): محرك llama.cpp مبني حالياً بدون Vulkan GPU (GGML_VULKAN=OFF) أو لا يتوفر جهاز Vulkan مدعوم على المعالج. لن يتم استبداله بـ CPU."
                    )
                )
                close()
                return@callbackFlow
            }
        }

        engineMutex.withLock {
            refreshDeviceMemory()
            if (nativeHandle != 0L) {
                _runtimeState.update { it.copy(phase = EnginePhase.UNLOADING) }
                LlamaJniBridge.nativeAbortGeneration(nativeHandle)
                LlamaJniBridge.nativeUnloadModel(nativeHandle)
                nativeHandle = 0L
                loadedModel = null
                runCatching { context.stopService(Intent(context, ModelRuntimeService::class.java)) }
            }

            val targetThreads = if (accelerator == BenchmarkAccelerator.CPU) {
                4
            } else {
                Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
            }
            val targetGpuLayers = if (accelerator == BenchmarkAccelerator.GPU) 99 else 0
            val requireGpu = (accelerator == BenchmarkAccelerator.GPU)

            emitBlocking(
                BenchmarkExecutionEvent.LoadingModel(
                    if (requireGpu) "جاري تحميل النموذج ونقل الطبقات إلى Vulkan GPU..."
                    else "جاري تحميل النموذج على معالج CPU (0 طبقات • 4 خيوط)..."
                )
            )

            _runtimeState.update {
                it.copy(
                    phase = EnginePhase.LOADING,
                    activeModelId = model.id,
                    activeModelName = "${model.displayName} (Benchmark)",
                    activeContextTokens = safeCtx,
                    activeThreads = targetThreads,
                    foregroundServiceActive = false
                )
            }

            val thermalAborted = AtomicBoolean(false)
            val unregisterThermal = thermalMonitor.observeSevereStatus {
                thermalAborted.set(true)
                cancelSignal.set(true)
                val h = activeBenchmarkHandle
                if (h != 0L) {
                    LlamaJniBridge.nativeAbortGeneration(h)
                }
            }

            var benchHandle = 0L
            try {
                val loadStartNs = System.nanoTime()
                benchHandle = LlamaJniBridge.nativeLoadModelForBenchmark(
                    modelPath = model.localPath,
                    contextTokens = safeCtx,
                    threadCount = targetThreads,
                    gpuLayers = targetGpuLayers,
                    requireGpuOffload = requireGpu,
                    useMmap = true,
                    flashAttention = flashAttention,
                    kvCacheQ8 = kvCacheQ8
                )
                val loadTimeMs = ((System.nanoTime() - loadStartNs) / 1_000_000L).coerceAtLeast(1L)

                if (benchHandle == 0L) {
                    val nativeErr = runCatching { LlamaJniBridge.nativeGetLastError() }.getOrDefault("")
                    val reason = if (requireGpu) {
                        nativeErr.ifBlank { "فشل نقل طبقات النموذج إلى Vulkan GPU." }
                    } else {
                        nativeErr.ifBlank { "فشل تحميل النموذج على CPU لإجراء القياس." }
                    }
                    _runtimeState.update {
                        it.copy(phase = EnginePhase.ERROR, activeModelId = null, activeModelName = null)
                    }
                    emitBlocking(BenchmarkExecutionEvent.Failed(reason))
                    return@withLock
                }

                activeBenchmarkHandle = benchHandle
                val actualCtx = runCatching { LlamaJniBridge.nativeGetContextLength(benchHandle) }
                    .getOrDefault(safeCtx).takeIf { it > 0 } ?: safeCtx
                val faActive = runCatching { LlamaJniBridge.nativeIsFlashAttentionActive(benchHandle) }.getOrDefault(false)
                val kvQ8Active = runCatching { LlamaJniBridge.nativeIsKvCacheQuantized(benchHandle) }.getOrDefault(false)

                _runtimeState.update {
                    it.copy(
                        phase = EnginePhase.GENERATING,
                        activeContextTokens = actualCtx,
                        activeThreads = targetThreads,
                        flashAttentionActive = faActive,
                        kvCacheQ8Active = kvQ8Active,
                        generatedTokensCount = 0
                    )
                }

                emitBlocking(BenchmarkExecutionEvent.ModelLoaded(loadTimeMs))

                val completedRuns = mutableListOf<BenchmarkSingleRunResult>()
                var fatalError: String? = null
                var abortedReason: String? = null

                for (runIdx in 1..runCount) {
                    currentCoroutineContext().ensureActive()
                    if (thermalAborted.get() || thermalMonitor.isSevereOrHigher()) {
                        thermalAborted.set(true)
                        abortedReason = "تم إيقاف قياس الأداء تلقائياً لأن حرارة الجهاز وصلت إلى مستوى حرج (SEVERE)."
                        break
                    }
                    if (cancelSignal.get()) {
                        abortedReason = "تم إلغاء قياس الأداء بناءً على طلب المستخدم."
                        break
                    }

                    emitBlocking(BenchmarkExecutionEvent.RunStarted(runIdx, runCount))

                    var runError: String? = null
                    var runCancelled = false
                    var singleResult: BenchmarkSingleRunResult? = null

                    LlamaJniBridge.nativeRunBenchmark(
                        handle = benchHandle,
                        prefillTokens = prefillTokens,
                        decodeTokens = decodeTokens,
                        callback = object : BenchmarkJniCallback {
                            override fun onBenchmarkProgress(
                                decodedTokens: Int,
                                totalDecodeTokens: Int,
                                peakRssMb: Long
                            ) {
                                if (thermalMonitor.isSevereOrHigher()) {
                                    thermalAborted.set(true)
                                    cancelSignal.set(true)
                                    LlamaJniBridge.nativeAbortGeneration(benchHandle)
                                    return
                                }
                                if (cancelSignal.get()) {
                                    LlamaJniBridge.nativeAbortGeneration(benchHandle)
                                    return
                                }
                                _runtimeState.update { st ->
                                    st.copy(
                                        generatedTokensCount = decodedTokens,
                                        processRamMb = if (peakRssMb > 0L) peakRssMb else st.processRamMb
                                    )
                                }
                                emitBlocking(
                                    BenchmarkExecutionEvent.RunProgress(
                                        runIndex = runIdx,
                                        totalRuns = runCount,
                                        decodedTokens = decodedTokens,
                                        totalDecodeTokens = totalDecodeTokens,
                                        peakRssMb = peakRssMb
                                    )
                                )
                            }

                            override fun onBenchmarkCompleted(
                                prefillTps: Double,
                                decodeTps: Double,
                                ttftMs: Double,
                                peakRssMb: Long,
                                prefillMs: Double,
                                decodeMs: Double
                            ) {
                                val resolvedRss = if (peakRssMb > 0L) peakRssMb else LlamaJniBridge.queryProcessRssMb()
                                singleResult = BenchmarkSingleRunResult(
                                    runIndex = runIdx,
                                    prefillTokens = prefillTokens,
                                    decodeTokens = decodeTokens,
                                    prefillDurationMs = prefillMs,
                                    decodeDurationMs = decodeMs,
                                    prefillTokensPerSec = prefillTps,
                                    decodeTokensPerSec = decodeTps,
                                    ttftMs = ttftMs,
                                    peakRamMb = resolvedRss
                                )
                                _runtimeState.update { st ->
                                    st.copy(
                                        lastTokensPerSecond = decodeTps.toFloat(),
                                        processRamMb = if (resolvedRss > 0L) resolvedRss else st.processRamMb
                                    )
                                }
                            }

                            override fun onBenchmarkCancelled() {
                                runCancelled = true
                            }

                            override fun onBenchmarkError(errorMessage: String) {
                                runError = errorMessage
                            }
                        }
                    )

                    if (thermalAborted.get() || thermalMonitor.isSevereOrHigher()) {
                        thermalAborted.set(true)
                        abortedReason = "تم إيقاف قياس الأداء تلقائياً لأن حرارة الجهاز وصلت إلى مستوى حرج (SEVERE)."
                        break
                    }
                    if (runCancelled || cancelSignal.get()) {
                        abortedReason = "تم إلغاء قياس الأداء أثناء التوليد."
                        break
                    }
                    if (!runError.isNullOrBlank()) {
                        fatalError = runError
                        break
                    }
                    val captured = singleResult
                    if (captured == null) {
                        fatalError = "لم يكتمل التشغيل #$runIdx بالصورة المتوقعة."
                        break
                    }
                    completedRuns.add(captured)
                    emitBlocking(BenchmarkExecutionEvent.RunCompleted(captured, runCount))
                }

                when {
                    abortedReason != null -> {
                        emitBlocking(BenchmarkExecutionEvent.Cancelled(abortedReason, thermalSevere = thermalAborted.get()))
                    }
                    fatalError != null -> {
                        emitBlocking(BenchmarkExecutionEvent.Failed(fatalError))
                    }
                    completedRuns.isNotEmpty() -> {
                        val summary = BenchmarkStatsCalculator.summarize(completedRuns)
                        val entity = BenchmarkResultEntity(
                            id = UUID.randomUUID().toString(),
                            modelId = model.id,
                            modelName = model.displayName,
                            accelerator = accelerator.id,
                            contextTokens = actualCtx,
                            prefillTokens = prefillTokens,
                            decodeTokens = decodeTokens,
                            runCount = completedRuns.size,
                            modelLoadTimeMs = loadTimeMs,
                            avgPrefillTps = summary.prefillTps.average,
                            minPrefillTps = summary.prefillTps.min,
                            maxPrefillTps = summary.prefillTps.max,
                            avgDecodeTps = summary.decodeTps.average,
                            minDecodeTps = summary.decodeTps.min,
                            maxDecodeTps = summary.decodeTps.max,
                            avgTtftMs = summary.ttftMs.average,
                            minTtftMs = summary.ttftMs.min,
                            maxTtftMs = summary.ttftMs.max,
                            avgPeakRamMb = summary.peakRamMb.average,
                            minPeakRamMb = summary.peakRamMb.min.toLong(),
                            maxPeakRamMb = summary.peakRamMb.max.toLong(),
                            runsJson = jsonSerializer.encodeToString(completedRuns)
                        )
                        repository.saveBenchmarkResult(entity)
                        emitBlocking(BenchmarkExecutionEvent.Completed(entity))
                    }
                    else -> {
                        emitBlocking(BenchmarkExecutionEvent.Failed("لم تُسجّل أي نتائج خلال القياس."))
                    }
                }
            } catch (ce: CancellationException) {
                emitBlocking(
                    BenchmarkExecutionEvent.Cancelled(
                        reason = if (thermalAborted.get()) {
                            "تم إيقاف قياس الأداء تلقائياً لأن حرارة الجهاز وصلت إلى مستوى حرج (SEVERE)."
                        } else {
                            "تم إلغاء قياس الأداء."
                        },
                        thermalSevere = thermalAborted.get()
                    )
                )
            } finally {
                unregisterThermal()
                if (benchHandle != 0L) {
                    LlamaJniBridge.nativeAbortGeneration(benchHandle)
                    LlamaJniBridge.nativeUnloadModel(benchHandle)
                }
                activeBenchmarkHandle = 0L
                refreshDeviceMemory()
                _runtimeState.update {
                    it.copy(
                        phase = EnginePhase.IDLE,
                        activeModelId = null,
                        activeModelName = null,
                        flashAttentionActive = false,
                        kvCacheQ8Active = false,
                        generatedTokensCount = 0
                    )
                }
            }
        }
        close()
        awaitClose {
            val bh = activeBenchmarkHandle
            if (bh != 0L) {
                LlamaJniBridge.nativeAbortGeneration(bh)
            }
        }
    }.flowOn(Dispatchers.IO)

    fun streamCompletion(
        systemPrompt: String,
        messages: List<PromptMessage>,
        temperature: Float,
        maxTokens: Int = 768,
        grammar: String? = null,
        grammarRoot: String = "root"
    ): Flow<EngineStreamEvent> = callbackFlow {
        val currentHandle = nativeHandle
        val model = loadedModel
        if (LlamaJniBridge.availability != NativeEngineAvailability.AVAILABLE || currentHandle == 0L || model == null) {
            trySend(
                EngineStreamEvent.Failed(
                    if (LlamaJniBridge.availability != NativeEngineAvailability.AVAILABLE) {
                        LlamaJniBridge.statusDescription
                    } else {
                        "لا يوجد نموذج محمّل حالياً في المحرك. اختر نموذج GGUF متوافقاً واضغط تشغيل أولاً."
                    }
                )
            )
            close()
            return@callbackFlow
        }

        val formattedPrompt = PromptTemplateAdapter.formatConversation(
            format = model.detectedTemplate,
            systemPrompt = systemPrompt,
            messages = messages
        )
        val stopTokens = PromptTemplateAdapter.stopTokensFor(model.detectedTemplate)
        val accumulator = StringBuilder()

        withContext(Dispatchers.IO) {
            engineMutex.withLock {
                _runtimeState.update {
                    it.copy(
                        phase = EnginePhase.GENERATING,
                        generatedTokensCount = 0,
                        lastTokensPerSecond = 0f
                    )
                }
                try {
                    val callbackImpl = object : TokenStreamCallback {
                        override fun onToken(token: String) {
                            accumulator.append(token)
                            trySend(EngineStreamEvent.Token(token))
                        }

                            override fun onProgress(
                                tokensGenerated: Int,
                                tokensPerSecond: Float,
                                processRssMb: Long
                            ) {
                                // Avoid a /proc/meminfo read + two StateFlow updates on
                                // every progress tick (up to every 250ms while the CPU
                                // is already saturated by generation). Update memory
                                // counters only once every ~16 progress events.
                                val tokens = tokensGenerated
                                if (tokens % 16 != 0 && tokens > 0) {
                                    _runtimeState.update { state ->
                                        state.copy(
                                            generatedTokensCount = tokens,
                                            lastTokensPerSecond = tokensPerSecond,
                                            processRamMb = if (processRssMb > 0L) processRssMb else state.processRamMb
                                        )
                                    }
                                    return
                                }
                                val (availMb, totalMb) = GgufInspector.queryDeviceMemoryMb(context)
                                _runtimeState.update { state ->
                                    state.copy(
                                        generatedTokensCount = tokensGenerated,
                                        lastTokensPerSecond = tokensPerSecond,
                                        processRamMb = if (processRssMb > 0L) processRssMb else state.processRamMb,
                                        availableRamMb = availMb,
                                        totalRamMb = totalMb
                                    )
                                }
                            }

                            override fun onCompleted(tokensGenerated: Int, tokensPerSecond: Float) {
                                refreshDeviceMemory()
                                _runtimeState.update {
                                    it.copy(
                                        phase = EnginePhase.READY,
                                        generatedTokensCount = tokensGenerated,
                                        lastTokensPerSecond = tokensPerSecond
                                    )
                                }
                                trySend(
                                    EngineStreamEvent.Finished(
                                        fullText = accumulator.toString().trim(),
                                        tokensPerSecond = tokensPerSecond
                                    )
                                )
                            }

                        override fun onError(errorMessage: String) {
                            refreshDeviceMemory()
                            _runtimeState.update { it.copy(phase = EnginePhase.READY) }
                            trySend(EngineStreamEvent.Failed(errorMessage))
                        }
                    }
                    if (!grammar.isNullOrBlank()) {
                        LlamaJniBridge.nativeGenerateCompletionWithGrammar(
                            handle = currentHandle,
                            formattedPrompt = formattedPrompt,
                            stopTokens = stopTokens,
                            temperature = temperature,
                            maxTokens = maxTokens,
                            grammarStr = grammar,
                            grammarRoot = grammarRoot.ifBlank { "root" },
                            callback = callbackImpl
                        )
                    } else {
                        LlamaJniBridge.nativeGenerateCompletion(
                            handle = currentHandle,
                            formattedPrompt = formattedPrompt,
                            stopTokens = stopTokens,
                            temperature = temperature,
                            maxTokens = maxTokens,
                            callback = callbackImpl
                        )
                    }
                } catch (ce: CancellationException) {
                    LlamaJniBridge.nativeAbortGeneration(currentHandle)
                    _runtimeState.update { it.copy(phase = EnginePhase.READY) }
                    throw ce
                } finally {
                    if (_runtimeState.value.phase == EnginePhase.GENERATING) {
                        _runtimeState.update { it.copy(phase = EnginePhase.READY) }
                    }
                }
            }
        }
        close()
        awaitClose {
            LlamaJniBridge.nativeAbortGeneration(currentHandle)
        }
    }
}
