# Novamp OS Product Package Policy

**Status:** proposed vanilla image policy. Exact package names and dependencies must be checked against the selected Android 10 / LineageOS 17.1 source before editing product makefiles.

## 1. Build variants

| Variant | Purpose | Initial policy |
|---|---|---|
| `novamp-vanilla` | Smallest usable first ROM | Default. No bundled Google Apps; only essential Android platform packages and device support. |
| `novamp-tools` | Optional utility bundle | Add only after the vanilla image boots and passes hardware tests. |
| `novamp-ai` | Optional AI/document services | Separate installable/enableable layer; off by default and absent from the vanilla image. |
| `novamp-google` | Optional Google ecosystem | Not part of the initial project milestone; requires separate compatibility, licensing and resource review. |

The first successful ROM must be the vanilla variant. Do not make optional apps or AI services prerequisites for boot.

## 2. Base system — retain

- Android framework, SystemUI, Settings, package manager, permissions and core framework services.
- Launcher, input methods, accessibility and setup functionality.
- Wi-Fi, networking, Bluetooth and USB/ADB support.
- Storage framework, document picker, MTP and filesystem support.
- Audio policy, media framework, hardware codecs and video playback.
- Camera framework, camera provider/HAL, required vendor camera services and permissions.
- Display, graphics, input, touch and hardware composer support.
- Thermal, battery, charging and power-management services.
- SELinux enforcing and required verified-boot/recovery support.
- Required Qualcomm/vendor daemons and libraries, pending dependency review.
- Telephony components in the initial build until dependency and device tests prove removal safe.

## 3. Omit from the vanilla image

- Google Apps and Google Play services.
- Bundled social, shopping, streaming and duplicate utility apps.
- Live wallpapers, decorative effects and unnecessary customisation frameworks.
- Always-on AI inference, model daemons, OCR, indexing and LAN gateway.
- Optional cloud connectors and analytics not required for core Android operation.

## 4. Optional components

- Novamp utility apps and launcher enhancements.
- Novamp AI runtime and controller, started only on demand.
- Document library and OCR.
- Authenticated local-network service, disabled by default and restricted to the local network when explicitly enabled.
- Media/browser apps selected after API compatibility and resource testing.

Keep optional features as separate modules or packages so they do not increase vanilla idle RAM or create unnecessary boot-time services.

## 5. Removal policy

A package is a removal candidate only when:
- Its function is not required by the first-release use cases.
- No product, framework, vendor, permission, overlay or init dependency references it.
- Removing it does not break setup, updates, storage, accessibility, media, camera, networking or recovery.
- The change is isolated and reversible.
- The result is tested on the exact image and device.

Do not remove packages merely because their process appears in an idle process listing. Do not use package count as a proxy for RAM savings; measure PSS/RSS and system behaviour.

## 6. First-build acceptance

The vanilla image must pass:
- Boot, setup and basic navigation.
- Wi-Fi, Bluetooth, USB/ADB and file transfer.
- Audio output and hardware video decode.
- Camera preview and photo capture.
- Storage access and persistent app data.
- Charging and thermal reporting.
- SELinux enforcing, without broad policy relaxations.
- Stable idle and restart behaviour.

## 7. Current boundary

This is a package policy, not a completed minimal package manifest. The initial `vendor/novamp/novamp_twolip.mk` deliberately inherits the upstream `lineage_twolip.mk` to preserve its known device configuration. That also inherits LineageOS common-phone packages and optional components; it is a bootstrap product, not yet the final minimum-package image. Exact `PRODUCT_PACKAGES`, product inheritance, overlays, init services and vendor dependencies must be checked against the pinned Android 10 source before any removals. No package has yet been removed from a Novamp ROM image because no ROM image has been built.
