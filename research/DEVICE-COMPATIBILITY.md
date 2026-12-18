# Device Compatibility Research: Xiaomi Redmi Note 6 Pro (`tulip`) — Android 9 Go vs Android 10 Go

**Project:** Novamp AI Appliance (Phase 1 Research)  
**Target device:** Xiaomi Redmi Note 6 Pro (codename `tulip`; LineageOS codename `twolip`)  
**Scope:** Evaluate the feasibility of building a minimal **Android 9 Go (API 28)** system for `tulip`, and compare **Android 10 Go (API 29)** as a fallback.  
**Research date:** 2026-12-16  
**Safety note:** No physical device was flashed or modified. No ROM images, kernels, or proprietary firmware binaries were downloaded or committed to this repository. Architecture and model-stack documents owned by other contributors were not modified.

---

## Executive Summary & Final Recommendation

**Final recommendation:** **`not yet enough evidence to decide`**

There is substantial open-source evidence that **standard (non-Go) Android 9 (Pie)** and **standard (non-Go) Android 10 (Q)** have both been booted and used on `tulip`. However, there is **not yet enough evidence to lock the Novamp appliance onto either Android 9 Go or Android 10 Go**, for four concrete reasons:

1. **Zero verified Android Go builds on `tulip`:** Every documented ROM/device tree inspected for `tulip` targets standard (non-Go) Android 9 or Android 10. Moreover, Xiaomi's stock `tulip` 4.4 kernel defconfig and LineageOS's 4.4.247 `tulip_defconfig` both leave the legacy in-kernel Low Memory Killer enabled (`CONFIG_ANDROID_LOW_MEMORY_KILLER=y`) and do **not** enable `CONFIG_MEMCG`, `CONFIG_MEMCG_SWAP`, or `CONFIG_PSI` (Linux 4.4 lacks upstream PSI without backports). Without kernel reconfiguration, userspace `lmkd` cannot operate in its intended `vmpressure` (Android 9/10) or PSI (Android 10) mode.
2. **No physical target-unit inspection yet:** Multiple hardware and firmware facts vary per unit (display/touch panel supplier, camera sensor vendor, fingerprint IC supplier, current MIUI/TrustZone version, bootloader unlock state, `fastboot getvar anti` rollback index, and exact GPT partition sizes such as `cust`).
3. **Unresolved API 28 vs API 29 runtime constraint:** `README.md` notes an API 28 build path for the planned inference runtime, but Phase 1 has not yet confirmed whether API 28 is a strict ceiling, whether API 29 works identically, or whether Android Go's `ro.config.low_ram=true` defaults (including `dalvik.vm.heapsize=256m` and disabled features) help or hurt local model serving on **4 GB RAM**.
4. **Sharp trade-off between stock-matched Pie blobs and tree maturity:** Xiaomi **never shipped official Android 10** for `tulip` (final official MIUI is Android 9 `V12.0.1.0.PEKMIXM`), so Android 9 matches `tulip`'s native firmware and 32-bit camera stack directly — yet the available Android 9 device trees are older, unmaintained 2019 snapshots with real defects (missing LineageOS 16.0 kernel branch, permissive SELinux in PixelExperience, wrong vendor size in PE/MoKee, deleted vendor repo). Conversely, **Android 10 (`LineageOS/android_device_xiaomi_twolip` `lineage-17.1`)** is a much more mature, formerly **official** tree with enforcing SELinux and strict VNDK — but it depends on cross-device Android 10 blobs (`jasmine` / Mi A2), a camera shim (`libcamera_sdm660_shim.so`), and FBE encryption that broke F2FS on `/data`.

### Conditional Decision Path (for Phase 2)

| Condition discovered in Phase 2 | Recommended OS baseline |
|---|---|
| Inference runtime **strictly requires API 28** | Start with **minimal stripped Android 9 (API 28)** — prototype **without** `go_defaults.mk` first, then benchmark `ro.config.low_ram=true` selectively. Use `LineageOS/android_device_xiaomi_twolip` (`lineage-16.0`) + `sdm660-common` (`lineage-16.0`) paired with a Pie 4.4 kernel (`MoKee/android_kernel_xiaomi_tulip` `mkp`, `Genom-Project` `sdm-pie`, or `MiCode` `tulip-p-oss`) and blobs extracted from official `tulip` MIUI `V10.3.6.0`–`V12.0.1.0.PEKMIXM`. |
| Inference runtime **supports API 29+ (Android 10)** | **Android 10 (API 29)** via `LineageOS/android_device_xiaomi_twolip` (`lineage-17.1`) + `sdm660-common` (`lineage-17.1`) + `android_kernel_xiaomi_sdm660` (`lineage-17.1`, Linux 4.4.247) is the **more practical community-maintained base** — provided you accept extracting both `tulip` (`V10.3.6.0.PEKMIXM` camera) and `jasmine` (`V11.0.17.0.QDIMIXM` common) blobs and using ext4 (not F2FS) on `/data` with FBE. |
| Appliance workload needs full Dalvik heap / no Go restrictions on 4 GB RAM | Prefer a **minimal non-Go build** (stripped apps/services) over literal `go_defaults.mk`, because `tulip`'s 4 GB RAM is 4–8× Android 9/10 Go's minimum RAM target (512 MB). |

> **Important constraint reminder:** Both Android 9 (API 28) and Android 10 (API 29), their Android Go editions, official Xiaomi MIUI updates for `tulip` (ended October 2021), and LineageOS 16.0/17.1 are all **end-of-life (EOL)** for security updates. Because Novamp is intended as a private local-network appliance, strict network isolation is mandatory if either EOL version is deployed.

---

## Evidence Classification Legend

Throughout this document, claims are tagged to separate evidence from inference:

- **[Verified fact]** — Directly confirmed from primary source files, git commits, API inspection, official documentation, or logged bootloader/EDL output cited in Section 11.
- **[Reasonable assumption]** — Engineering inference grounded in verified facts, but not yet directly verified on the Novamp target unit or in a live build.
- **[Unknown]** — Cannot be confirmed without building the tree, benchmarking the inference runtime, or inspecting the physical Redmi Note 6 Pro unit.

---

## 1. Target Hardware Profile

**[Verified fact]** Across `LineageOS/lineage_wiki` (`_data/devices/twolip.yml`), `LineageOS/android_device_xiaomi_twolip` `README.md`, and `MiCode/Xiaomi_Kernel_OpenSource` (`tulip-p-oss`), the Redmi Note 6 Pro has the following hardware characteristics:

| Subsystem | Specification | Notes |
|---|---|---|
| Commercial name / model IDs | Xiaomi Redmi Note 6 Pro (`M1806E7TG`, `M1806E7TH`, `M1806E7TI`) | `fastboot getvar product` returns `tulip`. |
| Codenames | Xiaomi: **`tulip`**; LineageOS: **`twolip`** | Renamed in commit [`b10daf35c5`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/b10daf35c505b37abb29c17bf2a8f0a750c10d11) (`2019-09-18`) due to collision with `zte_tulip`. OTA assert accepts `tulip,twolip`. |
| SoC | Qualcomm Snapdragon 636 (`SDM636`) | Uses the `sdm660` platform/bootloader family (`TARGET_BOARD_PLATFORM := sdm660`, `CONFIG_ARCH_SDM660=y`). |
| CPU / GPU | 8× Kryo 260 (4×1.8 GHz + 4×1.6 GHz), ARM64 / Adreno 509 | Note: `sdm660-common` sets `TARGET_BOARD_PLATFORM_GPU := qcom-adreno512` (common-tree string); PE/MoKee/TWRP set `qcom-adreno509`. |
| RAM | Target unit: 4 GB LPDDR4X (device exists in 3/4/6 GB SKUs) | Confirmed in repo `README.md`. |
| Storage | Target unit: 64 GB advertised eMMC 5.1 (~58.24 GiB raw Drive 0) + microSDXC (shared SIM slot, up to 256 GB) | Repo `README.md` notes a 16 GB microSD currently available. |
| Launch OS / API | Android 8.1.0 Oreo (MIUI 9/10), API 27 (`product_launched_with_o_mr1.mk`) | Released September–October 2018. |
| Display | 6.26" IPS LCD, 1080×2280 (19:9 with notch), 440 dpi | Three panel variants in DTS/QDCM (Section 7). |
| Wireless | Wi-Fi 802.11 a/b/g/n/ac, Bluetooth 5.0 (WCN3990 / `cherokee`), FM, GPS/GLONASS | `CONFIG_BTFM_SLIM_WCN3990=y`. |
| Cameras | Rear: 12 MP + 5 MP depth; Front: 20 MP + 2 MP depth | Multi-vendor sensor/module SKUs (Section 7). |
| Other peripherals | Rear fingerprint (FPC1020 or Goodix), IR blaster (`/dev/spidev7.1`), 3.5 mm jack, notification LED, USB OTG, 4000 mAh battery | `tulip` wiki and `init.device.rc`. |

**[Unknown]** Which exact RAM/SKU regional variant (`Global` / `India` / etc.), display panel, touch IC, fingerprint sensor, and camera module suppliers are installed in the project's physical unit.

---

## 2. Device-Specific Android 9 Device Trees & Availability

**[Verified fact]** Multiple Android 9 (Pie) device trees for `tulip` / `twolip` remain publicly accessible on GitHub, though **all are historical/unmaintained (last touched in 2019)** and several have broken dependencies or config defects:

| Repository | Branch | Last commit (verified) | Kernel / vendor dependencies | Status & notable caveats |
|---|---|---|---|---|
| [`LineageOS/android_device_xiaomi_twolip`](https://github.com/LineageOS/android_device_xiaomi_twolip/tree/lineage-16.0) | `lineage-16.0` | [`83bc21f9af`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/83bc21f9af) (`2019-09-19`) | `sdm660-common` (`lineage-16.0`) → `android_kernel_xiaomi_sdm660` (no `lineage-16.0` branch exists!) | **Never official** in LineageOS (`twolip.yml` lists `[17.1, 18.1]` only). Clean partition sizes (3 GiB system / 2 GiB vendor), `tulip_defconfig`, `V10.3.2.0.PEKMIXM` fingerprint, `VENDOR_SECURITY_PATCH := 2018-11-01`. No matching `TheMuppets` `lineage-16.0` vendor branch. |
| [`LineageOS/android_device_xiaomi_sdm660-common`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/tree/lineage-16.0) | `lineage-16.0` | [`d292a85ea7`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/commit/d292a85ea7) (`2019-09-13`) | `android_kernel_xiaomi_sdm660`, `android_packages_resources_devicesettings` | Common tree shared with `wayne`/`jasmine`/`whyred` etc.; `tulip` added in [`4df3933f69`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/commit/4df3933f69) (`2019-09-02`). `BOARD_VNDK_VERSION` is **not set** (uses `vndk-sp` helper). Pulls many common blobs from `jasmine`, `wayne`, `enchilada`, and `LA.UM.7.2.r1-06900-sdm660.0`. |
| [`MoKee/android_device_xiaomi_tulip`](https://github.com/MoKee/android_device_xiaomi_tulip/tree/mkp) | `mkp` | [`2e104d760e`](https://github.com/MoKee/android_device_xiaomi_tulip/commit/2e104d760e) (`2019-06-04`) | `MoKee/android_kernel_xiaomi_tulip` (`mkp`), `MoKee/android_vendor_xiaomi_tulip` (`mkp`) | Self-contained (non-commonized) tree. Sets `VENDOR_SECURITY_PATCH := 2018-06-05`, **`BOARD_VENDORIMAGE_PARTITION_SIZE := 838860800` (800 MiB — smaller than physical 2 GiB)**, `tulip-perf_defconfig`. No `androidboot.selinux=permissive` in cmdline, no `mokee.dependencies` file. |
| [`PixelExperience-Devices/device_xiaomi_tulip`](https://github.com/PixelExperience-Devices/device_xiaomi_tulip/tree/pie) | `pie`, `pie-caf` | [`b25e42a515`](https://github.com/PixelExperience-Devices/device_xiaomi_tulip/commit/b25e42a515) (`2019-07-15`) | `aosp.dependencies` references `darkbeast69/vendor_xiaomi_tulip` (**HTTP 404**), `darkbeast69/vendor_xiaomi_MiuiCamera`, `MoKee/android_kernel_xiaomi_tulip` (`mkp`) | Forked from MoKee (`Copyright (C) 2018 The Mokee Project`). Explicitly **reverted enforcing SELinux** in [`ad5f91c20c`](https://github.com/PixelExperience-Devices/device_xiaomi_tulip/commit/ad5f91c20c) (`pie`) and [`377a623ca6`](https://github.com/PixelExperience-Devices/device_xiaomi_tulip/commit/377a623ca6) (`pie-caf`), adding `androidboot.selinux=permissive`. Same 800 MiB vendor size and `2018-06-05` security patch. |
| [`Advertpavan/device_xiaomi_tulip`](https://github.com/Advertpavan/device_xiaomi_tulip) | `pie`, `aicp`, `reloaded-caf`, `syberia` | [`66a443c59c`](https://github.com/Advertpavan/device_xiaomi_tulip/commit/66a443c59c) (`2019-09-03`) | `Advertpavan/vendor_xiaomi_tulip` (`pie`), `Advertpavan/kernel_xiaomi_tulip` (`pie`) | Personal fork referenced in XDA AICP P 14.0 thread. Not audited in full; lower long-term provenance than LineageOS/MoKee. |
| `LineageOS/android_device_xiaomi_tulip` | — | — | — | **[Verified fact]** Does **not** exist (HTTP 404); use `twolip`. |

For comparison, the Android 10 LineageOS tree:

| Repository | Branch | Last commit (verified) | Notes |
|---|---|---|---|
| [`LineageOS/android_device_xiaomi_twolip`](https://github.com/LineageOS/android_device_xiaomi_twolip/tree/lineage-17.1) | `lineage-17.1` | [`a3bd1bdd89`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/a3bd1bdd89) (`2020-05-21`) | **Officially supported** LineageOS 17.1 starting `2020-01-04` (later promoted to `18.1` in April 2021). Matches `sdm660-common` `lineage-17.1` ([`618ca9102f`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/commit/618ca9102f) / [`7bdc72a713`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/commit/7bdc72a713)) and `android_kernel_xiaomi_sdm660` `lineage-17.1` (Linux `4.4.247`). |

**[Verified fact]** None of the inspected `tulip` Android 9 or Android 10 device trees inherit `go_defaults.mk` / `go_defaults_common.mk` or set `ro.config.low_ram=true`. Building an Android Go image therefore requires adding Go product inheritance and tuning manually (and validating the kernel — see Section 3).

**[Reasonable assumption]** `LineageOS/android_device_xiaomi_twolip` (`lineage-16.0`) + `sdm660-common` (`lineage-16.0`) is the cleanest structural starting point for Android 9 if paired with a verified Pie 4.4 kernel and properly extracted blobs, because it avoids PE/MoKee's 800 MiB vendor mismatch, deleted vendor dependency, and hardcoded permissive cmdline. However, because it was never officially shipped by LineageOS, buildability is **unproven** until synced and compiled.

---

## 3. Compatible Kernel Sources and Configurations

### 3.1 Available Kernel Repositories

**[Verified fact]** All verified Android 9 and Android 10 kernel trees for `tulip` are based on Qualcomm **Linux 4.4 (`msm-4.4`)**:

| Repository | Branch | Kernel version | Defconfig | Last commit / CAF base | Notes |
|---|---|---|---|---|---|
| [`MiCode/Xiaomi_Kernel_OpenSource`](https://github.com/MiCode/Xiaomi_Kernel_OpenSource/tree/tulip-p-oss) | `tulip-p-oss` | `4.4.153` | `tulip-perf_defconfig` | [`547bbe80b0`](https://github.com/MiCode/Xiaomi_Kernel_OpenSource/commit/547bbe80b0) (`2019-05-13`), `LA.UM.7.2.r1-04900-sdm660.0` | **Official Xiaomi Pie OSS drop.** No `tulip-q-oss` branch exists! |
| [`LineageOS/android_kernel_xiaomi_sdm660`](https://github.com/LineageOS/android_kernel_xiaomi_sdm660) | *No `lineage-16.0`!* | — | — | — | **[Verified fact]** Only branches `lineage-15.1` (no `tulip` defconfig — only `sdm660`/`whyred`), `lineage-17.1`, `18.0`, `18.1`, `19.0`, `19.1`, `20`, `21`, `22.2` exist. |
| [`LineageOS/android_kernel_xiaomi_sdm660`](https://github.com/LineageOS/android_kernel_xiaomi_sdm660/tree/lineage-17.1) | `lineage-17.1` | `4.4.247` | `tulip_defconfig` | [`b36049da71`](https://github.com/LineageOS/android_kernel_xiaomi_sdm660/commit/b36049da71) (`2020-12-13`), `LA.UM.8.4.r1-06200-8x98.0` + `android-4.4-p` | Official LineageOS 17.1 (Android 10) kernel; compiled with Clang (`TARGET_KERNEL_CLANG_COMPILE := true`). |
| [`MoKee/android_kernel_xiaomi_tulip`](https://github.com/MoKee/android_kernel_xiaomi_tulip/tree/mkp) | `mkp` | `4.4.210` | `tulip-perf_defconfig` | `df619ed490` (`2020-01-19`, `Build wifi inline`), `c84df8a140` (`LA.UM.7.2.r1-08100-sdm660.0`) | Used by both MoKee `mkp` and PixelExperience `pie` (`aosp.dependencies`). |
| [`Genom-Project/android_kernel_xiaomi_tulip`](https://github.com/Genom-Project/android_kernel_xiaomi_tulip/tree/sdm-pie) | `sdm-pie` | `4.4.210` | `tulip-perf_defconfig` | `2e83ae9ce4` (`2020-01-19`), `LA.UM.7.2.r1-08100-sdm660.0` | Shares exact `c84df8a140` CAF merge commit with MoKee `mkp`. |
| [`Advertpavan/kernel_xiaomi_tulip`](https://github.com/Advertpavan/kernel_xiaomi_tulip/tree/pie) | `pie` | `4.4.190` | (unverified) | `bb857a45c7` (`2019-08-26`) | Earlier Pie kernel merged with Linux `4.4.190`. |
| [`ryan-andri/android_kernel_xiaomi_tulip`](https://github.com/ryan-andri/android_kernel_xiaomi_tulip/tree/android-10) | `android-10` | `4.4.234` | (unverified) | `e8f078ccc7` (`2020-09-01`) | Community Android 10 kernel. |

### 3.2 Defconfig Audit: Critical Findings for Android 9 Go & Android 10 Go

**[Verified fact]** Direct inspection of `MiCode/Xiaomi_Kernel_OpenSource` (`tulip-p-oss`, `arch/arm64/configs/tulip-perf_defconfig`, 700 lines) and `LineageOS/android_kernel_xiaomi_sdm660` (`lineage-17.1`, `arch/arm64/configs/tulip_defconfig`, 749 lines) reveals:

| Kernel option / feature | `MiCode tulip-p-oss` (`tulip-perf_defconfig`) | `LineageOS 17.1` (`tulip_defconfig`) | Impact on Android 9 Go / 10 Go |
|---|---|---|---|
| `CONFIG_ANDROID_LOW_MEMORY_KILLER` | **`=y`** | **`=y`** | **High.** Per [AOSP `lmkd` docs](https://source.android.com/docs/core/perf/lmkd), userspace `lmkd` only activates when the in-kernel LMK driver is absent (`=n`). With `=y`, `lmkd` falls back to writing legacy `minfree` thresholds instead of running Android Go's userspace kill logic. |
| `CONFIG_MEMCG` / `CONFIG_MEMCG_SWAP` | **Not enabled** | **Not enabled** | **High.** Required (`=y`) for Android 9+ userspace `lmkd` `vmpressure` monitoring (`memory.pressure_level`). |
| `CONFIG_PSI` (Pressure Stall Info) | **Absent** | **Absent** | **High for Android 10 Go.** Per [AOSP `lmkd` docs](https://source.android.com/docs/core/perf/lmkd) and [`system/core` commit `77122e5780`](https://android.googlesource.com/platform/system/core/+/77122e57807f20b39aa9b0d8e82d31c79d35a2da%5E!/), PSI was upstreamed/backported to **4.9 and 4.14** kernels — **not 4.4**. On Linux 4.4, Android 10's `lmkd` falls back to `vmpressure` (requiring `CONFIG_MEMCG=y` + `CONFIG_MEMCG_SWAP=y` + `CONFIG_ANDROID_LOW_MEMORY_KILLER=n`). |
| `CONFIG_ZRAM` / `CONFIG_ZSMALLOC` | `ZRAM=y`, `ZSMALLOC=y` | `ZRAM=y` (LZ4 commit `8651014378`) | Supported; however, `sdm660-common` `lineage-17.1` `init.qcom.rc` did not show an explicit `swapon_all`/zram setup in the lines grepped — zram activation needs verification in the chosen tree's `fstab`/init scripts. |
| `CONFIG_F2FS_FS` / `CONFIG_F2FS_FS_ENCRYPTION` | **Not set** in defconfig | **`=y`** | Note: F2FS + FBE was later **dropped** on `twolip` `lineage-17.1` (Section 5/8). |
| `CONFIG_EXT4_FS_ENCRYPTION` / `CONFIG_PFK` / `CONFIG_DM_CRYPT` | `=y` | `=y` | Supports ext4 FDE and ICE/PFK inline crypto. |
| `CONFIG_DM_VERITY` / `CONFIG_DM_VERITY_FEC` | `=y` | `=y` | Present in kernel config. |
| `CONFIG_FPC_FINGERPRINT` / `CONFIG_GOODIX_FINGERPRINT` | `CONFIG_FINGERPRINT_FPC1020=y` (Goodix not matched in defconfig!) | **Both `=y`** | **[Verified fact]** LineageOS 17.1 enables both FPC and Goodix in `tulip_defconfig`. Confirm Goodix driver path if building from `tulip-p-oss`. |
| `CONFIG_QCA_CLD_WLAN` / `CONFIG_ICNSS` | `CONFIG_ICNSS=y` (`QCA_CLD_WLAN` not set — likely built as module or external) | `CONFIG_QCA_CLD_WLAN=y`, `CONFIG_ICNSS=y` | Inline Wi-Fi driver in LineageOS 17.1 and MoKee (`df619ed490`). |
| `CONFIG_BTFM_SLIM_WCN3990` | (not matched) | **`=y`** | Confirms WCN3990 BT/FM transport. |
| `CONFIG_SND_SOC_TAS2557` (+ `REGMAP`, `CODEC`, `MISC`) | `=y` | `=y` | TI TAS2557 smart speaker amplifier. |
| `CONFIG_TOUCHSCREEN_NVT_A` / `CONFIG_TOUCHSCREEN_FOCAL_FT8719` | `=y` | `=y` | Matches both Novatek NT36672A and FocalTech FT8719 touch controllers. |
| `CONFIG_SDCARD_FS` / `CONFIG_SDFAT_FS` | `SDCARD_FS=y` | `SDCARD_FS=y`, `SDFAT_FS=y` | Needed for microSD handling on Pie/Q. |
| `CONFIG_SECURITY_SELINUX` | `=y` | `=y` | SELinux compiled in; enforcing vs permissive depends on cmdline and sepolicy. |

### 3.3 Kernel Boot Parameters & Offsets

**[Verified fact]** Notice an important discrepancy between Pie trees and LineageOS 17.1:

| Parameter | `sdm660-common` `lineage-16.0` / PE `pie` / MoKee `mkp` / TWRP `android-9.0` | `sdm660-common` `lineage-17.1` |
|---|---|---|
| `BOARD_KERNEL_BASE` | `0x00000000` | `0x00000000` |
| `BOARD_KERNEL_PAGESIZE` | `4096` | `4096` |
| `BOARD_KERNEL_TAGS_OFFSET` | `0x00000100` | **`0x01E00000`** |
| `BOARD_RAMDISK_OFFSET` | `0x01000000` | **`0x02000000`** |
| `BOARD_KERNEL_IMAGE_NAME` | `Image.gz-dtb` | `Image.gz-dtb` |
| `firmware_class.path` in cmdline | `/vendor/firmware_mnt/image` | Removed in commit `e82027a001` (handled via userspace/symlink). |
| `androidboot.selinux=permissive` | Absent in `sdm660-common`/`MoKee`; **present** in PE `pie` & TWRP `android-9.0` | Absent |
| Compiler | `sdm660-common 16.0`: GCC (`TARGET_USE_SDCLANG := true`); PE/MoKee: Clang `9.0.5` | Clang (`TARGET_KERNEL_CLANG_COMPILE := true`) |

**[Reasonable assumption]** Do not mix a boot image header/offsets from one tree with a kernel/ramdisk expecting another without testing via `fastboot boot` first.

*Note on newer kernels:* Community Android 15–17 `bouquet` trees reportedly use a ported Linux `4.19` kernel with retrofit dynamic partitions (`Vektor010/bouquet-dynamic-partitions-fix`), which is outside the Android 9/10 scope of this phase and unverified for API 28/29.

---

## 4. Vendor Image and Firmware Requirements

### 4.1 Official Xiaomi MIUI Firmware History

**[Verified fact]** Xiaomi launched `tulip` on Android 8.1 (MIUI 9/10), upgraded it to **Android 9.0 (Pie)** across MIUI 10 → 11 → 12, and **ended all updates on Android 9.0**:

| Firmware milestone | Android | Release / Security Patch | Significance |
|---|---|---|---|
| `V10.2.2.0.OEKMIXM` (Global) / `V10.2.1.0.OEKRUXM` (Russia) | 8.1.0 | Early 2019 (SPL `2019-01-01`) | Legacy Oreo firmware; incompatible with Pie TWRP decryption/touch and Pie custom ROMs. |
| `V10.3.2.0.PEKMIXM` | 9.0 | ~May 2019 | Baseline fingerprint/TrustZone (`TZ.BF.4.0.7-00101`) required by PE `pie` (`board-info.txt`) and LineageOS `twolip` (`lineage_twolip.mk`). |
| `V10.3.6.0.PEKMIXM` | 9.0 | Aug 2019 | Source of pinned `tulip` **camera blobs** even on LineageOS 17.1 (`twolip/proprietary-files.txt`, commit [`3925e1ce4e`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/3925e1ce4e)). |
| `V11.0.1.0`–`V11.0.6.0.PEKMIXM` | 9.0 | Nov 2019 – Sep 2020 | Interim Pie firmware releases (`V11.0.5.0`: SPL `2020-07-05`). |
| **`V12.0.1.0.PEKMIXM`** (Global final) | **9.0** | Recovery `2021-01-06`, Fastboot `2020-12-29` (SPL `2020-11-05`) | **Final official Xiaomi release for `tulip`.** Xiaomi Security Center lists October 2021 as EOL. Recommended firmware baseline cited in XDA LineageOS 17.1 guides (`fw_tulip_miui_HMNote6ProGlobal_V12.0.1.0.PEKMIXM_1920d51d84_9.0.zip`). |

**[Verified fact]** TrustZone assertion in PixelExperience `pie` [`board-info.txt`](https://github.com/PixelExperience-Devices/device_xiaomi_tulip/blob/pie/board-info.txt) and `releasetools.py`:

```text
require version-trustzone=TZ.BF.4.0.7-00101|MIUI V10.3.2.0.PEKMIXM
```

### 4.2 Anti-Rollback (ARB) Index — Conflicting Reports

There is a real conflict across community sources regarding `tulip` ARB enforcement:

- **[Verified fact]** Actual logged output from `tulip` devices running MIUI 10 (`V10.3.3.0`, Android 9.0) and `V12.0.1.0.PEKMIXM` MiFlash logs shows `(bootloader) anti:4` and `set CURRENT_ANTI_VER=4` (see Section 11: Gsmdevelopers `fastboot getvar all`, XDA `4278125`, Mi Community `3705069`). `Vektor010/bouquet-dynamic-partitions-fix` likewise warns that `tulip` carries `anti: 4` and not to downgrade to ARB 3 images.
- **[Verified fact]** Conversely, `xiaomi.eu` staff (`Igor Eisberg`, 2019-05-06) stated they were not aware of destructive ARB brick enforcement on `HMNote6Pro (tulip)` (distinguishing it from `HMNote5Pro/whyred` and `HM6Pro/sakura`).
- **[Unknown]** Whether any pre-Pie `tulip` firmware carried `anti < 4` or whether flashing lower-`anti` firmware actually bricks `tulip`. **Precaution:** On Phase 2 bring-up, inspect `fastboot getvar anti` on the physical unit before any firmware change, and **never** flash a package whose `anti_version.txt` / `CURRENT_ANTI_VER` is lower than the device's reported value.

### 4.3 Proprietary Blob Sources & Vendor Tree Availability

**[Verified fact]** Building `vendor.img` from source-based ROMs requires proprietary vendor blobs that must **not** be committed to this repository:

- **`TheMuppets/proprietary_vendor_xiaomi`** is **unavailable due to DMCA takedown** (HTTP 451, `2019-08-09-SenseTime-5.md`).
- **`TheMuppets/proprietary_vendor_xiaomi_twolip`** only hosts branch `lineage-20` (head [`ff07b5f9b9`](https://github.com/TheMuppets/proprietary_vendor_xiaomi_twolip/commit/ff07b5f9b9), `2023-02-24`); **`TheMuppets/proprietary_vendor_xiaomi_sdm660-common`** only hosts `lineage-20`, `lineage-21`, `lineage-22.2`. Neither hosts `lineage-16.0` or `lineage-17.1`.
- **`darkbeast69/vendor_xiaomi_tulip`** (referenced by PE `pie` `aosp.dependencies`) returns **HTTP 404**.
- Historical community Pie vendor mirrors still online as of 2026-12-16:
  - [`MoKee/android_vendor_xiaomi_tulip`](https://github.com/MoKee/android_vendor_xiaomi_tulip/tree/mkp) (`mkp`, head `eefda6c719`, `2019-05-19`, blobs from `V10.3.2.0.PEKMIXM`).
  - [`Advertpavan/vendor_xiaomi_tulip`](https://github.com/Advertpavan/vendor_xiaomi_tulip/tree/pie) (`pie`, head `0fefa98973`, `2019-08-28`, blobs from `V10.3.6`).
  - [`AndroidBlobs/vendor_xiaomi_tulip`](https://github.com/AndroidBlobs/vendor_xiaomi_tulip) (branches for `9.6.27`, `V10.3.5.0.PEKMIXM`, `V10.3.6.0.PEKMIXM`, head `ee95ac365d`).
- **Cross-device blob kanging:**
  - `sdm660-common` `lineage-16.0` pulls common blobs from `jasmine` (Xiaomi Mi A2), `wayne` (Mi 6X), `enchilada` (OnePlus 6), and `LA.UM.7.2.r1-06900-sdm660.0`.
  - PE `pie` `proprietary-files.txt` pulls blobs from `platina` (Mi 8 Lite), `enchilada`, `lavender` (Redmi Note 7), and `Nokia 7 Plus` (`Onyx_00WW`).
  - `sdm660-common` `lineage-17.1` pulls almost all common Android 10 blobs from **`jasmine` `V11.0.17.0.QDIMIXM`** (plus `mlipay` from `wayne V11.0.3.0.PDCCNXM` and `soter` from `jason V12.0.1.0.PCHCNXM`), while `twolip` `lineage-17.1` pins its **camera stack to `tulip V10.3.6.0.PEKMIXM`** and kangs `cnss-daemon` + `libMiWatermark` from `jasmine V11.0.8.0.QDIMIXM`.
- **Canonical reproducible workflow:** Extract blobs locally (outside Git) from verified official Xiaomi packages via `extract-files.sh` (using `tulip` MIUI `V10.3.6.0`–`V12.0.1.0.PEKMIXM` for Android 9, or `tulip` + `jasmine Q` for Android 10). Note that `twolip` `lineage-17.1` `extract-files.sh` runs `patchelf --add-needed libcamera_sdm660_shim.so` on `camera.sdm660.so`.

---

## 5. Boot, Recovery and Partition Layout

### 5.1 Boot & Slot Architecture

**[Verified fact]**
- **Partition scheme:** **A-only (non-A/B)**, **no hardware `super` partition** (no native dynamic partitions in Android 9/10). System-as-root (SAR) layout is used by Pie/Q ROMs on A-only Qualcomm boards (`system_root` mounted at `/`, with `/system/build.prop` inside).
- **Bootloader:** Qualcomm UEFI (`kernel:uefi`), unlocked via Xiaomi Mi Unlock (`fastboot oem device-info`). Bootloader mode: `Volume Down + Power`; Recovery mode: `Volume Up + Power`.
- **Flash/block geometry:** eMMC 5.1 (`mmcblk0`, Drive 0 = `122,142,720 × 512 B` = `62,537,072,640 B` / `58.242 GiB`), logical & erase block size `0x200` (512 B), GPT with 64 entries on Drive 0.

### 5.2 Partition Sizes: Physical Dump vs Device Trees

**[Verified fact]** Comparing a logged `tulip` `fastboot getvar all` output (Gsmdevelopers, 2019) against `BoardConfig*.mk` values exposes critical mismatches in older Pie trees:

| Partition | `fastboot getvar all` (bytes / hex / size) | `LineageOS` `16.0` & `17.1` | `TeamWin` `android-9.0` | `PE pie` / `MoKee mkp` | Notes / discrepancies |
|---|---|---|---|---|---|
| `boot` | `67,108,864` (`0x4000000`, 64 MiB) | `67,108,864` (`0x04000000`) | `67,108,864` | `0x04000000` | Exact match. |
| `recovery` | `67,108,864` (`0x4000000`, 64 MiB) | `67,108,864` (`0x04000000`) | `67,108,864` | `0x04000000` | Exact match. Dedicated recovery partition (A-only). |
| `cache` | `268,435,456` (`0x10000000`, 256 MiB) | `268,435,456` | `268,435,456` | `268,435,456` | Exact match. |
| `system` | `3,221,225,472` (`0xC0000000`, **3.00 GiB**) | `3,221,225,472` | `3,221,225,472` | `3,221,225,472` | Exact match. Comfortable for minimal Android Go + stripped system. |
| `vendor` | `2,147,483,648` (`0x80000000`, **2.00 GiB**) | `2,147,483,648` | `2,147,483,648` | **`838,860,800` (800 MiB!)** | **Defect in PE/MoKee Pie:** 800 MiB is ~1.22 GiB smaller than `tulip`'s real 2 GiB vendor partition (inherited template error). |
| `cust` | `872,415,232` (`0x34000000`, **832.00 MiB**) * | — | Exposed in `twrp.flags` | — | **\*Discrepancy:** Newer 2026 `blockdev --getsize64 /dev/block/mmcblk0p63` reports (`shivrajtode` issue #1, `Vektor010`) cite **`871,366,656` B (`0x33F00000`, 831.00 MiB)** — 1 MiB smaller than `whyred`/getvar! Do **not** assume size without checking the physical unit. Do **not** wipe `cust`. |
| `userdata` | `55,155,064,320` (`0xCD77F7E00`, **51.367 GiB**) | (not overridden) | `55,155,080,704` (+16 KiB) | **`48,318,382,080` (45.00 GiB)** | Exact 16,384 B difference between getvar and TWRP matches `length=-16384` FDE crypto footer reservation. PE/MoKee reserve ~6.37 GiB less. |
| `persist` | (not in `getvar all` snippet) | mounted at `/mnt/vendor/persist` | `ext4`, `backup=1` | `33,554,432` (32 MiB) | Stores factory sensor/fingerprint/Wi-Fi calibrations — **back up before any modification; never wipe**. |
| `rawdump` | `134,217,728` (`0x8000000`, 128 MiB) | — | — | — | Crash dump partition. |
| `switch` | `8,192` (`0x2000`, 8 KiB) | — | — | — | — |

Other critical partitions confirmed in `fstab.qcom` and EDL flash logs: `modem` (`NON-HLOS.bin`, mounted vfat RO at `/vendor/firmware_mnt`), `bluetooth` (vfat RO at `/vendor/bt_firmware`), `dsp` (`dspso.bin`, ext4 RO at `/vendor/dsp`), `misc`, `xbl` / `xblbak`, `modemst1` / `modemst2` / `fsg` (EFS/IMEI — **never wipe**), `mdtp`, `splash`, `frp`.

`BOARD_FLASH_BLOCK_SIZE` varies (`262144` in LineageOS 16.0 and TWRP vs `131072` = `4096 × 64` in LineageOS 17.1 and PE `pie`).

### 5.3 Storage Encryption & Filesystem Changes (`ext4` vs `F2FS`, `FDE` vs `FBE`)

**[Verified fact]**
- **Android 9 (`sdm660-common` `lineage-16.0` `fstab.qcom`):** `ext4` with **FDE** (`encryptable=footer`).
- **Android 10 (`twolip` `lineage-17.1` `fstab.qcom`):** Switched to **FBE with ICE** (`fileencryption=ice`) in commit [`0596b58279`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/0596b58279) (`2020-03-17`), requiring a full `/data` format from FDE/decrypted setups. Then commit [`a3bd1bdd89`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/a3bd1bdd89) (`2020-05-21`) **dropped F2FS on `/data`** because FBE was broken with F2FS.
- **Note for recovery compatibility:** `TeamWin/android_device_xiaomi_tulip` (`android-9.0`) `recovery.fstab` lists `flags=encryptable=footer;length=-16384;fileencryption=ice` and sets `TW_INCLUDE_CRYPTO := true`, `TW_INCLUDE_CRYPTO_FBE := true`, `TW_INCLUDE_FBE := true`.

### 5.4 Recovery Availability & Pie Breakage

**[Verified fact]**
- [`TeamWin/android_device_xiaomi_tulip`](https://github.com/TeamWin/android_device_xiaomi_tulip/tree/android-9.0) (`android-9.0`, head [`efb1336a72`](https://github.com/TeamWin/android_device_xiaomi_tulip/commit/efb1336a72), `2020-04-24`) is the official TWRP Pie tree (note `androidboot.selinux=permissive`, `TW_Y_OFFSET := 88`, `TW_H_OFFSET := -88` notch offset, and anti-rollback bypass hack `PLATFORM_SECURITY_PATCH := 2099-12-31` / `PLATFORM_VERSION := 16.1.0`). It uses a **prebuilt kernel** (`prebuilt/Image.gz-dtb`).
- **Critical Oreo → Pie TWRP break:** Upgrading `tulip` firmware from Oreo 8.1 to Pie 9.0 broke touch screen and encryption decryption on older TWRP `3.2.3.x` builds (documented in XDA `3891308` page 6 and TeamWin issues `#1` and `#2`). Pie decryption blobs and a Pie kernel (TWRP `3.3.x`+) were required.
- Newer community recovery forks exist (`PitchBlackRecoveryProject/android_device_xiaomi_tulip-pbrp`, `XelXen/ofrp-device_xiaomi_tulip`), plus LineageOS Recovery (supported on `17.1`/`18.1`).

---

## 6. Treble and VNDK Compatibility

### 6.1 Shipping API Level & VINTF Matrix

**[Verified fact]**
- `tulip` shipped with **Android 8.1 Oreo (API 27)** (`product_launched_with_o_mr1.mk`), with Project Treble support (A-only, ARM64).
- `LineageOS/android_device_xiaomi_sdm660-common` (`lineage-16.0`) and `PixelExperience` (`pie`) `manifest.xml` declare **`target-level="2"`** (Oreo 8.1 FCM level), while carrying upgraded HALs such as `audio@4.0`, `audio.effect@4.0`, `soundtrigger@2.1`, `camera.provider@2.4` (`legacy/0`), `drm@1.1`, `health@2.0`, `power@1.1`, `radio@1.2`, `configstore@1.1`, `keymaster@3.0`, `graphics.mapper@2.0` (passthrough 32+64), `graphics.composer@2.1`, `gnss@1.0`, `vendor.goodix.hardware.fingerprint@1.0`, and `vendor.qti.gnss@2.0`.
- `LineageOS/android_device_xiaomi_sdm660-common` (`lineage-17.1`) and `twolip` (`lineage-17.1`, commit [`482d79f590`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/482d79f590)) raise **`target-level="3"`** (Android 9 / API 28 FCM level) and upgrade HALs to `audio@5.0`, `power@1.2`, `radio@1.4`, `graphics.mapper@2.1`, `bluetooth.audio@2.0`, keeping `camera.provider@2.4` and `keymaster@3.0`.
- Notice that `sdm660-common` `lineage-16.0` `compatibility_matrix.xml` does **not** pin a `<vendor-ndk>` tag (meaning per [AOSP VINTF match rules](https://source.android.com/docs/core/architecture/vintf/match-rules), no strict VNDK snapshot version check is enforced by that XML).

### 6.2 VNDK Enforcement Gap (`lineage-16.0` vs `lineage-17.1`)

**[Verified fact]**
- **`lineage-16.0` (`sdm660-common`):** `BOARD_VNDK_VERSION` is **unset**. Its `vndk/Android.mk` emits `BOARD VNDK is not enabled - compiling vndk-sp` and manually packages `vndk-sp` libraries. This means **full Treble VNDK isolation is NOT enforced** in the LineageOS 16.0 tree.
- **`lineage-17.1` (`sdm660-common`):** Sets **`BOARD_VNDK_VERSION := current`** (enabling strict VNDK separation), **yet** `twolip` still required two compatibility hacks for its 32-bit Pie camera HAL (`camera.sdm660.so`):
  1. `libcamera_sdm660_shim.so` injected via `patchelf` (`extract-files.sh`, commit [`1822d625e9`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/1822d625e9)) providing the legacy `android::GraphicBuffer::lock(unsigned int, void**)` symbol overload.
  2. A prebuilt **`vendor/lib/vndk/libbinder.so`** copy listed in `twolip/proprietary-files.txt` (later removed in `lineage-18.1` commit [`bc8f421edf`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/bc8f421edf), `2021-03-13`, noting it caused issues under certain circumstances).

### 6.3 Why Generic Treble / GSI Support Does NOT Guarantee a Clean Boot

**[Verified fact]** Although `tulip` is listed in the archived [`phhusson/treble_experimentations` Wiki](https://github.com/phhusson/treble_experimentations/wiki/Xiaomi-Redmi-Note-6-Pro) as Project Treble `A-only / arm64`, real-world GSI reports document significant defects even when booting on LineageOS vendor:
- Display cutout (notch) unrecognized without overlays/fixes.
- Backlight flicker when changing brightness.
- Bluetooth A2DP broken in documented test.
- VoLTE and ViLTE non-functional (vendor-side).
- Goodix fingerprint reported non-working by some users (while FPC works); tapping FP sensor triggers stray "click" actions without fixes.
- Notification LED stuck on / failing to blink while charging.
- Power/battery stats profiles broken; AOSP Camera / Camera2 untested or broken in early Pie GSIs (XDA `3864694`).

**[Reasonable assumption]** For a dedicated AI appliance, **do not rely on a generic Treble GSI** as the production OS. Build a device-specific system + vendor + kernel image set (and verify every required peripheral on hardware).

---

## 7. Subsystem Support Matrix (Android 9 & Android 10)

Evidence below comes from verified device trees, kernel defconfigs/DTS, proprietary blob lists, and community reports — **none have yet been tested on the project's physical unit**.

| Subsystem | Hardware / Driver (Verified) | Android 9 (Pie) Status | Android 10 (Q) Status | Confidence / Unknowns |
|---|---|---|---|---|
| **Display** | 1080×2280 IPS LCD (`bl_ctrl_wled`, max brightness 4095). **3 panel variants** in `MiCode` DTS & `twolip` QDCM XMLs: `boe_ft8719`, `shenchao_nt36672a`, `tianma_nt36672a`. | Works in source-built Pie ROMs with `NoCutoutOverlay` + panel QDCM XMLs. Night Light / LiveDisplay color calibration reported broken in early LOS 16.0 (`3892841`). | Works in official LOS 17.1; brightness/corner-radius overlays tuned through Apr 2020 (`fc3d9d8c43`, `e4cc38671a`). | **[Unknown]** Which of the 3 panels is on the Novamp unit. GSI brightness flicker reported. |
| **Touch** | Novatek NT36672A (`CONFIG_TOUCHSCREEN_NVT_A=y`) or FocalTech FT8719 (`CONFIG_TOUCHSCREEN_FOCAL_FT8719=y`). | Works with matching Pie kernel/firmware. **Breaks in pre-Pie TWRP 3.2.3.x** after Pie firmware update. DT2W node differs: `/proc/nvt_wake_gesture` (LOS, Novatek-specific) vs `/dev/input/event2` (PE/MoKee). | Works in LOS 17.1; `fp/tp sysfs permissions` commonized (`cda6bb7dd8`). | **[Unknown]** Whether DT2W works on FocalTech FT8719 panels without adjustments. |
| **Wi-Fi** | Qualcomm WCN3990 (`cherokee`, `CONFIG_ICNSS=y`, `CONFIG_QCA_CLD_WLAN=y`, `cnss-daemon`). 802.11 a/b/g/n/ac (2.4 & 5 GHz). | 2.4/5 GHz STA works; WPS unavailable in LOS 16.0. Inline Wi-Fi added in MoKee kernel `df619ed490`. | Works in LOS 17.1 (5 GHz hotspot fixed in `17.0-20191126`). **Important:** `twolip` kanged `cnss-daemon` from `jasmine Q V11.0.8.0` ([`ebbfc241b5`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/ebbfc241b5)) so hardware MAC address resolves without writing into `/persist`. | **[Unknown]** Long-duration local-network server stability, Wi-Fi AP/power-save behavior, and `usbcore.autosuspend` / thermal throttling during continuous inference + HTTP serving. |
| **Storage** | 64 GB advertised eMMC 5.1 (`sdhci@c0c4000`, `/dev/block/mmcblk0`) + microSDXC (`sdhci@c084000`). | `ext4` + FDE works reliably. `F2FS` reported working in unofficial LOS 16.0 FAQ, though `MiCode tulip-perf_defconfig` lacks `CONFIG_F2FS_FS=y`. `SDCARD_FS=y`. | `ext4` + FBE (`fileencryption=ice`) works in LOS 17.1. **F2FS on `/data` broken with FBE and dropped** ([`a3bd1bdd89`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/a3bd1bdd89)). SD card fixed in early 17.0. `CONFIG_SDFAT_FS=y`. | **[Unknown]** Sustained eMMC wear/throughput for model loading & RAG PDF index; whether exFAT-formatted microSD mounts cleanly out of box. *(Also note: later community reports noted `init.qcom.power.rc` on some `sdm660` trees tuned nonexistent `/sys/block/sda/` instead of `/sys/block/mmcblk0/` — check in chosen tree!)* |
| **Audio** | Qualcomm internal codec (`audio_platform_info_intcodec.xml` / `wcd9335`/`wcd934x` drivers enabled) + **TI TAS2557** smart amp (`CONFIG_SND_SOC_TAS2557=y`, `tas2557_uCDSP.bin`), 3.5 mm jack, Fluence DSP. | Works in Pie ROMs (`audio@4.0`); note `twolip` `16.0` decommonized ACDB profiles (`ba7d9a5892`). | Works in LOS 17.1 (`audio@5.0`) after fixes for voice-headset (`44fa0c77cc`), headphones w/o jack & during call, Hi-Fi filter (`54accff253`), unprocessed stereo mic (`84f383eecd`), and BT/aptX. | **[Reasonable assumption]** Appliance audio (if used for TTS/mic input) is lower risk than camera, but mic gain/unprocessed-stereo-mic path should be verified on hardware. |
| **Camera** | **32-bit only HAL** (`BOARD_QTI_CAMERA_32BIT_ONLY := true`, `camera.sdm660.so`). DTS & blobs list **multi-vendor sensors**: rear 12 MP `s5k2l7` (`ofilm`/`qtech`, `ak7374` actuator), rear 5 MP `s5k5e8`, front 20 MP `s5k3T1` (plus `libSonyIMX376*` & `imx376` props), front 2 MP `ov02a10`. | Works with MIUI Pie camera blobs (`V10.3.2.0`–`V10.3.6.0.PEKMIXM`), Camera2/HAL3 enabled in LOS 16.0 (`persist.vendor.camera.HAL3.enabled=1`). MIUI Camera often substituted for Snap on Pie ROMs. | Works in LOS 17.1 **only by pinning `tulip V10.3.6.0.PEKMIXM` camera stack** ([`3925e1ce4e`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/3925e1ce4e)) + `libcamera_sdm660_shim.so` (`patchelf`) + `libMiWatermark` from `jasmine`. | **[High risk / Unknown]** Camera is the most fragile blob-pinned subsystem. If Novamp uses OCR/vision input, verify Camera2 API stability, auxiliary sensor exposure (`expose.aux=1`), and exact sensor module SKU (`ofilm`/`qtech`/`sunny`) on the physical device. Also note proprietary `libSNPE.so` and `libcdsprpc.so` exist in `vendor/lib` (32-bit) — whether usable by Novamp belongs to model-stack evaluation, not this report. |
| **Bluetooth** | WCN3990 (`cherokee`), BT 5.0. | Works in source Pie ROMs; A2DP broken in documented GSI test. | BT audio & aptX fixed in LOS 17.1; switched to QTI BT stack + A2DP offload (`901c449c16`). | Low priority unless BLE/audio peripherals are planned. |
| **Fingerprint** | Rear sensor: **FPC1020** or **Goodix** (hardware lottery). | Both HALs listed in `twolip` `16.0`; **`MiCode` defconfig shows `FPC1020=y` without Goodix matched.** Goodix unreliable in GSIs. | Both `CONFIG_FPC_FINGERPRINT=y` and `CONFIG_GOODIX_FINGERPRINT=y` in LOS 17.1 kernel; Goodix fixed in `17.0-20190923`. | Optional for headless/local appliance, **[Unknown]** which sensor is installed. |
| **USB / OTG** | `a800000.dwc3` (micro-USB). | Mixed reports on early LOS 16.0 (`3892841`: one report broken, one working). | Basic USB HAL 1.0 added (`f85f00e9ab`). | **[Unknown]** Verify ADB stability, charging-while-running (thermal/battery bypass), and USB OTG if external storage is ever attached. |
| **IR Blaster / Sensors / Thermal** | SPI IR (`/dev/spidev7.1`), SSC sensors (`sensors.qti`), `thermal-engine`. | Works in Pie ROMs; note IR may be left disabled if wrong feature XML copied (known pitfall in later unified trees). | Thermal crash fixed in `17.0-20190923`; `init.device.rc` sets permissions on `thermalcall`, `charging_enabled`, `input_suspend`, `spidev7.1`. | Verify `input_suspend`/`charging_enabled` for 24/7 plugged-in appliance battery safety! |

---

## 8. Known Android 9 Compatibility Problems (and Android 10 Caveats)

### Android 9 (Pie) Specific Risks

1. **SELinux left permissive in community Pie trees:** PixelExperience `pie` and `pie-caf` explicitly reverted enforcing mode ([`ad5f91c20c`](https://github.com/PixelExperience-Devices/device_xiaomi_tulip/commit/ad5f91c20c), [`377a623ca6`](https://github.com/PixelExperience-Devices/device_xiaomi_tulip/commit/377a623ca6)) and ship `androidboot.selinux=permissive`. Unofficial LineageOS 16.0 (`3892841`) also listed `SELinux status: Permissive`. For a networked appliance storing local documents, running permissive weakens mandatory access control.
2. **Broken/incomplete Pie build graph:** `LineageOS/android_device_xiaomi_twolip` `lineage-16.0` lacks a matching `lineage-16.0` branch in `LineageOS/android_kernel_xiaomi_sdm660` and has no `TheMuppets` branch; `PixelExperience` `pie`'s `aosp.dependencies` points to a 404 vendor repo (`darkbeast69/vendor_xiaomi_tulip`).
3. **Device-tree partition-size defects:** MoKee `mkp` and PE `pie` hardcode `BOARD_VENDORIMAGE_PARTITION_SIZE := 838860800` (800 MiB) instead of `tulip`'s real 2 GiB (`2,147,483,648` B), and `userdata` at 45 GiB instead of ~51.37 GiB.
4. **No strict VNDK enforcement in LineageOS 16.0:** `BOARD_VNDK_VERSION` is unset, relying on legacy `vndk-sp` compilation.
5. **Android Go memory-management mismatch on stock 4.4 kernels:** Both `MiCode tulip-p-oss` and `LineageOS 17.1` leave `CONFIG_ANDROID_LOW_MEMORY_KILLER=y` and omit `CONFIG_MEMCG`/`CONFIG_MEMCG_SWAP`, disabling Android 9+ userspace `lmkd` `vmpressure` logic.
6. **TWRP Oreo → Pie breakage:** Older TWRP `3.2.3.x` builds lose working touch and encryption after updating `tulip` firmware to Pie; Pie-updated recovery (`3.3.x`+) is required.
7. **32-bit camera HAL & vendor-blob pinning:** `camera.sdm660.so` is 32-bit only, and Xiaomi never released updated kernel sources matching later vendor camera blobs (`3925e1ce4e`).
8. **Hardware fragmentation:** 3 display panels (`boe_ft8719`, `shenchao_nt36672a`, `tianma_nt36672a`), 2 touch controllers, 2 fingerprint vendors (`fpc1020`, `goodix`), and dual-source camera modules (`ofilm`/`qtech`/`sunny`). Pie DT2W nodes and `MiCode` fingerprint defconfig differ across variants.
9. **Android 9 Go (`go_defaults.mk`) mismatches a 4 GB RAM appliance:** Verified in `aosp-mirror/platform_build` (`android-9.0.0_r46`), `go_defaults_common.mk` sets:
   - `ro.config.low_ram=true` (disables PiP, split-screen, `SYSTEM_ALERT_WINDOW`, multi-user, live wallpapers, limits caches/remote views — per [Android Developers Go docs](https://developer.android.com/guide/topics/androidgo))
   - `dalvik.vm.heapgrowthlimit=128m`, **`dalvik.vm.heapsize=256m`** (could choke JVM-heavy RAG/indexing apps if not overridden!)
   - `pm.dexopt.shared=quicken` (trades clean shared pages for dirty per-process JIT pages & CPU)
   - `ro.lmk.critical_upgrade=true`, `ro.lmk.upgrade_pressure=40`, `ro.lmk.downgrade_pressure=60`, `ro.lmk.kill_heaviest_task=false`, `ro.statsd.enable=false`
   - Minimum target RAM for Android 9 Go is **512 MB** (1–2 GB typical). On **4 GB RAM**, aggressive low-RAM trimming can *hurt* caching and background service reliability rather than help (unless tuned selectively to preserve RAM strictly for native LLM processes).
10. **Other documented Pie bugs:** Night light / color calibration broken and WPS absent in early LOS 16.0; `SetupWizard` / Play Store crashes when flashing mismatched GApps (irrelevant if Novamp ships without GApps); generic GSI defects (notch, flicker, A2DP, VoLTE, LED, FP).
11. **End-of-life security posture:** Android 9 Go EOL was **March 2022**; Xiaomi MIUI 12 `V12.0.1.0.PEKMIXM` SPL is **`2020-11-05`** (EOL Oct 2021); LineageOS 16.0 builds ended **Feb 15, 2021**.

### Android 10 (Q) Trade-off Caveats

1. **Cross-device blobs mandatory:** No official Xiaomi Android 10 release exists for `tulip`, forcing reliance on `jasmine` (Mi A2) `V11.0.17.0.QDIMIXM` + `wayne` + `jason` blobs alongside `tulip V10.3.6.0.PEKMIXM` camera blobs.
2. **Camera shim & prebuilt `libbinder.so`:** Required `libcamera_sdm660_shim.so` via `patchelf` and temporarily `vendor/lib/vndk/libbinder.so` (later removed in 18.1 due to issues).
3. **F2FS broken with FBE:** `twolip` `lineage-17.1` dropped F2FS on `/data` (`a3bd1bdd89`); migrating from FDE/decrypted Pie to FBE requires formatting `/data`.
4. **PSI unavailable on stock Linux 4.4:** Android 10's flagship `lmkd` PSI mode cannot run on `4.4.247` without backporting PSI from 4.9/4.14.
5. **EOL security posture:** Android 10 Go EOL was **March 2023**; LineageOS 17.1 security support ended **April 2022** (with `twolip` having moved to 18.1 in April 2021).

---

## 9. Android 9 Go vs Android 10 Go Comparison

| Dimension | Android 9 Go (API 28) | Android 10 Go (API 29) |
|---|---|---|
| **Official Xiaomi firmware / kernel match** | **Best match** (`V10.3.2.0`–`V12.0.1.0.PEKMIXM`, `tulip-p-oss`) | Mismatch (no official Android 10; requires `jasmine` Q common blobs + pinned `tulip` Pie camera) |
| **LineageOS official status & tree maturity** | Unofficial only (`lineage-16.0`, stopped `2019-09-19`, **no matching kernel branch**) | **Official** (`lineage-17.1`, launched `2020-01-04`, matching `sdm660-common` + `4.4.247` kernel) |
| **Other trees** | MoKee `mkp`, PE `pie` (stale 2019, 800 MiB vendor bug, PE vendor 404) | Fewer standalone Pie-style forks; ecosystem converged on LineageOS 17.1 → 18.1 |
| **SELinux posture** | Permissive in PE `pie` and unofficial LOS 16.0 (`3892841`) | **Enforcing** reported on official LOS 17.1 (`c61ad40914`, no permissive cmdline) |
| **Treble / VNDK** | `target-level="2"`, `BOARD_VNDK_VERSION` unset (`vndk-sp` only) | `target-level="3"`, `BOARD_VNDK_VERSION := current` (with camera shim / temporary `libbinder.so`) |
| **Encryption / `/data` FS** | FDE (`encryptable=footer`), `ext4` (F2FS unverified in `MiCode` defconfig) | FBE (`fileencryption=ice`), `ext4` only (F2FS dropped in `a3bd1bdd89`) |
| **Go defaults (`aosp-mirror/platform_build`)** | `ro.config.low_ram=true`, `ro.statsd.enable=false`, `heapsize=256m`, `quicken` shared APKs | Adds `InProcessNetworkStack`, `PRODUCT_ART_TARGET_INCLUDE_DEBUG_BUILD := false`, `PRODUCT_MINIMIZE_JAVA_DEBUG_INFO := true`, `go_handheld_core_hardware.xml`, `persist.traced.enable=1`, `PRODUCT_DISABLE_SCUDO` (note: makefile checks `filter eng` — verify intent before enabling), separate `go_defaults.prop` |
| **Kernel `lmkd` / memory pressure** | Needs `CONFIG_ANDROID_LOW_MEMORY_KILLER=n` + `MEMCG=y` + `MEMCG_SWAP=y` (`vmpressure`). Missing in stock defconfig. | Headline `PSI` mode (`CONFIG_PSI=y`) **not in Linux 4.4**; falls back to `vmpressure` (same kernel config gap). |
| **Wi-Fi / MAC / BT / Audio fixes** | Older Pie blobs; `cnss-daemon` from `jasmine` | Includes later `jasmine Q` `cnss-daemon` MAC fix (`ebbfc241b5`), QTI BT stack + aptX offload, extra audio routing fixes |
| **Security EOL** | MIUI `2020-11-05` / LOS 16.0 `2021-02` / Android 9 Go `2022-03` | LOS 17.1 `2022-04` / Android 10 Go `2023-03` |
| **Novamp runtime API alignment** | Matches stated **API 28** build path in `README.md` | **[Unknown]** Needs confirmation whether runtime builds/runs cleanly on API 29 |
| **Build effort estimate (relative)** | **Higher** (must assemble compatible kernel branch, fix vendor size/blob sources, bring up enforcing SELinux) | **Lower** for OS bring-up (coherent official `17.1` triad), but requires extracting from **two** Xiaomi ROMs (`tulip` + `jasmine`) and validating API 29 runtime |

### Is Android 10 Go a more practical fallback?

- **For OS bring-up, SELinux, VNDK, and hardware bugfixes:** **Yes** — `LineageOS/android_device_xiaomi_twolip` (`lineage-17.1`) is clearly a more cohesive, better-debugged baseline than any Android 9 tree for `tulip`.
- **For pure vendor/kernel fidelity and API 28 lock-in:** **No** — Android 9 matches `tulip`'s only official Xiaomi firmware/kernel line and avoids cross-device `jasmine` Q blobs, FBE migration, and the camera shim.
- **For the "Go" edition specifically (on either 9 or 10):** **[Reasonable assumption]** Questionable benefit on 4 GB RAM without measurement. Both Android 9 Go and Android 10 Go were engineered for 512 MB–1 GB devices; stripping unnecessary apps/services (no GApps, minimal launcher/UI) on a **non-Go** build plus explicit native-memory/cgroup tuning (`CONFIG_MEMCG=y`, `CONFIG_ANDROID_LOW_MEMORY_KILLER=n`, zram sizing) is likely cleaner and avoids surprising `ro.config.low_ram=true` / `heapsize=256m` limits.

*(Note: Android 11 / LineageOS 18.1 also existed officially for `twolip` and the repo `README.md` notes a separate prior Android 13 `novamp-os` project; those versions are outside Phase 1's 9 Go vs 10 Go scope.)*

---

## 10. Unresolved Questions & Phase 2 Verification Checklist

Before committing to Android 9 Go, Android 10 Go, or a stripped non-Go variant, Phase 2 should resolve these unknowns **read-only first** (do not flash until backups and checks are complete):

| # | Question | How to verify (read-only / build-host) | Priority |
|---|---|---|---|
| 1 | Is **API 28** a hard maximum or minimum for Novamp's planned inference runtime, and does API 29 work equally well (or better)? | Confirm with the model-stack contributor / test build flags (no phone flash required). | **Blocker** |
| 2 | Does `ro.config.low_ram=true` / `dalvik.vm.heapsize=256m` break or throttle the orchestrator, PDF/RAG indexer, or local HTTP service? | Check app/runtime requirements & benchmark on existing Android OS or emulator before baking `go_defaults.mk`. | **Blocker** |
| 3 | What are the **physical unit's** bootloader lock state, `product`, `anti` index, and exact partition byte sizes (`system`, `vendor`, `cust`, `userdata`)? | Boot to fastboot and run `fastboot getvar product`, `fastboot oem device-info`, `fastboot getvar anti`, `fastboot getvar all`. | **Blocker** |
| 4 | What **current MIUI version, TrustZone version, and Android security patch** are installed on the physical unit? | Read *Settings → About phone* (or `adb shell getprop` if enabled) — verify whether unit is still on Oreo 8.1 or already on Pie (`V10.3.2.0`–`V12.0.1.0.PEKMIXM`). | **Blocker** |
| 5 | Which **panel, touch IC, fingerprint IC, and camera sensor SKUs** are installed on the physical unit? | Read `/proc/cmdline`, `/sys`, `dmesg` / `getprop` on stock OS (read-only). | High |
| 6 | Can `LineageOS/android_device_xiaomi_twolip` (`lineage-16.0`) compile cleanly with `MoKee/android_kernel_xiaomi_tulip` (`mkp`) and extracted `V10.3.6.0`/`V12.0.1.0.PEKMIXM` blobs — and can it enforce SELinux? | Dry-run manifest sync + build on a build server (outside this repo). | High |
| 7 | Does enabling `CONFIG_MEMCG=y`, `CONFIG_MEMCG_SWAP=y`, and `CONFIG_ANDROID_LOW_MEMORY_KILLER=n` on `tulip` Linux 4.4 boot cleanly and let userspace `lmkd` manage RAM reliably under model-load spikes? | Build & test kernel config change during Phase 2 validation (`fastboot boot` first when flashing is approved). | High |
| 8 | Are `input_suspend` / `charging_enabled` sysfs nodes reliable for battery-safe 24/7 plugged-in appliance operation, and how does Wi-Fi/thermal behave under sustained load? | Measure on hardware during Phase 2 validation. | Medium |
| 9 | Are official `tulip` `V10.3.6.0`/`V12.0.1.0.PEKMIXM` (and, if testing 10, `jasmine` `V11.0.17.0.QDIMIXM`) ROM archives obtainable with verified hashes from official Xiaomi CDN mirrors for local blob extraction? | Verify availability and MD5/SHA-256 locally without committing binaries to Git. | Medium |

---

## 11. Primary Sources, Repositories & Key Commits

### Device Trees & Wiki Metadata
- `LineageOS/android_device_xiaomi_twolip` (`lineage-16.0`): https://github.com/LineageOS/android_device_xiaomi_twolip/tree/lineage-16.0
  - Head [`83bc21f9af`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/83bc21f9af) (`2019-09-19`): `twolip: Update fingerprint libs list`
  - Rename [`b10daf35c505b37abb29c17bf2a8f0a750c10d11`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/b10daf35c505b37abb29c17bf2a8f0a750c10d11) (`2019-09-18`): `Rename tulip to twolip` (collision with `zte_tulip`)
  - ACDB [`ba7d9a5892`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/ba7d9a5892) (`2019-09-19`): `twolip: Decommonize ACDB profiles`
- `LineageOS/android_device_xiaomi_twolip` (`lineage-17.1`): https://github.com/LineageOS/android_device_xiaomi_twolip/tree/lineage-17.1
  - Head [`a3bd1bdd89f66571f6872aac23f726ca86e747f3`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/a3bd1bdd89f66571f6872aac23f726ca86e747f3) (`2020-05-21`): `twolip: Drop f2fs support on /data for now`
  - Camera pin [`3925e1ce4e`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/3925e1ce4e) (`2020-04-23`): `twolip: Pin main camera stacks to V10.3.6.0`
  - Camera shim [`1822d625e9`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/1822d625e9) (`2020-05-02`): `twolip: Update camera.sdm660 lib sha1sum`
  - Wi-Fi MAC [`ebbfc241b5c5ceab42345006a010bb1225844d70`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/ebbfc241b5c5ceab42345006a010bb1225844d70) (`2020-04-27`): `twolip: Kang cnss-daemon from jasmine`
  - FBE [`0596b5827951342fad4d8e68ec01630ef982496b`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/0596b5827951342fad4d8e68ec01630ef982496b) (`2020-03-17`): `twolip: rootdir: fstab: Switch to FBE`
  - FCM level 3 [`482d79f590`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/482d79f590) (`2020-03-14`): `twolip: Set manifest FCM Version to 3`
  - Audio fixes: [`44fa0c77cc`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/44fa0c77cc), [`54accff253`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/54accff253), [`84f383eecd`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/84f383eecd)
  - `lineage-18.1` `libbinder.so` removal [`bc8f421edf`](https://github.com/LineageOS/android_device_xiaomi_twolip/commit/bc8f421edf) (`2021-03-13`)
- `LineageOS/android_device_xiaomi_sdm660-common` (`lineage-16.0` & `lineage-17.1`):
  - https://github.com/LineageOS/android_device_xiaomi_sdm660-common/tree/lineage-16.0 (head [`d292a85ea7`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/commit/d292a85ea7), `tulip` added [`4df3933f69`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/commit/4df3933f69))
  - https://github.com/LineageOS/android_device_xiaomi_sdm660-common/tree/lineage-17.1 (`jasmine` blobs [`7bdc72a713`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/commit/7bdc72a713), SELinux [`c61ad40914`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/commit/c61ad40914), `fp/tp` perms [`cda6bb7dd8`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/commit/cda6bb7dd8), BT offload [`901c449c16`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/commit/901c449c16), `libshims/camera_sdm660_shim.cpp`)
- `LineageOS/lineage_wiki` (`_data/devices/twolip.yml`): https://github.com/LineageOS/lineage_wiki/blob/main/_data/devices/twolip.yml
- LineageOS Changelog 25 (`2021-04-01`, 16.0 EOL + `twolip` 18.1 promotion): https://lineageos.org/Changelog-25/
- LineageOS release lifecycle (`16.0` & `17.1` EOL dates): https://endoflife.date/lineageos
- `MoKee/android_device_xiaomi_tulip` (`mkp`): https://github.com/MoKee/android_device_xiaomi_tulip/tree/mkp ([`2e104d760e`](https://github.com/MoKee/android_device_xiaomi_tulip/commit/2e104d760e))
- `PixelExperience-Devices/device_xiaomi_tulip` (`pie`, `pie-caf`): https://github.com/PixelExperience-Devices/device_xiaomi_tulip/tree/pie
  - Enforcing revert [`ad5f91c20c40d5d0ac33407559cc5243b94a18b6`](https://github.com/PixelExperience-Devices/device_xiaomi_tulip/commit/ad5f91c20c40d5d0ac33407559cc5243b94a18b6) (`pie`), [`377a623ca6`](https://github.com/PixelExperience-Devices/device_xiaomi_tulip/commit/377a623ca6) (`pie-caf`)
  - [`board-info.txt`](https://github.com/PixelExperience-Devices/device_xiaomi_tulip/blob/pie/board-info.txt), [`aosp.dependencies`](https://github.com/PixelExperience-Devices/device_xiaomi_tulip/blob/pie/aosp.dependencies)
- `Advertpavan/device_xiaomi_tulip`: https://github.com/Advertpavan/device_xiaomi_tulip

### Kernel Sources
- `MiCode/Xiaomi_Kernel_OpenSource` (`tulip-p-oss`): https://github.com/MiCode/Xiaomi_Kernel_OpenSource/tree/tulip-p-oss ([`547bbe80b0`](https://github.com/MiCode/Xiaomi_Kernel_OpenSource/commit/547bbe80b0), `LA.UM.7.2.r1-04900-sdm660.0`, Linux `4.4.153`)
- `LineageOS/android_kernel_xiaomi_sdm660` (`lineage-17.1`): https://github.com/LineageOS/android_kernel_xiaomi_sdm660/tree/lineage-17.1 ([`b36049da71`](https://github.com/LineageOS/android_kernel_xiaomi_sdm660/commit/b36049da71), Linux `4.4.247`, `tulip_defconfig`)
- `MoKee/android_kernel_xiaomi_tulip` (`mkp`): https://github.com/MoKee/android_kernel_xiaomi_tulip/tree/mkp (`df619ed490`, `c84df8a140`, Linux `4.4.210`)
- `Genom-Project/android_kernel_xiaomi_tulip` (`sdm-pie`): https://github.com/Genom-Project/android_kernel_xiaomi_tulip/tree/sdm-pie (`2e83ae9ce4`, Linux `4.4.210`)
- `Advertpavan/kernel_xiaomi_tulip` (`pie`): https://github.com/Advertpavan/kernel_xiaomi_tulip/tree/pie (`bb857a45c7`, Linux `4.4.190`)
- `ryan-andri/android_kernel_xiaomi_tulip` (`android-10`): https://github.com/ryan-andri/android_kernel_xiaomi_tulip/tree/android-10 (`e8f078ccc7`, Linux `4.4.234`)

### Vendor Mirrors & Recovery Trees
- `TheMuppets/proprietary_vendor_xiaomi` (DMCA notice, HTTP 451): https://github.com/github/dmca/blob/master/2019/08/2019-08-09-SenseTime-5.md
- `TheMuppets/proprietary_vendor_xiaomi_twolip` (`lineage-20` only): https://github.com/TheMuppets/proprietary_vendor_xiaomi_twolip
- `TheMuppets/proprietary_vendor_xiaomi_sdm660-common` (`lineage-20`+ only): https://github.com/TheMuppets/proprietary_vendor_xiaomi_sdm660-common
- `MoKee/android_vendor_xiaomi_tulip` (`mkp`): https://github.com/MoKee/android_vendor_xiaomi_tulip/tree/mkp
- `Advertpavan/vendor_xiaomi_tulip` (`pie`): https://github.com/Advertpavan/vendor_xiaomi_tulip/tree/pie
- `AndroidBlobs/vendor_xiaomi_tulip`: https://github.com/AndroidBlobs/vendor_xiaomi_tulip (`ee95ac365d` for `V10.3.6.0.PEKMIXM`)
- `TeamWin/android_device_xiaomi_tulip` (`android-9.0`): https://github.com/TeamWin/android_device_xiaomi_tulip/tree/android-9.0 ([`efb1336a72`](https://github.com/TeamWin/android_device_xiaomi_tulip/commit/efb1336a72), [`recovery.fstab`](https://github.com/TeamWin/android_device_xiaomi_tulip/blob/android-9.0/recovery.fstab))
- `PitchBlackRecoveryProject/android_device_xiaomi_tulip-pbrp`: https://github.com/PitchBlackRecoveryProject/android_device_xiaomi_tulip-pbrp

### Official Android / AOSP Docs & Platform Build Sources
- Android (Go edition) developer guide: https://developer.android.com/guide/topics/androidgo
- AOSP `lmkd` (userspace LMK, `CONFIG_MEMCG`, `CONFIG_PSI`): https://source.android.com/docs/core/perf/lmkd
- AOSP `system/core` commit adding PSI monitors to `lmkd`: https://android.googlesource.com/platform/system/core/+/77122e57807f20b39aa9b0d8e82d31c79d35a2da%5E!/
- AOSP VINTF match rules: https://source.android.com/docs/core/architecture/vintf/match-rules
- AOSP `platform_build` `go_defaults.mk` / `go_defaults_common.mk` (`android-9.0.0_r46` & `android-10.0.0_r41`): https://github.com/aosp-mirror/platform_build (and commit [`478bda0122`](https://android.googlesource.com/platform/build/+/478bda01225ffffb83ba988e67120a163797e587%5E2..478bda01225ffffb83ba988e67120a163797e587/))

### Firmware, Partition, ARB & Community Compatibility Reports
- Redmi Note 6 Pro (`tulip`) firmware tracker (`V12.0.1.0.PEKMIXM`, Oct 2021 EOL): https://xiaomifirmware.com/firmware/tulip/
- Mi Community MIUI 12 Global Stable `V12.0.1.0.PEKMIXM` release thread: https://c.mi.com/thread-3558484-1-0.html
- Logged `tulip` `fastboot getvar all` (`anti:4`, exact hex partition sizes): https://forum.gsmdevelopers.com/threads/redmi-note-6-pro-flash-file-need.75963/
- Logged `tulip` `V12.0.1.0.PEKMIXM` MiFlash output (`CURRENT_ANTI_VER=4`, `anti:4`): https://xdaforums.com/t/post-factory-reset-problems.4278125/ and https://c.mi.com/thread-3705069-1-0.html
- Logged `tulip` EDL eMMC Drive 0 geometry (`122,142,720 × 512 B`): https://www.martview-forum.com/threads/xiaomi-redmi-note-6-pro-tulip-successfully-flashed-by-hydra-tool.43278/
- Conflicting ARB discussion (`xiaomi.eu` staff note on `tulip` vs `sakura`/`whyred`): https://xiaomi.eu/community/threads/arb-enable-on-redmi-note-6-pro.49632/
- Physical `cust` `871,366,656` B (`mmcblk0p63`) discrepancy reports (2026 retrofit dynamic-partition context): https://github.com/shivrajtode/android_device_xiaomi_tulip-AERA/issues/1 and https://github.com/Vektor010/bouquet-dynamic-partitions-fix
- Treble/GSI wiki & caveats: https://github.com/phhusson/treble_experimentations/wiki/Xiaomi-Redmi-Note-6-Pro and https://xdaforums.com/t/redmi-note-6-pro-project-treble.3864694/
- XDA LineageOS 16.0 unofficial thread (SELinux permissive, night light, WPS, OTG): https://xdaforums.com/t/rom-tulip-9-0-lineageos-16-0-unofficial-20190129.3892841/
- XDA LineageOS 17.1 official thread (`V12.0.1.0.PEKMIXM` firmware, FBE, SELinux enforcing): https://xdaforums.com/t/official-q-lineageos-17-1.3967810/page-18 and https://xdaforums.com/t/official-q-lineageos-17-1.3967810/page-22
- XDA TWRP Pie touch/decryption breakage: https://xdaforums.com/t/recovery-tulip-twrp-3-3-0-1-by-atg-droid.3891308/page-6
