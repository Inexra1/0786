# Novamp OS Security and Data-Protection Requirements

**Status:** design requirements; not an implementation or security certification.
**Applies to:** the Android 10 base ROM and, where enabled, optional Novamp AI/document components.

## 1. Security objectives

The base OS must preserve Android platform security, SELinux enforcing, supported userdata encryption, permission boundaries, and a recoverable update/install path. Optional AI features must protect imported documents, model files, credentials and any local API.

## 2. Platform security requirements

- Keep SELinux enforcing; do not use broad permissive rules to make a build boot.
- Validate Android 10 file-based encryption (FBE) and metadata-encryption compatibility against the exact device fstab, kernel, key-management stack, init and recovery.
- Do not copy encryption flags from another ROM or infer encryption from a property string.
- Preserve Android permission and app sandbox boundaries.
- Keep debug access appropriate to a userdebug engineering build; review and reduce debug exposure in release builds.
- Do not require root, Magisk or writable system partitions for ordinary Novamp operation.
- Keep proprietary blobs, firmware archives, credentials and raw device captures out of Git.
- No flashing, wiping, repartitioning or recovery replacement until a verified backup and restore route exists.

## 3. Optional AI and document data

If the optional AI layer is enabled:
- Keep documents in app-private storage and use Android's document picker for explicit imports/exports.
- Store originals separately from derived text and indexes.
- Treat documents and model files as untrusted inputs; enforce size, page, decompression and processing limits.
- Verify model integrity before loading.
- Do not log prompts, document contents, credentials or authorization headers by default.
- Keep cloud adapters disabled unless the user explicitly enables them and approves the specific data transfer.

## 4. Optional LAN service

If implemented, the gateway is off by default, binds only to the selected private LAN interface while enabled, has no public listener or port forwarding, authenticates every sensitive route, and rejects arbitrary shell commands and filesystem paths.

## 5. Encryption and recovery acceptance

- [ ] Fresh installation confirms intended FBE and metadata-encryption state using platform-appropriate verification.
- [ ] Recovery can restore user data using a documented and tested procedure.
- [ ] No encryption migration is attempted without a tested rollback.
- [ ] SELinux remains enforcing without broad policy exceptions.
- [ ] Optional gateway is unreachable when disabled and rejects invalid/revoked credentials when enabled.
- [ ] User data backup, restore, export and deletion behaviour is documented and tested.

## 6. Current status

This repository contains design requirements only. It has not changed the phone's encryption, boot chain, recovery, partitions or SELinux policy. It does not yet produce a ROM image. Optional AI gateway, document storage and inference features are not implemented as Android services.
