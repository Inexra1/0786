# Novamp OS — Baseline Package Dependency Matrix

**Source scope:** the pinned twolip `device.mk`, `lineage_twolip.mk`, and SDM660-common `sdm660.mk` at the revisions recorded in `manifests/novamp-twolip-android10.xml`.

**Purpose:** define what must remain in the first bootable image and what can be investigated for later reduction. This is a source-level review, not a resolved Soong/Make dependency graph. No package removals are authorized by this document.

## Decision categories

- **KEEP — baseline:** required for core Android operation, advertised hardware, or device integration. Retain for first boot and hardware validation.
- **REVIEW — later only:** a plausible optional feature or user-facing app. Consider removal only after baseline acceptance, checking references and testing the exact image.
- **DO NOT GUESS:** dependency closure is not established by the source excerpt alone. Keep until the full source build proves otherwise.

## Keep in the first baseline

| Area | Pinned-tree examples | Why it stays |
|---|---|---|
| Core product | `core_64_bit.mk`, `full_base_telephony.mk`, product launch compatibility config | Framework ABI and phone product baseline. |
| Device ramdisk | `fstab.qcom`, `init.device.rc`, shared Qualcomm init scripts | Mounts, device startup, USB and hardware initialization. |
| Audio | Audio HAL/service implementations, `audio.primary.sdm660`, mixer and platform XML, sound-trigger components | Speaker, earpiece, microphone, Bluetooth audio and routing. |
| Bluetooth | Bluetooth QTI HAL/configuration and Bluetooth audio integration | Bluetooth radio and audio compatibility. |
| Camera | Camera provider services, camera interfaces, `libcamera_sdm660_shim`, camera vendor libraries | Camera preview/capture and vendor ABI compatibility. |
| Display/graphics | Gralloc, HWC, mapper/allocator, display config, memtrack and panel overlays | Boot animation through UI composition, display and graphics. |
| Storage/permissions | Core storage framework, device fstab, permission XML and RRO overlays | Correct mount behaviour and app-visible hardware capabilities. |
| GNSS/sensors | GNSS service, sensor HAL/service, sensor configs | Location, rotation, proximity and other device sensors. |
| Power/thermal/health | Qualcomm power service, thermal HAL, health service, thermal config | Charging, thermal safety and platform power integration. |
| Media | Qualcomm OMX codecs, codec XML/performance profiles, media extensions | Hardware decode/encode and supported media formats. |
| Radio/telephony | RIL, radio HIDL, IMS support and required QMI libraries | Cellular service and emergency/phone functionality. |
| Wi-Fi/network | Wi-Fi HAL, supplicant, hostapd, WCNSS service, netd integration | Wi-Fi, hotspot and network stack. |
| USB | Device USB service and Qualcomm USB init/config scripts | USB modes, charging/data and ADB. |
| Biometrics/lights/vibrator | Fingerprint service, light service, vibrator HAL | Device-specific input/feedback hardware. |
| Security | SELinux policy, seccomp, vendor permissions, verified-boot declarations and VNDK compatibility | Security boundary and framework/vendor compatibility. |

The device tree also copies audio calibration, display calibration, media profiles, codec capability files, Wi-Fi configuration, keylayouts and input-device configuration. These are not “unused files” simply because they do not appear as app icons.

## Later review candidates — not first-build removals

| Component | Source evidence | Safe review question |
|---|---|---|
| `Snap` | Common tree includes Snap camera application | Can a different camera app be selected without losing required camera permissions, intents or features? Keep the camera HAL/provider regardless. |
| `FM2`, `qcom.fmradio`, ANT+ packages | Conditional FM package group and ANT+ services/libraries | Does the device expose these features and does the intended user require them? Check init services and vendor dependencies before removal. |
| `XiaomiDoze` | Common tree package | Is ambient display/doze functionality used by this panel/device configuration? Test proximity, pickup and battery behaviour. |
| LiveDisplay services | Lineage display enhancement services | Can the feature be disabled without breaking display calibration or colour configuration? Distinguish optional UI from display HAL. |
| `vendor.lineage.trust@1.0-service` | Common tree service | Identify all consumers and whether any security/status UI depends on it before considering removal. |
| RCS components | IMS/RCS manager and presence packages | Is RCS supported/required by the selected carrier configuration? Preserve baseline telephony until tested. |
| IR service | Consumer IR HAL/service and feature declaration | Confirm hardware presence and user requirements; don't infer from product name alone. |
| Wi-Fi Display | WFD library and boot jar | Is wireless display a required use case? Check framework references and feature declarations. |
| ANT+ | ANT service, app, library and permission XML | Confirm no device/vendor service dependency; omit only as a complete feature group. |
| Qualcomm tether offload | IPACM and offload libraries/configuration | Does hotspot/tethering still work without hardware offload? Test both Wi-Fi and USB tethering before removal. |
| Lineage customization overlays | `overlay-lineage`, LiveDisplay and related overlays | Remove only individual optional overlays after checking resource resolution and RRO enforcement. Never remove device/panel overlays as a group. |

## Explicit exclusions for the first cleanup pass

Do not remove or disable:
- telephony, IMS, radio, emergency-call or carrier configuration components;
- camera provider/HAL, camera shims, codecs or media profiles;
- display, gralloc, composer, mapper, panel calibration or graphics services;
- Wi-Fi, Bluetooth, USB, storage, audio or sensor HALs;
- health, thermal, power, charging or battery reporting;
- SELinux, seccomp, permissions, verified-boot compatibility or recovery support;
- Qualcomm init scripts, vendor libraries or proprietary blob groups based only on process names or apparent idle status.

## Required evidence for each future removal

For every proposed package/service removal, record:

1. Exact package/module name and the source makefile that adds it.
2. All direct references from product makefiles, init RC files, overlays, permissions, boot jars, Soong namespaces and vendor makefiles.
3. Whether another required package has a runtime or link-time dependency on it.
4. Expected image-size and idle-memory impact. Do not promise RAM savings from package count alone.
5. A one-change patch with a simple revert path.
6. Build success and exact-device tests for the affected function plus boot, idle, suspend/resume, charging and restart.

Only the resolved package list from a successful Android 10 `lunch` configuration and a complete source tree can close the dependency question. The source-level matrix is intentionally conservative.

## Conclusion

The biggest safe first-image savings are expected from not adding Google Apps, duplicate consumer apps, optional customization layers and any always-on Novamp AI/document services. The Qualcomm hardware stack is not the place to chase arbitrary package-count reductions. First establish a working baseline; then remove optional feature groups one at a time with measurable results.
