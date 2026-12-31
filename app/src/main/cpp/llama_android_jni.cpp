#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>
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
std::string g_last_error;
std::string g_last_llama_log;

struct LlamaSessionContext {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    int32_t context_tokens = 4096;
    int32_t thread_count = 4;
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

void ensureLogRegisteredLocked() {
    if (!g_log_registered) {
        llama_log_set(llamaAndroidLogCallback, nullptr);
        g_log_registered = true;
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

JNIEXPORT jstring JNICALL
Java_com_example_engine_LlamaJniBridge_nativeBackendInfo(JNIEnv *env, jclass) {
    const char *sysInfo = llama_print_system_info();
    std::string combined = std::string("llama.cpp rev ") + LLAMA_ANDROID_REV +
        " (qwen35/DeltaNet + Hybrid KV/SSM) | " + (sysInfo ? sysInfo : "");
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
    jboolean useMmap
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
        ensureLogRegisteredLocked();
        if (g_active_sessions == 0) {
            llama_backend_init();
        }
        g_last_error.clear();
        g_last_llama_log.clear();
    }

    auto mparams = llama_model_default_params();
    mparams.load_mode = (useMmap == JNI_TRUE) ? LLAMA_LOAD_MODE_MMAP : LLAMA_LOAD_MODE_NONE;

    llama_model *model = llama_model_load_from_file(pathStr.c_str(), mparams);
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
    const int32_t clampedCtx = contextTokens < 256 ? 256 : (contextTokens > 16384 ? 16384 : contextTokens);
    const int32_t clampedThreads = threadCount < 1 ? 1 : (threadCount > 16 ? 16 : threadCount);
    cparams.n_ctx = static_cast<uint32_t>(clampedCtx);
    cparams.n_batch = static_cast<uint32_t>(clampedCtx < 512 ? clampedCtx : 512);
    cparams.n_threads = clampedThreads;
    cparams.n_threads_batch = clampedThreads;
    cparams.abort_callback = [](void *data) -> bool {
        auto *s = reinterpret_cast<LlamaSessionContext *>(data);
        return s != nullptr && s->abort_requested.load();
    };
    cparams.abort_callback_data = session;

    llama_context *ctx = llama_init_from_model(model, cparams);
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

    {
        std::lock_guard<std::mutex> lock(g_backend_mutex);
        g_active_sessions++;
    }

    LOGI(
        "Loaded GGUF model successfully (n_ctx=%d, threads=%d, model_mb=%llu, state_mb=%llu)",
        session->context_tokens,
        clampedThreads,
        static_cast<unsigned long long>(llama_model_size(model) / (1024ULL * 1024ULL)),
        static_cast<unsigned long long>(llama_state_get_size(ctx) / (1024ULL * 1024ULL))
    );
    return reinterpret_cast<jlong>(session);
}

JNIEXPORT jint JNICALL
Java_com_example_engine_LlamaJniBridge_nativeGetContextLength(JNIEnv *, jclass, jlong handle) {
    auto *session = reinterpret_cast<LlamaSessionContext *>(handle);
    if (!session || !session->ctx) return 0;
    return static_cast<jint>(llama_n_ctx(session->ctx));
}

JNIEXPORT jlong JNICALL
Java_com_example_engine_LlamaJniBridge_nativeGetModelMemoryFootprintMb(JNIEnv *, jclass, jlong handle) {
    auto *session = reinterpret_cast<LlamaSessionContext *>(handle);
    if (!session || !session->model || !session->ctx) return 0L;
    const uint64_t totalBytes = llama_model_size(session->model) + static_cast<uint64_t>(llama_state_get_size(session->ctx));
    return static_cast<jlong>((totalBytes / (1024ULL * 1024ULL)) + 160ULL);
}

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
    jmethodID onCompletedMethod = env->GetMethodID(cbClass, "onCompleted", "(IF)V");
    jmethodID onErrorMethod = env->GetMethodID(cbClass, "onError", "(Ljava/lang/String;)V");

    auto emitError = [&](const std::string &msg) {
        setLastError(msg);
        jstring err = env->NewStringUTF(msg.c_str());
        env->CallVoidMethod(callback, onErrorMethod, err);
        env->DeleteLocalRef(err);
    };

    const char *promptChars = env->GetStringUTFChars(formattedPrompt, nullptr);
    std::string promptStr(promptChars ? promptChars : "");
    if (promptChars) env->ReleaseStringUTFChars(formattedPrompt, promptChars);

    std::vector<std::string> stops;
    jsize stopLen = env->GetArrayLength(stopTokens);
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
    if (tokenized < 0) {
        emitError("فشل تحويل الموجه إلى رموز.");
        return;
    }

    llama_memory_clear(llama_get_memory(session->ctx), true);

    llama_batch_ext *batch = llama_batch_ext_init(session->ctx);
    if (!batch) {
        emitError("تعذر تهيئة مخزن المعالجة (llama_batch_ext_init).");
        return;
    }

    const int32_t batchSize = static_cast<int32_t>(llama_n_batch(session->ctx));
    llama_pos curPos = 0;

    for (int32_t offset = 0; offset < tokenized; offset += batchSize) {
        if (session->abort_requested.load()) {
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

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler *sampler = llama_sampler_chain_init(sparams);
    if (temperature <= 0.02f) {
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95f, 1));
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    const auto startTime = std::chrono::steady_clock::now();
    int generatedCount = 0;
    const int32_t availableGenBudget = ctxLimit - tokenized - 1;
    const int32_t targetMaxTokens = maxTokens < availableGenBudget ? maxTokens : availableGenBudget;

    std::string pendingBuffer;
    const size_t holdBackTail = maxStopLength(stops);
    char pieceBuf[512];
    bool runtimeDecodeFailed = false;
    std::string runtimeDecodeError;

    for (int32_t step = 0; step < targetMaxTokens; ++step) {
        if (session->abort_requested.load()) break;

        llama_token nextToken = llama_sampler_sample(sampler, session->ctx, -1);
        if (llama_vocab_is_eog(session->vocab, nextToken)) break;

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

            if (pendingBuffer.size() > holdBackTail + 4) {
                size_t candidateLen = pendingBuffer.size() - holdBackTail;
                std::string candidate = pendingBuffer.substr(0, candidateLen);
                size_t validLen = validUtf8PrefixLen(candidate);
                if (validLen > 0) {
                    std::string safeChunk = pendingBuffer.substr(0, validLen);
                    pendingBuffer.erase(0, validLen);
                    jstring jChunk = env->NewStringUTF(safeChunk.c_str());
                    env->CallVoidMethod(callback, onTokenMethod, jChunk);
                    env->DeleteLocalRef(jChunk);
                }
            }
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

    env->CallVoidMethod(callback, onCompletedMethod, generatedCount, tps);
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

} // extern "C"
