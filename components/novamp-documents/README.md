# novamp-documents

A dependency-free Rust core for validating extracted document pages and
preparing bounded, deterministic, page-local passages for indexing.

## Scope

This crate accepts page text from a platform PDF/OCR adapter. It:

- enforces caller-supplied page, per-page character, total-character, chunk, and passage limits;
- checks page-number ordering and extraction-kind consistency;
- preserves one-based source page numbers on every passage;
- splits each page independently, with deterministic overlap;
- handles Unicode text without slicing invalid UTF-8.

It does **not** open files, parse PDFs, perform OCR, store documents, create a
SQLite/FTS index, or execute searches. It also does not choose universal
resource limits: the Android integration must supply measured/configured
limits for the device and parser.

## Use

```rust
use novamp_documents::{prepare_passages, DocumentLimits, ExtractedPage, ExtractionKind};

let limits = DocumentLimits {
    max_pages: 200,
    max_chars_per_page: 20_000,
    max_total_chars: 500_000,
    chunk_chars: 1_200,
    overlap_chars: 120,
    max_chunks_per_page: 32,
};

let pages = vec![ExtractedPage {
    page_number: 1,
    kind: ExtractionKind::Text,
    text: "Extracted text from page one".to_owned(),
}];

let passages = prepare_passages(&pages, limits)?;
# Ok::<(), novamp_documents::PrepareError>(())
```

The values above are illustrative API usage only, not a validated Redmi Note 6
Pro configuration. Production limits must be selected from parser and device
measurements.

## Tests

Run from this directory:

```sh
cargo test
cargo clippy --all-targets -- -D warnings
```
