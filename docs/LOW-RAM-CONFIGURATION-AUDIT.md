# Low-RAM Configuration Audit — Novamp OS / Redmi Note 6 Pro

**Status:** design audit and source-level compatibility review; no ROM has been built or device-tested. The selected first target is Android 10 / LineageOS 17.1. The optimisation priority is minimum idle resource use without sacrificing hardware support or stability.

## 1. Objective and constraints

The target is a 4 GB Redmi Note 6 Pro (`tulip` / device tree `twolip`). The first release is a barebones Android OS, not an always-running AI appliance. It must retain reliable Wi-Fi, Bluetooth, storage, USB, audio/media, camera, charging, thermal reporting and a usable recovery path.

Linux reported 3,761,840 kB usable RAM (~3.59 GiB) on the previously inspected installation. That is a point-in-time device observation, not a guaranteed amount available to Android apps or Novamp. AI model memory budgets are deferred until the base ROM is stable.

Android Go is a set of product defaults and application-facing low-RAM signals, not a promise of a particular free-RAM amount.

## 2. Configuration layers

| Layer | Candidate changes | Risk | Decision |
|---|---|---|---|
| Product/build defaults | Select branch-supported Go-compatible defaults; omit unnecessary apps; avoid live wallpapers/effects | Low–medium | Evaluate after source and device baseline review |
| Framework/app behaviour | Use low-RAM device signal only if supported by the exact branch | Medium | Test launcher, SystemUI, camera, media and accessibility |
| ART/compilation | Use Android 10 branch-supported profile settings | Medium | Keep branch defaults initially; benchmark |
| Userspace memory manager | Configure Android 10 lmkd only after confirming kernel interfaces/cgroups | High | No changes before source and device checks |
| Kernel LMK/cgroups | Preserve coherent in-kernel LMK or userspace lmkd arrangement | Very high | No changes until kernel config, interfaces and boot logs are validated |
| ZRAM/swap | Measure size, algorithm, use, writeback and accounting | High | No tuning before repeatable baseline |
| Services/packages | Remove only reviewed unnecessary components | Medium | Keep networking, storage, audio/media, camera, thermal and required vendor services |
| Optional AI service | Do not start or load models in vanilla OS | Medium | Deferred until ROM acceptance |

## 3. Go-compatible defaults

AOSP Android 10 Go defaults include low-RAM properties, speed-profile compilation settings, profile-based boot image configuration, reduced Java debug information and Go-specific feature declarations. Exact defaults must be read from the pinned source revision before use.

The `ro.config.low_ram` property is consumed by framework APIs such as `ActivityManager.isLowRamDevice()`; it does not by itself configure a safe kernel memory-reclaim path.

Therefore:
- Do not treat `ro.config.low_ram=true` as a complete Android Go conversion.
- Do not import newer Android Go makefiles wholesale into LineageOS 17.1.
- Do not assume a Go launcher or product variable exists until the exact branch makefiles are inspected.
- Keep initial product changes small, reversible and independently testable.

References:
- Android 10 Go defaults: https://android.googlesource.com/platform/build/+/android-10.0.0_r40/target/product/go_defaults_common.mk
- Framework low-RAM API: https://android.googlesource.com/platform/frameworks/base/+/8762a4607896/core/java/android/app/ActivityManager.java

## 4. Android 10 memory-manager compatibility gate

The existing pinned source audit found important Android 10 / LineageOS 17.1 interactions on this device family:

1. Android 10 userspace lmkd can use a vmpressure fallback when PSI/pidfd are unavailable, but depends on kernel interfaces being present and readable.
2. Disabling in-kernel Android LMK without a working memory-cgroup pressure interface can leave lmkd unable to operate correctly.
3. CONFIG_MEMCG=y without CONFIG_MEMCG_SWAP=y can cause Android 10 lmkd swap-accounting reads to fail and alter its kill path.
4. The audited Qualcomm post-boot script and inspected kernel LMK parameter interface do not agree on an `enable_lmk` parameter.
5. The 17.1 Go-specific Qualcomm post-boot block was guarded by a low-memory threshold that does not apply to this 4 GB handset.

These are source-audit findings, not current-device test results. Recheck the exact pinned kernel, device baseline, boot logs and sysfs paths before changing any component. Android 11 has different script behaviour and is not automatically safer.

AOSP LMKD background: https://source.android.com/docs/core/perf/lmkd

## 5. Initial policy: preserve, measure, then tune

### Preserve for first bring-up

- Wi-Fi, Bluetooth and networking.
- Audio, media codecs and video playback.
- Camera framework, camera provider/HAL and required vendor services.
- Storage, USB and MTP.
- Thermal management, charging and battery services.
- SELinux and platform security services.
- Telephony/vendor dependencies until source analysis and device testing show they can safely be removed.

### Candidate reductions after dependency review

- Unused preinstalled consumer apps and duplicate launchers.
- Live wallpapers and unnecessary visual effects.
- Nonessential persistent services and analytics/telemetry packages where appropriate.
- Debug-only components in non-debug builds.
- Unneeded language packs/assets while preserving input methods and accessibility.

Do not remove a package solely because its process appears in one idle snapshot.

## 6. Measurements required before memory-policy changes

Record repeatable post-boot and controlled-workload measurements:
- Build fingerprint, SDK, security patch, product/device/board.
- Kernel release and available kernel config.
- MemTotal, MemAvailable, /proc/vmstat, zones and swap accounting.
- ZRAM size, algorithm and current use where readable.
- Memory cgroup mounts and pressure interfaces.
- Lowmemorykiller parameters and relevant VM tunables.
- Idle process/service snapshot, battery and thermal state.
- Partition layout and free space.

Use the read-only capture workflow and review its output. No kernel tuning is justified by one sample.

## 7. Implementation order

1. Complete source lock and build-host preparation.
2. Build the vanilla Android 10 product without kernel memory-policy changes.
3. Inspect images and partition compatibility before any device boot.
4. After backup/recovery gates, boot and compare idle memory, app launch, Wi-Fi, camera, media, thermal behaviour and stability.
5. Make one userspace/package change at a time with before/after logs and rollback.
6. Only change kernel LMK, cgroups, ZRAM or VM tunables when source evidence and measurements justify it.
7. Evaluate optional AI services only after the base OS is stable.

## 8. Current decision

- **Selected base:** Android 10 / LineageOS 17.1.
- **Optimisation priority:** maximum-lightness.
- **Approach:** minimal vanilla package set and measured service reduction.
- **Kernel approach:** preserve existing LMK/cgroup/ZRAM arrangement for initial bring-up.
- **AI:** absent from vanilla image; optional later.
- **Installation:** not approved; no ROM build or device modification has been validated.

## 9. Evidence labels

- **Source-audited:** findings tied to the pinned snapshots in `ANDROID-10-11-SOURCE-AUDIT.md`.
- **General AOSP guidance:** background only; check exact Android 10 implementation.
- **Pending device test:** current kernel interfaces, partitions, memory behaviour, boot stability and resource impact.
