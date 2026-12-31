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
    fun `gguf inspector parses valid gguf v3 header and awaits verification before compatibility`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File(context.cacheDir, "test_qwen2_q4_k_m.gguf")
        tempFile.writeBytes(
            buildMinimalGgufV3(
                arch = "qwen2",
                name = "Qwen2.5-1.5B-Instruct",
                fileType = 15, // Q4_K_M
                contextLen = 32768,
                chatTemplate = "<|im_start|>user\n{{content}}<|im_end|>"
            )
        )

        val meta = GgufInspector.inspect(context, tempFile)
        assertEquals(3, meta.formatVersion)
        assertEquals("qwen2", meta.architecture)
        assertEquals("Qwen2.5-1.5B-Instruct", meta.modelName)
        assertEquals("Q4_K_M", meta.quantizationLabel)
        assertEquals(4096, meta.contextLength)
        assertEquals(32768, meta.trainedContextLength)
        assertEquals(PromptTemplateFormat.CHAT_ML, meta.detectedTemplate)
        assertEquals(CompatibilityStatus.PENDING_VERIFICATION, meta.compatibilityStatus)
        tempFile.delete()
    }

    @Test
    fun `gguf inspector supports qwen35 with deltanet tensors and caps context to 4096`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File(context.cacheDir, "test_qwen35_4b_q4_k_m.gguf")
        val qwen35Tensors = listOf(
            "token_embd.weight",
            "output_norm.weight",
            "blk.0.ssm_conv1d.weight",
            "blk.0.ssm_dt.bias",
            "blk.0.ssm_a",
            "blk.0.ssm_norm.weight",
            "blk.0.ssm_out.weight",
            "blk.0.ssm_ba.weight",
            "blk.0.ffn_down.weight",
            "blk.3.attn_output.weight",
            "blk.3.attn_q_norm.weight",
            "blk.3.attn_k_norm.weight",
            "blk.3.ffn_down.weight"
        )
        tempFile.writeBytes(
            buildMinimalGgufV3(
                arch = "qwen35",
                name = "Qwen3.5-4B",
                fileType = 15,
                contextLen = 262144,
                chatTemplate = "<|im_start|>user\n{{content}}<|im_end|>",
                tensorNames = qwen35Tensors
            )
        )

        val meta = GgufInspector.inspect(context, tempFile)
        assertEquals("qwen35", meta.architecture)
        assertEquals("Qwen3.5-4B", meta.modelName)
        assertEquals(4096, meta.contextLength)
        assertEquals(262144, meta.trainedContextLength)
        assertEquals(PromptTemplateFormat.CHAT_ML, meta.detectedTemplate)
        assertEquals(CompatibilityStatus.PENDING_VERIFICATION, meta.compatibilityStatus)
        tempFile.delete()
    }

    @Test
    fun `gguf inspector rejects qwen35 missing deltanet layer tensors`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File(context.cacheDir, "test_qwen35_incomplete.gguf")
        val incompleteTensors = listOf(
            "token_embd.weight",
            "output_norm.weight",
            "blk.0.attn_output.weight",
            "blk.0.ffn_down.weight"
        )
        tempFile.writeBytes(
            buildMinimalGgufV3(
                arch = "qwen35",
                name = "Qwen3.5-Broken",
                fileType = 15,
                contextLen = 131072,
                chatTemplate = "<|im_start|>user\n{{content}}<|im_end|>",
                tensorNames = incompleteTensors
            )
        )

        val meta = GgufInspector.inspect(context, tempFile)
        assertEquals(CompatibilityStatus.UNSUPPORTED_FORMAT, meta.compatibilityStatus)
        assertTrue(meta.compatibilityMessage.contains("deltanet"))
        tempFile.delete()
    }

    @Test
    fun `qwen35 memory estimation uses actual context length and hybrid layer count`() {
        val fileBytes = 2_740L * 1024L * 1024L
        val ramAt4k = GgufInspector.estimateMemoryMb(
            fileSizeBytes = fileBytes,
            architecture = "qwen35",
            effectiveContextTokens = 4096,
            blockCount = 32,
            embeddingLength = 2560,
            headCount = 16,
            headCountKv = 4,
            keyLength = 256,
            fullAttentionInterval = 4,
            ssmInnerSize = 4096
        )
        val ramAt8k = GgufInspector.estimateMemoryMb(
            fileSizeBytes = fileBytes,
            architecture = "qwen35",
            effectiveContextTokens = 8192,
            blockCount = 32,
            embeddingLength = 2560,
            headCount = 16,
            headCountKv = 4,
            keyLength = 256,
            fullAttentionInterval = 4,
            ssmInnerSize = 4096
        )
        assertTrue("Expected realistic ~3GB RAM at 4K context, was $ramAt4k", ramAt4k in 2900L..3600L)
        assertTrue("Expected 8K context RAM > 4K context RAM", ramAt8k > ramAt4k && ramAt8k < 4000L)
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
        chatTemplate: String,
        tensorNames: List<String> = emptyList()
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
        writeU64(tensorNames.size.toLong())
        writeU64(5L) // kv count

        writeStr("general.architecture"); writeU32(8); writeStr(arch)
        writeStr("general.name"); writeU32(8); writeStr(name)
        writeStr("general.file_type"); writeU32(4); writeU32(fileType)
        writeStr("$arch.context_length"); writeU32(4); writeU32(contextLen)
        writeStr("tokenizer.chat_template"); writeU32(8); writeStr(chatTemplate)

        tensorNames.forEachIndexed { idx, tName ->
            writeStr(tName)
            writeU32(1) // n_dims
            writeU64(16L) // dim[0]
            writeU32(12) // GGML_TYPE_Q4_K
            writeU64(idx.toLong() * 64L)
        }

        return out.toByteArray()
    }
}
