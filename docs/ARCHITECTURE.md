# System Architecture

## 1. Design objective

Build a local-first AI appliance on the Redmi Note 6 Pro. The phone hosts the models, document library, orchestration service, and local API. Other devices connect over the same trusted Wi-Fi network. The expected load is one primary client and at most one occasional secondary client.

## 2. High-level components

1. **Local gateway** — authenticated HTTP interface, request validation, upload handling, streaming responses, and client priorities.
2. **Council manager (master orchestrator)** — classifies a request, selects one or more specialists, plans the task, collects results, and produces a combined answer. It must be lightweight; it must not require a large model to remain resident.
3. **Scheduler and model manager** — owns the inference queue, loads/unloads model processes, enforces memory budgets, and gives the primary client priority.
4. **Specialist engines** — general language model, mathematics model, OCR, optional vision-language model, and deterministic calculator/validators.
5. **Document intelligence engine** — imports PDFs, extracts text and page images, indexes chunks and metadata, retrieves relevant passages, and returns book/page citations.
6. **Persistent storage** — model files, uploaded source documents, extracted text, indexes, settings, logs, and temporary cache kept in separate managed locations.
7. **Optional cloud adapters** — provider-specific APIs behind an explicit consent and privacy boundary.

## 3. Request flow

1. Client authenticates to the local gateway.
2. Gateway validates request size/type and assigns client priority.
3. Council manager determines intent and required capabilities.
4. Scheduler checks available memory and queues work.
5. Required local specialist(s) are loaded on demand; unnecessary models remain unloaded.
6. Document retrieval and deterministic tools supply evidence/calculations where relevant.
7. Reviewer checks arithmetic, units, citations, and contradictions where feasible.
8. Gateway streams the response and records minimal operational telemetry.
9. Model manager unloads idle specialists and restores the configured memory reserve.

## 4. Memory and concurrency policy

- Never launch a separate copy of the same model for each client.
- Prefer one shared inference service and a bounded request queue.
- Primary client has priority; secondary work waits when memory or thermal headroom is low.
- Heavy specialist models run sequentially by default. Parallel execution is allowed only after measurements prove sufficient headroom.
- Enforce memory thresholds, request timeouts, cancellation, and recovery after process failure.
- Treat model file size and runtime memory as different measurements.

## 5. Document library

PDFs are persistent user data, not model weights. Import once, retain originals, and build reusable page-aware indexes. Retrieval should return source title, page number, and relevant passage. Figures, tables, and equations need page-image fallback when text extraction is insufficient. Re-index only changed or newly imported documents.

## 6. Network and privacy

- Local-network-only by default; no public listener or port forwarding by default.
- Authentication required even on the home network.
- Cloud fallback is off unless the user enables it or approves a specific request.
- Show which provider will receive data before sending it.
- Never send a full textbook or private document automatically; send only the minimum selected excerpts after explicit approval.
- API keys must be stored outside source control and never embedded in the ROM or browser client.
- Treat all LAN clients and imported files as untrusted until authenticated and validated.
- Keep private documents in app-private, credential-encrypted storage; do not expose arbitrary filesystem paths through the API.
- See [Security and Data-Protection Requirements](SECURITY-AND-DATA-PROTECTION.md) for the threat model, encryption gates, upload controls, and release checklist.

## 7. Platform boundary

Android 10 / API 29 on the tulip-specific LineageOS 17.1 device tree is the provisional first platform candidate. Android 11 / API 30 on LineageOS 18.1 is the close alternative; Android 9 / API 28 remains a fallback, not the default target. This is a research recommendation, not a boot-tested selection. Keep OS-specific services behind interfaces so inference and document layers can be tested independently. Android Go/low-RAM configuration does not guarantee a particular free-RAM amount. Confirm the actual phone baseline, kernel, vendor files, partition layout, graphics, Wi-Fi, storage, and recovery path before building or flashing.

## 8. Android integration boundary

The Android app/service owns lifecycle, user permissions, storage grants, network binding, and notifications. Rust crates remain platform-neutral and own request routing, queue policy, model lifecycle, and memory admission. The inference engine is a replaceable backend. Normal operation must not require root. The initial implementation should use an ordinary app UID and bound service; a privileged Binder service or separate native daemon requires a measured, documented reason.

See [Android Runtime Integration Plan](ANDROID-RUNTIME-INTEGRATION.md) for the proposed process boundary, API surface, service lifecycle, and implementation gates.

## 9. Reliability and observability

Record model load time, peak and idle memory, token throughput, queue wait, OCR latency, temperature, battery/charging state, and crash/restart events. Avoid logging document contents or API secrets. Provide a safe degraded mode if a specialist fails.
