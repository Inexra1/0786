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

A further read-only capture returned:

- `ro.crypto.state=unsupported`.
- `ro.crypto.type` is absent.
- `ro.crypto.volume.filenames_mode=aes-256-cts`.
- `/data` is mounted from `/dev/block/mmcblk0p64` as ext4.
- `sm list-volumes all` reported private and emulated volumes as mounted.
- The by-name partition list contains standalone `boot` and `recovery` entries and no visible `boot_a`/`boot_b` or `recovery_a`/`recovery_b` entries.
- `bootctl get-number-slots` was unavailable (`bootctl: inaccessible or not found`).

### Interpretation and limitations

Android's AOSP FBE validation guidance says a device using FBE should report `ro.crypto.state=encrypted` and `ro.crypto.type=file`. The current capture does not meet that reported-property check. The filename-encryption-mode property by itself is not proof that internal userdata is encrypted; on devices launched with Android 10 or lower, related properties can also describe adoptable-storage filename encryption.

Therefore, internal /data encryption is **not verified** and is a compatibility/security issue to investigate before choosing or replacing recovery. This output alone does not prove user data is stored in plaintext: properties may be changed by the ROM or modules, and the actual fstab/vold/fscrypt configuration has not yet been inspected. Do not test this by formatting data, removing credentials, or flashing another recovery.

The standalone boot/recovery names suggest a traditional non-A/B layout, but the unavailable `bootctl` result means the slot layout should be recorded as likely non-A/B, not independently confirmed.

### Required next read-only inspection

Inspect the active fstab entries for `fileencryption`, `metadata_encryption`, `encryptable` or `forceencrypt` flags, and inspect `dumpsys vold` / `dumpsys mount` for the active volume and key state. Also test the existing recovery's data visibility/decryption without selecting any wipe, format, install or partition operation. Keep the current recovery until a verified backup and restore path exists.


### Follow-up check: fstab search and vold diagnostic

- A root grep for `fileencryption`, `metadata_encryption`, `encryptable` and `forceencrypt` under the initially guessed fstab paths returned no matching output.
- `adb shell su -c "dumpsys vold"` returned `vold is happy!`. This is the generic vold dump response, not a report of the userdata encryption state.
- AOSP's documented FBE configuration is expressed through the userdata fstab `fileencryption=` flag; metadata encryption uses `keydirectory=` (and optional `metadata_encryption=`). The active fstab file has not yet been located, so encryption remains unresolved.
- Next: locate the actual fstab files under vendor/odm/system/product/first-stage ramdisk and inspect only the userdata line. Do not modify fstab or userdata.
