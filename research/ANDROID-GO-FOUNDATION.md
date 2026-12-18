# Novamp OS — Android Go Foundation Evaluation (`tulip` / `twolip`)

- **Status:** Phase 2 research & planning complete — **no device modified, no ROM built**
- **Date:** 2026-12-16
- **Repository:** `Inexra1/0786`
- **Branch:** `arena/a13f140c-0786` (fixed session branch; updates PR #2 — see Section 1.2)
- **Target hardware:** Xiaomi Redmi Note 6 Pro (`tulip` / LineageOS codename `twolip`), Qualcomm Snapdragon 636 (SDM636), 4 GB LPDDR4X RAM, 64 GB eMMC, 16 GB microSD, ARM64, bootloader unlocked, custom recovery working
- **Companion docs (not modified here):**
  - Phase 1 report: [`research/DEVICE-COMPATIBILITY.md`](./DEVICE-COMPATIBILITY.md) (PR #2)
  - PR #1 foundation docs (`chatgpt/foundation-docs`, untouched): `docs/ARCHITECTURE.md`, `docs/DEVICE-VALIDATION.md`, `docs/MODEL-STACK.md`, `docs/ROADMAP.md`

### Evidence Labels Used Throughout
Every non-trivial claim is tagged so facts are never mixed with speculation:
- **`[VERIFIED]`** — Directly read from primary source code, GitHub repo/commit, AOSP tag, official documentation, or Hugging Face `config.json`/model listing.
- **`[ESTIMATE]`** — Engineering calculation or range grounded in verified specs/community measurements, pending measurement on this exact device.
- **`[ASSUMPTION]`** — Working hypothesis for planning that can change after Phase 2.5 read-only device inspection or Phase 3 prototyping.
- **`[UNKNOWN]`** — Cannot be confirmed without running read-only commands or a test build on the actual phone.

---

## Executive Summary

This report critically tests — rather than assumes — the initial ranking **Android 10 Go > Android 11 Go > Android 9 Go** for Novamp OS (a dedicated, GApps-free local AI appliance serving 1 permanent primary LAN client + at most 1 occasional secondary client).

### Bottom-Line Verdict
1. **Recommended primary foundation to test first:** **Android 10 (API 29) built as a *custom Go-compatible low-RAM configuration* on `LineageOS/android_device_xiaomi_twolip` (`lineage-17.1`)** — **narrowly** validating the initial ranking.
2. **Close challenger (#2 — keep ready to promote):** **Android 11 (API 30) custom Go-compatible low-RAM configuration on `lineage-18.1`**. Android 11 has genuinely stronger upstream `twolip` maintenance tail commits (Linux `4.4.302`, newer `qcacld-3.0` Wi-Fi tag, removal of problematic vendor `libbinder.so`, `TARGET_VNDK_USE_CORE_VARIANT := true`, LineageOS `common_mini_go_phone.mk`, built-in wireless debugging, longer EOL), losing narrowly only because of its `lmkd` PSI/`pidfd` expectations and Scoped Storage/FUSE-over-SDCardFS complexity on Linux 4.4.
3. **Fallback only (#3):** **Android 9 (API 28, `lineage-16.0`)**. Despite matching Xiaomi's final Pie firmware (`V12.0.1.0.PEKMIXM`), `lineage-16.0` is the weakest engineering base (never official LineageOS, no `lineage-16.0` kernel branch in `LineageOS/android_kernel_xiaomi_sdm660`, `BOARD_VNDK_VERSION` unset, oldest EOL).
4. **Do NOT blindly inherit AOSP's full `go_defaults.mk`:** Novamp OS should build a **Go-compatible low-RAM configuration** (selective low-RAM flags, stripped GApps-free APKs, ART/dexopt tuning, custom heap limits), **not** treat a stock LineageOS ROM as "Android Go" and **not** accept restrictive Go defaults (like `dalvik.vm.heapsize=256m` or `go_handheld_core_hardware.xml`) blindly before profiling document ingestion.
5. **Do NOT backport PSI, `pidfd`, or eBPF to Linux 4.4 for initial bring-up:** All three are absent from `tulip_defconfig` on **both** `lineage-17.1` (`4.4.247`) and `lineage-18.1` (`4.4.302`). Both Android 10 and Android 11 `lmkd` probe and fall back when PSI/`pidfd` are missing, and official Android backports target **4.9 / 4.14 / 4.19** only. The single practical kernel memory change to test is enabling `CONFIG_MEMCG=y` + `CONFIG_MEMCG_SWAP=y` with `CONFIG_ANDROID_LOW_MEMORY_KILLER=n` (keeping legacy in-kernel LMK as fallback).
6. **RAM verdict:** **Idle OS RAM `< 1.0 GiB` (`< 1,024 MiB`, excluding the AI server) is a realistic *stretch target* (`~820–1,150 MiB` `[ESTIMATE]` GApps-free), NOT an assumed result.** One quantized 1.5B model (`Q4_K_M`, ~940 MiB file) fits comfortably at `ctx=2048–4096` with sequential load/unload (**~1.5–1.6 GiB headroom** `[ESTIMATE]`). Running two 1.5B models simultaneously is **unsafe** and must not be designed for.
7. **Biggest unresolved technical risk:** **Real measured idle RAM, `MemTotal` carveout, and `CONFIG_MEMCG` + userspace `lmkd` (`vmpressure`) stability on `tulip` Linux 4.4** — plus **undocumented `TheMuppets`-less proprietary blob extraction** (and camera HAL fragility, though camera is secondary for an appliance).
8. **Can the next phase safely begin?** **Yes — Phase 2.5 (read-only device inspection & baseline capture) can begin immediately.** Do **not** start flashing or a full ROM build until read-only baseline logs (`/proc/meminfo`, `/proc/config.gz`, `/proc/cpuinfo`, partition layout, running firmware version) are captured from the phone.

---

## 1. Scope, Prior Work, and Repository Hygiene

### 1.1 Existing Open PRs Inspected (No Duplication)
- **PR #1 (`chatgpt/foundation-docs`):** `docs/ARCHITECTURE.md` (gateway, AI Council manager, scheduler, specialist engines, document intelligence, local-only LAN, cloud off by default), `docs/MODEL-STACK.md` (`Qwen2.5-1.5B-Instruct`, `Qwen2.5-Math-1.5B-Instruct`, `PaddleOCR`, `SmolVLM-500M`, deterministic tools), `docs/DEVICE-VALIDATION.md`, and `docs/ROADMAP.md`. **Left completely untouched.**
- **PR #2 (`arena/a13f140c-0786`, commit `458fdc2`):** Phase 1 deliverable [`research/DEVICE-COMPATIBILITY.md`](./DEVICE-COMPATIBILITY.md), which evaluated Android 9 Go vs 10 Go and concluded *"not yet enough evidence to decide."* Key partition, firmware, defconfig, and vendor findings are carried forward by reference without rewriting that file.

### 1.2 Branch Note
The Phase 2 prompt requested a branch named `arena/android-go-foundation-research`. Because Arena locks this session to a single immutable branch (`arena/a13f140c-0786`), creating or switching to a different branch is not permitted by the platform. This deliverable is committed on `arena/a13f140c-0786` and updates the existing open PR #2 against `main`.

### 1.3 Prior Real-World Device Observations (Context Only)
User-provided notes from earlier daily use are treated strictly as **anecdotal context**, **not** proof of Android 10/11 performance:
- Pixel Experience Plus (Android 13): ~1.5–1.8 GB average RAM usage, generally stable with little lag over 3–5 months, **camera/photo-taking issue** (consistent with `tulip`'s fragile pinned Pie `camera.sdm660.so` blob noted in Section 2.2).
- Unofficial Project Elixir (Android 14): booted and usable, noticeably laggier than Android 13.
- Why this does **not** prove `< 1 GB` on Android 10/11 Go: PE Plus ships full Google Mobile Services (Play Services, Play Store, Pixel Launcher, background Google apps) on Android 13. Removing GMS should save substantial RAM, but exact savings on `tulip` remain **`[UNKNOWN]`** until measured.

---

## 2. Task 1 — Android Version & Device Compatibility (`9` vs `10` vs `11`)

### 2.1 Critical Distinction: Normal ROM vs Go-Compatible vs Actual Android Go

A normal LineageOS build is **not** Android Go. The three configurations differ strictly as follows:

| Category | Definition | `twolip` Evidence |
|---|---|---|
| **(a) Normal Android ROM** | Standard AOSP/LineageOS phone build (`common_full_phone.mk`, `ro.config.low_ram` unset/`false`, `phone-xhdpi-4096-dalvik-heap.mk`, standard packages). | **`[VERIFIED]`** Both `lineage-17.1` and `lineage-18.1` `lineage_twolip.mk` inherit `vendor/lineage/config/common_full_phone.mk` and `phone-xhdpi-4096-dalvik-heap.mk`. **Neither is Android Go.** |
| **(b) Go-compatible low-RAM config** | A custom AOSP/LineageOS build that strips unneeded apps/GMS and selectively adopts low-RAM build flags, ART/dexopt tuning, and `lmkd`/ZRAM tuning — **without** claiming Google Go certification or inheriting harmful defaults blindly. | **`[ASSUMPTION]`** Recommended approach for Novamp OS (full control over heap size, background services, and hardware feature XMLs). |
| **(c) Actual Android Go build** | Inherits AOSP `go_defaults.mk` / `go_defaults_common.mk` (and on LineageOS 18.1 optionally `common_mini_go_phone.mk` setting `PRODUCT_TYPE := go`), sets `ro.config.low_ram=true`, `go_handheld_core_hardware.xml`, restricted Dalvik heap caps (`128m`/`256m`), and — for commercial Android Go — Google certification rules & GMS Go apps. | **`[VERIFIED]`** Google's official RAM floor: **512 MB** for Android 8.1/9/10 Go; **1 GB** for Android 11/12 Go; **2 GB** for Android 13+ Go ([Android Developers Blog](https://android-developers.googleblog.com/2022/09/optimize-for-android-go-lessons-from-google-apps-part-1.html)). Commercial GMS Go also enforces app/RAM caps targeting ≤2 GB devices — irrelevant to a GMS-free 4 GB appliance. |

> **Verification of LineageOS Go configs `[VERIFIED]`:**
> - `LineageOS/android_vendor_lineage` **`lineage-17.1`** (`config/`): contains `common_full_phone.mk`, `common_mini.mk`, `common_mini_phone.mk`, `common_mini_tablet_wifionly.mk`, `common_mini_tv.mk` — **no `*_go_phone.mk` file**.
> - `LineageOS/android_vendor_lineage` **`lineage-18.1`** (`config/`): **adds** `common_full_go_phone.mk` and `common_mini_go_phone.mk`, which set `PRODUCT_TYPE := go` and inherit `common_full_phone.mk` / `common_mini_phone.mk` respectively (note: `common.mk` itself has no `low_ram` or `go_defaults` matches; `PRODUCT_TYPE := go` is a LineageOS identifier rather than a full AOSP `go_defaults.mk` replacement).

### 2.2 `tulip` / `twolip` Support, Trees, Kernel, Vendor & Partition Matrix

| Dimension | Android 9 (`lineage-16.0`) | Android 10 (`lineage-17.1`) | Android 11 (`lineage-18.1`) |
|---|---|---|---|
| **Official LineageOS status** | `[VERIFIED]` Unofficial only (LOS 16.0 EOL `2021-02-15`) | `[VERIFIED]` Official Jan 2020; promoted to 18.1 `2021-04-01` ([Changelog 25](https://lineageos.org/Changelog-25/)); LOS 17.1 EOL ~2022 | `[VERIFIED]` Official `2021-04-01`; `twolip` currently **not** in active `LineageOS/hudson` `lineage-build-targets` (LOS 18.1 branch security patches ran to ~2024; exact `twolip` drop date `[UNKNOWN]`) |
| **Device tree** | `LineageOS/android_device_xiaomi_twolip` `lineage-16.0` (`83bc21f9af`) | `twolip` `lineage-17.1` (`a3bd1bdd89`) | `twolip` `lineage-18.1` (tip `a9d2061752`, authored `2021-02-11`; history includes `77d9051a4a` `2021-09-13` common IR HAL, `bc8f421edf` `2021-03-13` removed vendor `libbinder.so`, `c743a157b3` `2020-12-13` `sensors.ssc`, `86a3f85e9f` fstab cleanup) |
| **Common tree** | `LineageOS/android_device_xiaomi_sdm660-common` `lineage-16.0` | `sdm660-common` `lineage-17.1` | `sdm660-common` `lineage-18.1` (tip `985b95d821`; history through `ec4147512c` `2021-09-15`, `5e8c44fc67` removed `vndk-ext`, `91aae6c6d1` top-level `manifest.xml`) |
| **Kernel tree & version** | `[VERIFIED]` **No `lineage-16.0` branch** in `LineageOS/android_kernel_xiaomi_sdm660`; relies on `MiCode/tulip-p-oss` (`547bbe80b0`) or third-party kernel | `[VERIFIED]` `android_kernel_xiaomi_sdm660` `lineage-17.1` — Linux **`4.4.247`** (`tulip_defconfig`, Clang) | `[VERIFIED]` `android_kernel_xiaomi_sdm660` `lineage-18.1` — Linux **`4.4.302`** (`2e69f2ae55`, `2022-02-09`; `LA.UM.7.2.c25-04700-sdm660.0` `qcacld-3.0`, Clang) |
| **VINTF `target-level` & VNDK** | `[VERIFIED]` `target-level="2"`, `BOARD_VNDK_VERSION` **unset** | `[VERIFIED]` `target-level="3"` (`configs/manifests/manifest.xml`), `BOARD_VNDK_VERSION := current` | `[VERIFIED]` `target-level="3"` (top-level `manifest.xml`), `BOARD_VNDK_VERSION := current`, `vndk-ext` removed (`5e8c44fc67`) |
| **Launch API flag** | `product_launched_with_o_mr1.mk` (`first_api_level=27`) | `[VERIFIED]` `product_launched_with_o_mr1.mk` | `[VERIFIED]` `product_launched_with_o_mr1.mk` |
| **Core HAL versions (verified `18.1`)** | Older HIDL set (Phase 1) | HIDL (`audio@5.0` / `camera@2.4` / `graphics` / `keymaster@3.0` — check `17.1` exact versions during build) | `[VERIFIED]` `audio@5.0`, `audio.effect@5.0`, `bluetooth@1.0`, `bluetooth.audio@2.0`, `camera.provider@2.4`, `configstore@1.1`, `drm@1.0`, `radio@1.4`, `graphics.{allocator@2.0,composer@2.1,mapper@2.1}`, `keymaster@3.0` |
| **Encryption & FS** | `[VERIFIED]` FDE (`ext4`) | `[VERIFIED]` FBE (`fileencryption=ice`, `ext4`; F2FS dropped `a3bd1bdd89`) | `[VERIFIED]` FBE (`fileencryption=ice`, `ext4`) |
| **SELinux** | Weak/permissive in PE & early community Pie trees | `[VERIFIED]` Enforcing (`sepolicy-legacy-um`) | `[VERIFIED]` Enforcing (`sepolicy-legacy-um`) |
| **Proprietary blob pins** | Native `tulip` Pie + some cross-device blobs; PE vendor repo deleted (404) | `[VERIFIED]` `jasmine V11.0.17.0.QDIMIXM` common + `tulip V10.3.6.0.PEKMIXM` camera + `libcamera_sdm660_shim` + `cnss-daemon` (`jasmine V11.0.8.0`) | `[VERIFIED]` `jasmine V11.0.28.0.QDIMIXM` common + `wayne V11.0.3.0.PDCCNXM` Mlipay + `jason V12.0.1.0.PCHCNXM` Soter + `tulip V10.3.6.0.PEKMIXM` camera + `libcamera_sdm660_shim` + `cnss-daemon` (`jasmine V11.0.8.0`) + Nokia `PL2_sprout` `sensors.ssc` (`c743a157b3`) |
| **Vendor repo availability (`TheMuppets`)** | `[VERIFIED]` **Unavailable** (`proprietary_vendor_xiaomi` HTTP 451 DMCA; per-device repos `lineage-20`+ only) | `[VERIFIED]` **Unavailable** — must extract locally | `[VERIFIED]` **Unavailable** — must extract locally |
| **Firmware & ARB** | MIUI `V12.0.1.0.PEKMIXM` (Android 9.0, SPL `2020-11-05`, final EOL) | Same (`V12.0.1.0.PEKMIXM` required per XDA LOS 17.1 thread) | Same base firmware family (`VENDOR_SECURITY_PATCH := 2018-11-01` in `18.1` tree) |
| **Partitions** | `boot`/`recovery` 64 MiB, `cache` 256 MiB, `system` 3 GiB, `vendor` 2 GiB (PE/MoKee 800 MiB defect!), `cust` 831 vs 832 MiB, `userdata` ~51.37 GiB (`55,155,064,320` B minus 16 KiB footer) | `[VERIFIED]` Same: `system` `3221225472` B (3 GiB), `vendor` `2147483648` B (2 GiB), `recovery` `0x04000000` (64 MiB) | `[VERIFIED]` Same: `system` `3221225472` B (3 GiB), `vendor` `2147483648` B (2 GiB), `recovery` `0x04000000` (64 MiB) |
| **Recovery / Boot offsets** | Pie broke TWRP 3.2.3.x touch/decrypt; TWRP 3.3+ required | Modern Android 10+ TWRP/Lineage Recovery required for ICE FBE decrypt | Lineage Recovery 18.1 / updated TWRP; **verify boot/ramdisk/tags offsets** in `BoardConfigCommon.mk` & stock boot header before packing (`[UNKNOWN]`) |
| **Treble / GSI note** | `[VERIFIED]` A-only ARM64; phhusson wiki documents broken notch, flicker, BT A2DP, VoLTE, Goodix FP, LED on GSIs | Same hardware caveat: **do NOT assume generic Treble GSI boots cleanly** | Same hardware caveat |

> **Reuse of device configuration across 10/11 `[VERIFIED]`:** Both `twolip` `lineage-17.1` and `lineage-18.1` share nearly identical `BoardConfig.mk`, partition sizes, camera shim (`libcamera_sdm660_shim`), panel/touch/FP/audio/BT/Wi-Fi drivers (`FT8719`/`NVT_A`, `FPC`/`Goodix`, `WCN3990`, `TAS2557`, IR `/dev/spidev7.1`), and `target-level="3"`. Notably, `lineage-18.1` **fixed** the prebuilt `vendor/lib/vndk/libbinder.so` issue (`bc8f421edf`) and removed `vndk-ext` (`5e8c44fc67`).

> **Note on `camera.sdm660.so` `[VERIFIED]`:** All three generations pin a Pie-era `tulip` camera stack (`V10.3.6.0.PEKMIXM` + shim in `17.1`/`18.1`), explaining recurring photo/camera quirks across newer custom ROMs. Because Novamp OS is a local AI appliance (receiving photos/scans from the client over LAN rather than relying primarily on the phone's camera), camera fragility is **low severity** unless phone-camera OCR capture is later required.

### 2.3 AOSP `go_defaults*` Differences: Android 9 vs 10 vs 11 `[VERIFIED]`

Verified directly from `aosp-mirror/platform_build` (`android-9.0.0_r46`, `android-10.0.0_r41`, `android-11.0.0_r32`):

| Setting / Package | Android 9 (`r46`) | Android 10 (`r41`) | Android 11 (`r32`) | Impact on Novamp OS |
|---|---|---|---|---|
| `ro.config.low_ram=true` | Yes (inline) | Yes (`go_defaults_common.prop`) | Yes (`go_defaults_common.prop`) | Activates low-RAM framework policies (see Section 3.2). |
| `go_defaults_512.mk/.prop` | Inline in `go_defaults.mk` | Present (`go_defaults_512.*`, see Phase 1) | Yes (`ro.lmk.medium=700`, `dalvik.vm.madvise-random=true`) | **Do NOT use 512 MB profile** on a 4 GB appliance — `madvise-random` and `medium=700` are tuned for 512 MB phones. |
| `InProcessNetworkStack` | No | Yes | Yes (+ `com.android.tethering.inprocess`) | Saves a separate network-stack process (`~15–30 MiB` `[ESTIMATE]`). **Good to keep.** |
| `CellBroadcast*Platform` | No | No | Yes (`App` + `ServiceModule`) | Unneeded on a Wi-Fi-only AI appliance; omit in custom config. |
| `TARGET_VNDK_USE_CORE_VARIANT := true` | No | No | **Yes** | Deduplicates VNDK vs core shared libs — saves RAM & storage! |
| `go_handheld_core_hardware.xml` | Inline/older | Yes | Yes | Strips features/permissions some standard APKs check — test carefully. |
| `PRODUCT_ART_TARGET_INCLUDE_DEBUG_BUILD := false`, `PRODUCT_MINIMIZE_JAVA_DEBUG_INFO := true` | Partial | Yes | Yes | Saves RAM/storage without hurting runtime. **Good to keep.** |
| `PRODUCT_SYSTEM_SERVER_COMPILER_FILTER := speed-profile`, `PRODUCT_ALWAYS_PREOPT_EXTRACTED_APK := true`, `PRODUCT_USE_PROFILE_FOR_BOOT_IMAGE := true` | Partial | Yes | Yes | Cuts ART JIT overhead & boot/server RSS. **Good to keep.** |
| `pm.dexopt.shared=quicken` | — | Yes | Yes | Lower install/storage footprint; slightly slower shared-APK execution than `speed-profile`. |
| `dalvik.vm.heapgrowthlimit` / `heapsize` | Inline | **`128m` / `256m`** | **`128m` / `256m`** | **Caution:** `256m` cap may OOM JVM-based PDF parsing/OCR wrappers; override upward (e.g., `256m`/`512m`) for appliance server app if needed. |
| `ro.statsd.enable` | `false` | `true` (+ `persist.traced.enable=1`) | `true` | Turn **off** statsd/Perfetto tracing in final appliance build to save RAM/CPU. |
| `ro.lmk.*` defaults | Basic | `critical_upgrade`, `upgrade_pressure`, `downgrade_pressure`, `kill_heaviest_task` | Same + `psi_partial_stall_ms=200`, `thrashing_limit=30` (in `lmkd` defaults) | Only meaningful if userspace `lmkd` (not in-kernel LMK) is active! |
| `PRODUCT_DISABLE_SCUDO := true` | — | Inside `ifneq (,$(filter eng, $(TARGET_BUILD_VARIANT)))`! | Same `filter eng` quirk! | **Verified AOSP quirk:** comment says *"outside of eng builds to save RAM"*, yet Makefile condition enables it *only* in `eng` builds. Do not assume Scudo is disabled in `userdebug`/`user` builds! |

> **Why Google's "20% faster / 270 MB more free RAM on Android 11 Go" does NOT automatically apply `[VERIFIED]`:** Those figures ([Wikipedia / Google Sep 2020 announcement](https://en.wikipedia.org/wiki/Android_11)) compare Android 11 Go **with GMS Go apps and 4.9/4.14 PSI `lmkd`** on ≤2 GB phones against Android 10 Go. A GMS-free LineageOS build running Linux `4.4` without PSI will see materially different numbers.

---

## 3. Task 2 — Linux Kernel 4.4 & Memory Management Analysis

### 3.1 `tulip_defconfig` Verification (`lineage-17.1` vs `lineage-18.1`) `[VERIFIED]`

Directly inspected in `LineageOS/android_kernel_xiaomi_sdm660` (`arch/arm64/configs/tulip_defconfig`):

| Kernel Option / Feature | `lineage-17.1` (`4.4.247`) | `lineage-18.1` (`4.4.302`) | Required For / Consequence |
|---|---|---|---|
| `CONFIG_IKCONFIG_PROC=y` | Present | Present | Lets us read live `/proc/config.gz` directly during Phase 2.5! |
| `CONFIG_ANDROID_LOW_MEMORY_KILLER=y` | **Enabled** | **Enabled** | Keeps **legacy in-kernel LMK** active; userspace `lmkd` defers to it unless disabled! |
| `CONFIG_MEMCG` / `CONFIG_MEMCG_SWAP` | **Missing** | **Missing** | **Required** for userspace `lmkd` `vmpressure`/cgroup tracking ([AOSP `lmkd`](https://source.android.com/docs/core/perf/lmkd)). |
| `CONFIG_PSI` (`kernel/sched/psi.c`) | **Missing** | **Missing** | Absent from `4.4` (`kernel/sched/psi.c` does not exist). |
| `pidfd_open` / `pidfd_send_signal` | **Missing** | **Missing** | Absent from `include/linux/syscalls.h` on `4.4`. |
| `CONFIG_BPF_SYSCALL` / `CONFIG_CGROUP_BPF` | **Missing** | **Missing** | Not required on `tulip` (`4.4`, `first_api_level=27`). |
| `CONFIG_NETFILTER_XT_MATCH_QTAGUID=y` | Present | Present | Legacy traffic accounting (kept because `tulip` predates 4.9+ eBPF requirement). |
| `CONFIG_ZRAM=y`, `CONFIG_ZSMALLOC=y` | Present | Present | Compressed RAM swap ready (actual size/compressor set in `fstab`/init scripts — check on device). |
| `CONFIG_SDCARD_FS=y` | Present | Present | Required for legacy ICE FBE emulated storage on `tulip`! |
| `CONFIG_FUSE_FS=y` | Present | Present | Used by Android 11 MediaProvider FUSE-over-SDCardFS. |
| `CONFIG_F2FS_FS=y`, `CONFIG_F2FS_FS_ENCRYPTION=y` | Present | Present | Present in kernel even though `twolip` `fstab.qcom` uses `ext4`. |
| `CONFIG_SECURITY_SELINUX=y`, `CONFIG_PFK=y` | Present | Present | Enforcing SELinux + Qualcomm hardware crypto (PFK). |
| `CONFIG_MEMBARRIER` | — | **Not set** | Minor; note ART/runtime falls back. |

### 3.2 `ro.config.low_ram=true` Side Effects `[VERIFIED]`
Per [Android Go developer docs](https://developer.android.com/guide/topics/androidgo), enabling `ro.config.low_ram=true` disables:
- Picture-in-Picture (PiP)
- `SYSTEM_ALERT_WINDOW` overlays
- Split-screen multi-window
- Live wallpapers
- Multi-user support
- VR mode

For a headless/dedicated local AI appliance, **all six disabled features are desirable to disable** — *except* verify whether any future admin dashboard or kiosk UI relies on `SYSTEM_ALERT_WINDOW` or secondary users (unlikely). Also note `ro.config.low_ram=true` alters `ActivityManager` background process limits and `lmkd` low-RAM thresholds (`thrashing_limit=30`, `psi_partial_stall_ms=200`, etc.). **Test toggling `ro.config.low_ram=true` vs `false` in A/B measurements** in Phase 3.5 so we verify it helps our long-running AI service rather than killing it!

### 3.3 Userspace `lmkd`: Android 10 vs Android 11 on Linux 4.4 `[VERIFIED]`

Verified directly from AOSP source:
- **Android 10 (`aosp-mirror/platform_system_core` `lmkd/lmkd.c`, `android-10.0.0_r41`):**
  - Checks `has_inkernel_module = !access("/sys/module/lowmemorykiller/parameters/minfree", W_OK)` (line 1968). Because `tulip_defconfig` sets `CONFIG_ANDROID_LOW_MEMORY_KILLER=y`, **stock LineageOS `17.1` runs legacy in-kernel LMK**, not userspace `lmkd` killing!
  - If in-kernel LMK is removed (`=n`), Android 10 `lmkd` tries `init_psi_monitors()`, and **cleanly falls back to `init_mp_common()` (`vmpressure` events)** (lines 1975–1981).
  - **No `pidfd` dependency whatsoever** in Android 10 `lmkd.c`.
- **Android 11 (`platform/system/memory/lmkd/lmkd.cpp`, `android-11.0.0_r24` / `android11-release`):**
  - `lmkd` moved out of `system/core` into `system/memory/lmkd`.
  - Adds Android 11's PSI-based thrashing kill strategy (`use_new_strategy`, `thrashing_limit`, `swap_free_low_percentage`).
  - Probes `sys_pidfd_open(getpid(), 0)` and sets `pidfd_supported = (errno != ENOSYS)` — so **without `pidfd` on Linux 4.4 it gracefully disables `pidfd`**, falling back to standard PID killing/polling (`is_kill_pending()` + `kill_timeout_ms`).
  - Likewise probes PSI and falls back to `vmpressure` if `CONFIG_PSI` is absent — **but** when it falls back to `vmpressure`, you **lose** Android 11's headline thrashing/PSI kill strategy!

### 3.4 PSI & `pidfd` Backport Feasibility on Qualcomm `msm-4.4`

- **Official status `[VERIFIED]`:** [AOSP `lmkd` documentation](https://source.android.com/docs/core/perf/lmkd) explicitly states PSI and `pidfd` backports are available in Android common kernels **4.9, 4.14, and 4.19** — **NOT 4.4**.
- **Real-world difficulty `[VERIFIED]` (community engineering report):** A documented 2025 port of PSI + `lmkd` onto an Android 9/Linux `4.4.302` Sony Xperia device ([Deep Science Lab](https://xtremedev.top/%E9%9A%8F%E6%89%8B%E8%AE%B0/246.html)) reported multi-day debugging across scheduler hooks, missing kernel symbols, Android-version `lmkd` incompatibilities, **missing SELinux policy labels for `/proc/pressure` nodes**, aggressive boot-time kills during ZRAM initialization, and a freeze on a second device suspected to be `lmkd` killing a critical process.
- **Maintenance burden `[ESTIMATE]`:** High. Qualcomm `msm-4.4` diverges heavily from upstream 4.4 in `kernel/sched/` (EAS/HMP, WALT/schedtune/boost hooks). Backporting `psi.c` + `memstall` annotations + `pidfd` syscalls creates a fragile, unreviewed out-of-tree scheduler patchset that risks silent deadlocks/regression — **completely unjustified for a single-workload AI appliance** where only 1–2 known processes consume major memory!
- **Recommended path:** **Do NOT backport PSI or `pidfd`.** Instead:
  1. First boot baseline with stock `CONFIG_ANDROID_LOW_MEMORY_KILLER=y` (zero kernel risk, already tested on `tulip`).
  2. In Phase 3.5, test a **minimal, reversible kernel change**: `CONFIG_ANDROID_LOW_MEMORY_KILLER=n` + `CONFIG_MEMCG=y` + `CONFIG_MEMCG_SWAP=y` (so userspace `lmkd` runs via `vmpressure` — both 10 and 11 support it!), benchmark ZRAM LZ4 size (e.g. 1–2 GB), and compare stability against in-kernel LMK. Keep a rollback boot image!
  3. Also note: protecting the AI server process via `oom_score_adj` / Foreground Service priority (and graceful admission control inside the orchestrator — refusing concurrent model loads!) eliminates most LMK emergencies without needing PSI at all.

### 3.5 eBPF & `xt_qtaguid` on Linux 4.4 `[VERIFIED]`
- Per [AOSP eBPF traffic monitoring docs](https://source.android.com/docs/core/data/ebpf-traffic-monitor), `CONFIG_BPF_SYSCALL`, `CONFIG_CGROUP_BPF`, `CONFIG_NET_CLS_BPF`, `CONFIG_NETFILTER_XT_MATCH_BPF`, and `CONFIG_INET_UDP_DIAG` are required on devices **launching** with Android 9+ on kernel **4.9+** (Android 10 on 4.14+ for newer features).
- Because `tulip` launched with Android 8.1 (`first_api_level=27`) on Linux `4.4` and keeps `CONFIG_NETFILTER_XT_MATCH_QTAGUID=y`, **neither Android 10 nor Android 11 requires backporting eBPF onto `tulip`.** Do not attempt an eBPF backport on `4.4` (massive verifier/JIT/socket-cgroup burden). *(Caveat: if you ever upgrade to Android 12+, `bpfloader` hardens significantly — another reason to stay on 10 or 11.)*

### 3.6 SDCardFS vs Android 11 FUSE-over-SDCardFS `[VERIFIED]`
- Per [AOSP SDCardFS deprecation docs](https://source.android.com/docs/core/storage/sdcardfs-deprecate):
  > *"Warning: Do not [disable SDCardFS] on devices that launched with Android 10 or lower, since filesystem native case-insensitivity is incompatible with the file-based encryption settings used on such devices. It is necessary to keep using SDCardFS on such devices."*
- Per [AOSP Scoped Storage docs](https://source.android.com/docs/core/storage/scoped):
  - Upgrading to Android 11 wraps **shared** external storage (`/sdcard/*`) in MediaProvider **FUSE on top of SDCardFS**.
  - Sequential reads are roughly comparable, sequential writes slightly worse, and **random reads/writes can be up to 2× slower** through FUSE.
  - **Bypass:** Internal app storage (`/data/data/<pkg>/`) is **not** FUSE-mounted, and external private dirs (`Android/data/<pkg>/`, `Android/obb/<pkg>/`) **bypass FUSE**!
- **Impact:** Android 10 avoids mandatory FUSE altogether (apps targeting API 29 can also opt out with `requestLegacyExternalStorage="true"`). On Android 11, placing GGUF models, SQLite retrieval DBs, and working indexes inside `/data/data/<pkg>/` or a native daemon path (or `Android/data/<pkg>/`) avoids the FUSE penalty completely — so FUSE is a **moderate friction difference, not a hard blocker** for Android 11.

### 3.7 SELinux & Required Kernel Changes Summary
- Both `lineage-17.1` and `lineage-18.1` run **enforcing SELinux** using `device/qcom/sepolicy-legacy-um/SEPolicy.mk` + `sdm660-common/sepolicy/{vendor,public,private}` `[VERIFIED]`.
- Keep SELinux **enforcing** in appliance builds; add narrow policy rules only if Novamp runs a standalone native daemon (outside an app UID) that binds LAN sockets, reads model files, or sets `oom_score_adj`. Running the AI orchestrator inside a dedicated privileged/system-signed or normal Android app hosting a Foreground Service avoids most custom SELinux work (see Section 4.2).
- **Minimal kernel change checklist for Phase 3.5 (no PSI/`pidfd`/eBPF):**
  - Check existing `CONFIG_MEMCG` dependencies (`CONFIG_CGROUPS=y` already expected on Android 4.4 — verify via `/proc/config.gz`).
  - Toggle `CONFIG_MEMCG=y`, `CONFIG_MEMCG_SWAP=y`, `CONFIG_ANDROID_LOW_MEMORY_KILLER=n` **on a test branch only**, verifying `sepolicy` allows `lmkd` access to `/dev/memcg`.
  - Keep `CONFIG_ZRAM=y` + LZ4 (`ro.zram.*` / `fstab.qcom` swap size tuned after benchmarking).
  - Do **not** touch `CONFIG_SDCARD_FS=y`, `CONFIG_NETFILTER_XT_MATCH_QTAGUID=y`, or `CONFIG_PFK=y`.
  - Keep `CONFIG_IKCONFIG_PROC=y` enabled for reproducible verification.

---

## 4. Task 3 — Local AI Runtime Compatibility

### 4.1 Critical CPU ISA Warning: Snapdragon 636 (Kryo 260) Is **ARMv8.0-A** `[VERIFIED]`

Snapdragon 636's Kryo 260 cores are **Cortex-A73 (Gold) / Cortex-A53 (Silver) derivatives implementing ARMv8.0-A** — **not** ARMv8.2-A:
- **NO** `dotprod` (`asimddp`)
- **NO** ARMv8.2 FP16 vector arithmetic (`+fp16` / `asimdhp`) — *(Note: some blog posts falsely claim all 64-bit ARM devices support FP16 compute; ARMv8.0-A only has FP16 storage/conversion, NOT full vector arithmetic. Always verify directly via `grep -E 'Features|CPU' /proc/cpuinfo` in Phase 2.5!)*
- **NO** `i8mm`, **NO** `SVE`

**Consequences for `llama.cpp` and quantization:**
- Compiling with `-march=armv8.2-a+dotprod+fp16` will crash with **`SIGILL` (Illegal Instruction)** on `tulip`!
- Avoid ARMv8.2+/v9-specific repacked quants: `Q4_0_4_8` requires `i8mm`, and `Q4_0_8_8` requires `sve` (`[VERIFIED]` per [bartowski README](https://huggingface.co/bartowski/Qwen2.5-Math-1.5B-Instruct-GGUF)).
- **Use portable baseline `arm64-v8a` (`armv8-a`) builds** and standard `Q4_K_M`, `Q4_K_S`, `Q4_0`, or `Q3_K_M` (`Q4_0_4_4` can be benchmarked separately as ARMv8.0-compatible). Note a community benchmark on Kryo 360 (no `dotprod`, [smolmaxxing#10](https://github.com/hyperionaidev/smolmaxxing/pull/10)) found that without `dotprod`, all 8 cores can beat big-cores-only on dense models and quant decode speeds flatten — **measure `-t 4` vs `-t 6` vs `-t 8` directly on `tulip` rather than assuming!**
- **Official `ggml-org/llama.cpp` Android NDK command `[VERIFIED]`** ([`docs/android.md`](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md)):
  ```bash
  cmake \
    -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake \
    -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-28 \
    -DGGML_NATIVE=OFF \
    -DGGML_OPENMP=OFF \
    -DGGML_LLAMAFILE=OFF \
    -DLLAMA_OPENSSL=OFF \
    -B build-android
  ```
  - Note `docs/android.md` explicitly warns: *"Do not add a global `-march` flag unless you intentionally want to raise the baseline instruction set for every compiled source."*
  - Note `-DANDROID_PLATFORM=android-28` compiles cleanly for Android **9, 10, and 11**! (If using newer community forks/flags, watch for `__ANDROID_API__ >= 30` guards on Android 11+ logging symbols, and `extractNativeLibs=true` if enabling `GGML_BACKEND_DL` dynamic CPU variants.)
  - **TLS caveat:** `-DLLAMA_OPENSSL=OFF` disables OpenSSL inside `llama.cpp`. For LAN HTTPS, terminate TLS in the Java/Kotlin HTTP gateway (Android platform TLS / BoringSSL) or link `mbedTLS` — **or** restrict HTTP strictly to a trusted private LAN / WireGuard tunnel (preferred over exposing unencrypted HTTP on shared Wi-Fi).

### 4.2 Component-by-Component Runtime Compatibility Matrix

| Component | Android 9 (API 28) | Android 10 (API 29) | Android 11 (API 30) | Key API / Native / Alternative Notes |
|---|---|---|---|---|
| **`llama.cpp` ARM64** | `[VERIFIED]` Compatible (`-DANDROID_PLATFORM=android-28`) | `[VERIFIED]` Compatible | `[VERIFIED]` Compatible | Build baseline `armv8-a` (no `dotprod`/`fp16`). NDK r26–r28 support API 21+. Use `mmap` (default) cautiously & test eMMC re-fault latency. |
| **`Qwen2.5-1.5B-Instruct` GGUF** | Compatible via `llama.cpp` | Compatible | Compatible | `[VERIFIED]` 1.54B params, 28 layers, `hidden=1536`, 12 Q / 2 KV heads (`head_dim=128`), tied embeddings, 32k max ctx (keep `2048`/`4096` on 4 GB RAM). `Q4_K_M` **`~0.986–0.99 GB`** (`~940 MiB`), `Q4_0` `0.935 GB`, `Q3_K_M` `0.824 GB`. |
| **`Qwen2.5-Math-1.5B-Instruct` GGUF** | Compatible via `llama.cpp` | Compatible | Compatible | `[VERIFIED]` Identical architecture (`config.json`: `n_layers=28`, `n_kv_heads=2`, `head_dim=128`, `vocab=151936`, **`max_position_embeddings=4096`** — shorter than general Instruct!). `Q4_K_M` **`0.99 GB`** (`bartowski` b3772), `Q4_K_S` `0.94 GB`, `Q3_K_M` `0.824 GB`, `Q5_K_M` `1.13 GB`. Load **sequentially**, never alongside general 1.5B! |
| **`PaddleOCR` mobile** | `[VERIFIED]` Compatible (`minSdk 26` for official `ppocr-android`; Paddle-Lite/NCNN C++ work on API 28+) | Compatible | Compatible | **Critical:** Do **NOT** use Python PaddlePaddle on-device (`paddleocr.dev` desktop peaks hit `1.3–1.8 GB`!). Use **native C++ mobile runtime**: `Paddle-Lite` (PP-OCRv2/v4 `.nb`), `ncnn` (PP-OCRv5), or official `ppocr-android` (ONNX Runtime `1.21.1` + OpenCV `4.5.3`, `minSdk 26`). Verified disk sizes: `PP-OCRv4_mobile_det` `4.70 MB`, `PP-OCRv5` mobile `20.7–22.1 MB`, `PP-OCRv6` tiny `6.3–6.6 MB` (`[ESTIMATE]` native C++ runtime RSS ~80–250 MiB depending on engine & image resolution — must measure on `tulip`!). |
| **`SmolVLM-500M` (experimental)** | Compatible via `llama.cpp` `libmtmd` / `llama-mtmd-cli` | Compatible | Compatible | `[VERIFIED]` Apache 2.0; `SmolVLM-500M-Instruct-Q4_K_M.gguf` `289 MB` (`~276 MiB`) + `mmproj-SmolVLM-500M-Instruct-f16.gguf` `190 MB` (`~181 MiB`) = `~457 MiB` weights ([pierretokns GGUF](https://huggingface.co/pierretokns/SmolVLM-500M-Instruct-GGUF)). **Unload 1.5B LLM first!** Expect slow CPU vision encoding on SDM636 (`[UNKNOWN]`). |
| **Local PDF / textbook ingestion & retrieval** | Compatible | Compatible | Compatible (store DB/files in app-private dir to skip FUSE!) | **CRITICAL SQLite CATCH `[VERIFIED]`:** Bundled Android SQLite is **`3.22`** on API 28/29 and **`3.28`** on API 30 — **and Android's framework SQLite omits FTS5 on ALL three versions!** ([twisterrob SQLite audit](https://www.twisterrob.net/blog/2023/10/sqlite-unicode61-remove-diacritics-2.html)). **Fix:** Bundle SQLite C amalgamation compiled with `FTS5` (and optional `sqlite-vec` later if tiny embeddings are added) via JNI/NDK — or fall back to FTS4 (limited tokenizer/ranking). For PDF extraction, avoid heavy JVM heap spikes; prefer streaming page-by-page extraction (native MuPDF/PDFium or tuned PdfBox-Android) and cap OCR image resize (e.g., max 1280–1600 px long edge). |
| **AI Council router & local HTTP server** | Compatible (no FGS type friction) | Compatible (no FGS type friction) | Compatible (API 30 adds optional FGS types; no API 34+ hard enforcement) | Lightweight Kotlin/Java (Ktor/NanoHTTPD/OkHttp server) or native C++/Rust binary (single process, `< 40–150 MiB` `[ESTIMATE]`). Avoid heavy Python/FastAPI stacks on 4 GB RAM. **Use `START_STICKY` Foreground Service + `PARTIAL_WAKE_LOCK` + `WIFI_MODE_FULL_HIGH_PERF` `WifiLock` + Doze whitelist** (`dumpsys deviceidle whitelist +<pkg>`). |
| **Background child processes** | **No Phantom Process Killer** | **No Phantom Process Killer** | **No Phantom Process Killer** | `[VERIFIED]` Android's **Phantom Process Killer** (32-child cap + excessive-CPU reaper) was introduced in **Android 12**, NOT 9/10/11! Spawning `llama-server` as a child or via JNI inside the Foreground Service is safe from phantom-killing on all three versions. |
| **Storage permissions & microSD** | Legacy `WRITE_EXTERNAL_STORAGE` | `requestLegacyExternalStorage="true"` opt-out available for API 29 target | Scoped Storage mandatory for API 30 target; `MANAGE_EXTERNAL_STORAGE` works for sideloaded apps; **app-private `/data/data/<pkg>/` & `Android/data/<pkg>/` bypass FUSE** | **Best practice for all 3 versions:** Keep SQLite/FTS5 index, active models, and temp files on **internal eMMC** (`~51.37 GiB` `userdata`, faster & survives SD unmount); use `16 GB` microSD strictly for cold PDFs, backups, and inactive model archives! |
| **Debugging / Ops** | USB `adb` + `adb tcpip 5555` | USB `adb` + `adb tcpip 5555` | **Built-in Wireless Debugging** (`adb` over TLS/Wi-Fi) | Handy for headless appliance administration on Android 11; easy workaround via `adb tcpip` or SSH/admin endpoint on Android 10. |
| **Newer-API dependencies** | Lowest ceiling (API 28) — modern AndroidX/Play libraries increasingly set `minSdk 29–30` or `targetSdk 34+` | Moderate (API 29) | Highest of the three (API 30) | Because Novamp is a **self-hosted appliance APK** (not Play Store distributed), pinning custom native/Kotlin libraries at `minSdk 28–29` avoids Play Store `targetSdk` pressure — though third-party AndroidX upgrades gradually push `minSdk` upward over time. |

---

## 5. Task 4 — 4 GB RAM Budget & `< 1 GB` Idle Target Evaluation

### 5.1 Physical vs Usable Linux RAM (`MemTotal`)
- Physical LPDDR4X RAM: **`4,096 MiB` (4 GiB)**.
- Community-logged `tulip` 4 GB `/proc/meminfo` (on SanKernel Linux `4.19`, VoltageOS A17, [user-why-red#37](https://github.com/user-why-red/android_kernel_xiaomi_sdm660_419/issues/37)): **`MemTotal: 3,757,524 kB` = `3,669.5 MiB` (`3.583 GiB`)** — meaning **`~426.5 MiB` reserved** by hardware/bootloader/modem/DSP/TrustZone/display/ION carveouts! *(With extra kernel logging enabled it dropped 6 MiB to `3,751,416 kB`.)*
- **Important caveat:** Linux `4.4` ION/carveout sizes on `tulip` `lineage-17.1`/`18.1` may differ slightly (`[ESTIMATE]: ~340–460 MiB` reserved → `~3,636–3,756 MiB` `MemTotal`). We use **`3,670 MiB` usable `MemTotal`** as our planning baseline (`426 MiB` HW-reserved), pending Phase 2.5 `/proc/meminfo` confirmation!

### 5.2 Exact KV Cache & Model File Math (`Qwen2.5-1.5B` & `Math-1.5B`) `[VERIFIED]`
From `config.json` (`n_layers = 28`, `n_kv_heads = 2`, `head_dim = 1536 / 12 = 128`):
$$\text{KV bytes/token} = 2 \times 28 \times 2 \times 128 \times \text{bytes/elem}$$

| KV Cache Quantization | Bytes/token | `ctx = 1024` | `ctx = 2048` | `ctx = 4096` | `ctx = 8192` |
|---|---:|---:|---:|---:|---:|
| **FP16** (2 B/elem, default) | `28,672 B` | `28.00 MiB` | **`56.00 MiB`** | **`112.00 MiB`** | `224.00 MiB` |
| **Q8_0** (34 B / 32 elems) | `15,232 B` | `14.88 MiB` | `29.75 MiB` | **`59.50 MiB`** | `119.00 MiB` |
| **Q4_0** (18 B / 32 elems) | `8,064 B` | `7.88 MiB` | `15.75 MiB` | `31.50 MiB` | `63.00 MiB` |

*(GQA with only 2 KV heads makes `Qwen2.5-1.5B` remarkably KV-cheap — `ctx=4096` FP16 costs only `112 MiB`!)*

Model file sizes (decimal → binary MiB):
- `Qwen2.5-1.5B-Instruct` / `Math-1.5B-Instruct` `Q4_K_M` (`0.986 GB`): **`940.3 MiB`** (`Q4_0`: `891.7 MiB`, `Q3_K_M`: `785.8 MiB`, `Q5_K_M`: `1,072.9 MiB`)
- `SmolVLM-500M-Instruct` `Q4_K_M` (`289 MB`): **`275.6 MiB`** + `mmproj` F16 (`190 MB`): **`181.2 MiB`** = **`456.8 MiB`** combined weights.

> **`mmap` vs anonymous RSS nuance:** When `llama.cpp` uses `mmap()` (default), weight pages occupy **clean file-backed page cache** (counted in RSS while hot, reclaimable by the kernel under pressure without swap — **not** anonymous dirty memory). However, if the OS reclaims hot weight pages under tight memory, every decode token stalls on **eMMC page faults** (`~145 MB/s` seq write / slow random read). Therefore budget **full weight size as resident RAM** when calculating safe headroom!

### 5.3 Full 4 GB RAM Budget Scenarios (All Values `[ESTIMATE]`, Anchored to `MemTotal = 3,670 MiB`)

*Physical RAM = `4,096 MiB` = **`426 MiB` HW-reserved** + `3,670 MiB` Linux `MemTotal`.*

| Scenario | OS / Framework (`system_server`, SurfaceFlinger, Zygote, SystemUI, HALs) | Persistent Bg Services (Wi-Fi, netd, audio, keystore, logd, telephony if kept) | AI Server / Council / SQLite FTS5 | Model Weights (resident/`mmap` hot) | Inference Runtime + KV Cache + Compute Buf | Temp Doc / OCR / Image Buf | **Total Used (of 3,670 MiB)** | **Remaining Free / Safety Margin** |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| **Idle — 9 Go-compat (GApps-free)** | `430–560` | `180–260` | `0` *(OS only)* | `0` | `0` | `0` | **`610–820`** *(OS-only)* | `2,850–3,060` |
| **Idle — 10 Go-compat (GApps-free)** | `480–640` | `200–290` | `0` *(OS only)* | `0` | `0` | `0` | **`680–930`** *(OS-only)* | `2,740–2,990` |
| **Idle — 11 Go-compat (GApps-free)** | `520–720` | `220–320` | `0` *(OS only)* | `0` | `0` | `0` | **`740–1,040`** *(OS-only)* | `2,630–2,930` |
| **Idle + AI Server (10 Go-compat)** | `550` | `240` | `120–150` | `0` | `0` | `0` | **`910–940`** | `2,730–2,760` |
| **Active: 1× `Qwen2.5-1.5B` `Q4_K_M`, `ctx=2048` FP16 KV (10 Go-compat)** | `550` | `240` | `150` | `940` | `56 + 180` | `0` | **`2,116`** | **`1,554 MiB` (SAFE)** |
| **Active: 1× `Qwen2.5-1.5B` or `Math-1.5B` `Q4_K_M`, `ctx=4096` FP16 KV (10 Go-compat)** | `550` | `240` | `150` | `940` | `112 + 240` | `0` | **`2,232`** | **`1,438 MiB` (SAFE)** |
| **Active: 1× `Qwen2.5-1.5B` `Q4_K_M`, `ctx=4096` Q8_0 KV (11 Go-compat worst-est)** | `650` | `280` | `150` | `940` | `60 + 240` | `0` | **`2,320`** | **`1,350 MiB` (SAFE)** |
| **Active: `PaddleOCR` mobile C++ peak (10 Go-compat, LLM unloaded)** | `550` | `240` | `150` | `22` | `180` | `250` *(page bitmap)* | **`1,392`** | **`2,278 MiB` (SAFE)** |
| **Active: `SmolVLM-500M` `Q4_K_M` + `mmproj` F16 (10 Go-compat, LLM unloaded)** | `550` | `240` | `150` | `457` | `350` | `200` *(img/patches)* | **`1,947`** | **`1,723 MiB` (SAFE)** |
| **Worst single-load + concurrent PDF ingest spike (LLM `ctx=4096` + OCR/PDF NOT gated!)** | `650` | `280` | `180` | `940` | `352` | `600` *(unbounded)* | **`3,002`** | **`668 MiB` (TIGHT — gate ingestion!)** |
| **ANTI-PATTERN: 2× 1.5B `Q4_K_M` resident simultaneously** | `550` | `240` | `150` | `1,880` | `464` | `0` | **`3,284`** | **`386 MiB` (UNSAFE — LMK/thrash risk!)** |

*(Note: "Idle OS-only" assumes Telephony/IMS/Play Services/launcher bloat stripped or disabled; if telephony/IMS radio daemons remain active on `full_base_telephony.mk`, add `~80–150 MiB` `[ESTIMATE]`. For `HW-reserved`, `426 MiB` is grounded in the real 4.19 log above, leaving `3,670 MiB` — never budget against `4,096 MiB`!)*

### 5.4 Evaluating the `< 1 GB` Idle OS Target & Storage vs RAM
- **Verdict on `< 1 GB` (`< 1,024 MiB`) idle OS RAM:** **Potentially achievable as a *stretch target* on stripped, GApps-free Android 9/10/11 Go-compat (`~680–1,040 MiB` OS-only `[ESTIMATE]`, or `~910–1,190 MiB` including a lean AI gateway) — NOT guaranteed.** Compare carefully: `~1.5–1.8 GB` on PE Plus Android 13 includes full GMS; stripping GMS helps enormously, **but** Android's `system_server` + SurfaceFlinger + Zygote + HALs + Wi-Fi stack still take substantial RAM. Set **`<= 1,024 MiB` OS-only** as a Phase 3.5 target and **`<= 1,250 MiB`** as the acceptable fallback gate (which still leaves **`>= 1,100 MiB` safety margin** during 1× 1.5B inference at `ctx=4096`!).
- **Sequential load/unload rule (enforced by orchestrator):** Only **one** heavyweight model (`Qwen2.5-1.5B`, `Math-1.5B`, `SmolVLM-500M`, or heavy OCR batch) executes at a time; reject/queue secondary client requests while unloading/loading. Disable unbounded PDF rasterization concurrently with LLM inference!
- **Storage sanity check (`[VERIFIED]` capacities vs `[ESTIMATE]` model storage):** `userdata` (`~51.37 GiB`) easily stores multiple quantized models (`~0.94 + 0.94 + 0.46 + 0.03 = ~2.4 GiB`) plus OS/DB/PDFs — **but file storage ≠ resident RAM.** Do not load multiple models into RAM just because they fit on eMMC.

---

## 6. Task 5 — Evidence & Benchmarking Plan (Read-Only, Non-Destructive)

All commands below are **read-only** (`adb shell`, plus optional `fastboot getvar`). Do **not** flash, format, remount `/system`/`/vendor` read-write, or alter partitions.

### 6.1 Phase 2.5 Baseline Capture Commands (Run on Current Installed ROM First)

```bash
# 1. OS / build / kernel / ISA verification (CRITICAL: confirm NO asimddp/asimdhp!)
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
adb shell getprop ro.build.fingerprint
adb shell getprop ro.product.first_api_level
adb shell getprop ro.config.low_ram
adb shell getprop | grep -E 'ro\.lmk\.|ro\.zram|dalvik\.vm\.heap|persist\.sys\.fuse'
adb shell uname -a
adb shell cat /proc/cpuinfo | grep -E 'processor|Features|CPU part|CPU implementer'

# 2. Live kernel config (if CONFIG_IKCONFIG_PROC=y — true on LOS 17.1 & 18.1!)
adb shell "zcat /proc/config.gz | grep -E 'LOW_MEMORY_KILLER|MEMCG|PSI|BPF|QTAGUID|ZRAM|ZSMALLOC|SDCARD_FS|FUSE_FS|F2FS_FS|IKCONFIG|SELINUX'"

# 3. Post-boot RAM (T+0) & settled RAM (repeat at T+5m, T+15m, T+30m screen-off!)
adb shell cat /proc/meminfo
adb shell "cat /proc/meminfo | grep -E 'MemTotal|MemFree|MemAvailable|Cached|Buffers|SwapTotal|SwapFree|Slab|SReclaimable|SUnreclaim|Shmem|AnonPages'"
adb shell dumpsys meminfo --short

# 4. ZRAM configuration & swap usage
adb shell cat /proc/swaps
adb shell "head -n 5 /sys/block/zram0/disksize /sys/block/zram0/comp_algorithm /sys/block/zram0/mm_stat 2>/dev/null"
adb shell "ls -la /proc/pressure 2>/dev/null || echo 'NO_PSI'"

# 5. Running services & heaviest processes (RSS/PSS)
adb shell ps -A -o PID,UID,RSS,VSZ,NAME | sort -k3 -nr | head -n 40
adb shell dumpsys activity services | grep -E 'ServiceRecord|Process' | head -n 80
adb shell "cat /sys/module/lowmemorykiller/parameters/minfree /sys/module/lowmemorykiller/parameters/adj 2>/dev/null || echo 'NO_INKERNEL_LMK'"

# 6. CPU topology, frequencies, governors & thermals
adb shell "for c in /sys/devices/system/cpu/cpu[0-7]/cpufreq; do echo === \$c ===; head -n1 \$c/scaling_governor \$c/scaling_min_freq \$c/scaling_max_freq \$c/cpuinfo_max_freq 2>/dev/null; done"
adb shell "for z in /sys/class/thermal/thermal_zone*; do echo -n \"\$(cat \$z/type 2>/dev/null): \"; cat \$z/temp 2>/dev/null; done | head -n 30"

# 7. Storage & partition layout (verify cust 831 vs 832 MiB & eMMC/microSD)
adb shell df -h
adb shell "ls -l /dev/block/bootdevice/by-name/"
adb shell "cat /proc/partitions | head -n 80"
adb shell "cat /proc/mounts | grep -E 'system|vendor|data|sdcard|fuse|sdcardfs'"
```

*(Optional bootloader-mode read-only check if confirming `cust`/`anti`/ARB: `fastboot getvar product`, `fastboot getvar anti`, `fastboot getvar partition-size:system`, `fastboot getvar partition-size:vendor`, `fastboot getvar partition-size:cust`, `fastboot getvar partition-size:userdata` — no flashing.)*

### 6.2 Structured Comparison & Phase 4 Micro-Benchmark Procedure
When comparing candidate builds (`17.1` stock vs `17.1` Go-compat vs `18.1` Go-compat):
1. **Fresh-boot capture:** Reboot, disconnect USB charging briefly if measuring thermal baseline, capture T+1m, T+5m, T+15m, and T+30m screen-off `/proc/meminfo` + `dumpsys meminfo --short`.
2. **Compute exact idle RAM:** `Idle_OS_RAM = MemTotal - MemAvailable` (report **both** `MemTotal - MemAvailable` and `dumpsys meminfo` Lost RAM / Free RAM / ZRAM used!).
3. **Thermal & CPU steady-state:** Run `llama-bench` (`-p 512 -n 128`, sweep `-t 4`, `-t 6`, `-t 8`, `Q4_K_M` vs `Q4_0` vs `Q3_K_M`, `mmap` vs `--no-mmap`) over 10 consecutive runs while logging thermal zones every 10 s and recording peak RSS (`VmHWM` from `/proc/<pid>/status`).
4. **Sequential swap soak test:** Alternate `Qwen2.5-1.5B` → unload → `Math-1.5B` → unload → `PaddleOCR` (10 sample textbook pages) → unload → `SmolVLM-500M` (if tested) for 20 cycles; monitor `dmesg | grep -iE 'lowmemorykiller|oom|kill'`, `logcat -d | grep -i lmkd`, and `MemAvailable` drift (leak check!).
5. **24-hour LAN soak test:** Two clients (1 continuous poller + 1 burst client) over Wi-Fi screen-off with Doze whitelist + WakeLock/WifiLock; verify zero socket drops, zero Wi-Fi firmware resets (`cnss`/`qcacld`), zero unexpected process kills.

### 6.3 Pass / Fail Decision Gates
| Metric | Stretch Target | Acceptable Pass Gate | Action if Missed |
|---|---|---|---|
| Idle OS RAM (`MemTotal - MemAvailable`, AI stopped) | **`<= 1,024 MiB`** | `<= 1,250 MiB` | Audit top RSS services (`ps`/telephony/IMS/launcher/statsd) |
| Peak free margin during `1× 1.5B Q4_K_M ctx=4096` | `>= 1,200 MiB` | `>= 800 MiB` | Drop to `ctx=2048`, `Q8_0` KV, or `Q3_K_M` |
| Unintended LMK / OOM kills during 20-cycle soak | `0` | `0` | Switch `lmkd` config / enforce stricter unload gap |
| Wi-Fi/gateway uptime (screen-off 24 h) | `100%` | `100%` (0 disconnects > 5 s) | Compare `18.1` newer `qcacld-3.0` vs `17.1`! |
| Sustained `Qwen2.5-1.5B` decode throughput | Measure baseline (`[UNKNOWN]`) | Stable, no thermal freeze | Cap `-t` threads / add cooldown duty cycle |

---

## 7. Task 6 — Final Recommendation, Risks, Roadmap & Fallback Plan

### 7.1 Android 9 vs 10 vs 11 Go-Compatible Comparison Table

| Criterion | Android 9 Go-compat (`lineage-16.0`) | Android 10 Go-compat (`lineage-17.1`) | Android 11 Go-compat (`lineage-18.1`) |
|---|---|---|---|
| **Device-tree & kernel maturity** | **Weak** (unofficial; **no LOS kernel branch**) | **Good** (official Jan 2020–Apr 2021; `4.4.247`) | **Best** (official Apr 2021; **`4.4.302`**, `libbinder.so` fixed, `vndk-ext` removed, common IR) |
| **Vendor / blob extraction burden** | Hard (PE vendor 404; native Pie + some kangs) | Moderate (`tulip` + `jasmine V11.0.17` + `V11.0.8`) | Moderate+ (`tulip` + `jasmine V11.0.28` + `wayne`/`jason` + Nokia `PL2_sprout` `sensors.ssc`) |
| **`TheMuppets` availability** | None (DMCA/20+) | None (DMCA/20+) | None (DMCA/20+) |
| **SELinux / VNDK cleanliness** | **Weak** (`BOARD_VNDK_VERSION` unset; early permissive) | **Good** (enforcing, `VNDK current`, `target-level=3`; still has vendor `libbinder.so`) | **Best** (enforcing, `VNDK current`, `libbinder.so` removed, `TARGET_VNDK_USE_CORE_VARIANT`) |
| **Linux 4.4 `lmkd` fit (no PSI/`pidfd`)** | Good (legacy in-kernel LMK native) | **Best** (no `pidfd`, clean `vmpressure` fallback) | Good-with-caveat (probes & falls back cleanly, but loses headline PSI/thrashing strategy) |
| **Storage / FUSE overhead** | **Cleanest** (FDE, no FUSE) | **Clean** (FBE, no mandatory FUSE; API 29 opt-out) | Moderate caveat (FUSE-over-SDCardFS; bypassed in app-private dirs) |
| **LineageOS Go build helpers** | None | None (`go_defaults` manual) | **`common_mini_go_phone.mk`** (`PRODUCT_TYPE := go`) |
| **Est. idle OS RAM (GApps-free) `[ESTIMATE]`** | `~610–820 MiB` (lowest) | `~680–930 MiB` | `~740–1,040 MiB` (`TARGET_VNDK_USE_CORE_VARIANT` helps offset) |
| **Local AI runtime compat (`llama.cpp`, OCR, SmolVLM, SQLite)** | Works (API 28 matches `llama.cpp` doc; oldest AndroidX floor) | **Works cleanly** (API 29, no Phantom Process Killer) | **Works cleanly** (API 30, no Phantom Process Killer, SQLite `3.28` though still no FTS5) |
| **Ops / headless debugging** | USB / `adb tcpip` | USB / `adb tcpip` | **Built-in Wireless Debugging** |
| **Security EOL** | Oldest (LOS Feb 2021) | Older (LOS ~Apr 2022) | **Newest** (LOS 18.1 ~Mar 2024; LAN-only appliance reduces exposure) |
| **Overall Verdict** | **#3 — Fallback only** | **#1 — Primary candidate to test first (narrow win)** | **#2 — Close challenger (strong promotion candidate)** |

### 7.2 Why Android 10 (`lineage-17.1` Go-compat) Wins Narrowly — and When to Promote Android 11
- **Android 10 wins Phase 3 bring-up** because on a `4.4` kernel without PSI/`pidfd`, it imposes the **lowest platform friction**: no mandatory Scoped Storage / FUSE-over-SDCardFS layer, no `pidfd`/PSI-first `lmkd` expectations, slightly leaner base framework footprint (`[ESTIMATE] ~60–110 MiB` less than 11 before tuning), simpler blob set than 18.1, and zero Phantom Process Killer.
- **Validation of initial ranking:** The initial ranking (`10 Go > 11 Go > 9 Go`) is **confirmed in direction, with one key nuance**: the gap between **10 and 11 is narrow** (smaller than often assumed), and **11 is actually superior on kernel/device-tree cleanliness (`4.4.302`, `libbinder.so` fix, `qcacld-3.0` tag, `TARGET_VNDK_USE_CORE_VARIANT`)!**
- **Promote Android 11 (`lineage-18.1` Go-compat) to #1 immediately if ANY of these occur during testing:**
  1. `lineage-17.1` hits `vendor/lib/vndk/libbinder.so` binder/HAL crashes fixed by `bc8f421edf` in `18.1`.
  2. `lineage-17.1`'s older `qcacld-3.0` Wi-Fi driver drops LAN connections under 24 h soak testing (test `18.1`'s `LA.UM.7.2.c25-04700-sdm660.0`!).
  3. Built-in wireless debugging, slightly newer `jasmine V11.0.28` blobs, or AndroidX `minSdk 30` requirements become worth the tiny RAM delta.
- **Use a custom Go-compatible low-RAM configuration** rather than blind `go_defaults.mk` on **both** 10 and 11:
  - Keep: GApps-free stripped package list (remove unused telephony UI, browser, launcher bloat, live wallpapers, statsd/tracing), `InProcessNetworkStack` (+ `com.android.tethering.inprocess` & `TARGET_VNDK_USE_CORE_VARIANT := true` on 11), `PRODUCT_ART_TARGET_INCLUDE_DEBUG_BUILD := false`, `PRODUCT_MINIMIZE_JAVA_DEBUG_INFO := true`, `speed-profile` for system server, `PRODUCT_ALWAYS_PREOPT_EXTRACTED_APK := true`.
  - Test A/B (do **not** assume): `ro.config.low_ram=true` vs `false`, `pm.dexopt.shared`, `dalvik.vm.heapgrowthlimit`/`heapsize` (override above `128m`/`256m` if PDF ingestion needs it!), ZRAM LZ4 size (`1–2 GiB`), `CONFIG_MEMCG`/`lmkd` `vmpressure` vs in-kernel LMK.
  - Omit: `go_defaults_512.*`, `CellBroadcast*`, `PRODUCT_DISABLE_SCUDO` assumption (verify build variant behavior explicitly).

### 7.3 Required Kernel Modifications (Minimum Viable Set)
- **Stage A (initial boot):** Zero kernel source edits beyond stock `LineageOS` `tulip_defconfig` (`4.4.247` for `17.1` or `4.4.302` for `18.1`). Confirm `CONFIG_IKCONFIG_PROC=y`, `CONFIG_ZRAM=y`, `CONFIG_SDCARD_FS=y`, `CONFIG_QCA_CLD_WLAN=y`, `CONFIG_SECURITY_SELINUX=y`.
- **Stage B (memory tuning experiment, reversible):** `CONFIG_ANDROID_LOW_MEMORY_KILLER=n`, `CONFIG_MEMCG=y`, `CONFIG_MEMCG_SWAP=y` (+ confirm `sepolicy` lets `lmkd` read `/dev/memcg`).
- **Explicitly deferred / NOT required:** `CONFIG_PSI` backport, `pidfd` syscalls backport, `CONFIG_BPF_SYSCALL`/`CONFIG_CGROUP_BPF` backport, removing `SDCARD_FS`, kernel overclocking (avoid heat/battery wear on an always-on appliance!).

### 7.4 Device-Tree & Vendor Requirements
1. Pin exact SHAs of `LineageOS/android_device_xiaomi_twolip`, `LineageOS/android_device_xiaomi_sdm660-common`, and `LineageOS/android_kernel_xiaomi_sdm660` (`lineage-17.1` or `lineage-18.1`).
2. Extract proprietary blobs locally from authorized MIUI/donor packages matching `proprietary-files.txt` (`tulip` + `jasmine V11.0.17.0` / `V11.0.8.0` for `17.1`, or `jasmine V11.0.28.0` + `wayne` + `jason` + Nokia `PL2_sprout` `sensors.ssc` for `18.1`) — **never commit proprietary blobs or ROM images to Git**.
3. Confirm base firmware `V12.0.1.0.PEKMIXM` is present on device (never downgrade bootloader blindly; verify `anti` status read-only first).
4. Verify boot/recovery image offsets (`BOARD_KERNEL_TAGS_OFFSET`, `BOARD_RAMDISK_OFFSET`, `BOARD_BOOTIMAGE_PARTITION_SIZE`) and partition sizes (`system` 3 GiB, `vendor` 2 GiB, `cust` 831 MiB!) before building.
5. Check exact panel/touch/fingerprint hardware revision on this unit (`FT8719` vs `NVT_A`, `FPC` vs `Goodix`) during Phase 2.5.

### 7.5 Top Compatibility Risks (Ranked)
1. **High — Unknown real `MemTotal`, idle RSS, and `CONFIG_MEMCG`/`vmpressure` stability on `4.4`:** Unmitigated until Phase 2.5/3.5 measurements. *Mitigation:* Reversible Stage A → Stage B kernel boots; orchestrator memory gating.
2. **High — Proprietary blob extraction without `TheMuppets` (`451 DMCA`):** Multi-device pinned blobs (`tulip` + `jasmine` [+ `wayne`/`jason`/`PL2_sprout`]) can cause build breaks or subtle HAL mismatches (`cnss-daemon`, `sensors.ssc`, `libbinder.so`). *Mitigation:* Checksums & pinned extraction manifest; `lineage-18.1` fallback if `17.1` hits `libbinder.so`.
3. **Medium — ARMv8.0-A (`SIGILL`) & slow CPU inference on SDM636:** Accidental `+dotprod`/`+fp16` compile flags or `Q4_0_4_8` quants crash immediately; thermal throttling may degrade long prompts. *Mitigation:* Portable `armv8-a` build, verify `/proc/cpuinfo`, cap thread count & monitor thermals.
4. **Medium — Unbounded document/OCR/PDF memory spikes & missing SQLite FTS5:** JVM PDF parsing or desktop Python OCR will OOM a 4 GB appliance; framework SQLite lacks FTS5 on API 28–30. *Mitigation:* Native C++ OCR (`Paddle-Lite`/`ncnn`), bundled SQLite+FTS5 via JNI, strict single-job scheduler.
5. **Medium — Wi-Fi stability / Doze socket sleep (always-on appliance):** Screen-off Doze can pause socket `accept()` or `cnss-daemon` MAC mismatch can break Wi-Fi. *Mitigation:* Doze whitelist + Foreground Service + `PARTIAL_WAKE_LOCK` + `WifiLock` + verify `jasmine V11.0.8.0` `cnss-daemon` + 24 h soak test.
6. **Low (for appliance) — Camera HAL fragility (`V10.3.6.0.PEKMIXM` + shim):** Matches user's PE13 experience. *Mitigation:* Keep client-side camera capture as primary path unless on-device camera is explicitly required later.
7. **Low — Security EOL on Android 10/11 & LAN TLS:** `17.1` (~2022) and `18.1` (~2024) no longer receive upstream security patches. *Mitigation:* Local private LAN only, zero WAN port-forwarding, firewall off unneeded ports, authenticate clients, add TLS via platform/BoringSSL/WireGuard.

### 7.6 Phased Build & Validation Roadmap
1. **Phase 2.5 — Read-Only Device Baseline (Next Step, Safe Now):** Run Section 6.1 commands on current ROM; record `/proc/meminfo`, `/proc/cpuinfo` flags, `/proc/config.gz`, firmware version, panel/FP variant, partition table, and ZRAM setup.
2. **Phase 3 — Clean Stock-Baseline Bring-Up (`lineage-17.1`):** Reproduce vanilla `lineage_twolip` (GApps-free) locally from pinned SHAs + locally extracted blobs; confirm clean boot, enforcing SELinux, Wi-Fi, eMMC, microSD, battery/charging telemetry. *Do NOT skip directly to heavy Go tuning before confirming a clean baseline boots!*
3. **Phase 3.5 — Go-Compatible Low-RAM Tuning + `lmkd` A/B:** Strip unnecessary APKs/telephony/statsd; test `ro.config.low_ram=true` vs `false`, `InProcessNetworkStack`, ART flags, ZRAM sizing, and Stage B `CONFIG_MEMCG=y`/`LOW_MEMORY_KILLER=n` vs Stage A in-kernel LMK. Measure against `< 1,024 MiB` target / `<= 1,250 MiB` pass gate.
4. **Phase 4 — Local AI Runtime Benchmarking:** Cross-compile `llama.cpp` (`armv8-a`, `-DANDROID_PLATFORM=android-28`), run Section 6.2 micro-bench (`Qwen2.5-1.5B`, `Math-1.5B`, `Paddle-Lite`/`ncnn` OCR, experimental `SmolVLM-500M`, bundled SQLite FTS5), verify `VmHWM` peak RAM & thermals.
5. **Phase 5 — Soak Test & Final Lock:** 20-cycle sequential model swap + 24 h 2-client Wi-Fi LAN soak. Lock `lineage-17.1` if all gates pass; otherwise test `lineage-18.1` Go-compat under the exact same harness before building Novamp OS's permanent gateway/UI.

### 7.7 Fallback Plan
- **If `17.1` fails Wi-Fi stability, `libbinder.so` HALs, or hits tooling friction:** Promote **`lineage-18.1` Go-compat** (#2) — reuses `target-level="3"`, partition layout, FBE, and `llama.cpp` ARM64 binary unchanged!
- **If `MEMCG` + userspace `lmkd` (`vmpressure`) thrashes or freezes on `4.4`:** Revert immediately to Stage A (`CONFIG_ANDROID_LOW_MEMORY_KILLER=y`) with tuned `minfree`/`adj` and application-level admission control.
- **If both `17.1` and `18.1` fail a critical hardware requirement:** Fall back to **`lineage-16.0` (Android 9)** (#3), accepting manual kernel pairing (`tulip-p-oss`), enforcing SELinux hardening, and API 28 ceiling.
- **If Android OS idle RAM stays `> 1.3 GiB` even stripped & GApps-free:** Evaluate headless minimal Android mode (disabling launcher/SystemUI/telephony stack at boot if unused) or `Q3_K_M` (`786 MiB`) + `Q8_0` KV cache (`ctx=2048` = `30 MiB`) to preserve `>= 1 GiB` safety headroom.

---

## 8. Primary Sources, Repositories & Commits

| Source | Exact Tag / Branch / Commit | What Was Verified |
|---|---|---|
| [`LineageOS/android_device_xiaomi_twolip`](https://github.com/LineageOS/android_device_xiaomi_twolip) | `lineage-17.1` (`a3bd1bdd89`); `lineage-18.1` (tip `a9d2061752`, `77d9051a4a`, `bc8f421edf`, `c743a157b3`, `86a3f85e9f`) | `BoardConfig.mk`, `lineage_twolip.mk` (`common_full_phone.mk`), `device.mk`, `fstab.qcom`, `properties.mk`, `configs/manifest.xml`, `proprietary-files.txt`, partitions |
| [`LineageOS/android_device_xiaomi_sdm660-common`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common) | `lineage-17.1`; `lineage-18.1` (tip `985b95d821`, `ec4147512c`, `5e8c44fc67`, `91aae6c6d1`) | `BoardConfigCommon.mk`, `manifest.xml` (`target-level="3"`, HAL versions), `sepolicy-legacy-um`, `VNDK current`, `jasmine V11.0.28.0` |
| [`LineageOS/android_kernel_xiaomi_sdm660`](https://github.com/LineageOS/android_kernel_xiaomi_sdm660) | `lineage-17.1` (`4.4.247`); `lineage-18.1` (`4.4.302`, `2e69f2ae55`) | `tulip_defconfig` (`LOW_MEMORY_KILLER`, `IKCONFIG_PROC`, `ZRAM`, `SDCARD_FS`, `FUSE_FS`, `QTAGUID`; absent `MEMCG`, `PSI`, `pidfd`, `BPF`), `kernel/sched`, `include/linux/syscalls.h` |
| [`LineageOS/android_vendor_lineage`](https://github.com/LineageOS/android_vendor_lineage) | `lineage-17.1`, `lineage-18.1` | `common_mini_go_phone.mk` / `common_full_go_phone.mk` (`PRODUCT_TYPE := go`) present in `18.1`, absent in `17.1` |
| [`LineageOS/hudson`](https://github.com/LineageOS/hudson) | `lineage-build-targets` | `twolip` absent from active build targets |
| [`LineageOS Changelog 25`](https://lineageos.org/Changelog-25/) / [`endoflife.date/lineageos`](https://endoflife.date/lineageos) | — | LOS 16.0 EOL `2021-02-15`, `twolip` 17.1→18.1 `2021-04-01` |
| [`aosp-mirror/platform_build`](https://github.com/aosp-mirror/platform_build) | `android-9.0.0_r46`, `android-10.0.0_r41`, `android-11.0.0_r32` | `go_defaults*.mk`, `go_defaults*.prop`, `TARGET_VNDK_USE_CORE_VARIANT`, `InProcessNetworkStack`, `PRODUCT_DISABLE_SCUDO` `filter eng` quirk |
| [`aosp-mirror/platform_system_core`](https://github.com/aosp-mirror/platform_system_core) | `android-10.0.0_r41` | `lmkd/lmkd.c` (`has_inkernel_module`, `vmpressure` fallback, no `pidfd`) |
| [`platform/system/memory/lmkd`](https://android.googlesource.com/platform/system/memory/lmkd/+/refs/tags/android-11.0.0_r24/lmkd.cpp) | `android-11.0.0_r24` / `android11-release` | `lmkd.cpp` `pidfd_supported = (errno != ENOSYS)`, `vmpressure` fallback |
| [`source.android.com/docs/core/perf/lmkd`](https://source.android.com/docs/core/perf/lmkd) | Official docs | PSI/`pidfd` backports only in 4.9/4.14/4.19; `MEMCG` req; `lmkd` tuning props |
| [`source.android.com/docs/core/data/ebpf-traffic-monitor`](https://source.android.com/docs/core/data/ebpf-traffic-monitor) | Official docs | eBPF required on 4.9+ launch devices only |
| [`source.android.com/docs/core/storage/sdcardfs-deprecate`](https://source.android.com/docs/core/storage/sdcardfs-deprecate) & [`scoped`](https://source.android.com/docs/core/storage/scoped) | Official docs | Do not disable SDCardFS on ≤A10-launch devices; FUSE random I/O up to 2× slower; `/data/data` & `Android/data` bypass |
| [`developer.android.com/guide/topics/androidgo`](https://developer.android.com/guide/topics/androidgo) & [Android Developers Blog (2022)](https://android-developers.googleblog.com/2022/09/optimize-for-android-go-lessons-from-google-apps-part-1.html) | Official docs | `ro.config.low_ram=true` disabled features; Go RAM minimums (512 MB A8.1–10, 1 GB A11–12, 2 GB A13+) |
| [`ggml-org/llama.cpp` `docs/android.md`](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md) | `main` | Official NDK cross-compile flags (`-DANDROID_PLATFORM=android-28`, `GGML_NATIVE=OFF`, `GGML_OPENMP=OFF`, `LLAMA_OPENSSL=OFF`, no global `-march`) |
| [`Qwen/Qwen2.5-Math-1.5B-Instruct/config.json`](https://huggingface.co/Qwen/Qwen2.5-Math-1.5B-Instruct/blob/main/config.json) & [`bartowski/Qwen2.5-Math-1.5B-Instruct-GGUF`](https://huggingface.co/bartowski/Qwen2.5-Math-1.5B-Instruct-GGUF) & [`tensorblock/Qwen2.5-Math-1.5B-GGUF`](https://huggingface.co/tensorblock/Qwen2.5-Math-1.5B-GGUF) | `b3772` / `b4011` | `n_layers=28`, `hidden=1536`, `n_q=12`, `n_kv=2`, `max_pos=4096`, GGUF sizes, `i8mm`/`sve` quant warnings |
| [`Qwen/Qwen2.5-1.5B-Instruct-GGUF`](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF) & [`bartowski/Qwen2.5-1.5B-Instruct-GGUF`](https://huggingface.co/bartowski/Qwen2.5-1.5B-Instruct-GGUF) | — | GGUF sizes (`Q4_K_M` `~0.986–0.99 GB`), 32k ctx |
| [`pierretokns/SmolVLM-500M-Instruct-GGUF`](https://huggingface.co/pierretokns/SmolVLM-500M-Instruct-GGUF) | — | `Q4_K_M` `289 MB` + `mmproj` F16 `190 MB` |
| [`PaddleOCR Android docs`](https://paddlepaddle.github.io/PaddleOCR/main/en/version3.x/inference_deployment/cross_platform/android_deployment.html), [`paddleocr4android`](https://github.com/equationl/paddleocr4android), [`paddleocr.dev/models`](https://paddleocr.dev/models) | v3.x | `ppocr-android` (`minSdk 26`, ORT `1.21.1`, OpenCV `4.5.3`), Paddle-Lite/NCNN mobile vs desktop Python RAM |
| [`twisterrob` SQLite Android audit](https://www.twisterrob.net/blog/2023/10/sqlite-unicode61-remove-diacritics-2.html) & [`sqlite.org/android`](https://sqlite.org/android/timeline?dp=2f525570fc2633c1&unhide=) | API 28–30 | SQLite `3.22` (API 28/29), `3.28` (API 30); **FTS5 omitted** in framework SQLite |
| [`agnostic-apollo/Android-Docs`](https://github.com/agnostic-apollo/Android-Docs/blob/master/en/docs/apps/processes/phantom-cached-and-empty-processes.md) | — | Phantom Process Killer introduced in Android 12 (absent in 9/10/11) |
| Community reports (labeled `[ESTIMATE]` / anecdotal): [`user-why-red#37`](https://github.com/user-why-red/android_kernel_xiaomi_sdm660_419/issues/37), [`smolmaxxing#10`](https://github.com/hyperionaidev/smolmaxxing/pull/10), [Deep Science Lab PSI `4.4.302` report](https://xtremedev.top/%E9%9A%8F%E6%89%8B%E8%AE%B0/246.html) | — | `tulip` `4.19` `MemTotal: 3,757,524 kB`; no-`dotprod` benchmark lessons; real-world `4.4.302` PSI backport hazards |
