# AI Agent Environment

تطبيق أندرويد يعمل بالكامل محلياً (**Offline 100%**) لتشغيل نماذج **GGUF** (مثل `Qwen2.5-1.5B`) عبر محرك الاستدلال المحلي **`llama.cpp`**، مع **وكيل موحّد يعتمد على المهارات (`SKILL.md`)** ومقيّد بقواعد **GBNF** خطوة بعد خطوة، وبيئة تنفيذ حقيقية للغة **Python 3.11** (عبر Chaquopy)، وشاشة مخصّصة لـ **قياس أداء النموذج (Benchmark)** عبر CPU وVulkan GPU، وقاعدة بيانات **Room SQLite** وسجل تدقيق أمني كامل.

صُممت الواجهة باللغة العربية الكاملة (**RTL**) وبنمطين **فاتح وداكن** مستوحى من تطبيقات الذكاء الاصطناعي الحديثة بمساحات واسعة وبدون حدود أو ظلال ثقيلة، مع دعم التكيّف مع الهواتف والأجهزة اللوحية وإدارة دقيقة لحواف الشاشة ولوحة المفاتيح.

---

## المزايا الرئيسية

### 1. واجهة ذكاء اصطناعي عربية (RTL) بوضعين فاتح وداكن
- **الألوان والمظهر العام**:
  - **الوضع الفاتح**: خلفية `#FAF9F6`، سطح `#F0EEE8`، نص `#1F1E1C`، تمييز `#0F8F7E`.
  - **الوضع الداكن**: خلفية `#171717`، سطح `#242424`، نص `#ECECEC`، تمييز `#2BB8A3`.
  - تصميم موحّد واسع المساحات بدون حدود أو ظلال ثقيلة عبر جميع الشاشات.
- **شريط علوي مبسّط (`MainActivity`)**: يضم زر القائمة الجانبية، وقائمة منسدلة باسم النموذج لاختيار أو تبديل أو إيقاف النموذج النشط، وزر **محادثة جديدة**.
- **الشاشة الرئيسية هي المحادثة (`WorkspaceScreen`)**:
  - شاشة ترحيب مبسّطة بجملة ترحيبية و4 اقتراحات جاهزة للبدء.
  - رسائل المستخدم داخل فقاعات أنيقة، بينما تظهر ردود الوكيل بعرض الصفحة بالكامل على الخلفية مع تنسيق Markdown وكتل الأكواد (`LTR`) وزر نسخ فوري وبطاقات منظّمة لنتائج المهارات (`SkillExecutionResultCard`).
  - مربع إدخال دائري كبير يحتوي على زر **`+`** (لاختيار المهارات وإرفاق الصور والملفات وتحديد المشروع ومسح المحادثة) وزر إرسال يتحوّل بسلاسة إلى زر إيقاف أثناء التوليد أو التنفيذ، مع حفظ إصلاح حواف لوحة المفاتيح (`WindowInsets.safeDrawing` + `consumeWindowInsets` + `imePadding`).
- **قائمة جانبية متكاملة (`AgentDrawerContent`)**: تضم زر تبديل المظهر (فاتح/داكن)، وزر **محادثة جديدة**، والبحث في **السجل**، والانتقال السريع إلى: **النماذج**، **المهارات**، **الملفات**، **قياس الأداء**، **السجل والذاكرة**، و**الإعدادات**.

### 2. وكيل موحّد يعتمد على المهارات (`SKILL.md`) وقواعد GBNF
- **مسار واحد موحّد (`AgentOrchestrator`)**:
  - **السؤال العادي**: يرد مباشرةً بتدفّق نصي فوري دون استدعاء أدوات.
  - **المهمة العملية**: يعمل الوكيل خطوة بعد خطوة (**بحد أقصى 3 خطوات**)، وتُنتج كل خطوة كائن JSON مقيّد بقواعد **GBNF** ديناميكية (`SkillGbnfGenerator.generateAgentStepGrammar`) إمّا لاختيار مهارة من **المهارات المفعّلة فقط** (`"action":"use_skill"`) أو للإنهاء وتقديم الجواب النهائي (`"action":"finish"`).
  - **نتائج مختصرة ومنع التكرار والتحقق**: ينفّذ التطبيق الأداة فعلياً ويعيد للنموذج نتيجة مختصرة، ويمنع تكرار نفس الاستدعاء بنفس المعاملات، ويوفر زر إيقاف فوري، كما يمنع الادّعاء بقول «تم» ما لم تنجح الأداة فعلاً.
  - **تنفيذ مباشر معزول وسجل تدقيق**: تُنفَّذ المهارات مباشرةً داخل مجلد مساحة عمل التطبيق (`/agent_workspace`) بدون حوارات موافقة تعيق التدفق، مع تسجيل كل عملية في سجل التدقيق (`tool_audit_logs`) وحظر تجاوز المسار (`Directory Traversal`)، وبمهلة تنفيذ `30 ثانية` للمهارة.
- **المهارات الافتراضية المدمجة (`agent_skills/<skill>/SKILL.md`)**:
  - **إنشاء ملف** (`create_file` / `file_write`)
  - **تعديل ملف** (`edit_file` / `file_edit` — استبدال نص محدد أو إلحاق أو تحديث)
  - **عرض الملفات** (`list_files` / `file_list`)
  - **بحث في المشروع** (`search_project` / `project_search`)
  - **قراءة وتلخيص ملف** (`read_and_summarize_file` / `file_read_summarize`)
  - **تشغيل Python** (`run_python` / `python_exec`)
- **شاشة إدارة المهارات (`SkillsScreen`)**: لتشغيل/إيقاف كل مهارة، واستخدامها مباشرة في المحادثة، واستيراد مجلدات مهارات إضافية تحتوي على `SKILL.md`.

### 3. مساحة العمل والأدوات الحقيقية (`ToolsSandboxScreen`)
- **إدارة المشاريع والملفات (`WorkspaceFileTool`)**: إنشاء وتبديل وحذف المشاريع، وإنشاء المجلدات، وقراءة وكتابة وتعديل وحذف الملفات، والبحث النصي عبر المشروع.
- **تنفيذ Python 3.11 (`PythonExecutionTool` / Chaquopy)**: تشغيل سكربتات Python واختبارات `unittest` فعلياً داخل مساحة العمل.
- **الطرفية المقيّدة (`RestrictedShellTool`)**: أوامر آمنة ومسموح بها فقط داخل مساحة العمل (`pwd`, `ls`, `cat`, `head`, `tail`, `wc`, `grep`, `mkdir`, `touch`, `cp`, `mv`, `rm`, `stat`).
- **إرفاق الصور والملفات (`AttachmentIntakeManager`)**: عبر `PickVisualMedia` و`OpenDocument` بدون طلب أذونات تخزين شاملة.

### 4. إدارة نماذج GGUF وقياس الأداء (`ModelsScreen` و`BenchmarkScreen`)
- **مؤشرات الأداء والذاكرة في شاشة النماذج (`ModelsScreen`)**: تعرض شاشة النماذج سرعة التوليد اللحظية (`tok/s`) واستهلاك الذاكرة (`RAM MB`) ومعلومات العتاد والمسرّعات، بالإضافة إلى استيراد وفحص وتحميل وإزالة نماذج GGUF.
- **استيراد وفحص شامل (`GgufInspector`)**: قراءة ترويسة ملفات GGUF والتعرّف على المعمارية (بما فيها `qwen2` و`qwen35` و`qwen35moe` بطبقات Gated DeltaNet) ونوع التكميم وقالب المحادثة وتقدير استهلاك الذاكرة، مع بقاء النموذج في حالة `PENDING_VERIFICATION` حتى ينجح التحميل والتوليد الفعلي.
- **مسرّعات العتاد عبر `llama.cpp` JNI**:
  - تجميع متغيرات ARM64 CPU SIMD ديناميكياً (`DOTPROD` / `FP16` / `I8MM` / `SVE2`) عبر `GGML_CPU_ALL_VARIANTS=ON`.
  - دعم **Vulkan GPU (`GGML_VULKAN`)** تلقائياً عندما تتوفّر أدوات بناء الشيدرز على المضيف (كما في بيئة CI)، مع التراجع الصامت والآمن إلى CPU SIMD عند غيابها.
  - دعم Flash Attention وضغط KV Cache (`Q8`) والخدمة الأمامية `ModelRuntimeService` (`foregroundServiceType="dataSync"`).
- **شاشة قياس أداء النموذج (`BenchmarkScreen`)**:
  - اختيار أي نموذج مستورد والمفاضلة بين **GPU (Vulkan)** أو **CPU** (0 طبقات على GPU و4 خيوط معالجة)، مع إظهار سبب فشل GPU صراحةً دون تسجيل نتيجة CPU على أنها GPU.
  - منزلقات وحقول رقمية متزامنة لـ **Prefill tokens** (`16–4000`، الافتراضي `256`)، و**Decode tokens** (`16–1024`، الافتراضي `256`)، و**Number of runs** (`1–10`، الافتراضي `3`)، مع تحذير وتعطيل التشغيل عند تجاوز حجم السياق.
  - دالة JNI مخصّصة تعالج العدد الدقيق من الرموز مع مسح KV cache قبل كل جولة وتجاهل رمز النهاية، وحساب سرعة Prefill وDecode (`tok/s`) وزمن أول رمز وأعلى استهلاك ذاكرة وزمن تحميل النموذج والمتوسط والأدنى والأعلى.
  - حفظ النتائج في Room للمقارنة بين GPU وCPU ونسخها، مع شريط تقدم وزر إلغاء وإيقاف تلقائي عند وصول حرارة الجهاز إلى `SEVERE` ومنع المحادثة أثناء القياس.

---

## البنية المعمارية للمشروع

```text
app/src/main/
├── cpp/
│   ├── CMakeLists.txt             # إعداد بناء llama.cpp (2698071) مع ARM64 SIMD + فحص Vulkan التلقائي
│   └── llama_android_jni.cpp      # جسر JNI (التحميل، التوليد، دعم قواعد GBNF، ودالة Benchmark)
├── python/
│   └── agent_runner.py            # مشغّل Python 3.11 وunittest عبر Chaquopy
└── java/com/example/
    ├── AiAgentApplication.kt      # AppContainer ومراقبة ضغط الذاكرة
    ├── MainActivity.kt            # الهيكل الرئيسي وNavigation Compose والشريط العلوي وإدارة Insets
    ├── agent/
    │   ├── AgentOrchestrator.kt   # الوكيل الموحّد (رد مباشر للأسئلة، وحلقة GBNF بـ 3 خطوات للمهام)
    │   └── PythonCodeBlockParser.kt
    ├── core/
    │   ├── database/              # Room DB (الإصدار 4 مع الهجرات 1→2→3→4) وDataStore
    │   └── model/                 # نماذج البيانات والحالات والمرفقات ونتائج القياس
    ├── di/
    │   └── AppContainer.kt        # حقن التبعيات اليدوي
    ├── engine/
    │   ├── GgufInspector.kt       # فحص ترويسات GGUF وتقدير الذاكرة
    │   ├── LlamaEngineManager.kt  # إدارة الجلسة والبث وGBNF وقياس الأداء
    │   ├── LlamaJniBridge.kt      # تعريفات JNI
    │   ├── ModelImportManager.kt  # استيراد ملفات GGUF
    │   ├── PromptTemplateAdapter.kt
    │   └── ThinkTagStreamFilter.kt
    ├── security/
    │   └── PermissionGatekeeper.kt
    ├── service/
    │   └── ModelRuntimeService.kt # Foreground Service (dataSync)
    ├── skills/
    │   ├── SkillExecutor.kt       # تنفيذ المهارات مباشرة داخل مساحة العمل بمهلة 30 ثانية وتدقيق SQLite
    │   ├── SkillGbnfGenerator.kt  # توليد قواعد GBNF الديناميكية لاختيار مهارة مفعّلة أو الإنهاء
    │   ├── SkillMarkdownParser.kt # تحليل ملفات SKILL.md
    │   ├── SkillModels.kt
    │   └── SkillRepository.kt     # إدارة المهارات الست المدمجة والمستوردة
    ├── tools/
    │   ├── AttachmentIntakeManager.kt
    │   ├── PythonExecutionTool.kt
    │   ├── RestrictedShellTool.kt
    │   ├── ToolManager.kt
    │   └── WorkspaceFileTool.kt   # عمليات مساحة العمل المعزولة بما فيها editFile
    └── ui/
        ├── AgentEnvironmentViewModel.kt
        ├── components/            # القائمة الجانبية، تنسيق الردود، بطاقات المهارات والنشاط، الحوارات
        ├── navigation/
        ├── screens/               # Workspace, Models, Skills, Benchmark, ToolsSandbox, MemoryAndLogs, SecurityPolicy
        └── theme/                 # ألوان Material 3 الجديدة (فاتح #FAF9F6 وداكن #171717) + RTL + خطوط محلية
```

---

## التقنيات المستخدمة

| المكوّن | الإصدار / التفاصيل |
| --- | --- |
| اللغة والواجهة | Kotlin `2.4.21` • Jetpack Compose (BOM `2026.06.01`) • Material Design 3 (Light & Dark RTL) |
| البناء والأدوات | AGP `9.1.1` • Gradle • JDK 21 • `minSdk = 24` • `targetSdk / compileSdk = 37` |
| المحرك المحلي | `ggml-org/llama.cpp` عند المراجعة `2698071` (`qwen2` / `qwen35` / `qwen35moe` + GBNF + Benchmark) • NDK `28.2.13676358` • CMake `3.31.6` |
| المعمارية المستهدفة | `arm64-v8a` (`GGML_CPU_ALL_VARIANTS=ON`, `GGML_BACKEND_DL=ON`, مع `GGML_VULKAN` عند توفر أدوات الشيدرز) |
| بيئة Python | Chaquopy `17.2.0` • Python `3.11` |
| التخزين المحلي | Room `2.7.0` (Schema v4) • DataStore Preferences `1.1.7` |
| الصور والتسلسل | Coil Compose `2.7.0` • Kotlinx Serialization `1.8.0` |
| الاختبارات | JUnit `4.13.2` • Robolectric `4.16.1` • Kotlinx Coroutines Test `1.10.2` |

---

## قاعدة البيانات (Room)

يستخدم التطبيق قاعدة البيانات `ai_agent_environment.db` (الإصدار **4** مع هجرات `MIGRATION_1_2` و`MIGRATION_2_3` و`MIGRATION_3_4`) وتضم الجداول التالية:
- `models`: النماذج المستوردة ومعلومات المعمارية وحالة التوافق.
- `conversation_sessions`: المحادثات السابقة والمشروع المرتبط وملخص السياق.
- `chat_messages`: الرسائل، وسلاسل التفكير، والمرفقات (`attachmentsJson`)، والملفات الناتجة (`producedFilesJson`).
- `agent_memory`: الذاكرة طويلة المدى المصنّفة.
- `agent_task_runs`: سجل مهام الوكيل وخطوات التخطيط ونسب التقدم والأخطاء.
- `tool_audit_logs`: سجل تدقيق استدعاءات الأدوات والمهارات.
- `tool_permission_policies`: سياسات الأذونات للأدوات.
- `benchmark_results`: سجل نتائج قياس أداء النماذج على CPU وGPU للمقارنة والنسخ.

---

## البناء والاختبار

### المتطلبات الأساسية
- **JDK 21**
- **Python 3.11** متوفر في المسار `PATH` (مطلوب لـ Chaquopy)
- **Android SDK** (`platforms;android-37.0`, `platforms;android-36`, `build-tools;37.0.0`, `platform-tools`)
- **Android NDK** `28.2.13676358` و **CMake** `3.31.6`
- لتمكين تسريع **Vulkan GPU** أثناء البناء: توفّر `gcc`/`g++` و`ninja` على نظام المضيف (أو التراجع تلقائياً إلى CPU SIMD).
- اتصال بالإنترنت أثناء البناء الأول لجلب مصدر `llama.cpp` عند المراجعة المثبّتة `2698071151b050402ec2af3096b1c3669271e95a` (أو وضعه يدوياً داخل `app/src/main/cpp/llama.cpp`).

### الأوامر

```bash
# بناء حزمة APK التجريبية (arm64-v8a)
./gradlew :app:assembleDebug --console=plain

# تشغيل اختبارات الوحدة وRobolectric
./gradlew :app:testDebugUnitTest --console=plain
```

الناتج يُحفظ في:
```text
app/build/outputs/apk/debug/app-debug.apk
```

### التكامل المستمر (GitHub Actions)
يتضمّن المشروع ملف `.github/workflows/android-build.yml` الذي يقوم تلقائياً بـ:
1. إعداد JDK 21 وPython 3.11 وAndroid SDK (`android-37.0` و`android-36` و`build-tools;37.0.0` و`ndk;28.2.13676358` و`cmake;3.31.6`).
2. تثبيت `gcc` و`g++` و`ninja-build` لتمكين بناء شيدرز Vulkan (`libggml-vulkan.so`).
3. جلب مصدر `llama.cpp` المثبّت والتحقق من وجود ملفات `qwen35.cpp`.
4. بناء حزمة Debug APK والتحقق من تضمين مكتبات `arm64-v8a` المطلوبة داخل APK (`libllama_android.so`، `libllama.so`، `libggml.so`، `libggml-base.so`، `libggml-vulkan.so`، `libggml-cpu-*.so`، `libc++_shared.so`، `libpython3.11.so`، `libchaquopy_java.so`).
5. تشغيل اختبارات الوحدة وRobolectric.
6. رفع ملف APK كـ Artifact باسم `AI-Agent-Environment-debug-arm64-v8a`.

---

## الأمان والخصوصية
- لا يتطلب التطبيق الاتصال بالإنترنت أو أي مفاتيح API خارجية لتشغيل المحادثات أو المهارات أو Python أو قياس الأداء.
- لا يطلب التطبيق أذونات تخزين شاملة (`READ_EXTERNAL_STORAGE` / `READ_MEDIA_IMAGES`)؛ بل يعتمد على `PickVisualMedia` و`OpenDocument`.
- تبقى جميع ملفات المستخدم والمشاريع والمرفقات والنماذج والمهارات محلية داخل مساحة التطبيق المعزولة على الجهاز.
