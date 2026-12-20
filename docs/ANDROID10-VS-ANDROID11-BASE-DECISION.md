# Android 10 vs Android 11 base decision

Status: evaluation note; Android 10 remains the current working target until the project owner approves a version change.

## What using a pre-made OS can mean

1. Build from an existing ROM's source tree (recommended): use a known Android 10 or 11 ROM project as the upstream foundation, then create Novamp product configuration and remove optional packages conservatively.
2. Modify an already-built ROM ZIP (not recommended): a ZIP is a compiled artifact, not a complete reproducible source tree. Repacking it does not provide a reliable way to maintain, rebuild, audit, or security-update Novamp.

LineageOS is a sensible source foundation because its twolip device documentation lists both lineage-17.1 (Android 10) and lineage-18.1 (Android 11) as buildable branches. The device is marked no longer maintained.
- https://lineageos.github.io/lineage_wiki/devices/twolip/
- https://lineageos.github.io/lineage_wiki/devices/twolip/build/

## Comparison

| Consideration | Android 10 / LineageOS 17.1 | Android 11 / LineageOS 18.1 |
|---|---|---|
| Device-specific build path | Documented | Documented |
| Published build-host RAM guidance | 16 GB | 32 GB or more |
| Maximum-lightness goal | Older baseline; potentially easier to keep lean | Newer baseline; potentially more platform overhead |
| Security status | End-of-support | End-of-support |
| Novamp source pins | Already prepared | Not yet pinned |
| Migration cost | Lowest; preserves current work | Requires parallel source/device/kernel/vendor audit |

The RAM guidance is from the current LineageOS twolip build guide. It is planning guidance, not a guarantee.

## Recommendation

Keep Android 10 as the initial target because maximum lightness is the stated priority and the repository already has Android 10 device-source pins and product scaffolding. Android 11 remains a valid alternative and should be evaluated before the first ROM build. Do not switch solely because a prebuilt ZIP exists.

The preferred compromise is a vanilla LineageOS-derived source build, not a repacked third-party ZIP: preserve the proven device tree, kernel, HALs, init rules, SELinux policy, and required vendor interfaces; remove optional apps and services only after a successful baseline build and hardware test; then measure idle RAM, battery, boot time, and core hardware functions.

## Phone involvement and proprietary files

The current phone runs Android 14. Its live vendor partition must not be treated as a compatible source for Android 10 or Android 11 proprietary blobs just because the codename matches.

The LineageOS build guide documents two extraction sources: a device running the matching LineageOS branch, or proprietary files extracted from that branch's installable ZIP. Prefer an exact branch-matched donor package when available, record its source and checksums locally, and never commit proprietary blobs.

If no suitable donor package is available, schedule one read-only ADB collection session only after identifying a matching Android 10/11 donor system. Do not change the phone's current ROM, recovery, partitions, encryption, or boot configuration for this step.

## Decision gates

1. Verify the exact twolip device tree, shared tree, kernel revision, and dependencies for each branch.
2. Verify that donor vendor files match the branch and proprietary-file checksums.
3. Compare resolved package lists and required services; do not remove hardware dependencies.
4. Build and boot a baseline image on a separate test path before package trimming.
5. Measure idle RAM, battery behaviour, camera, audio, calls/SMS, Wi-Fi, Bluetooth, sensors, GPS, fingerprint, charging, and storage.

No ROM ZIP has been repacked, no image has been built, and no device operation is authorized by this document.