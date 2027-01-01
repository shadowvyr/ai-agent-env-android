package com.example.engine

import android.content.Context
import com.example.core.model.NativeEngineAvailability

interface TokenStreamCallback {
    fun onToken(token: String)
    fun onProgress(tokensGenerated: Int, tokensPerSecond: Float, processRssMb: Long)
    fun onCompleted(tokensGenerated: Int, tokensPerSecond: Float)
    fun onError(errorMessage: String)
}

interface BenchmarkJniCallback {
    fun onBenchmarkProgress(decodedTokens: Int, totalDecodeTokens: Int, peakRssMb: Long)
    fun onBenchmarkCompleted(
        prefillTps: Double,
        decodeTps: Double,
        ttftMs: Double,
        peakRssMb: Long,
        prefillMs: Double,
        decodeMs: Double
    )
    fun onBenchmarkCancelled()
    fun onBenchmarkError(errorMessage: String)
}

object LlamaJniBridge {
    val availability: NativeEngineAvailability
    @Volatile
    var statusDescription: String = ""
        private set

    @Volatile
    var supportsGpuOffload: Boolean = false
        private set

    init {
        var loaded = false
        var detail = ""
        try {
            System.loadLibrary("llama_android")
            loaded = true
            detail = "مكتبة المحرك الأصيل libllama_android.so محمّلة (بانتظار تهيئة حزم المعالج)."
        } catch (err: UnsatisfiedLinkError) {
            detail = "تعذر تحميل libllama_android.so على هذه المعمارية (${err.message ?: "UnsatisfiedLinkError"})."
        }
        availability = if (loaded) {
            NativeEngineAvailability.AVAILABLE
        } else {
            NativeEngineAvailability.NATIVE_LIBRARY_MISSING
        }
        statusDescription = detail
    }

    fun initializeForApp(context: Context) {
        if (availability != NativeEngineAvailability.AVAILABLE) return
        val nativeDir = context.applicationInfo?.nativeLibraryDir.orEmpty()
        runCatching {
            nativeInitBackends(nativeDir)
            supportsGpuOffload = nativeSupportsGpuOffload()
            val backendInfo = nativeBackendInfo().trim()
            if (backendInfo.isNotEmpty()) {
                statusDescription = "محرك llama.cpp جاهز: $backendInfo"
            }
        }
    }

    fun isArchitectureSupportedInNative(architecture: String): Boolean? {
        if (availability != NativeEngineAvailability.AVAILABLE) return null
        return runCatching { nativeIsArchitectureSupported(architecture) }.getOrNull()
    }

    fun queryProcessRssMb(): Long {
        if (availability != NativeEngineAvailability.AVAILABLE) return 0L
        return runCatching { nativeGetProcessRssMb() }.getOrDefault(0L)
    }

    @JvmStatic
    external fun nativeInitBackends(nativeLibDir: String)

    @JvmStatic
    external fun nativeSupportsGpuOffload(): Boolean

    @JvmStatic
    external fun nativeGetProcessRssMb(): Long

    @JvmStatic
    external fun nativeBackendInfo(): String

    @JvmStatic
    external fun nativeIsArchitectureSupported(architecture: String): Boolean

    @JvmStatic
    external fun nativeGetSupportedArchitectures(): Array<String>

    @JvmStatic
    external fun nativeGetLastError(): String

    @JvmStatic
    external fun nativeLoadModel(
        modelPath: String,
        contextTokens: Int,
        threadCount: Int,
        useMmap: Boolean,
        flashAttention: Boolean,
        kvCacheQ8: Boolean,
        gpuLayers: Int
    ): Long

    @JvmStatic
    external fun nativeGetActiveGpuLayers(handle: Long): Int

    @JvmStatic
    external fun nativeGetActiveGpuDevice(handle: Long): String

    @JvmStatic
    external fun nativeGetContextLength(handle: Long): Int

    @JvmStatic
    external fun nativeIsFlashAttentionActive(handle: Long): Boolean

    @JvmStatic
    external fun nativeIsKvCacheQuantized(handle: Long): Boolean

    @JvmStatic
    external fun nativeGetModelMemoryFootprintMb(handle: Long): Long

    @JvmStatic
    external fun nativeGenerateCompletion(
        handle: Long,
        formattedPrompt: String,
        stopTokens: Array<String>,
        temperature: Float,
        maxTokens: Int,
        callback: TokenStreamCallback
    )

    @JvmStatic
    external fun nativeGenerateCompletionWithGrammar(
        handle: Long,
        formattedPrompt: String,
        stopTokens: Array<String>,
        temperature: Float,
        maxTokens: Int,
        grammarStr: String,
        grammarRoot: String,
        callback: TokenStreamCallback
    )

    @JvmStatic
    external fun nativeAbortGeneration(handle: Long)

    @JvmStatic
    external fun nativeUnloadModel(handle: Long)

    @JvmStatic
    external fun nativeIsVulkanDeviceAvailable(): Boolean

    @JvmStatic
    external fun nativeLoadModelForBenchmark(
        modelPath: String,
        contextTokens: Int,
        threadCount: Int,
        gpuLayers: Int,
        requireGpuOffload: Boolean,
        useMmap: Boolean,
        flashAttention: Boolean,
        kvCacheQ8: Boolean
    ): Long

    @JvmStatic
    external fun nativeRunBenchmark(
        handle: Long,
        prefillTokens: Int,
        decodeTokens: Int,
        callback: BenchmarkJniCallback
    )
}
