package com.example.engine

import android.content.Context
import com.example.core.database.AgentRepository
import com.example.core.database.ModelEntity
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
        val (availRam, totalRam) = GgufInspector.queryDeviceMemoryMb(context)
        return EngineRuntimeState(
            phase = EnginePhase.IDLE,
            nativeAvailability = LlamaJniBridge.availability,
            nativeStatusMessage = LlamaJniBridge.statusDescription,
            availableRamMb = availRam,
            totalRamMb = totalRam
        )
    }

    fun refreshDeviceMemory() {
        val (availRam, totalRam) = GgufInspector.queryDeviceMemoryMb(context)
        _runtimeState.update {
            it.copy(availableRamMb = availRam, totalRamMb = totalRam)
        }
    }

    suspend fun loadOrSwitchModel(
        model: ModelEntity,
        contextTokens: Int,
        threadCount: Int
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
                    IllegalStateException(
                        "تعذر تحميل النموذج للتشغيل: ${LlamaJniBridge.statusDescription}"
                    )
                )
            }

            val (availRamMb, _) = GgufInspector.queryDeviceMemoryMb(context)
            if (availRamMb > 0L && model.estimatedRamMb > (availRamMb * 1.15).toLong()) {
                return@withLock Result.failure(
                    IllegalStateException(
                        "الذاكرة المتاحة حالياً (${availRamMb}MB) غير كافية لتشغيل النموذج (يتطلب ~${model.estimatedRamMb}MB). أغلق تطبيقات أخرى أو استخدم نموذجاً أصغر."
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
                    activeContextTokens = contextTokens,
                    activeThreads = threadCount
                )
            }

            val safeCtx = contextTokens.coerceAtMost(model.contextLength.coerceAtLeast(512))
            val safeThreads = threadCount.coerceIn(1, Runtime.getRuntime().availableProcessors().coerceAtLeast(2))
            val handle = LlamaJniBridge.nativeLoadModel(
                modelPath = model.localPath,
                contextTokens = safeCtx,
                threadCount = safeThreads,
                useMmap = true
            )

            if (handle == 0L) {
                val nativeErr = runCatching { LlamaJniBridge.nativeGetLastError() }
                    .getOrDefault("")
                    .ifBlank { "فشل محرك llama.cpp في تهيئة سياق النموذج؛ تأكد من كفاية الذاكرة وتوافق التكميم." }
                _runtimeState.update {
                    it.copy(
                        phase = EnginePhase.ERROR,
                        activeModelId = null,
                        activeModelName = null
                    )
                }
                return@withLock Result.failure(IllegalStateException(nativeErr))
            }

            val actualCtx = runCatching { LlamaJniBridge.nativeGetContextLength(handle) }
                .getOrDefault(safeCtx)
                .takeIf { it > 0 } ?: safeCtx

            nativeHandle = handle
            loadedModel = model
            repository.touchModelUsed(model.id)
            refreshDeviceMemory()
            _runtimeState.update {
                it.copy(
                    phase = EnginePhase.READY,
                    activeModelId = model.id,
                    activeModelName = model.displayName,
                    activeContextTokens = actualCtx,
                    activeThreads = safeThreads
                )
            }
            Result.success(Unit)
        }
    }

    suspend fun unloadCurrentModel() = withContext(Dispatchers.IO) {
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
                    activeModelName = null
                )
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
                _runtimeState.update { it.copy(phase = EnginePhase.GENERATING) }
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

                            override fun onCompleted(tokensGenerated: Int, tokensPerSecond: Float) {
                                refreshDeviceMemory()
                                _runtimeState.update {
                                    it.copy(
                                        phase = EnginePhase.READY,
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
