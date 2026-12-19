# Novamp Security and Data-Protection Requirements

**Status:** design requirements; not an implementation or a security certification.  
**Applies to:** Novamp AI OS, its model runtime, document library, local gateway, and optional cloud adapters.

## 1. Security objectives

Novamp is a personal, local-first AI appliance. Its security design must protect:

- Uploaded PDFs, notes, extracted text, indexes, prompts, and generated answers.
- Local API access and client identity on the home network.
- Model files, model metadata, configuration, and update integrity.
- Authentication credentials and any optional cloud-provider secrets.
- Availability of the phone's ordinary Android functions and user data.

The design must fail closed for access control and cloud transfer, while failing safely for optional AI capabilities.

## 2. Threat model

Assume that:

1. Other devices may be present on the same Wi-Fi network, including untrusted or compromised devices.
2. A local network is not automatically a trusted network.
3. Uploaded PDFs, images, filenames, metadata, and extracted text may be malformed or intentionally hostile.
4. Model files and downloaded updates may be corrupt, substituted, or incompatible.
5. The Android process may be killed, restarted, or run under memory pressure at any point.
6. The phone may be lost or physically accessed while powered off or locked.
7. A rooted or compromised Android installation can bypass ordinary application-level protections. Novamp must not claim to defend against a hostile kernel or a malicious root user.
8. Android properties and build fingerprints can be spoofed; they are not hardware attestation.

Out of scope for the first release: protection against a compromised boot chain, malicious firmware/vendor blobs, physical hardware attacks, and a fully compromised Wi-Fi router.

## 3. Data classification and storage

| Data | Default handling | Must not happen |
|---|---|---|
| Original user documents | Persistent private app data; retain originals separately from indexes | Upload to a cloud provider without per-use approval |
| Extracted text and page indexes | Private app data; reproducible from originals where practical | Treat index/cache cleanup as permission to delete originals |
| Prompts and responses | Keep only what is required for the active request or explicitly enabled history | Log full document contents or secrets by default |
| Model weights | Verify integrity before loading; store separately from user documents | Execute unverified model downloads as native code |
| Gateway credentials | Store using Android-supported secure storage where available | Commit credentials to Git, ROM images, logs, or browser code |
| Cloud API keys | User-provided, optional, protected storage | Embed keys in the app package or client-side web interface |
| Diagnostics | Minimize and redact; user-controlled export | Include device serials, tokens, document contents, or private paths by default |

Use app-private storage and Android sandboxing. Do not make shared external storage the default location for private library content. If the user explicitly exports a document, use Android's document picker/storage-access framework and make the export destination clear.

## 4. Encryption requirements

The current supplied Project Elixir fstab evidence indicates that internal userdata FBE and metadata encryption are not configured in the likely active fstab. This is a platform finding from the current ROM, not proof about every byte on the partition and not a statement that Novamp has implemented encryption.

For Novamp:

- Require a platform configuration that supports Android file-based encryption (FBE) for internal userdata.
- Evaluate metadata encryption as an explicit platform requirement, including kernel, key-management, init, recovery, and upgrade compatibility.
- Do not add fstab flags by guesswork. Validate the exact Android branch, device tree, kernel, Keymaster/KeyMint implementation, and recovery behavior.
- Use credential-encrypted storage for private documents and secrets that should be unavailable before the user unlocks the device.
- Keep device-encrypted storage to the minimum required for boot-time service metadata; do not place the document library or API credentials there.
- Verify encryption state after a clean installation and after an OTA/update path. A property string alone is not sufficient proof.
- Preserve a tested backup/restore procedure. Encryption changes must never be combined with an unverified recovery replacement or an unplanned userdata format.

No recovery flashing, data wipe, or encryption migration is authorized by this document.

## 5. Local gateway controls

The gateway must:

- Bind to the intended private LAN interface only when enabled. Do not bind to all interfaces by default.
- Have no public listener, port-forwarding setup, UPnP mapping, or remote relay by default.
- Require authentication for every API route, including health, status, upload, model management, and job cancellation. Only a minimal non-sensitive readiness probe may be unauthenticated if a later review explicitly approves it.
- Use a high-entropy per-install credential generated locally; show it once or provide a safe regeneration flow.
- Support credential rotation and immediate revocation of individual clients.
- Validate request size, content type, filename, path, and upload count before processing.
- Reject path traversal, archive extraction outside a dedicated staging directory, and arbitrary filesystem paths supplied by clients.
- Apply bounded upload sizes, bounded request queues, timeouts, and rate limits.
- Avoid exposing model files, arbitrary shell execution, package-manager access, or Android debugging interfaces through the gateway.
- Return generic external errors while keeping sanitized diagnostics locally.

For browser clients, protect against cross-origin request abuse. Do not rely on CORS as authentication. Do not expose a bearer credential to third-party scripts or store it in a URL.

## 6. Document and model ingestion

Treat every imported file and every model as untrusted input.

- Store uploads in a staging area with generated internal identifiers; never use the supplied filename as a filesystem path.
- Enforce file-size, page-count, decompression, image-dimension, and processing-time limits.
- Parse PDFs and images in a restricted worker process where feasible. A parser crash must not crash the gateway or corrupt the persistent library.
- Do not execute scripts, macros, embedded launch actions, or arbitrary attachments from documents.
- Keep OCR and extraction outputs associated with the source document and page number.
- Verify downloaded model checksums against a trusted manifest obtained over authenticated transport. Record model name, format, quantization, source, version, and digest.
- Do not load a model until its file is complete and integrity checks pass.
- Separate model cache deletion from user-document deletion.

## 7. Cloud fallback boundary

Cloud adapters are disabled by default.

Before a cloud request is sent, the user must be shown:

- The provider and model/service.
- The exact content category to be sent (prompt, selected excerpts, image, or other payload).
- Whether an uploaded document or personal data is included.
- Any known cost or usage implication.

Require a specific approval for each transfer of document-derived content. Never send an entire book automatically when a few selected passages are sufficient. A global cloud preference may enable the adapter, but it must not silently authorize sending the document library.

If the network is unavailable or consent is absent, remain local and report the limitation.

## 8. Process privileges and Android integration

- Normal Novamp operation must not require Magisk, root, shell access, or writable system partitions.
- Run the gateway and inference worker under an ordinary app UID or a narrowly scoped service identity.
- Do not request device-admin, accessibility, VPN, SMS, contacts, call-log, or location permissions for the AI appliance core.
- Keep model execution separate from network request parsing.
- Do not expose JNI/native interfaces to untrusted web content.
- Use Android's supported storage and lifecycle APIs; do not depend on hidden APIs or direct writes to kernel sysfs for normal operation.
- If a privileged platform service is later justified, document its exact Binder/API surface, SELinux domain, allowed operations, and threat rationale before implementation.

## 9. Logging, diagnostics, and retention

Default logs may contain event type, coarse duration, model identifier, queue state, error category, and resource measurements. They must not contain full prompts, document excerpts, credentials, authorization headers, or raw uploaded files.

Provide a user-controlled diagnostic export with a preview/redaction step. Keep raw device captures outside source control. Define retention and deletion behavior for request history, imported documents, derived indexes, and logs separately.

## 10. Security acceptance checklist

A release candidate is not security-complete until these checks pass:

- [ ] Fresh installation confirms the intended FBE and metadata-encryption state using platform-appropriate verification.
- [ ] Recovery can restore user data using the documented procedure; no encryption migration is attempted without a tested rollback.
- [ ] Gateway is unreachable from an external network and is not listening when disabled.
- [ ] Every sensitive route rejects missing, invalid, expired, and revoked credentials.
- [ ] Upload fuzz/negative tests cover malformed PDFs, oversized files, traversal filenames, and interrupted uploads.
- [ ] Parser or inference-worker failure does not expose files or leave the scheduler permanently blocked.
- [ ] Model integrity mismatch prevents loading.
- [ ] Logs and diagnostic exports contain no document content or secrets.
- [ ] Cloud adapter sends nothing without explicit approval and reports exactly what is sent.
- [ ] Normal operation works without root.
- [ ] App data backup, restore, export, and deletion behavior is documented and tested.

## 11. Current implementation status

The repository currently contains Rust request routing, scheduling, orchestration, and memory-admission foundations with mock backend tests. It does not yet contain the Android gateway, authentication, encrypted document library, concrete inference backend, cloud consent UI, or platform encryption changes. These requirements must not be described as implemented until code and tests demonstrate them.
