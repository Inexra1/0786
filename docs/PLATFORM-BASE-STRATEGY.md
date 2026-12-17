# Platform Base Strategy — Novamp AI OS

**Status:** working platform strategy; no ROM has been built or device-tested.  
**Target:** Redmi Note 6 Pro, Qualcomm SDM636, 4 GB RAM, 64 GB storage.  
**Repository:** `Inexra1/0786`.

## 1. Product decision

Novamp AI OS is intended to be a purpose-built, low-overhead Android appliance, not a themed copy of a general-purpose custom ROM.

The name of the upstream ROM is less important than four things:

1. A trustworthy, reproducible Android platform source tree.
2. A device tree, shared Qualcomm tree, kernel and proprietary-file manifest that match the Redmi Note 6 Pro.
3. A build configuration that can omit unneeded consumer features without breaking hardware support.
4. A base that can be maintained and tested without relying on a discontinued ROM maintainer.

**Current strategy:** use a verified AOSP-based platform branch and proven device-enablement sources, then build a minimal Novamp product on top. LineageOS is currently the best-audited device-source reference, but it is not an irrevocable product-brand decision. We can adopt another ROM's changes if its source, licence, provenance and device compatibility are verified.

## 2. Candidate comparison

| Candidate | What is currently evidenced | Main concern | Current role |
|---|---|---|---|
| LineageOS 17.1 / Android 10 | Exact twolip device, sdm660-common and sdm660 kernel snapshots were previously pinned and audited in this repository | Old Android release; no physical-device validation; donor blobs still need verification | Primary technical reference |
| LineageOS 18.1 / Android 11 | Matching device/common/kernel snapshots were also pinned and audited | Different proprietary-file inputs and Qualcomm post-boot behaviour; no build or boot test | Close alternative |
| crDroid Android 10 / 11 | Historical tulip/twolip builds are reported by community archives | A ROM download or archive listing is not proof that its current source tree is reproducible or lower-RAM | Reuse individual source changes only after audit |
| ArrowOS Android 12L | Community catalogues list a device build | The exact matching source branch, maintainer status, blob set and device support were not established in this audit | Research candidate, not selected |
| Project Elixir / EvolutionX Android 13–14 | Community catalogues report builds for tulip | Newer build availability does not establish lower idle RAM, long-term stability, or source reproducibility for our exact product | Research candidate, not selected |
| Direct AOSP product | Maximum control over product packages and services | More device integration and maintenance work; still needs the same vendor/device/kernel sources | Possible fallback if ROM-specific layers add too much overhead |

Community catalogues are discovery aids only. Their listings can conflict on the `tulip` versus `twolip` device naming and may mix official, unofficial, discontinued and ported builds. They are not acceptance evidence. The upstream LineageOS GitHub device repository explicitly identifies the Redmi Note 6 Pro and exposes its device configuration; the pinned source audit in this repository records the exact branch snapshots already inspected.

## 3. Why a minimal Novamp product is preferable

Installing a ROM advertised as lightweight does not guarantee low memory use. The actual footprint depends on:

- Android release and framework configuration.
- Product packages, launcher, SystemUI and persistent services.
- Vendor daemons and hardware abstraction layers.
- Kernel memory reclaim, cgroups, LMK/LMKD and ZRAM configuration.
- Google Apps and other optional services.
- The AI runtime's own memory mapping, allocator, context and model residency.

We should therefore avoid inheriting a large set of custom-ROM features merely to obtain a ROM name. Keep the product layer small and selectively reuse tested device fixes.

## 4. Provisional platform ranking

1. **Android 10 / LineageOS 17.1 source baseline** — first source candidate because the exact device/common/kernel snapshots and low-RAM interactions have already received the deepest audit.
2. **Android 11 / LineageOS 18.1 source baseline** — fallback/parallel candidate if Android 10 has a concrete build, compatibility or stability blocker.
3. **Other AOSP-derived ROM branches** — promote only after their exact twolip source tree, matching kernel, proprietary inputs and build instructions are verified.
4. **Direct AOSP product** — retain as a strategic option if custom-ROM-specific code is unnecessary or creates avoidable overhead.

This is a research order, not a final Android-version selection. The user has sent the handset for repair, so the physical baseline and device testing are temporarily blocked.

## 5. Acceptance gates for any alternative base

An alternative must pass all of these before replacing the current source baseline:

- Exact Redmi Note 6 Pro / twolip target; do not confuse it with another device using a similar codename.
- Public, inspectable source for device tree, shared tree, kernel and required build manifests.
- Pinned commits and a reproducible dependency list.
- Proprietary-file manifest with identifiable donor packages and verifiable file hashes.
- Build succeeds without borrowing undocumented files from unrelated devices.
- Required Wi-Fi, Bluetooth, audio, camera, storage, USB, thermal and charging components are retained.
- No unreviewed kernel LMK, cgroup, ZRAM or partition changes.
- Idle memory, battery/thermal behaviour, media playback and camera are tested on the actual repaired phone.
- A known-good backup and recovery route exist before any installation attempt.

A smaller download, a newer Android version, a high benchmark score, or a community claim of being “lite” is not sufficient by itself.

## 6. Product design constraints

The OS should boot into a simple appliance interface and run only the services needed for:

- Local authenticated Wi-Fi API.
- Lightweight request classifier/controller.
- One active large inference workload at a time, with a bounded queue.
- Model download/import, integrity checking and on-demand load/unload.
- Persistent PDF/document library and page-aware retrieval.
- Optional OCR and vision processing when requested.
- Occasional YouTube/media playback.
- Camera, storage, USB transfer, thermal and battery management.

The phone is not intended to be a daily-driver handset. However, we will not strip telephony/vendor dependencies until source analysis proves they are safe to remove.

## 7. Work that can proceed while the phone is in repair

1. Finish the source comparison and lock a provisional platform branch.
2. Define the Novamp product package allowlist and explicit keep-list.
3. Design the local gateway and scheduler as separate services, with bounded memory and request queues.
4. Select a small inference runtime candidate and define a benchmark plan; do not claim a model fits until measured on hardware.
5. Prepare build manifests and host checks, but do not claim a reproducible ROM build until the source sync and build actually complete.

## 8. Current boundaries

- No physical-device baseline has been captured for this project.
- No ROM has been compiled or booted.
- No proprietary vendor blobs have been committed.
- No partition, recovery, bootloader or kernel settings have been changed.
- No flashing or installation is approved by this document.

## 9. References

- LineageOS twolip device tree: https://github.com/LineageOS/android_device_xiaomi_twolip
- Existing repository source audit: `docs/ANDROID-10-11-SOURCE-AUDIT.md`
- Existing low-RAM audit: `docs/LOW-RAM-CONFIGURATION-AUDIT.md`
- Device baseline procedure: `docs/PHASE-2.5-DEVICE-BASELINE.md`
- Community ROM catalogues used only for discovery: https://customrombay.org/xiaomi-tulip/ and https://thecustomrom.com/devices/xiaomi/twolip
