# Returned Device: Baseline and Next Actions

**Status:** The physical phone has returned from repair. The details below are user-reported and still need read-only verification over ADB.

## 1. Current reported setup

- Device: Xiaomi Redmi Note 6 Pro
- Device codename family: tulip / twolip
- RAM/storage target: 4 GB RAM, 64 GB advertised internal storage
- Recovery: Project Elixir Recovery
- Installed ROM: unofficial Project Elixir, Android 14
- Battery optimisation: secondary project concern; the phone may remain connected to power during development.

Recovery branding and the installed Android ROM are separate components. Project Elixir Recovery does not require Novamp to use Project Elixir as its eventual base. Do not replace the current recovery or ROM merely to make the branding consistent.

## 2. Immediate objective

Capture a reproducible, read-only snapshot of the actual phone before selecting an Android base, changing memory policy, or building a device image.

The current Android 14 installation is a useful comparison baseline. It is not automatically the final Novamp base, and its performance must not be attributed to Android 14 generally without checking the exact build, kernel, vendor image, and enabled services.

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

## 5. What the baseline decides

The captured evidence will be used to:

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

The read-only device capture helper is maintained in the separate Phase 2.5 PR. The device's return from repair changes the next project gate from source-only research to physical-device discovery, but it does not remove the requirement to verify a safe restore path before any installation work.
