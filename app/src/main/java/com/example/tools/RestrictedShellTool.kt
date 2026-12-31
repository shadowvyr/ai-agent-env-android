package com.example.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class RestrictedShellTool(
    private val fileTool: WorkspaceFileTool
) {
    private val allowedCommands = setOf(
        "pwd", "ls", "cat", "head", "tail", "wc", "grep",
        "mkdir", "touch", "cp", "mv", "rm", "echo", "stat", "help"
    )

    fun isMutatingCommand(rawCommand: String): Boolean {
        val tokens = tokenize(rawCommand)
        val cmd = tokens.firstOrNull()?.lowercase() ?: return false
        return cmd in setOf("mkdir", "touch", "cp", "mv", "rm") || ">" in rawCommand
    }

    suspend fun execute(rawCommand: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return@withContext false to "أمر فارغ."

        if (listOf(";", "&&", "||", "|", "`", "$(").any { it in trimmed }) {
            return@withContext false to "مرفوض أمنياً: لا يُسمح بسلاسل الأوامر أو الأنابيب في الطرفية المقيدة."
        }

        val tokens = tokenize(trimmed)
        if (tokens.isEmpty()) return@withContext false to "تعذر تحليل الأمر."

        val cmd = tokens[0].lowercase()
        val args = tokens.drop(1)

        if (cmd !in allowedCommands) {
            return@withContext false to "الأمر '$cmd' غير مدرج في القائمة البيضاء الآمنة. الأوامر المتاحة: ${allowedCommands.joinToString(", ")}"
        }

        try {
            val output = when (cmd) {
                "help" -> "الأوامر المتاحة داخل مساحة العمل المعزولة:\n" +
                    "pwd, ls [dir], cat <file>, head [-n N] <file>, tail [-n N] <file>, wc <file>, " +
                    "grep <pattern> <file>, mkdir <dir>, touch <file>, cp <src> <dst>, mv <src> <dst>, rm <path>, stat <path>, echo <text>"
                "pwd" -> if (fileTool.activeProjectName.isBlank()) "/workspace" else "/workspace/${fileTool.activeProjectName}"
                "echo" -> args.joinToString(" ")
                "ls" -> {
                    val targetRel = args.firstOrNull { !it.startsWith("-") }.orEmpty()
                    val target = fileTool.resolveSafePath(targetRel)
                    if (!target.exists()) return@withContext false to "المسار غير موجود: $targetRel"
                    if (target.isFile) {
                        "${target.name} (${target.length()} B)"
                    } else {
                        val children = target.listFiles()?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name }).orEmpty()
                        if (children.isEmpty()) "(مجلد فارغ)"
                        else children.joinToString("\n") { f ->
                            if (f.isDirectory) "[DIR]  ${f.name}/" else "[FILE] ${f.name} (${f.length()} B)"
                        }
                    }
                }
                "cat" -> {
                    val path = args.firstOrNull() ?: return@withContext false to "الاستخدام: cat <file>"
                    fileTool.readFile(path)
                }
                "head", "tail" -> {
                    var linesCount = 20
                    var fileArg: String? = null
                    var i = 0
                    while (i < args.size) {
                        if (args[i] == "-n" && i + 1 < args.size) {
                            linesCount = args[i + 1].toIntOrNull()?.coerceIn(1, 200) ?: 20
                            i += 2
                        } else {
                            fileArg = args[i]
                            i++
                        }
                    }
                    val path = fileArg ?: return@withContext false to "الاستخدام: $cmd [-n N] <file>"
                    val lines = fileTool.readFile(path).lines()
                    if (cmd == "head") lines.take(linesCount).joinToString("\n")
                    else lines.takeLast(linesCount).joinToString("\n")
                }
                "wc" -> {
                    val path = args.firstOrNull() ?: return@withContext false to "الاستخدام: wc <file>"
                    val content = fileTool.readFile(path, maxChars = 500_000)
                    val lines = if (content.isEmpty()) 0 else content.lines().size
                    val words = content.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
                    val bytes = content.toByteArray(Charsets.UTF_8).size
                    "الأسطر: $lines | الكلمات: $words | البايتات: $bytes ($path)"
                }
                "grep" -> {
                    if (args.size < 2) return@withContext false to "الاستخدام: grep <pattern> <file>"
                    val pattern = args[0]
                    val path = args[1]
                    val matches = fileTool.readFile(path, maxChars = 200_000)
                        .lines()
                        .mapIndexedNotNull { idx, line ->
                            if (line.contains(pattern, ignoreCase = true)) "${idx + 1}: $line" else null
                        }
                    if (matches.isEmpty()) "لا توجد نتائج مطابقة لـ '$pattern'."
                    else matches.take(80).joinToString("\n")
                }
                "mkdir" -> {
                    val path = args.firstOrNull() ?: return@withContext false to "الاستخدام: mkdir <dir>"
                    val dir = fileTool.resolveSafePath(path)
                    if (dir.exists() || dir.mkdirs()) "تم إنشاء المجلد: $path"
                    else return@withContext false to "تعذر إنشاء المجلد: $path"
                }
                "touch" -> {
                    val path = args.firstOrNull() ?: return@withContext false to "الاستخدام: touch <file>"
                    val f = fileTool.resolveSafePath(path)
                    f.parentFile?.mkdirs()
                    if (!f.exists()) f.createNewFile() else f.setLastModified(System.currentTimeMillis())
                    "تم تحديث/إنشاء الملف: $path"
                }
                "cp" -> {
                    if (args.size < 2) return@withContext false to "الاستخدام: cp <src> <dst>"
                    val src = fileTool.resolveSafePath(args[0])
                    val dst = fileTool.resolveSafePath(args[1])
                    if (!src.exists() || !src.isFile) return@withContext false to "ملف المصدر غير موجود: ${args[0]}"
                    dst.parentFile?.mkdirs()
                    src.copyTo(dst, overwrite = true)
                    "تم النسخ إلى ${args[1]}"
                }
                "mv" -> {
                    if (args.size < 2) return@withContext false to "الاستخدام: mv <src> <dst>"
                    val src = fileTool.resolveSafePath(args[0])
                    val dst = fileTool.resolveSafePath(args[1])
                    if (!src.exists()) return@withContext false to "العنصر غير موجود: ${args[0]}"
                    dst.parentFile?.mkdirs()
                    if (src.renameTo(dst)) "تم النقل إلى ${args[1]}"
                    else return@withContext false to "فشل النقل."
                }
                "rm" -> {
                    val path = args.firstOrNull { !it.startsWith("-") }
                        ?: return@withContext false to "الاستخدام: rm <path>"
                    fileTool.deletePath(path)
                }
                "stat" -> {
                    val path = args.firstOrNull() ?: return@withContext false to "الاستخدام: stat <path>"
                    val target = fileTool.resolveSafePath(path)
                    if (!target.exists()) return@withContext false to "غير موجود: $path"
                    "الاسم: ${target.name} | النوع: ${if (target.isDirectory) "مجلد" else "ملف"} | الحجم: ${target.length()} بايت"
                }
                else -> return@withContext false to "أمر غير معروف."
            }
            true to output
        } catch (e: Exception) {
            false to (e.message ?: "خطأ أثناء تنفيذ الأمر.")
        }
    }

    private fun tokenize(input: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var quoteChar: Char? = null
        for (ch in input) {
            when {
                quoteChar != null -> {
                    if (ch == quoteChar) quoteChar = null
                    else current.append(ch)
                }
                ch == '"' || ch == '\'' -> quoteChar = ch
                ch.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) result.add(current.toString())
        return result
    }
}
