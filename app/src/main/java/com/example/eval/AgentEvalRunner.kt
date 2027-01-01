package com.example.eval

import com.example.agent.AgentOrchestrator
import com.example.agent.AgentStepDecision
import com.example.engine.EngineStreamEvent
import com.example.engine.LlamaEngineManager
import com.example.engine.PromptMessage
import com.example.engine.ThinkTagStreamFilter
import com.example.skills.SkillDefinition
import com.example.skills.SkillExecutor
import com.example.skills.SkillGbnfGenerator
import com.example.skills.SkillRepository
import com.example.tools.ToolManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

/**
 * Runs the 10 fixed [AgentEvalSuite] tasks sequentially against the real local model
 * (`llama.cpp` + GBNF skill grammar) inside an isolated workspace project folder,
 * capturing raw output, chosen tool, arguments, execution result, and code-level verification.
 */
class AgentEvalRunner(
    private val engineManager: LlamaEngineManager,
    private val orchestrator: AgentOrchestrator,
    private val skillRepository: SkillRepository,
    private val skillExecutor: SkillExecutor,
    private val toolManager: ToolManager
) {
    fun runSuite(
        temperature: Float = 0.0f,
        tasks: List<AgentEvalTask> = AgentEvalSuite.buildDefaultTasks(),
        rawOutputOverride: (suspend (systemPrompt: String, userPrompt: String, grammar: String) -> String)? = null
    ): Flow<AgentEvalTaskResult> = flow {
        val enabledSkills = skillRepository.skills.value.filter { it.enabled }
        val fileTool = toolManager.fileTool
        val previousProject = fileTool.activeProjectName

        // Prepare isolated sandbox folder so user files are never touched.
        runCatching { fileTool.deleteProject(AgentEvalSuite.EVAL_PROJECT_NAME) }
        fileTool.selectProject(AgentEvalSuite.EVAL_PROJECT_NAME)

        try {
            for (task in tasks) {
                emit(
                    AgentEvalTaskResult(
                        taskIndex = task.index,
                        taskId = task.id,
                        title = task.title,
                        prompt = task.prompt,
                        expectedToolLabel = task.expectedToolLabel,
                        status = AgentEvalTaskStatus.RUNNING
                    )
                )

                val startMs = System.currentTimeMillis()
                runCatching { task.setup(fileTool) }

                val result = try {
                    executeSingleTask(
                        task = task,
                        enabledSkills = enabledSkills,
                        temperature = temperature.coerceAtMost(0.15f),
                        rawOutputOverride = rawOutputOverride,
                        startMs = startMs
                    )
                } catch (ce: CancellationException) {
                    emit(
                        AgentEvalTaskResult(
                            taskIndex = task.index,
                            taskId = task.id,
                            title = task.title,
                            prompt = task.prompt,
                            expectedToolLabel = task.expectedToolLabel,
                            status = AgentEvalTaskStatus.CANCELLED,
                            verificationDetail = "تم إيقاف الاختبار بواسطة المستخدم.",
                            durationMs = System.currentTimeMillis() - startMs
                        )
                    )
                    throw ce
                } catch (e: Exception) {
                    AgentEvalTaskResult(
                        taskIndex = task.index,
                        taskId = task.id,
                        title = task.title,
                        prompt = task.prompt,
                        expectedToolLabel = task.expectedToolLabel,
                        status = AgentEvalTaskStatus.FAILED,
                        executionSucceeded = false,
                        executionOutput = e.message.orEmpty(),
                        verificationPassed = false,
                        verificationDetail = "خطأ أثناء تشغيل المهمة: ${e.message.orEmpty()}",
                        durationMs = System.currentTimeMillis() - startMs
                    )
                }
                emit(result)
            }
        } finally {
            // Always restore user's active project folder.
            runCatching { fileTool.selectProject(previousProject) }
        }
    }

    private suspend fun executeSingleTask(
        task: AgentEvalTask,
        enabledSkills: List<SkillDefinition>,
        temperature: Float,
        rawOutputOverride: (suspend (systemPrompt: String, userPrompt: String, grammar: String) -> String)?,
        startMs: Long
    ): AgentEvalTaskResult {
        val fileTool = toolManager.fileTool
        val filesHint = runCatching {
            fileTool.listFiles()
                .filterNot { it.isDirectory }
                .take(12)
                .joinToString("\n") { "- ${it.relativePath}" }
        }.getOrDefault("")

        val systemPrompt = orchestrator.buildAgentTaskSystemPrompt(
            enabledSkills = enabledSkills,
            memories = emptyList(),
            conversationContext = "",
            activeProject = AgentEvalSuite.EVAL_PROJECT_NAME,
            workspaceFilesHint = filesHint,
            preferredSkill = null,
            maxSteps = 1
        )
        val userPrompt = orchestrator.buildCompactStepUserPrompt(
            goal = task.prompt,
            currentStep = 1,
            maxSteps = 1,
            rollingSummary = ""
        )
        val grammar = SkillGbnfGenerator.generateAgentStepGrammar(
            enabledSkills = enabledSkills,
            includeFinish = true
        )

        var rawOutput = ""
        var genError: String? = null

        if (rawOutputOverride != null) {
            rawOutput = rawOutputOverride(systemPrompt, userPrompt, grammar)
        } else {
            val buffer = StringBuilder()
            try {
                withTimeout(TASK_GEN_TIMEOUT_MS) {
                    engineManager.streamCompletion(
                        systemPrompt = systemPrompt,
                        messages = listOf(PromptMessage("user", userPrompt)),
                        temperature = temperature,
                        maxTokens = 512,
                        grammar = grammar,
                        grammarRoot = "root"
                    ).collect { ev ->
                        when (ev) {
                            is EngineStreamEvent.Token -> buffer.append(ev.text)
                            is EngineStreamEvent.Finished -> Unit
                            is EngineStreamEvent.Failed -> genError = ev.reason
                        }
                    }
                }
            } catch (_: TimeoutCancellationException) {
                engineManager.abortActiveGeneration()
                genError = "انتهت مهلة التوليد (${TASK_GEN_TIMEOUT_MS / 1000} ثانية)."
            }
            rawOutput = buffer.toString()
        }

        if (genError != null) {
            return AgentEvalTaskResult(
                taskIndex = task.index,
                taskId = task.id,
                title = task.title,
                prompt = task.prompt,
                expectedToolLabel = task.expectedToolLabel,
                status = AgentEvalTaskStatus.FAILED,
                rawModelOutput = rawOutput,
                selectedSkillId = "error",
                selectedTool = "none",
                executionSucceeded = false,
                executionOutput = genError.orEmpty(),
                verificationPassed = false,
                verificationDetail = genError.orEmpty(),
                durationMs = System.currentTimeMillis() - startMs
            )
        }

        val cleaned = ThinkTagStreamFilter.parseFinal(rawOutput).first.trim()
        return when (val decision = orchestrator.parseAgentStepDecision(cleaned, enabledSkills)) {
            is AgentStepDecision.Invalid -> {
                AgentEvalTaskResult(
                    taskIndex = task.index,
                    taskId = task.id,
                    title = task.title,
                    prompt = task.prompt,
                    expectedToolLabel = task.expectedToolLabel,
                    status = AgentEvalTaskStatus.FAILED,
                    rawModelOutput = rawOutput,
                    selectedSkillId = "invalid",
                    selectedTool = "none",
                    paramsJson = "",
                    executionSucceeded = false,
                    executionOutput = decision.reason,
                    verificationPassed = false,
                    verificationDetail = "لم يُخرج النموذج قرار JSON صالحاً: ${decision.reason}",
                    durationMs = System.currentTimeMillis() - startMs
                )
            }

            is AgentStepDecision.Finish -> {
                val verification = task.verify(
                    AgentEvalContext(
                        fileTool = fileTool,
                        selectedSkillId = "finish",
                        selectedTool = "none",
                        executionSucceeded = true,
                        executionOutput = decision.answer,
                        finishAnswer = decision.answer
                    )
                )
                AgentEvalTaskResult(
                    taskIndex = task.index,
                    taskId = task.id,
                    title = task.title,
                    prompt = task.prompt,
                    expectedToolLabel = task.expectedToolLabel,
                    status = if (verification.passed) AgentEvalTaskStatus.PASSED else AgentEvalTaskStatus.FAILED,
                    rawModelOutput = rawOutput,
                    selectedSkillId = "finish",
                    selectedTool = "none",
                    paramsJson = "{}",
                    executionSucceeded = true,
                    executionOutput = decision.answer,
                    verificationPassed = verification.passed,
                    verificationDetail = verification.detail,
                    durationMs = System.currentTimeMillis() - startMs
                )
            }

            is AgentStepDecision.UseSkill -> {
                val skill = decision.skill
                val paramCheck = skillExecutor.parseAndValidateParams(skill, decision.args.toString())
                if (paramCheck.isFailure) {
                    val err = paramCheck.exceptionOrNull()?.message ?: "معاملات غير صالحة."
                    return AgentEvalTaskResult(
                        taskIndex = task.index,
                        taskId = task.id,
                        title = task.title,
                        prompt = task.prompt,
                        expectedToolLabel = task.expectedToolLabel,
                        status = AgentEvalTaskStatus.FAILED,
                        rawModelOutput = rawOutput,
                        selectedSkillId = skill.id,
                        selectedTool = skill.tool,
                        paramsJson = decision.args.toString(),
                        executionSucceeded = false,
                        executionOutput = err,
                        verificationPassed = false,
                        verificationDetail = "فشل التحقق من معاملات الأداة: $err",
                        durationMs = System.currentTimeMillis() - startMs
                    )
                }

                val validatedArgs = paramCheck.getOrThrow()
                val outcome = skillExecutor.execute(skill, validatedArgs, taskRunId = null)
                val execOut = if (outcome.success) outcome.output else outcome.errorMessage.orEmpty()
                val verification = task.verify(
                    AgentEvalContext(
                        fileTool = fileTool,
                        selectedSkillId = skill.id,
                        selectedTool = skill.tool,
                        executionSucceeded = outcome.success,
                        executionOutput = execOut,
                        finishAnswer = null
                    )
                )
                AgentEvalTaskResult(
                    taskIndex = task.index,
                    taskId = task.id,
                    title = task.title,
                    prompt = task.prompt,
                    expectedToolLabel = task.expectedToolLabel,
                    status = if (verification.passed) AgentEvalTaskStatus.PASSED else AgentEvalTaskStatus.FAILED,
                    rawModelOutput = rawOutput,
                    selectedSkillId = skill.id,
                    selectedTool = skill.tool,
                    paramsJson = validatedArgs.toString(),
                    executionSucceeded = outcome.success,
                    executionOutput = execOut,
                    verificationPassed = verification.passed,
                    verificationDetail = verification.detail,
                    durationMs = System.currentTimeMillis() - startMs
                )
            }
        }
    }

    companion object {
        private const val TASK_GEN_TIMEOUT_MS = 45_000L
    }
}
