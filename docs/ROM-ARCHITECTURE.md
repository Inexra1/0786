# Novamp OS — ROM Architecture

**Status:** approved project direction; architecture and source references only. No Novamp ROM has been built, booted, or installed.
**Target:** Xiaomi Redmi Note 6 Pro (device tree `twolip`, vendor/product codename `tulip`).
**Base:** Android 10 / LineageOS 17.1 source baseline.
**Primary objective:** a minimal, stable Android system with low idle resource use.

## 1. Product definition

Novamp OS is a barebones Android 10 custom ROM. It is not an AI appliance image and it is not merely the existing Novamp Android application.

The first release is a small, usable operating system. AI inference, document indexing, and LAN access are later optional components and must not run in the base image unless explicitly enabled.

Priorities, in order:

1. Boot reliability and correct Redmi Note 6 Pro hardware support.
2. Low idle RAM, CPU wakeups, background services, and storage footprint.
3. Security, data integrity, and a recoverable installation path.
4. Essential phone functions and a clean, simple interface.
5. Optional Novamp applications and AI services, added only after the base is stable.

## 2. Frozen first source candidate

Use the audited LineageOS 17.1 / Android 10 source family as the first implementation baseline:

| Source | Branch / revision audited |
|---|---|
| Main LineageOS manifest | `lineage-17.1`; manifest declares AOSP base `android-10.0.0_r41` |
| Redmi Note 6 Pro device tree | `android_device_xiaomi_twolip`, commit `a3bd1bdd89f66571f6872aac23f726ca86e747f3` |
| Shared Qualcomm device tree | `android_device_xiaomi_sdm660-common`, commit `618ca9102fd2ecb0f8078857dbd838736355720e` |
| Kernel | `android_kernel_xiaomi_sdm660`, commit `b36049da719928cadda6f06f7f128c1e93f2df05` |

These are the already-audited source snapshots, also pinned in `manifests/novamp-twolip-android10.xml`. That local manifest pins only the three device-side projects and is not a complete resolved Repo lockfile. The final build must export `repo manifest -r` from the actual synced workspace and record every resolved project revision. Do not silently substitute moving branch heads.

Android 11 / LineageOS 18.1 remains a contingency only if Android 10 fails a documented build, hardware, or stability gate. Do not mix Android 10 and Android 11 device, vendor, kernel, or extraction outputs.

## 3. Product and build layout

The upstream device tree declares `lineage_twolip` as its product and uses `twolip` as the device codename. The initial Novamp product layer now lives in `vendor/novamp/`: `AndroidProducts.mk` registers `novamp_twolip-userdebug` and `novamp_twolip-user`, while `novamp_twolip.mk` inherits the audited upstream `lineage_twolip.mk` and overrides the product identity. This deliberately preserves the upstream hardware configuration for the first build. It is a bootstrap product, not yet the final stripped-down package set.

Proposed structure:

- `device/xiaomi/twolip/`: upstream device configuration, with a small Novamp product layer.
- `device/xiaomi/sdm660-common/`: matching shared device configuration.
- `kernel/xiaomi/sdm660/`: matching audited kernel source.
- `vendor/xiaomi/tulip/` and shared vendor paths: locally extracted, branch-matched proprietary files; never commit these blobs.
- `vendor/novamp/`: Novamp product registration, product makefile, and later optional components.
- `packages/apps/`: only apps approved for the minimal image.

First engineering target: `novamp_twolip-userdebug`. The product makefile is registered in the repository, but its actual discovery by the Android build system and lunch configuration remain pending a full source sync.

## 4. First image: vanilla

The first image should be Google-app-free and contain only the platform and components needed to boot and use the phone.

### Keep

- Android framework, SystemUI, Settings, package manager, permissions and core services.
- Launcher and essential input/accessibility support.
- Wi-Fi, Bluetooth, USB/ADB, networking and storage/MTP.
- Display, graphics, touch, audio, media codecs and camera framework/HAL.
- Battery, charging, thermal and power-management services.
- SELinux enforcing and required verified-boot/recovery integration.
- Required Qualcomm/vendor daemons and libraries.
- Telephony components initially, even if the phone is primarily an appliance; remove only after dependency and device testing.

### Omit from the first image

- Google Apps and Google Play services.
- Bundled social, shopping, streaming and duplicate utility apps.
- Live wallpapers, decorative effects and nonessential customisation frameworks.
- Always-on Novamp AI inference, model daemons, OCR, indexing and LAN gateway.
- Optional cloud connectors and analytics not required for core Android operation.

A package is not removed merely because it appears unnecessary in one process snapshot. Every removal requires dependency review and a boot/device regression test.

## 5. Low-resource policy

Maximum-lightness means removing avoidable work, not disabling critical memory management.

- Start from the branch's known-good product defaults; do not import newer Android Go makefiles wholesale.
- Evaluate Android 10 Go-compatible defaults only against the exact pinned branch and the device's actual RAM/kernel interfaces.
- Do not assume `ro.config.low_ram=true` alone makes a safe Go build.
- Preserve the existing kernel LMK, lmkd, cgroup and ZRAM configuration for initial bring-up.
- Do not change VM tunables, CPU governors, ZRAM size/algorithm, LMK thresholds or kernel configuration without measured before/after data and a rollback.
- Remove unnecessary apps and persistent services only after checking product, framework, vendor, init, permission and overlay dependencies.
- Measure idle PSS/RSS, MemAvailable, swap/ZRAM use, CPU wakeups, boot time, battery drain and thermal behaviour under repeatable conditions.

The device's reported usable memory is about 3.59 GiB, not a full 4 GiB available to applications. Model memory budgets are out of scope for the first ROM image.

## 6. Security and data protection

- Keep SELinux enforcing; do not use broad permissive rules to make a build boot.
- Keep Android's supported file-based encryption design and validate it against the exact device fstab, recovery and vendor configuration.
- Do not assume the currently installed ROM's encryption state is correct or copy its fstab blindly.
- Keep ADB/debug access appropriate to a userdebug engineering build; review and disable unnecessary debug exposure in release builds.
- Keep proprietary blobs and private device captures out of Git.
- Do not flash, wipe, repartition, or replace recovery during source bring-up.
- Before any physical installation, require a verified full backup, a tested restore route, exact partition-layout compatibility, and a known-good recovery path.

## 7. Optional Novamp layers after the base ROM

These are separate deliverables and must not compromise the vanilla system:

1. Novamp Settings additions, only where Android framework integration is justified.
2. Novamp launcher and small utility apps.
3. Optional AI runtime and controller, started on demand and disabled by default.
4. Optional document library and OCR.
5. Optional authenticated local-network service, bound to the local network only and off by default.

Existing Rust controller, scheduler, document, runtime and Kotlin app work may be reused where appropriate. None of those components is a prerequisite for the first bootable ROM.

## 8. Build-host boundary

The reported Windows laptop (Pentium 3825U, 4 GB RAM, HDD) is suitable for editing, ADB, small tests and CI coordination, not a reliable full Android 10 ROM build host. The LineageOS 17.1 planning guidance is substantially higher than this laptop's resources.

A full source sync/build needs a separate adequately provisioned x86_64 Linux host with SSD storage, branch-compatible dependencies and sufficient RAM. Select and validate that host before starting the full platform build. Do not claim a ROM build based on the app's Gradle CI.

## 9. Milestones and exit gates

### M0 — Architecture and source lock
- [x] Select Android 10 / LineageOS 17.1 as first source baseline.
- [x] Record exact audited twolip, sdm660-common and kernel commits.
- [ ] Sync the complete source tree and export a revision-locked manifest.
- [ ] Verify host toolchain and branch-specific build dependencies.

### M1 — Minimal product definition
- [x] Define vanilla keep/omit policy.
- [x] Add Novamp product makefiles without modifying upstream device enablement unnecessarily.
- [ ] Run lunch/product configuration against the complete synced Android 10 source tree.
- [ ] Validate package inheritance and dependency closure.

### M2 — First ROM build
- [ ] Build the engineering image on a suitable Linux host.
- [ ] Inspect image contents, sizes and build logs.
- [ ] Verify image/partition compatibility against the exact device layout.

### M3 — First boot and hardware bring-up
- [ ] Boot through a controlled test path after backup/recovery gates.
- [ ] Validate display, touch, storage, Wi-Fi, Bluetooth, USB, audio, camera, sensors, charging, thermal reporting and SELinux.
- [ ] Record crashes, logs, memory and battery baselines.

### M4 — Low-resource refinement
- [ ] Establish repeatable idle/workload measurements.
- [ ] Make one reversible userspace/package change at a time.
- [ ] Change kernel memory policy only if measurements and source evidence justify it.

### M5 — Optional Novamp features
- [ ] Add selected Novamp apps.
- [ ] Evaluate AI inference independently; keep it off in the base build.
- [ ] Add document and LAN components only after security and resource acceptance tests.

## 10. Current truth

- Android 10 is the selected target, but no Novamp Android 10 ROM has been compiled or booted.
- The LineageOS 17.1 device/common/kernel commits above were source-audited, not built together in this repository.
- A complete Repo lockfile, vendor extraction, successful lunch/configuration evaluation, boot image and system image are still pending. Novamp product makefiles now exist as unbuilt bootstrap scaffolding.
- The existing Kotlin module is an Android app shell, not an operating system.
- Existing AI components are foundations/interfaces, not a working on-device AI system.
- No phone partitions or boot configuration have been changed by this project.
