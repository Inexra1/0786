# Novamp AI Document-Library Design

**Status:** implementation specification; no database or parser is implemented by this document.
**Scope:** private PDF/text library, extracted pages, searchable chunks, and source-page citations.

## 1. Design goals

- Work offline after import.
- Preserve the original file independently from extracted text and indexes.
- Return citations to the original document and one-based PDF page number.
- Make import, re-index, and deletion crash-safe and repeatable.
- Keep storage and query costs bounded for a 4 GB-class device.
- Avoid a resident embedding model or vector database in the first release.

The first implementation should use SQLite with FTS5. Keyword retrieval is the baseline; semantic retrieval can be evaluated later as an optional, measured feature.

## 2. Storage boundary

Use an app-private credential-encrypted directory for originals and derived data. The Android adapter should resolve the directory and pass an authorized handle or opaque document ID to native code. The native core must never accept a client-supplied absolute path.

Suggested logical layout:

- `documents/original/<document-id>`: original bytes, immutable after successful import.
- `documents/staging/<import-id>`: incomplete imports; removed after recovery/expiry.
- `documents/index/library.sqlite`: metadata, pages, chunks, FTS index.
- `documents/tmp/<job-id>`: bounded temporary extraction output.

Do not put document contents, extracted text, credentials, or database files in shared external storage or diagnostic logs.

## 3. SQLite schema

Use migrations tracked by an integer schema version. Enable foreign keys on every connection. Use parameterized SQL only.

```sql
CREATE TABLE documents (
  id TEXT PRIMARY KEY,
  sha256 TEXT NOT NULL UNIQUE,
  display_name TEXT NOT NULL,
  media_type TEXT NOT NULL,
  byte_size INTEGER NOT NULL CHECK (byte_size >= 0),
  page_count INTEGER NOT NULL DEFAULT 0 CHECK (page_count >= 0),
  state TEXT NOT NULL CHECK (state IN ('staging','ready','failed','deleting')),
  imported_at INTEGER NOT NULL,
  extractor_version TEXT,
  last_error_code TEXT
);

CREATE TABLE pages (
  document_id TEXT NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
  page_number INTEGER NOT NULL CHECK (page_number > 0),
  extracted_text TEXT NOT NULL,
  extraction_kind TEXT NOT NULL CHECK (extraction_kind IN ('text','ocr','empty')),
  PRIMARY KEY (document_id, page_number)
);

CREATE TABLE chunks (
  id INTEGER PRIMARY KEY,
  document_id TEXT NOT NULL,
  page_number INTEGER NOT NULL,
  ordinal INTEGER NOT NULL CHECK (ordinal >= 0),
  text TEXT NOT NULL,
  FOREIGN KEY (document_id, page_number)
    REFERENCES pages(document_id, page_number) ON DELETE CASCADE,
  UNIQUE (document_id, page_number, ordinal)
);

CREATE VIRTUAL TABLE chunk_fts USING fts5(
  text,
  content='chunks',
  content_rowid='id',
  tokenize='unicode61'
);
```

Maintain FTS rows using transactional insert/delete/update triggers or explicit index operations in the same transaction as chunk changes. Add a migration test that rebuilds FTS from `chunks` and verifies the same query results.

## 4. Import state machine

1. Android document picker grants access to one selected source.
2. Copy bytes to a generated staging ID; do not trust the supplied filename as a path.
3. Enforce byte-size limits while copying, not only after the copy completes.
4. Calculate SHA-256 while streaming. Reject unsupported or mismatched content types.
5. If the digest already exists in a ready document, report the existing document rather than duplicating it.
6. Insert a `staging` metadata row and parse into bounded page records.
7. Commit pages, chunks, FTS changes, page count, extractor version, and `ready` state transactionally.
8. Atomically move the staged original into its final private location, or use a recoverable journal so a crash between file and database operations can be reconciled.
9. On failure, preserve a small error code, remove partial derived rows, and clean staging data after recovery policy permits.

A document must not become visible to search until its state is `ready`. Interrupted imports must be discoverable and safely resumable or removable at next startup.

## 5. Chunking and retrieval

- Preserve one-based source page numbers regardless of chunk boundaries.
- Chunk within each page initially; do not merge across pages in the first version.
- Use deterministic character/token bounds and a small overlap only if measurements show it improves retrieval.
- Cap chunks per page and total extracted characters per document.
- Search FTS with parameterized queries and a bounded result count.
- Rank using FTS relevance plus deterministic tie-breakers (document ID, page number, ordinal).
- Return source title, document ID, page number, and a short excerpt. The answer generator must not invent page citations absent from retrieved records.
- If no relevant indexed text exists, report that rather than silently sending the entire PDF to a model.

OCR is a separate on-demand path for pages with empty or insufficient text. OCR output must retain the original page number and extraction-kind metadata.

## 6. Deletion and consistency

Deletion is a two-phase operation:

1. Mark the document `deleting` and make it unavailable to new retrieval queries.
2. In one database transaction, delete FTS entries, chunks, pages, and document metadata using foreign-key cascades.
3. Remove the original file and temporary derivatives.
4. Reconcile interrupted deletions at startup.

The UI must distinguish deleting an index from deleting the original document. The initial product should expose one clear “delete document and its derived data” action, with confirmation. Do not leave orphaned FTS rows or silently retain originals.

## 7. Resource and hostile-input limits

Initial limits must be configurable and conservative; exact values should be chosen from device measurements, not guessed. Enforce:

- Maximum source bytes and page count.
- Maximum extracted characters per page and per document.
- Maximum image dimensions and decoded pixel count for OCR.
- Parser wall-clock deadline and cancellation checks between pages.
- Maximum temporary disk usage and concurrent imports (start with one).
- Maximum query length and returned passages.
- Safe handling of encrypted/password-protected PDFs, malformed cross-reference tables, embedded files, and decompression-heavy inputs.

Treat parser output as untrusted text. Do not execute PDF actions, scripts, attachments, or embedded media. Prefer a maintained parser with a clear license and a test corpus; isolate it from the network and gateway.

## 8. Backup, restore, and rebuild

- Back up originals and the SQLite database as a consistent set.
- Use SQLite's online backup API or a controlled checkpoint/close sequence; do not copy a live database file blindly.
- Record schema version and extractor version.
- A missing/corrupt index should be rebuildable from originals without losing the source documents.
- Restore must validate hashes and foreign-key integrity before making the library available.
- Deleting a document must also remove its index records and temporary derivatives.

## 9. Acceptance tests

- Duplicate content is detected by digest even when display filenames differ.
- Interrupted copy, parser failure, database-full, and process death never expose a partial document as ready.
- Every returned passage maps to the correct original one-based page.
- FTS rebuild produces equivalent search results.
- Deletion removes source metadata, page/chunk rows, FTS rows, original bytes, and temporary files.
- Malformed and oversized PDFs are rejected within resource limits.
- Library remains searchable offline and after process restart.
- Logs contain no source text, full filesystem paths, or credentials.

## 10. Explicit non-goals for the first implementation

- Vector database, embeddings, semantic reranking, cloud indexing, multi-user document sharing, and automatic OCR of every page.
- Parsing arbitrary archive formats or executing embedded content.
- Claiming encryption at rest until the selected Android platform's userdata encryption is independently verified.

This specification is a design artifact only. It does not mean SQLite, FTS5, PDF parsing, OCR, backup, or document deletion has been implemented or device-tested.
