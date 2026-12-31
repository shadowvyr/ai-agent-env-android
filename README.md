# AI Agent Environment

تطبيق أندرويد يعمل بالكامل محلياً (Offline 100%) كـ **وكيل ذكاء اصطناعي عام (General AI Agent)** مدعوم بمحرك الاستدلال المحلي `llama.cpp`، مع بيئة تنفيذ حقيقية للغة **Python 3.11** (عبر Chaquopy) وقاعدة بيانات **Room SQLite** ونظام صلاحيات وتدقيق أمني.

صُممت الواجهة باللغة العربية الكاملة (**RTL**) بأسلوب هادئ ومبسّط، مع تجربة استخدام موحّدة دون تبديل بين أوضاع «محادثة عادية» و«وكيل مستقل»؛ حيث يقرّر الوكيل تلقائياً ما إذا كان الطلب يحتاج إلى إجابة مباشرة أو إلى تخطيط وتنفيذ خطوات وأدوات حقيقية.

---

## المزايا الرئيسية

### 1. وكيل ذكاء اصطناعي عام وموحّد
- **مسار تفاعل واحد**: كل رسالة يرسلها المستخدم يعالجها `AgentOrchestrator`.
  - **الأسئلة المعرفية والنقاش البسيط**: يجيب مباشرة دون إنشاء خطط أو خطوات وهمية ودون إظهار لوحة نشاط فارغة.
  - **المهام العملية والبرمجية وتحليل البيانات**: يكتب كود Python 3.11 ويُشغّله تلقائياً داخل مساحة العمل المعزولة (عبر دوال مساعدة آمنة مثل `list_files` و`read_file` و`write_file` و`search_files` و`run_unit_tests`) بدلاً من استدعاء الأدوات بصيغة JSON، ويعالج الأخطاء ويعيد المحاولة ويتحقق من النتائج قبل إصدار الإجابة النهائية.
  - **أمان الحذف والتنفيذ**: يُحظر `subprocess` والمسارات الخارجية، وتُطلب موافقة المستخدم قبل أي عملية حذف ملفات داخل كود Python، مع الاحتفاظ بـ `ToolCallParser` للتوافق مع البيانات والاختبارات السابقة.
- **إخفاء وسوم التفكير (`<think>`)**: معالجة البث المباشر عبر `ThinkTagStreamFilter` لإخفاء وسوم التفكير الداخلي أثناء العرض مع الاحتفاظ بها داخل زر قابل للطي («عرض التفكير الداخلي»).
- **سجل نشاط قابل للفتح (`AgentActivityBottomSheet`)**: يظهر فقط عند وجود تخطيط أو تنفيذ أدوات فعلية، ويعرض الخطة، والأدوات المنفّذة، والمعاملات، والمخرجات، ونسبة التقدم المحسوبة فعلياً من الخطوات المنجزة.
- **معاينة الملفات الناتجة**: بطاقة منظّمة تعرض الملفات التي أُنشئت أو عُدّلت أثناء المهمة، مع إمكانية فتحها ومعاينتها وتعديلها وتشغيل ملفات Python مباشرة أو الانتقال بها إلى محرر الأكواد.

### 2. إدارة وتشغيل نماذج GGUF محلياً
- **استيراد وفحص شامل (`GgufInspector`)**: قراءة ترويسة ملفات GGUF، والتعرّف على المعمارية (بما في ذلك `qwen35` و`qwen35moe` بطبقات Gated DeltaNet)، ونوع التكميم، وقالب المحادثة، وتقدير استهلاك الذاكرة وفق السياق الفعلي.
- **عدم إعلان التوافق قبل الاختبار**: تبقى النماذج في حالة `PENDING_VERIFICATION` حتى ينجح اختبار التحميل والتوليد الفعلي عبر `llama.cpp`.
- **تحسينات الأداء على الهواتف**:
  - سياق افتراضي مضبوط للهاتف (`2048` / `4096`) مع سقف تشغيل منضبط بدلاً من `131072`.
  - التحكم بعدد الخيوط (CPU Threads) بما يناسب أنوية المعالج.
  - دعم **Flash Attention** وضغط **KV Cache (Q8)** وتقدير RAM المباشر.
  - عرض سرعة التوليد (`tok/s`) واستهلاك RAM في الشريط العلوي بشكل غير مزعج.
  - تجميع متغيرات ARM64 CPU SIMD ديناميكياً (`DOTPROD` / `FP16` / `I8MM` / `SVE2`) عبر `GGML_CPU_ALL_VARIANTS=ON`.
  - ملاحظة: تسريع **Vulkan GPU (`GGML_VULKAN`)** معطّل حالياً افتراضياً ما لم يُبنَ في بيئة توفّر `glslc` ومترجم Host C++ وأدوات شيدرز Vulkan.
- **إدارة دورة الحياة والخدمة الأمامية**:
  - الاحتفاظ بجلسة النموذج محمّلة عند التنقّل بين المحادثات.
  - تشغيل الخدمة الأمامية `ModelRuntimeService` (`foregroundServiceType="dataSync"`) مع إشعار دائم يتضمن زر إيقاف وتحرير الذاكرة.
  - مراقبة ضغط الذاكرة (`ComponentCallbacks2`) للتعامل الآمن مع حالات انخفاض RAM.

### 3. الأدوات الحقيقية وبيئة العمل المعزولة
جميع الأدوات تعمل فعلياً داخل نطاق مساحة العمل المعزولة (`agent_workspace/`):
- **إدارة المشاريع والملفات (`WorkspaceFileTool`)**: إنشاء وتبديل وحذف المشاريع، وإنشاء المجلدات، وقراءة وكتابة وحذف الملفات، والبحث داخل ملفات المشروع (`project_search`) مع منع الخروج عن المسار (`Directory Traversal`).
- **تنفيذ Python 3.11 (`PythonExecutionTool` / Chaquopy)**: تشغيل سكربتات Python فعلياً داخل التطبيق، وتشغيل اختبارات الوحدات (`unittest`) عبر أداة `test_run`.
- **الطرفية المقيّدة (`RestrictedShellTool`)**: أوامر آمنة ومسموح بها فقط داخل مساحة العمل (`pwd`, `ls`, `cat`, `head`, `tail`, `wc`, `grep`, `mkdir`, `touch`, `cp`, `mv`, `rm`, `stat`).
- **إرفاق الصور والملفات (`AttachmentIntakeManager`)**:
  - اختيار الصور عبر منتقي الصور النظامي (`PickVisualMedia`) دون طلب أذونات تخزين واسعة.
  - اختيار الملفات والشيفرات عبر Storage Access Framework (`OpenDocument`).
  - نسخ المرفقات إلى `attachments/` داخل المشروع مع استخراج معاينة نصية للملفات النصية وأبعاد الصور.
- **الذاكرة طويلة المدى (`Room SQLite`)**: حفظ واسترجاع الحقائق والتفضيلات وملاحظات المشاريع، مع ملخص متدحرج لسياق المحادثة (`contextSummary`).
- **الأمان والصلاحيات (`PermissionGatekeeper`)**: تصنيف المخاطر (`LOW` / `MEDIUM` / `HIGH`)، وحوار موافقة تفاعلي (سماح لمرة / سماح للجلسة / رفض)، وسياسات لكل أداة، وسجل تدقيق كامل محفوظ في SQLite.

### 4. تجربة الواجهة والتنقّل
- **شاشة رئيسية نظيفة**: ترحيب مبسّط، مقترحات جاهزة للبدء، ومربع إدخال عائم يدعم النصوص والمرفقات.
- **قائمة جانبية منظّمة**: 3 تبويبات للمحادثات السابقة، والمشاريع، وسجل المهام، بالإضافة إلى روابط الوصول السريع إلى مكتبة النماذج، ومحرر المشاريع والأدوات، والذاكرة وسجل التدقيق، والإعدادات والأمان.
- **التكيّف مع الشاشات**: دعم `enableEdgeToEdge()` و`WindowInsets.safeDrawing` و`imePadding()`، وقائمة جانبية دائمة على الشاشات العريضة (`>= 920.dp`).

---

## البنية المعمارية للمشروع

```text
app/src/main/
├── cpp/
│   ├── CMakeLists.txt           # إعداد بناء llama.cpp (2698071) مع متغيرات ARM64 SIMD
│   └── llama_android_jni.cpp    # جسر JNI بين Kotlin وllama.cpp
├── python/
│   └── agent_runner.py          # مشغّل Python 3.11 وunittest عبر Chaquopy
└── java/com/example/
    ├── AiAgentApplication.kt    # AppContainer ومراقبة ضغط الذاكرة
    ├── MainActivity.kt          # الهيكل الرئيسي وNavigation Compose وTopAppBar
    ├── agent/
    │   ├── AgentOrchestrator.kt    # الوكيل العام الموحّد وحلقة التنفيذ التلقائي بـ Python
    │   └── PythonCodeBlockParser.kt# استخراج كتل Python وفحص الأمان وطلب موافقة الحذف
    ├── core/
    │   ├── database/            # Room DB (الإصدار 3 مع الهجرات 1→2→3) وDataStore
    │   └── model/               # نماذج البيانات والحالات والمرفقات
    ├── di/
    │   └── AppContainer.kt      # حقن التبعيات اليدوي
    ├── engine/
    │   ├── GgufInspector.kt     # فحص ترويسات GGUF وتقدير الذاكرة
    │   ├── LlamaEngineManager.kt# إدارة تحميل النموذج والبث والإيقاف
    │   ├── ModelImportManager.kt# استيراد ملفات GGUF
    │   ├── PromptTemplateAdapter.kt
    │   └── ThinkTagStreamFilter.kt
    ├── security/
    │   └── PermissionGatekeeper.kt
    ├── service/
    │   └── ModelRuntimeService.kt # Foreground Service (dataSync)
    ├── tools/
    │   ├── AttachmentIntakeManager.kt
    │   ├── PythonExecutionTool.kt
    │   ├── RestrictedShellTool.kt
    │   ├── ToolManager.kt
    │   └── WorkspaceFileTool.kt
    └── ui/
        ├── AgentEnvironmentViewModel.kt
        ├── components/          # القائمة الجانبية، شريط ولوحة النشاط، معاينة الملفات، الحوارات
        ├── navigation/
        ├── screens/             # Workspace, Models, ToolsSandbox, MemoryAndLogs, SecurityPolicy
        └── theme/               # ألوان وتنسيق Material 3 + RTL + خطوط محلية
```

---

## التقنيات المستخدمة

| المكوّن | الإصدار / التفاصيل |
| --- | --- |
| اللغة والواجهة | Kotlin `2.4.21` • Jetpack Compose (BOM `2026.06.01`) • Material Design 3 |
| البناء والأدوات | AGP `9.1.1` • Gradle • JDK 21 • `minSdk = 24` • `targetSdk / compileSdk = 37` |
| المحرك المحلي | `ggml-org/llama.cpp` عند المراجعة `2698071` (`qwen35` / `qwen35moe`) • NDK `28.2.13676358` • CMake `3.31.6` |
| المعمارية المستهدفة | `arm64-v8a` (`GGML_CPU_ALL_VARIANTS=ON`, `GGML_BACKEND_DL=ON`) |
| بيئة Python | Chaquopy `17.2.0` • Python `3.11` |
| التخزين المحلي | Room `2.7.0` (Schema v3) • DataStore Preferences `1.1.7` |
| الصور والتسلسل | Coil Compose `2.7.0` • Kotlinx Serialization `1.8.0` |
| الاختبارات | JUnit `4.13.2` • Robolectric `4.16.1` • Kotlinx Coroutines Test `1.10.2` |

---

## قاعدة البيانات (Room)

يستخدم التطبيق قاعدة البيانات `ai_agent_environment.db` (الإصدار **3** مع هجرات `MIGRATION_1_2` و`MIGRATION_2_3`) وتضم الجداول التالية:
- `models`: النماذج المستوردة ومعلومات المعمارية وحالة التوافق.
- `conversation_sessions`: المحادثات السابقة والمشروع المرتبط وملخص السياق.
- `chat_messages`: الرسائل، وسلاسل التفكير، والمرفقات (`attachmentsJson`)، والملفات الناتجة (`producedFilesJson`).
- `agent_memory`: الذاكرة طويلة المدى المصنّفة.
- `agent_task_runs`: سجل مهام الوكيل وخطوات التخطيط ونسب التقدم والأخطاء.
- `tool_audit_logs`: سجل تدقيق جميع استدعاءات الأدوات وقرارات الصلاحيات.
- `tool_permission_policies`: سياسات الأذونات لكل أداة.

---

## البناء والاختبار

### المتطلبات الأساسية
- **JDK 21**
- **Python 3.11** متوفر في المسار `PATH` (مطلوب لـ Chaquopy)
- **Android SDK** (`platforms;android-37.0`, `platforms;android-36`, `build-tools;37.0.0`, `platform-tools`)
- **Android NDK** `28.2.13676358` و **CMake** `3.31.6`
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
1. إعداد JDK 21 وPython 3.11 وAndroid SDK (`packages: platform-tools` مع تثبيت `android-37.0` و`android-36` و`build-tools;37.0.0` و`ndk;28.2.13676358` و`cmake;3.31.6`).
2. جلب مصدر `llama.cpp` المثبّت والتحقق من وجود ملفات `qwen35.cpp`.
3. بناء حزمة Debug APK والتحقق من تضمين مكتبات `arm64-v8a` المطلوبة داخل APK (`libllama_android.so`، `libllama.so`، `libggml*.so`، `libc++_shared.so`، `libpython3.11.so`، `libchaquopy_java.so`).
4. تشغيل اختبارات الوحدة وRobolectric.
5. رفع ملف APK كـ Artifact باسم `AI-Agent-Environment-debug-arm64-v8a`.

---

## الأمان والخصوصية
- لا يتطلب التطبيق الاتصال بالإنترنت أو أي مفاتيح API خارجية لتشغيل المحادثات أو الوكيل أو Python.
- لا يطلب التطبيق أذونات تخزين شاملة (`READ_EXTERNAL_STORAGE` / `READ_MEDIA_IMAGES`)؛ بل يعتمد على `PickVisualMedia` و`OpenDocument`.
- تبقى جميع ملفات المستخدم والمشاريع والمرفقات والنماذج محلية داخل مساحة التطبيق المعزولة على الجهاز.
