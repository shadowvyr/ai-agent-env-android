package com.example.tools

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Runs real commands via `/system/bin/sh` confined to the app's active workspace sandbox.
 * No root access is ever requested or permitted. Enforces execution timeout, stdout/stderr
 * byte cap, privilege-escalation blocking, and immediate termination via [stopActiveCommand].
 */
class RestrictedShellTool(
    private val fileTool: WorkspaceFileTool,
    private val sandboxTempDir: File? = null,
    private val shellBinaryPath: String = DEFAULT_SHELL_BINARY
) {
    private val activeProcess = AtomicReference<Process?>(null)
    private val stopRequested = AtomicBoolean(false)

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    fun isMutatingCommand(rawCommand: String): Boolean {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return false
        return MUTATING_REGEX.containsMatchIn(trimmed)
    }

    fun isDeletionCommand(rawCommand: String): Boolean {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return false
        return DELETION_REGEX.containsMatchIn(trimmed)
    }

    fun isNetworkSendCommand(rawCommand: String): Boolean {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return false
        return NETWORK_COMMAND_REGEX.containsMatchIn(trimmed)
    }

    /**
     * Immediately kills any currently running shell command process.
     */
    fun stopActiveCommand(): Boolean {
        stopRequested.set(true)
        val proc = activeProcess.getAndSet(null) ?: return false
        runCatching { proc.destroy() }
        runCatching {
            if (proc.isAlive) {
                proc.destroyForcibly()
            }
        }
        _isRunning.value = false
        return true
    }

    suspend fun execute(
        rawCommand: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        maxOutputBytes: Int = DEFAULT_MAX_OUTPUT_BYTES
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return@withContext false to "أمر فارغ."

        if (ROOT_OR_PRIV_ESC_REGEX.containsMatchIn(trimmed)) {
            return@withContext false to "مرفوض أمنياً: لا يُسمح بطلب صلاحيات root أو رفع الامتيازات (su/sudo/magisk/mount)."
        }

        val shellFile = File(shellBinaryPath)
        if (!shellFile.exists() || !shellFile.canExecute()) {
            return@withContext false to "تعذر العثور على الصدفة '$shellBinaryPath' أو تشغيلها."
        }

        // Ensure sandbox directories exist inside app private storage.
        val workDir = fileTool.activeWorkingDir.apply { mkdirs() }
        val tmpDir = (sandboxTempDir ?: File(fileTool.workspaceRoot, ".tmp")).apply { mkdirs() }
        val homeDir = workDir

        val safeTimeoutMs = timeoutMs.coerceIn(500L, MAX_ALLOWED_TIMEOUT_MS)
        val safeMaxBytes = maxOutputBytes.coerceIn(256, MAX_ALLOWED_OUTPUT_BYTES)

        stopRequested.set(false)
        _isRunning.value = true

        val pb = ProcessBuilder(shellBinaryPath, "-c", trimmed)
            .directory(workDir)
            .redirectErrorStream(true)

        val env = pb.environment()
        env.clear()
        env["HOME"] = homeDir.canonicalPath
        env["PWD"] = workDir.canonicalPath
        env["TMPDIR"] = tmpDir.canonicalPath
        env["TEMP"] = tmpDir.canonicalPath
        env["TMP"] = tmpDir.canonicalPath
        env["TERM"] = "xterm"
        env["LANG"] = "C.UTF-8"
        env["LC_ALL"] = "C.UTF-8"
        env["PATH"] = if (shellBinaryPath == DEFAULT_SHELL_BINARY) {
            "/system/bin:/system/xbin"
        } else {
            "/usr/local/bin:/usr/bin:/bin"
        }

        var process: Process? = null
        val outputBuffer = ByteArrayOutputStream()
        val wasTruncated = AtomicBoolean(false)

        try {
            process = pb.start()
            // Close stdin immediately so interactive commands do not hang waiting for input.
            runCatching { process.outputStream.close() }
            activeProcess.set(process)

            val readerThread = Thread {
                runCatching {
                    process.inputStream.use { input ->
                        val chunk = ByteArray(4096)
                        var captured = 0
                        while (true) {
                            val read = input.read(chunk)
                            if (read == -1) break
                            val remaining = safeMaxBytes - captured
                            if (remaining > 0) {
                                val toWrite = read.coerceAtMost(remaining)
                                synchronized(outputBuffer) {
                                    outputBuffer.write(chunk, 0, toWrite)
                                }
                                captured += toWrite
                                if (read > remaining) {
                                    wasTruncated.set(true)
                                }
                            } else {
                                wasTruncated.set(true)
                            }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                name = "sandbox-sh-reader"
                start()
            }

            val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(safeTimeoutMs)
            var exited = false
            var timedOut = false
            while (!exited) {
                if (stopRequested.get()) {
                    terminateProcess(process)
                    break
                }
                val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
                if (remainingMs <= 0) {
                    timedOut = true
                    terminateProcess(process)
                    break
                }
                exited = process.waitFor(remainingMs.coerceAtMost(100L), TimeUnit.MILLISECONDS)
            }

            runCatching { readerThread.join(600L) }

            val rawOutput = synchronized(outputBuffer) {
                outputBuffer.toString(Charsets.UTF_8.name())
            }.trimEnd()
            val formatted = buildString {
                if (rawOutput.isNotEmpty()) append(rawOutput)
                if (wasTruncated.get()) {
                    if (isNotEmpty()) append("\n")
                    append("...(تم اقتطاع المخرجات عند حد ${safeMaxBytes / 1024} كيلوبايت)")
                }
            }

            if (stopRequested.get()) {
                val msg = if (formatted.isNotEmpty()) {
                    "$formatted\n[تم إيقاف الأمر بواسطة المستخدم]"
                } else {
                    "تم إيقاف الأمر بواسطة المستخدم."
                }
                return@withContext false to msg
            }

            if (timedOut) {
                val msg = if (formatted.isNotEmpty()) {
                    "$formatted\n[انتهت المهلة القصوى (${safeTimeoutMs / 1000} ثانية) وتم إيقاف العملية]"
                } else {
                    "انتهت المهلة القصوى (${safeTimeoutMs / 1000} ثانية) وتم إيقاف الأمر."
                }
                return@withContext false to msg
            }

            val exitCode = runCatching { process.exitValue() }.getOrDefault(-1)
            if (exitCode == 0) {
                true to formatted.ifEmpty { "(تم التنفيذ بنجاح بدون مخرجات نصية)" }
            } else {
                val errBody = if (formatted.isNotEmpty()) {
                    "$formatted\n[رمز الخروج: $exitCode]"
                } else {
                    "فشل تنفيذ الأمر (رمز الخروج: $exitCode)."
                }
                false to errBody
            }
        } catch (ce: CancellationException) {
            process?.let { terminateProcess(it) }
            throw ce
        } catch (e: Exception) {
            process?.let { terminateProcess(it) }
            false to (e.message ?: "خطأ أثناء تنفيذ الأمر داخل الصدفة المعزولة.")
        } finally {
            if (process != null) {
                activeProcess.compareAndSet(process, null)
            }
            _isRunning.value = false
        }
    }

    private fun terminateProcess(proc: Process) {
        runCatching { proc.destroy() }
        runCatching {
            if (!proc.waitFor(200L, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
            }
        }
    }

    companion object {
        const val DEFAULT_SHELL_BINARY = "/system/bin/sh"
        const val DEFAULT_TIMEOUT_MS = 30_000L
        const val MAX_ALLOWED_TIMEOUT_MS = 120_000L
        const val DEFAULT_MAX_OUTPUT_BYTES = 64 * 1024
        const val MAX_ALLOWED_OUTPUT_BYTES = 512 * 1024

        private val ROOT_OR_PRIV_ESC_REGEX = Regex(
            """(^|[\s;&|(`])(su|sudo|magisk|chroot|mount|umount|setenforce)(\s|$|[\s;&|)`])""",
            RegexOption.IGNORE_CASE
        )

        private val MUTATING_REGEX = Regex(
            """(^|[\s;&|])(rm|mv|cp|mkdir|rmdir|touch|chmod|chown|ln|tee|dd|sed\s+-i|unlink)(\s|$)|>|>>""",
            RegexOption.IGNORE_CASE
        )

        private val DELETION_REGEX = Regex(
            """(^|[\s;&|(`])(rm|rmdir|unlink|shred|truncate)(\s|$)|find\b.*-delete\b""",
            RegexOption.IGNORE_CASE
        )

        private val NETWORK_COMMAND_REGEX = Regex(
            """(^|[\s;&|(`])(curl|wget|nc|netcat|ncat|ssh|scp|sftp|ftp|telnet|socat|ping|toybox\s+nc|busybox\s+wget|busybox\s+nc)(\s|$)""",
            RegexOption.IGNORE_CASE
        )
    }
}
