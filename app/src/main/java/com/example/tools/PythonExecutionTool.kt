package com.example.tools

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

data class PythonRunOutput(
    val success: Boolean,
    val pythonVersion: String,
    val stdout: String,
    val stderr: String
)

class PythonExecutionTool(
    private val context: Context,
    private val workspaceRoot: File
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
                val py = Python.getInstance()
                val module = py.getModule("agent_runner")
                val rawJson = module.callAttr("execute_code", code, workspaceRoot.absolutePath).toString()
                val obj = json.parseToJsonElement(rawJson).jsonObject
                PythonRunOutput(
                    success = obj["ok"]?.jsonPrimitive?.booleanOrNull ?: false,
                    pythonVersion = obj["python_version"]?.jsonPrimitive?.content ?: "3.11",
                    stdout = obj["stdout"]?.jsonPrimitive?.content.orEmpty(),
                    stderr = obj["stderr"]?.jsonPrimitive?.content.orEmpty()
                )
            }
        }
}
