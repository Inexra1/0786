# Optional Android AI Runtime Integration Plan

**Status:** future optional feature specification; no Android service or ROM integration exists.
**Parent project:** Novamp OS, Android 10 / API 29, Redmi Note 6 Pro (`twolip`).

## 1. Objective

This document covers a later optional AI feature, not the Android ROM architecture or first bootable-ROM milestone. The vanilla Novamp OS must boot and remain useful without this component. The service is disabled by default and must not load a model or open a network listener at boot.

## 2. Proposed process boundary

| Component | Responsibility |
|---|---|
| Optional Novamp AI app | User settings, explicit start/stop, document picker and status |
| Optional bound service | Owns service lifecycle, request admission and coordination |
| Native inference worker | Loads one model and performs inference on a dedicated worker thread |
| Document worker | Bounded PDF extraction, OCR dispatch, indexing and retrieval |
| Optional cloud adapter | Sends explicitly approved content only |

Prefer an ordinary app UID and bound service. No root, Magisk, privileged Binder service or writable system partition is required.

## 3. Rust integration boundary

Keep the platform-neutral Rust controller, scheduler, runtime and orchestrator separate from Android. A future adapter may provide:
- A monotonic clock.
- Permission-aware memory readings.
- App-private storage handles.
- JNI or stable C ABI for Kotlin/Java.
- A concrete replaceable inference backend.
- Structured, redacted diagnostics.

Never construct arbitrary paths from client input. Pass authorized handles or validated opaque IDs.

## 4. Service lifecycle and user control

- Off by default; explicit user start required.
- If a LAN server is started, show an ongoing notification and stop action.
- Stop closes the listener, rejects new jobs, cancels/finishes active work safely and unloads the model when possible.
- On process death or reboot, reconstruct state with the model unloaded and service stopped by default.
- No boot receiver, background polling or wake lock without a measured requirement.

## 5. Local gateway security

If implemented, bind only to the selected private network interface while enabled. No wildcard/public listener, port forwarding or remote relay by default. Authenticate every sensitive route, bound uploads and queues, scope jobs to clients, and never accept shell commands or arbitrary file paths.

## 6. Memory policy

One active inference job and one resident heavyweight model by default. Use measured model profiles and a safety reserve; treat swap/ZRAM as distinct from physical RAM. Re-check memory before loading and handle allocation failure. Run inference off the Android main thread.

## 7. Document pipeline

Use Android's document picker, copy selected sources to app-private staging with generated IDs, enforce size/page limits, preserve page numbers, extract text, index with a deterministic local store and return page citations. OCR is on-demand. Keep originals separate from indexes.

## 8. Implementation gates

1. First finish and validate the vanilla Novamp OS ROM.
2. Add an optional app/service shell with no model backend.
3. Integrate Rust through a narrow ABI and test lifecycle.
4. Add authenticated LAN listener, off by default.
5. Add one native inference backend and benchmark on the actual device.
6. Add persistent document import/search and optional OCR.
7. Test resource impact, process death, privacy and network isolation.

## 9. Not implemented

The repository has platform-neutral Rust foundations and a Kotlin app shell, but no Android service, JNI/C ABI, gateway, authentication, production SQLite adapter, parser sandbox, concrete inference backend or device-validated model profile. None is part of the first ROM milestone.
