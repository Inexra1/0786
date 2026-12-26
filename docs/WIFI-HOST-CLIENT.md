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

## Model ownership

- `ModelRuntime` is the only object that talks to the native llama.cpp bridge. Local chat and the Wi-Fi host both use it.
- Only one model is resident at a time. While the host is serving, local chat cannot load a different model; it shows an error asking you to stop hosting first.
- Local chat and remote requests are serialized. A remote request waits up to 60 seconds for a running local generation, then returns HTTP 503 "busy".

## Client contract

- Health check: `GET /health`
- Chat: `POST /v1/chat/completions`
- Authentication: `Authorization: Bearer <host token>` (compared in constant time)
- Chat body accepts either `{"prompt":"..."}` or an OpenAI-style `{"messages":[{"role":"user","content":"..."}]}`. Only user and assistant turns are used; client-supplied system messages are ignored.
- Optional `"novamp_agent"` field: one of `master`, `reasoning`, `vision`, `library`, `language`, `voice`. Unknown or missing values run as `master`.
- Response: the standard `choices[0].message.content` plus a `novamp` object:
  `{"executed_on":"host","executed_agent":"reasoning","agent_name":"Reasoning AI","model_tier":"swift"}`.
  The client labels replies from `agent_name`, so a label always names the agent whose instruction actually ran.
- Request bodies require `Content-Length` and are capped at 64 KiB before NanoHTTPD parses them; the user prompt is capped at 6000 characters. Oversized requests receive HTTP 413 rather than silent truncation. The last 4 history turns are kept, with each turn capped at 600 characters, to limit context use.
- Local chat Stop only cancels a local-chat generation; it cannot interrupt a Wi-Fi host request. Host and local generation share the native mutex, and host requests return HTTP 503 if they cannot acquire it within 60 seconds.
- Image attachments currently use local text extraction/OCR and hand the extracted text to the selected agent; no image-understanding model is included in this two-phone milestone.
- This initial API returns a complete response; streaming and conversation persistence are later improvements.

## Safety and privacy boundaries

- No cloud inference endpoint.
- No remote file-system, shell, or arbitrary command endpoint.
- Token is generated per installation and must be shared intentionally with the client.
- Use only on a trusted private Wi-Fi network. The initial HTTP transport is not encrypted; do not expose the port to the public internet or use it on untrusted networks.
- Only one model is loaded on the host.
- Downloads go to a `.part` temp file and are renamed only after the full size is received. Cancel or failure deletes the temp file. The optional SHA-256 check warns on mismatch but keeps the file, so custom GGUF builds remain usable for personal testing.

## Remaining work

1. Add a client connection screen and HTTP client in the same APK.
2. Add a pairing flow so the host address and token can be transferred safely.
3. Verify foreground-service behavior and inference on Android 10 / Snapdragon 636.
4. Measure memory, heat, battery use and response speed on the actual Redmi.
5. Add streaming only after basic request/response is stable.
