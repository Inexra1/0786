# Novamp OS — Pinned Device-Tree Audit

**Scope:** read-only review of the exact LineageOS device/common-tree commits pinned by `manifests/novamp-twolip-android10.xml`.
**Result:** configuration risks and validation requirements recorded. No upstream files were modified.

## Reviewed inputs

- [twolip BoardConfig.mk](https://github.com/LineageOS/android_device_xiaomi_twolip/blob/a3bd1bdd89f66571f6872aac23f726ca86e747f3/BoardConfig.mk)
- [twolip device.mk](https://github.com/LineageOS/android_device_xiaomi_twolip/blob/a3bd1bdd89f66571f6872aac23f726ca86e747f3/device.mk)
- [twolip lineage_twolip.mk](https://github.com/LineageOS/android_device_xiaomi_twolip/blob/a3bd1bdd89f66571f6872aac23f726ca86e747f3/lineage_twolip.mk)
- [sdm660-common BoardConfigCommon.mk](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/blob/618ca9102fd2ecb0f8078857dbd838736355720e/BoardConfigCommon.mk)

## Findings

### 1. Product inheritance is deliberately broad

The upstream `lineage_twolip.mk` inherits:
- 64-bit core product support;
- full base telephony;
- the Android product-launched-with-O-MR1 compatibility configuration;
- `vendor/lineage/config/common_full_phone.mk`;
- the twolip `device.mk`.

The Novamp bootstrap product inherits this file unchanged. Therefore it is not yet a minimum-app or minimum-service image. In particular, do not infer that clearing `PRODUCT_GMS_CLIENTID_BASE` removes Google packages or all Lineage optional packages. The actual resolved package list must be inspected after `lunch` on a complete source tree.

### 2. Hardware enablement must be preserved for the first build

The pinned device `device.mk` pulls in shared SDM660 configuration, the phone/XHDPI/4096 Dalvik heap profile, device properties, audio configuration, display calibration overlays, FM support, the device fstab and init service, the camera shim, USB service, and vendor makefiles when present.

These are functional dependencies, not safe first-pass cleanup targets. The first build should retain them. Package/service reduction is deferred until a baseline image boots and each candidate removal has a documented dependency review and regression test.

### 3. Partition sizes are declared, not yet independently verified

The twolip `BoardConfig.mk` declares:
- system image: 3,221,225,472 bytes (3 GiB);
- vendor image: 2,147,483,648 bytes (2 GiB).

The common board configuration declares 64 MiB boot and recovery image sizes, and a 256 MiB cache image for the non-A/B OTA configuration path.

These are build-time declarations from the pinned source. They are **not proof** that the user's physical phone has matching partition sizes or layout. Before any image installation, compare the declarations against an authoritative partition map for the exact handset variant and its current firmware/recovery state. No flashing is part of source preparation.

### 4. Vendor security patch metadata is very old

The pinned twolip BoardConfig declares `VENDOR_SECURITY_PATCH := 2018-11-01`. This is inherited vendor metadata, not evidence that the complete Android 10 build is patched to that date or later. The Android 10 / LineageOS 17.1 baseline is end-of-life.

A public or daily-use release must have a separately maintained security-backport plan covering framework, kernel, vendor-facing components and known device-specific vulnerabilities. Do not simply change the displayed patch-level property to a newer date without applying and validating the corresponding fixes.

### 5. Common board target names Adreno 512

The pinned SDM660 common BoardConfig declares `TARGET_BOARD_PLATFORM_GPU := qcom-adreno512`. The Redmi Note 6 Pro is commonly identified with Adreno 509 hardware. This target string may be part of the shared Qualcomm build integration rather than a literal GPU model assertion, so it must not be “corrected” by guesswork.

During source sync and build, inspect the selected graphics HAL/driver package set and confirm that the vendor graphics stack is the one intended for tulip. Validate actual rendering, composition, video playback and camera preview on a controlled boot before changing this value.

### 6. Kernel and memory policy remain upstream-controlled

The common board configuration selects the SDM660 kernel source, Clang compilation and `Image.gz-dtb`; the device BoardConfig selects `tulip_defconfig`. The shared configuration also defines Qualcomm display, audio, Wi-Fi, telephony, SELinux and recovery integration.

Do not tune kernel memory management, CPU scheduling, ZRAM, graphics caches or power settings before the baseline boots and repeatable measurements exist. A “lighter” setting that breaks camera, radio, suspend or memory reclaim is not an improvement.

## Required gates before first build

- [ ] Complete LineageOS 17.1 source sync and export `repo manifest -r`.
- [ ] Run `lunch novamp_twolip-userdebug` and capture the resolved product configuration.
- [ ] Inspect the final `PRODUCT_PACKAGES` list; distinguish Google packages from the Lineage full-phone package set.
- [ ] Verify vendor makefiles and proprietary blob hashes against authorized Android 10 donor files.
- [ ] Review generated image sizes against an authoritative partition map; do not rely on BoardConfig declarations alone.
- [ ] Record the inherited vendor patch level and create a real security-backport plan before any public/daily-use release.
- [ ] Confirm graphics driver selection and all essential hardware on a controlled boot.

## Audit conclusion

The pinned upstream tree contains the expected broad device integration, but the current Novamp product is still a conservative bootstrap. Its first engineering image should prioritize compatibility over aggressive package removal. The most important newly documented release risks are the unverified physical partition map, stale vendor security patch metadata, and the need to inspect the actual inherited package set rather than assuming the product is already minimal.
