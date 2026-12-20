# Novamp Device Capability Profile — First ADB Baseline

**Capture date:** 2026-12-19  
**Status:** Initial read-only ADB baseline collected from the user's Redmi Note 6 Pro. Values are point-in-time observations, not stress-test results.  
**Device:** Xiaomi Redmi Note 6 Pro, product `aosp_tulip`, device `tulip`.

This profile records the actual outputs supplied from the attached CMD/ADB captures. It is intentionally conservative where ROM properties conflict, a value's units are unclear, or the shell did not expose a metric.

## 1. Device and software identity

| Field | Observed value | Interpretation |
|---|---|---|
| Manufacturer | Xiaomi | Reported by Android |
| Model | Redmi Note 6 Pro | Reported by Android |
| Product/device | `aosp_tulip` / `tulip` | Matches the target device codename |
| Board/platform | `sdm660` | Android properties report this value |
| Hardware | `qcom` | Qualcomm platform |
| SoC model property | `SDM660` | Conflicts with the machine/hardware identification below |
| SoC manufacturer | Qualcomm | Reported by Android |
| SoC machine | `SDM636` | Kernel sysfs identification |
| Hardware line in `/proc/cpuinfo` | `Qualcomm Technologies, Inc SDM636` | Kernel reports SDM636 |
| SoC ID | `345` | Raw sysfs value; retain as an identifier |
| CPU ABI | `arm64-v8a` | 64-bit ARM userspace |
| CPU topology | 8 present and online cores (0–7) | Four lower-frequency and four higher-frequency cores |
| Android release / SDK | 14 / 34 | Consistent Android 14 indicators |
| System and vendor SDK | 34 / 34 | Both reported as API 34 |
| First API level | 27 | Device first-launch API property |
| Build ID | `AP1A.240405.002.A1` | Reported build identifier |
| Incremental | `2402` | Reported incremental identifier |
| Build date | 2024-04-25 20:44:18 UTC | Reported build timestamp |
| Android security patch property | 2024-04-05 | Old patch level; investigate before any security claim |
| Kernel | `4.19.306-Pitron-Kernel-gfe7e4d21ee59` | ARM64, PREEMPT, build dated 2024-04-25 |
| Build type | `user` | Android build property |

### Identity and spoofing caveats

- The Android system, vendor and boot-image fingerprints all report `xiaomi/tulip/tulip:9/PKQ1.180904.001/V10.3.2.0.PEKMIXM:user/release-keys`, despite Android release 14 and SDK 34. The user reports using Magisk and Play Integrity Fix, and says bootloader properties were spoofed. Treat fingerprints and spoofable properties as ROM-reported metadata, not hardware attestation.
- The user reports that the bootloader is unlocked. The properties `ro.boot.flash.locked=1`, `ro.boot.verifiedbootstate=green`, and `ro.boot.vbmeta.device_state=locked` conflict with that report and are not accepted as independent proof of lock state.
- `ro.soc.model` and `ro.board.platform` say SDM660, whereas `/sys/devices/soc0/machine` and the kernel `Hardware` line say SDM636. For target-hardware planning, SDM636 is the stronger current identification, but preserve this property mismatch in future compatibility work. Do not silently replace the recorded outputs with a single assumed value.
- The kernel command line and bootconfig were not readable from the unprivileged shell. The bootconfig path was absent. No conclusion is drawn from those missing reads.

## 2. CPU topology and frequency envelope

All eight cores were present and online.

| CPU group | Cores | Reported maximum frequency | Available frequency steps |
|---|---:|---:|---|
| Lower-frequency cluster | 0–3 | 1,612,800 kHz (1.6128 GHz) | 633600, 902400, 1113600, 1401600, 1536000, 1612800 kHz |
| Higher-frequency cluster | 4–7 | 1,804,800 kHz (1.8048 GHz) | 1113600, 1401600, 1747200, 1804800 kHz |

At the time sampled, CPU0 reported governor `schedutil` and CPU4 reported `performance`. These are representative-core observations only; do not assume every per-core policy is identical without checking each policy directory.

The captured current frequencies were 1,612,800 kHz for CPU0 and 1,804,800 kHz for CPU4. These are instantaneous readings, not sustained operating frequencies or a thermal performance guarantee.

## 3. Physical memory and ZRAM

| Metric | Observed value |
|---|---:|
| `MemTotal` | 3,761,840 kB (about 3.59 GiB) |
| `MemAvailable` in first `/proc/meminfo` capture | 942,432 kB |
| Strict `MemFree` in that capture | 110,568 kB |
| Swap capacity | 1,862,484 kB (about 1.78 GiB) |
| Swap used in root capture | 372,328 kB |
| ZRAM block size | 1,907,187,712 bytes |
| Active compression algorithm | `lz4` (shown as `lzo [lz4]`) |
| ZRAM original data size in `mm_stat` | 382,849,024 bytes |
| ZRAM compressed data size | 99,235,686 bytes |
| ZRAM total physical memory used | 104,374,272 bytes |

A separate `dumpsys meminfo` snapshot reported ZRAM using 103,192 kB physical memory for 378,068 kB of swap data. The snapshots are close but not identical because the device was running and values change over time.

The device has Android's `lmkd` service running. Memory pressure totals were readable as root:
- Memory PSI, `some`: avg10 0.07, avg60 0.17, avg300 0.10.
- Memory PSI, `full`: avg10 0.02, avg60 0.06, avg300 0.01.
- CPU PSI, `some`: avg10 5.02, avg60 5.60, avg300 6.07.
- I/O PSI, `some`: avg10 0.38, avg60 0.41, avg300 0.34.
- I/O PSI, `full`: avg10 0.18, avg60 0.29, avg300 0.18.

These are sampled PSI averages from one capture, not benchmark scores. Do not infer sustained headroom from them.

ZRAM and swap are already enabled on the current ROM. Novamp should initially observe and respect this existing configuration; no ZRAM resize, algorithm change, swap tuning or write to sysfs is approved by this baseline.

## 4. Storage

| Field | Observed value |
|---|---|
| Main physical block device | `mmcblk0` |
| Device name | `DA4064` |
| Device type | `MMC` |
| Rotational flag | `0` |
| Active scheduler | `bfq` (reported as `mq-deadline kyber [bfq] none`) |
| Read-ahead | 128 kB |
| Data filesystem mount | `/data` on `/dev/block/mmcblk0p64` |
| Data mount capacity at capture | 50 GiB displayed by `df -h` |
| Data used / available | 12 GiB / 38 GiB |

The storage is flash-based MMC, not a rotational disk. The `DA4064` string is recorded as reported; this capture does not establish the full commercial component identity, performance class or endurance.

The `/proc/partitions` output showed the physical `mmcblk0`, partitions through `mmcblk0p64`, and device-mapper volumes. Do not repartition or write to any of these devices during development.

## 5. Thermal sensors

The kernel exposed thermal zones 0–36. Most temperature-style values appear to use millidegrees Celsius, but this profile does not normalize sensors whose units or semantics are unclear.

Selected temperature-style readings at capture:

| Sensor label | Raw value | Approximate interpretation |
|---|---:|---:|
| `pm660-tz` | 37000 | 37.0 °C |
| `pm660l-tz` | 37000 | 37.0 °C |
| `xo-therm-adc` | 24374 | 24.374 °C if millidegrees |
| `msm-therm-adc` | 25197 | 25.197 °C if millidegrees |
| `cpu-1-3-usr` | 30800 | 30.8 °C if millidegrees |
| `gpu-usr` | 27900 | 27.9 °C if millidegrees |
| `camera-usr` | 28200 | 28.2 °C if millidegrees |
| `battery` | 24000 | 24.0 °C |
| `bms` | 24000 | 24.0 °C |
| `soc` | 58 | Units/scale unclear; preserve raw value only |

Several zones such as `ibat-high`, `ibat-vhigh`, `vbat_adc`, `vbat_low`, and `vbat_too_low` are threshold/voltage/current-related labels, not ordinary temperature readings. `backlight_therm` returned no value. Do not treat every thermal-zone number as a temperature.

The Android thermal service separately reported status 0 at its capture time, but its thermal HAL reported `HAL Ready: false`. Thermal service status 0 is only a point-in-time status and does not establish behavior under sustained load.

## 6. Root, USB and boot metadata

- ADB device enumeration succeeded for the phone as `b92a183e`; this serial is intentionally not repeated here.
- `adb shell su -c id` returned UID 0 and Magisk SELinux context `u:r:magisk:s0`; root access through Magisk is confirmed.
- The user reports Magisk and Play Integrity Fix are installed.
- The user reports the bootloader is unlocked and that an app was used to spoof bootloader properties. Treat the Android boot properties above as potentially spoofed.
- The phone was USB-powered during the battery-service capture; reported battery level was 59%, voltage 3904 mV and temperature 24.0 °C.

## 7. Novamp engineering implications

These are design constraints/inferences from the baseline, not completed implementation:

1. Keep one heavy model resident at most; serialize model loads and use a bounded request queue.
2. Make model admission depend on live `MemAvailable`, process/runtime footprint, context/KV cache estimate, and a safety reserve. Swap capacity must not be counted as equivalent to RAM.
3. Read the existing ZRAM/PSI/LMKD state rather than changing kernel memory settings at startup.
4. Make memory probes permission-aware and degrade gracefully when root is unavailable. The app/runtime must not require Magisk for ordinary operation.
5. Use asynchronous inference with cooperative cancellation and explicit unload/switch behavior.
6. Collect thermal telemetry through supported framework interfaces where possible; kernel thermal sysfs is device-specific and should be an optional diagnostic adapter, not a hard runtime dependency.
7. Keep document storage under user data and protect it from model-cache cleanup.
8. Validate the exact device tree, kernel, vendor compatibility and restore route before any ROM build/install experiment.

## 8. What this baseline does not establish

- It is not a sustained CPU/GPU, thermal or storage benchmark.
- It does not prove a particular local model will fit or run acceptably.
- It does not prove camera modes, cellular, Wi-Fi, Bluetooth, sensors or other device features work correctly on a prospective Novamp build.
- It does not independently establish bootloader lock state or verified-boot integrity.
- It does not identify the exact eMMC vendor/model from `DA4064` alone.
- It does not verify the provenance/licensing of the current ROM's vendor files.
- It does not mean Novamp has been built, flashed or booted. No phone partitions or settings were changed by these read-only captures.

**Next validation gate:** create a reproducible idle and controlled-workload baseline (screen state, foreground apps, charging state, settling period, repeated memory/thermal samples), then map the exact twolip device tree, kernel and vendor requirements for candidate Android bases. Keep the current bootable installation intact.


## 9. Data encryption and partition layout follow-up

The active-looking vendor fstab was found at `/vendor/etc/fstab.qcom`. It declares two alternative internal userdata entries (F2FS and ext4). Neither entry contains a `fileencryption=` flag. Neither contains a metadata-encryption `keydirectory=` flag. Neither has a `metadata_encryption=` option. The only `encryptable=userdata` token in the file is on the vold-managed removable-card entry (`sdcard1`), not on internal `/data`.

The observed active mount is:

```
/dev/block/mmcblk0p64 /data ext4 ... 0 0
```

This is consistent with the ext4 userdata alternative in the fstab and is mounted directly from the physical userdata partition in the supplied `/proc/mounts` output.

Related read-only observations:

- `ro.crypto.state=unsupported`.
- `ro.crypto.type` is absent.
- `ro.crypto.volume.filenames_mode=aes-256-cts`.
- `sm list-volumes all` reported private and emulated volumes as mounted.
- `dumpsys vold` returned only the generic response `vold is happy!`, which is not an encryption-state report.
- A root grep of initially guessed fstab paths returned no result; the active fstab search later found `/vendor/etc/fstab.qcom`.
- Standalone `boot` and `recovery` entries and the absence of visible A/B-suffixed partition names suggest a traditional non-A/B layout. `bootctl get-number-slots` was unavailable, so this remains a likely inference rather than a verified boot-slot result.

### Encryption interpretation

AOSP documents that internal FBE is enabled by adding `fileencryption=...` to the userdata fstab entry. Metadata encryption is enabled using `keydirectory=...` in the userdata fstab entry; `metadata_encryption=...` selects the algorithm/options but does not itself enable metadata encryption. See [AOSP File-based encryption](https://source.android.com/docs/security/features/encryption/file-based) and [AOSP Metadata encryption](https://source.android.com/docs/security/features/encryption/metadata).

Given the supplied userdata fstab entries, the current ROM's internal `/data` configuration appears **not to enable standard Android FBE or metadata encryption**. The reported `ro.crypto.volume.filenames_mode=aes-256-cts` is not evidence of internal userdata encryption: AOSP documents this property for adoptable storage on devices launched with Android 10 or lower, which is relevant to this device's reported first API level 27. The fstab's `encryptable=userdata` token is attached to the removable `sdcard1` volume only.

This is a strong configuration finding, but it is not a forensic examination of the contents of the userdata partition. Do not describe the user's data as conclusively plaintext until the active vold/fscrypt state is checked. For Novamp AI's platform requirements, however, internal FBE and metadata encryption must be treated as **not configured in the supplied current-ROM fstab** and as a blocking security requirement to design and validate for the eventual platform.

### Recovery and data-safety decision

Do not flash TWRP or another recovery, and do not format/wipe userdata to investigate this. Keep the current recovery and current Android installation intact. Before any recovery replacement or ROM installation, require a separately verified backup of user files and a documented restore route. Recovery data-decryption compatibility must be tested against the actual encryption scheme; recovery branding or a device download listing alone does not prove compatibility.

### Remaining read-only verification

If more confirmation is needed, inspect the active `dumpsys mount` / `dumpsys vold` state and available fscrypt policy/status interfaces without reading or copying key material. The recovery's version and ability to access the existing data should be checked without selecting wipe, format, install, or partition operations.



### Follow-up: fstab discovery evidence

- `ro.boot.hardware.platform` returned an empty value.
- Searching `/vendor/etc/init`, `/odm/etc/init`, and `/system/etc/init` for literal `fstab.qcom` or `mount_all` references returned no output.
- The previously observed `ro.hardware=qcom` is set, and the only fstab found by the targeted filesystem search was `/vendor/etc/fstab.qcom`.
- AOSP init documentation says that when no explicit fstab argument is supplied, init scans for the boot-fstab-suffix, hardware, or hardware-platform fstab under `/odm/etc`, `/vendor/etc`, or `/`. Thus `/vendor/etc/fstab.qcom` is the likely automatically discovered file on this ROM, although the exact boot-time selection has not been directly logged or independently proven.
- The no-output grep does not disprove fstab use: a file can be automatically discovered by init without a literal reference in the searched init scripts.
- Internal `/data` encryption remains not configured in the supplied likely-active fstab. Treat this as a security compatibility issue for the current ROM and a platform requirement to address in Novamp. The device reports first API level 27; AOSP's rule that internal metadata encryption is mandatory applies to devices launching with Android 11 or later, so do not misstate that launch-time requirement as automatically applying to this Android 8.1-era device. FBE has been supported since Android 7. Evaluate FBE and metadata encryption for Novamp as explicit security design requirements with hardware, key-management, and recovery compatibility validation.



## 10. Android 10 / Havoc OS validation environment — 2026-12-20

The user has now installed Havoc OS based on Android 10 on the Redmi Note 6 Pro and supplied a fresh read-only ADB capture. This supersedes the earlier Android 14 / API 34 software identity for the current test environment. Earlier Android 14 measurements remain historical and must not be mixed with this snapshot.

| Field | Current observation |
|---|---|
| Android release | 10 |
| SDK/API level | 29 |
| Android model | Redmi Note 6 Pro |
| Device codename | `tulip` |
| CPU ABI | `arm64-v8a` |
| Present CPU cores | `0-7` (8 cores) |
| `MemTotal` | 3,825,684 kB (about 3.65 GiB) |
| `MemFree` | 520,740 kB (about 508.5 MiB) |
| `MemAvailable` | 2,222,660 kB (about 2.12 GiB) |
| `SwapTotal` | 2,097,148 kB (about 2.00 GiB) |
| `SwapFree` | 2,097,148 kB (about 2.00 GiB) |
| `/data` filesystem | `/dev/block/mmcblk0p64` |
| `/data` capacity | 50G as displayed by Android `df -h` |
| `/data` used | 832M |
| `/data` available | 49G |
| `/data` use | 2% |
| ADB | Connected and authorized in the user's CMD capture |

### Interpretation

- Android 10 / API 29 is confirmed by `ro.build.version.sdk=29` and the user-reported Havoc OS installation.
- The fresh `MemAvailable` reading is about 2.12 GiB. This includes reclaimable cache and is a better short-term headroom estimate than `MemFree` alone; it is not a guarantee that an AI model of that size will fit.
- The full 2 GiB swap area was free in this snapshot. Swap is storage-backed compressed/virtual memory and must not be treated as equivalent to physical RAM.
- The 50G `/data` figure is the mounted filesystem size reported by `df`, not the advertised 64 GB device capacity.
- These are one-time idle/unknown-workload readings. No controlled idle baseline, sustained model benchmark, thermal test, battery test, or inference test has yet been run on Havoc OS.

### Next validation gate

Use this Havoc OS Android 10 installation as the first app compatibility target. Collect repeatable baseline samples before model benchmarking, then build/install the Novamp app shell and test the runtime separately. Do not assume the previous Android 14 kernel, ZRAM, encryption, thermal, or partition observations automatically apply to Havoc OS; recapture those properties on the current ROM if they become relevant. No ROM build or Novamp model inference has been completed by this ADB capture.
