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

data class ProjectSummary(
    val name: String,
    val fileCount: Int,
    val lastModified: Long
)

data class ProjectSearchHit(
    val relativePath: String,
    val lineNumber: Int,
    val lineText: String
)

class WorkspaceFileTool(context: Context) {
    val workspaceRoot: File = File(context.filesDir, "agent_workspace").apply { mkdirs() }

    @Volatile
    var activeProjectName: String = ""
        private set

    val activeWorkingDir: File
        get() = if (activeProjectName.isBlank()) {
            workspaceRoot
        } else {
            val dir = resolveRootPath(activeProjectName)
            if (!dir.exists()) dir.mkdirs()
            dir
        }

    fun selectProject(projectName: String): String {
        val cleaned = sanitizeProjectName(projectName)
        if (cleaned.isEmpty()) {
            activeProjectName = ""
            return "تم التبديل إلى الجذر العام لمساحة العمل (/agent_workspace)."
        }
        val projectDir = resolveRootPath(cleaned)
        if (!projectDir.exists()) {
            projectDir.mkdirs()
        }
        activeProjectName = cleaned
        return "تم تنشيط المشروع: $cleaned"
    }

    fun listProjects(): List<ProjectSummary> {
        val dirs = workspaceRoot.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()
        return dirs.sortedByDescending { it.lastModified() }.map { dir ->
            val filesCount = dir.walkTopDown().count { it.isFile }
            ProjectSummary(
                name = dir.name,
                fileCount = filesCount,
                lastModified = dir.lastModified()
            )
        }
    }

    fun createProject(projectName: String): String {
        val cleaned = sanitizeProjectName(projectName)
        require(cleaned.isNotEmpty()) { "اسم المشروع غير صالح." }
        val dir = resolveRootPath(cleaned)
        if (!dir.exists() && !dir.mkdirs()) {
            throw IllegalStateException("تعذر إنشاء مجلد المشروع: $cleaned")
        }
        activeProjectName = cleaned
        return "تم إنشاء المشروع وتفعيله: $cleaned"
    }

    fun deleteProject(projectName: String): String {
        val cleaned = sanitizeProjectName(projectName)
        require(cleaned.isNotEmpty()) { "اسم المشروع مطلوب." }
        val dir = resolveRootPath(cleaned)
        if (!dir.exists()) throw IllegalArgumentException("المشروع غير موجود: $cleaned")
        if (!dir.deleteRecursively()) throw IllegalStateException("تعذر حذف المشروع: $cleaned")
        if (activeProjectName == cleaned) {
            activeProjectName = ""
        }
        return "تم حذف المشروع: $cleaned"
    }

    fun resolveRootPath(relativePath: String): File {
        val cleaned = relativePath.trim().trimStart('/')
        val target = if (cleaned.isEmpty() || cleaned == ".") workspaceRoot else File(workspaceRoot, cleaned)
        return verifyInsideSandbox(target, relativePath)
    }

    fun resolveSafePath(relativePath: String): File {
        val cleaned = relativePath.trim().trimStart('/')
        val baseDir = activeWorkingDir
        val target = if (cleaned.isEmpty() || cleaned == ".") {
            baseDir
        } else {
            File(baseDir, cleaned)
        }
        return verifyInsideSandbox(target, relativePath)
    }

    private fun verifyInsideSandbox(target: File, rawLabel: String): File {
        val rootCanonical = workspaceRoot.canonicalFile
        val targetCanonical = target.canonicalFile
        val rootPath = rootCanonical.path
        val targetPath = targetCanonical.path
        if (targetPath != rootPath && !targetPath.startsWith("$rootPath${File.separator}")) {
            throw SecurityException("تم حظر الوصول: المسار ($rawLabel) يخرج عن نطاق مساحة العمل المعزولة.")
        }
        return targetCanonical
    }

    private fun sanitizeProjectName(raw: String): String {
        return raw.trim()
            .replace(Regex("[\\\\/]+"), "_")
            .replace("..", "_")
            .trim('_')
    }

    suspend fun listFiles(relativeDir: String = ""): List<WorkspaceFileItem> = withContext(Dispatchers.IO) {
        val dir = resolveSafePath(relativeDir)
        if (!dir.exists() || !dir.isDirectory) return@withContext emptyList()
        val basePath = activeWorkingDir.canonicalPath
        dir.walkTopDown()
            .maxDepth(5)
            .filter { it.canonicalPath != basePath && !it.name.equals("__pycache__") }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .map { file ->
                val rel = file.canonicalPath.removePrefix(basePath).trimStart(File.separatorChar)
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

    suspend fun createDirectory(relativeDir: String): String = withContext(Dispatchers.IO) {
        val dir = resolveSafePath(relativeDir)
        if (!dir.exists() && !dir.mkdirs()) {
            throw IllegalStateException("تعذر إنشاء المجلد: $relativeDir")
        }
        "تم إنشاء المجلد: $relativeDir"
    }

    suspend fun readFile(relativePath: String, maxChars: Int = 32_000): String = withContext(Dispatchers.IO) {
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

    suspend fun editFile(
        relativePath: String,
        newText: String,
        oldText: String = "",
        append: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        val file = resolveSafePath(relativePath)
        if (!file.exists() || !file.isFile) {
            throw IllegalArgumentException("الملف غير موجود داخل مجلد العمل: $relativePath")
        }
        val current = file.readText(Charsets.UTF_8)
        when {
            oldText.isNotEmpty() -> {
                if (!current.contains(oldText)) {
                    throw IllegalArgumentException(
                        "تعذر التعديل: لم يتم العثور على النص المحدد داخل '$relativePath'. اقرأ الملف أولاً أو تحقق من النص المطلوب استبداله."
                    )
                }
                val updated = current.replaceFirst(oldText, newText)
                file.writeText(updated, Charsets.UTF_8)
                "تم تعديل الملف ($relativePath) باستبدال النص بنجاح (${file.length()} بايت)."
            }
            append -> {
                val sep = if (current.isNotEmpty() && !current.endsWith("\n") && !newText.startsWith("\n")) "\n" else ""
                val updated = current + sep + newText
                file.writeText(updated, Charsets.UTF_8)
                "تمت إضافة التعديل إلى نهاية الملف ($relativePath) بنجاح (${file.length()} بايت)."
            }
            else -> {
                file.writeText(newText, Charsets.UTF_8)
                "تم تحديث محتوى الملف ($relativePath) بنجاح (${file.length()} بايت)."
            }
        }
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

    suspend fun searchInFiles(
        query: String,
        relativeDir: String = "",
        maxHits: Int = 60
    ): List<ProjectSearchHit> = withContext(Dispatchers.IO) {
        val cleanedQuery = query.trim()
        if (cleanedQuery.isEmpty()) return@withContext emptyList()
        val searchRoot = resolveSafePath(relativeDir)
        if (!searchRoot.exists()) return@withContext emptyList()
        val basePath = activeWorkingDir.canonicalPath
        val hits = mutableListOf<ProjectSearchHit>()

        val files = if (searchRoot.isFile) sequenceOf(searchRoot) else {
            searchRoot.walkTopDown()
                .filter { it.isFile && !it.path.contains("__pycache__") && it.length() <= 1_024_000L }
        }

        for (file in files) {
            if (hits.size >= maxHits) break
            val rel = file.canonicalPath.removePrefix(basePath).trimStart(File.separatorChar)
            runCatching {
                file.useLines(Charsets.UTF_8) { lines ->
                    lines.forEachIndexed { idx, line ->
                        if (hits.size >= maxHits) return@forEachIndexed
                        if (line.contains(cleanedQuery, ignoreCase = true)) {
                            hits.add(
                                ProjectSearchHit(
                                    relativePath = rel,
                                    lineNumber = idx + 1,
                                    lineText = line.trim().take(240)
                                )
                            )
                        }
                    }
                }
            }
        }
        hits
    }

    suspend fun clearWorkspace(): Int = withContext(Dispatchers.IO) {
        var count = 0
        workspaceRoot.listFiles()?.forEach { child ->
            if (child.deleteRecursively()) count++
        }
        activeProjectName = ""
        count
    }
}
