# Implementation Roadmap

This roadmap is gated: a phase is complete only when its acceptance checks pass on the target device or in reproducible CI. A successful desktop build alone does not prove phone compatibility.

## Phase 0 — Repository and requirements baseline

- [x] Create independent repository and record project goals.
- [x] Document architecture, candidate model stack, and device validation plan.
- [ ] Add contribution rules and branch ownership for parallel work.

**Exit:** requirements are agreed, project boundaries are clear, and no unverified hardware claim is presented as fact.

## Phase 1 — Device and Android foundation

- Inspect exact tulip partition table, boot/recovery layout, vendor image, firmware, kernel source/config, and Treble status.
- Complete the read-only physical-device baseline and confirm the exact tulip variant, partition layout, kernel configuration, current firmware, and recovery/restore path.
- Treat Android 10 / API 29 on LineageOS 17.1 as the provisional first build candidate; retain Android 11 / API 30 on LineageOS 18.1 as the close alternative and Android 9 / API 28 as fallback.
- Confirm lawful local access to all required proprietary donor files and the build-host capacity before syncing/building.
- Build a minimal GApps-free system first, preserving the stock kernel LMK configuration for initial bring-up.
- Verify boot, display, touch, storage, Wi-Fi, USB/ADB, audio, camera, sensors, charging, SELinux, and thermal reporting in a controlled test plan.
- Test recovery and rollback before any installation attempt. Do not flash until a complete backup and restore path are verified.

**Exit:** repeatable build and successful physical-device smoke tests. No assumption based solely on generic Treble support.

## Phase 2 — Native inference runtime

- Build an ARM64 inference runtime with the lowest practical supported Android API level (initial target API 28), then validate it on the chosen Android 10/API 29 or Android 11/API 30 platform.
- Measure baseline RAM/CPU/temperature before loading models.
- Validate one small quantized general model, then the maths specialist.
- Validate tokenizer, context limits, prompt formatting, cancellation, and unload/reload behaviour.
- Add deterministic calculator and unit checks.

**Exit:** stable repeated inference on the phone with recorded peak memory, latency, and thermal behaviour.

## Phase 3 — Council manager and scheduler

- Implement lightweight intent routing and capability registry.
- Add model lifecycle manager and memory-aware queue.
- Add primary/secondary client priority and request cancellation.
- Add safe fallback when a specialist is unavailable or crashes.

**Exit:** correct routing in tests; bounded memory and queue behaviour under two-client tests.

## Phase 4 — Document intelligence

- Add persistent PDF import, metadata, extraction, OCR fallback, chunking, and page-aware indexing.
- Support search across multiple books and selected chapter/book scopes.
- Retrieve only relevant excerpts into model context.
- Return book/page references and inspect figures when text extraction is inadequate.
- Support add, remove, replace, and re-index operations.

**Exit:** answers can be traced to the correct uploaded source and page; indexes survive reboot and model replacement.

## Phase 5 — Education workflows

- Add Physics, Chemistry, and Mathematics routing profiles.
- Add equation and diagram workflows, formula/unit checks, and deterministic arithmetic validation.
- Test with representative textbook questions and mark unsupported cases clearly.

**Exit:** evaluation set passes agreed accuracy, citation, and abstention thresholds.

## Phase 6 — Local network service

- Provide authenticated local API and browser interface.
- Support text, image, and PDF uploads; streaming; job status; and cancellation.
- Test one primary client plus one occasional secondary client.
- Keep service private to the LAN by default.

**Exit:** stable Wi-Fi use across repeated sessions and device restarts.

## Phase 7 — Optional cloud adapters

- Add DeepSeek first, then optional OpenAI and Gemini adapters.
- Use official APIs only; no consumer-site automation.
- Require explicit consent, show provider/data transfer, and enforce spending limits.
- Keep secrets outside Git and client-side code.

**Exit:** user can disable cloud completely; no document leaves the device without an explicit approval path.

## Phase 8 — Optimization and release hardening

- Long-duration, thermal, storage-full, crash-recovery, offline, and two-client tests.
- Verify backup/restore of documents and settings.
- Reduce idle RAM, startup time, and unnecessary background services.
- Publish reproducible build instructions and known limitations.

**Exit:** release checklist and measured performance report completed.
