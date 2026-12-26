# Novamp Wi-Fi host/client architecture

## Decision

The Redmi Note 6 Pro is the inference host. A second phone is a client and sends prompts over the same trusted Wi-Fi network. The model weights stay on the Redmi; the client does not download or run a model.

## Host responsibilities

- Download and store one small quantized model locally.
- Load the model into the native inference runtime.
- Start an authenticated HTTP service on port 8765 only after the user presses **Start server**.
- Keep the service alive with a foreground notification while it is running.
- Stop inference and release native resources when the host is stopped.

## Host states

The host screen shows only what the service has actually reached:

- **Stopped**: no service running; model released.
- **Starting**: foreground service is up; checking the model file and Wi-Fi address.
- **Loading**: loading the selected GGUF into native memory through `ModelRuntime`.
- **Ready**: model resident, port 8765 bound, and an authenticated loopback `GET /health` succeeded.
- **Failed**: shows the reason (model missing, no Wi-Fi, model load failed, port in use). The model is released and the service stops.

## Model catalog and residency

- `ModelCatalog` is the single source of model metadata (id, label, LIGHT/HEAVY tier, estimated resident MB, file name, download URL). Swift (Qwen3 0.6B Q4_K_M, LIGHT), Smart (Qwen3 1.7B Q4_K_M, HEAVY), and Genius (Qwen3 4B Q4_K_M, HEAVY) are downloadable in-app; compact vision models (SmolVLM 500M, Qwen2.5-VL 3B, each with its `mmproj` projector) and Llama 3.2 1B are catalogued as experimental/sideload-only and are not offered for download yet. No weights are committed to Git.
- `ModelRuntime` is the only object that talks to the native llama.cpp bridge. Local chat and the Wi-Fi host both use it. The native bridge now keeps numbered slots (one per handle) and `ModelRuntime` tracks which slots are resident, behind the same mutex that serializes loads and generations.
- Residency policy (`ModelResidencyPolicy`): at most one HEAVY model is resident (loading one evicts everything else, least-recently-used first); multiple LIGHT models may coexist only while the estimated-MB sum fits the device RAM budget (50% of total RAM, clamped 768–3072 MB) and the 2-slot LIGHT limit, otherwise LRU LIGHT models are evicted. A model larger than the whole budget is rejected with a reason instead of being loaded to OOM.
- Host model-pinning is unchanged: while the host is serving, its slot is pinned and local chat cannot load any other model — it shows an error asking you to stop hosting first. A pinned slot is never an eviction candidate for local chat; only a new host start may replace the pin. Local chat Stop still cannot cancel a Wi-Fi request.
- Local chat and remote requests are serialized. A remote request waits up to 60 seconds for a running local generation, then returns HTTP 503 "busy".

## Client contract

- Health check: `GET /health`
- Chat: `POST /v1/chat/completions`
- Authentication: `Authorization: Bearer <4-digit host PIN>` — a zero-padded numeric PIN (`0000`–`9999`) generated once per install with `SecureRandom`, shown on the host phone, and entered on the client's numeric Connect field (digits only, max 4, trimmed before use). The PIN is compared in constant time (`MessageDigest.isEqual`). The previous 48-character access tokens are no longer accepted; installs migrate to a PIN automatically.
- Chat body accepts either `{"prompt":"..."}` or an OpenAI-style `{"messages":[{"role":"user","content":"..."}]}`. Only user and assistant turns are used; client-supplied system messages are ignored.
- Optional `"novamp_agent"` field: one of `master`, `reasoning`, `vision`, `library`, `language`, `voice`. Unknown or missing values run as `master`.
- Response: the standard `choices[0].message.content` plus a `novamp` object:
  `{"executed_on":"host","executed_agent":"reasoning","agent_name":"Reasoning AI","model_tier":"swift"}`.
  The client labels replies from `agent_name`, so a label always names the agent whose instruction actually ran.
- Request bodies require `Content-Length` and are capped at 64 KiB before NanoHTTPD parses them; the user prompt is capped at 6000 characters. Oversized requests receive HTTP 413 rather than silent truncation. The last 4 history turns are kept, with each turn capped at 600 characters, to limit context use.
- Local chat Stop only cancels a local-chat generation; it cannot interrupt a Wi-Fi host request. Host and local generation share the native mutex, and host requests return HTTP 503 if they cannot acquire it within 60 seconds.
- Host addresses are normalized before use (`NovampHostUrl`): surrounding whitespace and trailing slashes are trimmed, `http://` is prepended when no scheme is present, the default port 8765 is filled in, and a pasted `/health` or `/v1/chat/completions` suffix is reduced to the base. Bare `192.168.1.10:8765` input therefore works everywhere; https, embedded credentials, other ports, and stray paths are rejected with an explanatory message.
- Attachments: the permanent `+` button beside Send (all tiers, local and Connect mode) copies each picked file into the persistent media vault (`files/novamp_media/<id>/` + `metadata.json`: original/display name, MIME, SHA-256, size, timestamp). Messages store media ids, never picker URIs, so later local turns re-read vault files; remote turns send the bounded extracted text within the host's 6,000-character prompt limit. PDFs are auto-renamed in the vault from their first heading (page-1 text, OCR fallback; `originalName` is preserved in metadata and shown on the chip).
- Image attachments currently use local text extraction/OCR and hand the extracted text to the selected agent; no image-understanding model is included in this two-phone milestone.
- This initial API returns a complete response; streaming and conversation persistence are later improvements.

## Safety and privacy boundaries

- No cloud inference endpoint.
- No remote file-system, shell, or arbitrary command endpoint.
- The 4-digit PIN is generated per installation and must be shared intentionally with the client. With only 10,000 possible PINs it can be guessed by brute force on the LAN, so treat it as a trusted-home-Wi-Fi pairing convenience only: never expose port 8765 to untrusted networks or the internet, and stop hosting when you are done.
- Use only on a trusted private Wi-Fi network. The initial HTTP transport is not encrypted; do not expose the port to the public internet or use it on untrusted networks.
- At most one HEAVY model is resident on the host, and LIGHT models only within the RAM budget/slot limits described above. The host's pinned model cannot be swapped by local chat while hosting.
- Downloads go to a `.part` temp file and are renamed only after the full size is received. Cancel or failure deletes the temp file. The optional SHA-256 check warns on mismatch but keeps the file, so custom GGUF builds remain usable for personal testing.

## Remaining work

1. Add a client connection screen and HTTP client in the same APK.
2. Add a pairing flow so the host address and PIN can be transferred safely (today the PIN is read from the host screen and typed into the Connect screen).
3. Verify foreground-service behavior and inference on Android 10 / Snapdragon 636.
4. Measure memory, heat, battery use and response speed on the actual Redmi.
5. Add streaming only after basic request/response is stable.
