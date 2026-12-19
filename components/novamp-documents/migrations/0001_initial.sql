-- Novamp AI document library schema v1.
-- Apply each migration inside a transaction with PRAGMA foreign_keys=ON.
-- The application must bind all values and must never interpolate user input.

CREATE TABLE IF NOT EXISTS schema_migrations (
    version INTEGER PRIMARY KEY,
    applied_at_utc TEXT NOT NULL
);

CREATE TABLE documents (
    id TEXT PRIMARY KEY,
    sha256 BLOB NOT NULL UNIQUE CHECK (length(sha256) = 32),
    display_name TEXT NOT NULL CHECK (length(trim(display_name)) BETWEEN 1 AND 240),
    media_type TEXT NOT NULL CHECK (media_type IN ('application/pdf', 'text/plain')),
    byte_size INTEGER NOT NULL CHECK (byte_size > 0),
    page_count INTEGER NOT NULL DEFAULT 0 CHECK (page_count >= 0),
    state TEXT NOT NULL CHECK (state IN ('staging', 'ready', 'failed', 'deleting')),
    storage_key TEXT NOT NULL UNIQUE,
    imported_at_utc TEXT NOT NULL,
    extractor_version TEXT,
    last_error_code TEXT,
    CHECK (
        (state = 'ready' AND page_count > 0 AND extractor_version IS NOT NULL AND last_error_code IS NULL)
        OR state = 'staging'
        OR (state = 'failed' AND last_error_code IS NOT NULL)
        OR state = 'deleting'
    )
);

CREATE INDEX documents_state_imported_idx
    ON documents(state, imported_at_utc DESC);

-- A document cannot become visible until its complete, contiguous page set
-- has been committed in the same transaction.
CREATE TRIGGER documents_ready_requires_complete_pages
BEFORE UPDATE OF state ON documents
WHEN new.state = 'ready' AND old.state != 'ready'
BEGIN
    SELECT CASE
        WHEN new.page_count < 1
          OR (SELECT count(*) FROM pages WHERE document_id = new.id) != new.page_count
          OR (SELECT min(page_number) FROM pages WHERE document_id = new.id) != 1
          OR (SELECT max(page_number) FROM pages WHERE document_id = new.id) != new.page_count
        THEN RAISE(ABORT, 'ready document requires complete contiguous pages')
    END;
END;

-- Require the explicit deleting state before metadata removal. The platform
-- adapter must remove/confirm absence of the external blob before this DELETE.
CREATE TRIGGER documents_delete_requires_deleting_state
BEFORE DELETE ON documents
WHEN old.state != 'deleting'
BEGIN
    SELECT RAISE(ABORT, 'document must be marked deleting before removal');
END;

CREATE TABLE pages (
    document_id TEXT NOT NULL,
    page_number INTEGER NOT NULL CHECK (page_number > 0),
    extracted_text TEXT NOT NULL,
    extraction_kind TEXT NOT NULL CHECK (extraction_kind IN ('text', 'ocr', 'empty')),
    PRIMARY KEY (document_id, page_number),
    FOREIGN KEY (document_id) REFERENCES documents(id) ON DELETE CASCADE,
    CHECK (extraction_kind != 'empty' OR length(trim(extracted_text)) = 0)
);

CREATE TABLE chunks (
    id INTEGER PRIMARY KEY,
    document_id TEXT NOT NULL,
    page_number INTEGER NOT NULL,
    ordinal INTEGER NOT NULL CHECK (ordinal >= 0),
    text TEXT NOT NULL CHECK (length(trim(text)) > 0),
    FOREIGN KEY (document_id, page_number)
        REFERENCES pages(document_id, page_number) ON DELETE CASCADE,
    UNIQUE (document_id, page_number, ordinal)
);

CREATE INDEX chunks_document_page_idx
    ON chunks(document_id, page_number, ordinal);

CREATE VIRTUAL TABLE chunk_fts USING fts5(
    text,
    content='chunks',
    content_rowid='id',
    tokenize='unicode61'
);

CREATE TRIGGER chunks_ai AFTER INSERT ON chunks BEGIN
    INSERT INTO chunk_fts(rowid, text) VALUES (new.id, new.text);
END;

CREATE TRIGGER chunks_ad AFTER DELETE ON chunks BEGIN
    INSERT INTO chunk_fts(chunk_fts, rowid, text)
    VALUES ('delete', old.id, old.text);
END;

CREATE TRIGGER chunks_au AFTER UPDATE OF text ON chunks BEGIN
    INSERT INTO chunk_fts(chunk_fts, rowid, text)
    VALUES ('delete', old.id, old.text);
    INSERT INTO chunk_fts(rowid, text) VALUES (new.id, new.text);
END;

-- Search queries must join documents and require state='ready'. This view
-- provides a safe default surface that hides staging/failed/deleting records.
CREATE VIEW searchable_chunks AS
SELECT
    chunks.id AS chunk_id,
    chunks.document_id,
    documents.display_name,
    chunks.page_number,
    chunks.ordinal,
    chunks.text
FROM chunks
JOIN documents ON documents.id = chunks.document_id
WHERE documents.state = 'ready';

INSERT INTO schema_migrations(version, applied_at_utc)
VALUES (1, strftime('%Y-%m-%dT%H:%M:%fZ', 'now'));
