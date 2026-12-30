package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.agent.AgentParsedAction
import com.example.agent.ToolCallParser
import com.example.core.model.CompatibilityStatus
import com.example.core.model.PromptTemplateFormat
import com.example.core.model.ToolKind
import com.example.engine.GgufInspector
import com.example.engine.PromptMessage
import com.example.engine.PromptTemplateAdapter
import com.example.tools.RestrictedShellTool
import com.example.tools.WorkspaceFileTool
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AgentEnvironmentCoreTest {

    @Test
    fun `gguf inspector parses valid gguf v3 header and detects qwen2 chatml`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File(context.cacheDir, "test_qwen2_q4_k_m.gguf")
        tempFile.writeBytes(
            buildMinimalGgufV3(
                arch = "qwen2",
                name = "Qwen2.5-1.5B-Instruct",
                fileType = 15, // Q4_K_M
                contextLen = 4096,
                chatTemplate = "<|im_start|>user\n{{content}}<|im_end|>"
            )
        )

        val meta = GgufInspector.inspect(context, tempFile)
        assertEquals(3, meta.formatVersion)
        assertEquals("qwen2", meta.architecture)
        assertEquals("Qwen2.5-1.5B-Instruct", meta.modelName)
        assertEquals("Q4_K_M", meta.quantizationLabel)
        assertEquals(4096, meta.contextLength)
        assertEquals(PromptTemplateFormat.CHAT_ML, meta.detectedTemplate)
        assertEquals(CompatibilityStatus.COMPATIBLE, meta.compatibilityStatus)
        tempFile.delete()
    }

    @Test
    fun `gguf inspector rejects invalid non-gguf binary file`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val badFile = File(context.cacheDir, "corrupt.gguf")
        badFile.writeBytes("NOT_A_GGUF_MODEL_FILE_1234567890".toByteArray())

        val meta = GgufInspector.inspect(context, badFile)
        assertEquals(CompatibilityStatus.UNSUPPORTED_FORMAT, meta.compatibilityStatus)
        badFile.delete()
    }

    @Test
    fun `tool call parser extracts fenced json tool call and final answer`() {
        val rawTool = """
            سأفحص ملفات مساحة العمل الآن.
            ```json
            {"thought": "سرد الملفات", "tool": "python_exec", "args": {"code": "print(42)"}}
            ```
        """.trimIndent()
        val parsedTool = ToolCallParser.parse(rawTool)
        assertTrue(parsedTool is AgentParsedAction.ToolCall)
        val call = parsedTool as AgentParsedAction.ToolCall
        assertEquals(ToolKind.PYTHON_EXEC, call.toolKind)

        val rawFinal = """{"thought": "تمت المهمة", "final_answer": "النتيجة 42"}"""
        val parsedFinal = ToolCallParser.parse(rawFinal)
        assertTrue(parsedFinal is AgentParsedAction.FinalAnswer)
        assertEquals("النتيجة 42", (parsedFinal as AgentParsedAction.FinalAnswer).answer)
    }

    @Test
    fun `workspace file tool blocks directory traversal and writes safely`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fileTool = WorkspaceFileTool(context)
        fileTool.clearWorkspace()

        var blocked = false
        try {
            fileTool.resolveSafePath("../../etc/passwd")
        } catch (_: SecurityException) {
            blocked = true
        }
        assertTrue("Expected traversal to throw SecurityException", blocked)

        fileTool.writeFile("sub/data.txt", "hello local agent")
        val content = fileTool.readFile("sub/data.txt")
        assertEquals("hello local agent", content)

        val shell = RestrictedShellTool(fileTool)
        val (okLs, outLs) = shell.execute("ls sub")
        assertTrue(okLs)
        assertTrue("data.txt" in outLs)

        val (okBad, _) = shell.execute("rm -rf / && whoami")
        assertFalse(okBad)
    }

    @Test
    fun `prompt template adapter formats chatml correctly`() {
        val formatted = PromptTemplateAdapter.formatConversation(
            format = PromptTemplateFormat.CHAT_ML,
            systemPrompt = "SYS",
            messages = listOf(PromptMessage("user", "HI"))
        )
        assertTrue("<|im_start|>system\nSYS<|im_end|>" in formatted)
        assertTrue(formatted.endsWith("<|im_start|>assistant\n"))
    }

    private fun buildMinimalGgufV3(
        arch: String,
        name: String,
        fileType: Int,
        contextLen: Int,
        chatTemplate: String
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeU32(v: Int) {
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        }
        fun writeU64(v: Long) {
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
        }
        fun writeStr(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            writeU64(bytes.size.toLong())
            out.write(bytes)
        }

        // Magic "GGUF" = 0x46554747
        writeU32(0x46554747)
        writeU32(3) // version
        writeU64(0L) // tensor count
        writeU64(5L) // kv count

        writeStr("general.architecture"); writeU32(8); writeStr(arch)
        writeStr("general.name"); writeU32(8); writeStr(name)
        writeStr("general.file_type"); writeU32(4); writeU32(fileType)
        writeStr("$arch.context_length"); writeU32(4); writeU32(contextLen)
        writeStr("tokenizer.chat_template"); writeU32(8); writeStr(chatTemplate)

        return out.toByteArray()
    }
}
