package com.example.agent

import com.example.core.database.AgentMemoryEntity
import com.example.core.database.AgentRepository
import com.example.core.model.AgentLiveTelemetry
import com.example.core.model.AgentPlanStep
import com.example.core.model.AgentRunStatus
import com.example.core.model.AgentStage
import com.example.core.model.AgentStep
import com.example.core.model.MessageRole
import com.example.core.model.PermissionDecision
import com.example.core.model.PlanStepStatus
import com.example.core.model.ToolKind
import com.example.core.model.WorkspaceAttachment
import com.example.engine.EngineStreamEvent
import com.example.engine.LlamaEngineManager
import com.example.engine.PromptMessage
import com.example.engine.ThinkTagStreamFilter
import com.example.tools.ToolManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File

// Preserved for backward compatibility with existing tests and legacy structured payloads.
sealed interface AgentParsedAction {
    data class PlanOnly(val thought: String, val planSteps: List<String>) : AgentParsedAction
    data class ToolCall(
        val thought: String,
        val toolKind: ToolKind,
        val args: JsonObject,
        val planSteps: List<String> = emptyList(),
        val planStepIndex: Int? = null
    ) : AgentParsedAction

    data class FinalAnswer(val thought: String, val answer: String) : AgentParsedAction
    data class RawTextFallback(val text: String) : AgentParsedAction
}

object AgentProgressCalculator {
    fun computeFraction(planSteps: List<AgentPlanStep>, verifiedCompleted: Boolean): Float {
        if (verifiedCompleted) return 1f
        if (planSteps.isEmpty()) return 0f
        val completed = planSteps.count { it.status == PlanStepStatus.COMPLETED }
        return (completed.toFloat() / planSteps.size.toFloat()).coerceIn(0f, 0.99f)
    }

    fun computePercent(planSteps: List<AgentPlanStep>, verifiedCompleted: Boolean): Int {
        return (computeFraction(planSteps, verifiedCompleted) * 100f).toInt().coerceIn(0, 100)
    }
}

// Preserved intact for backward compatibility; primary execution loop now uses PythonCodeBlockParser.
object ToolCallParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(rawOutput: String): AgentParsedAction {
        val candidateJson = extractFirstJsonObject(rawOutput)
        if (candidateJson != null) {
            runCatching {
                val obj = json.parseToJsonElement(candidateJson).jsonObject
                val thought = obj["thought"]?.jsonPrimitive?.content.orEmpty()
                val planList = extractPlanList(obj["plan"])
                val planStepIndex = obj["step_index"]?.jsonPrimitive?.intOrNull
                    ?: obj["plan_step"]?.jsonPrimitive?.intOrNull

                val finalAnswer = obj["final_answer"]?.jsonPrimitive?.content
                if (!finalAnswer.isNullOrBlank()) {
                    return AgentParsedAction.FinalAnswer(thought, finalAnswer)
                }

                val toolId = obj["tool"]?.jsonPrimitive?.content?.trim()?.lowercase()
                val kind = ToolKind.entries.firstOrNull { it.toolId == toolId }
                if (kind != null) {
                    val args = obj["args"]?.jsonObject ?: JsonObject(emptyMap())
                    return AgentParsedAction.ToolCall(
                        thought = thought,
                        toolKind = kind,
                        args = args,
                        planSteps = planList,
                        planStepIndex = planStepIndex
                    )
                }

                if (planList.isNotEmpty()) {
                    return AgentParsedAction.PlanOnly(thought, planList)
                }
            }
        }
        return AgentParsedAction.RawTextFallback(rawOutput.trim())
    }

    private fun extractPlanList(element: kotlinx.serialization.json.JsonElement?): List<String> {
        val arr: JsonArray = runCatching { element?.jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { item ->
            runCatching {
                if (item is JsonObject) {
                    item["title"]?.jsonPrimitive?.content
                        ?: item["task"]?.jsonPrimitive?.content
                        ?: item["step"]?.jsonPrimitive?.content
                } else {
                    item.jsonPrimitive.content
                }
            }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
        }.take(10)
    }

    private fun extractFirstJsonObject(text: String): String? {
        val fenceMatch = Regex("```(?:json)?\\s*(\\{[\\s\\S]*?\\})\\s*```").find(text)
        if (fenceMatch != null) return fenceMatch.groupValues[1]

        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until text.length) {
            val ch = text[i]
            if (escape) {
                escape = false
                continue
            }
            if (ch == '\\' && inString) {
                escape = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }
}

sealed interface AgentExecutionEvent {
    data class RunStarted(val runId: String, val goal: String) : AgentExecutionEvent
    data class TelemetryUpdated(val telemetry: AgentLiveTelemetry) : AgentExecutionEvent
    data class ThinkingState(val isThinking: Boolean) : AgentExecutionEvent
    data class TokenDelta(val text: String) : AgentExecutionEvent
    data class StepUpdated(val step: AgentStep) : AgentExecutionEvent
    data class Completed(
        val finalAnswer: String,
        val steps: List<AgentStep>,
        val telemetry: AgentLiveTelemetry?,
        val producedFiles: List<String> = emptyList()
    ) : AgentExecutionEvent

    data class Failed(
        val reason: String,
        val steps: List<AgentStep>,
        val telemetry: AgentLiveTelemetry?
    ) : AgentExecutionEvent
}

class AgentOrchestrator(
    private val repository: AgentRepository,
    private val engineManager: LlamaEngineManager,
    private val toolManager: ToolManager
) {
    private val jsonSerializer = Json { ignoreUnknownKeys = true }

    fun buildSystemPrompt(
        memories: List<AgentMemoryEntity>,
        conversationContext: String = "",
        activeProject: String = ""
    ): String {
        val memorySection = if (memories.isEmpty()) {
            "لا توجد ذكريات محفوظة ذات صلة حالياً."
        } else {
            memories.joinToString("\n") { "- [${it.category.arabicLabel}] ${it.title}: ${it.content}" }
        }
        val projectSection = if (activeProject.isBlank()) "/agent_workspace (الجذر العام)" else "/agent_workspace/$activeProject"
        val contextSection = if (conversationContext.isBlank()) "" else "\nملخص سياق المحادثة السابقة:\n$conversationContext\n"

        return """
            أنت وكيل ذكاء اصطناعي عام (General AI Agent) محلي يعمل بالكامل على هاتف المستخدم دون إنترنت.
            المشروع النشط حالياً: $projectSection
            $contextSection
            تُنفّذ جميع المهام العملية بكتابة كود Python 3.11 وتشغيله تلقائياً داخل مساحة العمل المعزولة، بدلاً من استدعاء الأدوات بصيغة JSON.

            اتبع أحد مسارين حسب طبيعة الطلب:

            المسار (أ) — الأسئلة العامة والشرح والمحادثة البسيطة:
            - إذا كان الطلب سؤالاً معرفياً أو شرحاً لا يحتاج تنفيذاً على الملفات أو حساباً فعلياً أو اختبارات:
              أجب مباشرة باللغة العربية بوضوح واختصار دون اختراع خطوات تنفيذ.
            - إذا أردت عرض مثال كود للشرح فقط دون تشغيله، ضع `# example` أو `# no-run` في أول سطر داخل الكتلة.

            المسار (ب) — المهام العملية والبرمجة والمشاريع وتحليل البيانات والملفات:
            - اكتب كتلة كود Python واحدة للتنفيذ الفعلي في كل خطوة:
              ```python
              # plan: استعراض الملفات | كتابة الكود | تشغيل الاختبارات
              print(list_files())
              ```
            - سيُشغّل النظام الكود تلقائياً داخل مساحة العمل المعزولة ويرسل لك المخرجات (`stdout` / `stderr`).
            - لا تستخدم صيغة JSON لاستدعاء الأدوات.

            الدوال المساعدة الجاهزة داخل بيئة Python (محمية داخل WORKSPACE_DIR):
            - WORKSPACE_DIR : مسار مجلد المشروع النشط
            - safe_path(rel_path) : إرجاع مسار آمن داخل مساحة العمل
            - list_files(path="") : قائمة الملفات والمجلدات
            - read_file(path, max_chars=32000) : قراءة ملف نصي UTF-8
            - write_file(path, content, append=False) : إنشاء/تعديل ملف (وينشئ المجلدات تلقائياً)
            - search_files(query, path="") : البحث عن نص عبر ملفات المشروع
            - run_unit_tests(pattern="test*.py", path="") : تشغيل اختبارات unittest الفعلية وإرجاع قاموس النتائج

            قواعد مهمة:
            - لا تستخدم `subprocess` أو `os.system` أو `pip` أو مسارات خارج `WORKSPACE_DIR`.
            - استخدم مكتبات Python القياسية (os, pathlib, json, csv, math, statistics, re, unittest, ...).
            - إذا ظهر خطأ في `stderr`، اكتب كود Python مُصحّحاً لمعالجة الخطأ وأعد التشغيل.
            - بعد تعديل أو إنشاء أي ملف، تحقّق منه عبر `read_file(...)` أو `run_unit_tests(...)` أو تشغيله فعلياً.
            - عند اكتمال المهمة والتحقق من نتائج Python، قدّم ملخصاً نهائياً واضحاً باللغة العربية **بدون** كتل ` ```python ` قابلة للتنفيذ (أو أضف `# example` في أول سطر إذا أردت عرض الكود للمستخدم).
            - الذاكرة ذات الصلة:
            $memorySection
        """.trimIndent()
    }

    fun runAutonomousTask(
        sessionId: String,
        goal: String,
        maxSteps: Int,
        temperature: Float,
        autoInjectMemory: Boolean,
        attachments: List<WorkspaceAttachment> = emptyList()
    ): Flow<AgentExecutionEvent> = flow {
        val activeModel = engineManager.activeModelEntity()
        if (activeModel == null) {
            emit(AgentExecutionEvent.Failed("لا يوجد نموذج GGUF محمّل في المحرك لتشغيل الوكيل.", emptyList(), null))
            return@flow
        }

        val session = repository.getSession(sessionId)
        val activeProject = session?.activeProject?.takeIf { it.isNotBlank() }
            ?: toolManager.fileTool.activeProjectName
        if (activeProject != toolManager.fileTool.activeProjectName) {
            toolManager.fileTool.selectProject(activeProject)
        }

        val memories = if (autoInjectMemory) repository.searchRelevantMemories(goal) else emptyList()
        val recentHistory = repository.getRecentMessages(sessionId, limit = 8)
            .filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT }
            .dropLast(1)

        val systemPrompt = buildSystemPrompt(
            memories = memories,
            conversationContext = session?.contextSummary.orEmpty(),
            activeProject = activeProject
        )

        val enrichedGoal = buildGoalWithAttachments(goal, attachments)
        val workingMessages = mutableListOf<PromptMessage>().apply {
            recentHistory.forEach { msg ->
                add(
                    PromptMessage(
                        role = if (msg.role == MessageRole.USER) "user" else "assistant",
                        content = msg.content.take(900)
                    )
                )
            }
            add(PromptMessage("user", enrichedGoal))
        }

        var taskRunId: String? = null
        val steps = mutableListOf<AgentStep>()
        val planSteps = mutableListOf<AgentPlanStep>()
        var currentPlanCursor = 0
        var pythonRunsExecuted = 0
        var retryCount = 0
        var lastErrorText = ""
        var hasUnresolvedPythonError = false
        var pendingVerificationAfterWrite = false
        var verificationPromptIssued = false
        var lastExecutedCodeHash: Int? = null
        var activeToolName: String? = null
        var activeToolArgs: String? = null
        var lastToolOutput: String? = null

        suspend fun ensureTaskRunStarted(): String {
            val existing = taskRunId
            if (existing != null) return existing
            val created = repository.startTaskRun(sessionId, goal, activeModel.displayName)
            taskRunId = created
            emit(AgentExecutionEvent.RunStarted(created, goal))
            return created
        }

        suspend fun emitAndPersistTelemetryIfActive(
            stage: AgentStage,
            runStatus: AgentRunStatus,
            stepsSummary: String,
            finalOutput: String = "",
            verifiedCompleted: Boolean = false,
            isTerminal: Boolean = false
        ): AgentLiveTelemetry? {
            if (planSteps.isEmpty() && pythonRunsExecuted == 0 && taskRunId == null) {
                return null
            }
            val runId = ensureTaskRunStarted()
            val fraction = AgentProgressCalculator.computeFraction(planSteps, verifiedCompleted)
            val pct = (fraction * 100f).toInt().coerceIn(0, 100)
            val telemetry = AgentLiveTelemetry(
                runId = runId,
                taskGoal = goal,
                currentStage = stage,
                planSteps = planSteps.toList(),
                activeToolName = activeToolName,
                activeToolArgs = activeToolArgs,
                lastToolResult = lastToolOutput,
                lastError = lastErrorText.ifBlank { null },
                retryCount = retryCount,
                completedStepsCount = planSteps.count { it.status == PlanStepStatus.COMPLETED },
                totalStepsCount = planSteps.size,
                progressFraction = fraction,
                verifiedCompleted = verifiedCompleted
            )
            emit(AgentExecutionEvent.TelemetryUpdated(telemetry))
            repository.updateTaskRun(
                runId = runId,
                status = runStatus,
                stepsSummary = stepsSummary,
                finalOutput = finalOutput,
                planStepsJson = runCatching { jsonSerializer.encodeToString(planSteps) }.getOrDefault("[]"),
                progressPercent = pct,
                retryCount = retryCount,
                lastError = lastErrorText,
                completed = isTerminal
            )
            return telemetry
        }

        val initialFileSnapshot = snapshotProjectFileTimes()
        val effectiveMaxTurns = maxSteps.coerceIn(2, 12) + 2

        for (turnIdx in 1..effectiveMaxTurns) {
            if (planSteps.isNotEmpty() || pythonRunsExecuted > 0) {
                emitAndPersistTelemetryIfActive(
                    stage = AgentStage.PLANNING,
                    runStatus = AgentRunStatus.PLANNING,
                    stepsSummary = "تحضير خطوة Python التالية (${turnIdx}/$effectiveMaxTurns)"
                )
            }

            val rawModelBuffer = StringBuilder()
            val visibleBuffer = StringBuilder()
            val thoughtBuffer = StringBuilder()
            val thinkFilter = ThinkTagStreamFilter()
            var streamError: String? = null
            var lastTps = 0f
            var detectedPythonFence = false
            // Coalesce visible deltas: emit at most one TokenDelta per ~50ms
            // (or when a chunk is large) so the UI doesn't recompose per token.
            val pendingVisible = StringBuilder()
            var lastEmitMs = 0L

            engineManager.streamCompletion(
                systemPrompt = systemPrompt,
                messages = workingMessages,
                temperature = temperature,
                maxTokens = 1024
            ).collect { ev ->
                when (ev) {
                    is EngineStreamEvent.Token -> {
                        rawModelBuffer.append(ev.text)
                        val parsedChunk = thinkFilter.processChunk(ev.text)
                        emit(AgentExecutionEvent.ThinkingState(parsedChunk.isThinking))
                        if (parsedChunk.thoughtDelta.isNotEmpty()) {
                            thoughtBuffer.append(parsedChunk.thoughtDelta)
                        }
                        if (parsedChunk.visibleDelta.isNotEmpty()) {
                            visibleBuffer.append(parsedChunk.visibleDelta)
                            if (!detectedPythonFence) {
                                val currentVis = visibleBuffer.toString()
                                if (currentVis.contains("```python", ignoreCase = true) ||
                                    currentVis.contains("```py\n", ignoreCase = true) ||
                                    currentVis.contains("```py\r", ignoreCase = true)
                                ) {
                                    detectedPythonFence = true
                                    pendingVisible.clear()
                                } else {
                                    pendingVisible.append(parsedChunk.visibleDelta)
                                    val nowMs = System.currentTimeMillis()
                                    if (nowMs - lastEmitMs >= 50L || pendingVisible.length >= 48) {
                                        val toEmit = pendingVisible.toString()
                                        pendingVisible.clear()
                                        lastEmitMs = nowMs
                                        emit(AgentExecutionEvent.TokenDelta(toEmit))
                                    }
                                }
                            }
                        }
                    }
                    is EngineStreamEvent.Finished -> {
                        lastTps = ev.tokensPerSecond
                        emit(AgentExecutionEvent.ThinkingState(false))
                        val tail = thinkFilter.flush()
                        if (tail.thoughtDelta.isNotEmpty()) thoughtBuffer.append(tail.thoughtDelta)
                        if (tail.visibleDelta.isNotEmpty()) {
                            visibleBuffer.append(tail.visibleDelta)
                            if (!detectedPythonFence && !visibleBuffer.toString().contains("```py", ignoreCase = true)) {
                                pendingVisible.append(tail.visibleDelta)
                            }
                        }
                        if (pendingVisible.isNotEmpty() && !detectedPythonFence) {
                            emit(AgentExecutionEvent.TokenDelta(pendingVisible.toString()))
                            pendingVisible.clear()
                        }
                    }
                    is EngineStreamEvent.Failed -> {
                        emit(AgentExecutionEvent.ThinkingState(false))
                        streamError = ev.reason
                    }
                }
            }

            if (streamError != null) {
                lastErrorText = streamError.orEmpty()
                val telemetry = emitAndPersistTelemetryIfActive(
                    stage = AgentStage.RECOVERING,
                    runStatus = AgentRunStatus.FAILED,
                    stepsSummary = "توقف التنفيذ بسبب خطأ المحرك",
                    finalOutput = lastErrorText,
                    isTerminal = true
                )
                emit(AgentExecutionEvent.Failed(lastErrorText, steps, telemetry))
                return@flow
            }

            val rawModelReply = rawModelBuffer.toString().trim()
            val cleanVisibleReply = visibleBuffer.toString().trim()
            val internalThinkText = thoughtBuffer.toString().trim()
            val targetReply = cleanVisibleReply.ifBlank {
                ThinkTagStreamFilter.parseFinal(rawModelReply).first
            }

            when (val parsed = PythonCodeBlockParser.parse(targetReply)) {
                is PythonAgentAction.DirectAnswer -> {
                    if (hasUnresolvedPythonError && turnIdx < effectiveMaxTurns) {
                        retryCount++
                        emitAndPersistTelemetryIfActive(
                            stage = AgentStage.RECOVERING,
                            runStatus = AgentRunStatus.PLANNING,
                            stepsSummary = "محاولة إصلاح خطأ Python السابق"
                        )
                        workingMessages.add(PromptMessage("assistant", targetReply))
                        workingMessages.add(
                            PromptMessage(
                                "user",
                                "مرفوض مؤقتاً: فشل تشغيل كود Python الأخير ($lastErrorText). اكتب كتلة ```python مصحّحة لحل الخطأ والتحقق من النجاح قبل تقديم الملخص النهائي."
                            )
                        )
                        continue
                    }

                    if (pendingVerificationAfterWrite && !verificationPromptIssued && turnIdx < effectiveMaxTurns) {
                        verificationPromptIssued = true
                        emitAndPersistTelemetryIfActive(
                            stage = AgentStage.VERIFYING,
                            runStatus = AgentRunStatus.PLANNING,
                            stepsSummary = "التحقق من الملفات الناتجة عبر Python"
                        )
                        workingMessages.add(PromptMessage("assistant", targetReply))
                        workingMessages.add(
                            PromptMessage(
                                "user",
                                "تحقق إلزامي: لقد أنشأت أو عدّلت ملفات. اكتب كتلة ```python سريعة للتحقق عبر read_file(...) أو run_unit_tests(...) أو تشغيل الملف قبل الملخص النهائي."
                            )
                        )
                        continue
                    }

                    val hasRealActivity = planSteps.isNotEmpty() || pythonRunsExecuted > 0
                    val produced = if (hasRealActivity) {
                        collectProducedFiles(initialFileSnapshot)
                    } else emptyList()

                    if (hasRealActivity) {
                        for (i in planSteps.indices) {
                            if (planSteps[i].status != PlanStepStatus.FAILED) {
                                planSteps[i] = planSteps[i].copy(status = PlanStepStatus.COMPLETED)
                            }
                        }
                        val finalStep = AgentStep(
                            stepIndex = steps.size + 1,
                            phaseLabel = AgentStage.FINALIZING.arabicLabel,
                            thought = internalThinkText.ifBlank { "تم التحقق وإعداد الرد النهائي." },
                            stage = AgentStage.FINALIZING
                        )
                        steps.add(finalStep)
                        emit(AgentExecutionEvent.StepUpdated(finalStep))
                    }

                    val answerText = parsed.text.ifBlank { "تمت المعالجة." }
                    repository.appendMessage(
                        sessionId = sessionId,
                        role = MessageRole.ASSISTANT,
                        content = answerText,
                        thoughtTrace = internalThinkText.takeIf { it.isNotBlank() },
                        tokensPerSecond = lastTps,
                        producedFilesJson = runCatching { jsonSerializer.encodeToString(produced) }.getOrDefault("[]")
                    )
                    updateRollingConversationContext(sessionId, goal, answerText)

                    val finalTelemetry = if (hasRealActivity) {
                        emitAndPersistTelemetryIfActive(
                            stage = AgentStage.FINALIZING,
                            runStatus = AgentRunStatus.COMPLETED,
                            stepsSummary = "اكتملت المهمة خلال $pythonRunsExecuted تنفيذ Python",
                            finalOutput = answerText,
                            verifiedCompleted = !hasUnresolvedPythonError,
                            isTerminal = true
                        )
                    } else null

                    emit(AgentExecutionEvent.Completed(answerText, steps, finalTelemetry, produced))
                    return@flow
                }

                is PythonAgentAction.ExecutePython -> {
                    val codeHash = parsed.code.trim().hashCode()
                    if (lastExecutedCodeHash == codeHash && !hasUnresolvedPythonError) {
                        // Model repeated the exact same already-succeeded code block; finalize cleanly instead of looping.
                        val produced = collectProducedFiles(initialFileSnapshot)
                        val summary = parsed.explanation.ifBlank {
                            "اكتمل تنفيذ المهمة. آخر مخرج من Python:\n${lastToolOutput.orEmpty()}"
                        }
                        repository.appendMessage(
                            sessionId = sessionId,
                            role = MessageRole.ASSISTANT,
                            content = summary,
                            thoughtTrace = internalThinkText.takeIf { it.isNotBlank() },
                            tokensPerSecond = lastTps,
                            producedFilesJson = runCatching { jsonSerializer.encodeToString(produced) }.getOrDefault("[]")
                        )
                        updateRollingConversationContext(sessionId, goal, summary)
                        val finalTelemetry = emitAndPersistTelemetryIfActive(
                            stage = AgentStage.FINALIZING,
                            runStatus = AgentRunStatus.COMPLETED,
                            stepsSummary = "اكتملت المهمة خلال $pythonRunsExecuted تنفيذ Python",
                            finalOutput = summary,
                            verifiedCompleted = true,
                            isTerminal = true
                        )
                        emit(AgentExecutionEvent.Completed(summary, steps, finalTelemetry, produced))
                        return@flow
                    }
                    lastExecutedCodeHash = codeHash

                    val runId = ensureTaskRunStarted()
                    pythonRunsExecuted++

                    if (planSteps.isEmpty() && parsed.planSteps.isNotEmpty()) {
                        parsed.planSteps.forEachIndexed { idx, title ->
                            planSteps.add(AgentPlanStep(index = idx + 1, title = title))
                        }
                    } else if (planSteps.isEmpty()) {
                        planSteps.add(
                            AgentPlanStep(
                                index = 1,
                                title = parsed.explanation.lineSequence().firstOrNull()?.take(60)
                                    ?.ifBlank { "كتابة وتشغيل كود Python" } ?: "كتابة وتشغيل كود Python",
                                expectedTool = ToolKind.PYTHON_EXEC.toolId,
                                status = PlanStepStatus.IN_PROGRESS
                            )
                        )
                        planSteps.add(
                            AgentPlanStep(
                                index = 2,
                                title = "التحقق وإعداد النتيجة النهائية",
                                status = PlanStepStatus.PENDING
                            )
                        )
                    }

                    val targetIdx = currentPlanCursor.coerceAtMost(planSteps.lastIndex)
                    planSteps[targetIdx] = planSteps[targetIdx].copy(
                        status = PlanStepStatus.IN_PROGRESS,
                        expectedTool = ToolKind.PYTHON_EXEC.toolId
                    )
                    activeToolName = "تشغيل Python 3.11"
                    activeToolArgs = parsed.code

                    emitAndPersistTelemetryIfActive(
                        stage = AgentStage.EXECUTING_TOOL,
                        runStatus = AgentRunStatus.EXECUTING_TOOL,
                        stepsSummary = "تشغيل كود Python (${pythonRunsExecuted})"
                    )

                    val safety = PythonCodeSafetyInspector.inspect(parsed.code)
                    val observationText: String
                    val executionSuccess: Boolean

                    if (safety.blockedReason != null) {
                        executionSuccess = false
                        observationText = "خطأ أمان: ${safety.blockedReason}"
                    } else {
                        var deleteAllowed = true
                        if (safety.requiresDeleteApproval) {
                            val decision = toolManager.requestPythonDeleteApproval(
                                summary = safety.deletionReason ?: "يحتوي كود Python على أمر حذف ملفات.",
                                code = parsed.code,
                                taskRunId = runId
                            )
                            deleteAllowed = decision != PermissionDecision.DENY
                        }

                        if (!deleteAllowed) {
                            executionSuccess = false
                            observationText = "تم رفض تنفيذ كود Python لأنه يحاول حذف ملفات دون موافقة المستخدم."
                        } else {
                            val toolRes = toolManager.executeTool(
                                toolKind = ToolKind.PYTHON_EXEC,
                                args = buildJsonObject { put("code", parsed.code) },
                                taskRunId = runId
                            )
                            executionSuccess = toolRes.success
                            observationText = if (toolRes.success) {
                                toolRes.output
                            } else {
                                "خطأ: ${toolRes.errorMessage ?: "فشل غير معروف"}"
                            }
                        }
                    }

                    lastToolOutput = observationText
                    val wroteFiles = PythonCodeSafetyInspector.detectsFileWrite(parsed.code)
                    val didVerify = PythonCodeSafetyInspector.detectsVerificationCall(parsed.code)

                    if (executionSuccess) {
                        hasUnresolvedPythonError = false
                        lastErrorText = ""
                        if (wroteFiles && !didVerify) {
                            pendingVerificationAfterWrite = true
                            verificationPromptIssued = false
                        } else if (didVerify && pendingVerificationAfterWrite) {
                            pendingVerificationAfterWrite = false
                        }

                        planSteps[targetIdx] = planSteps[targetIdx].copy(
                            status = PlanStepStatus.COMPLETED,
                            note = observationText.lineSequence().firstOrNull().orEmpty().take(80)
                        )
                        if (currentPlanCursor + 1 < planSteps.size) {
                            currentPlanCursor++
                        }

                        val observeStage = if (didVerify && !pendingVerificationAfterWrite) {
                            AgentStage.VERIFYING
                        } else {
                            AgentStage.OBSERVING
                        }
                        val step = AgentStep(
                            stepIndex = steps.size + 1,
                            phaseLabel = "${observeStage.arabicLabel}: Python 3.11",
                            thought = parsed.explanation.ifBlank { "تنفيذ سكربت Python" },
                            stage = observeStage,
                            toolId = ToolKind.PYTHON_EXEC.toolId,
                            toolArgs = parsed.code,
                            observation = observationText,
                            isError = false,
                            retryAttempt = retryCount
                        )
                        steps.add(step)
                        emit(AgentExecutionEvent.StepUpdated(step))
                        emitAndPersistTelemetryIfActive(
                            stage = observeStage,
                            runStatus = AgentRunStatus.EXECUTING_TOOL,
                            stepsSummary = "اكتمل تنفيذ Python #$pythonRunsExecuted"
                        )
                    } else {
                        hasUnresolvedPythonError = true
                        retryCount++
                        lastErrorText = observationText.take(300)
                        planSteps[targetIdx] = planSteps[targetIdx].copy(
                            status = PlanStepStatus.FAILED,
                            note = lastErrorText.lineSequence().firstOrNull().orEmpty().take(80)
                        )
                        val errStep = AgentStep(
                            stepIndex = steps.size + 1,
                            phaseLabel = "${AgentStage.RECOVERING.arabicLabel}: Python 3.11",
                            thought = parsed.explanation.ifBlank { "فشل تشغيل كود Python" },
                            stage = AgentStage.RECOVERING,
                            toolId = ToolKind.PYTHON_EXEC.toolId,
                            toolArgs = parsed.code,
                            observation = observationText,
                            isError = true,
                            retryAttempt = retryCount
                        )
                        steps.add(errStep)
                        emit(AgentExecutionEvent.StepUpdated(errStep))
                        emitAndPersistTelemetryIfActive(
                            stage = AgentStage.RECOVERING,
                            runStatus = AgentRunStatus.PLANNING,
                            stepsSummary = "فشل Python — محاولة الإصلاح #$retryCount"
                        )
                    }

                    activeToolName = null
                    activeToolArgs = null

                    repository.appendMessage(
                        sessionId = sessionId,
                        role = MessageRole.TOOL,
                        content = observationText,
                        thoughtTrace = parsed.explanation.ifBlank { "تشغيل كود Python" },
                        toolName = "Python 3.11"
                    )

                    workingMessages.add(PromptMessage("assistant", targetReply))
                    val nextInstruction = if (!executionSuccess) {
                        "فشل تشغيل كود Python بالنتيجة التالية:\n$observationText\n\nحلّل سبب الخطأ واكتب كتلة ```python مصحّحة لحل المشكلة. ممنوع إعلان النجاح قبل حل الخطأ."
                    } else if (pendingVerificationAfterWrite) {
                        "نتيجة تشغيل Python:\n$observationText\n\nأكمل الخطوة التالية أو تحقّق من الملفات الناتجة عبر `read_file(...)` أو `run_unit_tests(...)` قبل إصدار الملخص النهائي."
                    } else {
                        "نتيجة تشغيل Python:\n$observationText\n\nإذا اكتملت المهمة فاكتب الملخص النهائي بالعربية **بدون** كتل ```python قابلة للتنفيذ، أو اكتب خطوة Python التالية إذا لزم الأمر."
                    }
                    workingMessages.add(PromptMessage("user", nextInstruction))
                }
            }
        }

        val limitMsg = buildString {
            append("توقف الوكيل بعد بلوغ الحد الأقصى للخطوات ($maxSteps).")
            if (lastErrorText.isNotBlank()) {
                append("\nآخر خطأ مسجّل: ").append(lastErrorText)
            }
        }
        val produced = collectProducedFiles(initialFileSnapshot)
        repository.appendMessage(
            sessionId = sessionId,
            role = MessageRole.SYSTEM_NOTICE,
            content = limitMsg,
            producedFilesJson = runCatching { jsonSerializer.encodeToString(produced) }.getOrDefault("[]")
        )
        val terminalTelemetry = emitAndPersistTelemetryIfActive(
            stage = if (hasUnresolvedPythonError) AgentStage.RECOVERING else AgentStage.FINALIZING,
            runStatus = if (hasUnresolvedPythonError) AgentRunStatus.FAILED else AgentRunStatus.COMPLETED,
            stepsSummary = limitMsg,
            finalOutput = limitMsg,
            verifiedCompleted = false,
            isTerminal = true
        )
        if (hasUnresolvedPythonError) {
            emit(AgentExecutionEvent.Failed(limitMsg, steps, terminalTelemetry))
        } else {
            emit(AgentExecutionEvent.Completed(limitMsg, steps, terminalTelemetry, produced))
        }
    }

    private fun buildGoalWithAttachments(
        goal: String,
        attachments: List<WorkspaceAttachment>
    ): String {
        if (attachments.isEmpty()) return goal
        val attachmentBlock = buildString {
            append("\n\n[مرفقات حقيقية داخل مساحة العمل يمكن قراءتها مباشرة في Python:]\n")
            attachments.forEachIndexed { index, item ->
                append("${index + 1}) ${item.displayName} — المسار: ${item.workspaceRelativePath} (${item.mimeType}, ${item.sizeBytes} B)")
                if (item.isImage && item.widthPx > 0) {
                    append(" [صورة ${item.widthPx}x${item.heightPx}px؛ ملاحظة: النموذج المحلي نصي، ويمكنك فحص خصائص الملف في Python]")
                }
                if (item.previewText.isNotBlank()) {
                    append("\nمقتطف من المحتوى:\n```\n${item.previewText.take(1800)}\n```")
                }
                append("\n")
            }
        }
        return goal + attachmentBlock
    }

    private fun snapshotProjectFileTimes(): Map<String, Long> {
        val dir = toolManager.fileTool.activeWorkingDir
        val basePath = dir.canonicalPath
        return dir.walkTopDown()
            .filter {
                it.isFile &&
                    !it.path.contains("__pycache__") &&
                    !it.canonicalPath.removePrefix(basePath).trimStart(File.separatorChar).startsWith("attachments/")
            }
            .associate {
                it.canonicalPath.removePrefix(basePath).trimStart(File.separatorChar) to it.lastModified()
            }
    }

    private fun collectProducedFiles(
        initialSnapshot: Map<String, Long>
    ): List<String> {
        val dir = toolManager.fileTool.activeWorkingDir
        val basePath = dir.canonicalPath
        val result = linkedSetOf<String>()
        dir.walkTopDown()
            .filter {
                it.isFile &&
                    !it.path.contains("__pycache__") &&
                    !it.canonicalPath.removePrefix(basePath).trimStart(File.separatorChar).startsWith("attachments/")
            }
            .forEach { file ->
                val rel = file.canonicalPath.removePrefix(basePath).trimStart(File.separatorChar)
                val prevMod = initialSnapshot[rel]
                if (prevMod == null || file.lastModified() > prevMod) {
                    result.add(rel)
                }
            }
        return result.toList()
    }

    suspend fun updateRollingConversationContext(sessionId: String, userTurn: String, assistantReply: String) {
        val session = repository.getSession(sessionId) ?: return
        val newEntry = "المستخدم: ${userTurn.take(160)} -> الوكيل: ${assistantReply.take(220)}"
        val merged = listOf(session.contextSummary, newEntry)
            .filter { it.isNotBlank() }
            .joinToString("\n")
        val trimmed = if (merged.length > 2000) merged.takeLast(2000) else merged
        repository.updateSessionContext(sessionId, trimmed)
    }
}
