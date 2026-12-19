# Novamp OS — First Android 10 Build Workflow

**Status:** reproducible procedure draft. No full source sync or ROM build has been run.
**Target:** Redmi Note 6 Pro (`twolip` / `tulip`), Android 10 / LineageOS 17.1.

## 1. Build-host gate

Use a dedicated x86_64 Linux host. The project's current planning baseline for LineageOS 17.1 is at least 16 GB RAM and 200 GB free SSD storage; 32 GB RAM is preferable for a smoother build. These are planning figures, not guarantees. The user's 4 GB Pentium Windows laptop is not a full-ROM build host.

Use a branch-compatible Ubuntu environment and verify the branch-provided JDK, Clang, Python and host tools before syncing. See [Build Host Requirements](BUILD-HOST-REQUIREMENTS.md). Do not start a full build on an under-provisioned host.

## 2. Create a clean Android 10 workspace

The commands below are for a Linux shell, not Windows CMD. They do not modify the phone.

```sh
mkdir -p ~/android/novamp-android10
cd ~/android/novamp-android10

repo init -u https://github.com/LineageOS/android.git -b lineage-17.1 --git-lfs

mkdir -p .repo/local_manifests
```

From a separate checkout of the Novamp repository, stage the pinned local manifest and product makefiles with the helper:

```sh
/path/to/Novamp-Repo/tools/prepare-android10-source.sh ~/android/novamp-android10
```

The helper refuses to overwrite differing existing files. It does not sync source, extract blobs, build Android, or access the phone. Then sync the source:

```sh
cd ~/android/novamp-android10
repo sync -c -j4
```

The local manifest pins the audited twolip device tree, shared sdm660-common tree and kernel. It does not pin every project in the LineageOS manifest. After the sync completes, export the complete resolved lock:

```sh
repo version
repo manifest -r -o manifest-lock.xml
repo forall -c 'printf "%s %s %s\\n" "$REPO_PROJECT" "$REPO_PATH" "$(git rev-parse HEAD)"'
```

Keep `manifest-lock.xml`, the Repo version and the host details with the build record. Do not describe the source as reproducible until this complete lock has been generated and reviewed.

## 3. Validate the device and product source

The expected source paths are:
- `device/xiaomi/twolip`
- `device/xiaomi/sdm660-common`
- `kernel/xiaomi/sdm660`
- `vendor/novamp` (provided by this repository's product layer)
- `vendor/xiaomi/twolip` and `vendor/xiaomi/sdm660-common` (generated locally from authorized matching donor files)

Copy this repository's `vendor/novamp/` directory into the Android source tree at the same path. The product registration declares:
- `novamp_twolip-userdebug` — initial engineering build target.
- `novamp_twolip-user` — later release build target.

The product makefile inherits the audited upstream `lineage_twolip.mk` to retain device and hardware dependencies. It is a bootstrap configuration, not yet the final minimum-package image.

## 4. Vendor extraction is a separate gate

Read [Vendor Blob Provenance](VENDOR-BLOB-PROVENANCE.md) before running any extraction helper.

The Android 10 device extraction script defaults to ADB when no source argument is supplied. Do not run it against the currently installed Android 14 ROM and assume its files are valid for this Android 10 tree. The source lists declare specific donor firmware provenance and the helper performs a camera-library fixup with `patchelf`.

Use only a verified, authorized donor source matching the pinned proprietary-file lists. Keep the donor archive and extracted proprietary files local and out of Git. If the donor provenance or expected hashes cannot be verified, stop and resolve that before building.

## 5. Configure and build (only after source and vendor gates pass)

From the Android source root:

```sh
source build/envsetup.sh
lunch novamp_twolip-userdebug
```

The first command initializes the branch build environment. The lunch command must resolve the Novamp product and show the expected device/variant. If the product is not found or vendor dependencies are missing, do not work around it by removing hardware packages; inspect the product registration, source sync and generated vendor makefiles.

Only after lunch succeeds and the vendor/build inputs have been checked should the full build be started:

```sh
mka bacon
```

This is the conventional LineageOS package build target; exact output names and build target availability must be confirmed by the selected branch's build system. Preserve the full log and all build warnings. Do not claim a ROM exists unless the build produces the expected flashable package and/or images and their contents and sizes are verified.

## 6. Static output checks before any device test

- [ ] Confirm output target and product/device identity are `novamp_twolip` / `twolip`.
- [ ] Record SHA-256 for every generated image/package.
- [ ] Inspect package contents and ensure no Google Apps or optional Novamp AI services were unintentionally added.
- [ ] Compare image sizes with the actual partition map and device-specific BoardConfig.
- [ ] Verify boot/recovery and encryption configuration against the exact target layout.
- [ ] Preserve the current phone installation and backup/restore route.

A successful build is not permission to flash. Physical-device testing is a separate milestone requiring a verified full backup, tested recovery path and exact partition-layout review.

## 7. Current status

The Novamp product makefiles and static repository checks now exist. No full source sync, donor extraction, lunch evaluation, Android platform build, ROM image, or device boot has been completed. The user's current phone installation remains untouched.
