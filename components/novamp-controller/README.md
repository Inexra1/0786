# novamp-controller

A small, dependency-free Rust library that converts a validated request into an execution plan.

## Why this exists

The phone has limited memory. The request router should not require a resident language model. This crate performs cheap deterministic classification and hands a plan to a separate scheduler.

## Current capabilities

- General-language fallback.
- Mathematics specialist selection with calculator validation flag.
- PDF/document retrieval routing.
- OCR routing for text-extraction requests.
- Vision-language routing for image questions.
- Seven unit tests covering the initial routing rules.

## Build and test

Requires a Rust toolchain with edition 2021 support:

```sh
cargo test --manifest-path components/novamp-controller/Cargo.toml
```

The crate uses only the Rust standard library. It has no network listener, file access, model loading, Android framework dependency, or third-party crate.

## Current limitations

- Keyword routing is intentionally simple and can misclassify ambiguous requests.
- It does not parse uploaded files; the gateway supplies attachment metadata.
- It does not load models or schedule jobs.
- It does not claim to understand image contents; it only selects the vision capability.
- Routing quality must be expanded with a labelled test set before release.

## Next component

The next module should be a bounded, memory-aware scheduler with primary/secondary client priority, cancellation, queue limits and one-heavy-model-at-a-time policy.
