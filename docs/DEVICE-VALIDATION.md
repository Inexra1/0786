# Target Device Validation Plan

## Known target profile

- Device codename: tulip (Xiaomi Redmi Note 6 Pro)
- SoC: Qualcomm Snapdragon 636, ARM64
- RAM: 4 GB
- Advertised internal storage: 64 GB
- Current removable storage: 16 GB microSD
- Provisional first candidate: Android 10 / API 29 using the tulip-specific LineageOS 17.1 device tree and a carefully validated low-RAM configuration.
- Close alternative: Android 11 / API 30 using LineageOS 18.1.
- Android 9 / API 28 remains a fallback candidate.
- No platform is approved for installation until the actual device baseline, vendor inputs, build, and recovery path are verified.

These are planning inputs. Confirm them against the actual device before building or flashing.

## Mandatory discovery before partition or flash changes

- Exact model variant and bootloader state.
- Current partition table, partition sizes, slot arrangement (if any), filesystem types, and dynamic-partition status.
- Current boot, recovery, vendor, firmware, dtbo, and vbmeta arrangement where applicable.
- Exact working device tree and kernel source/config for tulip.
- Treble/VNDK level and vendor interface requirements.
- Current ROM build fingerprint and Android version.
- Available internal storage after accounting for partitions and filesystem overhead.
- microSD filesystem, actual free space, and sustained read/write performance.

Do not allocate a fixed OS storage quota based only on an estimated system image size. Partition payload size and total device storage consumption are not the same thing.

## Vendor donor inputs — research status only

The LineageOS 17.1 `twolip` proprietary-file manifests refer to firmware-derived files from multiple Xiaomi devices. Public archive indexes currently list packages matching the five donor build identifiers below. This establishes that package listings can be found; it does **not** establish that a complete package can still be downloaded, that its checksum passes, or that every required file can be extracted.

| Donor device | Required build identifier | Archive evidence | Validation status |
|---|---|---|---|
| Redmi Note 6 Pro (`tulip`) | `V10.3.6.0.PEKMIXM` | [XM Firmware Updater archive](https://xmfirmwareupdater.com/miui/tulip/stable/V10.3.6.0.PEKMIXM/) | Listing found; local download/hash/extraction not tested |
| Mi A2 (`jasmine`) | `V11.0.17.0.QDIMIXM` | [XM Firmware Updater archive](https://xmfirmwareupdater.com/archive/miui/jasmine/) | Listing found; local download/hash/extraction not tested |
| Mi A2 (`jasmine`) | `V11.0.8.0.QDIMIXM` | [XiaomiROM archive page](https://xiaomirom.com/en/download/mi-a2-jasmine-stable-V11.0.8.0.QDIMIXM/) | Listing found; local download/hash/extraction not tested |
| Mi 6X (`wayne`) | `V11.0.3.0.PDCCNXM` | [XiaomiROM archive page](https://xiaomirom.com/en/download/mi-6x-wayne-stable-V11.0.3.0.PDCCNXM/) | Listing found; local download/hash/extraction not tested |
| Mi Note 3 (`jason`) | `V12.0.1.0.PCHCNXM` | [XiaomiROM archive page](https://xiaomirom.com/en/download/mi-note-3-jason-stable-V12.0.1.0.PCHCNXM/) | Listing found; local download/hash/extraction not tested |

Important distinctions:

- These are donor packages for extracting only the files explicitly listed by the device-tree manifests. They are **not** firmware to flash onto the Redmi Note 6 Pro.
- The two `jasmine` versions are separate manifest inputs; do not substitute one for the other without checking the exact proprietary-file entries and checksums.
- Archive pages report links to Xiaomi-hosted firmware, but archive indexing is not a substitute for validating the actual downloaded file against a published checksum.
- Keep all extracted proprietary files local and out of Git. The repository ignores `vendor/`; do not remove that protection or commit vendor binaries.
- The device extraction scripts require `patchelf` on the Linux build host. Confirm the exact host dependencies against the pinned `extract-files.sh` scripts before starting a build.
- The status remains **not verified locally** until each required package is present, its checksum is checked, and extraction produces the exact expected file set.

## Safe validation sequence

1. Capture and preserve current device information and recoverable backups.
2. Confirm a tested recovery/restore path before changing boot-critical partitions.
3. Build and inspect images without flashing.
4. Verify image architecture, partition fit, signatures/AVB expectations, and vendor compatibility.
5. Boot only through a documented, reversible test procedure.
6. Smoke-test display, touch, storage, Wi-Fi, USB/ADB, audio, camera, sensors, charging, and thermal status.
7. Repeat cold boot and recovery tests.

## Acceptance checklist

- [ ] Device-specific build completes reproducibly.
- [ ] Boot and recovery paths are documented and tested.
- [ ] Display and touch work.
- [ ] Internal and removable storage mount reliably.
- [ ] Wi-Fi and USB/ADB work.
- [ ] Audio, camera, and essential sensors are checked.
- [ ] Charging and thermal reporting work.
- [ ] Idle memory and background process baseline recorded.
- [ ] No unexplained reboot, boot loop, or persistent system error during soak test.

## Important constraints

Android Go is a low-memory configuration, not a guarantee of free RAM. The final available memory depends on kernel, vendor services, graphics, drivers, and enabled system components. All performance decisions must be based on measurements from this device.
