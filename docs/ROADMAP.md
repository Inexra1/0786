# Novamp OS Implementation Roadmap

A phase is complete only when its stated checks pass. Source research, an app APK, or a successful host-side unit test does not count as a bootable ROM.

## Phase 0 — Product and source baseline

- [x] Select Android 10 / API 29.
- [x] Select LineageOS 17.1 as the first hardware-enablement source baseline.
- [x] Record audited twolip, sdm660-common and kernel commits.
- [x] Define a vanilla, Google-app-free, maximum-lightness product policy.
- [ ] Add contribution rules and clear branch ownership.
- [ ] Sync the complete source tree and export a revision-locked Repo manifest.

**Exit:** selected source is fully pinned and the build environment is reproducible.

## Phase 1 — Build host and source preparation

- [ ] Select an adequately provisioned x86_64 Linux host with SSD storage.
- [ ] Verify branch-specific JDK, Clang, Python, host tools and package dependencies.
- [ ] Sync LineageOS 17.1 and verify the exact device/common/kernel revisions.
- [ ] Obtain permitted donor firmware packages and independently verify their provenance and publisher checksums.\n- [x] Add a local-only SHA-256 inventory tool for the three donor archive roles; it records identity but does not authenticate archives or validate their contents.
- [ ] Extract the branch-matched vendor blobs locally with the pinned Android 10 helper; verify generated vendor makefiles, expected hashes and camera shim fixup. Keep blobs local and untracked.
- [ ] Confirm physical partition layout, firmware and recovery compatibility from existing baseline evidence. (BoardConfig declarations alone are not physical-device proof.)

**Exit:** clean, revision-locked source checkout with validated local vendor inputs and a known build environment.

## Phase 2 — Minimal Novamp product layer

- [x] Create a Novamp bootstrap product makefile and product identity on top of the audited twolip device configuration.
- [ ] Keep upstream device, shared-tree and kernel changes minimal.
- [ ] Start from the vanilla keep-list: framework, SystemUI, Settings, launcher, permissions, Wi-Fi, Bluetooth, USB/ADB, storage, audio/media, camera, thermal/charging, SELinux and required vendor services.
- [ ] Omit bundled Google Apps, duplicate consumer apps, decorative effects and optional AI services.
- [ ] Keep telephony dependencies until source and device tests justify removal.
- [x] Verify the product makefile inheritance path against the pinned Android 10 build-system import logic.
- [x] Audit pinned device/common BoardConfig and product inheritance; record partition, GPU, package-set and vendor security metadata caveats in `docs/DEVICE-TREE-AUDIT.md`.
- [x] Build a source-level baseline keep/review matrix for the pinned Qualcomm hardware package groups in `docs/BASELINE-PACKAGE-DEPENDENCY-MATRIX.md`.
- [x] Audit pinned device/common init and ueventd rules; document boot-critical services, hardware permissions and no-removal guardrails in `docs/INIT-SERVICE-AUDIT.md`.
- [ ] Run the lunch/product configuration and verify package dependency closure against a complete synced source tree.
- [ ] Preserve the known-good kernel LMK/lmkd/cgroup/ZRAM arrangement.

**Exit:** product configuration resolves cleanly and package removals have documented dependency evidence.

## Phase 3 — First ROM build (not an app build)

- [ ] Build the initial engineering/userdebug image on the selected Linux host.
- [ ] Preserve full build logs and the resolved manifest lock.
- [ ] Inspect image contents, image sizes, SELinux policy and build warnings.
- [ ] Compare generated images against the actual device partition layout.
- [ ] Do not flash as part of this phase.

**Exit:** reproducible vanilla Android 10 images generated successfully and pass static compatibility review.

## Phase 4 — Controlled boot and hardware bring-up

- [ ] Verify a complete backup and tested restore/recovery route before any installation.
- [ ] Boot using a controlled, device-appropriate test route.
- [ ] Validate display, touch, storage, Wi-Fi, Bluetooth, USB/ADB, audio, media codecs, camera, sensors, charging, thermal reporting and SELinux enforcing.
- [ ] Record boot logs, crashes, idle RAM, battery and temperature.
- [ ] Keep the existing working installation recoverable.

**Exit:** repeatable boot and essential hardware smoke tests pass.

## Phase 5 — Maximum-lightness refinement

- [ ] Capture repeatable idle and controlled-workload baselines.
- [ ] Remove only reviewed unnecessary apps/services, one change at a time.
- [ ] Evaluate Android 10 Go-compatible defaults against the pinned branch.
- [ ] Measure RAM, CPU wakeups, boot time, battery and thermal effects.
- [ ] Change kernel LMK, cgroups, ZRAM or VM tunables only with source evidence, measurements and rollback.

**Exit:** measured improvement without regressions in stability or hardware support.

## Phase 6 — Optional Novamp features

- [ ] Add selected Novamp-branded utility apps.
- [ ] Keep AI runtime, models, document indexing/OCR and LAN gateway optional and disabled by default.
- [ ] Integrate and test AI inference independently of the base ROM.
- [ ] Verify resource isolation and security before enabling any network service.

**Exit:** optional features can be installed/enabled without increasing the idle footprint of the vanilla image.

## Phase 7 — Release hardening

- [ ] Verify encryption, SELinux, update/recovery and backup/restore behaviour.
- [ ] Run long-duration idle, media, camera, storage-full and thermal tests.
- [ ] Publish reproducible source lock, build instructions, known limitations and checksums.
- [ ] Produce a release only after the device acceptance gates pass.

**Exit:** reproducible release candidate with a tested recovery path and published validation report.

## Current truth

The project has an Android 10 source decision, source-level audits (including the pinned device-tree BoardConfig/product inheritance review, baseline package matrix and init/service audit), plus a local donor-archive hash recorder and its CI test; Novamp bootstrap product makefiles and a passing static product-configuration CI check, plus foundations for optional AI/document features and a separate Kotlin app shell. It does **not** yet have a complete Android source checkout, a successful Android lunch/configuration evaluation, validated vendor extraction, a ROM build, a boot image, a system image, or a Novamp OS device boot. No phone partition has been changed by this project.
