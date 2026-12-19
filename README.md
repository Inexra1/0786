# Novamp AI Appliance

A dedicated, local-first AI appliance project targeting the Xiaomi Redmi Note 6 Pro (tulip / twolip device tree).

## Project goals

- Run compact local AI models on-device where practical.
- Expose a private local-network service for one primary client and, occasionally, one secondary client.
- Route requests through a lightweight master orchestrator to specialist models and tools.
- Keep a persistent local PDF/textbook library with searchable, page-cited retrieval.
- Make cloud AI an optional, explicit fallback rather than the default.
- Prioritize reliability, memory safety, privacy, and measured performance over model size.

## Target hardware

- Device: Xiaomi Redmi Note 6 Pro
- Device-tree codename: twolip (product/vendor naming may use tulip)
- SoC: SDM636 is the stronger current identification from kernel machine/hardware output; Android properties also report SDM660, so the discrepancy remains documented pending device-tree corroboration.
- RAM: 4 GB installed class; Linux reports 3,761,840 kB usable.
- Internal storage: 64 GB advertised capacity; MMC flash storage.
- Removable storage: 16 GB microSD currently available

## Platform direction

The product is **Novamp AI**, a local-first AI appliance built on a minimal Android platform. We are not locked to the LineageOS brand or to any prebuilt custom ROM.

The current best-audited hardware-enablement reference is the LineageOS twolip device tree. Android 10 / LineageOS 17.1 is the first source candidate; Android 11 / LineageOS 18.1 is the close alternative. Other AOSP-derived ROM sources may be adopted if their exact device tree, shared Qualcomm tree, kernel, proprietary inputs, licences and build reproducibility pass review. Direct AOSP remains an option if it reduces unnecessary ROM-specific layers.

This is a research order, not a final Android-version or installation decision. A first read-only device profile was captured on 2026-12-19; Android 14/API 34 and the tulip device identity were observed through ADB. The unofficial Project Elixir branding and Project Elixir Recovery remain user-reported, while some Android build/boot properties may be spoofed by the user's Magisk/Play Integrity Fix setup. See [Returned Device Baseline](docs/RETURNED-DEVICE-BASELINE.md), [Platform Base Strategy](docs/PLATFORM-BASE-STRATEGY.md), [Android 10/11 Source Audit](docs/ANDROID-10-11-SOURCE-AUDIT.md), and [Low-RAM Configuration Audit](docs/LOW-RAM-CONFIGURATION-AUDIT.md).

## Current status

**Foundational Rust components, document schema tests, and the first Android app shell.** The controller, scheduler, memory-admission runtime, and orchestrator have unit-tested foundations. The dependency-free document core validates extracted pages, creates bounded page-local passages, and models import lifecycle transitions. A versioned SQLite/FTS5 schema has transaction-contract and concurrent duplicate-import checks; production Android persistence wiring and crash recovery remain pending. A minimal Kotlin Android app module now builds the Novamp AI launcher/status screen. It deliberately has no network permissions and does not claim that inference or document indexing is available. A pinned CPU-only llama.cpp Android build scaffold is also present.

This is not yet a working AI appliance: the Android app shell is not a ROM image; no ROM image has been compiled or booted, no concrete native inference adapter has been integrated, no actual model inference has been run, and the document core is not yet connected to PDF parsing, production SQLite/FTS persistence, or Android storage. No proprietary vendor blobs have been committed, and no phone partition or boot configuration has been changed.

See:
- [Architecture](docs/ARCHITECTURE.md)
- [Roadmap](docs/ROADMAP.md)
- [Device validation plan](docs/DEVICE-VALIDATION.md)
- [Model and runtime evaluation](docs/MODEL-STACK.md)
- [Build host requirements](docs/BUILD-HOST-REQUIREMENTS.md)
- [Returned device baseline and host preparation](docs/RETURNED-DEVICE-BASELINE.md)
- [Measured device capability profile](docs/DEVICE-CAPABILITY-PROFILE.md)
- [Baseline results template](docs/PHASE-2.5-RESULT-TEMPLATE.md)
- [Low-spec laptop development workflow](docs/LOW-SPEC-HOST-WORKFLOW.md)
- Read-only ADB capture helpers: `tools/capture-device-baseline.bat` (Windows CMD; preferred Windows workflow), `tools/capture-device-baseline.ps1` (Windows PowerShell), and `tools/capture-device-baseline.sh` (Bash)
- [Platform base strategy](docs/PLATFORM-BASE-STRATEGY.md)
- [Product package plan](docs/PRODUCT-PACKAGE-PLAN.md)
- [Security and data-protection requirements](docs/SECURITY-AND-DATA-PROTECTION.md)
- [Android runtime integration plan](docs/ANDROID-RUNTIME-INTEGRATION.md)
- [Document library design](docs/DOCUMENT-LIBRARY-DESIGN.md)
- [llama.cpp CPU backend integration](docs/LLAMA-CPP-INTEGRATION.md)
- [Document preparation and import core](components/novamp-documents/README.md)
- SQLite schema v1: `components/novamp-documents/migrations/0001_initial.sql`
- [Android app shell and build notes](app/README.md)
- Android app CI: `.github/workflows/novamp-android-app.yml`
- SQLite/FTS schema checks: `tools/test-document-schema.py`

Native inference build scaffold: `tools/build-llama-android.sh` (Linux + Android NDK; pinned upstream revision; CPU-only).

## Working principles

1. Measure on the actual phone; do not infer runtime RAM from model file size.
2. Keep heavyweight models on-demand and unload them when idle.
3. Share model runtimes between clients; queue work rather than duplicating model processes.
4. Keep uploaded books and their indexes persistent across restarts and model changes.
5. Cite source book, chapter, and page when answering from stored documents.
6. Never send documents to a cloud provider without clear, per-use user approval.
7. Keep API keys out of source control, ROM images, and browser code.
8. Use separate branches and clearly assigned ownership when multiple contributors work in parallel.
9. Preserve device hardware support and a verified recovery path; do not tune kernel memory policy by guesswork.

## Scope note

This repository maintains its own device and platform compatibility requirements. Any reused components must pass an explicit compatibility and licensing review.
