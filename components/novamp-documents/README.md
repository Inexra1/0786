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

It also provides a pure-Rust import lifecycle model: bounded metadata validation,
SHA-256 digest encoding/decoding, explicit staging/ready/failed/deleting states,
and restart recovery actions. This model does not perform filesystem or database
operations; the Android/SQLite adapter must persist state transitions and execute
cleanup safely.

It does **not** open files, parse PDFs, perform OCR, connect to a live database,
or execute searches. A versioned SQLite schema is supplied separately at
`migrations/0001_initial.sql`; it defines document/page/chunk tables, foreign
keys, FTS5 synchronization triggers, and a view that exposes only ready
records. `tools/test-document-schema.py` exercises the schema with Python's
standard SQLite binding. This is a schema and integration-check artifact, not
a Rust storage adapter or Android persistence implementation. It also does not
choose universal resource limits: the Android integration must supply
measured/configured limits for the device and parser.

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

## Import lifecycle API

`ImportRecord::new` validates generated IDs, display metadata, media type, and
source-size bounds before an import is staged. The streaming importer supplies
the SHA-256 digest; this crate validates and encodes the 32-byte digest but does
not calculate hashes itself. `mark_ready` requires a positive page count and
a bounded extractor version. `mark_failed` accepts only a short stable error
code, not parser messages or document text. `begin_delete` is explicit, and
`recovery_action` tells the persistence adapter how to reconcile interrupted
imports after restart. Only `Ready` records may be exposed to retrieval.

These transitions are in-memory policy primitives. The SQL schema stores the
corresponding states, but no Rust transaction adapter yet coordinates the
in-memory model, SQLite commits, original-file moves, or startup recovery.

## Search API boundary

`SearchRequest::new` bounds user query length and result count, validates an
optional generated document ID, and converts ordinary text into quoted FTS5
terms joined with `AND`. Calling `into_plan()` produces a `SearchPlan` with
one of two static SQL statements: search across all ready documents, or search
within one validated document ID. The plan includes the FTS expression, optional
document ID, and result limit as separate values.

The SQLite adapter must bind values in placeholder order and must never
interpolate user input into SQL. The query joins FTS5 results to
`searchable_chunks`, so staging, failed, and deleting documents are excluded;
it orders by FTS5 relevance and then stable page/chunk order. The plan is only
a query contract: this crate still does not open SQLite, execute the query,
map rows into `SearchHit`, or implement persistent storage.

`SearchHit` carries the original document ID, display name, one-based page
number, chunk ordinal, and a bounded excerpt. Adapters should validate hits
before returning them to the answer layer.

## Tests

Run from this directory:

```sh
cargo test
cargo clippy --all-targets -- -D warnings
```

The repository-level SQLite schema checks run with:

```sh
python3 tools/test-document-schema.py
```
