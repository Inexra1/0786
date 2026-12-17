# Model and Runtime Evaluation

## Selection principles

- Prefer compact quantized models with permissive, verified licensing for the intended distribution.
- Treat each model as a candidate until its exact artifact, tokenizer, prompt template, runtime, and licence are checked.
- Measure peak RAM, load time, tokens/second, context behaviour, heat, and stability on the actual phone.
- Do not load every specialist at once.

## Initial candidates (not yet device-validated)

| Capability | Candidate | Intended role | Status |
|---|---|---|---|
| General language/reasoning | Qwen2.5-1.5B-Instruct, GGUF quantized | General explanations and routing support when needed | Candidate; test runtime and quality |
| Mathematics | Qwen2.5-Math-1.5B-Instruct, GGUF quantized | Maths specialist, loaded on demand | Candidate; test exact GGUF and quality |
| OCR | PaddleOCR mobile models (PP-OCR family) | Printed page and image text extraction | Candidate; verify Android API/dependencies and model footprint |
| Vision-language | SmolVLM-500M-Instruct, compatible GGUF path | Optional image/diagram understanding | Experimental; do not make a required dependency before tests |
| Deterministic tools | Native calculator, unit conversion, formula checks | Arithmetic and consistency validation | Required engineering component |

## Runtime strategy

- Build the ARM64 inference runtime with a minimum Android API level of 28 where supported, then validate it on the selected Android 10/API 29 or Android 11/API 30 system. The runtime's minimum API level and the operating system's API level are separate decisions.
- Use one model process at a time initially; add parallelism only if measured memory headroom permits.
- Reuse loaded model instances across authenticated clients.
- Unload idle specialists and maintain a configurable reserve for Android and the gateway.
- Keep model artifacts in a dedicated model directory, separate from uploaded PDFs and indexes.

## Evaluation protocol

For each exact model artifact, record:

- Source URL, revision, licence, file size, quantization, and checksum.
- Runtime version, build flags, Android API level, and ABI.
- Peak resident memory during load and inference.
- Load/unload time and tokens per second.
- Prompt/context length and output quality on a fixed test set.
- Temperature, charging state, and throttling behaviour.
- Crash/restart behaviour and whether memory is returned after unload.

## Quality and evidence

- Use retrieved textbook passages for grounding, not model fine-tuning as the default.
- Cite book title, edition if known, chapter, and page.
- Validate arithmetic with deterministic code where possible.
- Validate units and dimensions for science problems.
- A second model may critique a result, but agreement between two models is not proof of correctness.
- Clearly flag missing, ambiguous, or conflicting source material.

## Licensing and privacy gates

Before bundling any model, verify the exact model card and licence for the chosen revision and quantization. Do not assume all variants share the same terms. Keep optional cloud adapters disabled by default and never embed API keys in the repository.
