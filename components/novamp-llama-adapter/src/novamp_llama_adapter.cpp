/*
 * Novamp AI - native llama.cpp inference adapter implementation.
 *
 * Every llama.cpp symbol used here was verified against the pinned public
 * header include/llama.h of llama.cpp commit
 * 075e6c75d97b12089026c8cfa78256ae3ba183da. Notably this revision:
 *   - deprecates llama_decode/llama_batch_init in favour of the
 *     llama_batch_ext + llama_process API (used here),
 *   - exposes llama_model_load_from_file / llama_init_from_model,
 *   - exposes llama_set_abort_callback + llama_context_params.abort_callback,
 *   - exposes llama_sampler_sample (samples AND accepts).
 *
 * Threading model (mirrors the header contract):
 *   - engine->mutex serialises load/unload/generate on one engine;
 *   - engine->active_op (atomic) lets nla_generate/nla_model_load fail
 *     fast with NLA_ERR_BUSY instead of blocking, and lets nla_cancel
 *     decide whether anything is running without taking the mutex;
 *   - engine->cancel_requested (atomic) is the single cancellation flag,
 *     polled by the generation loop, by the llama.cpp progress callback
 *     (load) and by the context abort callback (decode);
 *   - engine->error_mutex (a leaf lock: it never acquires another lock)
 *     guards the last_error buffer. set_error/clear_error/nla_last_error
 *     all take it, so concurrent calls cannot race on the buffer.
 *     nla_last_error copies the text into a thread-local buffer and
 *     returns that copy, so the returned pointer stays valid for the
 *     calling thread even while another thread writes a new error. It
 *     never takes engine->mutex, so it is safe from a token callback;
 *   - engine->loaded_flag (atomic) backs nla_model_is_loaded;
 *   - NO call may run concurrently with nla_engine_destroy on the same
 *     handle: destroy frees the memory, and a freed pointer cannot be
 *     safely detected (the magic field is best-effort only).
 *
 * Process-wide single-model reservation:
 *   g_resident_guard is claimed with compare_exchange BEFORE
 *   llama_model_load_from_file runs, so at most one engine in the process
 *   can be *loading or holding* a model at any time (not merely at most
 *   one can end up resident). Every failure path releases the claim;
 *   unload/destroy release it only after the model, context and batch
 *   have been freed.
 */

#include "novamp_llama_adapter.h"

#include <llama.h>

#include <atomic>
#include <cmath>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

/* The opaque struct declared in the header; defined here so the helpers
 * below can access its members. */
struct nla_engine {
    uint32_t magic;
    std::mutex mutex;
    /* Guards last_error only. Leaf lock: never held while acquiring
     * engine->mutex or g_backend_mutex, so callback reads cannot
     * deadlock against a generation that is holding engine->mutex. */
    mutable std::mutex error_mutex;
    std::atomic<int> active_op; /* ActiveOp */
    std::atomic<bool> cancel_requested;
    std::atomic<bool> loaded_flag;
    llama_model * model;
    llama_context * ctx;
    llama_batch_ext * batch;
    uint32_t context_tokens;
    bool holds_resident_guard; /* guarded by engine->mutex */
    char last_error[NLA_ERROR_MESSAGE_CAPACITY]; /* guarded by error_mutex */
};

namespace {

constexpr uint32_t kEngineMagic = 0x4E4C4131u; /* "NLA1" */

enum class ActiveOp : int {
    None = 0,
    Load = 1,
    Generate = 2,
};

/* Process-wide state: llama.cpp's backend init and the single-resident
 * guarantee are process-global, so they must not be per-engine. */
std::mutex g_backend_mutex;
int g_backend_refcount = 0;
std::atomic<bool> g_resident_guard{false};

/* Best-effort capture of llama.cpp's most recent log line so load failures
 * can surface the upstream reason (bad magic, missing tensor, ...). The
 * adapter installs this via llama_log_set() when the first engine is
 * created. thread_local because llama.cpp logs on the calling thread. */
thread_local char g_last_log_line[NLA_ERROR_MESSAGE_CAPACITY];

void log_capture_callback(enum ggml_log_level /*level*/, const char * text, void * /*user_data*/) {
    if (text == nullptr) {
        return;
    }
    size_t len = strlen(text);
    while (len > 0 && (text[len - 1] == '\n' || text[len - 1] == '\r')) {
        len--;
    }
    if (len >= NLA_ERROR_MESSAGE_CAPACITY) {
        len = NLA_ERROR_MESSAGE_CAPACITY - 1;
    }
    memcpy(g_last_log_line, text, len);
    g_last_log_line[len] = '\0';
}

/* All writes to engine->last_error go through error_mutex. g_last_log_line
 * is thread_local (written by llama.cpp's log callback on whichever thread
 * llama.cpp happens to log from) and is only read here on the calling
 * thread, so appending it cannot race either. */
void set_error(nla_engine * engine, const char * fmt, ...) {
    char detail[NLA_ERROR_MESSAGE_CAPACITY];
    detail[0] = '\0';
    const char * log_line = g_last_log_line; /* this thread's capture */
    {
        va_list args;
        va_start(args, fmt);
        vsnprintf(detail, NLA_ERROR_MESSAGE_CAPACITY, fmt, args);
        va_end(args);
        if (log_line[0] != '\0') {
            size_t used = strlen(detail);
            if (used + 3 < NLA_ERROR_MESSAGE_CAPACITY) {
                snprintf(detail + used, NLA_ERROR_MESSAGE_CAPACITY - used,
                         " | llama.cpp: %.128s", log_line);
            }
        }
    }
    std::lock_guard<std::mutex> lock(engine->error_mutex);
    memcpy(engine->last_error, detail, NLA_ERROR_MESSAGE_CAPACITY);
    /* Keep the buffer NUL-terminated even if detail filled it completely. */
    engine->last_error[NLA_ERROR_MESSAGE_CAPACITY - 1] = '\0';
}

void clear_error(nla_engine * engine) {
    {
        std::lock_guard<std::mutex> lock(engine->error_mutex);
        engine->last_error[0] = '\0';
    }
    g_last_log_line[0] = '\0';
}

bool engine_valid(const nla_engine * engine) {
    return engine != nullptr && engine->magic == kEngineMagic;
}

/* Cancellation poll passed to llama.cpp as the decode abort callback.
 * Returning true aborts the in-progress llama_decode/llama_process. */
bool abort_poll(void * user_data) {
    auto * engine = static_cast<nla_engine *>(user_data);
    return engine != nullptr && engine->cancel_requested.load(std::memory_order_seq_cst);
}

/* Progress callback during model load; returning false aborts the load. */
bool load_progress(float /*progress*/, void * user_data) {
    auto * engine = static_cast<nla_engine *>(user_data);
    /* Keep loading unless cancellation was explicitly requested. */
    return engine == nullptr || !engine->cancel_requested.load(std::memory_order_seq_cst);
}

} // namespace

namespace {

/* Publish an operation with compare-and-swap so a second concurrent
 * load/generate fails fast with NLA_ERR_BUSY instead of racing. The stale
 * cancellation flag is cleared only after the CAS succeeds: nla_cancel
 * only writes when it observes an active op, so it can never clobber the
 * flag of an operation it cannot see. A cancel that lands in the tiny
 * window between CAS and this clear is lost - cancellation is documented
 * as cooperative and best-effort. */
bool try_begin_op(nla_engine * engine, ActiveOp op) {
    int expected = static_cast<int>(ActiveOp::None);
    if (!engine->active_op.compare_exchange_strong(
            expected, static_cast<int>(op), std::memory_order_seq_cst)) {
        return false;
    }
    engine->cancel_requested.store(false, std::memory_order_seq_cst);
    return true;
}

void end_op(nla_engine * engine) {
    engine->active_op.store(static_cast<int>(ActiveOp::None), std::memory_order_seq_cst);
    engine->cancel_requested.store(false, std::memory_order_seq_cst);
}

/* Release this engine's claim on the process-wide single-model slot.
 * Caller must hold engine->mutex. Safe to call on any engine that does
 * not currently hold the claim. */
void release_resident_guard(nla_engine * engine) {
    if (engine->holds_resident_guard) {
        engine->holds_resident_guard = false;
        g_resident_guard.store(false, std::memory_order_seq_cst);
    }
}

/* Tear down resident llama.cpp objects. Caller holds engine->mutex.
 * Ordering contract: the process-wide reservation is released only AFTER
 * every model/context/batch resource has been freed, so another engine
 * can never start loading while this engine's memory is still resident. */
void unload_locked(nla_engine * engine) {
    if (engine->batch != nullptr) {
        llama_batch_ext_free(engine->batch);
        engine->batch = nullptr;
    }
    if (engine->ctx != nullptr) {
        llama_free(engine->ctx);
        engine->ctx = nullptr;
    }
    if (engine->model != nullptr) {
        llama_model_free(engine->model);
        engine->model = nullptr;
    }
    engine->loaded_flag.store(false, std::memory_order_seq_cst);
    engine->context_tokens = 0;
    release_resident_guard(engine); /* last: all resources already freed */
}

bool validate_load_params(const nla_load_params * params, nla_engine * engine, uint32_t * context_tokens) {
    *context_tokens = NLA_DEFAULT_CONTEXT_TOKENS;
    if (params == nullptr) {
        return true;
    }
    if (params->struct_size != sizeof(nla_load_params)) {
        set_error(engine, "nla_load_params.struct_size must be %u, got %u",
                  (unsigned) sizeof(nla_load_params), (unsigned) params->struct_size);
        return false;
    }
    if (params->context_tokens != 0) {
        if (params->context_tokens < NLA_MIN_CONTEXT_TOKENS ||
            params->context_tokens > NLA_MAX_CONTEXT_TOKENS) {
            set_error(engine, "context_tokens %u outside [%u, %u]",
                      (unsigned) params->context_tokens,
                      (unsigned) NLA_MIN_CONTEXT_TOKENS,
                      (unsigned) NLA_MAX_CONTEXT_TOKENS);
            return false;
        }
        *context_tokens = params->context_tokens;
    }
    return true;
}

bool validate_gen_params(const nla_gen_params * params, nla_engine * engine) {
    if (params == nullptr) {
        set_error(engine, "nla_gen_params must not be NULL");
        return false;
    }
    if (params->struct_size != sizeof(nla_gen_params)) {
        set_error(engine, "nla_gen_params.struct_size must be %u, got %u",
                  (unsigned) sizeof(nla_gen_params), (unsigned) params->struct_size);
        return false;
    }
    if (params->max_tokens == 0 || params->max_tokens > NLA_MAX_GENERATION_TOKENS) {
        set_error(engine, "max_tokens %u outside [1, %u]",
                  (unsigned) params->max_tokens, (unsigned) NLA_MAX_GENERATION_TOKENS);
        return false;
    }
    if (!std::isfinite(params->temperature) || params->temperature < 0.0f) {
        set_error(engine, "temperature must be finite and >= 0");
        return false;
    }
    if (params->top_k < 0 || params->top_k > NLA_MAX_TOP_K) {
        set_error(engine, "top_k %d outside [0, %d]", params->top_k, NLA_MAX_TOP_K);
        return false;
    }
    if (!std::isfinite(params->top_p) || params->top_p < 0.0f || params->top_p > 1.0f) {
        set_error(engine, "top_p must be finite and within [0, 1]");
        return false;
    }
    return true;
}

/* Build the sampler chain for one generation. Greedy when temp == 0. */
llama_sampler * build_sampler(const nla_gen_params & params) {
    llama_sampler * chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (chain == nullptr) {
        return nullptr;
    }
    if (params.temperature <= 0.0f) {
        llama_sampler_chain_add(chain, llama_sampler_init_greedy());
        return chain;
    }
    if (params.top_k > 0) {
        llama_sampler_chain_add(chain, llama_sampler_init_top_k(params.top_k));
    }
    if (params.top_p > 0.0f && params.top_p < 1.0f) {
        llama_sampler_chain_add(chain, llama_sampler_init_top_p(params.top_p, 1));
    }
    llama_sampler_chain_add(chain, llama_sampler_init_temp(params.temperature));
    llama_sampler_chain_add(chain, llama_sampler_init_dist(params.seed));
    return chain;
}

/* Decode one batch, translating llama.cpp return codes into statuses.
 * Returns NLA_OK, NLA_ERR_CANCELLED or NLA_ERR_GENERATION_FAILED. */
nla_status process_batch(nla_engine * engine, llama_batch_ext * batch) {
    const int32_t rc = llama_process(engine->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
    if (rc == 0) {
        return NLA_OK;
    }
    if (rc == 2 || engine->cancel_requested.load(std::memory_order_seq_cst)) {
        return NLA_ERR_CANCELLED; /* decode aborted by our abort callback */
    }
    if (rc == 1) {
        set_error(engine, "decode could not find a KV slot; context too small?");
    } else if (rc == -1) {
        set_error(engine, "decode rejected an invalid batch");
    } else {
        set_error(engine, "decode failed with code %d", (int) rc);
    }
    return NLA_ERR_GENERATION_FAILED;
}

/* Detokenise one token into a bounded std::string. */
bool token_to_piece(const llama_vocab * vocab, llama_token token, std::string * out) {
    char buf[512];
    const int32_t n = llama_token_to_piece(vocab, token, buf, (int32_t) sizeof(buf), 0, false);
    if (n >= 0) {
        out->assign(buf, (size_t) n);
        return true;
    }
    /* Piece larger than the scratch buffer: retry with an exact size. */
    const int32_t needed = -n;
    if (needed <= 0 || needed > 4096) {
        return false;
    }
    std::vector<char> big((size_t) needed);
    const int32_t n2 = llama_token_to_piece(vocab, token, big.data(), needed, 0, false);
    if (n2 < 0 || n2 > needed) {
        return false;
    }
    out->assign(big.data(), (size_t) n2);
    return true;
}

} // namespace

/* ------------------------------------------------------------------ */
/* Param defaults                                                       */
/* ------------------------------------------------------------------ */

void nla_load_params_default(nla_load_params * params) {
    if (params == nullptr) {
        return;
    }
    memset(params, 0, sizeof(*params));
    params->struct_size = (uint32_t) sizeof(nla_load_params);
    params->context_tokens = 0; /* -> NLA_DEFAULT_CONTEXT_TOKENS */
    params->n_threads = 0;      /* -> llama.cpp default */
}

void nla_gen_params_default(nla_gen_params * params) {
    if (params == nullptr) {
        return;
    }
    memset(params, 0, sizeof(*params));
    params->struct_size = (uint32_t) sizeof(nla_gen_params);
    params->max_tokens = 128;
    params->temperature = 0.0f; /* greedy by default: deterministic tests */
    params->top_k = 0;
    params->top_p = 0.0f;
    params->seed = 1234u;
}

/* ------------------------------------------------------------------ */
/* Engine lifetime                                                      */
/* ------------------------------------------------------------------ */

nla_status nla_engine_create(nla_engine ** out_engine) {
    if (out_engine == nullptr) {
        return NLA_ERR_INVALID_ARGUMENT;
    }
    *out_engine = nullptr;

    {
        std::lock_guard<std::mutex> lock(g_backend_mutex);
        if (g_backend_refcount == 0) {
            g_last_log_line[0] = '\0';
            llama_log_set(log_capture_callback, nullptr);
            llama_backend_init();
        }
        g_backend_refcount++;
    }

    auto * engine = new (std::nothrow) nla_engine();
    if (engine == nullptr) {
        std::lock_guard<std::mutex> lock(g_backend_mutex);
        if (--g_backend_refcount == 0) {
            llama_backend_free();
        }
        return NLA_ERR_INTERNAL;
    }

    engine->magic = kEngineMagic;
    engine->active_op.store(static_cast<int>(ActiveOp::None), std::memory_order_seq_cst);
    engine->cancel_requested.store(false, std::memory_order_seq_cst);
    engine->loaded_flag.store(false, std::memory_order_seq_cst);
    engine->model = nullptr;
    engine->ctx = nullptr;
    engine->batch = nullptr;
    engine->context_tokens = 0;
    engine->holds_resident_guard = false;
    engine->last_error[0] = '\0';

    *out_engine = engine;
    return NLA_OK;
}

nla_status nla_engine_destroy(nla_engine * engine) {
    /* Only NULL is safely detectable. A destroyed handle points at freed
     * memory: passing it here is undefined behaviour (reading magic may
     * crash or spuriously succeed if the memory was reused). The caller
     * must guarantee that no other call is in flight on this handle. */
    if (engine == nullptr) {
        return NLA_ERR_INVALID_HANDLE;
    }
    if (engine->magic != kEngineMagic) {
        return NLA_ERR_INVALID_HANDLE; /* best effort, not guaranteed */
    }

    {
        std::lock_guard<std::mutex> lock(engine->mutex);
        unload_locked(engine); /* also releases the process-wide claim */
        engine->magic = 0; /* best-effort poison for stale-handle checks */
    }
    delete engine;

    std::lock_guard<std::mutex> lock(g_backend_mutex);
    if (--g_backend_refcount == 0) {
        llama_log_set(nullptr, nullptr);
        llama_backend_free();
    }
    return NLA_OK;
}

/* ------------------------------------------------------------------ */
/* Model lifecycle                                                      */
/* ------------------------------------------------------------------ */

nla_status nla_model_load(nla_engine * engine,
                          const char * model_path,
                          const nla_load_params * params) {
    if (!engine_valid(engine)) {
        return NLA_ERR_INVALID_HANDLE;
    }
    clear_error(engine);

    if (model_path == nullptr || model_path[0] == '\0') {
        set_error(engine, "model path is NULL or empty");
        return NLA_ERR_INVALID_PATH;
    }
    const size_t path_len = strlen(model_path);
    if (path_len >= NLA_MAX_PATH_BYTES) {
        set_error(engine, "model path longer than %u bytes", (unsigned) NLA_MAX_PATH_BYTES);
        return NLA_ERR_INVALID_PATH;
    }

    uint32_t context_tokens = 0;
    if (!validate_load_params(params, engine, &context_tokens)) {
        return (params != nullptr && params->struct_size != sizeof(nla_load_params))
                   ? NLA_ERR_INVALID_ARGUMENT
                   : NLA_ERR_LIMIT_EXCEEDED;
    }
    /* Publish ourselves as loading before touching shared state. */
    if (!try_begin_op(engine, ActiveOp::Load)) {
        return NLA_ERR_BUSY; /* load or generate already running */
    }
    std::lock_guard<std::mutex> lock(engine->mutex);

    if (engine->loaded_flag.load(std::memory_order_seq_cst)) {
        set_error(engine, "a model is already resident; unload it first");
        end_op(engine);
        return NLA_ERR_MODEL_RESIDENT;
    }

    /* Reserve the process-wide single-model slot BEFORE any model memory
     * is read. From this point until the matching release, no other engine
     * in this process may begin loading: two large models can never be
     * resident or loading simultaneously. Every failure path below must
     * call release_resident_guard(); success keeps the claim. */
    bool expected = false;
    if (!g_resident_guard.compare_exchange_strong(expected, true,
                                                  std::memory_order_seq_cst)) {
        set_error(engine,
                  "another engine in this process is already loading or holding a model");
        end_op(engine);
        return NLA_ERR_MODEL_RESIDENT;
    }
    engine->holds_resident_guard = true;

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0; /* CPU-only: no GPU/Vulkan/NNAPI assumption */
    model_params.check_tensors = true;
    model_params.progress_callback = load_progress;
    model_params.progress_callback_user_data = engine;

    llama_model * model = llama_model_load_from_file(model_path, model_params);
    if (model == nullptr) {
        const bool cancelled = engine->cancel_requested.load(std::memory_order_seq_cst);
        if (cancelled) {
            set_error(engine, "model load cancelled");
            release_resident_guard(engine);
            end_op(engine);
            return NLA_ERR_CANCELLED;
        }
        set_error(engine, "failed to load model from '%.400s'", model_path);
        release_resident_guard(engine);
        end_op(engine);
        return NLA_ERR_LOAD_FAILED;
    }

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = context_tokens;
    ctx_params.n_batch = context_tokens;
    ctx_params.n_ubatch = context_tokens < 512u ? context_tokens : 512u;
    ctx_params.n_seq_max = 1; /* one sequence: single-resident design */
    ctx_params.embeddings = false;
    if (params != nullptr && params->n_threads > 0) {
        ctx_params.n_threads = params->n_threads;
        ctx_params.n_threads_batch = params->n_threads;
    }
    ctx_params.abort_callback = abort_poll;
    ctx_params.abort_callback_data = engine;

    llama_context * ctx = llama_init_from_model(model, ctx_params);
    if (ctx == nullptr) {
        llama_model_free(model);
        set_error(engine, "failed to create llama context (n_ctx=%u)", (unsigned) context_tokens);
        release_resident_guard(engine);
        end_op(engine);
        return NLA_ERR_LOAD_FAILED;
    }

    llama_batch_ext * batch = llama_batch_ext_init(ctx);
    if (batch == nullptr) {
        llama_free(ctx);
        llama_model_free(model);
        set_error(engine, "failed to allocate decode batch");
        release_resident_guard(engine);
        end_op(engine);
        return NLA_ERR_INTERNAL;
    }

    /* Success: the reservation claimed before loading stays claimed and
     * now guards this resident model. unload/destroy release it only
     * after the resources below have been freed (see unload_locked). */
    engine->model = model;
    engine->ctx = ctx;
    engine->batch = batch;
    engine->context_tokens = context_tokens;
    engine->loaded_flag.store(true, std::memory_order_seq_cst);
    end_op(engine);
    return NLA_OK;
}

nla_status nla_model_unload(nla_engine * engine) {
    if (!engine_valid(engine)) {
        return NLA_ERR_INVALID_HANDLE;
    }
    clear_error(engine);
    std::lock_guard<std::mutex> lock(engine->mutex);
    unload_locked(engine); /* idempotent */
    return NLA_OK;
}

int32_t nla_model_is_loaded(const nla_engine * engine) {
    if (engine == nullptr) {
        return 0;
    }
    if (engine->magic != kEngineMagic) {
        return 0; /* best effort: a destroyed handle is UB, see header */
    }
    return engine->loaded_flag.load(std::memory_order_seq_cst) ? 1 : 0;
}

/* ------------------------------------------------------------------ */
/* Generation                                                           */
/* ------------------------------------------------------------------ */

nla_status nla_generate(nla_engine * engine,
                        const char * prompt,
                        const nla_gen_params * params,
                        nla_token_callback callback,
                        void * callback_user_data,
                        nla_stop_reason * out_stop_reason) {
    if (out_stop_reason != nullptr) {
        *out_stop_reason = NLA_STOP_REASON_UNSET;
    }
    if (!engine_valid(engine)) {
        return NLA_ERR_INVALID_HANDLE;
    }
    clear_error(engine);

    if (prompt == nullptr) {
        set_error(engine, "prompt must not be NULL");
        return NLA_ERR_INVALID_ARGUMENT;
    }
    if (callback == nullptr) {
        set_error(engine, "token callback must not be NULL");
        return NLA_ERR_INVALID_ARGUMENT;
    }
    if (!validate_gen_params(params, engine)) {
        return NLA_ERR_INVALID_ARGUMENT;
    }

    const size_t prompt_len = strnlen(prompt, (size_t) NLA_MAX_PROMPT_BYTES + 1);
    if (prompt_len > NLA_MAX_PROMPT_BYTES) {
        set_error(engine, "prompt longer than %u bytes", (unsigned) NLA_MAX_PROMPT_BYTES);
        return NLA_ERR_LIMIT_EXCEEDED;
    }

    if (!try_begin_op(engine, ActiveOp::Generate)) {
        return NLA_ERR_BUSY; /* load or generate already running */
    }
    std::lock_guard<std::mutex> lock(engine->mutex);

    if (!engine->loaded_flag.load(std::memory_order_seq_cst)) {
        end_op(engine);
        set_error(engine, "no resident model; call nla_model_load first");
        return NLA_ERR_NOT_LOADED;
    }

    llama_context * ctx = engine->ctx;
    llama_batch_ext * batch = engine->batch;
    const llama_vocab * vocab = llama_model_get_vocab(engine->model);

    /* Tokenise with BOS/EOS handling as configured by the model.
     * llama.h: a negative result is the count that would have been needed. */
    const int32_t needed = llama_tokenize(vocab, prompt, (int32_t) prompt_len,
                                          nullptr, 0, true, false);
    if (needed == INT32_MIN) {
        set_error(engine, "prompt tokenisation overflowed");
        end_op(engine);
        return NLA_ERR_TOKENIZE_FAILED;
    }
    const int32_t n_prompt = needed < 0 ? -needed : needed;
    if (n_prompt <= 0) {
        set_error(engine, "prompt tokenised to %d tokens", (int) n_prompt);
        end_op(engine);
        return NLA_ERR_TOKENIZE_FAILED;
    }
    if ((int64_t) n_prompt + (int64_t) params->max_tokens > (int64_t) engine->context_tokens) {
        set_error(engine, "prompt tokens (%d) + max_tokens (%u) exceed context (%u)",
                  (int) n_prompt, (unsigned) params->max_tokens,
                  (unsigned) engine->context_tokens);
        end_op(engine);
        return NLA_ERR_LIMIT_EXCEEDED;
    }

    std::vector<llama_token> tokens((size_t) n_prompt);
    const int32_t got = llama_tokenize(vocab, prompt, (int32_t) prompt_len,
                                       tokens.data(), n_prompt, true, false);
    if (got < 0 || got > n_prompt) {
        set_error(engine, "prompt tokenisation failed (code %d)", (int) got);
        end_op(engine);
        return NLA_ERR_TOKENIZE_FAILED;
    }
    tokens.resize((size_t) got);

    /* Fresh session every call: clear KV cache and positions. */
    llama_memory_clear(llama_get_memory(ctx), true);
    llama_pos n_past = 0;

    /* Feed the prompt in chunks of at most n_batch tokens. */
    const int32_t n_batch = (int32_t) llama_n_batch(ctx);
    size_t offset = 0;
    while (offset < tokens.size()) {
        if (engine->cancel_requested.load(std::memory_order_seq_cst)) {
            if (out_stop_reason != nullptr) {
                *out_stop_reason = NLA_STOP_REASON_CANCELLED;
            }
            set_error(engine, "cancelled before prompt processing completed");
            end_op(engine);
            return NLA_ERR_CANCELLED;
        }

        llama_batch_ext_clear(batch);
        const size_t remaining = tokens.size() - offset;
        const size_t chunk = remaining < (size_t) n_batch ? remaining : (size_t) n_batch;
        const bool last_chunk = (offset + chunk == tokens.size());

        for (size_t j = 0; j < chunk; ++j) {
            const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[offset + j]);
            if (idx < 0) {
                set_error(engine, "batch rejected token %d", (int) idx);
                end_op(engine);
                return NLA_ERR_INTERNAL;
            }
            const llama_pos pos = n_past + (llama_pos) j;
            if (!llama_batch_ext_set_pos(batch, idx, &pos)) {
                set_error(engine, "batch rejected position for token %zu", offset + j);
                end_op(engine);
                return NLA_ERR_INTERNAL;
            }
            if (last_chunk && j + 1 == chunk) {
                /* Ask for logits only on the final prompt token. */
                if (!llama_batch_ext_set_output_logits(batch, idx, true)) {
                    set_error(engine, "batch rejected logits request for final prompt token");
                    end_op(engine);
                    return NLA_ERR_INTERNAL;
                }
            }
        }

        const nla_status st = process_batch(engine, batch);
        if (st != NLA_OK) {
            const bool cancelled = (st == NLA_ERR_CANCELLED);
            if (cancelled && out_stop_reason != nullptr) {
                *out_stop_reason = NLA_STOP_REASON_CANCELLED;
            }
            if (cancelled) {
                set_error(engine, "cancelled during prompt processing");
                end_op(engine);
                return NLA_ERR_CANCELLED;
            }
            end_op(engine);
            return st;
        }
        n_past += (llama_pos) chunk;
        offset += chunk;
    }

    llama_sampler * sampler = build_sampler(*params);
    if (sampler == nullptr) {
        set_error(engine, "failed to create sampler chain");
        end_op(engine);
        return NLA_ERR_INTERNAL;
    }

    nla_status status = NLA_OK;
    nla_stop_reason reason = NLA_STOP_REASON_UNSET;
    std::string piece;

    for (uint32_t step = 0; step < params->max_tokens; ++step) {
        if (engine->cancel_requested.load(std::memory_order_seq_cst)) {
            status = NLA_ERR_CANCELLED;
            reason = NLA_STOP_REASON_CANCELLED;
            set_error(engine, "cancelled after %u token(s)", (unsigned) step);
            break;
        }

        /* Single output per decode: -1 addresses the last (only) output. */
        const llama_token token = llama_sampler_sample(sampler, ctx, -1);

        if (llama_vocab_is_eog(vocab, token)) {
            reason = NLA_STOP_REASON_END_OF_GENERATION;
            break;
        }

        if (!token_to_piece(vocab, token, &piece)) {
            status = NLA_ERR_GENERATION_FAILED;
            set_error(engine, "failed to detokenise token %d", (int) token);
            break;
        }

        /* Always invoke the callback (even for empty pieces) so callers can
         * count consumed steps deterministically. */
        {
            const int32_t stop = callback(callback_user_data, piece.data(),
                                          (int32_t) piece.size());
            if (stop != 0) {
                reason = NLA_STOP_REASON_CALLBACK_REQUESTED;
                break;
            }
        }

        /* Append the sampled token at position n_past and continue. */
        llama_batch_ext_clear(batch);
        const int32_t idx = llama_batch_ext_add_token(batch, 0, token);
        if (idx < 0) {
            status = NLA_ERR_INTERNAL;
            set_error(engine, "batch rejected sampled token %d", (int) token);
            break;
        }
        const llama_pos pos = n_past;
        if (!llama_batch_ext_set_pos(batch, idx, &pos) ||
            !llama_batch_ext_set_output_logits(batch, idx, true)) {
            status = NLA_ERR_INTERNAL;
            set_error(engine, "batch rejected sampled-token metadata");
            break;
        }

        const nla_status st = process_batch(engine, batch);
        if (st == NLA_ERR_CANCELLED) {
            status = NLA_ERR_CANCELLED;
            reason = NLA_STOP_REASON_CANCELLED;
            set_error(engine, "cancelled during decode");
            break;
        }
        if (st != NLA_OK) {
            status = st;
            break;
        }
        n_past += 1;

        if (step + 1 == params->max_tokens) {
            reason = NLA_STOP_REASON_MAX_TOKENS;
        }
    }

    llama_sampler_free(sampler);
    end_op(engine);

    if (out_stop_reason != nullptr) {
        *out_stop_reason = reason;
    }
    return status;
}

nla_status nla_cancel(nla_engine * engine) {
    if (!engine_valid(engine)) {
        return NLA_ERR_INVALID_HANDLE;
    }
    if (engine->active_op.load(std::memory_order_seq_cst) ==
        static_cast<int>(ActiveOp::None)) {
        set_error(engine, "no active load or generation to cancel");
        return NLA_ERR_NO_ACTIVE_GENERATION;
    }
    engine->cancel_requested.store(true, std::memory_order_seq_cst);
    return NLA_OK;
}

/* ------------------------------------------------------------------ */
/* Introspection                                                        */
/* ------------------------------------------------------------------ */

const char * nla_last_error(const nla_engine * engine) {
    /* Thread-local copy: the returned pointer is owned by the calling
     * thread and stays valid until this thread's next nla_last_error call.
     * Copying under error_mutex makes concurrent set_error/clear_error
     * from other threads safe; only error_mutex is taken (never
     * engine->mutex), so this is callable from inside a token callback. */
    static thread_local char tls_copy[NLA_ERROR_MESSAGE_CAPACITY];
    tls_copy[0] = '\0';
    if (engine == nullptr) {
        return tls_copy;
    }
    if (engine->magic != kEngineMagic) {
        return tls_copy; /* best effort: a destroyed handle is UB */
    }
    std::lock_guard<std::mutex> lock(engine->error_mutex);
    memcpy(tls_copy, engine->last_error, NLA_ERROR_MESSAGE_CAPACITY);
    tls_copy[NLA_ERROR_MESSAGE_CAPACITY - 1] = '\0';
    return tls_copy;
}

const char * nla_status_string(nla_status status) {
    switch (status) {
        case NLA_OK:                       return "ok";
        case NLA_ERR_INVALID_ARGUMENT:     return "invalid argument";
        case NLA_ERR_INVALID_HANDLE:       return "invalid handle";
        case NLA_ERR_INVALID_PATH:         return "invalid model path";
        case NLA_ERR_LOAD_FAILED:          return "model load failed";
        case NLA_ERR_MODEL_RESIDENT:       return "model already resident";
        case NLA_ERR_NOT_LOADED:           return "no resident model";
        case NLA_ERR_BUSY:                 return "operation already in progress";
        case NLA_ERR_NO_ACTIVE_GENERATION: return "no active generation";
        case NLA_ERR_GENERATION_FAILED:    return "generation failed";
        case NLA_ERR_CANCELLED:            return "cancelled";
        case NLA_ERR_LIMIT_EXCEEDED:       return "limit exceeded";
        case NLA_ERR_TOKENIZE_FAILED:      return "tokenization failed";
        case NLA_ERR_INTERNAL:             return "internal error";
    }
    return "unknown status";
}

uint32_t nla_api_version(void) {
    return NLA_API_VERSION;
}
