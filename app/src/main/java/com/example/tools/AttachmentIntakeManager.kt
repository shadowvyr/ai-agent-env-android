package com.example.tools

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.example.core.model.WorkspaceAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class AttachmentIntakeManager(
    private val context: Context,
    private val fileTool: WorkspaceFileTool
) {
    suspend fun ingestUri(uri: Uri, forceImage: Boolean = false): Result<WorkspaceAttachment> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                val rawName = queryDisplayName(uri) ?: if (forceImage) "image_${System.currentTimeMillis()}.png" else "file_${System.currentTimeMillis()}"
                val safeFileName = sanitizeFileName(rawName)
                val mimeType = resolver.getType(uri).orEmpty().ifBlank {
                    guessMimeFromName(safeFileName, forceImage)
                }
                val isImage = forceImage || mimeType.startsWith("image/", ignoreCase = true)

                val uniquePrefix = UUID.randomUUID().toString().take(6)
                val relPath = "attachments/${uniquePrefix}_$safeFileName"
                val destFile = fileTool.resolveSafePath(relPath)
                destFile.parentFile?.mkdirs()

                resolver.openInputStream(uri)?.use { input ->
                    destFile.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                } ?: throw IllegalStateException("تعذر فتح المرفق المحدد للقراءة.")

                val sizeBytes = destFile.length()
                var widthPx = 0
                var heightPx = 0
                var previewText = ""

                if (isImage) {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(destFile.absolutePath, opts)
                    widthPx = opts.outWidth.coerceAtLeast(0)
                    heightPx = opts.outHeight.coerceAtLeast(0)
                } else if (isLikelyTextFile(safeFileName, mimeType) && sizeBytes <= 2 * 1024 * 1024L) {
                    previewText = runCatching {
                        val content = destFile.readText(Charsets.UTF_8)
                        if (content.length > 3500) content.take(3500) + "\n... [مقتطع]" else content
                    }.getOrDefault("")
                }

                WorkspaceAttachment(
                    id = UUID.randomUUID().toString(),
                    displayName = safeFileName,
                    mimeType = mimeType,
                    isImage = isImage,
                    workspaceRelativePath = relPath,
                    previewText = previewText,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    sizeBytes = sizeBytes
                )
            }
        }

    fun resolveAttachmentFile(attachment: WorkspaceAttachment): File {
        return fileTool.resolveSafePath(attachment.workspaceRelativePath)
    }

    private fun queryDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
        }.getOrNull()
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|]+"), "_")
            .replace("..", "_")
            .ifBlank { "attachment_${System.currentTimeMillis()}" }
            .take(80)
    }

    private fun guessMimeFromName(name: String, forceImage: Boolean): String {
        if (forceImage) return "image/*"
        return when (name.substringAfterLast('.', "").lowercase()) {
            "py" -> "text/x-python"
            "json" -> "application/json"
            "csv" -> "text/csv"
            "md" -> "text/markdown"
            "txt", "log" -> "text/plain"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            else -> "application/octet-stream"
        }
    }

    private fun isLikelyTextFile(name: String, mime: String): Boolean {
        if (mime.startsWith("text/", ignoreCase = true)) return true
        if (mime.contains("json", ignoreCase = true) || mime.contains("xml", ignoreCase = true)) return true
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf(
            "py", "txt", "md", "json", "csv", "tsv", "yaml", "yml",
            "kt", "java", "js", "ts", "html", "css", "sql", "xml", "sh", "ini", "toml", "log"
        )
    }
}
