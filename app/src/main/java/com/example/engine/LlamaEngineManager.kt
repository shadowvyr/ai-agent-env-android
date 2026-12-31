package com.example.engine

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.core.database.AgentRepository
import com.example.core.database.ModelEntity
import com.example.service.ModelRuntimeService
import com.example.core.model.CompatibilityStatus
import com.example.core.model.EnginePhase
import com.example.core.model.EngineRuntimeState
import com.example.core.model.NativeEngineAvailability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

sealed interface EngineStreamEvent {
    data class Token(val text: String) : EngineStreamEvent
    data class Finished(val fullText: String, val tokensPerSecond: Float) : EngineStreamEvent
    data class Failed(val reason: String) : EngineStreamEvent
}

class LlamaEngineManager(
    private val context: Context,
    private val repository: AgentRepository
) {
    private val engineMutex = Mutex()
    private var nativeHandle: Long = 0L
    private var loadedModel: ModelEntity? = null

    private val _runtimeState = MutableStateFlow(refreshInitialState())
    val runtimeState: StateFlow<EngineRuntimeState> = _runtimeState.asStateFlow()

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
    }

    fun activeModelEntity(): ModelEntity? = loadedModel

    fun streamCompletion(
        systemPrompt: String,
        messages: List<PromptMessage>,
        temperature: Float,
        maxTokens: Int = 768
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
                    LlamaJniBridge.nativeGenerateCompletion(
                        handle = currentHandle,
                        formattedPrompt = formattedPrompt,
                        stopTokens = stopTokens,
                        temperature = temperature,
                        maxTokens = maxTokens,
                        callback = object : TokenStreamCallback {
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
                    )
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
