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

A versioned SQLite schema is supplied at `migrations/0001_initial.sql`. It
defines document/page/chunk tables, foreign keys, FTS5 synchronization triggers,
and a view that exposes only ready records. The schema test
`tools/test-document-schema.py` exercises it using Python's standard SQLite
binding. This schema is not itself a Rust storage implementation.

The crate does **not** open files, parse PDFs, perform OCR, connect to a live
database, or execute searches. It does not choose universal resource limits:
the Android integration must supply measured/configured limits for the device
and parser.

## Prepare source pages

```rust
use novamp_documents::{
    prepare_passages, DocumentLimits, ExtractedPage, ExtractionKind,
};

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

## Import lifecycle

`ImportRecord::new` validates generated IDs, display metadata, media type, and
source-size bounds before an import is staged. The streaming importer supplies
the SHA-256 digest; this crate validates and encodes the 32-byte digest but does
not calculate hashes itself. `mark_ready` requires a positive page count and
a bounded extractor version. `mark_failed` accepts only a short stable error
code, not parser messages or document text. `begin_delete` is explicit, and
`recovery_action` describes what the persistence adapter must reconcile after
restart. Only ready records may be exposed to retrieval.

These are in-memory policy primitives. The SQL schema stores corresponding
states, but the adapter must coordinate database transactions and private file
operations.

## Search API boundary

`SearchRequest::new` bounds user query length and result count, validates an
optional generated document ID, and converts ordinary text into quoted FTS5
terms joined with `AND`. Calling `into_plan()` produces a `SearchPlan` with
one of two static SQL statements: search across all ready documents, or search
within one validated document ID. The plan exposes the FTS expression, optional
document ID, and result limit as separate bind values.

The SQLite adapter must bind values in placeholder order and must never
interpolate user input into SQL. The query joins FTS5 results to
`searchable_chunks`, so staging, failed, and deleting documents are excluded;
it orders by FTS5 relevance and then stable page/chunk order.

## Repository contract

`PreparedDocument::new` validates a complete, contiguous sequence of source
pages beginning at page one, preserves blank pages, and creates bounded
passages. It is the validated payload for a repository's atomic completion
operation.

`StorageKey` is a validated opaque identifier for the private original-file
store. It rejects separators, dots, display-name path fragments, and oversized
keys; adapters must still resolve it only inside their app-private storage root.

`DocumentRepository` defines the platform persistence boundary without
bringing SQLite or filesystem dependencies into this crate. Its contract
covers duplicate-digest detection during staging, atomic page/chunk insertion
and ready-state transition, stable failure codes, two-phase deletion, bounded
startup-recovery listing, and execution of validated search plans.

This is an interface and tested preparation model, **not yet a concrete SQLite
repository**. A production adapter still needs to implement each operation,
enforce transactions/foreign keys, bind every query parameter, validate
returned `SearchHit` values, and coordinate private blob cleanup. The original
files must remain outside the database and must never use display names as
filesystem paths.

## Tests

Run from this directory:

```sh
cargo test
cargo clippy --all-targets -- -D warnings
```

The repository-level SQLite checks run with:

```sh
python3 tools/test-document-schema.py
python3 tools/test-document-repository-contract.py
```

The second script is a standard-library SQLite reference harness. It exercises
unique-digest staging, including two independent connections racing to import
the same digest, duplicate detection, atomic completion rollback, ready-only
search visibility, recoverable states, and two-phase deletion. This is a test
contract—not the production Android/SQLite repository implementation.

### Database-enforced publication invariant

The v1 schema includes a `BEFORE UPDATE` trigger for the transition to
`ready`. It rejects publication unless the declared page count matches the
stored page rows and page numbering is contiguous from 1 through that count.
A second trigger rejects metadata deletion unless the row is first marked
`deleting`, preserving the required order: hide from search, remove/confirm
the external private blob, then delete the database row.
The repository must insert pages/chunks and perform the state transition in one
transaction. This guard prevents an incomplete import from becoming searchable
even if an adapter forgets its own precondition check. The schema test verifies
both rejection of an incomplete transition and successful publication after
the full page set is present.
