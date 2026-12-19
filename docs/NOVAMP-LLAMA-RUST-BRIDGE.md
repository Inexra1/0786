# Design: minimal Rust-to-C FFI bridge for the llama.cpp adapter

Status: design only (no code in this repository yet).
Provenance: inspected `origin/chatgpt/foundation-docs` at commit
`2e52538` ("Add Novamp twolip bootstrap product makefile") on 2026-12-19.
Sources read there (read-only): `components/novamp-runtime/src/lib.rs`
(`ModelBackend`, `BackendError`), `components/novamp-scheduler/src/lib.rs`
(`CancellationToken`, `ModelKind`), `components/novamp-orchestrator/src/lib.rs`
(`execute_next` call pattern), `docs/LLAMA-CPP-INTEGRATION.md`.
This design does **not** copy any runtime/orchestrator source from the
Arena branch; those copies are stale relative to foundation-docs.

Non-goals: JNI, Android service glue, bindgen, any Android/ARM64 claim
(no NDK build has passed), changes to the C ABI or the pinned llama.cpp
revision (`075e6c75d97b12089026c8cfa78256ae3ba183da`).

---

## 1. The contract to satisfy

From foundation-docs `novamp-runtime`:

```rust
pub enum BackendOperation { Load, Unload, Infer }

pub struct BackendError {
    pub operation: BackendOperation,
    pub message: String,
}

pub trait ModelBackend {
    fn load(&mut self, model: ModelKind) -> Result<(), BackendError>;
    fn unload(&mut self, model: ModelKind) -> Result<(), BackendError>;
    fn infer(&mut self, model: ModelKind, input: &str,
             cancellation: &CancellationToken) -> Result<String, BackendError>;
}
```

Observed usage (`orchestrator::execute_next`): all three methods are
called sequentially through one `&mut B` from the orchestrator's
single active-job path; the orchestrator owns the load/unload lifecycle
around its `ModelLifecycle` state machine and performs memory admission
itself. Trait doc on foundation-docs: methods are synchronous, run on a
dedicated worker thread, and load/unload must not report success early.

`CancellationToken` (`novamp-scheduler`) is `Arc<AtomicBool>` with
`cancel()` / `is_cancelled()`, callable from any thread.

The C side (this repository, `include/novamp_llama_adapter.h`): opaque
`nla_engine`, stable status enum (`NLA_OK = 0` … `NLA_ERR_INTERNAL = 13`),
`NLA_API_VERSION == 1`, bounded error text via `nla_last_error()`,
process-wide single-model reservation taken *before* load, cooperative
cancellation via `nla_cancel()` (any-thread), streaming generation via a
C token callback that runs on the calling thread.

## 2. Crate and module layout (proposed)

New crate `novamp-llama-ffi` (on foundation-docs, not in this repo yet):

```
novamp-llama-ffi/
├── Cargo.toml            # deps: novamp-runtime, novamp-scheduler; links=…
├── src/
│   ├── lib.rs            # LlamaBackend: impl ModelBackend
│   ├── adapter_sys.rs    # hand-written #[repr(C)] FFI declarations
│   └── cancel.rs         # cancellation watcher (see §5)
```

- Linkage: static `novamp_llama_adapter` + `llama` (CMake product of
  this component), via `build.rs` emitting `cargo:rustc-link-lib=static=…`
  and the search path. No bindgen: the ABI is small and frozen at
  `NLA_API_VERSION 1`; hand-written declarations keep host and future
  NDK builds free of a libclang dependency. A build-time assertion
  (compile-time `size_of` checks against constants duplicated from the
  header, plus a runtime `nla_api_version() == 1` check in `new()`)
  guards drift.

### FFI surface (`adapter_sys.rs`, sketch)

```rust
#[repr(C)] pub struct NlaLoadParams {
    pub struct_size: u32,
    pub context_tokens: u32,
    pub n_threads: i32,
}
#[repr(C)] pub struct NlaGenParams {
    pub struct_size: u32,
    pub max_tokens: u32,
    pub temperature: f32,
    pub top_k: i32,
    pub top_p: f32,
    pub seed: u32,
}
pub enum NlaEngine {}                       // opaque
pub type NlaStatus = i32;                   // 0..13, mirrors nla_status
pub type NlaTokenCallback =
    Option<unsafe extern "C" fn(*mut c_void, *const c_char, i32) -> i32>;

extern "C" {
    pub fn nla_api_version() -> u32;
    pub fn nla_load_params_default(params: *mut NlaLoadParams);
    pub fn nla_gen_params_default(params: *mut NlaGenParams);
    pub fn nla_engine_create(out: *mut *mut NlaEngine) -> NlaStatus;
    pub fn nla_engine_destroy(engine: *mut NlaEngine) -> NlaStatus;
    pub fn nla_model_load(engine: *mut NlaEngine, path: *const c_char,
                          params: *const NlaLoadParams) -> NlaStatus;
    pub fn nla_model_unload(engine: *mut NlaEngine) -> NlaStatus;
    pub fn nla_generate(engine: *mut NlaEngine, prompt: *const c_char,
                        params: *const NlaGenParams,
                        cb: NlaTokenCallback, user: *mut c_void,
                        out_stop: *mut i32) -> NlaStatus;
    pub fn nla_cancel(engine: *mut NlaEngine) -> NlaStatus;
    pub fn nla_last_error(engine: *const NlaEngine) -> *const c_char;
    pub fn nla_status_string(status: NlaStatus) -> *const c_char;
}
```

Field order/types must mirror the header exactly. Both param structs are
always initialised through `nla_load_params_default` /
`nla_gen_params_default` (the header requires it), then fields are
overridden; `struct_size` is verified against `size_of` afterwards.

## 3. Ownership

| Object | Owner | Release |
| --- | --- | --- |
| `nla_engine` handle | `LlamaBackend` (RAII) | `Drop` calls `nla_engine_destroy` (NULL-safe; contract: no in-flight call may run concurrently with destroy — guaranteed because watchers are joined before `infer` returns and `&mut self` serialises all other calls) |
| model/context/batch | the C engine | `nla_model_unload` / destroy on the C side; reservation released only after all resources are freed |
| prompt `CString` | temporary in `load`/`infer` | dropped on return; interior-NUL input → `BackendError` (operation `Infer`, message `invalid input: interior NUL`) without calling into C |
| token text from callback | copied into the Rust accumulator **inside the callback** (the pointer is valid only for the duration of the callback, per header contract) | accumulator `String` returned by `infer` |
| `nla_last_error()` text | copied into an owned `String` **immediately on the calling thread** (the C pointer is thread-local and valid until that thread's next `nla_last_error`) | Rust-owned thereafter |

```rust
pub struct LlamaBackend {
    engine: NonNull<NlaEngine>,          // created in new(), destroyed in Drop
    resolve: Box<dyn Fn(ModelKind) -> Result<PathBuf, BackendError>>,
}
```

- `new()`: check `nla_api_version() == 1`, `nla_engine_create`. Failure →
  `BackendError { operation: Load, .. }` (or a dedicated constructor error;
  see §6 message conventions).
- `unsafe impl Send for LlamaBackend`: justified because the engine is
  only touched through `&mut self` (one thread per borrow) and the sole
  cross-thread entry point, `nla_cancel`, is documented any-thread. Not
  `Sync`: the trait only ever needs `&mut`.
- One `LlamaBackend` == one engine. Multiple backends in one process are
  legal but share the C process-wide reservation (§6).

## 4. Model residency

- The C layer guarantees **at most one loading-or-resident model per
  process** (CAS reservation before `llama_model_load_from_file`, released
  on every failure path and only after full teardown on unload).
- The orchestrator already serialises load/infer/unload per job through
  `ModelLifecycle`, so under a single orchestrator the reservation is
  uncontended; `NLA_ERR_MODEL_RESIDENT` then means an *external* holder
  (second backend, or a bug). Mapping: `Err(BackendError { operation:
  Load, message: "model resident in another engine …" })` — the existing
  orchestrator path marks the model failed, which is the correct
  conservative outcome.
- `unload` is idempotent on the C side: `NLA_OK` whether or not a model
  was resident, so `ModelBackend::unload` returns `Ok(())` for both cases;
  the orchestrator's `ModelLifecycle` remains the source of truth for
  Rust-side state.
- `ModelKind` → file path: injected as a resolver closure at construction
  (`General`/`Mathematics` may point at the same GGUF initially; `Vision`
  /`Ocr` without a configured path → `Err { operation: Load, message:
  "model kind not configured" }` before touching C). The bridge never
  downloads or invents paths.

## 5. Cancellation

Chosen design: **watcher thread per `infer` call**.

```text
infer(model, input, token):
  spawn watcher: while !done { if token.is_cancelled() { nla_cancel(engine); break }
                               sleep 2ms }        // nla_cancel is any-thread
  status = nla_generate(engine, prompt, params, accumulate_cb, &buf, &stop)
  done = true; join watcher
  map status (below)
```

- Latency: ≤ poll interval (2 ms) + one cooperative decode step — the
  same cooperative semantics the C header documents. The adapter polls
  the cancel flag between steps, inside the decode abort callback, and
  (for loads) in the progress callback.
- Why not only the token callback's non-zero return: that path yields
  `NLA_OK` + `NLA_STOP_REASON_CALLBACK_REQUESTED`, which is *not* the
  cancellation outcome; `nla_cancel` yields `NLA_ERR_CANCELLED` +
  `NLA_STOP_REASON_CANCELLED`, which is what the bridge must surface.
  (Checking the token from inside the callback is a valid future
  optimisation to cut latency to zero between tokens; not required for
  correctness.)
- Race with completion: the C contract says a cancel arriving after the
  operation finished may not change its outcome. The bridge therefore
  **always trusts the returned status/stop reason** and never re-interprets
  the token after the fact: `status == NLA_OK` → success even if the token
  flipped at the very end.
- Cancellation outcome mapping: `NLA_ERR_CANCELLED` →
  `Err(BackendError { operation: Infer, message: "cancelled: …" })`.
  Open question for the trait owners: the current orchestrator treats any
  `Err` as a backend failure (`mark_model_failed`), so a user-initiated
  cancel would poison the model lifecycle. A future trait revision should
  distinguish cancellation (e.g. `Err(BackendError::Cancelled)` or a
  `Result` variant); the bridge keeps the message prefix stable
  (`"cancelled:"`) so that distinction can be added without touching FFI.
- `load`/`unload` take no `CancellationToken` in the trait, so they are
  uncancellable from Rust (the C API supports it; noted as a future trait
  gap, not worked around here).

## 6. Error propagation

```rust
fn check(op: BackendOperation, st: NlaStatus, engine: *mut NlaEngine)
    -> Result<(), BackendError> {
    if st == 0 { return Ok(()); }
    let msg = unsafe { CStr::from_ptr(nla_last_error(engine)) }   // copy now
        .to_string_lossy().into_owned();
    let name = unsafe { CStr::from_ptr(nla_status_string(st)) }
        .to_string_lossy().into_owned();
    Err(BackendError { operation: op,
        message: format!("{name}: {msg}") })   // bounded: C caps msg at 512 B
}
```

| C status | Rust mapping (operation from the failing call) |
| --- | --- |
| `NLA_OK` (0) | `Ok` |
| `NLA_ERR_INVALID_*`, `NLA_ERR_LIMIT_EXCEEDED` | `Err` — bridge bug or bad input; message carries the C detail |
| `NLA_ERR_LOAD_FAILED` (4) | `Err { Load }` — llama.cpp rejected the file (C side already captured the upstream log line into `last_error`) |
| `NLA_ERR_MODEL_RESIDENT` (5) | `Err { Load }` — see §4 |
| `NLA_ERR_NOT_LOADED` (6) | `Err { Infer }` — orchestrator/bridge lifecycle disagreement; should be unreachable |
| `NLA_ERR_BUSY` (7) | `Err` of the calling operation — unreachable under `&mut self` unless a C-side invariant broke; surfaced, never retried |
| `NLA_ERR_CANCELLED` (10) | `Err { Infer, message: "cancelled: …" }` — see §5 |
| `NLA_ERR_GENERATION_FAILED` / `TOKENIZE_FAILED` / `INTERNAL` | `Err { Infer/Load }` with status name + C detail |

Conventions: message always starts with the `nla_status_string` name so
logs are greppable; the C detail is copied on the failing thread (TLS
contract); no status is ever dropped or converted to `Ok`.

## 7. Thread-safety

- **Single-worker rule (C contract)**: `load`, `unload`, `infer` execute
  synchronously on the calling thread — the orchestrator's dedicated
  inference worker, never the Android main thread. The bridge cannot
  enforce the thread identity; it documents the requirement and relies on
  the orchestrator (foundation-docs already runs jobs from its worker
  path).
- `&mut self` on every trait method gives exclusive access; no internal
  locking is needed in the bridge. The C engine additionally serialises
  concurrent misuse (`BUSY` fast-path CAS), but the bridge never
  deliberately exercises that.
- Cross-thread: only `nla_cancel` from the watcher (documented
  any-thread). The token callback runs on the `infer` thread and touches
  only its stack-local accumulator plus the `Arc<AtomicBool>` token
  (`is_cancelled` is atomic) — no shared mutable state.
- `nla_last_error` is called only on the thread that observed the
  failure, immediately (thread-local copy semantics).
- Destroy: `Drop` runs only when no `infer` is in progress (watchers
  joined; `&mut self` borrow ends with the call) — satisfying "no call
  concurrent with `nla_engine_destroy`".
- Callback re-entrancy: the bridge callback calls nothing else in the
  adapter (only copies bytes), so it cannot deadlock on the engine mutex.

## 8. Generation parameters

`infer`'s trait signature carries no sampling parameters. Proposal:
`LlamaBackend::new` stores defaults (`max_tokens` bound, greedy
temperature 0.0 for determinism, seed) applied to every call; a later
trait revision can pass them through. `max_tokens` must stay within the
C hard bound (2048) and fit the resident context together with the
prompt — the C side enforces both and returns `LIMIT_EXCEEDED`, mapped
per §6.

## 9. Testing plan (host only, no ARM64 claims)

1. FFI conformance: link `novamp-llama-ffi` against the adapter built by
   `scripts/build_and_test_host.sh`, run against the synthetic tiny
   fixture: load → infer → unload; every §6 status mapping asserted by
   triggering the corresponding C failure (bad path, second engine,
   cancel-during-infer).
2. Cancellation: cancel from a second thread mid-infer; assert
   `Err` message starts with `cancelled:` and the backend is reusable.
3. Residency: two `LlamaBackend`s in one process; second `load` must
   surface `MODEL_RESIDENT` with `operation: Load`.
4. Existing adapter suites (including `test_concurrency` and the TSan
   `tsan_selfcheck` gate) remain green — the bridge adds no C changes.
5. Android/ARM64: deferred until an NDK cross-build and on-device run
   actually pass; nothing in this design asserts they have.

## 10. Open questions for the foundation-docs owners

1. Cancellation vs. lifecycle: should `ModelBackend` gain a distinct
   cancelled outcome so user cancels do not `mark_model_failed`? (§5)
2. Should `load`/`unload` gain a `&CancellationToken`? The C API already
   supports cancellable loads. (§5)
3. Sampling parameters on `infer`, or per-backend configuration? (§8)
4. Confirmation that one orchestrator per process is an invariant, or
   that `MODEL_RESIDENT`-as-`Err { Load }` is the desired cross-orchestrator
   behaviour. (§4)
