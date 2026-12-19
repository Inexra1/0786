//! Storage boundary shared by the document core and platform adapters.
//!
//! This module deliberately contains no SQLite or filesystem dependency. A
//! platform adapter implements the repository contract using transactions and
//! a separate private blob store. In particular, completing an import must
//! atomically insert pages/chunks and change the document state to ready.

use crate::{
    prepare_passages, DocumentLimits, ExtractedPage, ImportMetadata, Passage,
    PrepareError, SearchHit, SearchPlan,
};
use std::fmt;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PreparedDocumentError {
    NoPages,
    MissingPage { expected: u32, actual: u32 },
    TooManyPagesForRepresentation,
    InvalidPages(PrepareError),
}

impl fmt::Display for PreparedDocumentError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{self:?}")
    }
}

/// Validated page and passage data ready for one atomic repository commit.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PreparedDocument {
    pages: Vec<ExtractedPage>,
    passages: Vec<Passage>,
}

impl PreparedDocument {
    /// Preserve every source page, including blank pages, and require page
    /// numbers to be contiguous from one before preparing bounded passages.
    pub fn new(
        pages: Vec<ExtractedPage>,
        limits: DocumentLimits,
    ) -> Result<Self, PreparedDocumentError> {
        if pages.is_empty() {
            return Err(PreparedDocumentError::NoPages);
        }
        let mut expected = 1u32;
        for page in &pages {
            if page.page_number != expected {
                return Err(PreparedDocumentError::MissingPage {
                    expected,
                    actual: page.page_number,
                });
            }
            expected = expected.checked_add(1).ok_or(
                PreparedDocumentError::TooManyPagesForRepresentation,
            )?;
        }
        let passages = prepare_passages(&pages, limits)
            .map_err(PreparedDocumentError::InvalidPages)?;
        Ok(Self { pages, passages })
    }

    pub fn pages(&self) -> &[ExtractedPage] {
        &self.pages
    }

    pub fn passages(&self) -> &[Passage] {
        &self.passages
    }

    pub fn page_count(&self) -> u32 {
        // Construction checks the final page number with checked_add, so the
        // vector length is representable as u32.
        self.pages.len() as u32
    }
}

/// Validated opaque key for the private original-file store.
///
/// This is intentionally not a path and cannot contain separators, dots, or
/// user-controlled display-name content.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct StorageKey(String);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StorageKeyError {
    Empty,
    TooLong,
    InvalidCharacter,
}

impl fmt::Display for StorageKeyError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{self:?}")
    }
}

impl StorageKey {
    pub fn new(value: &str) -> Result<Self, StorageKeyError> {
        if value.is_empty() {
            return Err(StorageKeyError::Empty);
        }
        if value.len() > 96 {
            return Err(StorageKeyError::TooLong);
        }
        if !value.bytes().all(|byte| {
            byte.is_ascii_alphanumeric() || byte == b'_' || byte == b'-'
        }) {
            return Err(StorageKeyError::InvalidCharacter);
        }
        Ok(Self(value.to_owned()))
    }

    pub fn as_str(&self) -> &str {
        &self.0
    }
}

/// Result of atomically reserving a document row for import.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum BeginImportOutcome {
    Created,
    Duplicate { existing_document_id: String },
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum RecoveryState {
    Staging,
    Deleting,
}

/// Minimal item needed by startup recovery; never includes document text.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RecoveryItem {
    pub document_id: String,
    pub state: RecoveryState,
}

/// Persistence contract for an Android/SQLite implementation.
///
/// Implementations must:
/// - enable SQLite foreign keys on every connection;
/// - bind every value, including FTS expressions, as SQL parameters;
/// - make each documented atomic operation a single DB transaction;
/// - expose only ready documents to search;
/// - never store original files inside the database;
/// - use a private app-controlled blob namespace, not display names as paths.
pub trait DocumentRepository {
    type Error;

    /// Insert a staging row, or report a duplicate SHA-256 digest. The
    /// uniqueness check and insert must happen in one transaction.
    fn begin_import(
        &mut self,
        metadata: &ImportMetadata,
        storage_key: &StorageKey,
        imported_at_utc: &str,
    ) -> Result<BeginImportOutcome, Self::Error>;

    /// Atomically insert all page and passage rows and transition staging to
    /// ready. A failure must leave no partially searchable document.
    fn complete_import(
        &mut self,
        document_id: &str,
        prepared: &PreparedDocument,
        extractor_version: &str,
    ) -> Result<(), Self::Error>;

    /// Persist a stable error code and transition a staging row to failed.
    fn fail_import(
        &mut self,
        document_id: &str,
        error_code: &str,
    ) -> Result<(), Self::Error>;

    /// Hide a ready/failed record from search before external blob deletion.
    fn mark_deleting(&mut self, document_id: &str) -> Result<(), Self::Error>;

    /// Delete the metadata row after the private blob has been removed or
    /// confirmed absent. Foreign keys should cascade pages and passages.
    fn finish_delete(&mut self, document_id: &str) -> Result<(), Self::Error>;

    /// Return bounded staging/deleting records for restart recovery.
    fn recovery_items(&self, limit: u8) -> Result<Vec<RecoveryItem>, Self::Error>;

    /// Execute a previously validated, bounded FTS plan. Implementations must
    /// bind the plan values and validate every returned hit before returning.
    fn search(&self, plan: &SearchPlan) -> Result<Vec<SearchHit>, Self::Error>;
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ExtractionKind;

    fn limits() -> DocumentLimits {
        DocumentLimits {
            max_pages: 8,
            max_chars_per_page: 128,
            max_total_chars: 512,
            chunk_chars: 32,
            overlap_chars: 4,
            max_chunks_per_page: 8,
        }
    }

    fn page(number: u32, text: &str, kind: ExtractionKind) -> ExtractedPage {
        ExtractedPage {
            page_number: number,
            kind,
            text: text.to_owned(),
        }
    }

    #[test]
    fn prepared_document_preserves_blank_pages_and_source_numbers() {
        let prepared = PreparedDocument::new(
            vec![
                page(1, "First page text", ExtractionKind::Text),
                page(2, "", ExtractionKind::Empty),
                page(3, "Third page text", ExtractionKind::Text),
            ],
            limits(),
        ).unwrap();

        assert_eq!(prepared.page_count(), 3);
        assert_eq!(prepared.pages().len(), 3);
        assert!(prepared.passages().iter().all(|passage| passage.page_number != 2));
        assert!(prepared.passages().iter().any(|passage| passage.page_number == 3));
    }

    #[test]
    fn rejects_missing_or_reordered_source_pages() {
        let result = PreparedDocument::new(
            vec![
                page(1, "First", ExtractionKind::Text),
                page(3, "Third", ExtractionKind::Text),
            ],
            limits(),
        );
        assert_eq!(
            result,
            Err(PreparedDocumentError::MissingPage { expected: 2, actual: 3 })
        );
    }

    #[test]
    fn rejects_empty_documents_and_invalid_page_content() {
        assert_eq!(
            PreparedDocument::new(Vec::new(), limits()),
            Err(PreparedDocumentError::NoPages)
        );
        let result = PreparedDocument::new(
            vec![page(1, "should not be empty", ExtractionKind::Empty)],
            limits(),
        );
        assert!(matches!(
            result,
            Err(PreparedDocumentError::InvalidPages(
                PrepareError::TextOnEmptyPage { page_number: 1 }
            ))
        ));
    }
}
