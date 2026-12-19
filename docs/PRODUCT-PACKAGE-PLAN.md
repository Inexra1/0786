# Novamp Product Package Policy

**Status:** proposed product policy; exact package names and dependencies must be checked against the selected Android branch before changing product makefiles.

## 1. Build variants

Keep the base OS independent from optional consumer apps.

| Variant | Purpose | Initial policy |
|---|---|---|
| `novamp-vanilla` | Smallest reproducible bring-up image | Default. No bundled Google Apps; only core Android and Novamp appliance components. |
| `novamp-media` | Occasional media use | Add only the media-facing apps the user actually needs. Keep codecs, audio, networking and display services in the base. |
| `novamp-google` | Optional Google ecosystem | Separate add-on/variant, only after licensing, package compatibility, storage and idle-RAM impact are reviewed. |

The first successful build should be the vanilla variant. This isolates device bring-up from optional app and Google-services issues.

## 2. Base system — retain

The following are part of the platform's functional baseline and must not be removed just to reduce the package count:

- System UI, package manager, settings, permissions and core framework services.
- Wi-Fi, networking, Bluetooth and USB/ADB support.
- Storage framework, document picker, MTP and filesystem support.
- Audio policy, media framework, hardware codecs and video playback.
- Camera framework, camera provider/HAL, required vendor camera services and permissions.
- Display, graphics, input, touch and hardware composer support.
- Thermal, battery, charging and power-management services.
- SELinux policy and verified boot/recovery-related support required by the chosen device configuration.
- Required Qualcomm/vendor daemons and libraries, pending dependency review.

Telephony packages should remain in the first build. Although the handset is not a daily driver, shared vendor components may depend on them. Remove or disable only after source-level dependency analysis and device testing.

## 3. Novamp components

The OS product should add only a small number of purpose-built components:

1. **Novamp Gateway** — local-network API, authentication, upload limits, streaming and job status.
2. **Novamp Controller** — lightweight intent classification and specialist selection; it must not load a large language model just to route requests.
3. **Novamp Scheduler** — one active heavyweight inference job by default, bounded waiting queue, primary-client priority, cancellation and model lifecycle coordination.
4. **Novamp Library** — persistent document metadata, extracted text, indexes and page references.
5. **Novamp Console** — local web interface for connected devices and a small on-device status/settings surface.

Keep these as separable services/modules so a crash in the web UI does not take down the inference engine or document store.

## 4. Optional apps

| App/category | Decision | Reason |
|---|---|---|
| YouTube/media client | Desired, but keep outside the minimal system image initially | User wants occasional media playback; app choice and Google dependency should be tested separately. |
| Google Play Store | Optional Google variant only | Requires compatible Google services and adds storage/background-service cost. |
| Google Drive | Optional Google variant only | Cloud storage is not required for local document retrieval; user must explicitly choose when files leave the device. |
| Google Files | Optional app | Useful for file transfer, but Android's storage framework and document picker must work without it. |
| Novamp Camera | Planned custom app | Depends on the device camera HAL and vendor blobs; build only after camera compatibility is established. |
| Browser | Optional, lightweight choice | Not required for the local inference service; use a maintained browser compatible with the selected Android API. |

The user's earlier interest in Play Store, Drive, YouTube and Files is preserved as an optional app bundle, not a reason to burden the first boot image.

## 5. Removal policy

A package is a removal candidate only when all of these are true:

- Its function is not required by the appliance's stated use cases.
- No product, framework, vendor, permission, overlay or init dependency references it.
- Removing it does not break setup, updates, storage, accessibility, media, camera, networking or recovery.
- The change is isolated and reversible.
- The result is tested on the exact build and device.

Do not remove packages merely because their process appears in an idle process listing. Do not use package count as a proxy for RAM savings; measure PSS/RSS and system behaviour.

## 6. First-build acceptance

The vanilla image must pass:

- Boot, setup and basic navigation.
- Wi-Fi connection and authenticated local gateway reachability.
- USB/ADB and file transfer.
- Audio output and hardware video decode.
- Camera preview and photo capture.
- Storage access and persistent app data.
- Charging, thermal reporting and sustained idle stability.
- SELinux enforcing, with no broad policy relaxations to hide service failures.

Only after this baseline passes should optional Google/media variants and package removals be introduced.

## 7. Current boundary

This document is a package policy, not a completed package manifest. Exact `PRODUCT_PACKAGES`, product inheritance, overlays, init services and vendor dependencies must be checked against the pinned source branch. No package has been removed from a ROM image because no ROM image has been built in this repository.
