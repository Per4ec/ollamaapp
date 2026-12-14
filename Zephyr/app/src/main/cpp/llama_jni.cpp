// Zephyr local inference bridge: llama.cpp <-> Kotlin
#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

#include "llama.h"

#define TAG "ZephyrLLM"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

JavaVM *g_vm = nullptr;

struct ZephyrCtx {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    std::atomic<bool> stop{false};
    int n_ctx = 0;
};

bool abort_callback(void *data) {
    auto *c = static_cast<ZephyrCtx *>(data);
    return c->stop.load(std::memory_order_relaxed);
}

int64_t now_ms() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

std::string jstring_to_utf8(JNIEnv *env, jstring js) {
    if (js == nullptr) return {};
    const jchar *chars = env->GetStringChars(js, nullptr);
    const jsize len = env->GetStringLength(js);
    std::string out;
    out.reserve(static_cast<size_t>(len) * 2);
    for (jsize i = 0; i < len; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < len) {
            uint32_t lo = chars[i + 1];
            if (lo >= 0xDC00 && lo <= 0xDFFF) {
                cp = 0x10000 + ((cp - 0xD800) << 10) + (lo - 0xDC00);
                ++i;
            }
        }
        if (cp < 0x80) {
            out.push_back(static_cast<char>(cp));
        } else if (cp < 0x800) {
            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp < 0x10000) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    }
    env->ReleaseStringChars(js, chars);
    return out;
}

jstring utf8_to_jstring(JNIEnv *env, const std::string &s) {
    std::vector<jchar> out;
    out.reserve(s.size());
    size_t i = 0;
    const size_t n = s.size();
    while (i < n) {
        unsigned char b = static_cast<unsigned char>(s[i]);
        uint32_t cp = 0xFFFD;
        size_t extra = 0;
        if (b < 0x80) { cp = b; extra = 0; }
        else if ((b & 0xE0) == 0xC0) { cp = b & 0x1F; extra = 1; }
        else if ((b & 0xF0) == 0xE0) { cp = b & 0x0F; extra = 2; }
        else if ((b & 0xF8) == 0xF0) { cp = b & 0x07; extra = 3; }

        if (i + extra < n && extra > 0) {
            bool ok = true;
            for (size_t k = 1; k <= extra; ++k) {
                unsigned char cc = static_cast<unsigned char>(s[i + k]);
                if ((cc & 0xC0) != 0x80) { ok = false; break; }
                cp = (cp << 6) | (cc & 0x3F);
            }
            if (!ok) { cp = 0xFFFD; extra = 0; }
        } else if (extra > 0) {
            cp = 0xFFFD;
            extra = 0;
        }

        if (cp >= 0x10000) {
            cp -= 0x10000;
            out.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        } else {
            out.push_back(static_cast<jchar>(cp));
        }
        i += extra + 1;
    }
    return env->NewString(out.data(), static_cast<jsize>(out.size()));
}

// Length of the longest prefix that ends on a UTF-8 code point boundary.
size_t utf8_valid_prefix(const std::string &s) {
    size_t i = 0;
    const size_t n = s.size();
    while (i < n) {
        unsigned char b = static_cast<unsigned char>(s[i]);
        size_t need = 0;
        if (b < 0x80) need = 0;
        else if ((b & 0xE0) == 0xC0) need = 1;
        else if ((b & 0xF0) == 0xE0) need = 2;
        else if ((b & 0xF8) == 0xF0) need = 3;
        else return i; // invalid lead byte, cut here

        if (i + need >= n) return i; // incomplete sequence
        for (size_t k = 1; k <= need; ++k) {
            if ((static_cast<unsigned char>(s[i + k]) & 0xC0) != 0x80) return i;
        }
        i += need + 1;
    }
    return i;
}

} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_vm = vm;
    llama_backend_init();
    llama_log_set([](ggml_log_level level, const char *text, void *) {
        if (level == GGML_LOG_LEVEL_ERROR) LOGE("%s", text);
        else LOGI("%s", text);
    }, nullptr);
    LOGI("llama backend initialised");
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_zephyr_local_engine_LlamaEngine_nativeLoadModel(
        JNIEnv *env, jobject, jstring jpath, jint n_ctx, jint n_threads, jint n_batch) {
    const std::string path = jstring_to_utf8(env, jpath);
    auto *c = new ZephyrCtx();

    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    mp.use_mmap = true;
    mp.use_mlock = false;
    mp.check_tensors = false;

    c->model = llama_load_model_from_file(path.c_str(), mp);
    if (c->model == nullptr) {
        LOGE("failed to load model: %s", path.c_str());
        delete c;
        return 0;
    }

    int ctx_size = n_ctx > 0 ? n_ctx : 4096;
    while (ctx_size >= 2048) {
        llama_context_params cp = llama_context_default_params();
        cp.n_ctx = static_cast<uint32_t>(ctx_size);
        cp.n_batch = static_cast<uint32_t>(n_batch > 0 ? n_batch : 512);
        cp.n_ubatch = cp.n_batch < 512 ? cp.n_batch : 512;
        cp.n_threads = n_threads > 0 ? n_threads : 4;
        cp.n_threads_batch = cp.n_threads;
        cp.flash_attn = false;
        cp.no_perf = true;
        cp.abort_callback = abort_callback;
        cp.abort_callback_data = c;

        c->ctx = llama_new_context_with_model(c->model, cp);
        if (c->ctx != nullptr) {
            c->n_ctx = static_cast<int>(llama_n_ctx(c->ctx));
            break;
        }
        LOGE("context alloc failed at %d, halving", ctx_size);
        ctx_size /= 2;
    }

    if (c->ctx == nullptr) {
        llama_free_model(c->model);
        delete c;
        return 0;
    }
    LOGI("model loaded, n_ctx=%d threads=%d", c->n_ctx, n_threads);
    return reinterpret_cast<jlong>(c);
}

extern "C" JNIEXPORT void JNICALL
Java_io_zephyr_local_engine_LlamaEngine_nativeFreeModel(JNIEnv *, jobject, jlong handle) {
    auto *c = reinterpret_cast<ZephyrCtx *>(handle);
    if (c == nullptr) return;
    if (c->ctx) llama_free(c->ctx);
    if (c->model) llama_free_model(c->model);
    delete c;
}

extern "C" JNIEXPORT void JNICALL
Java_io_zephyr_local_engine_LlamaEngine_nativeStop(JNIEnv *, jobject, jlong handle) {
    auto *c = reinterpret_cast<ZephyrCtx *>(handle);
    if (c) c->stop.store(true);
}

extern "C" JNIEXPORT jint JNICALL
Java_io_zephyr_local_engine_LlamaEngine_nativeContextSize(JNIEnv *, jobject, jlong handle) {
    auto *c = reinterpret_cast<ZephyrCtx *>(handle);
    return c ? c->n_ctx : 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_zephyr_local_engine_LlamaEngine_nativeModelDesc(JNIEnv *env, jobject, jlong handle) {
    auto *c = reinterpret_cast<ZephyrCtx *>(handle);
    if (!c || !c->model) return env->NewStringUTF("");
    char buf[256] = {0};
    llama_model_desc(c->model, buf, sizeof(buf));
    return env->NewStringUTF(buf);
}

extern "C" JNIEXPORT jint JNICALL
Java_io_zephyr_local_engine_LlamaEngine_nativeCountTokens(
        JNIEnv *env, jobject, jlong handle, jstring jtext) {
    auto *c = reinterpret_cast<ZephyrCtx *>(handle);
    if (!c || !c->model) return 0;
    const std::string text = jstring_to_utf8(env, jtext);
    int32_t n = llama_tokenize(c->model, text.data(), static_cast<int32_t>(text.size()),
                               nullptr, 0, false, true);
    return n < 0 ? -n : n;
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_zephyr_local_engine_LlamaEngine_nativeApplyChatTemplate(
        JNIEnv *env, jobject, jlong handle, jobjectArray roles, jobjectArray contents,
        jboolean add_assistant) {
    auto *c = reinterpret_cast<ZephyrCtx *>(handle);
    if (!c || !c->model) return nullptr;

    const jsize n = env->GetArrayLength(roles);
    if (n <= 0 || n != env->GetArrayLength(contents)) return nullptr;

    std::vector<std::string> role_store(static_cast<size_t>(n));
    std::vector<std::string> content_store(static_cast<size_t>(n));

    for (jsize i = 0; i < n; ++i) {
        auto jr = static_cast<jstring>(env->GetObjectArrayElement(roles, i));
        auto jc = static_cast<jstring>(env->GetObjectArrayElement(contents, i));
        role_store[i] = jstring_to_utf8(env, jr);
        content_store[i] = jstring_to_utf8(env, jc);
        env->DeleteLocalRef(jr);
        env->DeleteLocalRef(jc);
    }

    std::vector<llama_chat_message> msgs(static_cast<size_t>(n));
    for (jsize i = 0; i < n; ++i) {
        msgs[i].role = role_store[i].c_str();
        msgs[i].content = content_store[i].c_str();
    }

    int32_t needed = llama_chat_apply_template(
            c->model, nullptr, msgs.data(), static_cast<size_t>(n),
            add_assistant == JNI_TRUE, nullptr, 0);
    if (needed <= 0) return nullptr;

    std::vector<char> buf(static_cast<size_t>(needed) + 8);
    int32_t written = llama_chat_apply_template(
            c->model, nullptr, msgs.data(), static_cast<size_t>(n),
            add_assistant == JNI_TRUE, buf.data(), static_cast<int32_t>(buf.size()));
    if (written <= 0) return nullptr;

    return utf8_to_jstring(env, std::string(buf.data(), static_cast<size_t>(written)));
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_io_zephyr_local_engine_LlamaEngine_nativeGenerate(
        JNIEnv *env, jobject, jlong handle, jstring jprompt, jint max_tokens,
        jfloat temperature, jint top_k, jfloat top_p, jfloat repeat_penalty,
        jobject callback) {
    auto *c = reinterpret_cast<ZephyrCtx *>(handle);
    if (c == nullptr || c->ctx == nullptr || c->model == nullptr) return nullptr;

    c->stop.store(false, std::memory_order_relaxed);
    const std::string prompt = jstring_to_utf8(env, jprompt);

    // Tokenize (two passes: measure, then fill).
    int32_t needed = llama_tokenize(c->model, prompt.data(), static_cast<int32_t>(prompt.size()),
                                    nullptr, 0, true, true);
    if (needed == 0) return nullptr;
    if (needed < 0) needed = -needed;
    std::vector<llama_token> tokens(static_cast<size_t>(needed) + 8);
    int32_t n_tokens = llama_tokenize(c->model, prompt.data(), static_cast<int32_t>(prompt.size()),
                                      tokens.data(), static_cast<int32_t>(tokens.size()), true, true);
    if (n_tokens < 0) return nullptr;
    tokens.resize(static_cast<size_t>(n_tokens));

    int max_new = max_tokens > 0 ? max_tokens : 512;
    if (max_new > c->n_ctx - 512) max_new = c->n_ctx - 512;
    if (max_new < 32) max_new = 32;

    int room = c->n_ctx - max_new - 8;
    if (room < 16) room = c->n_ctx / 2;
    if (static_cast<int>(tokens.size()) > room) {
        tokens.erase(tokens.begin(), tokens.end() - room);
    }

    llama_kv_cache_clear(c->ctx);

    const int64_t t_start = now_ms();
    llama_batch batch = llama_batch_get_one(tokens.data(), static_cast<int32_t>(tokens.size()));
    if (llama_decode(c->ctx, batch) != 0) {
        LOGE("prompt decode failed");
        return nullptr;
    }

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    sparams.no_perf = true;
    llama_sampler *smpl = llama_sampler_chain_init(sparams);
    if (smpl == nullptr) return nullptr;

    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(
            llama_n_vocab(c->model), llama_token_eos(c->model), llama_token_nl(c->model),
            64, repeat_penalty > 0.0f ? repeat_penalty : 1.1f, 0.0f, 0.0f, false, false));

    if (top_k > 0) llama_sampler_chain_add(smpl, llama_sampler_init_top_k(top_k));
    if (top_p > 0.0f && top_p < 1.0f) llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p, 1));
    if (temperature > 0.0f) llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    jclass cb_class = env->GetObjectClass(callback);
    jmethodID on_token = env->GetMethodID(cb_class, "onToken", "(Ljava/lang/String;)V");
    if (on_token == nullptr) {
        llama_sampler_free(smpl);
        return nullptr;
    }

    std::string pending;
    int generated = 0;
    int64_t ttft = 0;

    auto flush = [&](bool force) {
        size_t cut = force ? pending.size() : utf8_valid_prefix(pending);
        if (cut == 0) return;
        jstring piece = utf8_to_jstring(env, pending.substr(0, cut));
        env->CallVoidMethod(callback, on_token, piece);
        env->DeleteLocalRef(piece);
        pending.erase(0, cut);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            c->stop.store(true);
        }
    };

    while (generated < max_new && !c->stop.load(std::memory_order_relaxed)) {
        llama_token id = llama_sampler_sample(smpl, c->ctx, -1);
        llama_sampler_accept(smpl, id);
        if (llama_token_is_eog(c->model, id)) break;

        char buf[512];
        int32_t n_piece = llama_token_to_piece(c->model, id, buf, sizeof(buf), 0, false);
        if (n_piece > 0) {
            if (ttft == 0) ttft = now_ms() - t_start;
            pending.append(buf, static_cast<size_t>(n_piece));
            flush(false);
        }

        ++generated;
        llama_batch next = llama_batch_get_one(&id, 1);
        if (llama_decode(c->ctx, next) != 0) break;
    }

    flush(true);
    llama_sampler_free(smpl);

    const int64_t elapsed = now_ms() - t_start;

    jlongArray result = env->NewLongArray(4);
    jlong values[4] = {
            static_cast<jlong>(n_tokens),
            static_cast<jlong>(generated),
            static_cast<jlong>(elapsed),
            static_cast<jlong>(ttft)
    };
    env->SetLongArrayRegion(result, 0, 4, values);
    return result;
}
