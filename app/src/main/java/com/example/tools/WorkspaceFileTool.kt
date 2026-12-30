package com.example.tools

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class WorkspaceFileItem(
    val relativePath: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long
)

class WorkspaceFileTool(context: Context) {
    val workspaceRoot: File = File(context.filesDir, "agent_workspace").apply { mkdirs() }

    fun resolveSafePath(relativePath: String): File {
        val cleaned = relativePath.trim().trimStart('/')
        val target = if (cleaned.isEmpty() || cleaned == ".") {
            workspaceRoot
        } else {
            File(workspaceRoot, cleaned)
        }
        val rootCanonical = workspaceRoot.canonicalFile
        val targetCanonical = target.canonicalFile
        val rootPath = rootCanonical.path
        val targetPath = targetCanonical.path
        if (targetPath != rootPath && !targetPath.startsWith("$rootPath${File.separator}")) {
            throw SecurityException("تم حظر الوصول: المسار ($relativePath) يخرج عن نطاق مساحة العمل المعزولة.")
        }
        return targetCanonical
    }

    suspend fun listFiles(relativeDir: String = ""): List<WorkspaceFileItem> = withContext(Dispatchers.IO) {
        val dir = resolveSafePath(relativeDir)
        if (!dir.exists() || !dir.isDirectory) return@withContext emptyList()
        val rootPath = workspaceRoot.canonicalPath
        dir.walkTopDown()
            .maxDepth(4)
            .filter { it.canonicalPath != rootPath }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .map { file ->
                val rel = file.canonicalPath.removePrefix(rootPath).trimStart(File.separatorChar)
                WorkspaceFileItem(
                    relativePath = rel,
                    name = file.name,
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isFile) file.length() else 0L,
                    lastModified = file.lastModified()
                )
            }
            .toList()
    }

    suspend fun readFile(relativePath: String, maxChars: Int = 24_000): String = withContext(Dispatchers.IO) {
        val file = resolveSafePath(relativePath)
        if (!file.exists() || !file.isFile) {
            throw IllegalArgumentException("الملف غير موجود: $relativePath")
        }
        val text = file.readText(Charsets.UTF_8)
        if (text.length > maxChars) {
            text.take(maxChars) + "\n\n... [تم اقتطاع النص بعد $maxChars حرف]"
        } else {
            text
        }
    }

    suspend fun writeFile(relativePath: String, content: String, append: Boolean = false): String =
        withContext(Dispatchers.IO) {
            val file = resolveSafePath(relativePath)
            file.parentFile?.mkdirs()
            if (append && file.exists()) {
                file.appendText(content, Charsets.UTF_8)
            } else {
                file.writeText(content, Charsets.UTF_8)
            }
            "تم حفظ الملف (${relativePath}) بحجم ${file.length()} بايت."
        }

    suspend fun deletePath(relativePath: String): String = withContext(Dispatchers.IO) {
        val target = resolveSafePath(relativePath)
        if (target.canonicalPath == workspaceRoot.canonicalPath) {
            throw SecurityException("لا يمكن حذف جذر مساحة العمل.")
        }
        if (!target.exists()) {
            throw IllegalArgumentException("العنصر غير موجود: $relativePath")
        }
        val deleted = target.deleteRecursively()
        if (!deleted) throw IllegalStateException("تعذر حذف العنصر: $relativePath")
        "تم حذف ($relativePath) بنجاح."
    }

    suspend fun clearWorkspace(): Int = withContext(Dispatchers.IO) {
        var count = 0
        workspaceRoot.listFiles()?.forEach { child ->
            if (child.deleteRecursively()) count++
        }
        count
    }
}
