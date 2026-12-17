# novamp-orchestrator

A small Rust integration crate connecting Novamp's deterministic request controller to its bounded scheduler.

## Behaviour

- Converts controller specialists into scheduler model kinds.
- Maps document-retrieval work to the general language model while preserving the retrieval flag in the execution plan.
- Preserves primary/secondary client class and request IDs.
- Owns the scheduler and model lifecycle together.
- Prevents beginning a model unload while an active job is using that model.
- Requires the platform runtime to confirm unload completion before marking the model unloaded.

## Test

```sh
cargo test --manifest-path components/novamp-orchestrator/Cargo.toml
```

## Limits

This is deterministic orchestration policy only. It does not parse PDFs, execute OCR, load model files, run inference, authenticate clients, expose an API, persist jobs, or enforce RAM/CPU/thermal limits. The platform adapter must call `mark_model_unloaded` only after the real unload operation has completed.


## Backend execution boundary

The orchestrator now exposes a synchronous ModelBackend adapter contract through execute_next. It checks memory admission before first load, calls backend load, starts only a job whose model is ready, executes inference, and finishes the active job even when inference returns an error. When the next job needs a different model, it unloads the resident model before loading the next one. Backend load or unload failures move the lifecycle to Failed.

This is still a testable integration boundary, not an Android inference engine. No concrete llama.cpp/JNI backend, Android memory probe, worker thread, streaming transport, or measured device profile is included. The caller must supply a fresh snapshot and measured profile; memory admission remains advisory, not a reservation.
