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


## 7. Source-level build configuration cross-check

The official LineageOS manifests and the pinned tulip device/common source snapshots were inspected after the initial host inventory.

| Item | Android 10 candidate | Android 11 alternative |
|---|---|---|
| Lineage manifest branch | lineage-17.1 | lineage-18.1 |
| AOSP base tag declared by manifest | android-10.0.0_r41 | android-11.0.0_r46 |
| Bundled JDK project in manifest | prebuilts/jdk/jdk9 | prebuilts/jdk/jdk11 |
| Python baseline | Python 3 | Python 3 |
| Kernel compiler selection in tulip common BoardConfig | TARGET_KERNEL_CLANG_COMPILE=true | TARGET_KERNEL_CLANG_COMPILE=true |
| Target architecture | ARM64 / armv8-a, with 32-bit ARM secondary target | ARM64 / armv8-a, with 32-bit ARM secondary target |

The manifest also includes the Linux x86 Clang prebuilts project. This and the common BoardConfig flag mean the device kernel build is configured to use the Android source tree's Clang toolchain, rather than relying on a separately installed ARM GCC cross-compiler. Host-side build utilities and any host compiler requirements still need to be satisfied.

The branch-specific device BoardConfig files differ in vendor configuration handling: Android 10 uses optional includes for the shared and device vendor BoardConfig files, while Android 11 uses mandatory includes. Therefore, missing extracted vendor configuration may be reported at a different stage. This reinforces that vendor extraction must use the matching branch helper and complete donor set.

### Exact references inspected

- Android 10 manifest: LineageOS/android, lineage-17.1, default.xml blob SHA `9b7c9e24cd7de730302193856503bd020893a23d`; AOSP base tag `android-10.0.0_r41`.
- Android 11 manifest: LineageOS/android, lineage-18.1, default.xml blob SHA `3177cdd21d8354ee5b6e6de5f63a162e00b27fbc`; AOSP base tag `android-11.0.0_r46`.
- Android 10 build environment script: LineageOS/android_build, lineage-17.1, envsetup.sh blob SHA `29406ecb6d140b6cd91cfa20bc0cdf59ddf16393`.
- Android 11 build environment script: LineageOS/android_build, lineage-18.1, envsetup.sh blob SHA `47ae6f14648a9263bea185b9b92b4e929f3791cd`.
- Shared Clang configuration file has blob SHA `28a75ecd07ce6dfa491ad650e2958c4b7d85bf18` in both inspected android_build branches.
- Tulip/common BoardConfig snapshots are pinned in ANDROID-10-11-SOURCE-AUDIT.md. Their shared BoardConfig blob SHAs are `9e6a0eec778a752911d2248f37280960f3f13eae` (Android 10) and `f5fdd059366e3e18b1f71255b4f0ad46b451c1f3` (Android 11).

The manifest blob SHAs identify the exact XML content inspected, but the full Repo manifest snapshot and all resolved subproject commit IDs have not yet been frozen as a build lockfile. The branch names are mutable. Before a reproducible build, export and archive the resolved manifest (for example, Repo's manifest revision listing) and preserve the exact revisions used.

### Remaining toolchain checks

- [ ] Resolve and record the exact Clang prebuilt project revision and compiler version from the frozen manifest.
- [ ] Verify the selected JDK after sourcing the branch's build environment; do not rely on the host's default Java.
- [ ] Confirm the host GCC, linker, libc, and 32-bit compatibility-library versions against the selected build container/OS.
- [ ] Run environment initialization and a small host-tool build before starting the full device build.
- [ ] Keep Android 10 and Android 11 build workspaces separate; do not share output directories or extracted vendor trees between branches.


## 8. Reproducible source lock procedure

A source lockfile cannot be truthfully generated from web-visible branch manifests alone. It must be generated from the actual, successfully synced source workspace, because Repo resolves many individual project revisions and may also combine local manifests.

Once a build host is approved and the selected branch has completed a clean sync:

1. Record the manifest branch and the exact Repo tool version:
   `repo version`
2. Record the manifest repository commit and active manifest configuration:
   `git -C .repo/manifests rev-parse HEAD`
   `repo manifest -o manifest-resolved.xml`
3. Generate a revision-locked manifest:
   `repo manifest -r -o manifest-lock.xml`
4. Record the complete project revision list as an independent audit trail:
   `repo forall -c 'printf "%s %s %s\\n" "$REPO_PROJECT" "$REPO_PATH" "$(git rev-parse HEAD)"'`
5. Save the outputs, Repo version, branch name, host OS details, and build environment summary together as a dated build-input record. Review local manifests before exporting; the resolved manifest includes them by default.
6. Verify that the lock manifest contains the expected tulip, sdm660-common, kernel, Clang, and JDK projects at the expected revisions.
7. Preserve the lockfile unchanged for the build. Do not re-run `repo sync` against mutable branch heads and then describe the new workspace as the same source snapshot.

Repo's own manifest documentation states that `repo manifest -o` exports the combined manifest and that `-r` writes each project's current commit hash, producing a revision-locked manifest. This is the correct way to capture the resolved checkout, rather than guessing project SHAs from the top-level manifest.

### What can be pinned before a source checkout exists

- The top-level LineageOS manifest branch and manifest XML blob SHA are recorded above.
- The AOSP base tag declared by each branch is recorded above.
- The tulip, common-device, and kernel source commits are recorded in the source audit.
- The exact resolved Clang prebuilt, JDK, build-tools, and all other project commits remain **pending** until Repo has synced the selected branch.
- No source lockfile is claimed to exist yet.


## 9. Device product and build target cross-check

Both pinned tulip device-tree snapshots expose the same product makefile and lunch choices:

- Product makefile: `lineage_twolip.mk`
- Product name: `lineage_twolip`
- Device codename used by the product: `twolip`
- Vendor product name: `tulip`
- Model: Redmi Note 6 Pro
- Declared build variants: `lineage_twolip-user`, `lineage_twolip-userdebug`, and `lineage_twolip-eng`.

For a future first compile/bring-up, the source tree's declared `lineage_twolip-userdebug` lunch target is the appropriate initial engineering target to evaluate. This is a source-level target identification only; it does not mean a build has succeeded or that this variant is approved for installation. A final low-RAM appliance release configuration may require a separately reviewed product configuration.

The initial Novamp bootstrap product now inherits the upstream `lineage_twolip.mk`, which itself inherits the full-phone Lineage configuration and full-base telephony product. This preserves the device's known hardware/product dependencies but is not yet a stripped-down Android Go product. A low-RAM/Go configuration and any package removals remain separate engineering tasks; validate them against the earlier lmkd, kernel LMK, cgroup and ZRAM findings. Do not assume selecting the userdebug target or setting a low-RAM property alone creates a safe Go build.

### Exact device product files inspected

- Android 10 `AndroidProducts.mk`: blob SHA `33b13889daaafacf99336a984479a596d5b5d806`.
- Android 11 `AndroidProducts.mk`: same blob SHA `33b13889daaafacf99336a984479a596d5b5d806`.
- Android 10 `lineage_twolip.mk`: blob SHA `2fe84af65372a53059f60fe170a7e7bcd2a89392`.
- Android 11 `lineage_twolip.mk`: same blob SHA `2fe84af65372a53059f60fe170a7e7bcd2a89392`.

The product target is identical across the two audited device-tree revisions. This does not imply the full Android source trees or vendor trees are interchangeable.


## 10. Read-only host preflight

Before spending time on a source checkout, run the repository's host report on the prospective Linux build machine:

```sh
bash tools/check-build-host.sh "$HOME/android/novamp-android10"
```

The script checks the Linux/x86_64 platform, reports RAM and swap, measures free space at the chosen target path, identifies the distribution, and reports whether common host tools are on `PATH`. It treats 16 GiB RAM and 200 GiB free space as planning baselines, not hard technical limits. Missing tools and below-baseline resources are warnings; a non-Linux or non-x86_64 host is a basic platform failure.

This is deliberately read-only: it does not install packages, change system settings, initialize Repo, sync source, access a phone, extract firmware, or compile anything. A passing report is not proof that the exact LineageOS 17.1 toolchain is ready. In particular, verify the source tree's bundled JDK and Clang after the source sync and build-environment initialization.

The user's current Windows laptop is not the intended build host. Do not run this Linux preflight in Windows CMD and interpret its failure as a project failure; run it only on a prospective Linux host.
