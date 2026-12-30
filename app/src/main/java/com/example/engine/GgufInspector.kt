package com.example.engine

import android.app.ActivityManager
import android.content.Context
import com.example.core.model.CompatibilityStatus
import com.example.core.model.GgufMetadata
import com.example.core.model.PromptTemplateFormat
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

object GgufInspector {
    private const val GGUF_MAGIC = 0x46554747 // "GGUF" little-endian

    private val supportedArchitectures = setOf(
        "llama", "qwen2", "qwen2moe", "gemma", "gemma2", "gemma3",
        "phi2", "phi3", "mistral", "mixtral", "starcoder2", "deepseek2", "olmo2"
    )

    private enum class GgufType(val id: Int) {
        UINT8(0), INT8(1), UINT16(2), INT16(3), UINT32(4), INT32(5),
        FLOAT32(6), BOOL(7), STRING(8), ARRAY(9), UINT64(10), INT64(11), FLOAT64(12);

        companion object {
            fun fromId(id: Int): GgufType? = entries.firstOrNull { it.id == id }
        }
    }

    fun inspect(context: Context, file: File): GgufMetadata {
        if (!file.exists() || !file.isFile || file.length() < 24L) {
            return invalidMetadata(
                fileName = file.name,
                status = CompatibilityStatus.MISSING_FILE,
                message = "الملف غير موجود أو حجمه غير صالح ليكون نموذج GGUF."
            )
        }

        return try {
            RandomAccessFile(file, "r").use { raf ->
                val magic = readIntLE(raf)
                if (magic != GGUF_MAGIC) {
                    return invalidMetadata(
                        fileName = file.name,
                        status = CompatibilityStatus.UNSUPPORTED_FORMAT,
                        message = "البصمة السحرية للملف لا تطابق صيغة GGUF القياسية."
                    )
                }

                val version = readIntLE(raf)
                if (version !in 2..3) {
                    return invalidMetadata(
                        fileName = file.name,
                        status = CompatibilityStatus.UNSUPPORTED_FORMAT,
                        message = "إصدار GGUF ($version) غير مدعوم؛ الإصدارات المدعومة هي 2 و 3."
                    )
                }

                val tensorCount = readLongLE(raf)
                val kvCount = readLongLE(raf)
                val kvToRead = kvCount.coerceAtMost(512L).toInt()

                var arch = "unknown"
                var modelName = file.nameWithoutExtension
                var fileType = -1
                var contextLength = 2048
                var embeddingLength = 0
                var blockCount = 0
                var chatTemplate: String? = null

                for (i in 0 until kvToRead) {
                    val key = readGgufString(raf) ?: break
                    val typeId = readIntLE(raf)
                    val valueType = GgufType.fromId(typeId) ?: break

                    when {
                        key == "general.architecture" && valueType == GgufType.STRING -> {
                            arch = (readGgufString(raf) ?: "unknown").lowercase()
                        }
                        key == "general.name" && valueType == GgufType.STRING -> {
                            modelName = readGgufString(raf)?.takeIf { it.isNotBlank() } ?: modelName
                        }
                        key == "general.file_type" && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            fileType = readIntLE(raf)
                        }
                        key == "tokenizer.chat_template" && valueType == GgufType.STRING -> {
                            chatTemplate = readGgufString(raf, maxChars = 4096)
                        }
                        key.endsWith(".context_length") && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            contextLength = readIntLE(raf).coerceIn(512, 131072)
                        }
                        key.endsWith(".embedding_length") && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            embeddingLength = readIntLE(raf).coerceAtLeast(0)
                        }
                        key.endsWith(".block_count") && (valueType == GgufType.UINT32 || valueType == GgufType.INT32) -> {
                            blockCount = readIntLE(raf).coerceAtLeast(0)
                        }
                        else -> {
                            skipValue(raf, valueType)
                        }
                    }
                }

                val quantLabel = mapQuantizationLabel(fileType, file.name)
                val detectedTemplate = detectPromptTemplate(arch, chatTemplate)
                val fileSizeMb = (file.length() / (1024L * 1024L)).coerceAtLeast(1L)
                val estimatedRamMb = fileSizeMb + (contextLength / 2048L * 160L) + 220L
                val (availRamMb, totalRamMb) = queryDeviceMemoryMb(context)

                val (status, message) = when {
                    arch != "unknown" && arch !in supportedArchitectures -> {
                        CompatibilityStatus.INCOMPATIBLE_ARCHITECTURE to
                            "المعمارية ($arch) غير مدرجة ضمن معماريات llama.cpp المؤكدة في هذا الإصدار."
                    }
                    estimatedRamMb > (availRamMb * 0.92).toLong() && availRamMb > 0L -> {
                        CompatibilityStatus.WARNING_HIGH_MEMORY to
                            "متوافق مبدئياً ($arch / $quantLabel) لكن استهلاك الذاكرة المقدّر (${estimatedRamMb}MB) قريب من المتاح حالياً (${availRamMb}MB من ${totalRamMb}MB)."
                    }
                    else -> {
                        CompatibilityStatus.COMPATIBLE to
                            "ملف GGUF v$version صالح ومتوافق ($arch • $quantLabel • سياق $contextLength)."
                    }
                }

                GgufMetadata(
                    formatVersion = version,
                    tensorCount = tensorCount,
                    architecture = arch,
                    modelName = modelName,
                    quantizationLabel = quantLabel,
                    contextLength = contextLength,
                    embeddingLength = embeddingLength,
                    blockCount = blockCount,
                    detectedTemplate = detectedTemplate,
                    hasEmbeddedChatTemplate = !chatTemplate.isNullOrBlank(),
                    estimatedRamMb = estimatedRamMb,
                    compatibilityStatus = status,
                    compatibilityMessage = message
                )
            }
        } catch (e: EOFException) {
            invalidMetadata(
                fileName = file.name,
                status = CompatibilityStatus.UNSUPPORTED_FORMAT,
                message = "انتهى ملف GGUF بشكل مفاجئ أثناء قراءة الترويسة (الملف ناقص أو تالف)."
            )
        } catch (e: Exception) {
            invalidMetadata(
                fileName = file.name,
                status = CompatibilityStatus.UNSUPPORTED_FORMAT,
                message = "تعذر تحليل ترويسة GGUF: ${e.message ?: "خطأ غير معروف"}"
            )
        }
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
            else -> {
                val upper = fileName.uppercase()
                listOf("Q4_K_M", "Q4_K_S", "Q5_K_M", "Q8_0", "Q6_K", "Q3_K_M", "Q2_K", "F16")
                    .firstOrNull { it in upper } ?: "GGUF"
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
        compatibilityMessage = message
    )

    private fun readIntLE(raf: RandomAccessFile): Int {
        val bytes = ByteArray(4)
        raf.readFully(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int
    }

    private fun readLongLE(raf: RandomAccessFile): Long {
        val bytes = ByteArray(8)
        raf.readFully(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).long
    }

    private fun readGgufString(raf: RandomAccessFile, maxChars: Int = 512): String? {
        val len = readLongLE(raf)
        if (len < 0L || len > 10_000_000L) return null
        val toRead = len.coerceAtMost(maxChars.toLong()).toInt()
        val buf = ByteArray(toRead)
        raf.readFully(buf)
        val remaining = len - toRead
        if (remaining > 0L) {
            raf.seek(raf.filePointer + remaining)
        }
        return String(buf, Charsets.UTF_8)
    }

    private fun skipValue(raf: RandomAccessFile, type: GgufType) {
        when (type) {
            GgufType.UINT8, GgufType.INT8, GgufType.BOOL -> raf.seek(raf.filePointer + 1L)
            GgufType.UINT16, GgufType.INT16 -> raf.seek(raf.filePointer + 2L)
            GgufType.UINT32, GgufType.INT32, GgufType.FLOAT32 -> raf.seek(raf.filePointer + 4L)
            GgufType.UINT64, GgufType.INT64, GgufType.FLOAT64 -> raf.seek(raf.filePointer + 8L)
            GgufType.STRING -> {
                val len = readLongLE(raf)
                if (len > 0L) raf.seek(raf.filePointer + len)
            }
            GgufType.ARRAY -> {
                val elemTypeId = readIntLE(raf)
                val elemType = GgufType.fromId(elemTypeId) ?: return
                val count = readLongLE(raf)
                val fixedSize = fixedElementSize(elemType)
                if (fixedSize > 0L) {
                    raf.seek(raf.filePointer + count * fixedSize)
                } else {
                    for (j in 0L until count) {
                        skipValue(raf, elemType)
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
