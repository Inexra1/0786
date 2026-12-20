# Novamp OS

A barebones Android 10 custom ROM project for the Xiaomi Redmi Note 6 Pro (`twolip`; vendor/product codename `tulip`).

## Project direction

**Novamp OS is an operating-system project first.** The first milestone is a minimal, Google-app-free, bootable Android 10 ROM. Its AI layer is strictly local and offline: no cloud inference, remote AI APIs, mandatory accounts, telemetry, or background model downloads. Compact models are loaded on demand, one at a time, and must pass real-device memory and stability tests before inclusion.

## Target device

- Device: Xiaomi Redmi Note 6 Pro
- Device-tree codename: `twolip`
- Vendor/product codename: `tulip`
- SoC: SDM636 is the stronger current identification from kernel machine/hardware output; Android properties also report SDM660, so the discrepancy remains documented pending device-tree corroboration.
- RAM: 4 GB installed class; Linux reported 3,761,840 kB usable (~3.59 GiB).
- Internal storage: 64 GB advertised capacity.

## Selected platform

- Android 10 / API 29.
- LineageOS 17.1 source baseline, used as a device-enablement reference rather than a requirement to ship the LineageOS brand.
- Audited device tree: `a3bd1bdd89f66571f6872aac23f726ca86e747f3`.
- Audited shared Qualcomm tree: `618ca9102fd2ecb0f8078857dbd838736355720e`.
- Audited kernel: `b36049da719928cadda6f06f7f128c1e93f2df05`.
- The complete Repo source lockfile has not yet been generated. These source references are not proof of a successful build.

Android 11 / LineageOS 18.1 is retained only as a fallback if Android 10 fails a documented compatibility, build or stability gate. Do not mix branch-specific device, vendor, kernel or extraction files.

## First image policy

The first target is a vanilla, Google-app-free engineering ROM. Keep core Android, Settings, SystemUI, launcher, Wi-Fi, Bluetooth, USB/ADB, storage, audio, media, camera, thermal, charging, SELinux and required Qualcomm/vendor services. Keep telephony dependencies until source analysis and device testing prove they can be removed safely.

Omit bundled Google apps, duplicate consumer apps, decorative effects, optional customisation frameworks and all always-on AI services. Local AI is an optional add-on after the base ROM is stable; it must not consume RAM when unused.

Maximum-lightness will be achieved through measured package/service reduction and branch-compatible defaults—not blind kernel, LMK, ZRAM, cgroup or VM-tunable changes.

## Local AI direction

The first compact model candidates are Qwen2.5 0.5B Instruct Q4 (primary benchmark candidate) and SmolLM2 360M Instruct Q4 (smaller fallback). TinyLlama 1.1B Q4 and Qwen2.5 1.5B Q4 remain experimental and are not defaults. Model file size is not peak RAM usage; no candidate is certified until measured on the actual phone. See [Local AI architecture](docs/LOCAL-AI-ARCHITECTURE.md).

## Current status

**Architecture and source research only; no ROM build or boot yet.** The repository contains Rust foundations for a future optional AI layer, document import/search contracts and schema tests, a Kotlin Android app shell, and a pinned llama.cpp build scaffold. These are not a bootable ROM and do not prove on-device inference.

No complete Android source checkout or revision-locked manifest exists yet. Novamp bootstrap product makefiles, source-level package and init-service audits, a local donor archive hash recorder with a CI test, and static configuration checks now exist, but have not been evaluated by the Android build system. Proprietary vendor extraction, boot/system image generation and physical-device ROM testing remain pending. No phone partitions, recovery or boot configuration have been changed by this project.

## Key documents

- [ROM architecture and milestones](docs/ROM-ARCHITECTURE.md)
- Android 10 device-source pins: `manifests/novamp-twolip-android10.xml` (not a complete Repo lockfile)
- [Implementation roadmap](docs/ROADMAP.md)
- [Android 10 / Android 11 source audit](docs/ANDROID-10-11-SOURCE-AUDIT.md)
- [Platform base strategy](docs/PLATFORM-BASE-STRATEGY.md)
- [Low-RAM configuration audit](docs/LOW-RAM-CONFIGURATION-AUDIT.md)
- [Product package policy](docs/PRODUCT-PACKAGE-PLAN.md)
- [Build host requirements](docs/BUILD-HOST-REQUIREMENTS.md)
- [First Android 10 build workflow](docs/FIRST-BUILD-WORKFLOW.md)
- [Android 10 vs Android 11 base decision](docs/ANDROID10-VS-ANDROID11-BASE-DECISION.md)
- [Pinned twolip device-tree audit](docs/DEVICE-TREE-AUDIT.md)
- [Baseline hardware-package dependency matrix](docs/BASELINE-PACKAGE-DEPENDENCY-MATRIX.md)
- [Android 10 init and device-service audit](docs/INIT-SERVICE-AUDIT.md)
- [Vendor blob provenance and extraction audit](docs/VENDOR-BLOB-PROVENANCE.md)
- Local donor archive hash recorder: `tools/record-donor-firmware.py` (inventory only; does not authenticate or extract blobs)
- [Device capability profile](docs/DEVICE-CAPABILITY-PROFILE.md)
- [Security and data-protection requirements](docs/SECURITY-AND-DATA-PROTECTION.md)
- [Android runtime integration plan](docs/ANDROID-RUNTIME-INTEGRATION.md)
- [Document library design](docs/DOCUMENT-LIBRARY-DESIGN.md)
- [Optional llama.cpp integration](docs/LLAMA-CPP-INTEGRATION.md)
- [Local-only AI architecture](docs/LOCAL-AI-ARCHITECTURE.md)

## Development constraints

1. Keep the current phone installation untouched during source development.
2. Use a suitable x86_64 Linux build host for the full Android platform; the reported 4 GB Windows laptop is for editing, ADB and small tests.
3. Keep proprietary blobs, donor firmware archives, credentials and raw device captures out of Git.
4. Preserve SELinux enforcing and Android data-protection requirements.
5. Do not tune kernel memory policy without source verification and repeatable measurements.
6. Do not attempt installation until backup, recovery, partition and restore gates pass.
