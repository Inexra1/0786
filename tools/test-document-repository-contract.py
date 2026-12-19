#!/usr/bin/env python3
"""Exercise the document repository transaction contract against SQLite.

This is an executable reference/test harness, not the production Android adapter.
It intentionally uses only Python's standard library and the shipped v1 schema.
"""
from pathlib import Path
import sqlite3
import tempfile
import threading

ROOT = Path(__file__).resolve().parents[1]
SCHEMA = ROOT / "components" / "novamp-documents" / "migrations" / "0001_initial.sql"


def open_db(path=":memory:"):
    db = sqlite3.connect(path, timeout=10)
    db.execute("PRAGMA foreign_keys = ON")
    if path == ":memory:":
        db.executescript(SCHEMA.read_text(encoding="utf-8"))
    return db


def begin_import(db, doc_id, digest, name, storage_key):
    """Reserve a digest and staging row atomically; return existing ID on duplicate."""
    db.execute("BEGIN IMMEDIATE")
    try:
        existing = db.execute(
            "SELECT id FROM documents WHERE sha256 = ?", (digest,)
        ).fetchone()
        if existing:
            db.rollback()
            return ("duplicate", existing[0])
        db.execute(
            """INSERT INTO documents
               (id, sha256, display_name, media_type, byte_size, state,
                storage_key, imported_at_utc)
               VALUES (?, ?, ?, 'application/pdf', 2048, 'staging', ?, ?)""",
            (doc_id, digest, name, storage_key, "2026-12-19T00:00:00Z"),
        )
        db.commit()
        return ("created", doc_id)
    except Exception:
        db.rollback()
        raise


def complete_import(db, doc_id, pages, extractor_version):
    """Insert all pages/chunks and publish ready state in one transaction."""
    db.execute("BEGIN IMMEDIATE")
    try:
        state = db.execute(
            "SELECT state FROM documents WHERE id = ?", (doc_id,)
        ).fetchone()
        if state is None or state[0] != "staging":
            raise ValueError("document is not staging")
        for page_number, extracted_text, kind, chunks in pages:
            db.execute(
                "INSERT INTO pages VALUES (?, ?, ?, ?)",
                (doc_id, page_number, extracted_text, kind),
            )
            for ordinal, chunk_text in enumerate(chunks):
                db.execute(
                    """INSERT INTO chunks(document_id, page_number, ordinal, text)
                       VALUES (?, ?, ?, ?)""",
                    (doc_id, page_number, ordinal, chunk_text),
                )
        page_count = len(pages)
        if page_count < 1:
            raise ValueError("ready documents require at least one page")
        db.execute(
            """UPDATE documents
               SET page_count = ?, extractor_version = ?, state = 'ready'
               WHERE id = ?""",
            (page_count, extractor_version, doc_id),
        )
        db.commit()
    except Exception:
        db.rollback()
        raise


def recovery_items(db):
    return db.execute(
        """SELECT id, state FROM documents
           WHERE state IN ('staging', 'deleting') ORDER BY id"""
    ).fetchall()


def test_concurrent_duplicate_reservation():
    """Two independent connections must not stage the same digest twice."""
    with tempfile.TemporaryDirectory() as directory:
        db_path = str(Path(directory) / "documents.sqlite")
        setup = open_db(db_path)
        setup.executescript(SCHEMA.read_text(encoding="utf-8"))
        setup.close()

        digest = bytes.fromhex("ab" * 32)
        barrier = threading.Barrier(2)
        outcomes = []
        errors = []

        def contender(doc_id):
            connection = open_db(db_path)
            try:
                barrier.wait(timeout=5)
                result = begin_import(
                    connection, doc_id, digest, f"{doc_id}.pdf", doc_id
                )
                outcomes.append(result)
            except Exception as error:  # surfaced in the main test thread
                errors.append(error)
            finally:
                connection.close()

        threads = [
            threading.Thread(target=contender, args=("race-a",)),
            threading.Thread(target=contender, args=("race-b",)),
        ]
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join(timeout=15)
        assert all(not thread.is_alive() for thread in threads), "concurrent import hung"
        assert not errors, f"concurrent import failed: {errors}"
        assert sorted(result[0] for result in outcomes) == ["created", "duplicate"]

        check = open_db(db_path)
        rows = check.execute(
            "SELECT id, state FROM documents WHERE sha256 = ?", (digest,)
        ).fetchall()
        assert len(rows) == 1
        assert rows[0][1] == "staging"
        check.close()


def main():
    db = open_db()
    assert db.execute("SELECT version FROM schema_migrations").fetchone() == (1,)

    digest = bytes.fromhex("11" * 32)
    assert begin_import(db, "book-a", digest, "Mechanics.pdf", "book_a") == (
        "created", "book-a"
    )
    assert begin_import(db, "book-b", digest, "Duplicate.pdf", "book_b") == (
        "duplicate", "book-a"
    )
    assert db.execute("SELECT count(*) FROM documents").fetchone()[0] == 1

    # Staging rows are recoverable but never searchable.
    assert recovery_items(db) == [("book-a", "staging")]
    assert db.execute(
        "SELECT count(*) FROM searchable_chunks WHERE document_id = ?", ("book-a",)
    ).fetchone()[0] == 0

    # A failure halfway through completion must leave no partial pages/chunks
    # and must not publish the document as ready.
    try:
        complete_import(
            db,
            "book-a",
            [
                (1, "Forces and motion", "text", ["Forces and motion"]),
                (2, "Second page", "text", ["Second page"]),
                (2, "Duplicate page number", "text", ["This insert must fail"]),
            ],
            "extractor-1",
        )
    except sqlite3.IntegrityError:
        pass
    else:
        raise AssertionError("duplicate page number did not fail")
    assert db.execute(
        "SELECT state, page_count FROM documents WHERE id = 'book-a'"
    ).fetchone() == ("staging", 0)
    assert db.execute("SELECT count(*) FROM pages WHERE document_id = 'book-a'").fetchone()[0] == 0
    assert db.execute("SELECT count(*) FROM chunks").fetchone()[0] == 0

    complete_import(
        db,
        "book-a",
        [
            (1, "Newton laws and motion", "text", ["Newton laws and motion"]),
            (2, "कक्षा गति गुरुत्वाकर्षण बल", "text", ["कक्षा गति गुरुत्वाकर्षण बल"]),
        ],
        "extractor-1",
    )
    assert db.execute(
        "SELECT state, page_count FROM documents WHERE id = 'book-a'"
    ).fetchone() == ("ready", 2)
    assert db.execute(
        "SELECT page_number FROM searchable_chunks WHERE document_id = 'book-a' ORDER BY page_number"
    ).fetchall() == [(1,), (2,)]
    assert db.execute(
        "SELECT count(*) FROM chunk_fts WHERE chunk_fts MATCH ?",
        ('"Newton" AND "motion"',),
    ).fetchone()[0] == 1

    # Failed records are excluded from retrieval and retain a stable error code.
    failed_digest = bytes.fromhex("22" * 32)
    begin_import(db, "bad-book", failed_digest, "Broken.pdf", "bad_book")
    db.execute(
        """UPDATE documents SET state = 'failed', last_error_code = 'extract_failed'
           WHERE id = 'bad-book' AND state = 'staging'"""
    )
    assert db.execute(
        "SELECT count(*) FROM searchable_chunks WHERE document_id = 'bad-book'"
    ).fetchone()[0] == 0

    # Deletion is two-phase: mark first, remove the DB record only after the
    # caller confirms private-blob deletion. The intermediate state is recoverable.
    db.execute(
        "UPDATE documents SET state = 'deleting' WHERE id = 'book-a' AND state = 'ready'"
    )
    assert recovery_items(db) == [("book-a", "deleting")]
    assert db.execute(
        "SELECT count(*) FROM searchable_chunks WHERE document_id = 'book-a'"
    ).fetchone()[0] == 0
    # Simulate confirmed blob deletion, then finish the DB side.
    db.execute("DELETE FROM documents WHERE id = 'book-a' AND state = 'deleting'")
    assert db.execute("SELECT count(*) FROM pages WHERE document_id = 'book-a'").fetchone()[0] == 0
    assert db.execute(
        "SELECT count(*) FROM chunk_fts WHERE chunk_fts MATCH 'Newton'"
    ).fetchone()[0] == 0

    test_concurrent_duplicate_reservation()
    print("Novamp document repository contract: all checks passed")


if __name__ == "__main__":
    main()
