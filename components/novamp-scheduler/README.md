# novamp-scheduler

A dependency-free Rust policy layer for bounded request scheduling on the Redmi Note 6 Pro AI appliance.

## Current behaviour

- Bounded waiting queue; overflow is rejected rather than silently dropping work.
- Primary-client preference, with a secondary-client turn after a configurable primary burst (default: three).
- At most one active job in this scheduler instance.
- A job cannot start unless its requested specialist model is marked ready.
- Explicit lifecycle transitions for one resident model: unloaded, loading, ready, unloading, and failed.
- Queued cancellation removes the job; active cancellation is cooperative and exposes a flag for the inference runtime to observe.
- Duplicate job IDs are rejected.

## Test

```sh
cargo test --manifest-path components/novamp-scheduler/Cargo.toml
```

## Important limits

This is scheduling policy, not an inference runtime or an Android service. It does not measure RAM, load or unload model files, enforce process memory limits, perform real cancellation, persist jobs, or provide a network API. The runtime integration must enforce memory budgets and verify that unload has completed before another large model is loaded.

The queue capacity is configurable; the product configuration should set it conservatively after measuring real request sizes and device memory. One scheduler instance represents one appliance and intentionally permits only one active inference job at a time.
