# Android Runtime Integration Plan

**Status:** implementation specification; no Android service or ROM integration exists yet.  
**Target device:** Redmi Note 6 Pro (tulip / twolip).  
**Platform research order:** Android 10 / API 29 first, Android 11 / API 30 close alternative. The selected platform remains gated on exact device-source and build validation.

## 1. Integration objective

Integrate the existing Rust controller, scheduler, orchestrator, and runtime policy into Android without making the AI appliance depend on root, Magisk, shell scripts, or direct kernel tuning.

The Android layer is responsible for lifecycle, permissions, storage access, network binding, notifications, and platform diagnostics. The Rust core is responsible for deterministic routing, queue policy, model lifecycle policy, and memory admission. The inference engine is a replaceable backend behind a narrow interface.

## 2. Proposed process boundary

Initial target process layout:

| Process/component | Responsibility | Trust boundary |
|---|---|---|
| Novamp Android app | Setup, settings, document picker, client management, user-visible status | Handles user interaction and Android permissions |
| Novamp service | Owns gateway lifecycle, request admission, and coordination | Authenticated local API; no arbitrary shell or filesystem access |
| Native inference worker | Loads one model and performs inference on a dedicated worker thread | Receives validated jobs only; no direct network listener |
| Document worker | PDF extraction, OCR dispatch, indexing and retrieval | Restricted inputs, bounded resource use, no arbitrary path access |
| Optional cloud adapter | Sends explicitly approved minimal payloads | Disabled unless enabled and approved |

For the first implementation, prefer a single Android app UID with a bound service and separate worker threads. Move parsers or inference into separate processes only when crash isolation or memory measurements justify the added IPC overhead. Do not create multiple model processes for different clients.

## 3. Rust integration boundary

Keep the existing crates platform-neutral:

- novamp-controller: request intent and specialist selection.
- novamp-scheduler: bounded queue, client priority, fairness, and model lifecycle.
- novamp-runtime: model profile validation, memory admission, and backend contract.
- novamp-orchestrator: serializes model lifecycle and executes admitted jobs.

Add a small Android adapter crate/module later. It should provide:

1. A monotonic clock source.
2. A permission-aware MemAvailable reader.
3. Model/document storage handles rooted in app-private directories.
4. A JNI or stable C ABI boundary for Kotlin/Java.
5. A concrete inference backend (llama.cpp remains a candidate, not a selected or integrated engine).
6. Structured, redacted diagnostics.

Do not let the Rust core construct arbitrary absolute paths from client input. Pass already-authorized file descriptors or validated opaque handles from the Android layer where practical.

### JNI versus native executable

Do not decide this solely from language preference.

- **JNI/shared library:** preferred initial option if the native worker can be hosted cleanly inside the Android service process. It avoids a separate daemon lifecycle and simplifies app-private storage access, but requires careful thread attachment, exception boundaries, and ABI stability.
- **Separate native executable:** consider only if process isolation or independent crash recovery proves valuable. It adds process supervision, IPC, SELinux/app sandbox considerations, and more lifecycle complexity.
- **Binder system service:** not part of the first implementation. It would require platform integration, service registration, SELinux policy, and a strong reason to leave the ordinary app sandbox.

The selected boundary must be documented and tested on the chosen Android API level before the backend is implemented.

## 4. Service lifecycle and user control

- The local AI service is off until the user explicitly starts it.
- When the user starts a persistent LAN server, show an ongoing Android notification with a clear stop action, using the platform's foreground-service rules.
- The user can stop the service immediately; stop must close the listener, reject new jobs, cancel or safely finish the active job, and release the model when safe.
- On process death, do not automatically assume the model is resident. Reconstruct state from durable metadata and start unloaded.
- On reboot, do not silently expose the LAN API. Require the configured explicit start policy; the safe default is stopped.
- Do not keep the screen awake by default. Long inference may continue only under a user-visible service policy.
- Avoid boot receivers, scheduled wakeups, or background polling until a measured requirement exists.

## 5. Local gateway contract

The gateway must bind only to the selected private network interface and only while enabled. It must not bind to wildcard/public interfaces by default.

Initial API surface (versioned under /v1):

| Route | Purpose | Required controls |
|---|---|---|
| POST /v1/jobs | Submit text/image/document task | Auth, request limits, client identity, queue bound |
| GET /v1/jobs/{id} | Read job state/result | Auth, owner/client scope |
| DELETE /v1/jobs/{id} | Cancel queued/active work | Auth, owner/client scope |
| GET /v1/status | Coarse service/model/queue state | Auth; no private paths or secrets |
| GET /v1/models | List installed model metadata | Auth; never expose raw filesystem paths |
| POST /v1/documents | Import a document | Auth, size/type limits, staging and parser isolation |
| GET /v1/documents | List library metadata | Auth, owner scope |
| DELETE /v1/documents/{id} | Delete a document and derived index | Auth, explicit confirmation semantics |

No route may accept a shell command, arbitrary local path, native library name, or unvalidated model path. Streaming responses must have bounded buffers and disconnect handling.

## 6. Memory and worker policy

- One active inference job and one resident heavyweight model by default.
- The waiting queue is bounded; queue-full is an explicit client-visible response.
- Primary-client preference must retain bounded fairness for secondary clients.
- Admission uses a fresh MemAvailable snapshot, measured model profile, context/KV-cache estimate, scratch estimate, and safety reserve.
- Swap/ZRAM capacity is not treated as equivalent to physical RAM.
- A memory admission result is advisory, not a kernel reservation. Re-check before loading and handle allocation failure.
- Model switching must unload the previous model fully before loading another.
- Do not load OCR/VLM or a second specialist concurrently until device measurements prove it safe.
- Native inference must run off the Android main thread.
- Worker shutdown must be cooperative and bounded; force termination is a last-resort process-level recovery, not an ordinary cancellation path.

## 7. Document pipeline

1. Android document picker grants access to the selected source.
2. Copy the source into an app-private staging directory using a generated identifier.
3. Enforce file size and content limits before parsing.
4. Extract text with page boundaries; preserve original page numbering.
5. Send pages with insufficient text to OCR only when requested or required.
6. Build a persistent index containing source ID, page number, chunk offsets, and extraction metadata.
7. Retrieve a bounded set of relevant passages for a query.
8. Return citations with the source title and page number.
9. Keep original documents, indexes, and temporary parser files in separate directories with separate cleanup rules.

The initial implementation should use a deterministic local index (for example, SQLite FTS) before adding a vector database or embedding model. This reduces background services and makes the first document workflow easier to inspect and test.

## 8. Implementation sequence

1. Add Android app skeleton and service lifecycle with no model backend.
2. Expose the Rust core through a small adapter and verify ABI/API behavior.
3. Implement authenticated LAN listener with no document/model endpoints initially.
4. Add queue/status/cancel API and lifecycle tests.
5. Add concrete inference backend behind ModelBackend; benchmark one model only.
6. Add private document import, text extraction, SQLite FTS index, and page citations.
7. Add OCR and image understanding as on-demand capabilities.
8. Add optional cloud adapters only after the consent and data-transfer boundary is implemented.
9. Validate process death, memory pressure, offline behavior, two-client fairness, and reboot defaults on the actual phone.

## 9. Acceptance gates

- [ ] App/service builds for the selected Android API and ARM64 ABI.
- [ ] No root or privileged permission is required for ordinary operation.
- [ ] LAN listener is absent when service is stopped and is not externally reachable.
- [ ] Authentication and per-client authorization cover every sensitive route.
- [ ] Rust core calls never block the Android main thread.
- [ ] Process death leaves the model unloaded and user documents intact.
- [ ] One model can load, infer, cancel, unload, and reload repeatedly on the phone.
- [ ] Memory/thermal metrics are recorded during controlled device tests.
- [ ] Document imports survive app restart and return correct page citations.
- [ ] No cloud transfer occurs without explicit per-use approval.

## 10. Not yet implemented

This repository currently has platform-neutral Rust foundations and mock backend tests. It does not yet have the Android app, bound service, JNI/C ABI, gateway, authentication, SQLite document index, parser sandbox, llama.cpp integration, or device-validated memory profile. This document is a plan, not evidence those features exist.
