package com.example.agent

import com.example.core.database.AgentMemoryEntity
import com.example.core.database.AgentRepository
import com.example.core.model.AgentRunStatus
import com.example.core.model.AgentStep
import com.example.core.model.MessageRole
import com.example.core.model.ToolKind
import com.example.engine.EngineStreamEvent
import com.example.engine.LlamaEngineManager
import com.example.engine.PromptMessage
import com.example.tools.ToolManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

sealed interface AgentParsedAction {
    data class ToolCall(val thought: String, val toolKind: ToolKind, val args: JsonObject) : AgentParsedAction
    data class FinalAnswer(val thought: String, val answer: String) : AgentParsedAction
    data class RawTextFallback(val text: String) : AgentParsedAction
}

object ToolCallParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(rawOutput: String): AgentParsedAction {
        val candidateJson = extractFirstJsonObject(rawOutput)
        if (candidateJson != null) {
            runCatching {
                val obj = json.parseToJsonElement(candidateJson).jsonObject
                val thought = obj["thought"]?.jsonPrimitive?.content.orEmpty()
                val finalAnswer = obj["final_answer"]?.jsonPrimitive?.content
                if (!finalAnswer.isNullOrBlank()) {
                    return AgentParsedAction.FinalAnswer(thought, finalAnswer)
                }
                val toolId = obj["tool"]?.jsonPrimitive?.content?.trim()?.lowercase()
                val kind = ToolKind.entries.firstOrNull { it.toolId == toolId }
                if (kind != null) {
                    val args = obj["args"]?.jsonObject ?: JsonObject(emptyMap())
                    return AgentParsedAction.ToolCall(thought, kind, args)
                }
            }
        }
        return AgentParsedAction.RawTextFallback(rawOutput.trim())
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
    data class RunStarted(val runId: String) : AgentExecutionEvent
    data class TokenDelta(val text: String) : AgentExecutionEvent
    data class StepUpdated(val step: AgentStep) : AgentExecutionEvent
    data class Completed(val finalAnswer: String, val steps: List<AgentStep>) : AgentExecutionEvent
    data class Failed(val reason: String, val steps: List<AgentStep>) : AgentExecutionEvent
}

class AgentOrchestrator(
    private val repository: AgentRepository,
    private val engineManager: LlamaEngineManager,
    private val toolManager: ToolManager
) {
    fun buildSystemPrompt(memories: List<AgentMemoryEntity>, agentMode: Boolean): String {
        val memorySection = if (memories.isEmpty()) {
            "لا توجد ذكريات محفوظة ذات صلة حالياً."
        } else {
            memories.joinToString("\n") { "- [${it.category.arabicLabel}] ${it.title}: ${it.content}" }
        }

        if (!agentMode) {
            return """
                أنت مساعد ذكاء اصطناعي محلي يعمل بالكامل على هاتف المستخدم دون اتصال بالإنترنت.
                أجب باللغة العربية بوضوح ودقة، واستخدم تنسيقاً منظماً عند كتابة الأكواد.
                الذاكرة طويلة المدى المتاحة:
                $memorySection
            """.trimIndent()
        }

        return """
            أنت وكيل ذكاء اصطناعي مستقل يعمل محلياً داخل بيئة Android المعزولة.
            لديك الأدوات التالية فقط:
            1) file_list: {"path": ""} — استعراض ملفات مساحة العمل
            2) file_read: {"path": "name.txt"} — قراءة ملف
            3) file_write: {"path": "name.txt", "content": "...", "append": false} — كتابة/تعديل ملف
            4) file_delete: {"path": "name.txt"} — حذف ملف
            5) shell_exec: {"command": "ls"} — أمر طرفية مقيد (pwd, ls, cat, head, tail, wc, grep, mkdir, touch, cp, mv, rm)
            6) python_exec: {"code": "print(1+1)"} — تنفيذ كود Python 3.11 محلياً داخل مساحة العمل
            7) memory_save: {"title": "...", "content": "...", "category": "FACT|PREFERENCE|PROCEDURE", "tags": "..."}
            8) memory_search: {"query": "..."}

            قواعد الاستجابة الصارمة:
            - في كل خطوة، أخرج كائن JSON واحد فقط صالحاً بهذه الصيغة لاستدعاء أداة:
              {"thought": "سبب الخطوة بالعربية", "tool": "tool_id", "args": {...}}
            - وعند اكتمال المهمة وتوافر الإجابة النهائية، أخرج كائن JSON فقط بهذه الصيغة:
              {"thought": "ملخص التحقق", "final_answer": "الإجابة النهائية للمستخدم بالعربية"}

            الذاكرة طويلة المدى ذات الصلة:
            $memorySection
        """.trimIndent()
    }

    fun runAutonomousTask(
        sessionId: String,
        goal: String,
        maxSteps: Int,
        temperature: Float,
        autoInjectMemory: Boolean
    ): Flow<AgentExecutionEvent> = flow {
        val activeModel = engineManager.activeModelEntity()
        if (activeModel == null) {
            emit(AgentExecutionEvent.Failed("لا يوجد نموذج GGUF محمّل في المحرك لتشغيل الوكيل.", emptyList()))
            return@flow
        }

        val runId = repository.startTaskRun(sessionId, goal, activeModel.displayName)
        emit(AgentExecutionEvent.RunStarted(runId))

        val memories = if (autoInjectMemory) repository.searchRelevantMemories(goal) else emptyList()
        val systemPrompt = buildSystemPrompt(memories, agentMode = true)
        val workingMessages = mutableListOf(PromptMessage("user", goal))
        val steps = mutableListOf<AgentStep>()

        for (stepIdx in 1..maxSteps) {
            repository.updateTaskRun(
                runId = runId,
                status = AgentRunStatus.PLANNING,
                stepsSummary = "الخطوة $stepIdx من $maxSteps: استدلال وتخطيط"
            )

            val responseBuffer = StringBuilder()
            var streamError: String? = null

            engineManager.streamCompletion(
                systemPrompt = systemPrompt,
                messages = workingMessages,
                temperature = temperature,
                maxTokens = 768
            ).collect { ev ->
                when (ev) {
                    is EngineStreamEvent.Token -> {
                        responseBuffer.append(ev.text)
                        emit(AgentExecutionEvent.TokenDelta(ev.text))
                    }
                    is EngineStreamEvent.Finished -> Unit
                    is EngineStreamEvent.Failed -> streamError = ev.reason
                }
            }

            if (streamError != null) {
                repository.updateTaskRun(
                    runId = runId,
                    status = AgentRunStatus.FAILED,
                    stepsSummary = "توقف عند الخطوة $stepIdx",
                    finalOutput = streamError.orEmpty(),
                    completed = true
                )
                emit(AgentExecutionEvent.Failed(streamError.orEmpty(), steps))
                return@flow
            }

            val rawModelReply = responseBuffer.toString().trim()
            when (val parsed = ToolCallParser.parse(rawModelReply)) {
                is AgentParsedAction.FinalAnswer -> {
                    val step = AgentStep(
                        stepIndex = stepIdx,
                        phaseLabel = "النتيجة النهائية",
                        thought = parsed.thought.ifBlank { "اكتملت الخطة." }
                    )
                    steps.add(step)
                    emit(AgentExecutionEvent.StepUpdated(step))
                    repository.appendMessage(
                        sessionId = sessionId,
                        role = MessageRole.ASSISTANT,
                        content = parsed.answer,
                        thoughtTrace = parsed.thought.takeIf { it.isNotBlank() }
                    )
                    repository.updateTaskRun(
                        runId = runId,
                        status = AgentRunStatus.COMPLETED,
                        stepsSummary = "اكتملت خلال $stepIdx خطوة",
                        finalOutput = parsed.answer,
                        completed = true
                    )
                    emit(AgentExecutionEvent.Completed(parsed.answer, steps))
                    return@flow
                }
                is AgentParsedAction.RawTextFallback -> {
                    val step = AgentStep(
                        stepIndex = stepIdx,
                        phaseLabel = "استجابة مباشرة",
                        thought = "رد النموذج بنص مباشر دون استدعاء أداة."
                    )
                    steps.add(step)
                    emit(AgentExecutionEvent.StepUpdated(step))
                    repository.appendMessage(
                        sessionId = sessionId,
                        role = MessageRole.ASSISTANT,
                        content = parsed.text
                    )
                    repository.updateTaskRun(
                        runId = runId,
                        status = AgentRunStatus.COMPLETED,
                        stepsSummary = "اكتملت برد مباشر",
                        finalOutput = parsed.text,
                        completed = true
                    )
                    emit(AgentExecutionEvent.Completed(parsed.text, steps))
                    return@flow
                }
                is AgentParsedAction.ToolCall -> {
                    repository.updateTaskRun(
                        runId = runId,
                        status = AgentRunStatus.EXECUTING_TOOL,
                        stepsSummary = "تشغيل الأداة: ${parsed.toolKind.arabicName}"
                    )
                    val toolRes = toolManager.executeTool(
                        toolKind = parsed.toolKind,
                        args = parsed.args,
                        taskRunId = runId
                    )
                    val observationText = if (toolRes.success) {
                        toolRes.output
                    } else {
                        "خطأ: ${toolRes.errorMessage ?: "فشل غير معروف"}"
                    }
                    val step = AgentStep(
                        stepIndex = stepIdx,
                        phaseLabel = parsed.toolKind.arabicName,
                        thought = parsed.thought.ifBlank { "تنفيذ ${parsed.toolKind.arabicName}" },
                        toolId = parsed.toolKind.toolId,
                        toolArgs = parsed.args.toString(),
                        observation = observationText,
                        isError = !toolRes.success
                    )
                    steps.add(step)
                    emit(AgentExecutionEvent.StepUpdated(step))

                    repository.appendMessage(
                        sessionId = sessionId,
                        role = MessageRole.TOOL,
                        content = observationText,
                        thoughtTrace = parsed.thought,
                        toolName = parsed.toolKind.arabicName
                    )

                    workingMessages.add(PromptMessage("assistant", rawModelReply))
                    workingMessages.add(
                        PromptMessage(
                            "user",
                            "نتيجة الأداة (${parsed.toolKind.toolId}):\n$observationText\n\nأكمل الخطوة التالية أو قدم final_answer."
                        )
                    )
                }
            }
        }

        val limitMsg = "توقف الوكيل بعد بلوغ الحد الأقصى للخطوات ($maxSteps)."
        repository.appendMessage(sessionId, MessageRole.SYSTEM_NOTICE, limitMsg)
        repository.updateTaskRun(
            runId = runId,
            status = AgentRunStatus.COMPLETED,
            stepsSummary = limitMsg,
            finalOutput = limitMsg,
            completed = true
        )
        emit(AgentExecutionEvent.Completed(limitMsg, steps))
    }
}
