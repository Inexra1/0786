#!/usr/bin/env python3
"""Exercise Novamp document-library SQLite schema using Python's stdlib."""
from pathlib import Path
import sqlite3

ROOT = Path(__file__).resolve().parents[1]
SCHEMA = ROOT / "components" / "novamp-documents" / "migrations" / "0001_initial.sql"

db = sqlite3.connect(":memory:")
db.execute("PRAGMA foreign_keys = ON")
db.executescript(SCHEMA.read_text(encoding="utf-8"))

assert db.execute("SELECT version FROM schema_migrations").fetchone() == (1,)

digest = bytes.fromhex("ab" * 32)
db.execute(
    """INSERT INTO documents
       (id, sha256, display_name, media_type, byte_size, page_count, state,
        storage_key, imported_at_utc, extractor_version)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
    ("doc1", digest, "Physics.pdf", "application/pdf", 4096, 2, "staging",
     "original/doc1", "2026-12-19T00:00:00Z", None),
)
db.execute(
    "INSERT INTO pages VALUES (?, ?, ?, ?)",
    ("doc1", 1, "Newton laws and motion", "text"),
)
db.execute(
    "INSERT INTO chunks(document_id, page_number, ordinal, text) VALUES (?, ?, ?, ?)",
    ("doc1", 1, 0, "Newton laws and motion"),
)

# The database rejects publication until every declared page exists.
try:
    db.execute("UPDATE documents SET state = 'ready', extractor_version = ? WHERE id = ?",
               ("pdftext-1", "doc1"))
except sqlite3.IntegrityError:
    pass
else:
    raise AssertionError("incomplete document was allowed to become ready")

assert db.execute(
    "SELECT count(*) FROM chunk_fts WHERE chunk_fts MATCH 'Newton'"
).fetchone() == (1,)

# Search is parameterized, page-cited, and works with Hindi and accented text.
db.execute(
    "INSERT INTO pages VALUES (?, ?, ?, ?)",
    ("doc1", 2, "कक्षा गति गुरुत्वाकर्षण बल café physics", "text"),
)
db.execute(
    "INSERT INTO chunks(document_id, page_number, ordinal, text) VALUES (?, ?, ?, ?)",
    ("doc1", 2, 0, "कक्षा गति गुरुत्वाकर्षण बल café physics"),
)

db.execute(
    "UPDATE documents SET state = 'ready', extractor_version = ? WHERE id = ?",
    ("pdftext-1", "doc1"),
)

assert db.execute(
    "SELECT page_number FROM searchable_chunks WHERE document_id = 'doc1' ORDER BY page_number"
).fetchall() == [(1,), (2,)]
search_sql = """
    SELECT document_id, display_name, page_number, ordinal, text
    FROM searchable_chunks
    WHERE chunk_id IN (
        SELECT rowid FROM chunk_fts WHERE chunk_fts MATCH ?
    ) AND document_id = ?
    ORDER BY page_number, ordinal
    LIMIT ?
"""
hindi_hits = db.execute(
    search_sql, ('"कक्षा" AND "गति"', "doc1", 5)
).fetchall()
assert len(hindi_hits) == 1 and hindi_hits[0][2] == 2
accent_hits = db.execute(
    search_sql, ('"cafe"', "doc1", 5)
).fetchall()
assert len(accent_hits) == 1 and accent_hits[0][2] == 2

# A document filter is a bound value, never executable SQL.
injection_like_id = "doc1' OR 1=1 --"
assert db.execute(
    search_sql, ('"Newton"', injection_like_id, 5)
).fetchall() == []

# FTS triggers keep updates and deletes synchronized.
db.execute("UPDATE chunks SET text = ? WHERE document_id = ? AND page_number = ?",
           ("Classical mechanics", "doc1", 1))
assert db.execute(
    "SELECT count(*) FROM chunk_fts WHERE chunk_fts MATCH 'Newton'"
).fetchone() == (0,)
assert db.execute(
    "SELECT count(*) FROM chunk_fts WHERE chunk_fts MATCH 'Classical'"
).fetchone() == (1,)

# Staging documents are excluded from the searchable view.
db.execute(
    """INSERT INTO documents
       (id, sha256, display_name, media_type, byte_size, state, storage_key, imported_at_utc)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
    ("doc2", bytes.fromhex("cd" * 32), "Draft.txt", "text/plain", 20,
     "staging", "staging/doc2", "2026-12-19T00:00:00Z"),
)
db.execute("INSERT INTO pages VALUES (?, ?, ?, ?)", ("doc2", 1, "not ready", "text"))
db.execute(
    "INSERT INTO chunks(document_id, page_number, ordinal, text) VALUES (?, ?, ?, ?)",
    ("doc2", 1, 0, "not ready"),
)
assert db.execute(
    "SELECT count(*) FROM searchable_chunks WHERE document_id = 'doc2'"
).fetchone() == (0,)

# Metadata cannot be deleted until the row is explicitly marked deleting.
try:
    db.execute("DELETE FROM documents WHERE id = 'doc1'")
except sqlite3.IntegrityError:
    pass
else:
    raise AssertionError("ready document was deleted without deletion state")

# Cascading deletion removes page/chunk rows and FTS entries after blob cleanup.
db.execute("UPDATE documents SET state = 'deleting' WHERE id = 'doc1'")
db.execute("DELETE FROM documents WHERE id = 'doc1'")
assert db.execute("SELECT count(*) FROM pages WHERE document_id = 'doc1'").fetchone() == (0,)
assert db.execute("SELECT count(*) FROM chunks WHERE document_id = 'doc1'").fetchone() == (0,)
assert db.execute(
    "SELECT count(*) FROM chunk_fts WHERE chunk_fts MATCH 'Classical'"
).fetchone() == (0,)

# Invalid page references are rejected by foreign keys.
try:
    db.execute(
        "INSERT INTO chunks(document_id, page_number, ordinal, text) VALUES (?, ?, ?, ?)",
        ("missing", 1, 0, "orphan"),
    )
except sqlite3.IntegrityError:
    pass
else:
    raise AssertionError("foreign key allowed an orphan chunk")

print("Novamp document schema: all checks passed")
