package com.example.engine

import android.app.ActivityManager
import android.content.Context
import com.example.core.database.ModelEntity
import com.example.core.model.CompatibilityStatus
import com.example.core.model.GgufMetadata
import com.example.core.model.PromptTemplateFormat
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil

object GgufInspector {
    private const val GGUF_MAGIC = 0x46554747 // "GGUF" little-endian
    const val DEFAULT_EFFECTIVE_CONTEXT_TOKENS = 4096
    const val MAX_RUNTIME_CONTEXT_TOKENS = 8192

    // Verified against ggml-org/llama.cpp rev 2698071 (src/llama-arch.cpp)
    private val fallbackSupportedArchitectures = setOf(
        "llama", "llama4", "deci", "falcon", "falcon-h1", "baichuan", "grok",
        "gpt2", "gptj", "gptneox", "mpt", "starcoder", "starcoder2", "refact",
        "bloom", "stablelm",
        "qwen", "qwen2", "qwen2moe", "qwen2vl",
        "qwen3", "qwen3moe", "qwen3next", "qwen3vl", "qwen3vlmoe",
        "qwen35", "qwen35moe",
        "phi2", "phi3", "phimoe",
        "plamo", "plamo2", "plamo3", "codeshell", "orion", "internlm2",
        "minicpm", "minicpm3", "gemma", "gemma2", "gemma3", "gemma3n", "gemma4",
        "mamba", "mamba2", "jamba", "xverse", "command-r", "cohere2", "cohere2moe",
        "dbrx", "olmo", "olmo2", "olmoe", "openelm", "arctic",
        "deepseek", "deepseek2", "deepseek32",
        "chatglm", "glm4", "glm4moe", "bitnet",
        "jais", "jais2", "nemotron", "nemotron_h", "nemotron_h_moe",
        "exaone", "exaone4", "exaone-moe",
        "rwkv6", "rwkv6qwen2", "rwkv7", "arwkv7",
        "granite", "granitemoe", "granitehybrid",
        "mistral", "mixtral", "arcee"
    )

    // Valid ggml_type IDs from ggml/include/ggml.h (rev 2698071)
    private val supportedGgmlTypes = setOf(
        0, 1, 2, 3, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
        16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28,
        29, 30, 34, 35, 39, 40, 41, 42, 43, 143
    )

    private enum class GgufType(val id: Int) {
        UINT8(0), INT8(1), UINT16(2), INT16(3), UINT32(4), INT32(5),
        FLOAT32(6), BOOL(7), STRING(8), ARRAY(9), UINT64(10), INT64(11), FLOAT64(12);

        companion object {
            fun fromId(id: Int): GgufType? = entries.firstOrNull { it.id == id }
        }
    }

    fun isArchitectureSupported(arch: String): Boolean {
        val normalized = arch.trim().lowercase()
        if (normalized.isEmpty() || normalized == "unknown") return false
        val nativeCheck = LlamaJniBridge.isArchitectureSupportedInNative(normalized)
        if (nativeCheck != null) return nativeCheck
        return normalized in fallbackSupportedArchitectures
    }

    fun inspect(
        context: Context,
        file: File,
        targetContextTokens: Int = DEFAULT_EFFECTIVE_CONTEXT_TOKENS
    ): GgufMetadata {
        if (!file.exists() || !file.isFile || file.length() < 24L) {
            return invalidMetadata(
                fileName = file.name,
                status = CompatibilityStatus.MISSING_FILE,
                message = "الملف غير موجود أو حجمه غير صالح ليكون نموذج GGUF."
            )
        }

        val desiredRuntimeCtx = targetContextTokens.coerceIn(512, MAX_RUNTIME_CONTEXT_TOKENS)

        return try {
            BufferedInputStream(FileInputStream(file), 64 * 1024).use { stream ->
                val magic = readIntLE(stream)
                if (magic != GGUF_MAGIC) {
                    return invalidMetadata(
                        fileName = file.name,
                        status = CompatibilityStatus.UNSUPPORTED_FORMAT,
                        message = "البصمة السحرية للملف لا تطابق صيغة GGUF القياسية."
                    )
                }

                val version = readIntLE(stream)
                if (version !in 2..3) {
                    return invalidMetadata(
                        fileName = file.name,
                        status = CompatibilityStatus.UNSUPPORTED_FORMAT,
                        message = "إصدار GGUF ($version) غير مدعوم؛ الإصدارات المدعومة هي 2 و 3."
                    )
                }

                val tensorCount = readLongLE(stream)
                val kvCount = readLongLE(stream)
                if (tensorCount < 0L || kvCount < 0L || kvCount > 65536L) {
                    return invalidMetadata(
                        fileName = file.name,
                        status = CompatibilityStatus.UNSUPPORTED_FORMAT,
                        message = "عدد التنسورات أو مفاتيح الترويسة في GGUF غير صالح."
                    )
                }

                var arch = "unknown"
                var modelName = file.nameWithoutExtension
                var fileType = -1
                var trainedContextLength = desiredRuntimeCtx
                var embeddingLength = 0
                var blockCount = 0
                var headCount = 0
                var headCountKv = 0
                var keyLength = 0
                var fullAttentionInterval = 0
                var ssmInnerSize = 0
                var chatTemplate: String? = null

                for (i in 0 until kvCount.toInt()) {
                    val key = readGgufString(stream, maxChars = 1024) ?: break
                    val typeId = readIntLE(stream)
                    val valueType = GgufType.fromId(typeId) ?: break

                    when {
                        key == "general.architecture" && valueType == GgufType.STRING -> {
                            arch = (readGgufString(stream) ?: "unknown").lowercase()
                        }
                        key == "general.name" && valueType == GgufType.STRING -> {
                            modelName = readGgufString(stream)?.takeIf { it.isNotBlank() } ?: modelName
                        }
                        key == "general.file_type" && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            fileType = readIntLE(stream)
                        }
                        key == "tokenizer.chat_template" && valueType == GgufType.STRING -> {
                            chatTemplate = readGgufString(stream, maxChars = 8192)
                        }
                        key.endsWith(".context_length") && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            trainedContextLength = readIntLE(stream).coerceAtLeast(512)
                        }
                        key.endsWith(".embedding_length") && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            embeddingLength = readIntLE(stream).coerceAtLeast(0)
                        }
                        key.endsWith(".block_count") && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            blockCount = readIntLE(stream).coerceAtLeast(0)
                        }
                        key.endsWith(".attention.head_count") && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            headCount = readIntLE(stream).coerceAtLeast(0)
                        }
                        key.endsWith(".attention.head_count_kv") && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            headCountKv = readIntLE(stream).coerceAtLeast(0)
                        }
                        key.endsWith(".attention.key_length") && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            keyLength = readIntLE(stream).coerceAtLeast(0)
                        }
                        key.endsWith(".full_attention_interval") && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            fullAttentionInterval = readIntLE(stream).coerceAtLeast(0)
                        }
                        key.endsWith(".ssm.inner_size") && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            ssmInnerSize = readIntLE(stream).coerceAtLeast(0)
                        }
                        else -> {
                            skipValue(stream, valueType)
                        }
                    }
                }

                // Inspect tensor directory when tensors are present
                val tensorValidation = inspectTensorTable(stream, tensorCount, arch)

                val effectiveContext = minOf(trainedContextLength, desiredRuntimeCtx).coerceIn(512, MAX_RUNTIME_CONTEXT_TOKENS)
                val quantLabel = mapQuantizationLabel(fileType, file.name)
                val detectedTemplate = detectPromptTemplate(arch, chatTemplate)
                val estimatedRamMb = estimateMemoryMb(
                    fileSizeBytes = file.length(),
                    architecture = arch,
                    effectiveContextTokens = effectiveContext,
                    blockCount = blockCount,
                    embeddingLength = embeddingLength,
                    headCount = headCount,
                    headCountKv = headCountKv,
                    keyLength = keyLength,
                    fullAttentionInterval = fullAttentionInterval,
                    ssmInnerSize = ssmInnerSize
                )
                val (availRamMb, totalRamMb) = queryDeviceMemoryMb(context)
                val archSupported = isArchitectureSupported(arch)

                val (status, message) = when {
                    arch != "unknown" && !archSupported -> {
                        CompatibilityStatus.INCOMPATIBLE_ARCHITECTURE to
                            "المعمارية ($arch) غير مدعومة في محرك llama.cpp المدمج."
                    }
                    tensorValidation.errorMessage != null -> {
                        CompatibilityStatus.UNSUPPORTED_FORMAT to tensorValidation.errorMessage
                    }
                    estimatedRamMb > (availRamMb * 0.92).toLong() && availRamMb > 0L -> {
                        CompatibilityStatus.WARNING_HIGH_MEMORY to
                            "ترويسة وتنسورات ($arch • $quantLabel) صالحة على سياق $effectiveContext، لكن الذاكرة المقدّرة (${estimatedRamMb}MB) قريبة من المتاح (${availRamMb}MB / ${totalRamMb}MB) — بانتظار اختبار التحميل والتوليد."
                    }
                    else -> {
                        CompatibilityStatus.PENDING_VERIFICATION to
                            "تم فحص ترويسة GGUF v$version والتنسورات ($arch • $quantLabel • سياق افتراضي $effectiveContext من أصل $trainedContextLength • RAM ~${estimatedRamMb}MB) — بانتظار نجاح اختبار التحميل وتوليد النص لإعلان التوافق."
                    }
                }

                GgufMetadata(
                    formatVersion = version,
                    tensorCount = tensorCount,
                    architecture = arch,
                    modelName = modelName,
                    quantizationLabel = quantLabel,
                    contextLength = effectiveContext,
                    embeddingLength = embeddingLength,
                    blockCount = blockCount,
                    detectedTemplate = detectedTemplate,
                    hasEmbeddedChatTemplate = !chatTemplate.isNullOrBlank(),
                    estimatedRamMb = estimatedRamMb,
                    compatibilityStatus = status,
                    compatibilityMessage = message,
                    trainedContextLength = trainedContextLength
                )
            }
        } catch (e: EOFException) {
            invalidMetadata(
                fileName = file.name,
                status = CompatibilityStatus.UNSUPPORTED_FORMAT,
                message = "انتهى ملف GGUF بشكل مفاجئ أثناء قراءة الترويسة أو جدول التنسورات (الملف ناقص أو تالف)."
            )
        } catch (e: Exception) {
            invalidMetadata(
                fileName = file.name,
                status = CompatibilityStatus.UNSUPPORTED_FORMAT,
                message = "تعذر تحليل ملف GGUF: ${e.message ?: "خطأ غير معروف"}"
            )
        }
    }

    private data class TensorTableValidation(
        val errorMessage: String? = null
    )

    private fun inspectTensorTable(
        stream: InputStream,
        tensorCount: Long,
        arch: String
    ): TensorTableValidation {
        if (tensorCount <= 0L) return TensorTableValidation()

        val limit = tensorCount.coerceAtMost(4096L).toInt()
        var hasTokenEmbd = false
        var hasOutputNorm = false
        var hasAttnOutput = false
        var hasAttnQNorm = false
        var hasAttnKNorm = false
        var hasSsmConv1d = false
        var hasSsmDt = false
        var hasSsmA = false
        var hasSsmNorm = false
        var hasSsmOut = false
        var hasSsmBetaAlpha = false
        var hasFfn = false
        val unsupportedTypes = mutableSetOf<Int>()

        for (i in 0 until limit) {
            val tensorName = readGgufString(stream, maxChars = 256)
                ?: return TensorTableValidation("اسم تنسور غير صالح داخل جدول التنسورات (الفهرس $i).")
            val nDims = readIntLE(stream)
            if (nDims !in 1..8) {
                return TensorTableValidation("أبعاد غير صالحة ($nDims) للتنسور $tensorName.")
            }
            skipFully(stream, nDims.toLong() * 8L)
            val ggmlType = readIntLE(stream)
            if (ggmlType !in supportedGgmlTypes) {
                unsupportedTypes += ggmlType
            }
            skipFully(stream, 8L) // tensor data offset

            when {
                tensorName == "token_embd.weight" -> hasTokenEmbd = true
                tensorName == "output_norm.weight" -> hasOutputNorm = true
                tensorName.endsWith(".attn_output.weight") -> hasAttnOutput = true
                tensorName.endsWith(".attn_q_norm.weight") -> hasAttnQNorm = true
                tensorName.endsWith(".attn_k_norm.weight") -> hasAttnKNorm = true
                tensorName.endsWith(".ssm_conv1d.weight") -> hasSsmConv1d = true
                tensorName.endsWith(".ssm_dt.bias") -> hasSsmDt = true
                tensorName.endsWith(".ssm_a") -> hasSsmA = true
                tensorName.endsWith(".ssm_norm.weight") -> hasSsmNorm = true
                tensorName.endsWith(".ssm_out.weight") -> hasSsmOut = true
                tensorName.endsWith(".ssm_ba.weight") || tensorName.endsWith(".ssm_beta.weight") -> hasSsmBetaAlpha = true
                tensorName.endsWith(".ffn_down.weight") || tensorName.endsWith(".ffn_down_exps.weight") -> hasFfn = true
            }
        }

        if (unsupportedTypes.isNotEmpty()) {
            return TensorTableValidation(
                "نوع التنسور ggml_type (${unsupportedTypes.joinToString()}) غير مدعوم في المحرك."
            )
        }

        if (arch == "qwen35" || arch == "qwen35moe") {
            val missing = mutableListOf<String>()
            if (!hasTokenEmbd) missing += "token_embd"
            if (!hasOutputNorm) missing += "output_norm"
            if (!hasAttnOutput || !hasAttnQNorm || !hasAttnKNorm) missing += "full-attn(q/k_norm)"
            if (!hasSsmConv1d || !hasSsmDt || !hasSsmA || !hasSsmNorm || !hasSsmOut || !hasSsmBetaAlpha) {
                missing += "deltanet(ssm_*)"
            }
            if (!hasFfn) missing += "ffn"
            if (missing.isNotEmpty()) {
                return TensorTableValidation(
                    "ملف $arch يفتقد تنسورات طبقات أساسية (${missing.joinToString("، ")})؛ الملف قد يكون تالفاً أو من نوع غير قياسي."
                )
            }
        }

        return TensorTableValidation()
    }

    fun estimateMemoryForModel(
        model: ModelEntity,
        effectiveContextTokens: Int,
        kvQuantizedQ8: Boolean = true
    ): Long {
        val clampedCtx = effectiveContextTokens.coerceIn(512, MAX_RUNTIME_CONTEXT_TOKENS)
            .let { if (model.contextLength in 512..MAX_RUNTIME_CONTEXT_TOKENS) minOf(it, model.contextLength.coerceAtLeast(DEFAULT_EFFECTIVE_CONTEXT_TOKENS)) else it }
        return estimateMemoryMb(
            fileSizeBytes = model.fileSizeBytes,
            architecture = model.architecture,
            effectiveContextTokens = clampedCtx,
            blockCount = model.blockCount,
            embeddingLength = model.embeddingLength,
            kvQuantizedQ8 = kvQuantizedQ8
        )
    }

    fun estimateMemoryMb(
        fileSizeBytes: Long,
        architecture: String,
        effectiveContextTokens: Int,
        blockCount: Int,
        embeddingLength: Int,
        headCount: Int = 0,
        headCountKv: Int = 0,
        keyLength: Int = 0,
        fullAttentionInterval: Int = 0,
        ssmInnerSize: Int = 0,
        kvQuantizedQ8: Boolean = true
    ): Long {
        val weightsMb = ceil(fileSizeBytes.toDouble() / (1024.0 * 1024.0)).toLong().coerceAtLeast(1L)
        val ctx = effectiveContextTokens.coerceIn(512, MAX_RUNTIME_CONTEXT_TOKENS)
        val isHybridDeltaNet = architecture in setOf("qwen35", "qwen35moe", "qwen3next", "granitehybrid", "falcon-h1", "jamba")
        val kvBytesPerElem = if (kvQuantizedQ8) 1.08 else 2.0

        val kvAndStateMb: Long = if (blockCount > 0 && embeddingLength > 0) {
            val inferredKvDim = when {
                headCountKv > 0 && keyLength > 0 -> (headCountKv * keyLength).toLong()
                headCount > 0 && headCountKv > 0 -> (embeddingLength.toLong() * headCountKv.toLong()) / headCount.toLong()
                else -> (embeddingLength.toLong() / 4L).coerceAtLeast(256L)
            }

            if (isHybridDeltaNet) {
                val interval = if (fullAttentionInterval > 0) fullAttentionInterval else 4
                val fullAttnLayers = (blockCount / interval).coerceAtLeast(1)
                val linearLayers = (blockCount - fullAttnLayers).coerceAtLeast(0)
                // KV cache on full-attention layers only (Q8_0 ~1.08 B/elem vs F16 2 B/elem)
                val kvBytes = (2.0 * fullAttnLayers.toDouble() * inferredKvDim.toDouble() * ctx.toDouble() * kvBytesPerElem)
                // Fixed recurrent conv + DeltaNet state (independent of context length)
                val innerDim = if (ssmInnerSize > 0) ssmInnerSize.toLong() else embeddingLength.toLong()
                val recurrentMb = ((linearLayers.toLong() * innerDim) / 2048L).coerceIn(24L, 128L)
                ceil(kvBytes / (1024.0 * 1024.0)).toLong() + recurrentMb
            } else {
                val kvBytes = (2.0 * blockCount.toDouble() * inferredKvDim.toDouble() * ctx.toDouble() * kvBytesPerElem)
                ceil(kvBytes / (1024.0 * 1024.0)).toLong().coerceAtLeast(12L)
            }
        } else {
            val baseMb = ((ctx.toDouble() * (if (kvQuantizedQ8) 56.0 else 96.0)) / 2048.0).toLong()
            baseMb.coerceAtLeast(16L)
        }

        val computeOverheadMb = 128L + ((embeddingLength / 2048L) * 32L).coerceIn(0L, 96L)
        return weightsMb + kvAndStateMb + computeOverheadMb
    }

    fun queryDeviceMemoryMb(context: Context): Pair<Long, Long> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return 0L to 0L
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val availMb = info.availMem / (1024L * 1024L)
        val totalMb = info.totalMem / (1024L * 1024L)
        return availMb to totalMb
    }

    private fun detectPromptTemplate(arch: String, chatTemplate: String?): PromptTemplateFormat {
        val tpl = chatTemplate.orEmpty()
        return when {
            "<|im_start|>" in tpl || arch.startsWith("qwen") -> PromptTemplateFormat.CHAT_ML
            "<|start_header_id|>" in tpl -> PromptTemplateFormat.LLAMA3
            "<start_of_turn>" in tpl || arch.startsWith("gemma") -> PromptTemplateFormat.GEMMA
            "<|assistant|>" in tpl || arch.startsWith("phi") -> PromptTemplateFormat.PHI3
            else -> PromptTemplateFormat.GENERIC
        }
    }

    private fun mapQuantizationLabel(fileType: Int, fileName: String): String {
        return when (fileType) {
            0 -> "F32"
            1 -> "F16"
            2 -> "Q4_0"
            3 -> "Q4_1"
            7 -> "Q8_0"
            8 -> "Q5_0"
            9 -> "Q5_1"
            10 -> "Q2_K"
            11 -> "Q3_K_S"
            12 -> "Q3_K_M"
            13 -> "Q3_K_L"
            14 -> "Q4_K_S"
            15 -> "Q4_K_M"
            16 -> "Q5_K_S"
            17 -> "Q5_K_M"
            18 -> "Q6_K"
            19 -> "IQ2_XXS"
            20 -> "IQ2_XS"
            21 -> "Q2_K_S"
            22 -> "IQ3_XS"
            23 -> "IQ3_S"
            24 -> "IQ3_M"
            25 -> "IQ4_NL"
            26 -> "IQ3_XXS"
            27 -> "IQ1_S"
            28 -> "IQ4_XS"
            29 -> "IQ2_S"
            30 -> "IQ2_M"
            31 -> "IQ1_M"
            32 -> "BF16"
            else -> {
                val upper = fileName.uppercase()
                listOf(
                    "Q4_K_M", "Q4_K_S", "IQ4_XS", "IQ4_NL",
                    "Q5_K_M", "Q5_K_S", "Q8_0", "Q6_K",
                    "Q3_K_M", "Q3_K_S", "Q2_K", "BF16", "F16"
                ).firstOrNull { it in upper } ?: "GGUF"
            }
        }
    }

    private fun invalidMetadata(
        fileName: String,
        status: CompatibilityStatus,
        message: String
    ): GgufMetadata = GgufMetadata(
        formatVersion = 0,
        tensorCount = 0L,
        architecture = "unknown",
        modelName = fileName,
        quantizationLabel = "غير صالح",
        contextLength = 0,
        embeddingLength = 0,
        blockCount = 0,
        detectedTemplate = PromptTemplateFormat.GENERIC,
        hasEmbeddedChatTemplate = false,
        estimatedRamMb = 0L,
        compatibilityStatus = status,
        compatibilityMessage = message,
        trainedContextLength = 0
    )

    private fun readFully(stream: InputStream, size: Int): ByteArray {
        val buf = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val read = stream.read(buf, offset, size - offset)
            if (read <= 0) throw EOFException()
            offset += read
        }
        return buf
    }

    private fun skipFully(stream: InputStream, bytes: Long) {
        var remaining = bytes
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                if (stream.read() == -1) throw EOFException()
                remaining -= 1L
            }
        }
    }

    private fun readIntLE(stream: InputStream): Int {
        val bytes = readFully(stream, 4)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int
    }

    private fun readLongLE(stream: InputStream): Long {
        val bytes = readFully(stream, 8)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).long
    }

    private fun readGgufString(stream: InputStream, maxChars: Int = 512): String? {
        val len = readLongLE(stream)
        if (len < 0L || len > 10_000_000L) return null
        val toRead = len.coerceAtMost(maxChars.toLong()).toInt()
        val buf = readFully(stream, toRead)
        val remaining = len - toRead
        if (remaining > 0L) {
            skipFully(stream, remaining)
        }
        return String(buf, Charsets.UTF_8)
    }

    private fun skipValue(stream: InputStream, type: GgufType) {
        when (type) {
            GgufType.UINT8, GgufType.INT8, GgufType.BOOL -> skipFully(stream, 1L)
            GgufType.UINT16, GgufType.INT16 -> skipFully(stream, 2L)
            GgufType.UINT32, GgufType.INT32, GgufType.FLOAT32 -> skipFully(stream, 4L)
            GgufType.UINT64, GgufType.INT64, GgufType.FLOAT64 -> skipFully(stream, 8L)
            GgufType.STRING -> {
                val len = readLongLE(stream)
                if (len > 0L) skipFully(stream, len)
            }
            GgufType.ARRAY -> {
                val elemTypeId = readIntLE(stream)
                val elemType = GgufType.fromId(elemTypeId) ?: return
                val count = readLongLE(stream)
                val fixedSize = fixedElementSize(elemType)
                if (fixedSize > 0L) {
                    skipFully(stream, count * fixedSize)
                } else {
                    for (j in 0L until count) {
                        skipValue(stream, elemType)
                    }
                }
            }
        }
    }

    private fun fixedElementSize(type: GgufType): Long = when (type) {
        GgufType.UINT8, GgufType.INT8, GgufType.BOOL -> 1L
        GgufType.UINT16, GgufType.INT16 -> 2L
        GgufType.UINT32, GgufType.INT32, GgufType.FLOAT32 -> 4L
        GgufType.UINT64, GgufType.INT64, GgufType.FLOAT64 -> 8L
        else -> 0L
    }
}
