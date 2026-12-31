package com.example.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.core.database.ModelEntity
import com.example.core.model.CompatibilityStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

sealed interface ImportResult {
    data class Success(val model: ModelEntity) : ImportResult
    data class Error(val message: String) : ImportResult
}

class ModelImportManager(private val context: Context) {
    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { mkdirs() }

    suspend fun reinspectLocalFile(
        file: File,
        targetContextTokens: Int
    ) = withContext(Dispatchers.IO) {
        GgufInspector.inspect(context, file, targetContextTokens)
    }

    suspend fun importFromUri(
        uri: Uri,
        targetContextTokens: Int = GgufInspector.DEFAULT_EFFECTIVE_CONTEXT_TOKENS,
        onProgress: (copiedBytes: Long, totalBytes: Long) -> Unit
    ): ImportResult = withContext(Dispatchers.IO) {
        val (displayFileName, expectedSize) = resolveFileMeta(uri)
        if (!displayFileName.endsWith(".gguf", ignoreCase = true)) {
            return@withContext ImportResult.Error("يرجى اختيار ملف بامتداد .gguf فقط.")
        }

        val modelId = UUID.randomUUID().toString()
        val safeName = displayFileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val destFile = File(modelsDir, "${modelId.take(8)}_$safeName")

        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var copied = 0L
            val buffer = ByteArray(256 * 1024)

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        copied += read
                        onProgress(copied, expectedSize)
                    }
                    output.flush()
                }
            } ?: return@withContext ImportResult.Error("تعذر فتح ملف النموذج المحدد من النظام.")

            val metadata = GgufInspector.inspect(context, destFile, targetContextTokens)
            if (metadata.compatibilityStatus == CompatibilityStatus.UNSUPPORTED_FORMAT ||
                metadata.compatibilityStatus == CompatibilityStatus.MISSING_FILE
            ) {
                destFile.delete()
                return@withContext ImportResult.Error(metadata.compatibilityMessage)
            }

            val shaPrefix = digest.digest().take(6).joinToString("") { "%02x".format(it) }
            val entity = ModelEntity(
                id = modelId,
                displayName = metadata.modelName,
                fileName = displayFileName,
                localPath = destFile.absolutePath,
                fileSizeBytes = destFile.length(),
                sha256Prefix = shaPrefix,
                architecture = metadata.architecture,
                quantizationLabel = metadata.quantizationLabel,
                formatVersion = metadata.formatVersion,
                tensorCount = metadata.tensorCount,
                contextLength = metadata.contextLength,
                embeddingLength = metadata.embeddingLength,
                blockCount = metadata.blockCount,
                detectedTemplate = metadata.detectedTemplate,
                hasEmbeddedChatTemplate = metadata.hasEmbeddedChatTemplate,
                estimatedRamMb = metadata.estimatedRamMb,
                compatibilityStatus = metadata.compatibilityStatus,
                compatibilityMessage = metadata.compatibilityMessage
            )
            ImportResult.Success(entity)
        } catch (e: Exception) {
            destFile.delete()
            ImportResult.Error("فشل استيراد النموذج: ${e.message ?: "خطأ غير متوقع"}")
        }
    }

    private fun resolveFileMeta(uri: Uri): Pair<String, Long> {
        var name = "model.gguf"
        var size = -1L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
            }
        }
        return name to size
    }
}
