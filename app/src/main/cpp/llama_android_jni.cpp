#include <jni.h>
#include <android/log.h>
#include <unistd.h>
#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>
#include "ggml-backend.h"
#include "llama.h"
#include "llama-arch.h"

#ifndef LLAMA_ANDROID_REV
#define LLAMA_ANDROID_REV "2698071"
#endif

#define LOG_TAG "LlamaAndroidJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_backend_mutex;
int g_active_sessions = 0;
bool g_log_registered = false;
bool g_backends_loaded = false;
std::string g_native_lib_dir;
std::string g_last_error;
std::string g_last_llama_log;

struct LlamaSessionContext {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    int32_t context_tokens = 4096;
    int32_t thread_count = 4;
    bool flash_attn_active = false;
    bool kv_q8_active = false;
    int32_t gpu_layers_active = 0;
    std::string gpu_device_name;
    std::vector<llama_token> cached_tokens;
    std::atomic<bool> abort_requested{false};
};

void llamaAndroidLogCallback(enum ggml_log_level level, const char *text, void *) {
    if (!text) return;
    std::string msg(text);
    while (!msg.empty() && (msg.back() == '\n' || msg.back() == '\r')) {
        msg.pop_back();
    }
    if (msg.empty()) return;

    if (level == GGML_LOG_LEVEL_ERROR) {
        LOGE("%s", msg.c_str());
        std::lock_guard<std::mutex> lock(g_backend_mutex);
        g_last_llama_log = msg;
    } else if (level == GGML_LOG_LEVEL_WARN) {
        LOGW("%s", msg.c_str());
    } else if (level == GGML_LOG_LEVEL_INFO) {
        LOGI("%s", msg.c_str());
    }
}

std::string findUsableGpuDeviceName() {
    const size_t count = ggml_backend_dev_count();
    for (size_t i = 0; i < count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        const auto type = ggml_backend_dev_type(dev);
        if (type == GGML_BACKEND_DEVICE_TYPE_GPU || type == GGML_BACKEND_DEVICE_TYPE_IGPU) {
            const char *name = ggml_backend_dev_name(dev);
            const char *desc = ggml_backend_dev_description(dev);
            std::string label(name ? name : "GPU");
            if (desc && desc[0] != '\0') { label += " ("; label += desc; label += ")"; }
            return label;
        }
    }
    return "";
}

void ensureLogRegisteredLocked() {
    if (!g_log_registered) {
        llama_log_set(llamaAndroidLogCallback, nullptr);
        g_log_registered = true;
    }
}

void ensureBackendsInitializedLocked() {
    ensureLogRegisteredLocked();
    if (!g_backends_loaded) {
        if (!g_native_lib_dir.empty()) {
            ggml_backend_load_all_from_path(g_native_lib_dir.c_str());
            LOGI("Loaded dynamic ggml backends from: %s (devices=%zu)", g_native_lib_dir.c_str(), ggml_backend_dev_count());
        } else {
            ggml_backend_load_all();
        }
        g_backends_loaded = true;
    }
    if (g_active_sessions == 0) {
        llama_backend_init();
    }
}

void setLastError(const std::string &err) {
    std::lock_guard<std::mutex> lock(g_backend_mutex);
    g_last_error = err;
}

std::string consumeLastLlamaLog() {
    std::lock_guard<std::mutex> lock(g_backend_mutex);
    return g_last_llama_log;
}

long readProcessRssMbInternal() {
    FILE *fp = std::fopen("/proc/self/status", "r");
    if (fp) {
        char line[256];
        while (std::fgets(line, sizeof(line), fp)) {
            unsigned long kb = 0;
            if (std::sscanf(line, "VmRSS: %lu kB", &kb) == 1) {
                std::fclose(fp);
                return static_cast<long>(kb / 1024UL);
            }
        }
        std::fclose(fp);
    }
    FILE *statm = std::fopen("/proc/self/statm", "r");
    if (statm) {
        unsigned long sizePages = 0;
        unsigned long residentPages = 0;
        if (std::fscanf(statm, "%lu %lu", &sizePages, &residentPages) == 2) {
            std::fclose(statm);
            const long pageSize = sysconf(_SC_PAGESIZE);
            return static_cast<long>((static_cast<uint64_t>(residentPages) * static_cast<uint64_t>(pageSize)) / (1024ULL * 1024ULL));
        }
        std::fclose(statm);
    }
    return 0L;
}

// Returns the byte length of the longest valid complete UTF-8 prefix.
size_t validUtf8PrefixLen(const std::string &buf) {
    size_t i = 0;
    const size_t n = buf.size();
    while (i < n) {
        unsigned char c = static_cast<unsigned char>(buf[i]);
        size_t charLen = 0;
        if ((c & 0x80) == 0x00) charLen = 1;
        else if ((c & 0xE0) == 0xC0) charLen = 2;
        else if ((c & 0xF0) == 0xE0) charLen = 3;
        else if ((c & 0xF8) == 0xF0) charLen = 4;
        else {
            i++;
            continue;
        }
        if (i + charLen > n) {
            break;
        }
        i += charLen;
    }
    return i;
}

bool containsWordBoundary(const std::string &chunk) {
    for (unsigned char ch : chunk) {
        if (ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t' ||
            ch == '.' || ch == ',' || ch == '!' || ch == '?' || ch == ':') {
            return true;
        }
    }
    return false;
}

size_t findStopIndex(const std::string &text, const std::vector<std::string> &stops, size_t &matchedLen) {
    size_t bestPos = std::string::npos;
    matchedLen = 0;
    for (const auto &stop : stops) {
        if (stop.empty()) continue;
        size_t pos = text.find(stop);
        if (pos != std::string::npos && (bestPos == std::string::npos || pos < bestPos)) {
            bestPos = pos;
            matchedLen = stop.size();
        }
    }
    return bestPos;
}

size_t maxStopLength(const std::vector<std::string> &stops) {
    size_t m = 0;
    for (const auto &s : stops) {
        if (s.size() > m) m = s.size();
    }
    return m;
}
} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_example_engine_LlamaJniBridge_nativeInitBackends(
    JNIEnv *env,
    jclass,
    jstring nativeLibDir
) {
    std::string dirStr;
    if (nativeLibDir) {
        const char *chars = env->GetStringUTFChars(nativeLibDir, nullptr);
        if (chars) {
            dirStr.assign(chars);
            env->ReleaseStringUTFChars(nativeLibDir, chars);
        }
    }
    std::lock_guard<std::mutex> lock(g_backend_mutex);
    if (!dirStr.empty()) {
        g_native_lib_dir = dirStr;
    }
    ensureBackendsInitializedLocked();
}

JNIEXPORT jboolean JNICALL
Java_com_example_engine_LlamaJniBridge_nativeSupportsGpuOffload(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(g_backend_mutex);
    ensureBackendsInitializedLocked();
    return llama_supports_gpu_offload() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_com_example_engine_LlamaJniBridge_nativeGetProcessRssMb(JNIEnv *, jclass) {
    return static_cast<jlong>(readProcessRssMbInternal());
}

JNIEXPORT jstring JNICALL
Java_com_example_engine_LlamaJniBridge_nativeBackendInfo(JNIEnv *env, jclass) {
    std::lock_guard<std::mutex> lock(g_backend_mutex);
    ensureBackendsInitializedLocked();

    std::string devicesSummary;
    const size_t devCount = ggml_backend_dev_count();
    for (size_t i = 0; i < devCount; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        const char *name = ggml_backend_dev_name(dev);
        const char *desc = ggml_backend_dev_description(dev);
        if (!devicesSummary.empty()) devicesSummary += ", ";
        devicesSummary += (name ? name : "dev");
        const auto dtype = ggml_backend_dev_type(dev);
        devicesSummary += " [";
        devicesSummary += (dtype == GGML_BACKEND_DEVICE_TYPE_GPU || dtype == GGML_BACKEND_DEVICE_TYPE_IGPU) ? "GPU" : "CPU";
        devicesSummary += "]";
        if (desc && desc[0] != '\0') {
            devicesSummary += " (";
            devicesSummary += desc;
            devicesSummary += ")";
        }
    }
    const bool gpuOffload = llama_supports_gpu_offload();
    const char *sysInfo = llama_print_system_info();
    std::string combined = std::string("llama.cpp rev ") + LLAMA_ANDROID_REV +
        " | Backends: " + (devicesSummary.empty() ? "CPU" : devicesSummary) +
        " | GPU/Vulkan: " + (gpuOffload ? "متاح ومفعّل" : "غير مدمج (CPU SIMD مفعّل)") +
        " | " + (sysInfo ? sysInfo : "");
    return env->NewStringUTF(combined.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_example_engine_LlamaJniBridge_nativeIsArchitectureSupported(
    JNIEnv *env,
    jclass,
    jstring architecture
) {
    if (!architecture) return JNI_FALSE;
    const char *archChars = env->GetStringUTFChars(architecture, nullptr);
    if (!archChars) return JNI_FALSE;
    std::string archStr(archChars);
    env->ReleaseStringUTFChars(architecture, archChars);

    std::transform(archStr.begin(), archStr.end(), archStr.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    const llm_arch arch = llm_arch_from_string(archStr);
    return (arch != LLM_ARCH_UNKNOWN) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jobjectArray JNICALL
Java_com_example_engine_LlamaJniBridge_nativeGetSupportedArchitectures(JNIEnv *env, jclass) {
    const auto allArchs = llm_arch_all();
    std::vector<std::string> names;
    names.reserve(allArchs.size());
    for (const auto arch : allArchs) {
        const char *name = llm_arch_name(arch);
        if (name && name[0] != '\0' && std::strcmp(name, "unknown") != 0) {
            names.emplace_back(name);
        }
    }
    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray result = env->NewObjectArray(static_cast<jsize>(names.size()), stringClass, nullptr);
    for (jsize i = 0; i < static_cast<jsize>(names.size()); ++i) {
        jstring s = env->NewStringUTF(names[i].c_str());
        env->SetObjectArrayElement(result, i, s);
        env->DeleteLocalRef(s);
    }
    return result;
}

JNIEXPORT jstring JNICALL
Java_com_example_engine_LlamaJniBridge_nativeGetLastError(JNIEnv *env, jclass) {
    std::lock_guard<std::mutex> lock(g_backend_mutex);
    return env->NewStringUTF(g_last_error.c_str());
}

JNIEXPORT jlong JNICALL
Java_com_example_engine_LlamaJniBridge_nativeLoadModel(
    JNIEnv *env,
    jclass,
    jstring modelPath,
    jint contextTokens,
    jint threadCount,
    jboolean useMmap,
    jboolean flashAttention,
    jboolean kvCacheQ8,
    jint gpuLayers
) {
    const char *pathChars = env->GetStringUTFChars(modelPath, nullptr);
    if (!pathChars) {
        setLastError("تعذر قراءة مسار ملف النموذج من الذاكرة.");
        return 0L;
    }
    std::string pathStr(pathChars);
    env->ReleaseStringUTFChars(modelPath, pathChars);

    {
        std::lock_guard<std::mutex> lock(g_backend_mutex);
        ensureBackendsInitializedLocked();
        g_last_error.clear();
        g_last_llama_log.clear();
    }

    auto mparams = llama_model_default_params();
    mparams.load_mode = (useMmap == JNI_TRUE) ? LLAMA_LOAD_MODE_MMAP : LLAMA_LOAD_MODE_NONE;
    const int32_t requestedGpuLayers = gpuLayers < 0 ? 0 : (gpuLayers > 999 ? 999 : gpuLayers);
    const std::string gpuDeviceName = findUsableGpuDeviceName();
    const bool wantGpu = requestedGpuLayers > 0 && llama_supports_gpu_offload() && !gpuDeviceName.empty();
    int32_t effectiveGpuLayers = wantGpu ? requestedGpuLayers : 0;
    mparams.n_gpu_layers = effectiveGpuLayers;

    llama_model *model = llama_model_load_from_file(pathStr.c_str(), mparams);
    if (!model && effectiveGpuLayers > 0) {
        // Some Mali/Adreno drivers fail during GPU buffer allocation at load
        // time. Fall back to CPU instead of failing the whole load.
        LOGW("GPU model load failed (layers=%d, device=%s); retrying on CPU", effectiveGpuLayers, gpuDeviceName.c_str());
        mparams.n_gpu_layers = 0;
        model = llama_model_load_from_file(pathStr.c_str(), mparams);
        if (model) {
            // Record that we fell back so the UI can show CPU honestly.
            effectiveGpuLayers = 0;
        }
    }
    if (!model) {
        std::string nativeDiag = consumeLastLlamaLog();
        LOGE("Failed to load GGUF model at %s (%s)", pathStr.c_str(), nativeDiag.c_str());
        std::string userMsg = "فشل تحميل ملف GGUF في llama.cpp: تأكد من سلامة التنسورات وتوفر RAM كافية.";
        if (!nativeDiag.empty()) {
            userMsg += " [" + nativeDiag + "]";
        }
        setLastError(userMsg);
        return 0L;
    }

    auto *session = new LlamaSessionContext();

    auto cparams = llama_context_default_params();
    const int32_t clampedCtx = contextTokens < 256 ? 256 : (contextTokens > 8192 ? 8192 : contextTokens);
    const int32_t clampedThreads = threadCount < 1 ? 1 : (threadCount > 16 ? 16 : threadCount);
    // n_batch/n_ubatch were capped at 512, forcing the ~800-1500 token system
    // prompt + history to be prefilled in many small sequential chunks.
    // 2048 lets a single decode pass process the whole prompt (much faster TTFT),
    // at the cost of a modest, bounded compute-buffer bump.
    const uint32_t batchCap = static_cast<uint32_t>(clampedCtx < 2048 ? clampedCtx : 2048);
    cparams.n_ctx = static_cast<uint32_t>(clampedCtx);
    cparams.n_batch = batchCap;
    cparams.n_ubatch = batchCap;
    cparams.n_threads = clampedThreads;
    cparams.n_threads_batch = clampedThreads;

    const bool wantFa = (flashAttention == JNI_TRUE);
    const bool wantKvQ8 = (kvCacheQ8 == JNI_TRUE);
    cparams.flash_attn_type = wantFa ? LLAMA_FLASH_ATTN_TYPE_ENABLED : LLAMA_FLASH_ATTN_TYPE_DISABLED;
    cparams.type_k = wantKvQ8 ? GGML_TYPE_Q8_0 : GGML_TYPE_F16;
    // Quantized V cache requires Flash Attention in llama.cpp
    cparams.type_v = (wantKvQ8 && wantFa) ? GGML_TYPE_Q8_0 : GGML_TYPE_F16;

    cparams.abort_callback = [](void *data) -> bool {
        auto *s = reinterpret_cast<LlamaSessionContext *>(data);
        return s != nullptr && s->abort_requested.load();
    };
    cparams.abort_callback_data = session;

    bool activeFa = wantFa;
    bool activeKvQ8 = wantKvQ8 && (cparams.type_k == GGML_TYPE_Q8_0);
    llama_context *ctx = llama_init_from_model(model, cparams);
    if (!ctx && (wantFa || wantKvQ8)) {
        LOGW("Retrying llama_init_from_model with fallback F16 KV / AUTO Flash Attention");
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
        cparams.type_k = GGML_TYPE_F16;
        cparams.type_v = GGML_TYPE_F16;
        activeFa = false;
        activeKvQ8 = false;
        ctx = llama_init_from_model(model, cparams);
    }

    if (!ctx) {
        std::string nativeDiag = consumeLastLlamaLog();
        LOGE("Failed to allocate llama_context (n_ctx=%d): %s", clampedCtx, nativeDiag.c_str());
        delete session;
        llama_model_free(model);
        std::string userMsg = "تعذر حجز ذاكرة السياق (KV/Hybrid Cache) للحجم المطلوب؛ جرّب تقليل n_ctx أو إغلاق تطبيقات أخرى.";
        if (!nativeDiag.empty()) {
            userMsg += " [" + nativeDiag + "]";
        }
        setLastError(userMsg);
        return 0L;
    }

    session->model = model;
    session->ctx = ctx;
    session->vocab = llama_model_get_vocab(model);
    session->context_tokens = static_cast<int32_t>(llama_n_ctx(ctx));
    session->thread_count = clampedThreads;
    session->flash_attn_active = activeFa;
    session->kv_q8_active = activeKvQ8;
    session->gpu_layers_active = effectiveGpuLayers;
    session->gpu_device_name = (effectiveGpuLayers > 0) ? gpuDeviceName : std::string();

    {
        std::lock_guard<std::mutex> lock(g_backend_mutex);
        g_active_sessions++;
    }

    LOGI(
        "Loaded GGUF (n_ctx=%d, n_batch=%u, threads=%d, fa=%d, kv_q8=%d, gpu_layers=%d, gpu_device=%s, model_mb=%llu, state_mb=%llu, rss_mb=%ld)",
        session->context_tokens,
        llama_n_batch(ctx),
        clampedThreads,
        activeFa ? 1 : 0,
        activeKvQ8 ? 1 : 0,
        session->gpu_layers_active,
        session->gpu_device_name.empty() ? "-" : session->gpu_device_name.c_str(),
        static_cast<unsigned long long>(llama_model_size(model) / (1024ULL * 1024ULL)),
        static_cast<unsigned long long>(llama_state_get_size(ctx) / (1024ULL * 1024ULL)),
        readProcessRssMbInternal()
    );
    return reinterpret_cast<jlong>(session);
}

JNIEXPORT jint JNICALL
Java_com_example_engine_LlamaJniBridge_nativeGetContextLength(JNIEnv *, jclass, jlong handle) {
    auto *session = reinterpret_cast<LlamaSessionContext *>(handle);
    if (!session || !session->ctx) return 0;
    return static_cast<jint>(llama_n_ctx(session->ctx));
}

JNIEXPORT jboolean JNICALL
Java_com_example_engine_LlamaJniBridge_nativeIsFlashAttentionActive(JNIEnv *, jclass, jlong handle) {
    auto *session = reinterpret_cast<LlamaSessionContext *>(handle);
    return (session && session->flash_attn_active) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_example_engine_LlamaJniBridge_nativeIsKvCacheQuantized(JNIEnv *, jclass, jlong handle) {
    auto *session = reinterpret_cast<LlamaSessionContext *>(handle);
    return (session && session->kv_q8_active) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_com_example_engine_LlamaJniBridge_nativeGetModelMemoryFootprintMb(JNIEnv *, jclass, jlong handle) {
    auto *session = reinterpret_cast<LlamaSessionContext *>(handle);
    if (!session || !session->model || !session->ctx) return 0L;
    const uint64_t totalBytes = llama_model_size(session->model) + static_cast<uint64_t>(llama_state_get_size(session->ctx));
    const long rssMb = readProcessRssMbInternal();
    const long modelPlusStateMb = static_cast<long>((totalBytes / (1024ULL * 1024ULL)) + 96ULL);
    return static_cast<jlong>(rssMb > modelPlusStateMb ? rssMb : modelPlusStateMb);
}

JNIEXPORT jint JNICALL
Java_com_example_engine_LlamaJniBridge_nativeGetActiveGpuLayers(JNIEnv *, jclass, jlong handle) {
    auto *session = reinterpret_cast<LlamaSessionContext *>(handle);
    return session ? static_cast<jint>(session->gpu_layers_active) : 0;
}

JNIEXPORT jstring JNICALL
Java_com_example_engine_LlamaJniBridge_nativeGetActiveGpuDevice(JNIEnv *env, jclass, jlong handle) {
    auto *session = reinterpret_cast<LlamaSessionContext *>(handle);
    const char *name = (session && !session->gpu_device_name.empty()) ? session->gpu_device_name.c_str() : "";
    return env->NewStringUTF(name);
}

namespace {
void runCompletionWithGrammarInternal(
    JNIEnv *env,
    jlong handle,
    jstring formattedPrompt,
    jobjectArray stopTokens,
    jfloat temperature,
    jint maxTokens,
    jstring grammarStrObj,
    jstring grammarRootObj,
    jobject callback
) {
    auto *session = reinterpret_cast<LlamaSessionContext *>(handle);
    if (!session || !session->ctx || !session->vocab) {
        return;
    }

    session->abort_requested.store(false);
    {
        std::lock_guard<std::mutex> lock(g_backend_mutex);
        g_last_llama_log.clear();
    }

    jclass cbClass = env->GetObjectClass(callback);
    jmethodID onTokenMethod = env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;)V");
    jmethodID onProgressMethod = env->GetMethodID(cbClass, "onProgress", "(IFJ)V");
    jmethodID onCompletedMethod = env->GetMethodID(cbClass, "onCompleted", "(IF)V");
    jmethodID onErrorMethod = env->GetMethodID(cbClass, "onError", "(Ljava/lang/String;)V");

    auto emitError = [&](const std::string &msg) {
        session->cached_tokens.clear();
        setLastError(msg);
        jstring err = env->NewStringUTF(msg.c_str());
        env->CallVoidMethod(callback, onErrorMethod, err);
        env->DeleteLocalRef(err);
    };

    const char *promptChars = env->GetStringUTFChars(formattedPrompt, nullptr);
    std::string promptStr(promptChars ? promptChars : "");
    if (promptChars) env->ReleaseStringUTFChars(formattedPrompt, promptChars);

    std::string grammarStr;
    if (grammarStrObj) {
        const char *gChars = env->GetStringUTFChars(grammarStrObj, nullptr);
        if (gChars) {
            grammarStr.assign(gChars);
            env->ReleaseStringUTFChars(grammarStrObj, gChars);
        }
    }

    std::string grammarRoot = "root";
    if (grammarRootObj) {
        const char *rChars = env->GetStringUTFChars(grammarRootObj, nullptr);
        if (rChars && rChars[0] != '\0') {
            grammarRoot.assign(rChars);
        }
        if (rChars) env->ReleaseStringUTFChars(grammarRootObj, rChars);
    }

    std::vector<std::string> stops;
    jsize stopLen = stopTokens ? env->GetArrayLength(stopTokens) : 0;
    for (jsize i = 0; i < stopLen; ++i) {
        auto jStop = static_cast<jstring>(env->GetObjectArrayElement(stopTokens, i));
        if (jStop) {
            const char *s = env->GetStringUTFChars(jStop, nullptr);
            if (s) {
                stops.emplace_back(s);
                env->ReleaseStringUTFChars(jStop, s);
            }
            env->DeleteLocalRef(jStop);
        }
    }

    const int32_t nPromptTokens = -llama_tokenize(
        session->vocab,
        promptStr.c_str(),
        static_cast<int32_t>(promptStr.size()),
        nullptr,
        0,
        true,
        true
    );
    if (nPromptTokens <= 0) {
        emitError("تعذر تقسيم النص إلى رموز (Tokenization failed).");
        return;
    }

    const int32_t ctxLimit = static_cast<int32_t>(llama_n_ctx(session->ctx));
    if (nPromptTokens >= ctxLimit) {
        emitError("طول المحادثة يتجاوز نافذة السياق المحددة (n_ctx). ابدأ جلسة جديدة أو ارفع n_ctx.");
        return;
    }

    std::vector<llama_token> tokens(nPromptTokens);
    const int32_t tokenized = llama_tokenize(
        session->vocab,
        promptStr.c_str(),
        static_cast<int32_t>(promptStr.size()),
        tokens.data(),
        static_cast<int32_t>(tokens.size()),
        true,
        true
    );
    if (tokenized <= 0) {
        emitError("فشل تحويل الموجه إلى رموز.");
        return;
    }
    tokens.resize(static_cast<size_t>(tokenized));

    size_t commonPrefix = 0;
    const size_t minLen = std::min(session->cached_tokens.size(), tokens.size());
    while (commonPrefix < minLen && session->cached_tokens[commonPrefix] == tokens[commonPrefix]) {
        commonPrefix++;
    }
    if (commonPrefix >= tokens.size() && commonPrefix > 0) {
        commonPrefix = tokens.size() - 1;
    }

    llama_memory_t mem = llama_get_memory(session->ctx);
    bool prefixReused = false;
    if (commonPrefix > 0) {
        if (llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(commonPrefix), -1)) {
            prefixReused = true;
        }
    }
    if (!prefixReused) {
        llama_memory_clear(mem, true);
        commonPrefix = 0;
    }

    llama_batch_ext *batch = llama_batch_ext_init(session->ctx);
    if (!batch) {
        emitError("تعذر تهيئة مخزن المعالجة (llama_batch_ext_init).");
        return;
    }

    const int32_t batchSize = static_cast<int32_t>(llama_n_batch(session->ctx));
    llama_pos curPos = static_cast<llama_pos>(commonPrefix);

    for (int32_t offset = static_cast<int32_t>(commonPrefix); offset < tokenized; offset += batchSize) {
        if (session->abort_requested.load()) {
            session->cached_tokens.clear();
            llama_batch_ext_free(batch);
            env->CallVoidMethod(callback, onCompletedMethod, 0, 0.0f);
            return;
        }
        int32_t chunk = tokenized - offset;
        if (chunk > batchSize) chunk = batchSize;
        llama_batch_ext_clear(batch);
        for (int32_t j = 0; j < chunk; ++j) {
            int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[offset + j]);
            llama_pos pos = curPos++;
            llama_batch_ext_set_pos(batch, idx, &pos);
            bool isLastPromptToken = (offset + j == tokenized - 1);
            llama_batch_ext_set_output_logits(batch, idx, isLastPromptToken);
        }
        int32_t decodeRes = llama_process(session->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (decodeRes != 0) {
            llama_batch_ext_free(batch);
            if (decodeRes == 2 || session->abort_requested.load()) {
                session->cached_tokens.clear();
                env->CallVoidMethod(callback, onCompletedMethod, 0, 0.0f);
            } else {
                std::string diag = consumeLastLlamaLog();
                std::string msg = "فشل فك ترميز الموجه داخل llama.cpp (رمز " + std::to_string(decodeRes) + ").";
                if (!diag.empty()) msg += " [" + diag + "]";
                emitError(msg);
            }
            return;
        }
    }

    session->cached_tokens = tokens;

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler *sampler = llama_sampler_chain_init(sparams);
    if (!grammarStr.empty()) {
        llama_sampler *grammarSampler = llama_sampler_init_grammar(
            session->vocab,
            grammarStr.c_str(),
            grammarRoot.c_str()
        );
        if (!grammarSampler) {
            llama_sampler_free(sampler);
            llama_batch_ext_free(batch);
            emitError("فشل تحليل قواعد GBNF لتقييد مخرجات JSON.");
            return;
        }
        llama_sampler_chain_add(sampler, grammarSampler);
    }
    if (temperature <= 0.02f) {
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95f, 1));
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    const auto startTime = std::chrono::steady_clock::now();
    auto lastFlushTime = startTime;
    auto lastTelemetryTime = startTime;
    int generatedCount = 0;
    const int32_t availableGenBudget = ctxLimit - tokenized - 1;
    const int32_t targetMaxTokens = maxTokens < availableGenBudget ? maxTokens : availableGenBudget;

    std::string pendingBuffer;
    const size_t holdBackTail = maxStopLength(stops);
    char pieceBuf[512];
    bool runtimeDecodeFailed = false;
    std::string runtimeDecodeError;

    auto emitProgressIfDue = [&](bool force) {
        if (!onProgressMethod) return;
        const auto now = std::chrono::steady_clock::now();
        const auto telemetryElapsed = std::chrono::duration_cast<std::chrono::milliseconds>(now - lastTelemetryTime).count();
        if (!force && telemetryElapsed < 250) return;
        lastTelemetryTime = now;
        const auto totalElapsed = std::chrono::duration_cast<std::chrono::milliseconds>(now - startTime).count();
        const float liveTps = totalElapsed > 0 ? (generatedCount * 1000.0f / static_cast<float>(totalElapsed)) : 0.0f;
        const long rssMb = readProcessRssMbInternal();
        env->CallVoidMethod(callback, onProgressMethod, generatedCount, liveTps, static_cast<jlong>(rssMb));
    };

    for (int32_t step = 0; step < targetMaxTokens; ++step) {
        if (session->abort_requested.load()) {
            session->cached_tokens.clear();
            break;
        }

        llama_token nextToken = llama_sampler_sample(sampler, session->ctx, -1);
        if (llama_vocab_is_eog(session->vocab, nextToken)) break;

        session->cached_tokens.push_back(nextToken);

        int32_t pieceLen = llama_token_to_piece(
            session->vocab,
            nextToken,
            pieceBuf,
            sizeof(pieceBuf),
            0,
            true
        );
        if (pieceLen > 0) {
            pendingBuffer.append(pieceBuf, static_cast<size_t>(pieceLen));
            generatedCount++;

            size_t matchedLen = 0;
            size_t stopIdx = findStopIndex(pendingBuffer, stops, matchedLen);
            if (stopIdx != std::string::npos) {
                std::string beforeStop = pendingBuffer.substr(0, stopIdx);
                size_t validLen = validUtf8PrefixLen(beforeStop);
                if (validLen > 0) {
                    std::string safeChunk = beforeStop.substr(0, validLen);
                    jstring jChunk = env->NewStringUTF(safeChunk.c_str());
                    env->CallVoidMethod(callback, onTokenMethod, jChunk);
                    env->DeleteLocalRef(jChunk);
                }
                pendingBuffer.clear();
                break;
            }

            if (pendingBuffer.size() > holdBackTail) {
                const size_t candidateLen = pendingBuffer.size() - holdBackTail;
                std::string candidate = pendingBuffer.substr(0, candidateLen);
                const auto now = std::chrono::steady_clock::now();
                const auto sinceFlushMs = std::chrono::duration_cast<std::chrono::milliseconds>(now - lastFlushTime).count();

                const bool isFirstFlush = (generatedCount <= 2) || !grammarStr.empty();
                const bool shouldFlush = isFirstFlush || candidateLen >= 48 || sinceFlushMs >= 50;
                if (shouldFlush) {
                    size_t validLen = validUtf8PrefixLen(candidate);
                    if (validLen > 0) {
                        std::string safeChunk = pendingBuffer.substr(0, validLen);
                        pendingBuffer.erase(0, validLen);
                        lastFlushTime = now;
                        jstring jChunk = env->NewStringUTF(safeChunk.c_str());
                        env->CallVoidMethod(callback, onTokenMethod, jChunk);
                        env->DeleteLocalRef(jChunk);
                    }
                }
            }

            emitProgressIfDue(generatedCount == 1);
        }

        llama_batch_ext_clear(batch);
        int32_t idx = llama_batch_ext_add_token(batch, 0, nextToken);
        llama_pos nextPos = curPos++;
        llama_batch_ext_set_pos(batch, idx, &nextPos);
        llama_batch_ext_set_output_logits(batch, idx, true);
        int32_t decRes = llama_process(session->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (decRes != 0) {
            if (decRes != 2 && !session->abort_requested.load()) {
                runtimeDecodeFailed = true;
                std::string diag = consumeLastLlamaLog();
                runtimeDecodeError = "توقّف التوليد داخل llama.cpp (رمز " + std::to_string(decRes) + ").";
                if (!diag.empty()) runtimeDecodeError += " [" + diag + "]";
            } else {
                session->cached_tokens.clear();
            }
            break;
        }
    }

    llama_batch_ext_free(batch);

    if (runtimeDecodeFailed) {
        llama_sampler_free(sampler);
        emitError(runtimeDecodeError);
        return;
    }

    if (!pendingBuffer.empty()) {
        size_t matchedLen = 0;
        size_t stopIdx = findStopIndex(pendingBuffer, stops, matchedLen);
        std::string tail = (stopIdx != std::string::npos)
            ? pendingBuffer.substr(0, stopIdx)
            : pendingBuffer;
        size_t validLen = validUtf8PrefixLen(tail);
        if (validLen > 0) {
            std::string safeChunk = tail.substr(0, validLen);
            jstring jChunk = env->NewStringUTF(safeChunk.c_str());
            env->CallVoidMethod(callback, onTokenMethod, jChunk);
            env->DeleteLocalRef(jChunk);
        }
    }

    llama_sampler_free(sampler);

    const auto elapsedMs = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - startTime
    ).count();
    const float tps = elapsedMs > 0 ? (generatedCount * 1000.0f / static_cast<float>(elapsedMs)) : 0.0f;

    emitProgressIfDue(true);
    env->CallVoidMethod(callback, onCompletedMethod, generatedCount, tps);
}
} // namespace

JNIEXPORT void JNICALL
Java_com_example_engine_LlamaJniBridge_nativeGenerateCompletion(
    JNIEnv *env,
    jclass,
    jlong handle,
    jstring formattedPrompt,
    jobjectArray stopTokens,
    jfloat temperature,
    jint maxTokens,
    jobject callback
) {
    runCompletionWithGrammarInternal(
        env, handle, formattedPrompt, stopTokens, temperature, maxTokens, nullptr, nullptr, callback
    );
}

JNIEXPORT void JNICALL
Java_com_example_engine_LlamaJniBridge_nativeGenerateCompletionWithGrammar(
    JNIEnv *env,
    jclass,
    jlong handle,
    jstring formattedPrompt,
    jobjectArray stopTokens,
    jfloat temperature,
    jint maxTokens,
    jstring grammarStr,
    jstring grammarRoot,
    jobject callback
) {
    runCompletionWithGrammarInternal(
        env, handle, formattedPrompt, stopTokens, temperature, maxTokens, grammarStr, grammarRoot, callback
    );
}

JNIEXPORT void JNICALL
Java_com_example_engine_LlamaJniBridge_nativeAbortGeneration(JNIEnv *, jclass, jlong handle) {
    auto *session = reinterpret_cast<LlamaSessionContext *>(handle);
    if (session) {
        session->abort_requested.store(true);
    }
}

JNIEXPORT void JNICALL
Java_com_example_engine_LlamaJniBridge_nativeUnloadModel(JNIEnv *, jclass, jlong handle) {
    auto *session = reinterpret_cast<LlamaSessionContext *>(handle);
    if (!session) return;
    if (session->ctx) llama_free(session->ctx);
    if (session->model) llama_model_free(session->model);
    delete session;

    std::lock_guard<std::mutex> lock(g_backend_mutex);
    if (g_active_sessions > 0) g_active_sessions--;
    if (g_active_sessions == 0) {
        llama_backend_free();
    }
    LOGI("Unloaded GGUF model and freed context");
}

JNIEXPORT jboolean JNICALL
Java_com_example_engine_LlamaJniBridge_nativeIsVulkanDeviceAvailable(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(g_backend_mutex);
    ensureBackendsInitializedLocked();
    if (!llama_supports_gpu_offload()) return JNI_FALSE;
    return !findUsableGpuDeviceName().empty() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_com_example_engine_LlamaJniBridge_nativeLoadModelForBenchmark(
    JNIEnv *env,
    jclass,
    jstring modelPath,
    jint contextTokens,
    jint threadCount,
    jint gpuLayers,
    jboolean requireGpuOffload,
    jboolean useMmap,
    jboolean flashAttention,
    jboolean kvCacheQ8
) {
    const char *pathChars = env->GetStringUTFChars(modelPath, nullptr);
    if (!pathChars) {
        setLastError("تعذر قراءة مسار ملف النموذج من الذاكرة.");
        return 0L;
    }
    std::string pathStr(pathChars);
    env->ReleaseStringUTFChars(modelPath, pathChars);

    {
        std::lock_guard<std::mutex> lock(g_backend_mutex);
        ensureBackendsInitializedLocked();
        g_last_error.clear();
        g_last_llama_log.clear();
    }

    const bool mustUseGpu = (requireGpuOffload == JNI_TRUE);
    const std::string gpuDeviceName = findUsableGpuDeviceName();
    if (mustUseGpu && (!llama_supports_gpu_offload() || gpuDeviceName.empty())) {
        setLastError("تعذّر تشغيل القياس على GPU (Vulkan): لا يتوفر جهاز Vulkan فعّال أو أن المحرك مبني لـ CPU فقط. لن يتم تسجيل نتيجة CPU بدلاً منه.");
        return 0L;
    }

    auto mparams = llama_model_default_params();
    mparams.load_mode = (useMmap == JNI_TRUE) ? LLAMA_LOAD_MODE_MMAP : LLAMA_LOAD_MODE_NONE;
    const int32_t clampedGpuLayers = mustUseGpu
        ? (gpuLayers > 0 ? (gpuLayers > 999 ? 999 : gpuLayers) : 99)
        : 0;
    mparams.n_gpu_layers = clampedGpuLayers;

    llama_model *model = llama_model_load_from_file(pathStr.c_str(), mparams);
    if (!model) {
        std::string nativeDiag = consumeLastLlamaLog();
        LOGE("Benchmark model load failed (gpu=%d, device=%s): %s",
             clampedGpuLayers,
             gpuDeviceName.empty() ? "-" : gpuDeviceName.c_str(),
             nativeDiag.c_str());
        std::string userMsg = mustUseGpu
            ? "فشل تحميل النموذج ونقل طبقاته إلى Vulkan GPU."
            : "فشل تحميل النموذج على المعالج لإجراء القياس.";
        if (!nativeDiag.empty()) {
            userMsg += " [" + nativeDiag + "]";
        }
        setLastError(userMsg);
        return 0L;
    }

    auto *session = new LlamaSessionContext();

    auto cparams = llama_context_default_params();
    const int32_t clampedCtx = contextTokens < 256 ? 256 : (contextTokens > 8192 ? 8192 : contextTokens);
    const int32_t clampedThreads = threadCount < 1 ? 1 : (threadCount > 16 ? 16 : threadCount);
    const uint32_t batchCap = static_cast<uint32_t>(clampedCtx < 2048 ? clampedCtx : 2048);
    cparams.n_ctx = static_cast<uint32_t>(clampedCtx);
    cparams.n_batch = batchCap;
    cparams.n_ubatch = batchCap;
    cparams.n_threads = clampedThreads;
    cparams.n_threads_batch = clampedThreads;

    const bool wantFa = (flashAttention == JNI_TRUE);
    const bool wantKvQ8 = (kvCacheQ8 == JNI_TRUE);
    cparams.flash_attn_type = wantFa ? LLAMA_FLASH_ATTN_TYPE_ENABLED : LLAMA_FLASH_ATTN_TYPE_DISABLED;
    cparams.type_k = wantKvQ8 ? GGML_TYPE_Q8_0 : GGML_TYPE_F16;
    cparams.type_v = (wantKvQ8 && wantFa) ? GGML_TYPE_Q8_0 : GGML_TYPE_F16;

    cparams.abort_callback = [](void *data) -> bool {
        auto *s = reinterpret_cast<LlamaSessionContext *>(data);
        return s != nullptr && s->abort_requested.load();
    };
    cparams.abort_callback_data = session;

    bool activeFa = wantFa;
    bool activeKvQ8 = wantKvQ8 && (cparams.type_k == GGML_TYPE_Q8_0);
    llama_context *ctx = llama_init_from_model(model, cparams);
    if (!ctx && (wantFa || wantKvQ8)) {
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
        cparams.type_k = GGML_TYPE_F16;
        cparams.type_v = GGML_TYPE_F16;
        activeFa = false;
        activeKvQ8 = false;
        ctx = llama_init_from_model(model, cparams);
    }

    if (!ctx) {
        std::string nativeDiag = consumeLastLlamaLog();
        delete session;
        llama_model_free(model);
        std::string userMsg = mustUseGpu
            ? "تعذر حجز ذاكرة السياق للقياس على GPU (Vulkan)."
            : "تعذر حجز ذاكرة السياق للقياس على CPU.";
        if (!nativeDiag.empty()) {
            userMsg += " [" + nativeDiag + "]";
        }
        setLastError(userMsg);
        return 0L;
    }

    session->model = model;
    session->ctx = ctx;
    session->vocab = llama_model_get_vocab(model);
    session->context_tokens = static_cast<int32_t>(llama_n_ctx(ctx));
    session->thread_count = clampedThreads;
    session->flash_attn_active = activeFa;
    session->kv_q8_active = activeKvQ8;
    session->gpu_layers_active = clampedGpuLayers;
    session->gpu_device_name = mustUseGpu ? gpuDeviceName : std::string();

    {
        std::lock_guard<std::mutex> lock(g_backend_mutex);
        g_active_sessions++;
    }

    return reinterpret_cast<jlong>(session);
}

JNIEXPORT void JNICALL
Java_com_example_engine_LlamaJniBridge_nativeRunBenchmark(
    JNIEnv *env,
    jclass,
    jlong handle,
    jint prefillTokens,
    jint decodeTokens,
    jobject callback
) {
    auto *session = reinterpret_cast<LlamaSessionContext *>(handle);
    if (!session || !session->ctx || !session->vocab || !callback) {
        return;
    }

    session->abort_requested.store(false);
    {
        std::lock_guard<std::mutex> lock(g_backend_mutex);
        g_last_llama_log.clear();
    }

    jclass cbClass = env->GetObjectClass(callback);
    jmethodID onProgressMethod = env->GetMethodID(cbClass, "onBenchmarkProgress", "(IIJ)V");
    jmethodID onCompletedMethod = env->GetMethodID(cbClass, "onBenchmarkCompleted", "(DDDJDD)V");
    jmethodID onCancelledMethod = env->GetMethodID(cbClass, "onBenchmarkCancelled", "()V");
    jmethodID onErrorMethod = env->GetMethodID(cbClass, "onBenchmarkError", "(Ljava/lang/String;)V");

    auto emitError = [&](const std::string &msg) {
        setLastError(msg);
        if (onErrorMethod) {
            jstring err = env->NewStringUTF(msg.c_str());
            env->CallVoidMethod(callback, onErrorMethod, err);
            env->DeleteLocalRef(err);
        }
    };

    const int32_t targetPrefill = static_cast<int32_t>(prefillTokens);
    const int32_t targetDecode = static_cast<int32_t>(decodeTokens);
    const int32_t ctxLimit = static_cast<int32_t>(llama_n_ctx(session->ctx));

    if (targetPrefill <= 0 || targetDecode <= 0) {
        emitError("قيم Prefill أو Decode غير صالحة للقياس.");
        return;
    }
    if (targetPrefill + targetDecode > ctxLimit) {
        emitError("مجموع Prefill + Decode يتجاوز حجم السياق (n_ctx).");
        return;
    }

    // Clear KV / hybrid state cleanly before every benchmark run.
    session->cached_tokens.clear();
    llama_memory_clear(llama_get_memory(session->ctx), true);

    // Construct an exact-length deterministic prefill token sequence.
    const std::string seedText = "The quick brown fox jumps over the lazy dog while benchmarking local inference throughput. ";
    int32_t nSeed = -llama_tokenize(
        session->vocab,
        seedText.c_str(),
        static_cast<int32_t>(seedText.size()),
        nullptr,
        0,
        false,
        false
    );
    std::vector<llama_token> seedTokens;
    if (nSeed > 0) {
        seedTokens.resize(static_cast<size_t>(nSeed));
        int32_t got = llama_tokenize(
            session->vocab,
            seedText.c_str(),
            static_cast<int32_t>(seedText.size()),
            seedTokens.data(),
            nSeed,
            false,
            false
        );
        if (got > 0) {
            seedTokens.resize(static_cast<size_t>(got));
        } else {
            seedTokens.clear();
        }
    }
    // Filter out any EOG tokens from the synthetic prompt pattern.
    std::vector<llama_token> safePattern;
    safePattern.reserve(seedTokens.size() + 1);
    for (llama_token tok : seedTokens) {
        if (!llama_vocab_is_eog(session->vocab, tok)) {
            safePattern.push_back(tok);
        }
    }
    if (safePattern.empty()) {
        llama_token bos = llama_vocab_bos(session->vocab);
        safePattern.push_back(bos >= 0 ? bos : static_cast<llama_token>(1));
    }

    std::vector<llama_token> promptTokens;
    promptTokens.reserve(static_cast<size_t>(targetPrefill));
    llama_token bosTok = llama_vocab_bos(session->vocab);
    if (bosTok >= 0 && !llama_vocab_is_eog(session->vocab, bosTok)) {
        promptTokens.push_back(bosTok);
    }
    while (static_cast<int32_t>(promptTokens.size()) < targetPrefill) {
        const size_t idx = promptTokens.size() % safePattern.size();
        promptTokens.push_back(safePattern[idx]);
    }

    llama_batch_ext *batch = llama_batch_ext_init(session->ctx);
    if (!batch) {
        emitError("تعذر تهيئة مخزن المعالجة للقياس (llama_batch_ext_init).");
        return;
    }

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler *sampler = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(sampler, llama_sampler_init_greedy());

    const int32_t batchSize = static_cast<int32_t>(llama_n_batch(session->ctx));
    llama_pos curPos = 0;
    long peakRssMb = readProcessRssMbInternal();

    const auto prefillStart = std::chrono::steady_clock::now();

    for (int32_t offset = 0; offset < targetPrefill; offset += batchSize) {
        if (session->abort_requested.load()) {
            llama_batch_ext_free(batch);
            llama_sampler_free(sampler);
            if (onCancelledMethod) env->CallVoidMethod(callback, onCancelledMethod);
            return;
        }
        int32_t chunk = targetPrefill - offset;
        if (chunk > batchSize) chunk = batchSize;
        llama_batch_ext_clear(batch);
        for (int32_t j = 0; j < chunk; ++j) {
            int32_t idx = llama_batch_ext_add_token(batch, 0, promptTokens[static_cast<size_t>(offset + j)]);
            llama_pos pos = curPos++;
            llama_batch_ext_set_pos(batch, idx, &pos);
            bool isLastPrefill = (offset + j == targetPrefill - 1);
            llama_batch_ext_set_output_logits(batch, idx, isLastPrefill);
        }
        int32_t res = llama_process(session->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        peakRssMb = std::max(peakRssMb, readProcessRssMbInternal());
        if (res != 0) {
            llama_batch_ext_free(batch);
            llama_sampler_free(sampler);
            if (res == 2 || session->abort_requested.load()) {
                if (onCancelledMethod) env->CallVoidMethod(callback, onCancelledMethod);
            } else {
                std::string diag = consumeLastLlamaLog();
                std::string msg = "فشل مرحلة Prefill داخل llama.cpp (رمز " + std::to_string(res) + ").";
                if (!diag.empty()) msg += " [" + diag + "]";
                emitError(msg);
            }
            return;
        }
    }

    const auto prefillEnd = std::chrono::steady_clock::now();
    const double prefillMs = std::max(
        0.01,
        std::chrono::duration<double, std::milli>(prefillEnd - prefillStart).count()
    );
    const double prefillTps = (static_cast<double>(targetPrefill) * 1000.0) / prefillMs;

    double ttftMs = prefillMs;
    auto lastProgressAt = prefillEnd;
    const auto decodeStart = prefillEnd;

    for (int32_t step = 0; step < targetDecode; ++step) {
        if (session->abort_requested.load()) {
            llama_batch_ext_free(batch);
            llama_sampler_free(sampler);
            if (onCancelledMethod) env->CallVoidMethod(callback, onCancelledMethod);
            return;
        }

        // Ignore EOG during benchmark so exactly targetDecode tokens are generated.
        llama_token nextToken = llama_sampler_sample(sampler, session->ctx, -1);

        const auto now = std::chrono::steady_clock::now();
        if (step == 0) {
            ttftMs = std::max(
                0.01,
                std::chrono::duration<double, std::milli>(now - prefillStart).count()
            );
        }

        peakRssMb = std::max(peakRssMb, readProcessRssMbInternal());
        const auto sinceProgressMs = std::chrono::duration_cast<std::chrono::milliseconds>(now - lastProgressAt).count();
        if (onProgressMethod && ((step + 1) % 8 == 0 || step == targetDecode - 1 || sinceProgressMs >= 150)) {
            lastProgressAt = now;
            env->CallVoidMethod(
                callback,
                onProgressMethod,
                static_cast<jint>(step + 1),
                static_cast<jint>(targetDecode),
                static_cast<jlong>(peakRssMb)
            );
        }

        if (step + 1 < targetDecode) {
            llama_batch_ext_clear(batch);
            int32_t idx = llama_batch_ext_add_token(batch, 0, nextToken);
            llama_pos nextPos = curPos++;
            llama_batch_ext_set_pos(batch, idx, &nextPos);
            llama_batch_ext_set_output_logits(batch, idx, true);
            int32_t decRes = llama_process(session->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
            peakRssMb = std::max(peakRssMb, readProcessRssMbInternal());
            if (decRes != 0) {
                llama_batch_ext_free(batch);
                llama_sampler_free(sampler);
                if (decRes == 2 || session->abort_requested.load()) {
                    if (onCancelledMethod) env->CallVoidMethod(callback, onCancelledMethod);
                } else {
                    std::string diag = consumeLastLlamaLog();
                    std::string msg = "توقّف القياس أثناء مرحلة Decode (رمز " + std::to_string(decRes) + ").";
                    if (!diag.empty()) msg += " [" + diag + "]";
                    emitError(msg);
                }
                return;
            }
        }
    }

    const auto decodeEnd = std::chrono::steady_clock::now();
    const double decodeMs = std::max(
        0.01,
        std::chrono::duration<double, std::milli>(decodeEnd - decodeStart).count()
    );
    const double decodeTps = (static_cast<double>(targetDecode) * 1000.0) / decodeMs;

    llama_batch_ext_free(batch);
    llama_sampler_free(sampler);

    if (onCompletedMethod) {
        env->CallVoidMethod(
            callback,
            onCompletedMethod,
            static_cast<jdouble>(prefillTps),
            static_cast<jdouble>(decodeTps),
            static_cast<jdouble>(ttftMs),
            static_cast<jlong>(peakRssMb),
            static_cast<jdouble>(prefillMs),
            static_cast<jdouble>(decodeMs)
        );
    }
}

} // extern "C"
