// Zephyr local inference bridge: llama.cpp <-> Kotlin
#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <sched.h>
#include <string>
#include <unistd.h>
#include <vector>

#include "llama.h"

#define TAG "ZephyrLLM"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

JavaVM *g_vm = nullptr;

// Chat templates terminate a turn with a control token. llama.cpp usually marks
// these as EOG, but tiny local models sometimes sample them as plain text. The
// native loop trims them before they reach the UI, so the answer never ends with
// "<|im_end|>" or a stray "</s>".
const char *kGenStopMarkers[] = {
        "<|im_end|>",
        "<|im_start|>",
        "<|eot_id|>",
        "<|end|>",
        "<|endoftext|>",
        "</s>",
        "<end_of_turn>",
        "<end_of_text>",
};
constexpr size_t kMaxStopMarker = 16;

// DRY breaks its repeated-sequence detection at natural boundaries. Passing the
// usual breakers keeps it from penalising repeated formatting/indentation and
// makes it focus on actual looping phrases.
const char *kDryBreakers[] = {"\n", ":", "\"", "*", "+"};

struct ZephyrCtx {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    std::atomic<bool> stop{false};
    int n_ctx = 0;

    // Tokens that currently live in the KV cache, in order. Lets us skip
    // re-processing the unchanged prefix of the next prompt (the chat history).
    std::vector<llama_token> cached;

    int n_threads = 4;
    int n_batch = 512;
    int n_ubatch = 512;
    bool flash_attn = false;
    long load_ms = 0;
    std::string info;

    // Big-core affinity inherited by the ggml worker threads created during decode.
    cpu_set_t big_mask{};
    int big_cores = 0;
    int cpu_count = 0;
};

bool abort_callback(void *data) {
    auto *c = static_cast<ZephyrCtx *>(data);
    return c->stop.load(std::memory_order_relaxed);
}

int64_t now_ms() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

long read_long_file(const char *path) {
    FILE *f = fopen(path, "r");
    if (f == nullptr) return 0;
    long value = 0;
    if (fscanf(f, "%ld", &value) != 1) value = 0;
    fclose(f);
    return value;
}

/**
 * Builds a CPU mask of the performance ("big") cluster and stores it in the context.
 * The GGML worker threads inherit the affinity of the thread that spawns them, so
 * pinning the JNI thread before llama_decode keeps compute on the fast cores.
 * Best effort: OEM cpusets may reject the mask, in which case nothing changes.
 *
 * If frequency detection finds fewer "big" cores than worker threads, the fastest
 * remaining CPUs are added to the mask. Pinning six threads to one or two cores
 * would serialize the whole matrix multiplication and be far slower than using a
 * couple of little cores as well.
 */
void setup_big_affinity(ZephyrCtx *c, int want_threads) {
    CPU_ZERO(&c->big_mask);
    c->big_cores = 0;
    c->cpu_count = static_cast<int>(sysconf(_SC_NPROCESSORS_CONF));
    if (c->cpu_count <= 0 || c->cpu_count > CPU_SETSIZE) c->cpu_count = 0;
    if (c->cpu_count == 0) return;

    long freqs[CPU_SETSIZE] = {0};
    long max_freq = 0;
    for (int i = 0; i < c->cpu_count; ++i) {
        char path[128];
        snprintf(path, sizeof(path),
                 "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i);
        freqs[i] = read_long_file(path);
        if (freqs[i] > max_freq) max_freq = freqs[i];
    }
    if (max_freq <= 0) return;

    // Big + middle clusters: cores within 70% of the fastest frequency. The
    // little cores (typically ~50%) are deliberately left out.
    for (int i = 0; i < c->cpu_count; ++i) {
        if (freqs[i] >= static_cast<long>(max_freq * 0.70)) {
            CPU_SET(i, &c->big_mask);
            ++c->big_cores;
        }
    }
    if (c->big_cores == 0 || c->big_cores >= c->cpu_count) {
        CPU_ZERO(&c->big_mask);
        c->big_cores = 0;
        LOGI("big-core mask: none (all %d cpus similar), affinity not pinned", c->cpu_count);
        return;
    }

    const int threads = want_threads > 0 ? want_threads : c->big_cores;
    const int target = std::min(threads, c->cpu_count);
    if (c->big_cores < target) {
        const int detected = c->big_cores;
        while (c->big_cores < target) {
            int best = -1;
            long best_freq = -1;
            for (int i = 0; i < c->cpu_count; ++i) {
                if (!CPU_ISSET(i, &c->big_mask) && freqs[i] > best_freq) {
                    best_freq = freqs[i];
                    best = i;
                }
            }
            if (best < 0) break;
            CPU_SET(best, &c->big_mask);
            ++c->big_cores;
        }
        LOGI("affinity expanded from %d to %d cpus so %d threads do not share cores",
             detected, c->big_cores, threads);
    }
    LOGI("big-core mask: %d of %d cpus", c->big_cores, c->cpu_count);
}

/** Applies the stored mask to the current thread. Returns true when accepted. */
bool apply_big_affinity(const ZephyrCtx *c) {
    if (c->big_cores <= 0) return false;
    cpu_set_t mask = c->big_mask;
    if (sched_setaffinity(0, sizeof(cpu_set_t), &mask) != 0) {
        LOGI("sched_setaffinity to big cores failed (errno=%d), scheduler decides", errno);
        return false;
    }
    return true;
}

/**
 * Feeds [n_tokens] prompt tokens in n_batch-sized chunks.
 *
 * This is the fix for the crash on long prompts: llama_decode() asserts
 * `n_tokens <= n_batch` and aborts the whole process when a single batch is
 * larger. A chat prompt (system + tools + history) easily exceeds 512 tokens, so
 * the old one-shot decode killed the app right after the model was loaded, before
 * any generation could be logged.
 */
bool decode_in_chunks(ZephyrCtx *c, const llama_token *tokens, int n_tokens,
                      int start_pos, int n_batch) {
    if (n_batch < 1) n_batch = 512;
    int done = 0;
    while (done < n_tokens) {
        if (c->stop.load(std::memory_order_relaxed)) return false;
        const int chunk = std::min(n_batch, n_tokens - done);
        llama_batch b = llama_batch_init(chunk, 0, 1);
        if (b.token == nullptr) {
            LOGE("llama_batch_init failed for chunk=%d", chunk);
            return false;
        }
        for (int i = 0; i < chunk; ++i) {
            b.token[i] = tokens[done + i];
            b.pos[i] = static_cast<llama_pos>(start_pos + done + i);
            b.n_seq_id[i] = 1;
            b.seq_id[i][0] = 0;
            // Only the last prompt token needs logits for the first sample.
            b.logits[i] = (done + i == n_tokens - 1) ? 1 : 0;
        }
        b.n_tokens = chunk;
        const int rc = llama_decode(c->ctx, b);
        llama_batch_free(b);
        if (rc != 0) {
            LOGE("prompt chunk decode failed at %d/%d (chunk=%d, rc=%d)",
                 done, n_tokens, chunk, rc);
            return false;
        }
        done += chunk;
    }
    return true;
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
        JNIEnv *env, jobject, jstring jpath, jint n_ctx, jint n_threads, jint n_batch,
        jboolean flash_attn) {
    const std::string path = jstring_to_utf8(env, jpath);
    auto *c = new ZephyrCtx();

    const int64_t t_load = now_ms();

    llama_model_params mp = llama_model_default_params();
    // No GPU backend is compiled into this build (no Vulkan/OpenCL/Metal), so the
    // whole model stays on the CPU. mmap keeps the weights on disk-backed pages
    // (fast start, less RAM); mlock is deliberately off — it hurts on mobile.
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

    const int threads = n_threads > 0 ? n_threads : 4;
    const int requested_batch = n_batch > 0 ? n_batch : 512;
    bool want_flash = flash_attn == JNI_TRUE;
    int ctx_size = n_ctx > 0 ? n_ctx : 8192;
    c->n_threads = threads;

    // Pin compute to the performance cluster before any ggml workers are created.
    setup_big_affinity(c, threads);
    const bool pinned = apply_big_affinity(c);

    int actual_batch = requested_batch;
    int actual_ubatch = std::min(requested_batch, 512);
    const int n_ctx_train = llama_n_ctx_train(c->model);
    // RoPE/YaRN scaling when the requested window is larger than the model's
    // trained window. Within the trained window llama.cpp uses the model's own
    // scaling metadata, so full 32K/128K contexts work natively.

    while (ctx_size >= 2048 && c->ctx == nullptr) {
        // Try the requested batch first, then a smaller one before shrinking the
        // context: 1024 speeds prefill up, but a cheap phone may not allocate it.
        const int batches[2] = {requested_batch, 512};
        const int batch_tries = requested_batch > 512 ? 2 : 1;
        for (int bi = 0; bi < batch_tries && c->ctx == nullptr; ++bi) {
            const int batch = batches[bi];
            const int ubatch = std::min(batch, 512);
            for (int attempt = 0; attempt < 2 && c->ctx == nullptr; ++attempt) {
                const bool fa = want_flash && attempt == 0;
                llama_context_params cp = llama_context_default_params();
                cp.n_ctx = static_cast<uint32_t>(ctx_size);
                cp.n_batch = static_cast<uint32_t>(batch);
                cp.n_ubatch = static_cast<uint32_t>(ubatch);
                cp.n_threads = threads;
                cp.n_threads_batch = threads;
                cp.flash_attn = fa;
                // Q8_0 KV cache roughly halves KV memory and lets longer contexts
                // fit; it needs flash attention, so fall back to F16 without it.
                if (fa) {
                    cp.type_k = GGML_TYPE_Q8_0;
                    cp.type_v = GGML_TYPE_Q8_0;
                }
                if (n_ctx_train > 0 && ctx_size > n_ctx_train) {
                    const float rope_factor = static_cast<float>(ctx_size) / static_cast<float>(n_ctx_train);
                    cp.rope_scaling_type = LLAMA_ROPE_SCALING_TYPE_YARN;
                    cp.rope_freq_scale = 1.0f / rope_factor;
                    cp.yarn_ext_factor = 1.0f;
                    cp.yarn_attn_factor = 1.0f;
                    cp.yarn_beta_fast = 32.0f;
                    cp.yarn_beta_slow = 1.0f;
                    cp.yarn_orig_ctx = static_cast<uint32_t>(n_ctx_train);
                }
                cp.no_perf = true;
                cp.abort_callback = abort_callback;
                cp.abort_callback_data = c;

                c->ctx = llama_new_context_with_model(c->model, cp);
                if (c->ctx != nullptr) {
                    c->flash_attn = fa;
                    actual_batch = batch;
                    actual_ubatch = ubatch;
                    if (batch < requested_batch) {
                        LOGI("context allocated with n_batch=%d (requested %d)", batch, requested_batch);
                    }
                    if (want_flash && !fa) LOGI("flash attention unavailable, retried with it off");
                    break;
                }
                LOGE("context alloc failed at n_ctx=%d n_batch=%d flash=%d",
                     ctx_size, batch, static_cast<int>(fa));
            }
        }
        if (c->ctx != nullptr) break;
        ctx_size /= 2;
    }

    if (c->ctx == nullptr) {
        llama_free_model(c->model);
        delete c;
        return 0;
    }

    c->n_ctx = static_cast<int>(llama_n_ctx(c->ctx));
    c->n_threads = threads;
    c->n_batch = actual_batch;
    c->n_ubatch = actual_ubatch;
    c->load_ms = static_cast<long>(now_ms() - t_load);

    char desc[256] = {0};
    llama_model_desc(c->model, desc, sizeof(desc));
    char cpus[64] = {0};
    if (c->big_cores > 0) {
        size_t used = 0;
        for (int i = 0; i < c->cpu_count && used + 4 < sizeof(cpus); ++i) {
            if (!CPU_ISSET(i, &c->big_mask)) continue;
            const int n = used == 0
                    ? snprintf(cpus, sizeof(cpus), "%d", i)
                    : snprintf(cpus + used, sizeof(cpus) - used, ",%d", i);
            if (n <= 0) break;
            used += static_cast<size_t>(n);
        }
    }
    char affinity[128] = {0};
    snprintf(affinity, sizeof(affinity), "%s%d/%d%s%s",
             pinned ? "" : "off:", c->big_cores, c->cpu_count,
             cpus[0] != '\0' ? " cpus=" : "", cpus);
    char info[768] = {0};
    snprintf(info, sizeof(info),
             "n_ctx=%d n_ctx_train=%d rope=%s kv=%s n_batch=%d n_ubatch=%d threads=%d flash_attn=%d mmap=1 mlock=0 "
             "affinity=%s load_ms=%ld desc=%s",
             c->n_ctx, n_ctx_train,
             (n_ctx_train > 0 && c->n_ctx > n_ctx_train) ? "yarn" : "model",
             c->flash_attn ? "q8_0" : "f16",
             c->n_batch, c->n_ubatch, threads, static_cast<int>(c->flash_attn),
             affinity, c->load_ms, desc);
    c->info = info;
    LOGI("model loaded: %s", info);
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

/** "n_ctx=… n_batch=… threads=… flash_attn=… load_ms=… desc=…" for the [Load] log line. */
extern "C" JNIEXPORT jstring JNICALL
Java_io_zephyr_local_engine_LlamaEngine_nativeModelInfo(JNIEnv *env, jobject, jlong handle) {
    auto *c = reinterpret_cast<ZephyrCtx *>(handle);
    if (!c) return env->NewStringUTF("");
    return env->NewStringUTF(c->info.c_str());
}

/** Drops the cached prompt so the next call starts from an empty KV cache. */
extern "C" JNIEXPORT void JNICALL
Java_io_zephyr_local_engine_LlamaEngine_nativeResetPromptCache(JNIEnv *, jobject, jlong handle) {
    auto *c = reinterpret_cast<ZephyrCtx *>(handle);
    if (!c || !c->ctx) return;
    llama_kv_cache_clear(c->ctx);
    c->cached.clear();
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
    apply_big_affinity(c);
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
        // Keep the head (system prompt + identity/tool rules) and the newest tail.
        // The old code erased only from the front, which silently threw away the
        // system prompt whenever a long chat overflowed the window.
        const int keep_head = std::min(room / 3, 256);
        const int keep_tail = std::max(room - keep_head, 1);
        const int tail_from = static_cast<int>(tokens.size()) - keep_tail;
        LOGI("prompt overflow: %zu tokens, keeping head=%d + tail=%d (room=%d)",
             tokens.size(), keep_head, keep_tail, room);
        tokens.erase(tokens.begin() + keep_head,
                     tokens.begin() + std::max(tail_from, keep_head));
        if (static_cast<int>(tokens.size()) > room) {
            tokens.resize(static_cast<size_t>(room));
        }
    }

    const int64_t t_start = now_ms();

    // ---- prompt cache -----------------------------------------------------
    // The chat prompt is append-only while a conversation grows, so almost the
    // whole prefix is already in the KV cache from the previous call. Reusing it
    // turns prompt processing from O(history) into O(new tokens), which is the
    // difference between a snappy and a sluggish chat.
    size_t common = 0;
    while (common < c->cached.size() && common < tokens.size() &&
           c->cached[common] == tokens[common]) {
        ++common;
    }
    if (common > 0 && common == tokens.size() && common > 0) {
        // Identical prompt: leave the last token out so we get fresh logits.
        --common;
    }
    if (common < c->cached.size()) {
        if (!llama_kv_cache_seq_rm(c->ctx, 0, static_cast<llama_pos>(common), -1)) {
            llama_kv_cache_clear(c->ctx);
            common = 0;
        }
    }
    c->cached.resize(common);

    const int n_prompt_total = static_cast<int>(tokens.size());
    int n_rem = n_prompt_total - static_cast<int>(common);
    const int n_batch_ctx = static_cast<int>(llama_n_batch(c->ctx));
    const int64_t t_prompt = now_ms();
    bool prompt_ok = false;

    if (n_rem > 0) {
        prompt_ok = decode_in_chunks(c, tokens.data() + common, n_rem, common, n_batch_ctx);
    }

    if (!prompt_ok) {
        // Fallback: wipe the cache and process the whole prompt from scratch.
        LOGI("cached prompt decode failed (common=%zu), full reprocess", common);
        llama_kv_cache_clear(c->ctx);
        c->cached.clear();
        common = 0;
        n_rem = n_prompt_total;
        prompt_ok = decode_in_chunks(c, tokens.data(), n_prompt_total, 0, n_batch_ctx);
        if (!prompt_ok) {
            if (c->stop.load(std::memory_order_relaxed)) {
                LOGI("generation stopped during prompt processing");
                const int64_t stopped_ms = now_ms() - t_start;
                jlongArray stopped = env->NewLongArray(8);
                jlong stopped_values[8] = {
                        static_cast<jlong>(n_prompt_total), 0, static_cast<jlong>(stopped_ms), 0,
                        static_cast<jlong>(now_ms() - t_prompt), static_cast<jlong>(common),
                        static_cast<jlong>(n_rem), 0
                };
                env->SetLongArrayRegion(stopped, 0, 8, stopped_values);
                return stopped;
            }
            LOGE("prompt decode failed (tokens=%d, n_batch=%d)", n_prompt_total, n_batch_ctx);
            return nullptr;
        }
    }
    const int64_t prompt_ms = now_ms() - t_prompt;
    c->cached.assign(tokens.begin(), tokens.end());
    c->cached.reserve(static_cast<size_t>(n_prompt_total + max_new + 8));
    int n_past = n_prompt_total;
    const int64_t t_gen = now_ms();
    LOGI("[Gen] prefill: %d/%d tokens in %lld ms (%.1f tok/s), n_batch=%d, threads=%d, big_cores=%d",
         n_rem, n_prompt_total, static_cast<long long>(prompt_ms),
         prompt_ms > 0 ? n_rem * 1000.0 / static_cast<double>(prompt_ms) : 0.0,
         n_batch_ctx, c->n_threads, c->big_cores);

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    sparams.no_perf = true;
    llama_sampler *smpl = llama_sampler_chain_init(sparams);
    if (smpl == nullptr) return nullptr;

    // Sampler chain tuned for small local models:
    //  - repeat penalty over a wider window than the old 64 tokens;
    //  - top-k / top-p / min-p trim the long tail of nonsense tokens;
    //  - DRY prevents phrase-level loops without hurting normal prose;
    //  - temperature <= 0 is real greedy decoding (the old chain still sampled
    //    from raw logits via dist when temperature was 0).
    const float penalty = repeat_penalty > 0.0f ? repeat_penalty : 1.1f;
    const int penalty_window = std::min(128, std::max(32, c->n_ctx / 16));
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(
            llama_n_vocab(c->model), llama_token_eos(c->model), llama_token_nl(c->model),
            penalty_window, penalty, 0.0f, 0.0f, false, false));

    if (temperature <= 0.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        if (top_k > 0) llama_sampler_chain_add(smpl, llama_sampler_init_top_k(top_k));
        if (top_p > 0.0f && top_p < 1.0f) llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p, 1));
        // min-p 0.05 is mild enough for factual answers and removes stray tokens.
        llama_sampler_chain_add(smpl, llama_sampler_init_min_p(0.05f, 1));
        llama_sampler *dry = llama_sampler_init_dry(
                c->model, 0.8f, 1.75f, 2, 2048,
                kDryBreakers, sizeof(kDryBreakers) / sizeof(kDryBreakers[0]));
        if (dry != nullptr) llama_sampler_chain_add(smpl, dry);
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    jclass cb_class = env->GetObjectClass(callback);
    jmethodID on_token = env->GetMethodID(cb_class, "onToken", "(Ljava/lang/String;)V");
    if (on_token == nullptr) {
        llama_sampler_free(smpl);
        return nullptr;
    }

    std::string pending;
    pending.reserve(4096);
    int generated = 0;
    int64_t ttft = 0;

    // Length of the pending suffix that could still become a stop marker. Only
    // this many bytes are held back; ordinary text streams immediately.
    auto stop_suffix_len = [](const std::string &text) -> size_t {
        size_t held = 0;
        for (const char *marker : kGenStopMarkers) {
            const size_t marker_len = std::strlen(marker);
            const size_t limit = std::min(marker_len - 1, text.size());
            for (size_t len = limit; len > 0; --len) {
                if (text.compare(text.size() - len, len, marker, 0, len) == 0) {
                    held = std::max(held, len);
                    break;
                }
            }
        }
        return held;
    };

    auto flush = [&](bool force) {
        size_t cut = force ? pending.size() : utf8_valid_prefix(pending);
        if (!force) {
            const size_t holdback = stop_suffix_len(pending);
            if (cut > holdback) {
                cut -= holdback;
                // Never end the flushed prefix in the middle of a UTF-8 sequence.
                while (cut > 0 && (static_cast<unsigned char>(pending[cut]) & 0xC0) == 0x80) --cut;
            } else {
                cut = 0;
            }
        }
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

    // Returns the earliest complete stop marker in `text`, or nullptr.
    auto find_stop = [](const std::string &text, size_t *at) -> const char * {
        size_t best = std::string::npos;
        const char *hit = nullptr;
        for (const char *marker : kGenStopMarkers) {
            const size_t pos = text.find(marker);
            if (pos != std::string::npos && (hit == nullptr || pos < best)) {
                best = pos;
                hit = marker;
            }
        }
        if (hit != nullptr && at != nullptr) *at = best;
        return hit;
    };

    // One reusable 1-token batch: explicit positions keep the KV cache consistent
    // with `cached`, and there is no per-token allocation.
    llama_batch gb = llama_batch_init(1, 0, 1);
    gb.n_seq_id[0] = 1;
    gb.seq_id[0][0] = 0;
    gb.logits[0] = 1;

    while (generated < max_new && !c->stop.load(std::memory_order_relaxed)) {
        // llama_sampler_sample() already accepts the chosen token internally.
        // Calling accept() a second time corrupted the repeat-penalty history.
        llama_token id = llama_sampler_sample(smpl, c->ctx, -1);
        if (llama_token_is_eog(c->model, id)) {
            LOGI("[Gen] EOS after %d tokens", generated);
            break;
        }

        char buf[512];
        int32_t n_piece = llama_token_to_piece(c->model, id, buf, sizeof(buf), 0, false);
        if (n_piece > 0) {
            if (ttft == 0) ttft = now_ms() - t_start;
            pending.append(buf, static_cast<size_t>(n_piece));

            size_t stop_at = 0;
            const char *marker = find_stop(pending, &stop_at);
            if (marker != nullptr) {
                // Flush only the visible text before the control token and end the
                // turn here instead of feeding the marker back into the KV cache.
                if (stop_at > 0) {
                    jstring piece = utf8_to_jstring(env, pending.substr(0, stop_at));
                    env->CallVoidMethod(callback, on_token, piece);
                    env->DeleteLocalRef(piece);
                    if (env->ExceptionCheck()) env->ExceptionClear();
                }
                LOGI("[Gen] stop marker %s after %d tokens", marker, generated);
                pending.clear();
                break;
            }
            // Keep a short tail so a marker split across pieces is never emitted.
            flush(false);
        }

        ++generated;
        gb.token[0] = id;
        gb.pos[0] = static_cast<llama_pos>(n_past);
        gb.n_tokens = 1;
        if (llama_decode(c->ctx, gb) != 0) break;
        c->cached.push_back(id);
        ++n_past;
    }
    llama_batch_free(gb);

    flush(true);
    llama_sampler_free(smpl);

    const int64_t elapsed = now_ms() - t_start;
    const int64_t gen_ms = now_ms() - t_gen;
    LOGI("[Gen] decode: %d tokens in %lld ms (%.1f tok/s), ttft=%lld ms, elapsed=%lld ms",
         generated, static_cast<long long>(gen_ms),
         gen_ms > 0 ? generated * 1000.0 / static_cast<double>(gen_ms) : 0.0,
         static_cast<long long>(ttft), static_cast<long long>(elapsed));

    jlongArray result = env->NewLongArray(8);
    jlong values[8] = {
            static_cast<jlong>(n_prompt_total),
            static_cast<jlong>(generated),
            static_cast<jlong>(elapsed),
            static_cast<jlong>(ttft),
            static_cast<jlong>(prompt_ms),
            static_cast<jlong>(common),
            static_cast<jlong>(n_rem),
            static_cast<jlong>(gen_ms)
    };
    env->SetLongArrayRegion(result, 0, 8, values);
    return result;
}

/** Changes thread counts on an already allocated context (used by first-launch tuning). */
extern "C" JNIEXPORT void JNICALL
Java_io_zephyr_local_engine_LlamaEngine_nativeSetThreads(
        JNIEnv *, jobject, jlong handle, jint n_threads, jint n_threads_batch) {
    auto *c = reinterpret_cast<ZephyrCtx *>(handle);
    if (c == nullptr || c->ctx == nullptr) return;
    const int threads = n_threads > 0 ? n_threads : c->n_threads;
    const int batch_threads = n_threads_batch > 0 ? n_threads_batch : threads;
    c->n_threads = threads;
    setup_big_affinity(c, threads);
    llama_set_n_threads(c->ctx, threads, batch_threads);
}

/**
 * Grammar-constrained generation at temperature 0 (GBNF), used only for the
 * tiny JSON query the starter model turns a store search into. Returns the raw
 * generated text or null; the Kotlin side validates it and falls back to the
 * deterministic parser on any failure.
 */
extern "C" JNIEXPORT jstring JNICALL
Java_io_zephyr_local_engine_LlamaEngine_nativeGenerateGrammar(
        JNIEnv *env, jobject, jlong handle, jstring jprompt, jstring jgrammar,
        jint max_chars, jint max_tokens) {
    auto *c = reinterpret_cast<ZephyrCtx *>(handle);
    if (c == nullptr || c->ctx == nullptr || c->model == nullptr) return nullptr;
    c->stop.store(false, std::memory_order_relaxed);
    apply_big_affinity(c);

    const std::string prompt = jstring_to_utf8(env, jprompt);
    const std::string grammar = jstring_to_utf8(env, jgrammar);
    if (prompt.empty() || grammar.empty()) return nullptr;

    int32_t needed = llama_tokenize(c->model, prompt.data(), static_cast<int32_t>(prompt.size()),
                                    nullptr, 0, true, true);
    if (needed == 0) return nullptr;
    if (needed < 0) needed = -needed;
    std::vector<llama_token> tokens(static_cast<size_t>(needed) + 8);
    int32_t n_tokens = llama_tokenize(c->model, prompt.data(), static_cast<int32_t>(prompt.size()),
                                      tokens.data(), static_cast<int32_t>(tokens.size()), true, true);
    if (n_tokens <= 0) return nullptr;
    tokens.resize(static_cast<size_t>(n_tokens));

    int max_new = max_tokens > 0 ? max_tokens : 96;
    if (max_new < 16) max_new = 16;
    if (max_new > c->n_ctx - 256) max_new = c->n_ctx - 256;
    if (max_new < 16) max_new = 16;
    int room = c->n_ctx - max_new - 8;
    if (room < 16) room = c->n_ctx / 2;
    if (static_cast<int>(tokens.size()) > room) {
        tokens.erase(tokens.begin(), tokens.end() - room);
    }

    llama_kv_cache_clear(c->ctx);
    c->cached.clear();
    const int n_batch_ctx = static_cast<int>(llama_n_batch(c->ctx));
    if (!decode_in_chunks(c, tokens.data(), static_cast<int>(tokens.size()), 0, n_batch_ctx)) {
        return nullptr;
    }
    c->cached.assign(tokens.begin(), tokens.end());

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    sparams.no_perf = true;
    llama_sampler *smpl = llama_sampler_chain_init(sparams);
    if (smpl == nullptr) return nullptr;
    llama_sampler *gram = llama_sampler_init_grammar(c->model, grammar.c_str(), "root");
    if (gram == nullptr) {
        llama_sampler_free(smpl);
        LOGE("grammar init failed");
        return nullptr;
    }
    llama_sampler_chain_add(smpl, gram);
    llama_sampler_chain_add(smpl, llama_sampler_init_greedy());

    llama_batch gb = llama_batch_init(1, 0, 1);
    gb.n_seq_id[0] = 1;
    gb.seq_id[0][0] = 0;
    gb.logits[0] = 1;
    std::string out;
    const int limit = max_chars > 0 ? max_chars : 512;
    int n_past = static_cast<int>(tokens.size());
    for (int i = 0; i < max_new && !c->stop.load(std::memory_order_relaxed); ++i) {
        const llama_token id = llama_sampler_sample(smpl, c->ctx, -1);
        if (llama_token_is_eog(c->model, id)) break;
        char buf[256];
        const int32_t n_piece = llama_token_to_piece(c->model, id, buf, sizeof(buf), 0, false);
        if (n_piece > 0) out.append(buf, static_cast<size_t>(n_piece));
        if (static_cast<int>(out.size()) > limit) break;
        gb.token[0] = id;
        gb.pos[0] = static_cast<llama_pos>(n_past);
        gb.n_tokens = 1;
        if (llama_decode(c->ctx, gb) != 0) break;
        c->cached.push_back(id);
        ++n_past;
    }
    llama_batch_free(gb);
    llama_sampler_free(smpl);
    LOGI("[Gen] grammar output (%zu bytes): %s", out.size(), out.substr(0, 160).c_str());
    return utf8_to_jstring(env, out);
}
