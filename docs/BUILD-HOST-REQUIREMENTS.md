# Build Host and Dependency Requirements

**Status:** Research baseline only. No build host has been selected, provisioned, or tested. These requirements are planning estimates based on LineageOS build guidance and the tulip source audit; they are not proof that either candidate currently builds.

## 1. Candidate branches

| Candidate | Android/API | Lineage branch | Java toolchain | Python |
|---|---:|---|---|---|
| Provisional first candidate | Android 10 / API 29 | LineageOS 17.1 | OpenJDK 9 (the LineageOS guide describes it as included in the source download) | Python 3 |
| Close alternative | Android 11 / API 30 | LineageOS 18.1 | OpenJDK 11 (included in the source download) | Python 3 |

Do not install a system-wide JDK and assume it is the one the build will use. After syncing the exact branch, inspect its build scripts and verify the selected Java executable/version from the initialized build shell.

## 2. Host hardware and operating system

The LineageOS build guidance gives these planning baselines:

| Target branch | RAM guidance | Free storage guidance |
|---|---:|---:|
| LineageOS 17.1 | 16 GB | 200 GB |
| LineageOS 18.1 | 32 GB | 300 GB |

These are general LineageOS recommendations, not tulip-specific measurements or hard minimums. Lower-memory hosts may build more slowly, fail under memory pressure, or require careful job limits; they should not be treated as reliable production build hosts. An SSD is strongly preferred over an HDD. Allow additional storage if keeping multiple source trees, build outputs, or a compiler cache.

The LineageOS guidance uses a 64-bit x86_64 host and recommends Ubuntu 20.04 LTS for its build instructions. AOSP's current general requirements are substantially higher (64 GB RAM and 400 GB free disk), but those figures target current Android source branches and should not be copied as exact requirements for these older LineageOS branches.

**Planning recommendation:** use a dedicated x86_64 Linux host with Ubuntu 20.04 LTS as the common initial environment, subject to checking the exact branch's build scripts and package availability. Do not assume Windows-native builds are suitable; use Linux directly or a properly provisioned Linux host/VM. A VM still needs the host resources listed above.

## 3. Core host tools and libraries

The build environment will need, at minimum, the usual Android/LineageOS source and compilation tools:

- Git, Git LFS, Repo, curl, unzip, zip, and standard shell utilities.
- GNU build tools: GCC/G++, make, bison, flex, and multilib support.
- Python 3 and the Python protobuf package/tools required by the branch.
- Protocol Buffers compiler, XML utilities, xsltproc, and image/build utilities.
- 32-bit compatibility libraries required by Android's host tools.
- ccache (optional; useful for repeated builds).
- patchelf, explicitly required by the audited tulip extraction scripts.

The current LineageOS build guide lists package names including bc, bison, build-essential, ccache, curl, flex, g++-multilib, gcc-multilib, git, git-lfs, gnupg, gperf, imagemagick, protobuf-compiler, python3-protobuf, lib32readline-dev, lib32z1-dev, libdw-dev, libelf-dev, libgnutls28-dev, lz4, libsdl1.2-dev, libssl-dev, libxml2, libxml2-utils, lzop, pngcrush, rsync, schedtool, squashfs-tools, xsltproc, and zlib1g-dev.

This is a starting inventory, not a ready-to-run install command. Package names and compatibility libraries vary by Ubuntu release and by old Android branch. Do not blindly apply current LineageOS package instructions to 17.1/18.1: resolve the exact package set against the selected branch and chosen Ubuntu release before provisioning the host.

## 4. Source checkout and build workflow dependencies

- Use the matching LineageOS manifest branch (lineage-17.1 or lineage-18.1) and the device/common/kernel revisions recorded in ANDROID-10-11-SOURCE-AUDIT.md.
- Use Repo to sync the manifest. The LineageOS guide recommends its default sync settings; reduce parallel sync jobs if network or memory resources are constrained.
- Initialize the build environment with the branch's build/envsetup.sh.
- Use the tulip device tree's extraction helper only after donor firmware archives have been lawfully obtained and verified. The source audit records different helper paths between branches; do not copy extraction scripts or vendor output across branches.
- Keep proprietary vendor files outside this public repository. Do not commit firmware archives, extracted proprietary blobs, credentials, or device captures.
- Configure ccache only after the host's free disk budget is known. General LineageOS guidance suggests roughly 25–50 GB for a single-device cache; it is optional and should not consume space needed for source and output.

## 5. Build-host acceptance checklist

Before selecting a host, record and verify:

- [ ] 64-bit x86_64 CPU and Linux distribution/version.
- [ ] Physical RAM and available swap; sufficient memory for the chosen branch.
- [ ] Free SSD storage available for source, output, and optional cache.
- [ ] Stable internet connection and enough data allowance for a large multi-repository checkout.
- [ ] Git, Git LFS, Repo, Python 3, and the correct branch-provided Java toolchain.
- [ ] Branch-compatible build packages and 32-bit libraries.
- [ ] patchelf available on the host.
- [ ] Build source manifest and exact device/common/kernel revisions pinned.
- [ ] Donor firmware archives verified locally before extraction.
- [ ] A clean source sync and environment initialization succeed before attempting a full build.

## 6. Current decision and safety boundary

No build host is approved yet. No full ROM build, vendor extraction, flash, partition change, or phone-side modification has been performed as part of this audit.

The Android 10 / LineageOS 17.1 candidate remains the provisional first build target because of the earlier stability and source review findings. Android 11 / LineageOS 18.1 remains a close alternative, but it has a different Java toolchain and additional donor-source requirements recorded in the source audit. The actual phone baseline and verified backup/recovery path remain mandatory gates before any installation decision.

## References

- LineageOS build guidance: https://lineageos.github.io/lineage_wiki/emulator.html
- LineageOS branch-specific Java/Python guidance: https://lineageos.github.io/lineage_wiki/devices/shiba/build/
- AOSP host requirements (current branches; context only): https://source.android.com/docs/setup/start/requirements
- Project-specific branch/source comparison: ANDROID-10-11-SOURCE-AUDIT.md
