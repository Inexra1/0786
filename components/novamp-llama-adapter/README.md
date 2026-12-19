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
    ├── test_generation.c          # bounded generation, reload cycles, residency
    ├── test_concurrency.c         # reservation races, concurrent calls, cancel race
    ├── tsan_selfcheck.cpp         # intentional adapter races (TSan config gate)
    └── tsan-suppressions.txt      # scoped ThreadSanitizer suppressions (upstream only)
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

### Sanitizer builds

AddressSanitizer + UndefinedBehaviorSanitizer:

```sh
cmake -S components/novamp-llama-adapter -B /tmp/nla-asan -G Ninja \
  -DCMAKE_BUILD_TYPE=Debug -DLLAMA_CPP_SOURCE_DIR=$SRC \
  -DCMAKE_C_FLAGS="-fsanitize=address,undefined -fno-omit-frame-pointer" \
  -DCMAKE_CXX_FLAGS="-fsanitize=address,undefined -fno-omit-frame-pointer" \
  -DCMAKE_EXE_LINKER_FLAGS="-fsanitize=address,undefined"
cmake --build /tmp/nla-asan --parallel 2 && ctest --test-dir /tmp/nla-asan
```

ThreadSanitizer (same flags with `-fsanitize=thread`), with the
intentional-race self-check enabled:

```sh
cmake -S components/novamp-llama-adapter -B /tmp/nla-tsan -G Ninja \
  -DCMAKE_BUILD_TYPE=Debug -DLLAMA_CPP_SOURCE_DIR=$SRC \
  -DCMAKE_C_FLAGS="-fsanitize=thread -fno-omit-frame-pointer" \
  -DCMAKE_CXX_FLAGS="-fsanitize=thread -fno-omit-frame-pointer" \
  -DCMAKE_EXE_LINKER_FLAGS="-fsanitize=thread" \
  -DNLA_TSAN_SELFTEST=ON
cmake --build /tmp/nla-tsan --parallel 2
TSAN_OPTIONS=suppressions=$PWD/components/novamp-llama-adapter/tests/tsan-suppressions.txt \
  ctest --test-dir /tmp/nla-tsan
```

Suppression configuration (audited 2026-12-19; full evidence in the
header of `tests/tsan-suppressions.txt`, raw logs under `out/tsan/`):

- libtsan matches suppression patterns as **wildcard substrings over
  complete frame strings** - function *and source paths* of the access,
  allocation and thread-creation stacks all participate. The previous
  `race:std::*` and `race:llama*` entries were therefore blanket masks
  over adapter code: every engine allocation stack contains
  `std::nothrow_t` (from `operator new(..., std::nothrow_t)`) and
  `novamp_llama_adapter.cpp` (contains the substring `llama`). Under the
  old file the intentional adapter races were fully masked (exit 0).
- The final file keeps only upstream-reserved patterns:
  `race:ggml*`, `race:llama.cpp*` (every upstream frame path contains
  the pinned source directory name `novamp-llama.cpp-<sha>`, while
  `novamp_llama_adapter.cpp` never contains the substring `llama.cpp`),
  and `race:llm_*`. None can match an adapter or test identifier.
- `tests/tsan_selfcheck.cpp` (built with `-DNLA_TSAN_SELFTEST=ON`)
  deliberately races three adapter-internal fields from plain stacks,
  `std::`-frame stacks, and a token-callback stack that reaches
  llama.cpp. It is registered with `WILL_FAIL`, so a configuration that
  masks adapter-side races fails the suite. Measured: 3 adapter-side
  reports under the final config (including `clear_error` in
  `novamp_llama_adapter.cpp`) versus 0 under the previous config.
- Known residual gap: an adapter-side race whose access stacks reach
  into llama.cpp/ggml (i.e. inside an engine callback) matches the
  upstream patterns and is masked; documented, not suppressible away
  with function/path patterns.
- Unsuppressed baseline: `out/tsan/unsuppressed-ctest.log` - 2015
  reports, 0 with an access in adapter or test code.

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
- A process-wide guard additionally guarantees **at most one loading or
  resident model across all engines** in the process. The guard is
  acquired with a compare-and-swap **before the model file is read**, so
  two engines can never load simultaneously; it is released on every
  failure path of `nla_model_load` and (in `nla_model_unload`) only after
  the batch, context and model have all been freed. A competing engine's
  load fails with `NLA_ERR_MODEL_RESIDENT` while the guard is held.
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
- **Error buffer:** each engine has a separate leaf `error_mutex` guarding
  only the error text (never taken while holding the operation mutex in a
  way that could invert). `nla_last_error` copies the text into
  thread-local storage under that lock, so it is safe concurrently with
  any operation and returns a pointer owned by the calling thread.
- **Destroy:** `nla_engine_destroy` must not run concurrently with any
  other call on the same handle (undefined behaviour, like use-after-free
  in plain C). It rejects NULL; a destroyed-but-non-NULL handle cannot be
  reliably detected because the memory is freed, and the docs say so
  explicitly rather than implying freed-pointer detection.
- Internally: one `std::mutex` serialises state changes; `active_op`,
  `loaded_flag`, `cancel_requested` and the process-wide reservation are
  seq_cst atomics.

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
- A cancel that races with normal completion may arrive too late to change
  the outcome: the operation returns its own normal result and the caller
  must trust the returned status/stop reason, not the cancel's `NLA_OK`.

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
| `test_concurrency` | barrier-synced dual-engine load (exactly one winner), reservation release after failed loads (sequential + concurrent churn), concurrent calls on one engine (`BUSY`/allowed sets), cancel racing completion, load/unload race on one engine |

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
- ThreadSanitizer reports races only inside upstream llama.cpp/ggml
  CPU-parallel internals (OpenMP/threadpool compute workers); none were
  attributed to adapter or test code (2015-report unsuppressed audit).
  They are filtered via `tests/tsan-suppressions.txt`, whose adapter-side
  detection is gated by `tsan_selfcheck`; re-verify both claims after any
  upstream pin bump (see the suppressions header for the procedure).
  Adapter races occurring inside engine-callback stacks remain masked by
  design (documented gap).
