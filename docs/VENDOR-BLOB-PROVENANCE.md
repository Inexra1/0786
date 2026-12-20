# Redmi Note 6 Pro Vendor Blob Provenance — Android 10

**Status:** source-manifest audit only. No proprietary blobs have been extracted or committed.
**Target:** Android 10 / LineageOS 17.1, device tree `twolip`, vendor identity `tulip`.

## 1. Why vendor provenance matters

The kernel, Android framework and device tree do not contain all closed-source hardware implementations. The ROM requires a matching set of proprietary firmware, HALs, libraries, configuration and vendor services for camera, graphics, audio, radio, fingerprint, sensors, Wi-Fi, Bluetooth, keymaster and other hardware.

A successful source sync does not supply these files automatically. The device tree's extraction scripts generate local vendor makefiles and copy the required files into `vendor/xiaomi/`. These extracted files are not to be committed to the Novamp repository.

## 2. Exact Android 10 device-tree extraction chain

The audited `device/xiaomi/twolip/extract-files.sh`:

1. Sets `DEVICE=twolip`, `VENDOR=xiaomi`, `DEVICE_COMMON=sdm660-common`, and bring-up year 2019.
2. Invokes the shared `device/xiaomi/sdm660-common/extract-files.sh`.
3. After the common extraction, applies `patchelf --add-needed libcamera_sdm660_shim.so` to the device camera blob at `vendor/xiaomi/twolip/proprietary/vendor/lib/hw/camera.sdm660.so`.

The common extraction script:
- Loads the branch's `vendor/lineage/build/tools/extract_utils.sh`.
- Defaults to `SRC=adb` when no source argument is provided.
- Extracts common, optional FM, device-specific-common (if present), and twolip proprietary file lists.
- Runs the shared setup-makefiles helper.

The shared script defaults to cleaning its generated vendor directory before extraction. Do not use cleanup flags or partial sections casually; understand which generated files are being replaced first.

## 3. Donor provenance encoded in the pinned proprietary lists

The comments in the pinned device-specific `proprietary-files.txt` identify:
- Main camera blob group: Xiaomi tulip firmware `V10.3.6.0.PEKMIXM`.
- Camera watermark components: jasmine `V11.0.8.0.QDIMIXM`.

The pinned shared `sdm660-common/proprietary-files.txt` identifies:
- Common Qualcomm/SDM660 blob baseline: jasmine `V11.0.17.0.QDIMIXM`.

These comments are the device tree's declared provenance, not proof that an arbitrary archive or installed vendor partition matches those releases. Before extraction, obtain an authorized firmware package for the required source and verify its package identity and checksums. The exact source files must match the list's expected paths and, where supplied, SHA-1 hashes.

## 4. Important warning about the currently installed phone

The currently reported phone installation is an unofficial Android 14 ROM. The Android 10 extraction helper defaults to pulling files from the connected device through ADB. **Do not run the helper with its default ADB source against the Android 14 installation and assume the result is compatible.**

The Android 10 tree requests a mixed, explicitly commented donor set. First establish the correct local donor firmware source and extraction procedure. Keep the current working phone installation unchanged. No ROM installation, wipe, repartition, recovery change or vendor replacement is part of this phase.

## 5. Local donor archive identity record

The repository includes `tools/record-donor-firmware.py`. It records SHA-256 digests and file sizes for three locally supplied archives, using the release labels declared in the pinned source-list comments:

- `--device`: tulip `V10.3.6.0.PEKMIXM`
- `--common`: jasmine `V11.0.17.0.QDIMIXM`
- `--camera-watermark`: jasmine `V11.0.8.0.QDIMIXM`

Example (run from the Novamp checkout on a Linux host with Python 3):

```sh
python3 tools/record-donor-firmware.py \
  --device /path/to/tulip-firmware.zip --device-release V10.3.6.0.PEKMIXM \
  --common /path/to/jasmine-common-firmware.zip --common-release V11.0.17.0.QDIMIXM \
  --camera-watermark /path/to/jasmine-watermark-firmware.zip --camera-watermark-release V11.0.8.0.QDIMIXM \
  --output "$HOME/novamp-donor-record.json"
```

The output is deliberately required to be outside the Git repository. It records archive filenames, sizes, declared release labels and locally calculated SHA-256 digests. It does **not** download or authenticate archives, verify that the labels are truthful, compare against a publisher checksum, inspect archive contents, extract blobs, or establish Android 10 compatibility. Treat a generated record as an inventory only. Independently verify provenance and checksums before extraction. Do not put donor archives or the local record into Git or CI artifacts.
## 6. Required checks after extraction

- [ ] Record exact donor package names, versions and SHA-256 checksums.
- [ ] Verify each donor package is intended for the Redmi Note 6 Pro/tulip or the exact shared donor named in the source list.
- [ ] Extract into the expected local `vendor/xiaomi/twolip` and `vendor/xiaomi/sdm660-common` paths.
- [ ] Confirm generated `BoardConfigVendor.mk`, `twolip-vendor.mk`, and `sdm660-common-vendor.mk` exist.
- [ ] Confirm the camera shim fixup completed and its required library is built by the device product.
- [ ] Run the source tree's proprietary-file verification where available; resolve missing or hash-mismatched entries rather than silently skipping them.
- [ ] Keep all proprietary blobs and firmware archives out of Git and CI artifacts.
- [ ] Re-run the product configuration and inspect the build's missing-dependency output.

## 7. Current truth

The proprietary file lists and extraction scripts were source-audited at the pinned revisions. No donor firmware archive has been verified, no extraction has been performed, and no vendor makefiles or blobs are present as validated Novamp build inputs. The currently installed Android 14 ROM is not accepted as the Android 10 donor source.
