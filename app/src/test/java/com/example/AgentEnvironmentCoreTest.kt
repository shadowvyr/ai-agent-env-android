package com.example

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import android.net.Uri
import com.example.agent.AgentOrchestrator
import com.example.agent.AgentParsedAction
import com.example.agent.AgentProgressCalculator
import com.example.agent.PythonAgentAction
import com.example.agent.PythonCodeBlockParser
import com.example.agent.PythonCodeSafetyInspector
import com.example.agent.ToolCallParser
import com.example.core.database.AgentDatabase
import com.example.core.database.AgentRepository
import com.example.core.database.recommendedCpuThreads
import com.example.core.model.AgentPlanStep
import com.example.core.model.CompatibilityStatus
import com.example.core.model.MemoryCategory
import com.example.core.model.MessageRole
import com.example.core.model.PlanStepStatus
import com.example.core.model.PromptTemplateFormat
import com.example.core.model.ToolKind
import com.example.core.model.WorkspaceAttachment
import com.example.engine.GgufInspector
import com.example.engine.LlamaEngineManager
import com.example.engine.PromptMessage
import com.example.engine.PromptTemplateAdapter
import com.example.engine.ThinkTagStreamFilter
import com.example.security.PermissionGatekeeper
import com.example.service.ModelRuntimeService
import com.example.tools.AttachmentIntakeManager
import com.example.tools.PythonExecutionTool
import com.example.tools.RestrictedShellTool
import com.example.tools.ToolManager
import com.example.tools.WorkspaceFileTool
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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

    @Test
    fun `think tag stream filter hides split tags across chunks while keeping thought trace`() {
        val filter = ThinkTagStreamFilter()
        val visible = StringBuilder()
        val thought = StringBuilder()

        val chunks = listOf("<thi", "nk>تحليل ", "المسألة خطوة بخطوة</th", "ink>\n\nالإجابة ", "النهائية < 5.")
        for (c in chunks) {
            val out = filter.processChunk(c)
            visible.append(out.visibleDelta)
            thought.append(out.thoughtDelta)
        }
        val tail = filter.flush()
        visible.append(tail.visibleDelta)
        thought.append(tail.thoughtDelta)

        assertEquals("الإجابة النهائية < 5.", visible.toString())
        assertEquals("تحليل المسألة خطوة بخطوة", thought.toString())
        assertFalse("<think>" in visible.toString())
        assertFalse("</think>" in visible.toString())

        val (parsedVis, parsedThought) = ThinkTagStreamFilter.parseFinal("خطة داخلية</think>\nممتاز")
        assertEquals("ممتاز", parsedVis)
        assertEquals("خطة داخلية", parsedThought)
    }

    @Test
    fun `recommended cpu threads and q8 kv cache estimation match mobile optimization targets`() {
        // Safe thermal default: 4 threads even on 8-core phones, so a 4B
        // model does not heat the device into system-wide throttling.
        assertEquals(4, recommendedCpuThreads(8))
        assertEquals(4, recommendedCpuThreads(6))
        val ramQ8 = GgufInspector.estimateMemoryMb(
            fileSizeBytes = 2_740L * 1024L * 1024L,
            architecture = "qwen35",
            effectiveContextTokens = 4096,
            blockCount = 32,
            embeddingLength = 2560,
            headCount = 16,
            headCountKv = 4,
            keyLength = 256,
            fullAttentionInterval = 4,
            ssmInnerSize = 4096,
            kvQuantizedQ8 = true
        )
        val ramF16 = GgufInspector.estimateMemoryMb(
            fileSizeBytes = 2_740L * 1024L * 1024L,
            architecture = "qwen35",
            effectiveContextTokens = 4096,
            blockCount = 32,
            embeddingLength = 2560,
            headCount = 16,
            headCountKv = 4,
            keyLength = 256,
            fullAttentionInterval = 4,
            ssmInnerSize = 4096,
            kvQuantizedQ8 = false
        )
        assertTrue("Expected Q8 KV cache ($ramQ8 MB) < F16 KV cache ($ramF16 MB)", ramQ8 < ramF16)
    }

    @Test
    fun `workspace projects, folders, and project search operate strictly within sandbox`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fileTool = WorkspaceFileTool(context)
        fileTool.clearWorkspace()

        fileTool.createProject("alpha_proj")
        fileTool.createDirectory("src")
        fileTool.writeFile("src/calc.py", "def add(a, b):\n    return a + b\n")
        fileTool.writeFile("tests/test_calc.py", "import unittest\nfrom src.calc import add\n")

        val projects = fileTool.listProjects()
        assertEquals(1, projects.size)
        assertEquals("alpha_proj", projects.first().name)
        assertEquals(2, projects.first().fileCount)

        val hits = fileTool.searchInFiles("def add")
        assertEquals(1, hits.size)
        assertEquals("src/calc.py", hits.first().relativePath)
        assertEquals(1, hits.first().lineNumber)

        fileTool.deleteProject("alpha_proj")
        assertEquals("", fileTool.activeProjectName)
    }

    @Test
    fun `agent parser extracts plan steps and progress calculator computes true fraction`() {
        val planTurn = """
            {"thought": "تحليل المهمة", "plan": ["فحص الملفات", "كتابة الاختبار", "تشغيل unittest"], "tool": "project_search", "args": {"query": "def add"}}
        """.trimIndent()
        val parsed = ToolCallParser.parse(planTurn)
        assertTrue(parsed is AgentParsedAction.ToolCall)
        val call = parsed as AgentParsedAction.ToolCall
        assertEquals(ToolKind.PROJECT_SEARCH, call.toolKind)
        assertEquals(3, call.planSteps.size)

        val steps = listOf(
            AgentPlanStep(1, "Step 1", status = PlanStepStatus.COMPLETED),
            AgentPlanStep(2, "Step 2", status = PlanStepStatus.IN_PROGRESS),
            AgentPlanStep(3, "Step 3", status = PlanStepStatus.PENDING)
        )
        assertEquals(33, AgentProgressCalculator.computePercent(steps, verifiedCompleted = false))
        assertEquals(100, AgentProgressCalculator.computePercent(steps, verifiedCompleted = true))
    }

    @Test
    fun `repository preserves session mode and model on message append and retrieves keyword memory`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AgentDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = AgentRepository(db)
            repo.ensureDefaultPolicies()
            val sid = repo.createNewSession(
                title = "محادثة جديدة #1",
                modelId = "qwen35-4b",
                isAgentMode = false,
                activeProject = "demo_proj"
            )
            repo.appendMessage(sid, MessageRole.USER, "اشرح لي دالة الفرز السريع في بايثون")

            val reloaded = repo.getSession(sid)!!
            assertEquals("qwen35-4b", reloaded.modelId)
            assertFalse("appending message must preserve DIRECT_CHAT mode", reloaded.isAgentMode)
            assertEquals("demo_proj", reloaded.activeProject)
            assertTrue(reloaded.title.contains("اشرح لي"))

            repo.saveMemory("لغة بايثون", "استخدم بايثون 3.11 دائماً", MemoryCategory.PREFERENCE, "python")
            val hits = repo.searchRelevantMemories("دالة في بايثون")
            assertTrue(hits.any { it.title == "لغة بايثون" })
        } finally {
            db.close()
        }
    }

    @Test
    fun `foreground service manifest configuration and engine memory pressure check pass`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val svcInfo = context.packageManager.getServiceInfo(
            Intent(context, ModelRuntimeService::class.java).component!!,
            0
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, svcInfo.foregroundServiceType)

        val db = Room.inMemoryDatabaseBuilder(context, AgentDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val engine = LlamaEngineManager(context, AgentRepository(db))
            @Suppress("DEPRECATION")
            engine.handleSystemMemoryPressure(ComponentCallbacks2.TRIM_MEMORY_COMPLETE, isLowMemory = true)
            assertEquals(com.example.core.model.EnginePhase.IDLE, engine.runtimeState.value.phase)
        } finally {
            db.close()
        }
    }

    @Test
    fun `attachment intake copies document into sandbox and persists message attachments and produced files`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fileTool = WorkspaceFileTool(context)
        fileTool.clearWorkspace()
        fileTool.createProject("analysis_proj")

        val sourceFile = File(context.cacheDir, "sample_data.csv")
        sourceFile.writeText("item,qty\napple,12\norange,7\n")

        val intake = AttachmentIntakeManager(context, fileTool)
        val result = intake.ingestUri(Uri.fromFile(sourceFile), forceImage = false)
        assertTrue(result.isSuccess)
        val attachment = result.getOrThrow()
        assertFalse(attachment.isImage)
        assertTrue(attachment.workspaceRelativePath.startsWith("attachments/"))
        assertTrue(attachment.previewText.contains("apple,12"))
        assertTrue(intake.resolveAttachmentFile(attachment).exists())

        val db = Room.inMemoryDatabaseBuilder(context, AgentDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = AgentRepository(db)
            val sid = repo.ensureDefaultSession("qwen35-4b")
            val attJson = Json.encodeToString(listOf(attachment))
            val prodJson = Json.encodeToString(listOf("report.txt", "analyze.py"))
            repo.appendMessage(sid, MessageRole.USER, "حلل الملف المرفق", attachmentsJson = attJson)
            repo.appendMessage(sid, MessageRole.ASSISTANT, "تم إنشاء التقرير", producedFilesJson = prodJson)

            val saved = repo.observeMessages(sid).first()
            assertEquals(2, saved.size)
            val decodedAtt = Json.decodeFromString<List<WorkspaceAttachment>>(saved[0].attachmentsJson)
            val decodedProd = Json.decodeFromString<List<String>>(saved[1].producedFilesJson)
            assertEquals("sample_data.csv", decodedAtt.first().displayName)
            assertEquals(listOf("report.txt", "analyze.py"), decodedProd)

            val orchestrator = AgentOrchestrator(
                repository = repo,
                engineManager = LlamaEngineManager(context, repo),
                toolManager = ToolManager(
                    repository = repo,
                    gatekeeper = PermissionGatekeeper(repo),
                    fileTool = fileTool,
                    pythonTool = PythonExecutionTool(context) { fileTool.activeWorkingDir },
                    shellTool = RestrictedShellTool(fileTool)
                )
            )
            val unifiedPrompt = orchestrator.buildSystemPrompt(
                memories = emptyList(),
                conversationContext = "",
                activeProject = "analysis_proj"
            )
            assertTrue(unifiedPrompt.contains("General AI Agent"))
            assertTrue(unifiedPrompt.contains("Python 3.11"))
            assertTrue(unifiedPrompt.contains("write_file"))
            assertTrue(unifiedPrompt.contains("run_unit_tests"))
            assertTrue(unifiedPrompt.contains("المسار (أ)"))
            assertTrue(unifiedPrompt.contains("لا تستخدم صيغة JSON"))
        } finally {
            db.close()
            sourceFile.delete()
        }
    }

    @Test
    fun `python code block parser extracts runnable blocks and respects non-runnable directives`() {
        val rawExec = """
            سأقوم بإنشاء الملف والتحقق منه.
            ```python
            # plan: إنشاء الملف | قراءة الملف للتحقق
            write_file("hello.txt", "مرحباً")
            print(read_file("hello.txt"))
            ```
        """.trimIndent()
        val parsedExec = PythonCodeBlockParser.parse(rawExec)
        assertTrue(parsedExec is PythonAgentAction.ExecutePython)
        val exec = parsedExec as PythonAgentAction.ExecutePython
        assertEquals(listOf("إنشاء الملف", "قراءة الملف للتحقق"), exec.planSteps)
        assertTrue(exec.code.contains("write_file"))
        assertTrue(PythonCodeSafetyInspector.detectsFileWrite(exec.code))
        assertTrue(PythonCodeSafetyInspector.detectsVerificationCall(exec.code))

        val rawPlain = "المتوسط الحسابي يُحسب بقسمة مجموع القيم على عددها."
        val parsedPlain = PythonCodeBlockParser.parse(rawPlain)
        assertTrue(parsedPlain is PythonAgentAction.DirectAnswer)
        assertEquals(rawPlain, (parsedPlain as PythonAgentAction.DirectAnswer).text)

        val rawExample = """
            هذا مثال توضيحي فقط:
            ```python
            # example
            print("hello")
            ```
        """.trimIndent()
        assertTrue(PythonCodeBlockParser.parse(rawExample) is PythonAgentAction.DirectAnswer)

        val rawNoRun = """
            ```py
            # no-run
            x = 1 + 2
            ```
        """.trimIndent()
        assertTrue(PythonCodeBlockParser.parse(rawNoRun) is PythonAgentAction.DirectAnswer)
    }

    @Test
    fun `python code safety inspector blocks subprocess and traversal and flags deletions`() {
        val subprocessCheck = PythonCodeSafetyInspector.inspect("import subprocess\nsubprocess.run(['ls'])")
        assertTrue(subprocessCheck.blockedReason != null)

        val osSystemCheck = PythonCodeSafetyInspector.inspect("import os\nos.system('echo hi')")
        assertTrue(osSystemCheck.blockedReason != null)

        val traversalCheck = PythonCodeSafetyInspector.inspect("open('../secret.txt').read()")
        assertTrue(traversalCheck.blockedReason != null)

        val deleteFileCheck = PythonCodeSafetyInspector.inspect("import os\nos.remove('old.txt')")
        assertTrue(deleteFileCheck.blockedReason == null)
        assertTrue(deleteFileCheck.requiresDeleteApproval)

        val rmtreeCheck = PythonCodeSafetyInspector.inspect("import shutil\nshutil.rmtree('tmp_dir')")
        assertTrue(rmtreeCheck.requiresDeleteApproval)

        val safeCheck = PythonCodeSafetyInspector.inspect(
            "# os.remove('comment_only.txt')\nwrite_file('app.py', 'print(1)')\nrun_unit_tests()"
        )
        assertTrue(safeCheck.blockedReason == null)
        assertFalse(safeCheck.requiresDeleteApproval)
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
