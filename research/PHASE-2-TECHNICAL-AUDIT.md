# Novamp OS — Phase 2.1 Independent Technical Audit & Build Readiness Review

- **Status:** Complete (independent peer review — **no device access, no flashing, no ROM build, no proprietary binaries committed**)
- **Date:** 2026-12-16
- **Repository:** `Inexra1/0786`
- **Branch:** `arena/a13f140c-0786` (updates existing open PR #2)
- **Audited artifacts (none modified):**
  - PR #2: `research/ANDROID-GO-FOUNDATION.md` (commit `a9233dc`) & `research/DEVICE-COMPATIBILITY.md` (commit `458fdc2`)
  - PR #3: `docs/PHASE-2.5-DEVICE-BASELINE.md` & `tools/capture-device-baseline.sh` (`chatgpt/phase-2-5-device-baseline`, read-only inspection via `gh pr diff 3`)
- **Off-limits (untouched):** PR #1 (`chatgpt/foundation-docs`), PR #3, `main`, `research/DEVICE-COMPATIBILITY.md`, `research/ANDROID-GO-FOUNDATION.md`

### Evidence Labels
- **`[VERIFIED]`** — Confirmed directly from upstream source code, exact commit SHA, Kconfig/Makefile, AOSP/LineageOS tree, official Android docs, or PR diff read in this session.
- **`[ESTIMATE]`** — Quantitative calculation or range anchored to verified specs/source structures, pending measurement on the actual phone.
- **`[ASSUMPTION]`** — Working hypothesis requiring on-device or build-time confirmation.
- **`[UNKNOWN]`** — Cannot be established without read-only phone logs or a test build.

---

## Executive Audit Summary

This independent audit re-verifies the core claims of `research/ANDROID-GO-FOUNDATION.md` (Phase 2) against upstream AOSP, LineageOS, Qualcomm/Linux `4.4` kernel source, and the PR #3 baseline script. **It uncovers significant technical corrections that Phase 2 missed or misstated:**

1. **Android 10 `lmkd.c` (`android-10.0.0_r41`) contains concrete traps Phase 2 did not flag `[VERIFIED]`:**
   - Enabling `CONFIG_MEMCG=y` **without** `CONFIG_MEMCG_SWAP=y` causes `memory.memsw.usage_in_bytes` reads to fail and jump straight to `goto do_kill;`, bypassing pressure hysteresis.
   - Disabling `CONFIG_ANDROID_LOW_MEMORY_KILLER` without `/dev/memcg/memory.pressure_level` causes `lmkd` (marked `critical` in `lmkd.rc`) to exit `-1` → **bootloop**.
   - In `low_ram_device == true` mode, Android 10 `lmkd.c` **ignores** `use_minfree_levels`'s computed `min_score_adj` and **never updates `last_kill_tm`**, effectively breaking `kill_timeout_ms` cooldown rate-limiting!
2. **Qualcomm's `init.qcom.post_boot.sh` & `lowmemorykiller.c` mismatch `[VERIFIED]`:** Neither `lineage-17.1` nor `lineage-18.1` `drivers/staging/android/lowmemorykiller.c` defines an `enable_lmk` module parameter (only `enable_adaptive_lmk` exists). On `18.1`, setting `ro.config.low_ram=true` triggers an unconditional block (removing `17.1`'s `$MemTotal <= 1048576` guard) whose `echo 0 > enable_lmk` silently fails, leaving in-kernel LMK active while disabling ALMK, process reclaim, and `core_ctl`.
3. **Phase 2 understated the kernel, Wi-Fi driver, and security-patch gap between `17.1` and `18.1` `[VERIFIED]`:**
   - `lineage-17.1` kernel (`b36049da71`) stopped **`2020-12-13`** (`4.4.247`, `qcacld-3.0` tag `LA.UM.7.2.r1-09400-sdm660.0` from `2020-11-15`), **~14 months older** than `lineage-18.1` (`2e69f2ae55`, `2022-02-09`, `4.4.302`, `qcacld-3.0` `LA.UM.7.2.c25-04700-sdm660.0` from `2022-02-04`).
   - `LineageOS/android_build` `PLATFORM_SECURITY_PATCH` is **`2023-02-05`** on `lineage-17.1` (Phase 2 mistakenly wrote `~Apr 2022`) and **`2024-02-05`** on `lineage-18.1`.
   - `twolip` `lineage-17.1` `proprietary-files.txt` **does** ship `vendor/lib/vndk/libbinder.so` (SHA-1 `094d7023...`), which `18.1` removed (`bc8f421edf`). And `sdm660-common` `17.1` **already** depends on `wayne` and `jason` (Phase 2 listed them only under `18.1`).
   - Conversely, `17.1` `BoardConfigCommon.mk` **does** explicitly define `BOARD_KERNEL_TAGS_OFFSET := 0x01E00000` and `BOARD_RAMDISK_OFFSET := 0x02000000` (Phase 2 mistakenly marked boot/ramdisk offsets `[UNKNOWN]`).
4. **Internal RAM budget inconsistencies in Phase 2 `[VERIFIED]`:** Executive Summary quoted `~820–1,150 MiB` idle OS RAM and `~1.5–1.6 GiB` headroom, contradicting Section 5.3's own `680–930 MiB` (A10) / `740–1,040 MiB` (A11) and `1,438 MiB` (`1.40 GiB`) `ctx=4096` headroom, while omitting telephony-ON (`full_base_telephony.mk`), ZRAM compressed pool RAM, `MEMCG` metadata (`~9–12 MiB`), and `llama.cpp` binary/thread-stack/allocator overhead. Section 3 below replaces it with an audited, internally consistent Low/Mid/High budget.
5. **Critical shell-quoting bug in PR #3 `tools/capture-device-baseline.sh` `[VERIFIED]`:** Five `capture ... sh -c "..."` calls will fail or hang on Android because `adb shell` flattens `argv` without re-quoting before invoking the device shell. Plus the repo has **no `.gitignore`**, risking accidental commits of unredacted `device-baselines/` logs containing serial numbers and installed package lists.
6. **Decision & Phase 3 Readiness:**
   - **Android 10 (`lineage-17.1`, custom Go-compat low-RAM) remains Candidate #1 *provisionally*** — with a **narrower margin** than Phase 2 claimed. There is **no hard technical blocker** forcing an immediate reversal to Android 11, though `18.1`'s newer `4.4.302` / `qcacld-3.0` / `libbinder.so` fix makes it a serious promotion trigger during bring-up.
   - **Ready to move to Phase 3 (ROM build)?** **NO — not yet.** Fix PR #3's quoting bug + `.gitignore`, run Phase 2.5 read-only baseline capture on the physical phone, and verify lawful access to all 5 proprietary blob donor sources (`tulip` + `jasmine V11.0.17.0` + `V11.0.8.0` + `wayne` + `jason`) before starting any ROM build.

---

## 1. Android 10 Memory Management Audit (`lmkd`, `vmpressure`, `MEMCG`)

### 1.1 Android 10 Userspace `lmkd` Behavior on Linux 4.4 `[VERIFIED]`

Audited directly against `aosp-mirror/platform_system_core` tag `android-10.0.0_r41`:
- **`lmkd/lmkd.c` (lines 1968–1989):**
  1. Checks `has_inkernel_module = !access("/sys/module/lowmemorykiller/parameters/minfree", W_OK)`.
  2. Sets `use_inkernel_interface = has_inkernel_module`. Because `tulip_defconfig` (`lineage-17.1` and `18.1`) sets `CONFIG_ANDROID_LOW_MEMORY_KILLER=y`, **stock LineageOS `17.1` never runs userspace `lmkd` kill logic** — `lmkd` only writes `minfree`/`adj` to sysfs for the in-kernel driver!
  3. Only if `/sys/module/lowmemorykiller/parameters/minfree` is **absent/unwritable** (i.e., `CONFIG_ANDROID_LOW_MEMORY_KILLER=n`) does `lmkd` try `init_psi_monitors()` (gated by `ro.lmk.use_psi`, default `true`), and if that returns `false`, falls back to:
     ```c
     if (!use_psi_monitors &&
         (!init_mp_common(VMPRESS_LEVEL_LOW) ||
          !init_mp_common(VMPRESS_LEVEL_MEDIUM) ||
          !init_mp_common(VMPRESS_LEVEL_CRITICAL))) {
         ALOGE("Kernel does not support memory pressure events or in-kernel low memory killer");
         return -1;
     }
     ```
- **Bootloop trap `[VERIFIED]`:** `lmkd/lmkd.rc` marks `service lmkd /system/bin/lmkd` as **`critical`**. If `CONFIG_ANDROID_LOW_MEMORY_KILLER=n` is shipped without working `/dev/memcg/memory.pressure_level` + `/dev/memcg/cgroup.event_control`, `init()` returns `-1` repeatedly and Android reboots into recovery/bootloader.
- **`vmpressure` fallback without PSI and `pidfd` `[VERIFIED]`:** **Yes, Android 10 `lmkd.c` works cleanly without PSI and without `pidfd`.** There is **no `pidfd` code** in `android-10.0.0_r41` `lmkd.c`; `kill_one_process()` (line 1430) calls `kill(pid, SIGKILL)` directly, and `init_mp_common()` (lines 1859–1918) uses standard `eventfd()` + `cgroup.event_control` + `memory.pressure_level` + `epoll_ctl()`.
- **Three subtle `android-10.0.0_r41` `lmkd.c` edge cases Phase 2 missed `[VERIFIED]`:**
  1. **`MEMCG` without `MEMCG_SWAP` bypasses pressure hysteresis (lines 1711–1718):**
     ```c
     if ((mem_usage = get_memory_usage(&mem_usage_file_data)) < 0) goto do_kill;
     if ((memsw_usage = get_memory_usage(&memsw_usage_file_data)) < 0) goto do_kill;
     ```
     If `CONFIG_MEMCG=y` is enabled **without** `CONFIG_MEMCG_SWAP=y` (or if `swapaccount=0` is set), reading `/dev/memcg/memory.memsw.usage_in_bytes` fails and **unconditionally jumps to `do_kill:`**, skipping `upgrade_pressure`, `downgrade_pressure`, and swap-starvation checks!
  2. **`low_ram_device` ignores `use_minfree_levels` score AND breaks `kill_timeout_ms` (lines 1747–1785):**
     - When `ro.config.low_ram=true`, `lmkd` executes `find_and_kill_process(level_oomadj[level])` directly — ignoring `min_score_adj` computed under `use_minfree_levels=true` AND ignoring `low_pressure_mem.max_nr_free_pages`!
     - `last_kill_tm = curr_tm;` sits exclusively inside the `else` (`!low_ram_device`) branch (line 1785). Thus `last_kill_tm` stays `{0, 0}` when `low_ram_device=true`, making the `kill_timeout_ms` cooldown guard (line 1646) ineffective!
  3. **`per_app_memcg` follows `ro.config.low_ram` (lines 2113–2114):**
     `per_app_memcg = property_get_bool("ro.config.per_app_memcg", low_ram_device);` — enabling `ro.config.low_ram=true` turns on per-app memory cgroup accounting (`/dev/memcg/apps/`) automatically, adding small cgroup overhead and requiring matching `init` setup. (Note: `ro.config.per_app_memcg=false` can disable it independently if undesired.)
  - *(Note: line 1721 computes `(mem_usage * 100) / memsw_usage` — safe only while `memsw_usage > 0`.)*

### 1.2 Exact Kernel & Init Prerequisites for Userspace `lmkd` (`vmpressure`) `[VERIFIED]`

Verified from `LineageOS/android_kernel_xiaomi_sdm660` (`lineage-17.1`, `init/Kconfig`, `arch/arm64/configs/tulip_defconfig`, `include/linux/mm_types.h`) and AOSP `android-10.0.0_r41` (`libprocessgroup/profiles/cgroups.json`, `rootdir/init.rc`):

| Prerequisite | Status in `tulip_defconfig` / Tree (`17.1`) | Required Action / Note |
|---|---|---|
| `CONFIG_CGROUPS=y` | `[VERIFIED]` Present | Already enabled. |
| `CONFIG_SWAP=y` | `[VERIFIED]` Default `y` in `init/Kconfig:224` (`depends on MMU && BLOCK`) | Confirm in live `/proc/config.gz`. |
| `CONFIG_MEMCG=y` | `[VERIFIED]` **Absent** | Must enable (`select PAGE_COUNTER`, `select EVENTFD`). |
| `CONFIG_MEMCG_SWAP=y` | `[VERIFIED]` **Absent** | Must enable (`depends on MEMCG && SWAP`) so `memory.memsw.usage_in_bytes` exists. |
| `CONFIG_MEMCG_SWAP_ENABLED=y` | `[VERIFIED]` Default `y` (`depends on MEMCG_SWAP`, `init/Kconfig:1098`) | Enabled automatically unless `swapaccount=0` is on cmdline. |
| `CONFIG_ANDROID_LOW_MEMORY_KILLER=n` | `[VERIFIED]` Currently **`=y`** | Must disable for userspace `lmkd` to take over killing. |
| `/dev/memcg` mount & perms | `[VERIFIED]` `cgroups.json` declares `"Controller": "memory", "Path": "/dev/memcg", "Mode": "0700", "UID": "root", "GID": "system"`; `init.rc:28-33` sets `memory.pressure_level`, `apps/`, `system/` | Verify `sepolicy` allows `lmkd` read/write to `/dev/memcg/*` and `cgroup.event_control` at boot on `tulip`! |
| Legacy path quirk | `[VERIFIED]` `sdm660-common` `init.qcom.rc:57` writes `/sys/fs/cgroup/memory/bg/memory.swappiness 140` | Path mismatch vs `/dev/memcg/` (likely no-op unless mounted there); clean up or ignore if testing `MEMCG`. |

### 1.3 Can `CONFIG_MEMCG` & `CONFIG_MEMCG_SWAP` Realistically Be Enabled on `tulip` `4.4`?
- **Technical feasibility: `[ESTIMATE]` High (compile-time & upstream-supported on Linux 4.4)** — unlike PSI/`pidfd`, `memcg` and `memcg_swap` are native, mainline Linux `4.4` subsystems (no backport required!).
- **Memory overhead `[ESTIMATE]` (grounded in `include/linux/mm_types.h:192-194`):**
  - `struct mem_cgroup *mem_cgroup;` adds **8 B per `struct page`** (~939,520 pages for `3,670 MiB` → **`~7.2 MiB`**).
  - `swap_cgroup` map adds **2 B per 4 KiB swap page** (2 GiB ZRAM = `524,288` pages → **`1.0 MiB`**).
  - Cgroup structures & per-CPU counters add **`~1–4 MiB`**. Total kernel overhead ≈ **`~9–12 MiB`**.
- **Runtime risk `[ASSUMPTION]` Moderate (untested on `tulip`):** Enabling `MEMCG` slightly changes page reclaim/accounting paths on Qualcomm's heavily modified `msm-4.4` kernel, and `ro.config.low_ram=true` + `lmkd.c`'s `last_kill_tm` omission can cause aggressive rapid back-to-back kills under pressure. Also verify `init.qcom.post_boot.sh` does not fight `lmkd`!
- **Note on `init.qcom.post_boot.sh` & `lowmemorykiller.c` `[VERIFIED]`:**
  - `drivers/staging/android/lowmemorykiller.c` on **both** `17.1` and `18.1` exposes `enable_adaptive_lmk` and `vmpressure_file_min`, **NOT `enable_lmk`**.
  - `17.1` `init.qcom.post_boot.sh:461` gates the Go block (`echo 0 > enable_lmk`, `enable_adaptive_lmk`, `enable_process_reclaim`, `disable_core_ctl`) behind `if [ $MemTotal -le 1048576 ] && [ "$low_ram" == "true" ]` — so on 4 GB `tulip`, **it never fires**!
  - `17.1` `init.qcom.post_boot.sh:346-347` computes ZRAM size as **`2 GiB`** using **`bc`** (`((3757524 / 1048576) + 1) * 1024^3 / 2`, default `bc` `scale=0` → `4 / 2 = 2 GiB`). Verify `bc` exists on the target build!
  - `18.1` `init.qcom.post_boot.sh:347-368` fixes `bc` using shell `let`, zeroes `SLAB_STORE_USER` on `zs_handle`/`zspage` (good ZRAM memory fix!), **and removes `$MemTotal -le 1048576`** at line 471 — meaning `ro.config.low_ram=true` on 4 GB `tulip` runs `enable_adaptive_lmk=0`, `enable_process_reclaim=0`, `disable_core_ctl`, and a failing `echo 0 > enable_lmk`!
- **Stability & maintainability verdict:**
  - **Most maintainable baseline (Stage A):** Keep stock `CONFIG_ANDROID_LOW_MEMORY_KILLER=y` (zero kernel diff, proven on LineageOS `17.1`/`18.1`), pair with tuned `minfree`/`adj` and **strict application-level admission control** in the Novamp orchestrator (1 heavyweight model at a time).
  - **Optional experiment (Stage B):** Test `CONFIG_MEMCG=y` + `CONFIG_MEMCG_SWAP=y` + `CONFIG_ANDROID_LOW_MEMORY_KILLER=n` **together** (never `MEMCG=y` without `MEMCG_SWAP=y`!), and consider `ro.config.low_ram=true` **only with** either `ro.lmk.kill_timeout_ms` backport/fix or confirming `ro.config.low_ram=false` + manual package stripping avoids `lmkd.c`'s `low_ram_device` `last_kill_tm` bug!

---

## 2. Independent Verification: Android 10 (`lineage-17.1`) vs Android 11 (`lineage-18.1`)

| Dimension | Android 10 (`lineage-17.1`) `[VERIFIED]` | Android 11 (`lineage-18.1`) `[VERIFIED]` | Better / Nuance |
|---|---|---|---|
| **Device tree tip & dates** | `twolip` `a3bd1bdd89f66571f6872aac23f726ca86e747f3` (`2020-05-21`); `sdm660-common` `618ca9102fd2ecb0f8078857dbd838736355720e` (author `2020-11-11`, commit `2021-01-05`) | `twolip` `a9d206175232593e8e3646938cebc3dac70908a9` (author `2021-02-11`, commit **`2021-10-11`**); `sdm660-common` `985b95d82172bc2b363ee3beec97669a2eba2a8b` (author `2021-02-11`, commit **`2021-10-11`**) | **18.1** (~9 months newer tree maintenance) |
| **Device-tree differences** | `BoardConfigCommon.mk` sets explicit `BOARD_KERNEL_TAGS_OFFSET := 0x01E00000`, `BOARD_RAMDISK_OFFSET := 0x02000000`, `DEXPREOPT_GENERATE_APEX_IMAGE := true`, `WITH_DEXPREOPT_BOOT_IMG_AND_SYSTEM_SERVER_ONLY := true`, `BOARD_SEPOLICY_DIRS`; `twolip/device.mk:76` uses `inherit-product-if-exists` for vendor mk; `manifest.xml` v1.0 (`target-level="3"`); cmdline includes `console=ttyMSM0` / `earlycon`. | Drops explicit tags/ramdisk offsets & `DEXPREOPT_GENERATE_APEX_IMAGE`; migrates to `BOARD_VENDOR_SEPOLICY_DIRS`; adds `BOARD_HAVE_IR := true`, `TARGET_SCREEN_DENSITY := 440`; `twolip/device.mk:80` **hard-requires** `twolip-vendor.mk`; `manifest.xml` v2.0 `<fqname>` (`target-level="3"`); drops serial console cmdline. | **Tie / trade-off**: `17.1` explicitly preserves boot offsets & APEX dexpreopt; `18.1` cleans up IR/sepolicy/manifest v2.0. |
| **Kernel branch, version & date** | `b36049da719928cadda6f06f7f128c1e93f2df05` (**`2020-12-13`**), Linux **`4.4.247`** | `2e69f2ae550dcfbde1ffb6daa11492762b122191` (**`2022-02-09`**), Linux **`4.4.302`** | **18.1** (+55 LTS point releases, **+14 months** newer!) |
| **Wi-Fi driver (`qcacld-3.0`)** | `84b7bb459e` (`2020-11-15`) — tag **`LA.UM.7.2.r1-09400-sdm660.0`** | `5626e6fca8` (`2022-02-04`) — tag **`LA.UM.7.2.c25-04700-sdm660.0`** (after `c26-02900`, `c26-04600`) | **18.1** (**+14.5 months** newer CAF Wi-Fi stack — matters for 24/7 LAN stability!) |
| **`tulip_defconfig` memory/fs options** | Identical for `LOW_MEMORY_KILLER=y`, `ZRAM=y`, `ZSMALLOC=y`, `CRYPTO_LZ4=y`, `CGROUPS=y`, `QTAGUID=y`, `SDCARD_FS=y`, `FUSE_FS=y`, `IKCONFIG_PROC=y`; missing `MEMCG`, `MEMCG_SWAP`, `PSI`, `BPF`, `pidfd`. | Identical. | **Tie** |
| **Vendor library compatibility** | `sdm660-common` pins **`jasmine V11.0.17.0.QDIMIXM`** + **`wayne V11.0.3.0.PDCCNXM`** (Mlipay) + **`jason V12.0.1.0.PCHCNXM`** (Soter). `twolip` pins `tulip V10.3.6.0.PEKMIXM` camera + `jasmine V11.0.8.0` `cnss-daemon` + **`vendor/lib/vndk/libbinder.so` (`094d7023...`)**. | `sdm660-common` bumps `jasmine` to **`V11.0.28.0.QDIMIXM`** (+ same `wayne`/`jason`); `twolip` **removes `vendor/lib/vndk/libbinder.so`** (`bc8f421edf`, *"gives issues under certain circumstances"*), adds Nokia **`PL2_sprout` `sensors.ssc.so`** (`c743a157b3`), `sdm660-common` removes `vndk-ext` (`5e8c44fc67`). | **18.1** (cleaner VNDK/binder; `17.1` needs 1 fewer donor — no Nokia `PL2_sprout`!). |
| **`init.qcom.post_boot.sh`** | Uses `bc` (fragile if absent); gates `low_ram` block on `$MemTotal <= 1048576` (inactive on 4 GB `tulip`). | Replaces `bc` with `let`; disables ZRAM `SLAB_STORE_USER`; **drops `$MemTotal` guard** (hits broken `enable_lmk` write & disables ALMK/PPR/`core_ctl` if `low_ram=true`). | **Mixed** (`18.1` better ZRAM script, `17.1` avoids unwanted `core_ctl`/PPR disable). |
| **Go configuration availability** | `aosp` `go_defaults_common.prop` **identical** to A11 (`r41` == `r32`, verified byte-for-byte). LineageOS `17.1` has **no** `common_*_go_phone.mk`. | Same `go_defaults_common.prop`, **plus** `go_defaults_common.mk` adds `TARGET_VNDK_USE_CORE_VARIANT := true` & `com.android.tethering.inprocess`. LineageOS `18.1` adds `common_mini_go_phone.mk` (`PRODUCT_TYPE := go` swaps `TrebuchetQuickStep` → `TrebuchetQuickStepGo` in `common_mobile.mk:29`). | **18.1 slight edge** (`TARGET_VNDK_USE_CORE_VARIANT` saves RAM/storage; launcher swap is minor if stripped). |
| **Scoped Storage & FUSE** | No mandatory FUSE-over-SDCardFS; `requestLegacyExternalStorage="true"` opt-out works for API 29 target. | Mandatory MediaProvider FUSE-over-SDCardFS on shared storage (random I/O up to 2× slower per AOSP docs), **bypassed** in `/data/data/<pkg>` & `Android/data/<pkg>`. | **10 edge** (simpler I/O path, though avoidable on 11). |
| **`lmkd` architecture on 4.4** | Clean `vmpressure` fallback, zero `pidfd`; **caveat:** `last_kill_tm` bug under `low_ram_device=true`. | Probes `pidfd_open` (`ENOSYS` → `false`) & falls back to `vmpressure`; loses headline PSI/thrashing strategy. | **10 slight edge** (simpler, matches 4.4 era). |
| **Security patch level (`LineageOS/android_build`)** | **`PLATFORM_SECURITY_PATCH := 2023-02-05`** (`vendor_lineage` tooling still updated `2026-04-19`, e.g., `repopick` fix — **not** OS security patches!). | **`PLATFORM_SECURITY_PATCH := 2024-02-05`** (1 full year newer; `vendor_lineage` tooling likewise `2026-04-19`). | **18.1** (+12 months SPL; both are EOL for internet-facing use — LAN-only!). |

### Should We Reverse the Current Android 10 Preference?
- **No — not on current evidence, *but keep the decision strictly provisional*.**
- **Why NOT reverse blindly to 11:** Neither `18.1`'s newer SPL nor `4.4.302` proves `17.1` fails on `tulip` (`17.1` shipped officially for >1 year, avoids FUSE-over-SDCardFS, preserves explicit `BoardConfigCommon.mk` boot offsets, avoids Nokia `PL2_sprout` donor extraction, avoids `18.1`'s `low_ram=true` `post_boot.sh` trap, and retains identical `go_defaults_common.prop`).
- **Critical honesty note:** Phase 2 made `17.1` sound slightly fresher than it is (`~Apr 2022` vs actual `2020-12-13` kernel and `2020-05-21` `twolip` tip). The **real** reason to watch `18.1` closely is **`qcacld-3.0` (`c25-04700` vs `r1-09400`) + Linux `4.4.302` + `libbinder.so` removal** — concrete stability differences, not "newer is better."

---

## 3. RAM Budget Audit (`research/ANDROID-GO-FOUNDATION.md`)

### 3.1 Specific Errors & Inconsistencies Found in Phase 2

| Location in `ANDROID-GO-FOUNDATION.md` | Finding | Severity |
|---|---|---|
| Exec Summary item 6 vs Sections 5.3, 5.4, 7.1 | **Direct contradiction:** Exec Summary states `~820–1,150 MiB` idle OS RAM; Sections 5.3/5.4/7.1 state `610–820` (A9), `680–930` (A10), `740–1,040` (A11). | **High** |
| Exec Summary item 6 vs Section 5.3 | **Math/range drift:** Exec Summary claims `~1.5–1.6 GiB headroom` for `ctx=2048–4096`; Section 5.3 gives `1,438 MiB` (**`1.404 GiB`**) for `ctx=4096` and `1,554 MiB` (`1.518 GiB`) only for `ctx=2048`. | **Medium** |
| Section 5.1 (`426.5 MiB` HW-reserved) | Grounded in a **Linux `4.19`** community log (`3,757,524 kB`), **not** `tulip` `4.4`. `sdm660` `4.4` ION/carveout pools can differ (DTS reserved-memory was not verified — checked `sdm660.dtsi` had no inline `reserved-memory` block; likely in an included `*-memory.dtsi` or populated by bootloader!). Budget must treat `MemTotal` as a **range (`3,586–3,756 MiB`)**, not a single fixed `3,670 MiB`! | **Medium** |
| Section 5.3 (`Bg Services` vs `full_base_telephony.mk`) | `lineage_twolip.mk` inherits `full_base_telephony.mk`, yet Section 5.3 models **telephony/IMS OFF** in every row (burying `+80–150 MiB` in a footnote). Must show **telephony ON vs OFF** explicitly! | **Medium** |
| Section 5.3 (missing buckets) | Omits **(a) ZRAM compressed pool RAM** (idle pages compressed into RAM consume real physical RAM — not 0!), **(b) `CONFIG_MEMCG` + `MEMCG_SWAP` kernel overhead** (`~9–12 MiB` if Stage B enabled), and **(c) `llama.cpp` executable/shared-lib/thread-stack/allocator overhead** (`~40–80 MiB`, separate from KV cache + compute graph buffer). | **Medium** |
| Section 5.2 (KV cache math) | **Re-verified `[VERIFIED]`:** `Qwen2.5-1.5B` & `Math-1.5B` (`28` layers, `2` KV heads, `head_dim=128`): FP16 = `28,672 B/tok` → `ctx=2048`: **`56.00 MiB`**, `ctx=4096`: **`112.00 MiB`**; Q8_0 = `15,232 B/tok` → `ctx=4096`: **`59.50 MiB`**; Q4_0 = `8,064 B/tok` → `ctx=4096`: **`31.50 MiB`**. Model weights `Q4_K_M` `0.986 GB` = **`940.3 MiB`**. **Phase 2 math here is accurate.** | OK |
| Section 5.3 (`PaddleOCR` & PDF) | Single point estimate (`22 + 180 + 250 = 452 MiB`) hides huge variance across backends (`Paddle-Lite` C++ `.nb` vs `ONNX Runtime 1.21.1` + `OpenCV 4.5.3` + bitmap decode of high-DPI scanned textbook pages!). Needs explicit Low/Mid/High range. | **Low–Med** |
| Section 5.3 (`2× 1.5B` anti-pattern) | Used `464 MiB` for `rt+kv` (apparently `2 × (56+180)` = `472 MiB`, slight 8 MiB arithmetic typo!). Corrected below. | **Low** |

### 3.2 Corrected, Internally Consistent 4 GB RAM Budget (Low / Mid / High, All `[ESTIMATE]`)

**Physical LPDDR4X = `4,096 MiB`:**
- **Conservative `MemTotal`:** `4,096 - 510 = 3,586 MiB` (`3.502 GiB`)
- **Baseline anchor `MemTotal` (community `4.19` log):** `4,096 - 426 = 3,670 MiB` (`3.584 GiB`)
- **Optimistic `MemTotal`:** `4,096 - 340 = 3,756 MiB` (`3.668 GiB`)
- *(Note: If Stage B `CONFIG_MEMCG=y` + `MEMCG_SWAP=y` is enabled, subtract an additional `~9–12 MiB` from usable margin.)*

**Every row below sums strictly (`Total = OS/FW + Bg + ZRAM pool + AI srv + Weights + RT/KV/ovhd + Tmp doc/OCR`).** Margin range = `[MemTotal_low - Used_high .. MemTotal_high - Used_low]`, plus `Baseline - Mid` for apples-to-apples comparison:

| Scenario | OS/FW | Bg Svc | ZRAM Pool | AI Srv / FTS5 | Model Weights | `llama`/RT + KV + Buf | Tmp Doc / OCR | **Total Used (Lo / Mid / Hi MiB)** | **Margin: Base−Mid `[Lo..Hi]` MiB** |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Idle OS-only: **A9 Go-compat** (tel OFF) | `420/490/570` | `160/200/260` | `20/40/80` | `0` | `0` | `0` | `0` | `600 / 730 / 910` | `2,940` `[2,676..3,156]` |
| Idle OS-only: **A10 Go-compat** (tel OFF) | `470/560/660` | `180/230/290` | `25/50/90` | `0` | `0` | `0` | `0` | `675 / 840 / 1,040` | `2,830` `[2,546..3,081]` |
| Idle OS-only: **A10 Go-compat** (tel/IMS **ON**) | `470/560/660` | `260/330/430` | `30/60/100` | `0` | `0` | `0` | `0` | `760 / 950 / 1,190` | `2,720` `[2,396..2,996]` |
| Idle OS-only: **A11 Go-compat** (tel OFF) | `510/620/740` | `200/260/330` | `30/60/100` | `0` | `0` | `0` | `0` | `740 / 940 / 1,170` | `2,730` `[2,416..3,016]` |
| Idle OS-only: **A11 Go-compat** (tel/IMS **ON**) | `510/620/740` | `280/360/470` | `35/70/110` | `0` | `0` | `0` | `0` | `825 / 1,050 / 1,320` | `2,620` `[2,266..2,931]` |
| Idle + AI Server (**A10**, tel OFF) | `470/560/660` | `180/230/290` | `25/50/90` | `80/130/180` | `0` | `0` | `0` | `755 / 970 / 1,220` | `2,700` `[2,366..3,001]` |
| **A10 + 1× 1.5B `Q4_K_M`, `ctx=2048` FP16** (tel OFF) | `470/560/660` | `180/230/290` | `25/50/90` | `80/130/180` | `940` | `236/296/376` | `0` | `1,931 / 2,206 / 2,536` | **`1,464` `[1,050..1,825]`** |
| **A10 + 1× 1.5B `Q4_K_M`, `ctx=4096` FP16** (tel OFF) | `470/560/660` | `180/230/290` | `25/50/90` | `80/130/180` | `940` | `312/382/472` | `0` | `2,007 / 2,292 / 2,632` | **`1,378` `[954..1,749]`** |
| **A10 + 1× 1.5B `Q4_K_M`, `ctx=4096` FP16** (tel **ON**) | `470/560/660` | `260/330/430` | `30/60/100` | `80/130/180` | `940` | `312/382/472` | `0` | `2,092 / 2,402 / 2,782` | **`1,268` `[804..1,664]`** |
| **A11 + 1× 1.5B `Q4_K_M`, `ctx=4096` Q8_0** (tel OFF) | `510/620/740` | `200/260/330` | `30/60/100` | `80/130/180` | `940` | `260/330/420` | `0` | `2,020 / 2,340 / 2,710` | **`1,330` `[876..1,736]`** |
| **A10 + `PaddleOCR` mobile C++** (LLM OFF, tel OFF) | `470/560/660` | `180/230/290` | `25/50/90` | `80/130/180` | `6/22/32` | `80/160/260` | `100/200/350` | `941 / 1,352 / 1,862` | **`2,318` `[1,724..2,815]`** |
| **A10 + `SmolVLM-500M` `Q4_K_M`+`mmproj` F16** (LLM OFF) | `470/560/660` | `180/230/290` | `25/50/90` | `80/130/180` | `457` | `220/350/500` | `100/200/320` | `1,532 / 1,977 / 2,497` | **`1,693` `[1,089..2,224]`** |
| **A10 + 1.5B `ctx=4096` + UNGATED PDF/OCR** | `470/560/660` | `180/230/290` | `25/50/90` | `80/130/180` | `940` | `312/382/472` | `250/450/700` | `2,257 / 2,742 / 3,332` | **`928` `[254..1,499]` (TIGHT!)** |
| **ANTI-PATTERN: A10 + 2× 1.5B `Q4_K_M`, `ctx=2048`** | `470/560/660` | `180/230/290` | `25/50/90` | `80/130/180` | `1,880` | `472/592/752` | `0` | `3,107 / 3,442 / 3,852` | **`228` `[-266..649]` (UNSAFE!)** |

*(`RT/KV/ovhd` = `llama.cpp` bin/libs/thread-stacks/allocator `40/60/80 MiB` + exact KV [`56` for 2K FP16, `112` for 4K FP16, `60` for 4K Q8_0] + compute graph/prompt batch buffer [`140/180/240` for 2K, `160/210/280` for 4K]; `mmap` weight pages counted at full `940 MiB` because evicting hot weight pages causes severe eMMC re-fault stalls!)*

**Verdict on 1.5B `Q4_K_M` at `ctx=2048–4096`:** **Yes — safe sequentially** (even under conservative worst-case bounds, `ctx=4096` retains **`954 MiB`** headroom tel-OFF / **`804 MiB`** tel-ON). **2× 1.5B concurrent is NOT safe** (can go **`-266 MiB` negative** → immediate OOM/thrash/LMK kills!). **PDF/OCR ingestion must be serialized** with LLM inference (ungated overlap drops conservative margin to `254 MiB`).

---

## 4. Build Dependency Readiness (Android 10 `lineage-17.1` Target)

### 4.1 Exact Source Repositories & Pinned Revisions `[VERIFIED]`

| Component | Repository | Branch | Verified Tip SHA (Committer Date) | Build Target Path |
|---|---|---|---|---|
| **Device tree** | `LineageOS/android_device_xiaomi_twolip` | `lineage-17.1` | `a3bd1bdd89f66571f6872aac23f726ca86e747f3` (`2020-05-21`) | `device/xiaomi/twolip` |
| **Common tree** | `LineageOS/android_device_xiaomi_sdm660-common` | `lineage-17.1` | `618ca9102fd2ecb0f8078857dbd838736355720e` (`2021-01-05`) | `device/xiaomi/sdm660-common` |
| **Kernel** | `LineageOS/android_kernel_xiaomi_sdm660` | `lineage-17.1` | `b36049da719928cadda6f06f7f128c1e93f2df05` (`2020-12-13`, `4.4.247`) | `kernel/xiaomi/sdm660` |
| **LineageOS vendor/build** | `LineageOS/android_vendor_lineage` | `lineage-17.1` | `e85694867b50377d7cfc82edd7417dde0b5ac386` (`2026-04-19`) | `vendor/lineage` |
| **ROM manifest** | `LineageOS/android` (`default.xml`) | `lineage-17.1` | *(Pin exact manifest SHA at build time)* `[UNKNOWN]` | `.repo/manifests` |
| **Prebuilt vendor blobs** | `TheMuppets` | `lineage-17.1` | **NOT AVAILABLE** (`proprietary_vendor_xiaomi` HTTP 451 DMCA; per-device repos `lineage-20`+ only) | `vendor/xiaomi/{twolip,sdm660-common}` |

### 4.2 Verified Dependency Chain & Key HAL / Build Requirements
- **`lineage.dependencies` `[VERIFIED]`:**
  - `twolip` → `android_device_xiaomi_sdm660-common` (`device/xiaomi/sdm660-common`)
  - `sdm660-common` → `android_kernel_xiaomi_sdm660` (`kernel/xiaomi/sdm660`)
- **Hard vs soft vendor Makefile includes `[VERIFIED]`:**
  - `sdm660-common/sdm660.mk:484` **hard-requires** `vendor/xiaomi/sdm660-common/sdm660-common-vendor.mk` (`inherit-product`).
  - `twolip/device.mk:76` uses `inherit-product-if-exists` (`twolip-vendor.mk`) — though camera/FP/sensors/Wi-Fi blobs still fail functionally if absent! *(In `18.1`, `device.mk:80` changes this to hard `inherit-product`.)*
- **Host extraction tool dependency `[VERIFIED]`:** `twolip/extract-files.sh` invokes `../../xiaomi/sdm660-common/extract-files.sh` and runs **`patchelf --add-needed libcamera_sdm660_shim.so vendor/lib/hw/camera.sdm660.so`**. `patchelf` must be installed on the build host!
- **SELinux / HAL / Toolchain requirements `[VERIFIED]`:**
  - `BOARD_VNDK_VERSION := current`, `TARGET_KERNEL_CLANG_COMPILE := true`, `BOARD_SEPOLICY_DIRS` (`sepolicy/{vendor,public,private}` + `device/qcom/sepolicy-legacy-um`).
  - `TARGET_ARCH_VARIANT := armv8-a`, `TARGET_CPU_VARIANT := generic`, `TARGET_CPU_VARIANT_RUNTIME := cortex-a73`.
  - Hardware HAL packages built from source/tree (`sdm660.mk`, `twolip/device.mk`): `android.hardware.audio@5.0-impl` / `@2.0-service`, `audio.primary.sdm660`, `audio_amplifier.sdm660`, `android.hardware.bluetooth.audio@2.0-impl`, `libcamera_sdm660_shim`, `libinit_sdm660`, QDCM panel XMLs (3 variants: `boe_ft8719`, `shenchao_nt36672a`, `tianma_nt36672a`).
  - **Missing/external HAL check `[UNKNOWN]`:** Exact `lineage-17.1` `device/qcom/sepolicy-legacy-um` & `hardware/qcom-caf/*` manifest pins are pulled by `LineageOS/android` `lineage-17.1` `default.xml` (not yet synced locally — do not sync until Phase 3!).

### 4.3 Proprietary Blob Donor Sources & Lawful Extraction `[VERIFIED]`

**5 distinct pinned blob sources** are required for `lineage-17.1` (Phase 2 omitted `wayne`/`jason` from the `17.1` column!):
1. **`tulip` (`V10.3.6.0.PEKMIXM`):** Camera (`camera.sdm660.so`, `libmmcamera*`, chromatix, actuators, OIS, firmware), plus audio (`tas2557_uCDSP.bin`, ACDB), FP, sensors, thermal, gatekeeper/keymaster/keystore.
2. **`jasmine` (`V11.0.17.0.QDIMIXM`, Xiaomi Mi A2 — SDM660):** Bulk of `sdm660-common` (ADSP, audio, BT, CNE, DPM, DRM, GPS, graphics/HDR/Vulkan, keymaster, media, perf, QMI, radio/IMS, time, TUI, Widevine, WFD).
3. **`jasmine` (`V11.0.8.0.QDIMIXM`):** `vendor/bin/cnss-daemon` (`a371213a...`) & camera watermark.
4. **`wayne` (`V11.0.3.0.PDCCNXM`):** Mlipay blobs (optional if payments unused, though `sdm660-common-vendor.mk` expects them unless pruned!).
5. **`jason` (`V12.0.1.0.PCHCNXM`):** Soter blobs (same caveat).

*(Note: `18.1` bumps `jasmine` to `V11.0.28.0.QDIMIXM`, removes `vendor/lib/vndk/libbinder.so`, and adds a 6th donor: Nokia `PL2_sprout` `00WW_4_150` for `sensors.ssc.so`!)*

**How to obtain missing blobs lawfully (without downloading/committing copyrighted repos):**
- **From your own Redmi Note 6 Pro (`tulip`):** Boot official/stock MIUI `V10.3.6.0.PEKMIXM` (or extract from an official fastboot/recovery archive you lawfully downloaded directly from Xiaomi for your own device) and run `./extract-files.sh <path-to-unpacked-dump>` locally (`vendor/lineage/build/tools/extract_utils.sh`).
- **For `jasmine` / `wayne` / `jason`:** Extract only on your private build host from official OEM-published firmware archives fetched directly from the vendor's distribution channel (e.g., Xiaomi official ROM downloads for personal interoperability/device bring-up under applicable local law), verifying SHA-1 pins in `proprietary-files.txt`. Alternatively, evaluate whether unused Mlipay/Soter/IMS entries can be cleanly removed from a custom Novamp `proprietary-files.txt` (requires checking `manifest.xml` & `sepolicy` references!).
- **Hard rule:** Keep `vendor/xiaomi/` **strictly local** (outside `Inexra1/0786` Git history, covered by `.gitignore`). Never redistribute extracted proprietary binaries publicly.

---

## 5. PR #3 Phase 2.5 Toolkit Review (`docs/PHASE-2.5-DEVICE-BASELINE.md` & `tools/capture-device-baseline.sh`)

*Inspected read-only via `gh pr diff 3`. **No files in PR #3 were modified, and nothing was executed on the phone.***

### 5.1 Read-Only Safety Check `[VERIFIED]`
- **100% read-only on device.** Commands issued: `adb get-state`, `adb devices -l`, `getprop`, `uname -a`, `cat /proc/*`, `grep ... /proc/zoneinfo`, `df -h`, `ls -l`, `gzip -dc` (piped to host stdout), `dumpsys {meminfo,activity processes,battery,thermalservice}`.
- **No** `setprop`, `settings put`, `mount`, `remount`, `dd`, `su`, `fastboot`, `reboot`, or writes to `/sys` or `/proc`. Safe to run once the quoting bug below is fixed!

### 5.2 **CRITICAL BUG: `adb shell sh -c "..."` Flattening `[VERIFIED]`**
Lines 45, 50–53 of `tools/capture-device-baseline.sh` pass `sh -c "<compound command>"` as **multiple argv items** to `adb shell "$@"`:
- `zoneinfo-summary`: `capture "zoneinfo-summary" sh -c "grep -E '^(Node|  zone|...)' /proc/zoneinfo"`
- `zram-blocks`: `capture "zram-blocks" sh -c "ls -l /sys/block/zram* 2>&1"`
- `zram-sysfs`: `capture "zram-sysfs" sh -c "for d in /sys/block/zram*; do ...; done"`
- `partition-by-name`: `capture "partition-by-name" sh -c "ls -l /dev/block/by-name ... 2>&1"`
- `kernel-config`: `capture "kernel-config" sh -c "if [ -r /proc/config.gz ]; then ...; fi"`

**Why this breaks:** `adb shell` concatenates arguments with spaces **without re-quoting** and passes the flat string to Android's `/system/bin/sh -c`. Consequently, the *inner* `sh -c` receives only the **first whitespace-delimited token** as its command string (e.g., `sh -c for ...` → syntax error; `sh -c grep -E ...` → runs `grep` with no args, hanging on stdin or failing; `sh -c if ...` → syntax error; `sh -c ls -l ...` → runs bare `ls`!).

**Recommended fix (for PR #3 owner, NOT applied here):** Replace `sh -c "..."` with either a single string argument passed directly to `adb shell`, e.g. `capture "zoneinfo-summary" "grep -E '^(Node|  zone|    pages free|    min|    low|    high)' /proc/zoneinfo"`, or pipe scripts via `adb shell sh <<'EOF'` (eliminates double-quoting entirely across all Android versions!). Also guard `adb shell` with `</dev/null` so no subcommand can accidentally consume stdin.

### 5.3 Android 13 / 14 Compatibility Per Command `[ESTIMATE]` (based on AOSP `shell` SELinux & Toybox rules)

| Capture | Works Unrooted on A13/A14? | Notes / Failure Modes |
|---|---|---|
| `getprop`, `uname -a`, `/proc/cpuinfo`, `/proc/meminfo`, `/proc/vmstat`, `df -h`, `dumpsys meminfo`, `dumpsys battery`, `dumpsys activity processes` | **Yes** | Standard unprivileged `shell` reads; `dumpsys activity processes` is verbose (good). |
| `dumpsys thermalservice` | **Yes (A10+)** | Fails with `Can't find service` on Android 9 only. |
| `/proc/swaps`, `/proc/zoneinfo`, `/proc/partitions`, `/proc/mounts` | **Usually / ROM-dependent** | `Permission denied` possible on hardened kernels (`hidepid`/SELinux). Preserving error output (as PR #3 does) is good practice. |
| `/sys/block/zram*/*` & `/dev/block/*/by-name` | **Often partial / denied** | SELinux `shell` domain frequently restricts `block_device` `ls -l` or `mm_stat` on A13/A14 (`Permission denied`). |
| `/proc/config.gz` | **Often absent or denied** | Many A13/A14 ROMs disable `CONFIG_IKCONFIG_PROC` or set `0400` permissions. |

*(Also check: `grep -E` on Toybox supports `|` alternation; `date -Is` works on GNU coreutils hosts, and PR #3 already has `|| date` fallback for macOS!)*

### 5.4 Missing Measurements & Privacy / Redaction Gaps

**Missing read-only captures recommended to add to PR #3:**
1. **`getenforce`** (SELinux Enforcing vs Permissive on current ROM).
2. **Memory/LMK/PSI indicators:** `ls -la /proc/pressure`, `/sys/module/lowmemorykiller/parameters/{minfree,adj,enable_adaptive_lmk,vmpressure_file_min}`, `/proc/sys/vm/{swappiness,page-cluster,vfs_cache_pressure}`.
3. **Native + Java process RSS snapshot:** `ps -A -o PID,PPID,UID,RSS,VSZ,NAME` (`dumpsys activity processes` misses native daemons like `lmkd`, `cnss-daemon`, `surfaceflinger`, `mediaserver`!).
4. **CPU frequencies, governors & raw thermal zones:** `/sys/devices/system/cpu/cpu*/cpufreq/{scaling_governor,scaling_min_freq,scaling_max_freq,cpuinfo_max_freq}` + `/sys/class/thermal/thermal_zone*/{type,temp}`.
5. **Hardware-variant clues (best-effort, non-root):** `getprop | grep -iE 'panel|lcm|fp|fingerprint|board|hw|anti|modem|baseband|product\.name|vendor\.post_boot'` and `/sys/devices/soc0/{soc_id,hw_platform}` (where readable).
6. **Wi-Fi / kernel module snapshot (redacted!):** `lsmod` / `/proc/modules` (driver name/version).
7. **Optional separate bootloader check (documented, not in script):** `fastboot getvar product`, `anti`, `partition-size:{system,vendor,cust,userdata}` to resolve `cust` `831` vs `832 MiB` and confirm ARB state read-only.

**Privacy / Redaction & Git Hygiene Gap (`[VERIFIED]`):**
- **No `.gitignore` exists in `Inexra1/0786`!** Running PR #3 creates `device-baselines/tulip-<timestamp>/` **inside the repository root**. A careless `git add .` would commit sensitive device data permanently!
- Files containing sensitive identifiers:
  - `README.txt` (`adb devices -l` → **USB serial number**, transport ID).
  - `build-properties.txt` (`getprop` → **`ro.serialno`, `ro.boot.serialno`, carrier/operator/MCC-MNC, build/user hostnames, sometimes MAC/IMEI-adjacent props**).
  - `dumpsys-meminfo.txt` & `activity-processes.txt` → **complete list of installed personal apps, package names, and running services**.
  - `mounts.txt` / `disk-free.txt` → **microSD filesystem UUIDs / volume IDs**.
- **Action before running PR #3:** Add `device-baselines/` (and `vendor/`!) to `.gitignore`, and redact serial numbers, MACs, UUIDs, and unrelated personal package names before pasting logs into GitHub issues or chat!

---

## 6. Critical Corrections Ledger (Referencing `research/ANDROID-GO-FOUNDATION.md`)

| Original Section | Original Claim / Gap | Verified Correction | Severity |
|---|---|---|---|
| **Exec Summary #6** | `~820–1,150 MiB` idle OS; `~1.5–1.6 GiB` headroom for `ctx=2048–4096` | Contradicts Sec 5.3 (`680–930` / `740–1,040` and `1,438 MiB = 1.40 GiB` @ `4096`). Use Section 3.2 corrected Low/Mid/High table. | **High** |
| **Sec 3.3 / 3.4 / 7.3** | Stage B `MEMCG`+`MEMCG_SWAP`+`LMK=n` presented without `lmkd.c` bugs / bootloop trap | Add: `MEMCG=y` without `MEMCG_SWAP=y` bypasses hysteresis (`goto do_kill`); missing `/dev/memcg` + `LMK=n` causes `critical` `lmkd` bootloop; `low_ram_device=true` breaks `kill_timeout_ms` (`last_kill_tm` bug) & ignores `use_minfree_levels` score! | **High** |
| **Sec 2.2** | `17.1` kernel date & `qcacld-3.0` tag omitted; `17.1` SPL listed `~Apr 2022` in Sec 7.1 | `17.1` kernel is `b36049da71` (`2020-12-13`, `LA.UM.7.2.r1-09400-sdm660.0`), **~14 mos older** than `18.1` (`2e69f2ae55`, `2022-02-09`, `LA.UM.7.2.c25-04700-sdm660.0`). `PLATFORM_SECURITY_PATCH` is **`2023-02-05`** (`17.1`) vs **`2024-02-05`** (`18.1`). | **High** |
| **Sec 2.2 / 7.4** | Listed `wayne`/`jason` only under `18.1`; implied `17.1` needed only `tulip`+`jasmine` | `sdm660-common` `17.1` `proprietary-files.txt` **also** pulls `wayne V11.0.3.0.PDCCNXM` & `jason V12.0.1.0.PCHCNXM`. Also `twolip/extract-files.sh` needs **`patchelf`**! | **Medium** |
| **Sec 2.2 / 7.4** | Marked boot/ramdisk/tags offsets `[UNKNOWN]` | `sdm660-common` `17.1` `BoardConfigCommon.mk` **explicitly** sets `BOARD_KERNEL_BASE := 0x00000000`, `PAGESIZE := 4096`, `TAGS_OFFSET := 0x01E00000`, `RAMDISK_OFFSET := 0x02000000`. | **Medium** |
| **Sec 2.1** | `PRODUCT_TYPE := go` described generically as identifier without checking consumers | Verified in `android_vendor_lineage` `18.1` `config/common_mobile.mk:29`: swaps `TrebuchetQuickStep` → `TrebuchetQuickStepGo` + `PRODUCT_DEXPREOPT_SPEED_APPS`. | **Low** |
| **Sec 3.1 / 3.7** | Omitted `init.qcom.post_boot.sh` & `lowmemorykiller.c` `enable_lmk` findings | `enable_lmk` does not exist in either kernel; `17.1` uses `bc` & gates `low_ram` block on `<=1 GiB`; `18.1` uses `let`, disables `SLAB_STORE_USER`, and drops `<=1 GiB` guard! | **Medium** |
| **Sec 5.3** | Omitted telephony-ON rows, ZRAM pool RAM, `MEMCG` overhead, `llama.cpp` bin/stack ovhd, OCR variance; `2×1.5B` `464` vs `472` | Corrected in Section 3.2 of this audit. | **Medium** |
| **Sec 7.6** | Said Phase 2.5 baseline capture was ready immediately | PR #3 script has the **`adb shell sh -c "..."` flattening bug** and repo lacks `.gitignore` — fix PR #3 **before** running it! | **High** |

*(Phase 2 findings confirmed accurate by independent re-check: `tulip_defconfig` flags, `ro.config.low_ram` disabled features, no `pidfd`/PSI/eBPF backports justified on `4.4`, `go_defaults_common.prop` / `PRODUCT_DISABLE_SCUDO` `filter eng` quirk, `twolip` `lineage_twolip.mk` → `common_full_phone.mk`, `libbinder.so` removal in `18.1`, `Qwen2.5-1.5B` KV cache math, Kryo 260 ARMv8.0-A / no `dotprod`/`fp16`, SQLite omitting FTS5 on API 28–30, no Phantom Process Killer before Android 12, `TheMuppets` HTTP 451.)*

---

## 7. Final Decision, Remaining Blockers & Prioritized Next-Phase Plan

### 7.1 Final Android Recommendation
- **Primary candidate (#1, provisional):** **Android 10 (API 29) — custom Go-compatible low-RAM configuration on `LineageOS` `twolip` `lineage-17.1`**.
  - Keeps lowest OS/storage/runtime friction on Linux `4.4` (no Scoped Storage / FUSE-over-SDCardFS, no `pidfd`/PSI-first `lmkd` expectations, explicit boot offsets, 1 fewer donor than `18.1`, ~60–100 MiB lower estimated idle OS RAM, no Phantom Process Killer).
- **Close challenger (#2 — ready to swap):** **Android 11 (API 30) — custom Go-compatible low-RAM configuration on `lineage-18.1`**.
- **Promote Android 11 to #1 if ANY of these triggers fire:**
  1. `lineage-17.1` hits `vendor/lib/vndk/libbinder.so` crashes (removed in `18.1` `bc8f421edf`).
  2. `lineage-17.1`'s older `qcacld-3.0` (`r1-09400`, Nov 2020) shows Wi-Fi drops/resets in 24 h soak testing (test `18.1`'s `c25-04700`, Feb 2022!).
  3. Built-in wireless debugging, `2024-02-05` SPL, or `TARGET_VNDK_USE_CORE_VARIANT := true` outweigh the modest RAM/FUSE deltas.
  4. `lineage-17.1` `lmkd` `low_ram_device` `last_kill_tm` bug causes rapid kill loops during Stage B testing (unless patched or `low_ram=false` is used).

### 7.2 Remaining Blockers Before Phase 3 (ROM Construction)
**Is the project ready to move toward Phase 3 right now?** **NO — close, but 4 concrete gates remain:**
1. **PR #3 fix & `.gitignore`:** Fix the `adb shell sh -c "..."` flattening bug + add missing captures + add `device-baselines/` and `vendor/` to `.gitignore`.
2. **Phase 2.5 read-only baseline logs from the actual phone:** Confirm real `MemTotal`, `MemAvailable`, `/proc/cpuinfo` flags (verify zero `asimddp`/`asimdhp`!), live `/proc/config.gz`, current firmware/ARB (`anti`), partition sizes (`cust` 831 vs 832 MiB), and panel/touch/FP variants.
3. **Authorized local donor access:** Confirm lawful access to `tulip V10.3.6.0.PEKMIXM`, `jasmine V11.0.17.0.QDIMIXM`, `jasmine V11.0.8.0.QDIMIXM`, `wayne V11.0.3.0.PDCCNXM`, and `jason V12.0.1.0.PCHCNXM` (or verify safe pruning of unused Mlipay/Soter blobs).
4. **Build host & recovery readiness:** Linux build host (16–32 GB+ RAM, ~250–300 GB free disk, `patchelf` installed), verified working recovery + full user backup before any future flash!

### 7.3 Prioritized Next-Phase Plan
1. **Immediate (PR #3 owner):** Patch `tools/capture-device-baseline.sh` quoting bug, add Section 5.4 captures, add `.gitignore` (`device-baselines/`, `vendor/`), test script dry-run.
2. **Phase 2.5 (User, read-only):** Run fixed capture script twice (settled T+10m and T+20m idle, screen-off), redact serials/package lists, review logs together. Optionally capture read-only `fastboot getvar`.
3. **Phase 3A (Clean bring-up, no custom tuning yet):** Sync pinned `lineage-17.1` manifest, extract blobs locally (`patchelf` ready), build vanilla GApps-free `lineage_twolip` (Stage A kernel: stock `CONFIG_ANDROID_LOW_MEMORY_KILLER=y`), verify boot, SELinux enforcing, Wi-Fi, eMMC, microSD, battery telemetry.
4. **Phase 3B (Low-RAM & memory tuning A/B):** Strip unused APKs/telephony/statsd, compare `ro.config.low_ram=true` vs `false`, `InProcessNetworkStack`, ART settings, ZRAM LZ4 size (also check `bc` presence & `zs_handle/zspage` `store_user=0`!), and optional Stage B (`CONFIG_MEMCG=y` + `CONFIG_MEMCG_SWAP=y` + `LMK=n`, carefully monitoring `last_kill_tm`/rapid kills!).
5. **Phase 4 (AI runtime & soak):** Cross-compile `llama.cpp` (`armv8-a`, `-DANDROID_PLATFORM=android-28`), benchmark `Qwen2.5-1.5B`, `Math-1.5B`, native C++ `Paddle-Lite`/`ncnn` OCR, experimental `SmolVLM-500M`, bundled SQLite+FTS5; run 20-cycle swap soak + 24 h 2-client Wi-Fi soak; promote `lineage-18.1` if any trigger in Section 7.1 fires.

---

## 8. Verified Primary Sources, Commits & Files

| Source | Exact Ref / Commit / File | Verified Fact |
|---|---|---|
| [`aosp-mirror/platform_system_core`](https://github.com/aosp-mirror/platform_system_core) | `android-10.0.0_r41` — `lmkd/lmkd.c`, `lmkd/lmkd.rc`, `lmkd/README.md`, `libprocessgroup/profiles/cgroups.json`, `rootdir/init.rc` | `vmpressure` fallback, no `pidfd`, `memsw_usage` `goto do_kill`, `low_ram_device` `last_kill_tm` & `use_minfree_levels` bugs, `critical` service, `/dev/memcg` mount |
| [`aosp-mirror/platform_build`](https://github.com/aosp-mirror/platform_build) | `android-10.0.0_r41` & `android-11.0.0_r32` — `target/board/go_defaults_common.prop` | Byte-for-byte identical Go props (`r41` == `r32`) |
| [`LineageOS/android_build`](https://github.com/LineageOS/android_build) | `lineage-17.1`, `lineage-18.1` — `core/version_defaults.mk` | `PLATFORM_SECURITY_PATCH`: `2023-02-05` (`17.1`), `2024-02-05` (`18.1`) |
| [`LineageOS/android_device_xiaomi_twolip`](https://github.com/LineageOS/android_device_xiaomi_twolip) | `lineage-17.1` (`a3bd1bdd89`), `lineage-18.1` (`a9d2061752`, `bc8f421edf`, `c743a157b3`) | `BoardConfig.mk`, `device.mk` (`if-exists` vs hard inherit), `extract-files.sh` (`patchelf`), `proprietary-files.txt` (`libbinder.so` `094d7023...`), `lineage.dependencies`, `configs/manifest.xml` |
| [`LineageOS/android_device_xiaomi_sdm660-common`](https://github.com/LineageOS/android_device_xiaomi_sdm660-common) | `lineage-17.1` (`618ca9102f`), `lineage-18.1` (`985b95d821`) | `BoardConfigCommon.mk` (offsets, sepolicy, APEX), `manifest.xml` v1.0 vs v2.0, `sdm660.mk:484`, `proprietary-files.txt` (`wayne`/`jason` in both!), `init.qcom.rc:57`, `init.qcom.post_boot.sh` (`bc`/`let`, `<=1 GiB` guard, `SLAB_STORE_USER`), `extract-files.sh` |
| [`LineageOS/android_kernel_xiaomi_sdm660`](https://github.com/LineageOS/android_kernel_xiaomi_sdm660) | `lineage-17.1` (`b36049da71`, `4.4.247`), `lineage-18.1` (`2e69f2ae55`, `4.4.302`) | `tulip_defconfig`, `init/Kconfig` (`MEMCG`, `MEMCG_SWAP`, `MEMCG_SWAP_ENABLED`, `SWAP`), `include/linux/mm_types.h:192-194`, `drivers/staging/android/lowmemorykiller.c` (no `enable_lmk`!), `qcacld-3.0` tags (`84b7bb459e` `LA.UM.7.2.r1-09400` vs `5626e6fca8` `LA.UM.7.2.c25-04700`) |
| [`LineageOS/android_vendor_lineage`](https://github.com/LineageOS/android_vendor_lineage) | `lineage-17.1` (`e85694867b`), `lineage-18.1` (`9acedc7d0e`) | `config/common_mobile.mk:29` (`PRODUCT_TYPE := go` → `TrebuchetQuickStepGo`), `2026-04-19` tooling commits |
| `Inexra1/0786` PR #3 (`chatgpt/phase-2-5-device-baseline`) | `docs/PHASE-2.5-DEVICE-BASELINE.md`, `tools/capture-device-baseline.sh` | Full diff inspected read-only (quoting bug, missing captures, privacy/`.gitignore` gaps) |
| Community benchmark (referenced for `MemTotal` anchor `[ESTIMATE]`) | [`user-why-red/android_kernel_xiaomi_sdm660_419#37`](https://github.com/user-why-red/android_kernel_xiaomi_sdm660_419/issues/37) | `tulip` `4.19` `MemTotal: 3,757,524 kB` (`3,669.5 MiB`) — **not** `4.4` proof |
