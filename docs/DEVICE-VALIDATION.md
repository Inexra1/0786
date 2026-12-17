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
