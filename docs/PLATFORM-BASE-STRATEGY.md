# Platform Base Strategy — Novamp OS

**Status:** Android 10 is selected as the first ROM source baseline; no ROM has been built or device-tested.
**Target:** Redmi Note 6 Pro (`twolip` device tree / `tulip` vendor identity), 4 GB RAM class.

## 1. Product decision

Novamp OS is a barebones Android custom ROM, not an AI appliance image. The first release must be a small, stable, bootable Android 10 system. AI inference, document indexing and LAN services are optional later components and stay out of the base image.

The user has selected:
- Android 10 / API 29.
- Maximum-lightness as the primary optimisation goal.
- A vanilla, Google-app-free first build.

## 2. Selected source baseline

Use the audited LineageOS 17.1 source family as the first technical baseline:

| Component | Selected snapshot |
|---|---|
| Main manifest branch | `lineage-17.1`; declares AOSP `android-10.0.0_r41` |
| Device tree | `android_device_xiaomi_twolip`, `a3bd1bdd89f66571f6872aac23f726ca86e747f3` |
| Shared device tree | `android_device_xiaomi_sdm660-common`, `618ca9102fd2ecb0f8078857dbd838736355720e` |
| Kernel | `android_kernel_xiaomi_sdm660`, `b36049da719928cadda6f06f7f128c1e93f2df05` |

The source audit records these exact device/common/kernel revisions. A complete revision-locked Repo manifest must still be generated from a successfully synced workspace. Do not treat mutable branch names as a reproducible source lock.

Android 11 / LineageOS 18.1 remains a contingency if Android 10 encounters a concrete blocker. Android 9 is not the planned target. Do not combine source, vendor files or extraction helpers from different branches.

## 3. Why LineageOS 17.1 is the first baseline

The exact twolip device tree, matching sdm660-common tree, kernel snapshot and proprietary-file manifests have already received the deepest source audit in this repository. This is a practical hardware-enablement baseline; Novamp's product layer and branding remain independent.

This choice does not prove the old source is secure for current daily use, reproducible today, or compatible with every donor blob. Those require explicit source, licensing, build and device validation.

## 4. Minimal product policy

First build: a vanilla, Google-app-free engineering image.

Keep Android framework, SystemUI, Settings, launcher, permissions, networking, Wi-Fi, Bluetooth, USB/ADB, storage/MTP, display/graphics/input, audio/media codecs, camera, thermal/charging/power, SELinux and required vendor services.

Keep telephony components in the initial image until source dependency analysis and device testing show they can be removed safely.

Omit bundled Google Apps, duplicate consumer apps, live wallpapers, decorative effects, unnecessary customisation frameworks, always-on AI inference, OCR, document indexing and cloud connectors.

Do not remove packages solely based on a process snapshot or package count. Verify product, framework, vendor, init, overlay and permission dependencies, then run regression tests.

## 5. Maximum-lightness strategy

- Start from known-good Android 10 / LineageOS 17.1 defaults.
- Evaluate Go-compatible defaults against the exact branch; do not copy newer makefiles blindly.
- Do not assume `ro.config.low_ram=true` alone configures a safe low-RAM system.
- Preserve the existing kernel LMK, lmkd, cgroup and ZRAM setup for first bring-up.
- Make no speculative kernel, VM, governor, ZRAM or LMK changes.
- Measure idle PSS/RSS, MemAvailable, swap use, CPU wakeups, boot time, battery and thermal behaviour before and after each isolated change.
- Keep AI processes absent from the vanilla build; later AI services must be optional, on-demand and independently disableable.

The low-RAM audit explains Android 10 lmkd and kernel-interface risks. Treat those findings as source-level gates, not as permission to tune the phone.

## 6. Required acceptance gates

Before a ROM can be considered usable:
- Complete source sync and revision lock.
- Verify branch-specific toolchain and build host.
- Validate all required donor blobs and licences; keep proprietary files out of Git.
- Build the vanilla image without flashing.
- Check image sizes against the actual device partition map.
- Verify backup and recovery route before any installation.
- Test boot, display, touch, storage, Wi-Fi, Bluetooth, USB, audio, media, camera, sensors, charging, thermal behaviour and SELinux.
- Record repeatable idle and workload measurements.

## 7. Current boundaries

No full ROM source checkout, complete Repo lockfile, Novamp product makefiles, vendor extraction, boot image, system image or physical-device ROM test is claimed complete. No phone partitions or boot configuration have been changed.

See [ROM architecture](ROM-ARCHITECTURE.md), [Android 10/11 source audit](ANDROID-10-11-SOURCE-AUDIT.md), [low-RAM audit](LOW-RAM-CONFIGURATION-AUDIT.md), and [build host requirements](BUILD-HOST-REQUIREMENTS.md).
