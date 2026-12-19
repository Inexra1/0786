# Phase 2.5 — Read-only Device Baseline Capture

## Purpose

Capture a reproducible, read-only snapshot of the actual Redmi Note 6 Pro before any ROM, kernel, firmware, recovery, or partition work. This is a host-side ADB helper: run it on a computer with Android Platform Tools installed while the phone is booted normally and USB debugging is enabled.

**This phase does not require root and must not modify the phone.** The script issues read-only queries and writes the collected output only to the computer running the script.

## Before running

1. Keep the phone on its currently working ROM.
2. Enable Developer options and USB debugging if not already enabled.
3. Connect by USB and accept the computer's debugging authorization prompt.
4. Install Android Platform Tools (adb) on the computer.
5. Do not run this while flashing, updating, or changing recovery/firmware.
6. If a command reports permission denied or a file is unavailable, preserve that result. Do not root the phone or change permissions to obtain it.

### Windows 10 host

The capture script requires Bash. On Windows 10, use Git Bash (not PowerShell or Command Prompt) and make sure `adb.exe` from Android Platform Tools is on the Git Bash `PATH`. Open Git Bash in the repository folder, confirm `adb devices` shows the phone as `device`, then run the command below. Do not proceed if the device is listed as `unauthorized` or `offline`.

Run from the repository root:

```bash
bash tools/capture-device-baseline.sh
```

The script creates a timestamped folder under device-baselines/ on the computer. It does not write to the phone. The build-property capture is allowlisted rather than dumping every property, reducing accidental collection of serial numbers and other identifiers. Review logs before sharing them.

## Captures

- Allowlisted build fingerprint, Android release, SDK, security patch, product/device/board properties (not the full property database).
- Kernel release, architecture and CPU feature flags.
- /proc/meminfo, /proc/vmstat, /proc/swaps, and memory-zone summary.
- ZRAM block and sysfs status where readable.
- Kernel config from /proc/config.gz where enabled, plus SELinux enforcement state.
- Memory PSI, lowmemorykiller parameters, and selected VM tunables where readable.
- CPU scaling governors and read-only thermal-zone metadata/temperatures where exposed.
- Read-only partition symlinks, block-device listing, and mount/space information.
- A point-in-time dumpsys meminfo, process list, and activity-process summary.
- Basic battery/thermal service output and limited hardware identification hints where exposed.

Compound remote-shell captures use an explicitly quoted `sh -c` command so Android's `adb shell` argument flattening does not split the script into unintended arguments. The repository-level `.gitignore` excludes all generated `device-baselines/` captures and any `vendor/` directory. Do not remove these protections when collecting or preparing proprietary blobs.

## Interpretation rules

- MemTotal is the kernel-visible RAM total; it is not the advertised physical RAM.
- MemAvailable is generally more useful than subtracting MemFree from MemTotal.
- Capture at least two baselines: immediately after boot has settled (wait 5–10 minutes with no apps opened), and after another 10 minutes idle. Record whether Wi-Fi is on and whether any user apps were opened.
- dumpsys meminfo is a snapshot, not a long-term average. Do not add every process RSS together without accounting for shared memory.
- ZRAM configured size is not the same as RAM permanently consumed; record both configured size and current usage.
- A missing /proc/config.gz does not prove a kernel option is disabled. It may simply not be exposed.
- Partition symlink names and reported sizes must be interpreted against the device's actual block layout. Do not resize or repartition based on this report.
- Do not infer panel, touch-controller, or fingerprint variants unless the logs explicitly identify them.

## Safety boundary

This script must remain read-only. Do not add commands such as setprop, settings put, mount, remount, dd, fastboot flash, fastboot erase, reboot bootloader, su, or writes under /sys or /proc.

No ROM build or flash is authorized by completion of this capture. The next decision requires human review of the logs and confirmation of a recoverable backup/recovery path.
