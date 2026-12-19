# novamp-llama-adapter

First native inference adapter for Novamp AI: a small C++ wrapper around the
pinned llama.cpp public `llama.h` API, exposing a stable C ABI with opaque
handles so future Android JNI code never sees a C++ or llama.cpp type.

**Status:** host-tested (Linux x86_64) against a synthetic tiny GGUF fixture.
No Android/ARM64 build and no real-model inference has been performed or is
claimed by this component. See [Limitations](#limitations).

## Pinned upstream

- Repository: <https://github.com/ggml-org/llama.cpp>
- Commit: `075e6c75d97b12089026c8cfa78256ae3ba183da`
- Tarball sha256 (verified by `scripts/build_and_test_host.sh`):
  `9c274bb7e279146402713112c75de6031f7200760717466f4ea14c2fc50ffb32`

Every llama.cpp symbol used by `src/novamp_llama_adapter.cpp` was verified
against the headers of that exact revision. Notable pinned-API facts this
adapter depends on:

- `llama_decode`/`llama_batch_init` are `DEPRECATED` there; the adapter uses
  the replacement `llama_batch_ext_*` + `llama_process(...,
  LLAMA_PROCESS_TYPE_DECODE, ...)` API.
- Model/context creation is `llama_model_load_from_file` +
  `llama_init_from_model` (not the older `llama_load_model_from_file`).
- Cooperative abort is available through
  `llama_context_params.abort_callback` and `llama_set_abort_callback`
  (CPU execution only - which matches the CPU-only target).
- Sampling goes through `llama_sampler_*` chains and
  `llama_sampler_sample` (which samples *and* accepts).
- Tokenization: `llama_tokenize` / `llama_token_to_piece` /
  `llama_vocab_is_eog` via `llama_model_get_vocab`.

## Layout

```
components/novamp-llama-adapter/
├── CMakeLists.txt                 # builds adapter + tests against a pinned checkout
├── include/novamp_llama_adapter.h # the stable C ABI (C99, extern "C")
├── src/novamp_llama_adapter.cpp   # implementation (only file including llama.h)
├── scripts/build_and_test_host.sh # download+verify pin, build, ctest (host only)
└── tests/
    ├── nla_test.h                 # tiny harness (exit 0/1/77)
    ├── make_tiny_gguf.py          # synthetic fixture generator (not a model download)
    ├── test_lifecycle.c           # create/destroy, null handles, defaults
    ├── test_load_errors.c         # invalid paths, corrupt GGUF, unload idempotence
    ├── test_generate_bounds.c     # prompt/context/token bounds
    ├── test_cancel.c              # idle cancel, mid-generation cancel, BUSY
    └── test_generation.c          # bounded generation, reload cycles, residency
```

## Build and test (host)

Requires: cmake >= 3.20, a C/C++ toolchain, python3 + numpy/pyyaml (for the
fixture generator), curl, tar. llama.cpp source is fetched and verified at
runtime; it is never vendored.

```sh
bash components/novamp-llama-adapter/scripts/build_and_test_host.sh
```

The script builds everything under `$TMPDIR` by default (override with
`NOVAMP_ADAPTER_BUILD_DIR`), runs `ctest`, and prints pass/fail per suite.
Suites that need the synthetic fixture exit 77 (ctest SKIP) when Python is
unavailable.

## C ABI summary

| Function | Purpose |
| --- | --- |
| `nla_engine_create` / `nla_engine_destroy` | engine lifetime (refcounted backend init) |
| `nla_model_load` / `nla_model_unload` / `nla_model_is_loaded` | one resident model+context |
| `nla_generate` | bounded streaming generation (token callback) |
| `nla_cancel` | thread-safe cooperative cancellation |
| `nla_last_error` / `nla_status_string` / `nla_api_version` | explicit error reporting |

Hard bounds (compile-time, enforced before any work):

- prompt ≤ `NLA_MAX_PROMPT_BYTES` (32 KiB)
- context ∈ [`NLA_MIN_CONTEXT_TOKENS`, `NLA_MAX_CONTEXT_TOKENS`] (64..4096)
- `max_tokens` ∈ [1, `NLA_MAX_GENERATION_TOKENS`] (2048)
- prompt tokens + `max_tokens` must fit the resident context
- error text ≤ `NLA_ERROR_MESSAGE_CAPACITY` (512 bytes)

Status codes are explicit enums with stable numeric values; the failing call
always returns a status, and detail (including the llama.cpp log line when
one exists) is available via `nla_last_error()`.

## Ownership

- An `nla_engine` owns at most one `(llama_model, llama_context,
  llama_batch_ext)` triple. `nla_model_load` returns only after everything
  is resident; `nla_model_unload` frees it and is idempotent;
  `nla_engine_destroy` releases whatever is left and invalidates the handle
  (use after destroy is undefined; NULL handles are rejected, not crashed).
- A process-wide guard additionally guarantees **at most one resident model
  across all engines** in the process: a second engine's `nla_model_load`
  fails with `NLA_ERR_MODEL_RESIDENT` until the first unloads.
- The llama.cpp backend is initialised on first `nla_engine_create` and
  freed on last `nla_engine_destroy` (refcounted).

## Thread-safety contract

- **Single-worker rule:** `nla_model_load`, `nla_model_unload` and
  `nla_generate` are synchronous and must all run on one dedicated
  inference worker thread - never on the Android main thread. This matches
  the synchronous `ModelBackend` trait in `novamp-runtime`.
- **Any-thread functions:** `nla_cancel`, `nla_last_error`,
  `nla_model_is_loaded`, `nla_status_string`, `nla_api_version`.
- **Concurrency behaviour:** a second `nla_generate`/`nla_model_load` while
  one is running returns `NLA_ERR_BUSY` (fast-path CAS, no blocking).
  `nla_model_unload` called while a generation is running on *another*
  thread blocks until that generation finishes (cancel first to interrupt).
- **Inside the token callback:** only `nla_cancel` and `nla_last_error`
  may be called; calling load/unload/generate from the callback deadlocks
  on the engine mutex.
- Internally: one `std::mutex` serialises state changes; `active_op` and
  `cancel_requested` are seq_cst atomics.

## Cancellation semantics

- `nla_cancel` sets a flag only when a load/generate is active, otherwise
  `NLA_ERR_NO_ACTIVE_GENERATION`.
- The flag is polled (1) between generation steps, (2) by the llama.cpp
  decode abort callback inside a running `llama_process`, and (3) by the
  model-load progress callback.
- Cancellation is **cooperative**: an in-flight decode step may complete
  before the stop is observed. A cancel landing in the few instructions
  between operation start and its flag reset can be lost; callers that need
  a guarantee should cancel, then confirm via the returned status/stop
  reason.
- A cancelled `nla_generate` returns `NLA_ERR_CANCELLED` +
  `NLA_STOP_REASON_CANCELLED`; the engine stays loaded and usable.

## Mapping to the existing Rust architecture

The Rust side (`components/novamp-runtime`, `novamp-orchestrator`) defines:

```rust
pub trait ModelBackend {
    fn load(&mut self, model: ModelKind) -> Result<(), BackendError>;
    fn unload(&mut self, model: ModelKind) -> Result<(), BackendError>;
    fn infer(&mut self, model: ModelKind, input: &str,
             cancellation: &CancellationToken) -> Result<String, BackendError>;
}
```

Intended (future, not included here) FFI bridge:

| Rust | C ABI |
| --- | --- |
| `ModelBackend::load` | `nla_model_load` (after `ModelKind` → validated app-private path) |
| `ModelBackend::unload` | `nla_model_unload` |
| `ModelBackend::infer` + `CancellationToken` | `nla_generate` + `nla_cancel` (token polled from the token callback / cancel flag) |
| `BackendError { operation, message }` | `nla_status` → operation, `nla_last_error()` → message (bounded) |
| orchestrator's single-resident lifecycle | adapter's per-engine + process-wide resident guard |

The orchestrator already serialises load/infer/unload through
`execute_next`; the adapter's `NLA_ERR_BUSY`/`NLA_ERR_MODEL_RESIDENT`
statuses are backstops, not substitutes for that sequencing. Memory
admission (`MemoryPolicy`) must still run *before* `nla_model_load`; this
adapter does not measure or reserve RAM.

## Relationship to existing scripts/docs

- `tools/build-llama-android.sh` and `docs/LLAMA-CPP-INTEGRATION.md` (on the
  `chatgpt/foundation-docs` branch) are **not modified** by this component.
  This host script only adds a local x86_64 test path.
- This component adds no network listener, requires no root, and downloads
  no model: the only test "model" is a locally generated synthetic GGUF
  (random weights, ~8 MB, built into the test directory, never committed).

## Tests

| Suite | Covers |
| --- | --- |
| `test_lifecycle` | init/destruction, repeated cycles, NULL handles, defaults, status strings |
| `test_load_errors` | invalid/missing/directory/garbage/corrupt-GGUF paths, param validation, repeated unload, error text, `NOT_LOADED`/`INVALID_*` propagation |
| `test_generate_bounds` | prompt byte cap, context-fit limit, stop-reason reset |
| `test_cancel` | idle cancel, mid-generation cancel (deterministic blocking callback), `BUSY` under concurrency, external-thread cancel, post-cancel recovery |
| `test_generation` | bounded output, stop reasons, callback stop, temperature path, 3× load/generate/unload cycles, single-resident enforcement, error clearing |

## Limitations

- **No Android/ARM64 build was performed** (no NDK in this environment);
  the CPU-only CMake configuration mirrors the NDK script's flags, but
  cross-compilation is unverified here.
- **No real model was run.** Generation tests use a synthetic 1-layer
  random-weight GGUF; output text is meaningless by construction.
- Tests run on the build host (x86_64). Numerical/argmax behaviour of the
  synthetic model may differ on ARM64; assertions that depend on exact
  greedy choices degrade to skips where possible.
- `nla_generate` reuses the model's own chat/instruction conventions only
  as far as plain tokenization (no chat template application yet).
- The Rust `ModelBackend` FFI bridge and JNI layer are **not** part of this
  change; they are future work as listed in `docs/LLAMA-CPP-INTEGRATION.md`.
- Use-after-free of a destroyed handle cannot be fully detected (the
  handle is freed); only NULL and poisoned-magic cases are rejected.
