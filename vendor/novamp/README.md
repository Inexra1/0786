# Novamp product configuration

This directory contains the Novamp product layer, not proprietary vendor blobs.

## Android 10 bring-up target

- Product: `novamp_twolip`
- Device: `twolip`
- Hardware/vendor identity: Xiaomi Redmi Note 6 Pro / `tulip`
- Initial lunch target: `novamp_twolip-userdebug`
- Release target after bring-up: `novamp_twolip-user`

The product makefile deliberately inherits the audited upstream
`device/xiaomi/twolip/lineage_twolip.mk` and changes only the product identity.
That retains the upstream device's hardware configuration and required
Qualcomm/vendor packages while we establish a known-good first build.

This is a bootstrap product, not yet the final minimum-package image. The
upstream product includes LineageOS common-phone configuration and some
optional device components. Do not remove packages or services until their
dependencies are audited and the baseline image boots and passes hardware
tests. In particular, do not strip camera, audio, display, radio, Wi-Fi,
Bluetooth, fingerprint, power, thermal, or storage components for package
count alone.

## Source setup

1. Sync the LineageOS `lineage-17.1` manifest in a clean Android 10 workspace.
2. Copy this repository's `manifests/novamp-twolip-android10.xml` to
   `.repo/local_manifests/novamp-twolip-android10.xml`.
3. Run `repo sync` and export a complete resolved manifest with
   `repo manifest -r -o manifest-lock.xml`.
4. Obtain the matching donor firmware using the device tree's documented
   Android 10 extraction procedure. Keep extracted proprietary files local;
   never commit them to this repository.
5. Initialize the build environment and select
   `novamp_twolip-userdebug`.

A successful lunch/configuration step is not a successful ROM build. Preserve
the complete build log and verify all generated images before any device test.

## Current status

The product makefiles and static contract checks are repository scaffolding.
No full Android source tree has been synced, no vendor blobs have been
extracted, and no Novamp ROM has been compiled or booted.
