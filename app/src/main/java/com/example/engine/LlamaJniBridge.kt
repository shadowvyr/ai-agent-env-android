package com.example.engine

import com.example.core.model.NativeEngineAvailability

interface TokenStreamCallback {
    fun onToken(token: String)
    fun onCompleted(tokensGenerated: Int, tokensPerSecond: Float)
    fun onError(errorMessage: String)
}

object LlamaJniBridge {
    val availability: NativeEngineAvailability
    val statusDescription: String

    init {
        var loaded = false
        var detail = ""
        try {
            System.loadLibrary("llama_android")
            loaded = true
            val backendInfo = runCatching { nativeBackendInfo() }.getOrDefault("").trim()
            detail = if (backendInfo.isNotEmpty()) {
                "محرك llama.cpp الأصيل جاهز (arm64-v8a): $backendInfo"
            } else {
                "مكتبة المحرك الأصيل libllama_android.so محمّلة وجاهزة لـ arm64-v8a."
            }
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

    fun isArchitectureSupportedInNative(architecture: String): Boolean? {
        if (availability != NativeEngineAvailability.AVAILABLE) return null
        return runCatching { nativeIsArchitectureSupported(architecture) }.getOrNull()
    }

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
        useMmap: Boolean
    ): Long

    @JvmStatic
    external fun nativeGetContextLength(handle: Long): Int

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
    external fun nativeAbortGeneration(handle: Long)

    @JvmStatic
    external fun nativeUnloadModel(handle: Long)
}
