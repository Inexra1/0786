# Returned Device: Baseline and Next Actions

**Status:** The phone has been connected successfully over ADB and an initial read-only hardware/resource baseline was captured on 2026-12-19. See [Device Capability Profile](DEVICE-CAPABILITY-PROFILE.md) for measured results and caveats.

## 1. Current device setup

### ADB-observed

- Manufacturer/model: Xiaomi Redmi Note 6 Pro.
- Product/device: aosp_tulip / tulip.
- Android release/API: 14 / 34.
- CPU architecture/topology: ARM64, eight online cores.
- Kernel: 4.19.306-Pitron-Kernel-gfe7e4d21ee59.
- Physical memory exposed to Linux: 3,761,840 kB (about 3.59 GiB).
- ZRAM swap: about 1.78 GiB, active compression algorithm LZ4.
- Internal storage: MMC flash device, with about 38 GiB available on /data at capture time.
- Magisk root access: confirmed by adb shell su -c id returning UID 0 in Magisk SELinux context.

### User-reported / not independently verified

- Recovery: Project Elixir Recovery.
- Installed ROM branding: unofficial Project Elixir Android 14.
- Magisk and Play Integrity Fix are installed; root access is independently confirmed, but exact module versions have not been inventoried.
- Bootloader: user reports unlocked. Android properties report locked/green, but the user says bootloader properties were spoofed. Do not treat those properties as proof of actual lock state.
- Battery optimisation is secondary; the phone may remain connected to power during development.

Android system/vendor fingerprints retain an Android 9-era Xiaomi fingerprint despite Android release 14 and SDK 34. Treat fingerprints and other Android properties as potentially spoofable metadata. The SoC properties conflict (SDM660) with kernel machine/hardware identification (SDM636); preserve this discrepancy, using SDM636 as the stronger current hardware indication pending device-tree corroboration.

Recovery branding and the installed Android ROM are separate components. Project Elixir Recovery does not require Novamp to use Project Elixir as its eventual base. Do not replace the current recovery or ROM merely to make the branding consistent.

## 2. Immediate objective

The first point-in-time, read-only ADB snapshot is complete. The next device-validation step is a repeatable idle and controlled-workload baseline with documented screen state, foreground apps, charging state, settling period, and repeated memory/thermal samples.

The current Android 14 installation remains a useful comparison baseline. It is not automatically the final Novamp base, and its performance must not be attributed to Android 14 generally without checking the exact build, kernel, vendor image, enabled services and workload. The first profile is a snapshot, not a stress test.

## 3. Host preparation

Use a laptop or desktop running a 64-bit operating system. The host will be used for ADB, source control, Android source builds, and storing logs.

Before provisioning a full Android build environment, record:

- Operating system and version (Windows, Linux, or macOS).
- CPU model and architecture.
- Installed RAM.
- Free SSD/HDD space on the intended source/build drive.
- Whether Linux is already installed, or whether a Linux VM/WSL is being considered.
- Available internet bandwidth/data allowance for a large source checkout.

A full Android ROM build should use a supported native Linux environment or a properly provisioned Linux VM. Do not start a multi-hundred-gigabyte source sync until host capacity is checked. A laptop can still perform ADB capture, Rust tests, documentation work, and small native builds even if it is not large enough for a full ROM build.

## 4. Read-only device discovery

Once USB debugging is enabled and the phone is connected, first confirm that ADB can see it. Approve the computer's debugging prompt only if it is the user's own trusted computer.

The first inspection should record, where exposed:

- Android release, API level, build fingerprint, security patch, and ROM build identifiers.
- Device/product/vendor properties and exact model variant.
- Kernel release and available kernel configuration.
- Partition and mount layout, filesystem types, free storage, and removable storage.
- Total/available memory, process memory summary, swap and ZRAM state.
- CPU core topology, online state, frequencies, and governors.
- LMKD/low-memory settings, memory cgroups, PSI availability, and relevant VM tunables.
- SELinux state, battery status, thermal zones, and charging state.

Use the native Windows CMD helper from the repository root (preferred on the reported Windows 10 laptop):

```cmd
tools\capture-device-baseline.bat
```

You can also run it while your current directory is the `tools` folder:

```cmd
capture-device-baseline.bat
```

The CMD helper requires Android Platform Tools (`adb.exe`) on `PATH` and an authorized USB debugging connection. If ADB is installed at `C:\Android\platform-tools` but is not on PATH, add it for the current CMD window with:

```cmd
set "PATH=%PATH%;C:\Android\platform-tools"
adb version
```

The helper writes timestamped text files under `device-baselines\` on the host. It does not require root or issue phone-side write, flash, partition, or reboot commands. Missing or permission-denied fields remain marked in their output files. Device capture output is ignored by Git by default.

Other platforms can use `bash tools/capture-device-baseline.sh`; Windows PowerShell users can use `powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\capture-device-baseline.ps1`.

Before sharing a capture, review it for device serials, account identifiers, network names, and other private identifiers. Do not commit raw device captures or proprietary vendor files to the repository.

See the curated [Device Capability Profile](DEVICE-CAPABILITY-PROFILE.md) for the captured measurements. It omits the ADB serial and records property/spoofing conflicts and metric limitations.

## 5. What the baseline decides

The captured evidence is being used to:

1. Verify the exact current Android 14 ROM, kernel, vendor, and device variant.
2. Determine which hardware interfaces and partition constraints the eventual build must preserve.
3. Compare the current ROM's idle memory and service footprint against candidate Android 10/11 source bases.
4. Confirm whether the current kernel exposes the memory features assumed by the low-RAM audit.
5. Establish a measured starting point for native inference runtime experiments.
6. Decide whether the laptop is suitable for a full source build or should be limited to development and ADB tasks.

No model size, memory reserve, kernel tuning value, Android version, or ROM base should be approved from estimates alone.

## 6. Safety gates

- Do not unlock again, relock, flash, wipe, repartition, or replace recovery as part of baseline capture.
- Do not run commands that write to block devices or change boot properties.
- Do not extract or publish proprietary firmware files until their provenance and handling are reviewed.
- Preserve the current bootable installation while gathering evidence.
- Before any future installation test, require a verified backup and a documented recovery/restore route.
- Treat battery runtime as a secondary optimisation target for now; prioritise stability, memory safety, and hardware compatibility.

## 7. Current project state

The repository currently contains architecture, platform research, Rust controller/scheduler/orchestrator/runtime policy prototypes, and CI tests. The inference backend remains an interface with mock tests; no real model is loaded and no ROM has been built or booted by this project.

The first physical-device discovery gate has progressed from reported setup to a measured snapshot. The next gate is repeatable baseline measurement and exact device-tree/kernel/vendor compatibility review. This does not remove the requirement to verify a safe restore path before any installation work.
