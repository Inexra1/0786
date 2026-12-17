# Low-RAM Configuration Audit — Redmi Note 6 Pro

**Status:** design audit in progress. This document identifies configuration layers and validation gates; it does not authorize flashing or kernel changes. Android 10 / LineageOS 17.1 remains the provisional first candidate, with Android 11 / LineageOS 18.1 as the alternative.

## 1. Objective and constraints

The target is a 4 GB Redmi Note 6 Pro (tulip / product twolip) used as a dedicated local AI appliance. It must retain reliable Wi-Fi networking, media playback, camera support, local storage access, and a usable recovery path. Idle memory and battery use should be low, but the system must preserve enough RAM for one on-demand inference process and the Android services needed to host it.

Android Go is a set of product defaults and application-facing low-RAM signals, not a promise that a 4 GB device will have a specific amount of free RAM. The AI runtime's peak resident memory must be measured separately from model file size.

## 2. Configuration layers

| Layer | Candidate changes | Risk | Decision |
|---|---|---|---|
| Product / build defaults | Select Go-compatible product defaults where supported; remove unused preinstalled apps; avoid live wallpapers and unnecessary persistent services | Low to medium | Evaluate after source and device baseline review |
| Framework / app behaviour | Use the low-RAM device signal so apps and framework components can choose lighter behaviour | Medium | Test on a built image; check launcher, SystemUI, camera, media and Google app behaviour |
| ART / compilation | Use branch-supported speed-profile and preoptimization settings | Medium | Keep branch defaults initially; benchmark boot, storage and app launch |
| Userspace memory manager | Configure Android 10 lmkd only after confirming the kernel interface and cgroup capabilities | High | Do not change until baseline and source-level kernel checks pass |
| Kernel LMK / cgroups | Preserve a coherent choice between in-kernel LMK and userspace lmkd; verify CONFIG_MEMCG, CONFIG_MEMCG_SWAP, pressure interface and vendor scripts | Very high | No changes until validated against the actual kernel and boot logs |
| ZRAM / swap | Measure configured size, current use, algorithm, writeback and swap accounting | High | No tuning until baseline and sustained-load tests |
| Services / packages | Remove only clearly unused components after dependency review | Medium | Keep Wi-Fi, telephony stack until tested, audio, media codecs, camera, storage and thermal services |
| Runtime / AI scheduler | One shared inference service, bounded queue, model unload and memory reserve | High but isolated from base OS | Implement after a stable bootable baseline exists |

## 3. What Go-compatible defaults can and cannot do

AOSP's Android 10 Go defaults include the low-RAM property, speed-profile compilation settings, profile-based boot image configuration, reduced Java debug information, and Go-specific hardware feature declarations. The exact defaults vary by Android release and must be read from the pinned source revision before importing them. See the Android 10 build source: https://android.googlesource.com/platform/build/+/android-10.0.0_r40/target/product/go_defaults_common.mk

The ro.config.low_ram property is consumed by framework APIs such as ActivityManager.isLowRamDevice(). This allows framework and applications to select less memory-intensive behaviour; it does not itself prove that the kernel memory-reclaim path is configured correctly. Reference: https://android.googlesource.com/platform/frameworks/base/+/8762a4607896/core/java/android/app/ActivityManager.java

Therefore:
- Do not treat setting ro.config.low_ram=true as a complete Android Go conversion.
- Do not import a newer branch's Go makefile wholesale into LineageOS 17.1.
- Do not assume a Go launcher or a Go product variable exists in the exact LineageOS branch until its makefiles are inspected.
- Keep the initial product changes small and independently reversible.

## 4. Android 10 memory-manager compatibility gate

The existing pinned source audit found important Android 10 / LineageOS 17.1 interactions on this device family:

1. Android 10 userspace lmkd can use a vmpressure fallback when PSI/pidfd are unavailable, but it depends on the kernel interfaces being present and readable.
2. Disabling the in-kernel Android LMK without a working memory-cgroup pressure interface can leave the critical lmkd service unable to operate correctly.
3. CONFIG_MEMCG=y without CONFIG_MEMCG_SWAP=y can cause Android 10 lmkd swap-accounting reads to fail and alter its kill path.
4. The audited Qualcomm post-boot script and the inspected kernel LMK parameter interface do not agree on an enable_lmk parameter. A property/script change that assumes the parameter exists may silently fail.
5. The 17.1 Go-specific Qualcomm post-boot block was guarded by a low-memory threshold that does not apply to this 4 GB handset.

These are source-audit findings, not results from the user's currently installed phone. Recheck the exact pinned kernel commit, device baseline, boot logs and sysfs paths before changing any of these components. The Android 11 branch has different script behaviour and is not automatically safer.

AOSP's general LMKD documentation explains the userspace LMKD kernel prerequisites and the distinction between vmpressure and PSI strategies: https://source.android.com/docs/core/perf/lmkd. Its current guidance must not be copied blindly onto this older Android 10 branch.

## 5. Initial policy: preserve, measure, then tune

### Preserve initially

- Wi-Fi, networking and the network stack: required for the local AI server and client access.
- Audio, media codecs and video playback: required for occasional YouTube/media use.
- Camera and camera provider/HAL: required for the planned camera application and photo capture.
- Storage, USB and MTP support: required for model/document transfer and maintenance.
- Thermal management, charging and battery services: required for safe sustained inference.
- Telephony-related framework components until dependency and idle-cost measurements show they can safely be removed. The handset need not be a daily driver, but removing telephony blindly can break shared Qualcomm/vendor dependencies.

### Candidate reductions after dependency review

- Unused preinstalled consumer apps and duplicate launchers.
- Live wallpapers and unnecessary visual effects.
- Nonessential persistent services and analytics/telemetry packages, where legally and technically appropriate.
- Debug-only components in non-debug builds.
- Unneeded language packs and assets, while preserving required input methods and accessibility features.

No package should be removed solely because its process appears in one idle process snapshot.

## 6. Required measurements before memory-policy changes

Capture the actual phone twice after boot settles, with the conditions recorded:
- Android build fingerprint, SDK, security patch, product/device/board.
- Kernel release and available kernel config.
- MemTotal, MemAvailable, /proc/vmstat, zones and swap accounting.
- ZRAM size, algorithm and current usage where readable.
- Memory cgroup mounts and available pressure interfaces.
- Lowmemorykiller parameters and relevant VM tunables.
- Idle process/service snapshot, battery and thermal state.
- Partition layout and free space.

The prepared Phase 2.5 script is read-only and stores its output on the host computer. It has been syntax-checked and mock-ADB tested; it has not yet been run against the physical phone. Follow docs/PHASE-2.5-DEVICE-BASELINE.md and review the generated logs before sharing them.

## 7. Implementation order

1. Run and review the real-device baseline. No root is required for the prepared capture.
2. Confirm exact kernel configuration and pressure/cgroup interfaces from the device and pinned source.
3. Create a minimal product-configuration patch on a separate branch; initially avoid kernel LMK, cgroup, ZRAM and VM-tunable changes.
4. Build a non-flashed test image and inspect build output and image sizes against the physical partition map.
5. Boot only after a verified backup and recovery route exist; compare idle memory, app launch, Wi-Fi, camera, media, thermal behaviour and stability.
6. Add one memory-policy change at a time, with before/after logs and a rollback path.
7. Only then benchmark the inference service and select a model/runtime based on measured peak RAM, throughput and temperature.

## 8. Current decision

- **Provisional platform:** Android 10 / LineageOS 17.1.
- **Alternative:** Android 11 / LineageOS 18.1 if Android 10 fails a concrete compatibility or stability gate.
- **Low-RAM approach:** a carefully audited Go-compatible product configuration, not a blind property toggle.
- **Kernel approach:** preserve the existing coherent LMK/cgroup/ZRAM arrangement until device evidence supports a change.
- **No installation approval:** no ROM build, flash, repartition, kernel tuning or device modification has been validated by this document.

## 9. Evidence labels

- **Source-audited:** findings tied to the pinned source snapshots in docs/ANDROID-10-11-SOURCE-AUDIT.md and the earlier technical audit.
- **General AOSP guidance:** useful background, but not a substitute for checking the old branch's exact implementation.
- **Pending device test:** all claims about the actual handset's present kernel, memory interfaces, ZRAM, partitions and runtime behaviour.
