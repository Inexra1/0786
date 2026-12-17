# Android 10 / Android 11 Source Tree Audit

**Status:** source-reference audit only; no ROM build, vendor extraction, or device validation has been performed.

## Scope and reproducibility

This audit compares the official LineageOS device and shared-platform repositories for the Redmi Note 6 Pro (`twolip`) on the two candidate branches. The commit IDs below identify the branch snapshots inspected; branch names alone are mutable, so any eventual build manifest must pin exact revisions.

| Component | Android 10 candidate | Android 11 candidate |
|---|---|---|
| Device tree | [android_device_xiaomi_twolip](https://github.com/LineageOS/android_device_xiaomi_twolip/tree/lineage-17.1), `lineage-17.1`, `a3bd1bdd89f66571f6872aac23f726ca86e747f3` | [android_device_xiaomi_twolip](https://github.com/LineageOS/android_device_xiaomi_twolip/tree/lineage-18.1), `lineage-18.1`, `a9d206175232593e8e3646938cebc3dac70908a9` |
| Shared device tree | [android_device_xiaomi_sdm660-common](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/tree/lineage-17.1), `lineage-17.1`, `618ca9102fd2ecb0f8078857dbd838736355720e` | [android_device_xiaomi_sdm660-common](https://github.com/LineageOS/android_device_xiaomi_sdm660-common/tree/lineage-18.1), `lineage-18.1`, `985b95d82172bc2b363ee3beec97669a2eba2a8b` |
| Kernel tree | [android_kernel_xiaomi_sdm660](https://github.com/LineageOS/android_kernel_xiaomi_sdm660/tree/lineage-17.1), `b36049da719928cadda6f06f7f128c1e93f2df05` | [android_kernel_xiaomi_sdm660](https://github.com/LineageOS/android_kernel_xiaomi_sdm660/tree/lineage-18.1), `2e69f2ae550dcfbde1ffb6daa11492762b122191` |

Both device-tree `lineage.dependencies` files reference the shared `android_device_xiaomi_sdm660-common` repository. Both device BoardConfig files select `tulip_defconfig` and the shared tree selects `kernel/xiaomi/sdm660`.

## Build-configuration observations

- Both branches target ARM64 with ARMv8-A architecture settings and use the same kernel repository path.
- Both device trees declare 3 GiB system and 2 GiB vendor image sizes in BoardConfig. These are build configuration values, **not proof** that the actual phone's partition map matches them. The physical baseline must be checked before image generation or any partition-related decision.
- Both shared BoardConfig files describe a 64 MiB boot image and, when the non-A/B condition applies, a 64 MiB recovery image and 256 MiB cache image. Again, these source declarations do not replace device-side partition inspection.
- The Android 10 BoardConfig uses optional includes for some vendor configuration; Android 11 uses mandatory includes. Missing vendor output may therefore surface differently during configuration.

## Proprietary-file manifest differences

The device-specific manifest is not identical between branches:

- Android 10 has 690 lines in `twolip/proprietary-files.txt`; Android 11 has 686.
- Both list camera sources from Redmi Note 6 Pro `V10.3.6.0.PEKMIXM`, camera watermark and Wi-Fi items from Mi A2 `V11.0.8.0.QDIMIXM`.
- Android 11 adds a separate Sensors section with two pinned blobs from the Nokia 6.1 (`PL2_sprout`) Android 10 build fingerprint `QKQ1.190828.002 / 00WW_4_150`. The exact archive/package and extracted files have not been downloaded or validated.

The shared `sdm660-common/proprietary-files.txt` also differs:

- Android 10 has 609 lines; Android 11 has 550.
- Android 10 declares the Mi A2 baseline as `V11.0.17.0.QDIMIXM`.
- Android 11 declares the Mi A2 baseline as `V11.0.28.0.QDIMIXM`.
- Both branches retain separate donor sections for Mi 6X `wayne V11.0.3.0.PDCCNXM` and Mi Note 3 `jason V12.0.1.0.PCHCNXM`.

Archive indexes list the Android 11 Mi A2 `V11.0.28.0.QDIMIXM` package, including recovery and fastboot packages. This is evidence of a public listing only, not local download, checksum, or extraction validation. See [XM Firmware Updater's Mi A2 archive](https://xmfirmwareupdater.com/archive/miui/jasmine/) and [DroidForge's Mi A2 firmware listing](https://droidforge.net/xiaomi/mi-a2-jasmine?lang=en).

The Nokia 6.1 sensor source is explicitly fingerprinted in the Android 11 device manifest. Do not substitute unrelated Nokia builds or assume the two blobs can be sourced from the Redmi phone. Its package availability and exact file extraction remain open validation tasks.

## Extraction-tool differences

- Android 10 shared extraction sources the legacy helper at `vendor/lineage/build/tools/extract_utils.sh`.
- Android 11 shared extraction sources `tools/extract-utils/extract_utils.sh`.
- Both branches apply proprietary blob fixups with `patchelf`. The Android 10 twolip wrapper directly invokes `patchelf --add-needed libcamera_sdm660_shim.so` after the common extraction script. Android 11 expresses the camera shim fixup through the shared extraction helper and `PATCHELF` variable.
- The common extraction scripts also perform branch-specific Qualcomm blob fixups. The build-host dependency and helper-version checks must be pinned to the selected branch; do not copy an extraction script from one branch into the other.

## Decision impact

This audit confirms that both source branches and their matching device/common/kernel repositories are present, and that the Android 11 branch has a distinct proprietary input set. It does **not** establish that either candidate builds successfully today or boots on the user's handset.

The current provisional ranking remains:

1. Android 10 / LineageOS 17.1 — first candidate, pending device baseline and exact vendor-source validation.
2. Android 11 / LineageOS 18.1 — close alternative; additionally validate the Mi A2 `V11.0.28.0.QDIMIXM` and Nokia 6.1 sensor inputs.
3. Android 9 — fallback only if the first two fail a concrete compatibility gate.

## Required next checks

1. Capture the real phone baseline and confirm its exact model/build, kernel, memory, partition layout, firmware, and recovery state.
2. Download candidate donor packages to a local, untracked workspace; verify published checksums where available.
3. Extract each manifest section using the exact branch's helper and pinned `patchelf`; compare extracted files against manifest SHA-1 pins.
4. Review proprietary-file licensing and distribution constraints. Keep extracted vendor binaries out of this repository.
5. Pin the full repo manifest and build host dependencies before attempting a reproducible build.
6. Build images without flashing, then inspect image sizes and compatibility against the captured physical partition map.

**No flashing, repartitioning, kernel memory-policy changes, or device installation is authorized by this source audit.**
