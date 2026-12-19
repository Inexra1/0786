# Novamp OS Architecture

## 1. Design objective

Build a barebones Android 10 custom ROM for the Redmi Note 6 Pro (`twolip` / vendor identity `tulip`). The first release is a small, stable, Google-app-free operating system. Optional Novamp AI and document services are later add-ons and are not part of the base boot path.

Priorities:
1. Correct hardware bring-up and reliable boot.
2. Low idle RAM, CPU wakeups, background activity and storage footprint.
3. Security, data integrity and a recoverable installation path.
4. Essential Android functions: display, touch, storage, networking, audio, media, camera, charging and thermal reporting.
5. Optional Novamp apps and AI features only after the base ROM is stable.

## 2. Platform foundation

Selected first source baseline: Android 10 / API 29 using the audited LineageOS 17.1 source family.

- Device tree: `android_device_xiaomi_twolip`, commit `a3bd1bdd89f66571f6872aac23f726ca86e747f3`.
- Shared tree: `android_device_xiaomi_sdm660-common`, commit `618ca9102fd2ecb0f8078857dbd838736355720e`.
- Kernel: `android_kernel_xiaomi_sdm660`, commit `b36049da719928cadda6f06f7f128c1e93f2df05`.
- Manifest branch: `lineage-17.1`, declaring AOSP base `android-10.0.0_r41`.

These are audited source references, not a complete Repo lockfile or a successful build. Export a revision-locked manifest from the actual synced workspace before claiming reproducibility. Android 11 / LineageOS 18.1 is contingency only; never mix branch-specific device, vendor, kernel or extraction outputs.

## 3. Base ROM components

The vanilla product retains:
- Android framework, SystemUI, Settings, package manager, permissions and core services.
- Launcher, input methods, accessibility and setup.
- Wi-Fi, Bluetooth, USB/ADB, networking, storage and MTP.
- Display, graphics, touch, audio, media codecs and camera framework/HAL.
- Battery, charging, thermal and power-management services.
- SELinux enforcing and required device/vendor services.
- Telephony dependencies initially, until source and device testing justify removal.

The vanilla product omits Google Apps, duplicate consumer apps, decorative effects, unnecessary customisation frameworks, always-on AI inference, OCR, document indexing and cloud connectors.

## 4. Optional Novamp layer

Existing Rust controller, scheduler, orchestrator, runtime and document components are optional software foundations. If later integrated, the Android app/service owns lifecycle, permissions, storage grants and user control; Rust owns deterministic routing, queue policy and memory admission; a replaceable native backend performs inference.

The AI service is off by default. No model is loaded and no LAN listener is opened in the vanilla OS. A user must explicitly enable any optional service. Root, Magisk and writable system partitions are not prerequisites for normal operation.

The existing Kotlin app module is a companion-app shell only. It is not SystemUI, a launcher replacement, a platform service or the ROM itself.

## 5. Low-resource policy

Maximum-lightness is achieved by reducing unnecessary packages and persistent services while preserving hardware and platform correctness.

- Begin with known-good Android 10 branch defaults.
- Evaluate Go-compatible defaults only after inspecting the exact pinned branch.
- Do not treat `ro.config.low_ram=true` as a complete low-RAM configuration.
- Preserve kernel LMK, lmkd, cgroups and ZRAM for initial bring-up.
- No speculative VM, governor, ZRAM, LMK or kernel tuning.
- Measure idle PSS/RSS, MemAvailable, swap use, CPU wakeups, boot time, battery and thermals before/after isolated changes.
- Keep optional AI processes absent from the vanilla image.

## 6. Security and recovery

Keep SELinux enforcing. Validate FBE and metadata-encryption support against the exact Android 10 device fstab, kernel, key-management stack and recovery. Do not copy encryption flags from another ROM by guesswork.

No flash, wipe, repartition, recovery replacement or bootloader change is part of source development. Installation requires a verified full backup, tested restore route, exact partition-layout compatibility and known-good recovery path.

## 7. Build and validation boundaries

A full Android platform build requires a suitable x86_64 Linux host with SSD storage and adequate RAM. The reported 4 GB Windows laptop is for source editing, ADB, small tests and CI coordination; a Gradle app build is not a ROM build.

ROM acceptance requires a complete source lock, validated local vendor inputs, a successful userdebug image build, static image/partition review, controlled first boot, essential hardware tests and repeatable resource measurements.

See [ROM architecture](ROM-ARCHITECTURE.md), [platform strategy](PLATFORM-BASE-STRATEGY.md), [low-RAM audit](LOW-RAM-CONFIGURATION-AUDIT.md), [security requirements](SECURITY-AND-DATA-PROTECTION.md), and [build-host requirements](BUILD-HOST-REQUIREMENTS.md).
