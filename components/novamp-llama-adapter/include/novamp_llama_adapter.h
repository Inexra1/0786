/*
 * Novamp AI - native llama.cpp inference adapter (stable C ABI).
 *
 * This is the first native inference adapter for Novamp AI. It wraps the
 * public llama.h API of the pinned llama.cpp revision
 * 075e6c75d97b12089026c8cfa78256ae3ba183da behind opaque handles so that
 * future Android JNI code never sees a C++ object or a llama.cpp type.
 *
 * Design contract (see README.md for the full discussion):
 *
 *  - Ownership: an nla_engine owns at most one (model, context, batch)
 *    triple at a time. nla_engine_create allocates the engine;
 *    nla_engine_destroy releases everything the engine owns and invalidates
 *    the handle. Callers must not use a handle after destroy.
 *
 *  - Threading: every operation except nla_cancel, nla_last_error,
 *    nla_model_is_loaded, nla_status_string and nla_api_version is
 *    synchronous and must be called from a single dedicated inference
 *    worker thread - never from the Android main thread. nla_cancel is
 *    explicitly thread-safe and may be called from any thread (including
 *    the main thread and from inside a token callback) to request
 *    cooperative interruption. Concurrent nla_generate/nla_model_load calls
 *    on the same engine return NLA_ERR_BUSY rather than corrupting state.
 *
 *  - Errors: every fallible entry point returns an nla_status. Detail text
 *    is bounded (NLA_ERROR_MESSAGE_CAPACITY bytes) and available through
 *    nla_last_error(). No exceptions, aborts or longjmps cross this ABI.
 *
 *  - Bounds: prompt size, context size and generation length are all
 *    hard-capped by compile-time constants below; no call performs an
 *    allocation proportional to unbounded input.
 *
 *  - Cancellation is cooperative: an in-progress llama.cpp decode step may
 *    finish before the stop is observed.
 */

#ifndef NOVAMP_LLAMA_ADAPTER_H
#define NOVAMP_LLAMA_ADAPTER_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Version of this ABI. Bumped on any incompatible change. */
#define NLA_API_VERSION 1u

/* Hard bounds enforced by the adapter. */
#define NLA_ERROR_MESSAGE_CAPACITY 512u
#define NLA_MAX_PATH_BYTES         4096u
#define NLA_MAX_PROMPT_BYTES       32768u
#define NLA_MIN_CONTEXT_TOKENS     64u
#define NLA_DEFAULT_CONTEXT_TOKENS 512u
#define NLA_MAX_CONTEXT_TOKENS     4096u
#define NLA_MAX_GENERATION_TOKENS  2048u
#define NLA_MAX_TOP_K              65535

/* Opaque engine handle. All state lives behind this type. */
typedef struct nla_engine nla_engine;

/* Status codes. Stable numeric values; never renumber. */
typedef enum nla_status {
    NLA_OK                      = 0,
    NLA_ERR_INVALID_ARGUMENT    = 1,  /* NULL/struct_size/range violation in inputs   */
    NLA_ERR_INVALID_HANDLE      = 2,  /* NULL or destroyed engine                     */
    NLA_ERR_INVALID_PATH        = 3,  /* model path unusable (empty/too long)         */
    NLA_ERR_LOAD_FAILED         = 4,  /* llama.cpp rejected the model file            */
    NLA_ERR_MODEL_RESIDENT      = 5,  /* one resident model/context already exists    */
    NLA_ERR_NOT_LOADED          = 6,  /* operation requires a resident model          */
    NLA_ERR_BUSY                = 7,  /* another load/generate is already running     */
    NLA_ERR_NO_ACTIVE_GENERATION = 8, /* nla_cancel called while nothing is running   */
    NLA_ERR_GENERATION_FAILED   = 9,  /* tokenization/decode/sampling failed          */
    NLA_ERR_CANCELLED           = 10, /* stopped because cancellation was requested    */
    NLA_ERR_LIMIT_EXCEEDED      = 11, /* input exceeds an NLA_* hard bound            */
    NLA_ERR_TOKENIZE_FAILED     = 12, /* llama_tokenize could not encode the prompt   */
    NLA_ERR_INTERNAL            = 13  /* invariant violated; should never happen      */
} nla_status;

/* Why nla_generate stopped. Written to the optional out_stop_reason. */
typedef enum nla_stop_reason {
    NLA_STOP_REASON_UNSET             = 0, /* generate did not run                        */
    NLA_STOP_REASON_MAX_TOKENS        = 1, /* reached params->max_tokens                  */
    NLA_STOP_REASON_END_OF_GENERATION = 2, /* model emitted an end-of-generation token    */
    NLA_STOP_REASON_CANCELLED         = 3, /* cancellation was observed                   */
    NLA_STOP_REASON_CALLBACK_REQUESTED = 4 /* token callback returned non-zero            */
} nla_stop_reason;

/*
 * Streaming sink for generated text. `utf8` is NUL-terminated for
 * convenience and `utf8_len` is its byte length (a token piece may contain
 * embedded content; the buffer is valid only for the duration of the call).
 * Return 0 to continue generation, non-zero to stop (reported as
 * NLA_STOP_REASON_CALLBACK_REQUESTED with status NLA_OK).
 *
 * Only nla_cancel, nla_last_error, nla_status_string and nla_api_version
 * may be called from inside the callback; anything else deadlocks or
 * corrupts the single-worker contract.
 */
typedef int32_t (*nla_token_callback)(void * user_data, const char * utf8, int32_t utf8_len);

/*
 * Load parameters. Always initialise with nla_load_params_default() (or
 * zero the struct and set struct_size) so struct_size can be validated.
 * Passing NULL means "all defaults".
 */
typedef struct nla_load_params {
    uint32_t struct_size;    /* must equal sizeof(nla_load_params)                     */
    uint32_t context_tokens; /* n_ctx for the llama_context; 0 -> NLA_DEFAULT_CONTEXT_ */
                             /* TOKENS; must be within [NLA_MIN_CONTEXT_TOKENS,        */
                             /* NLA_MAX_CONTEXT_TOKENS] otherwise NLA_ERR_LIMIT_...    */
    int32_t  n_threads;      /* <= 0 -> llama.cpp default thread count                 */
} nla_load_params;

/*
 * Generation parameters. Same struct_size rule as nla_load_params.
 *   max_tokens : required, 1..NLA_MAX_GENERATION_TOKENS
 *   temperature: 0 -> greedy decoding; > 0 -> top-k/top-p/temperature/dist chain
 *   top_k      : 0 -> disabled, else 1..NLA_MAX_TOP_K
 *   top_p      : 0 or 1 -> disabled, else (0, 1)
 *   seed       : seed for the distribution sampler (used when temp > 0)
 */
typedef struct nla_gen_params {
    uint32_t struct_size;
    uint32_t max_tokens;
    float    temperature;
    int32_t  top_k;
    float    top_p;
    uint32_t seed;
} nla_gen_params;

/* ------------------------------------------------------------------ */
/* Engine lifetime                                                      */
/* ------------------------------------------------------------------ */

/* Fill *params with adapter defaults. Never fails. */
void nla_load_params_default(nla_load_params * params);
void nla_gen_params_default(nla_gen_params * params);

/*
 * Create an empty engine (no model resident). Initialises the llama.cpp
 * backend on first use process-wide. Returns NLA_OK and a non-NULL handle.
 */
nla_status nla_engine_create(nla_engine ** out_engine);

/*
 * Unloads anything resident, releases the llama.cpp backend when the last
 * engine is destroyed, and frees the handle. After this call the handle is
 * invalid; passing NULL or a non-engine pointer is undefined except for
 * NULL, which returns NLA_ERR_INVALID_HANDLE. Safe to call on an engine
 * whose model failed to load.
 */
nla_status nla_engine_destroy(nla_engine * engine);

/* ------------------------------------------------------------------ */
/* Model lifecycle                                                      */
/* ------------------------------------------------------------------ */

/*
 * Load `model_path` and create the single resident context.
 *
 * Fails with:
 *   NLA_ERR_INVALID_HANDLE   - NULL/destroyed engine
 *   NLA_ERR_INVALID_PATH     - NULL/empty/overlong path
 *   NLA_ERR_INVALID_ARGUMENT - bad struct_size or out-of-range fields
 *   NLA_ERR_LIMIT_EXCEEDED   - context_tokens outside the hard bounds
 *   NLA_ERR_MODEL_RESIDENT   - this engine already holds a model, or
 *                              another engine in this process holds one
 *   NLA_ERR_BUSY             - a load/generate is already running here
 *   NLA_ERR_CANCELLED        - cancelled via nla_cancel during load
 *   NLA_ERR_LOAD_FAILED      - file missing, not a GGUF, corrupt, ...
 *
 * Returns only after the model and context are fully resident; it never
 * reports success early.
 */
nla_status nla_model_load(nla_engine * engine,
                          const char * model_path,
                          const nla_load_params * params);

/*
 * Free the resident model/context/batch. Idempotent: unloading an engine
 * with no model returns NLA_OK, and repeated unloads stay NLA_OK. Blocks
 * until an in-flight nla_generate on this engine finishes (use nla_cancel
 * to interrupt it first if calling from another thread).
 */
nla_status nla_model_unload(nla_engine * engine);

/* 1 if a model+context is resident, else 0. Thread-safe, lock-free. */
int32_t nla_model_is_loaded(const nla_engine * engine);

/* ------------------------------------------------------------------ */
/* Generation                                                           */
/* ------------------------------------------------------------------ */

/*
 * Bounded, streaming text generation over the resident model.
 *
 * `prompt` is a NUL-terminated UTF-8 string of at most
 * NLA_MAX_PROMPT_BYTES bytes. `params` must not be NULL. `callback` must
 * not be NULL. `out_stop_reason` may be NULL.
 *
 * A fresh generation always starts from an empty KV cache. The number of
 * streamed pieces never exceeds params->max_tokens, and prompt tokens plus
 * max_tokens must fit in the resident context (otherwise
 * NLA_ERR_LIMIT_EXCEEDED before any work happens).
 *
 * Returns NLA_OK with a stop reason of MAX_TOKENS, END_OF_GENERATION or
 * CALLBACK_REQUESTED; NLA_ERR_CANCELLED when interrupted; NLA_ERR_BUSY when
 * another operation is running; NLA_ERR_NOT_LOADED without a model;
 * NLA_ERR_GENERATION_FAILED / NLA_ERR_TOKENIZE_FAILED / NLA_ERR_LIMIT_
 * EXCEEDED / NLA_ERR_INVALID_ARGUMENT for the corresponding failures.
 * Partial output may already have been streamed when a non-OK status is
 * returned for a failure that happens mid-generation.
 */
nla_status nla_generate(nla_engine * engine,
                        const char * prompt,
                        const nla_gen_params * params,
                        nla_token_callback callback,
                        void * callback_user_data,
                        nla_stop_reason * out_stop_reason);

/*
 * Request cooperative cancellation of the in-flight load or generate on
 * this engine. Thread-safe: may be called from any thread, including the
 * Android main thread and from inside the token callback. Returns
 * NLA_OK when a cancellation flag was set, or
 * NLA_ERR_NO_ACTIVE_GENERATION when nothing is running. The flag is
 * consumed by the running operation; a cancellation requested before an
 * operation starts has no effect.
 */
nla_status nla_cancel(nla_engine * engine);

/* ------------------------------------------------------------------ */
/* Introspection                                                        */
/* ------------------------------------------------------------------ */

/*
 * Bounded detail for the most recent failing call on this engine ("" if
 * none). The pointer stays valid until the next nla_* call on the same
 * engine. Safe to call from a token callback.
 */
const char * nla_last_error(const nla_engine * engine);

/* Static, never-NULL description of a status code. */
const char * nla_status_string(nla_status status);

/* NLA_API_VERSION of the library that was linked. */
uint32_t nla_api_version(void);

#ifdef __cplusplus
} /* extern "C" */
#endif

#endif /* NOVAMP_LLAMA_ADAPTER_H */
