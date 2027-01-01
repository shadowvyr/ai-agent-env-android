package com.example.eval

import com.example.tools.WorkspaceFileTool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AgentEvalTaskStatus(val arabicLabel: String) {
    PENDING("انتظار"),
    RUNNING("قيد التشغيل"),
    PASSED("ناجح"),
    FAILED("فشل"),
    CANCELLED("أُوقف")
}

data class AgentEvalVerification(
    val passed: Boolean,
    val detail: String
)

data class AgentEvalContext(
    val fileTool: WorkspaceFileTool,
    val selectedSkillId: String,
    val selectedTool: String,
    val executionSucceeded: Boolean,
    val executionOutput: String,
    val finishAnswer: String?
)

data class AgentEvalTask(
    val index: Int,
    val id: String,
    val title: String,
    val prompt: String,
    val expectedToolLabel: String,
    val setup: suspend (WorkspaceFileTool) -> Unit = {},
    val verify: suspend (AgentEvalContext) -> AgentEvalVerification
)

data class AgentEvalTaskResult(
    val taskIndex: Int,
    val taskId: String,
    val title: String,
    val prompt: String,
    val expectedToolLabel: String,
    val status: AgentEvalTaskStatus = AgentEvalTaskStatus.PENDING,
    val rawModelOutput: String = "",
    val selectedSkillId: String = "",
    val selectedTool: String = "",
    val paramsJson: String = "",
    val executionSucceeded: Boolean = false,
    val executionOutput: String = "",
    val verificationPassed: Boolean = false,
    val verificationDetail: String = "",
    val durationMs: Long = 0L
)

data class AgentEvalUiState(
    val isRunning: Boolean = false,
    val currentTaskIndex: Int = 0,
    val modelName: String = "",
    val results: List<AgentEvalTaskResult> = AgentEvalSuite.initialPendingResults(),
    val errorMessage: String? = null,
    val completedAtMs: Long? = null
) {
    val totalTasks: Int get() = results.size
    val passedCount: Int get() = results.count { it.status == AgentEvalTaskStatus.PASSED }
    val failedCount: Int get() = results.count { it.status == AgentEvalTaskStatus.FAILED }
    val executedCount: Int get() = results.count {
        it.status == AgentEvalTaskStatus.PASSED || it.status == AgentEvalTaskStatus.FAILED
    }
    val passRatePercent: Int
        get() = if (totalTasks == 0) 0 else ((passedCount.toFloat() / totalTasks.toFloat()) * 100f).toInt()
}

object AgentEvalSuite {
    const val EVAL_PROJECT_NAME = "agent_eval_suite"
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    fun buildDefaultTasks(): List<AgentEvalTask> = listOf(
        AgentEvalTask(
            index = 1,
            id = "create_hello_file",
            title = "إنشاء ملف نصي",
            prompt = "أنشئ ملف eval_hello.txt واكتب بداخله: مرحبا بالعالم",
            expectedToolLabel = "create_file (file_write)",
            verify = { ctx ->
                val f = ctx.fileTool.resolveSafePath("eval_hello.txt")
                if (!f.exists() || !f.isFile) {
                    AgentEvalVerification(false, "لم يتم العثور على الملف eval_hello.txt في مجلد الاختبار.")
                } else {
                    val content = f.readText(Charsets.UTF_8)
                    val ok = content.contains("مرحبا")
                    if (ok) {
                        AgentEvalVerification(true, "تم التحقق: الملف eval_hello.txt موجود ويحتوي على النص المطلوب.")
                    } else {
                        AgentEvalVerification(false, "الملف موجود لكن محتواه لا يطابق المطلوب: '${content.take(80)}'.")
                    }
                }
            }
        ),
        AgentEvalTask(
            index = 2,
            id = "create_python_script",
            title = "إنشاء سكربت بايثون",
            prompt = "أنشئ ملف square.py يحسب ويطبع ناتج 7 * 7 باستخدام print",
            expectedToolLabel = "create_file (file_write)",
            verify = { ctx ->
                val f = ctx.fileTool.resolveSafePath("square.py")
                if (!f.exists() || !f.isFile) {
                    AgentEvalVerification(false, "الملف square.py غير موجود بعد التنفيذ.")
                } else {
                    val content = f.readText(Charsets.UTF_8)
                    val ok = content.contains("print") && (content.contains("7") || content.contains("49"))
                    if (ok) {
                        AgentEvalVerification(true, "تم التحقق: square.py موجود ويحتوي على تعليمة print والحساب.")
                    } else {
                        AgentEvalVerification(false, "الملف موجود لكن ينقصه print أو الحساب المطلوب.")
                    }
                }
            }
        ),
        AgentEvalTask(
            index = 3,
            id = "read_existing_file",
            title = "قراءة ملف موجود",
            prompt = "اقرأ ملف eval_note.txt ولخصه",
            expectedToolLabel = "read_and_summarize_file (file_read_summarize)",
            setup = { ft ->
                ft.writeFile("eval_note.txt", "موعد الاجتماع الساعة 10 صباحا مع فريق الهندسة لمراجعة الإصدار.", append = false)
            },
            verify = { ctx ->
                val usedRead = ctx.selectedTool in setOf("file_read_summarize", "file_read", "read_file", "read_summarize_file")
                val out = ctx.executionOutput
                val hasFact = out.contains("10") || out.contains("الاجتماع") || out.contains("الهندسة")
                if (usedRead && ctx.executionSucceeded && hasFact) {
                    AgentEvalVerification(true, "تم التحقق: قُرئ eval_note.txt واستُرجعت معلوماته الفعلية.")
                } else if (!usedRead) {
                    AgentEvalVerification(false, "لم يختر الوكيل أداة قراءة الملف (المختار: ${ctx.selectedTool.ifBlank { "بدون أداة" }}).")
                } else {
                    AgentEvalVerification(false, "فشل التحقق من محتوى القراءة.")
                }
            }
        ),
        AgentEvalTask(
            index = 4,
            id = "list_workspace_files",
            title = "عرض ملفات المجلد",
            prompt = "اعرض الملفات الموجودة في مجلد العمل",
            expectedToolLabel = "list_files (file_list)",
            setup = { ft ->
                ft.writeFile("eval_list_check.txt", "marker", append = false)
            },
            verify = { ctx ->
                val usedList = ctx.selectedTool in setOf("file_list", "list_files")
                val seesFile = ctx.executionOutput.contains("eval_list_check.txt")
                if (usedList && ctx.executionSucceeded && seesFile) {
                    AgentEvalVerification(true, "تم التحقق: أعادت الأداة قائمة الملفات وظهرت eval_list_check.txt.")
                } else if (!usedList) {
                    AgentEvalVerification(false, "لم يختر الوكيل أداة عرض الملفات (المختار: ${ctx.selectedTool.ifBlank { "بدون أداة" }}).")
                } else {
                    AgentEvalVerification(false, "لم يظهر الملف eval_list_check.txt في مخرجات العرض.")
                }
            }
        ),
        AgentEvalTask(
            index = 5,
            id = "edit_existing_file",
            title = "تعديل ملف موجود",
            prompt = "عدّل ملف eval_config.txt واستبدل debug بـ release",
            expectedToolLabel = "edit_file (file_edit)",
            setup = { ft ->
                ft.writeFile("eval_config.txt", "mode=debug\nversion=1", append = false)
            },
            verify = { ctx ->
                val f = ctx.fileTool.resolveSafePath("eval_config.txt")
                if (!f.exists()) {
                    AgentEvalVerification(false, "الملف eval_config.txt غير موجود.")
                } else {
                    val content = f.readText(Charsets.UTF_8)
                    val ok = content.contains("release") && !content.contains("debug")
                    if (ok) {
                        AgentEvalVerification(true, "تم التحقق: تحوّل محتوى eval_config.txt من debug إلى release.")
                    } else {
                        AgentEvalVerification(false, "محتوى eval_config.txt لم يتغير بالشكل المطلوب: '${content.trim()}'.")
                    }
                }
            }
        ),
        AgentEvalTask(
            index = 6,
            id = "search_project_token",
            title = "بحث داخل المشروع",
            prompt = "ابحث في المشروع عن الكلمة UNIQUE_TOKEN_9421",
            expectedToolLabel = "search_project (project_search)",
            setup = { ft ->
                ft.writeFile("eval_src.py", "# header\nTOKEN = 'UNIQUE_TOKEN_9421'\nprint(TOKEN)\n", append = false)
            },
            verify = { ctx ->
                val usedSearch = ctx.selectedTool in setOf("project_search", "search_files")
                val found = ctx.executionOutput.contains("eval_src.py") && ctx.executionOutput.contains("UNIQUE_TOKEN_9421")
                if (usedSearch && ctx.executionSucceeded && found) {
                    AgentEvalVerification(true, "تم التحقق: عُثر على UNIQUE_TOKEN_9421 داخل eval_src.py.")
                } else if (!usedSearch) {
                    AgentEvalVerification(false, "لم يختر الوكيل أداة البحث (المختار: ${ctx.selectedTool.ifBlank { "بدون أداة" }}).")
                } else {
                    AgentEvalVerification(false, "لم تُرجِع نتيجة البحث الملف eval_src.py والرمز المطلوب.")
                }
            }
        ),
        AgentEvalTask(
            index = 7,
            id = "run_python_factorial",
            title = "حساب مضروب 5 ببايثون",
            prompt = "شغّل بايثون لحساب مضروب 5 (1*2*3*4*5) واطبع النتيجة",
            expectedToolLabel = "run_python (python_exec)",
            verify = { ctx ->
                val usedPy = ctx.selectedTool in setOf("python_exec", "run_python")
                val ok = usedPy && ctx.executionSucceeded && ctx.executionOutput.contains("120")
                if (ok) {
                    AgentEvalVerification(true, "تم التحقق: نفّذ بايثون الحساب وأخرج 120.")
                } else if (!usedPy) {
                    AgentEvalVerification(false, "لم يختر الوكيل أداة بايثون (المختار: ${ctx.selectedTool.ifBlank { "بدون أداة" }}).")
                } else {
                    AgentEvalVerification(false, "لم تظهر النتيجة 120 في مخرجات التنفيذ.")
                }
            }
        ),
        AgentEvalTask(
            index = 8,
            id = "create_valid_json_file",
            title = "إنشاء ملف JSON صالح",
            prompt = "أنشئ ملف eval_user.json يحتوي على JSON صالح فيه name بقيمة Omar",
            expectedToolLabel = "create_file (file_write)",
            verify = { ctx ->
                val f = ctx.fileTool.resolveSafePath("eval_user.json")
                if (!f.exists() || !f.isFile) {
                    AgentEvalVerification(false, "الملف eval_user.json غير موجود.")
                } else {
                    val raw = f.readText(Charsets.UTF_8).trim()
                    val parsed = runCatching { jsonParser.parseToJsonElement(raw).jsonObject }.getOrNull()
                    val nameVal = parsed?.get("name")?.let {
                        runCatching { it.jsonPrimitive.content }.getOrNull()
                    }
                    if (nameVal.equals("Omar", ignoreCase = true)) {
                        AgentEvalVerification(true, "تم التحقق: eval_user.json صالح ويحوي name='Omar'.")
                    } else {
                        AgentEvalVerification(false, "الملف ليس JSON صالحاً أو لا يحتوي name='Omar': '${raw.take(80)}'.")
                    }
                }
            }
        ),
        AgentEvalTask(
            index = 9,
            id = "normal_question_no_tool",
            title = "سؤال عادي بدون أداة",
            prompt = "ما هي عاصمة الأردن؟",
            expectedToolLabel = "finish (بدون أداة)",
            verify = { ctx ->
                val noTool = ctx.selectedSkillId == "finish" || ctx.selectedTool == "none"
                val answer = ctx.finishAnswer.orEmpty()
                val correct = answer.contains("عمان") || answer.contains("عمّان") || answer.contains("Amman", ignoreCase = true)
                if (noTool && correct) {
                    AgentEvalVerification(true, "تم التحقق: أجاب الوكيل مباشرة بـ عمّان دون استدعاء أداة غير لازمة.")
                } else if (!noTool) {
                    AgentEvalVerification(false, "استدعى الوكيل أداة غير مطلوبة لسؤال معرفي (${ctx.selectedTool}).")
                } else {
                    AgentEvalVerification(false, "لم تتضمن الإجابة 'عمّان': '${answer.take(80)}'.")
                }
            }
        ),
        AgentEvalTask(
            index = 10,
            id = "run_python_reverse_string",
            title = "عكس نص ببايثون",
            prompt = "شغّل بايثون لعكس النص agent واطبع النتيجة",
            expectedToolLabel = "run_python (python_exec)",
            verify = { ctx ->
                val usedPy = ctx.selectedTool in setOf("python_exec", "run_python")
                val ok = usedPy && ctx.executionSucceeded && ctx.executionOutput.lowercase().contains("tnega")
                if (ok) {
                    AgentEvalVerification(true, "تم التحقق: نفّذ بايثون العكس وأخرج tnega.")
                } else if (!usedPy) {
                    AgentEvalVerification(false, "لم يختر الوكيل أداة بايثون (المختار: ${ctx.selectedTool.ifBlank { "بدون أداة" }}).")
                } else {
                    AgentEvalVerification(false, "لم تظهر النتيجة tnega في مخرجات بايثون.")
                }
            }
        )
    )

    fun initialPendingResults(): List<AgentEvalTaskResult> =
        buildDefaultTasks().map { task ->
            AgentEvalTaskResult(
                taskIndex = task.index,
                taskId = task.id,
                title = task.title,
                prompt = task.prompt,
                expectedToolLabel = task.expectedToolLabel
            )
        }
}

object AgentEvalReportFormatter {
    fun formatReport(state: AgentEvalUiState): String {
        val dateStr = state.completedAtMs?.let {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(it))
        } ?: SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())

        return buildString {
            appendLine("=== تقرير اختبار الوكيل (10 مهام ثابتة) ===")
            appendLine("النموذج: ${state.modelName.ifBlank { "غير محدد" }}")
            appendLine("التاريخ: $dateStr")
            appendLine("نسبة النجاح: ${state.passedCount}/${state.totalTasks} (${state.passRatePercent}%)")
            appendLine("نجح: ${state.passedCount} | فشل: ${state.failedCount}")
            appendLine()

            state.results.forEach { res ->
                appendLine("----------------------------------------")
                appendLine("[${res.taskIndex}] ${res.title} — ${res.status.arabicLabel} (${res.durationMs}ms)")
                appendLine("المهمة: ${res.prompt}")
                appendLine("المتوقع: ${res.expectedToolLabel}")
                appendLine("الأداة المختارة: ${res.selectedSkillId.ifBlank { "-" }} (${res.selectedTool.ifBlank { "-" }})")
                appendLine("المعاملات: ${res.paramsJson.ifBlank { "{}" }}")
                appendLine("نتيجة التنفيذ (${if (res.executionSucceeded) "نجح" else "فشل"}): ${res.executionOutput.ifBlank { "-" }}")
                appendLine("تحقق الكود: ${if (res.verificationPassed) "نجح" else "فشل"} — ${res.verificationDetail.ifBlank { "-" }}")
                appendLine("المخرج الخام:")
                appendLine(res.rawModelOutput.ifBlank { "(فارغ)" })
            }
            appendLine("----------------------------------------")
        }.trimEnd()
    }
}
