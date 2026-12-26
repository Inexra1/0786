/*
 * hush_llama_bridge.cpp — JNI bridge for Hush AI
 *
 * Minimal JNI wrapper around llama.cpp for Android ARM64.
 * Tested against llama.cpp b7446. Supports Qwen3 GGUF models.
 *
 * Key design decisions:
 * - Depends only on llama.h (not common.h) to avoid build breakage
 *   across llama.cpp versions. The common/ dir changes constantly.
 * - Uses the sampler chain API (llama_sampler_chain_*) instead of
 *   the removed llama_sampling_* functions.
 * - All token ops go through llama_model_get_vocab() — the old
 *   model-based tokenize/detokenize functions are deprecated.
 * - rope_freq_base = 0 so it reads from GGUF metadata. Qwen3
 *   stores its own RoPE config. Never hardcode this.
 * - LLAMA_BUILD_COMMON=OFF in CMake. We don't need it and it
 *   breaks between releases (arg.h -> common.h rename, etc).
 * - Slot/handle-tracked residency: each loaded model gets its own
 *   slot (model + context + sampler) under a small integer handle,
 *   with one ACTIVE slot that generation runs on. Loading a model
 *   no longer frees the others — Kotlin's ModelRuntime decides via
 *   ModelResidencyPolicy which slots to releaseModel() before a
 *   load, and only ModelRuntime may call these JNI functions. That
 *   Kotlin mutex (held across load/generate/release) is what makes
 *   the slot map safe without locking around generation itself.
 *
 * See CMakeLists.txt for the full build setup.
 */

#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <atomic>
#include <map>
#include <mutex>

#include "llama.h"

#define TAG "HushLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, TAG, __VA_ARGS__)

// ============================================================================
// Global state — numbered model slots, one active at a time
// ============================================================================

namespace {

struct Slot {
    llama_model   *model   = nullptr;
    llama_context *ctx     = nullptr;
    llama_sampler *sampler = nullptr;
    const llama_vocab *vocab = nullptr;  // non-owning pointer from model
};

void free_slot(Slot &slot) {
    if (slot.sampler) { llama_sampler_free(slot.sampler); slot.sampler = nullptr; }
    if (slot.ctx)     { llama_free(slot.ctx);             slot.ctx = nullptr; }
    if (slot.model)   { llama_model_free(slot.model);     slot.model = nullptr; }
    slot.vocab = nullptr;
}

struct BridgeState {
    std::map<int, Slot> slots;          // handle -> slot (node-stable pointers)
    int active_handle = 0;              // 0 = no active slot
    int next_handle   = 1;              // monotonic; 0 is reserved for "none/failure"

    std::atomic<bool> is_generating{false};
    std::atomic<bool> stop_requested{false};

    std::mutex mtx;  // protects slots/active_handle
};

BridgeState g_state;

Slot *find_slot_locked(int handle) {
    auto it = g_state.slots.find(handle);
    return it == g_state.slots.end() ? nullptr : &it->second;
}

// ============================================================================
// Helpers: tokenize / detokenize against an explicit vocab
// ============================================================================

std::vector<llama_token> tokenize(const llama_vocab *vocab, const std::string &text,
                                  bool add_special, bool parse_special) {
    int n = llama_tokenize(vocab,
                           text.c_str(),
                           (int)text.length(),
                           nullptr, 0,
                           add_special,
                           parse_special);
    std::vector<llama_token> tokens(std::abs(n));

    int actual = llama_tokenize(vocab,
                                text.c_str(),
                                (int)text.length(),
                                tokens.data(),
                                (int)tokens.size(),
                                add_special,
                                parse_special);
    if (actual < 0) {
        LOGE("tokenize failed: needed %d tokens", -actual);
        tokens.clear();
    } else {
        tokens.resize(actual);
    }
    return tokens;
}

std::string token_to_piece(const llama_vocab *vocab, llama_token token) {
    char buf[256];
    int n = llama_token_to_piece(vocab, token, buf, sizeof(buf),
                                 0,     // special = 0 (don't render special tokens as text)
                                 true); // render_special = true
    if (n < 0) {
        std::vector<char> big(std::abs(n) + 1);
        n = llama_token_to_piece(vocab, token, big.data(), (int)big.size(), 0, true);
        if (n > 0) return std::string(big.data(), n);
        return "";
    }
    return std::string(buf, n);
}

}  // namespace

// ============================================================================
// JNI: Load model into a new slot (returns handle, 0 on failure)
// ============================================================================

extern "C" JNIEXPORT jint JNICALL
Java_app_hushai_android_NativeBridge_loadModel(
    JNIEnv *env,
    jobject /* this */,
    jstring jModelPath,
    jint    nCtx,       // context size (e.g., 2048 for phone)
    jint    nThreads    // number of CPU threads (e.g., 4)
) {
    // NOTE: previously loaded slots are intentionally NOT freed here.
    // ModelRuntime evicts (releaseModel) exactly what its residency
    // policy planned before calling this.
    llama_backend_init();

    const char *model_path = env->GetStringUTFChars(jModelPath, nullptr);
    LOGI("Loading model into new slot: %s", model_path);

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;      // CPU only on Android (no Metal/CUDA)
    model_params.use_mmap = true;       // Memory-map the GGUF — critical for phones
    model_params.use_mlock = false;     // Don't lock in RAM (let Android manage memory)

    llama_model *model = llama_model_load_from_file(model_path, model_params);
    env->ReleaseStringUTFChars(jModelPath, model_path);

    if (!model) {
        LOGE("Failed to load model");
        return 0;
    }

    Slot slot;
    slot.model = model;
    slot.vocab = llama_model_get_vocab(model);
    if (!slot.vocab) {
        LOGE("Failed to get vocab from model");
        free_slot(slot);
        return 0;
    }

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx       = (uint32_t)nCtx;
    ctx_params.n_batch     = 512;
    ctx_params.n_ubatch    = 512;
    ctx_params.n_threads   = (int32_t)nThreads;
    ctx_params.n_threads_batch = (int32_t)nThreads;
    ctx_params.no_perf     = true;

    // CRITICAL: set to 0 to read from GGUF metadata
    ctx_params.rope_freq_base  = 0.0f;
    ctx_params.rope_freq_scale = 0.0f;

    slot.ctx = llama_new_context_with_model(slot.model, ctx_params);
    if (!slot.ctx) {
        LOGE("Failed to create context (OOM? Try smaller n_ctx or smaller model)");
        free_slot(slot);
        return 0;
    }

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    sparams.no_perf = true;

    slot.sampler = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(slot.sampler,
        llama_sampler_init_penalties(
            64,     // penalty_last_n: look back 64 tokens
            1.1f,   // penalty_repeat
            0.0f,   // penalty_freq
            0.0f    // penalty_present
        ));
    llama_sampler_chain_add(slot.sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(slot.sampler, llama_sampler_init_min_p(0.05f, 1));
    llama_sampler_chain_add(slot.sampler, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(slot.sampler,
        llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    int handle;
    {
        std::lock_guard<std::mutex> lock(g_state.mtx);
        handle = g_state.next_handle++;
        g_state.slots[handle] = slot;
        g_state.active_handle = handle;  // a fresh load becomes active
    }

    LOGI("Model loaded into slot %d. Context: %d tokens, Threads: %d",
         handle, nCtx, nThreads);
    return handle;
}

// ============================================================================
// JNI: Slot management
// ============================================================================

extern "C" JNIEXPORT jboolean JNICALL
Java_app_hushai_android_NativeBridge_activateModel(
    JNIEnv *env, jobject /* this */, jint handle
) {
    std::lock_guard<std::mutex> lock(g_state.mtx);
    if (!find_slot_locked(handle)) return JNI_FALSE;
    g_state.active_handle = handle;
    return JNI_TRUE;
}

extern "C" JNIEXPORT jint JNICALL
Java_app_hushai_android_NativeBridge_getActiveHandle(
    JNIEnv *env, jobject /* this */
) {
    std::lock_guard<std::mutex> lock(g_state.mtx);
    return g_state.active_handle;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_app_hushai_android_NativeBridge_isSlotLoaded(
    JNIEnv *env, jobject /* this */, jint handle
) {
    std::lock_guard<std::mutex> lock(g_state.mtx);
    Slot *slot = find_slot_locked(handle);
    return (slot && slot->model && slot->ctx) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_app_hushai_android_NativeBridge_releaseModel(
    JNIEnv *env, jobject /* this */, jint handle
) {
    // Refuse to free a slot under a running generation. ModelRuntime's
    // mutex already prevents this; this is belt-and-braces against a
    // future direct caller.
    if (g_state.is_generating.load()) return JNI_FALSE;

    std::lock_guard<std::mutex> lock(g_state.mtx);
    auto it = g_state.slots.find(handle);
    if (it == g_state.slots.end()) return JNI_FALSE;
    free_slot(it->second);
    g_state.slots.erase(it);
    if (g_state.active_handle == handle) g_state.active_handle = 0;
    LOGI("Released slot %d (%zu slots remain)", handle, g_state.slots.size());
    return JNI_TRUE;
}

// ============================================================================
// JNI: Generate (streaming via callback) on the ACTIVE slot
// ============================================================================

static jstring safeNewStringUTF(JNIEnv *env, const std::string &str) {
    jbyteArray bytes = env->NewByteArray((jsize)str.size());
    if (!bytes) return env->NewStringUTF("?");
    env->SetByteArrayRegion(bytes, 0, (jsize)str.size(), (const jbyte*)str.data());

    jclass strClass = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(strClass, "<init>", "([BLjava/lang/String;)V");
    jstring encoding = env->NewStringUTF("UTF-8");
    jstring result = (jstring)env->NewObject(strClass, ctor, bytes, encoding);

    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(encoding);
    return result ? result : env->NewStringUTF("?");
}

extern "C" JNIEXPORT jstring JNICALL
Java_app_hushai_android_NativeBridge_generate(
    JNIEnv *env,
    jobject thiz,
    jstring jPrompt,
    jint    maxTokens
) {
    // Capture the active slot under the lock. std::map nodes are stable,
    // and ModelRuntime holds its mutex across generate+evict, so the
    // slot cannot be freed while we run.
    Slot *slot = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_state.mtx);
        slot = find_slot_locked(g_state.active_handle);
    }
    if (!slot || !slot->model || !slot->ctx || !slot->sampler) {
        return env->NewStringUTF("[Error: Model not loaded]");
    }
    llama_context *ctx = slot->ctx;
    llama_sampler *sampler = slot->sampler;
    const llama_vocab *vocab = slot->vocab;

    if (g_state.is_generating.exchange(true)) {
        return env->NewStringUTF("[Error: Generation already in progress]");
    }

    g_state.stop_requested.store(false);
    llama_memory_clear(llama_get_memory(ctx), true);
    llama_sampler_reset(sampler);

    const char *prompt_cstr = env->GetStringUTFChars(jPrompt, nullptr);
    std::string prompt(prompt_cstr);
    env->ReleaseStringUTFChars(jPrompt, prompt_cstr);

    std::vector<llama_token> tokens = tokenize(vocab, prompt, true, true);

    if (tokens.empty()) {
        LOGE("Tokenization produced no tokens");
        g_state.is_generating.store(false);
        return env->NewStringUTF("[Error: Failed to tokenize prompt]");
    }

    LOGD("Prompt tokenized: %zu tokens", tokens.size());

    llama_memory_clear(llama_get_memory(ctx), true);

    int n_batch = 512;
    int n_tokens = (int)tokens.size();
    for (int i = 0; i < n_tokens; i += n_batch) {
        if (g_state.stop_requested.load()) break;
        int chunk = std::min(n_batch, n_tokens - i);
        llama_batch batch = llama_batch_get_one(tokens.data() + i, chunk);
        if (llama_decode(ctx, batch) != 0) {
            LOGE("llama_decode failed at chunk %d/%d", i, n_tokens);
            g_state.is_generating.store(false);
            return env->NewStringUTF("[Error: Failed to process prompt]");
        }
    }

    std::string result;
    int n_decoded = (int)tokens.size();

    jclass cls = env->GetObjectClass(thiz);
    jmethodID onToken = env->GetMethodID(cls, "onToken", "(Ljava/lang/String;)V");

    for (int i = 0; i < maxTokens; i++) {
        if (g_state.stop_requested.load()) {
            LOGD("Generation stopped by user after %d tokens", i);
            break;
        }

        llama_token new_token = llama_sampler_sample(sampler, ctx, -1);
        llama_sampler_accept(sampler, new_token);

        if (llama_token_is_eog(vocab, new_token)) {
            LOGD("Hit EOG token after %d generated tokens", i);
            break;
        }

        std::string piece = token_to_piece(vocab, new_token);
        if (piece.empty()) continue;

        result += piece;

        if (onToken) {
            jstring jPiece = safeNewStringUTF(env, piece);
            env->CallVoidMethod(thiz, onToken, jPiece);
            env->DeleteLocalRef(jPiece);
        }

        llama_batch single = llama_batch_get_one(&new_token, 1);
        if (llama_decode(ctx, single) != 0) {
            LOGE("llama_decode failed at token %d", i);
            break;
        }

        n_decoded++;
    }

    g_state.is_generating.store(false);
    LOGD("Generation complete: %zu chars", result.size());

    return safeNewStringUTF(env, result);
}

// ============================================================================
// JNI: Stop generation
// ============================================================================

extern "C" JNIEXPORT void JNICALL
Java_app_hushai_android_NativeBridge_stopGeneration(
    JNIEnv *env,
    jobject /* this */
) {
    LOGD("Stop requested");
    g_state.stop_requested.store(true);
}

// ============================================================================
// JNI: Release all slots and free the backend
// ============================================================================

extern "C" JNIEXPORT void JNICALL
Java_app_hushai_android_NativeBridge_release(
    JNIEnv *env,
    jobject /* this */
) {
    if (g_state.is_generating.load()) return;

    std::lock_guard<std::mutex> lock(g_state.mtx);
    LOGI("Releasing all model slots");
    for (auto &entry : g_state.slots) free_slot(entry.second);
    g_state.slots.clear();
    g_state.active_handle = 0;
    llama_backend_free();
}

// ============================================================================
// JNI: Check if the active model is loaded
// ============================================================================

extern "C" JNIEXPORT jboolean JNICALL
Java_app_hushai_android_NativeBridge_isModelLoaded(
    JNIEnv *env,
    jobject /* this */
) {
    std::lock_guard<std::mutex> lock(g_state.mtx);
    Slot *slot = find_slot_locked(g_state.active_handle);
    return (slot && slot->model && slot->ctx) ? JNI_TRUE : JNI_FALSE;
}

// ============================================================================
// JNI: Get model info for the active slot
// ============================================================================

extern "C" JNIEXPORT jstring JNICALL
Java_app_hushai_android_NativeBridge_getModelInfo(
    JNIEnv *env,
    jobject /* this */
) {
    std::lock_guard<std::mutex> lock(g_state.mtx);
    Slot *slot = find_slot_locked(g_state.active_handle);
    if (!slot || !slot->model || !slot->vocab) {
        return env->NewStringUTF("No model loaded");
    }

    char desc[256];
    llama_model_desc(slot->model, desc, sizeof(desc));

    int n_vocab = llama_vocab_n_tokens(slot->vocab);
    int n_ctx = (int)llama_n_ctx(slot->ctx);

    std::string info = std::string("Slot ") + std::to_string(g_state.active_handle) +
                       "\nModel: " + desc +
                       "\nVocab: " + std::to_string(n_vocab) +
                       "\nContext: " + std::to_string(n_ctx);

    return env->NewStringUTF(info.c_str());
}
