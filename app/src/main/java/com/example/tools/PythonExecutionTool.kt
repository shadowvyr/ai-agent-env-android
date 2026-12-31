package com.example.tools

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

data class PythonRunOutput(
    val success: Boolean,
    val pythonVersion: String,
    val stdout: String,
    val stderr: String,
    val result: String = ""
)

data class PythonTestRunOutput(
    val success: Boolean,
    val pythonVersion: String,
    val testsRun: Int,
    val failures: Int,
    val errors: Int,
    val skipped: Int,
    val output: String
)

class PythonExecutionTool(
    private val context: Context,
    private val workingDirProvider: () -> File
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    private fun ensurePythonStarted() {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context.applicationContext))
        }
    }

    suspend fun runCode(code: String, timeoutMs: Long = 15_000L): PythonRunOutput =
        withContext(Dispatchers.IO) {
            withTimeout(timeoutMs) {
                ensurePythonStarted()
                val workDir = workingDirProvider().apply { mkdirs() }
                val py = Python.getInstance()
                val module = py.getModule("agent_runner")
                val rawJson = module.callAttr("execute_code", code, workDir.absolutePath).toString()
                val obj = json.parseToJsonElement(rawJson).jsonObject
                PythonRunOutput(
                    success = obj["ok"]?.jsonPrimitive?.booleanOrNull ?: false,
                    pythonVersion = obj["python_version"]?.jsonPrimitive?.content ?: "3.11",
                    stdout = obj["stdout"]?.jsonPrimitive?.content.orEmpty(),
                    stderr = obj["stderr"]?.jsonPrimitive?.content.orEmpty(),
                    result = obj["result"]?.jsonPrimitive?.content.orEmpty()
                )
            }
        }

    suspend fun runTests(
        pattern: String = "test*.py",
        targetPath: String = "",
        timeoutMs: Long = 20_000L
    ): PythonTestRunOutput = withContext(Dispatchers.IO) {
        withTimeout(timeoutMs) {
            ensurePythonStarted()
            val workDir = workingDirProvider().apply { mkdirs() }
            val py = Python.getInstance()
            val module = py.getModule("agent_runner")
            val rawJson = module.callAttr(
                "run_tests",
                workDir.absolutePath,
                pattern.ifBlank { "test*.py" },
                targetPath
            ).toString()
            val obj = json.parseToJsonElement(rawJson).jsonObject
            PythonTestRunOutput(
                success = obj["ok"]?.jsonPrimitive?.booleanOrNull ?: false,
                pythonVersion = obj["python_version"]?.jsonPrimitive?.content ?: "3.11",
                testsRun = obj["tests_run"]?.jsonPrimitive?.intOrNull ?: 0,
                failures = obj["failures"]?.jsonPrimitive?.intOrNull ?: 0,
                errors = obj["errors"]?.jsonPrimitive?.intOrNull ?: 0,
                skipped = obj["skipped"]?.jsonPrimitive?.intOrNull ?: 0,
                output = obj["output"]?.jsonPrimitive?.content.orEmpty()
            )
        }
    }
}
