# novamp-runtime

A dependency-free Rust memory-admission policy crate for the future Novamp model runtime.

## Current capabilities

- Computes projected peak from explicit profile inputs: resident model pages, runtime/allocator overhead, KV-cache bytes per token, and inference scratch memory.
- Rejects contexts larger than the profile's validated maximum.
- Parses Linux/Android `/proc/meminfo` `MemAvailable` into bytes without reading files itself.
- Uses a timestamped platform memory snapshot and rejects stale or future-dated measurements.
- Requires configured post-load headroom.
- Uses checked arithmetic and rejects overflow rather than wrapping.
- Associates a profile with the scheduler's model kind.
- Defines a backend inference contract that receives a thread-safe cancellation token so the native engine can poll for cooperative interruption.

## Test

```sh
cargo test --manifest-path components/novamp-runtime/Cargo.toml

The current suite contains 15 unit tests.
```

## Critical limits

This is an admission calculator, not a loader or a hard memory-enforcement mechanism. It does not reserve memory, prevent other Android processes from allocating RAM, read MemAvailable, inspect a model file, run inference, or guarantee cancellation unless the concrete backend checks the supplied token. The platform adapter must collect a fresh memory snapshot, use profiles measured for the exact model/runtime/quantization/context, recheck before loading, and monitor memory during inference. A successful estimate is not proof that a model fits.

No real model profile is selected or populated in this crate yet. Do not insert guessed model sizes and present them as device measurements.
