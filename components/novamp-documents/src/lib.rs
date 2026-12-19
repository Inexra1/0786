mod search;
pub use search::{SearchCitation, SearchError, SearchHit, SearchRequest};
mod import;
pub use import::{ContentDigest, ImportLimits, ImportMetadata, ImportRecord, ImportState, MetadataError, RecoveryAction, TransitionError};

//! Bounded, deterministic document text preparation for Novamp AI.
//!
//! This crate is deliberately storage- and parser-agnostic. Android's document
//! picker, PDF parser/OCR worker, and SQLite adapter can feed extracted pages
//! into this core. It validates limits, preserves one-based source page
//! numbers, and produces deterministic page-local passages for indexing.
//!
//! It does not read files, parse PDFs, perform OCR, persist data, or search an
//! index. Those responsibilities belong to platform adapters.

use std::fmt;

/// How text was obtained from a source page.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ExtractionKind {
    Text,
    Ocr,
    Empty,
}

/// Text extracted from one source page. Page numbers are one-based.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ExtractedPage {
    pub page_number: u32,
    pub kind: ExtractionKind,
    pub text: String,
}

/// Explicit resource bounds. Values must come from product/device policy,
/// rather than an assumed universal PDF size or parser budget.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct DocumentLimits {
    pub max_pages: u32,
    pub max_chars_per_page: usize,
    pub max_total_chars: usize,
    pub chunk_chars: usize,
    pub overlap_chars: usize,
    pub max_chunks_per_page: usize,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LimitError {
    ZeroMaxPages,
    ZeroMaxCharsPerPage,
    ZeroMaxTotalChars,
    ZeroChunkChars,
    ZeroMaxChunksPerPage,
    OverlapMustBeSmallerThanChunk,
}

impl DocumentLimits {
    pub fn validate(&self) -> Result<(), LimitError> {
        if self.max_pages == 0 { return Err(LimitError::ZeroMaxPages); }
        if self.max_chars_per_page == 0 { return Err(LimitError::ZeroMaxCharsPerPage); }
        if self.max_total_chars == 0 { return Err(LimitError::ZeroMaxTotalChars); }
        if self.chunk_chars == 0 { return Err(LimitError::ZeroChunkChars); }
        if self.max_chunks_per_page == 0 { return Err(LimitError::ZeroMaxChunksPerPage); }
        if self.overlap_chars >= self.chunk_chars {
            return Err(LimitError::OverlapMustBeSmallerThanChunk);
        }
        Ok(())
    }
}

/// A passage is always confined to one original page.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Passage {
    pub page_number: u32,
    /// Zero-based order within the source page.
    pub ordinal: u32,
    pub text: String,
}

/// Errors are intentionally structured so adapters can map them to stable
/// user-facing error codes without logging source document text.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PrepareError {
    InvalidLimits(LimitError),
    TooManyPages { actual: usize, maximum: u32 },
    PageNumberOutOfRange { page_number: u32, maximum: u32 },
    PageNumbersNotStrictlyIncreasing,
    TextOnEmptyPage { page_number: u32 },
    MissingTextForNonEmptyPage { page_number: u32 },
    PageTooLarge { page_number: u32, actual_chars: usize, maximum_chars: usize },
    DocumentTooLarge { actual_chars: usize, maximum_chars: usize },
    TooManyPassages { page_number: u32, maximum: usize },
    TooManyPassagesForRepresentation,
}

impl fmt::Display for PrepareError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{self:?}")
    }
}

/// Validate extracted pages and split them into deterministic page-local
/// passages. Character limits count Unicode scalar values, not UTF-8 bytes.
/// The original page number is retained on every passage; chunks never cross
/// page boundaries.
pub fn prepare_passages(
    pages: &[ExtractedPage],
    limits: DocumentLimits,
) -> Result<Vec<Passage>, PrepareError> {
    limits.validate().map_err(PrepareError::InvalidLimits)?;
    if pages.len() > limits.max_pages as usize {
        return Err(PrepareError::TooManyPages {
            actual: pages.len(),
            maximum: limits.max_pages,
        });
    }

    let mut previous_page = 0;
    let mut total_chars = 0usize;
    let mut passages = Vec::new();

    for page in pages {
        if page.page_number == 0 || page.page_number > limits.max_pages {
            return Err(PrepareError::PageNumberOutOfRange {
                page_number: page.page_number,
                maximum: limits.max_pages,
            });
        }
        if page.page_number <= previous_page {
            return Err(PrepareError::PageNumbersNotStrictlyIncreasing);
        }
        previous_page = page.page_number;

        let char_count = page.text.chars().count();
        let has_non_whitespace = page.text.chars().any(|character| !character.is_whitespace());
        if page.kind == ExtractionKind::Empty && has_non_whitespace {
            return Err(PrepareError::TextOnEmptyPage { page_number: page.page_number });
        }
        if page.kind != ExtractionKind::Empty && !has_non_whitespace {
            return Err(PrepareError::MissingTextForNonEmptyPage { page_number: page.page_number });
        }
        if char_count > limits.max_chars_per_page {
            return Err(PrepareError::PageTooLarge {
                page_number: page.page_number,
                actual_chars: char_count,
                maximum_chars: limits.max_chars_per_page,
            });
        }
        total_chars = total_chars.checked_add(char_count).ok_or(
            PrepareError::DocumentTooLarge {
                actual_chars: usize::MAX,
                maximum_chars: limits.max_total_chars,
            },
        )?;
        if total_chars > limits.max_total_chars {
            return Err(PrepareError::DocumentTooLarge {
                actual_chars: total_chars,
                maximum_chars: limits.max_total_chars,
            });
        }

        if page.kind == ExtractionKind::Empty {
            continue;
        }

        let chars: Vec<char> = page.text.chars().collect();
        let mut start = 0usize;
        let mut ordinal = 0usize;

        while start < chars.len() {
            let hard_end = start.saturating_add(limits.chunk_chars).min(chars.len());
            let mut end = hard_end;

            // Prefer a nearby whitespace boundary, but never emit a zero-length
            // chunk or let a long unbroken token stall progress.
            if hard_end < chars.len() {
                let minimum_end = start.saturating_add((limits.chunk_chars / 2).max(1));
                if let Some(boundary) = (minimum_end..hard_end)
                    .rev()
                    .find(|index| chars[*index - 1].is_whitespace())
                {
                    end = boundary;
                }
            }
            if end <= start { end = hard_end; }

            let text: String = chars[start..end].iter().collect();
            let text = text.trim();
            if !text.is_empty() {
                if ordinal >= limits.max_chunks_per_page {
                    return Err(PrepareError::TooManyPassages {
                        page_number: page.page_number,
                        maximum: limits.max_chunks_per_page,
                    });
                }
                let ordinal_u32 = u32::try_from(ordinal)
                    .map_err(|_| PrepareError::TooManyPassagesForRepresentation)?;
                passages.push(Passage {
                    page_number: page.page_number,
                    ordinal: ordinal_u32,
                    text: text.to_owned(),
                });
                ordinal += 1;
            }

            if end == chars.len() { break; }
            // Move overlap to the beginning of a word so passages do not
            // start halfway through a token. Long unbroken tokens still make
            // progress because the fallback advances to the previous end.
            let mut next_start = end.saturating_sub(limits.overlap_chars);
            while next_start > start && !chars[next_start - 1].is_whitespace() {
                next_start -= 1;
            }
            while next_start < chars.len() && chars[next_start].is_whitespace() {
                next_start += 1;
            }
            start = if next_start > start { next_start } else { end };
        }
    }

    Ok(passages)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn limits() -> DocumentLimits {
        DocumentLimits {
            max_pages: 10,
            max_chars_per_page: 100,
            max_total_chars: 500,
            chunk_chars: 12,
            overlap_chars: 2,
            max_chunks_per_page: 20,
        }
    }

    fn page(number: u32, text: &str) -> ExtractedPage {
        ExtractedPage {
            page_number: number,
            kind: if text.is_empty() { ExtractionKind::Empty } else { ExtractionKind::Text },
            text: text.to_owned(),
        }
    }

    #[test]
    fn keeps_passages_on_their_original_pages() {
        let result = prepare_passages(
            &[page(2, "alpha beta gamma delta"), page(3, "epsilon zeta")],
            limits(),
        ).unwrap();
        assert!(result.iter().any(|p| p.page_number == 2));
        assert!(result.iter().any(|p| p.page_number == 3));
        assert!(result.iter().all(|p| p.page_number != 0));
    }

    #[test]
    fn preserves_empty_pages_without_fabricating_passages() {
        let result = prepare_passages(
            &[page(1, "first page"), page(2, ""), page(3, "third page")],
            limits(),
        ).unwrap();
        assert!(result.iter().all(|p| p.page_number != 2));
    }

    #[test]
    fn rejects_zero_and_out_of_order_page_numbers() {
        assert_eq!(
            prepare_passages(&[page(0, "bad")], limits()),
            Err(PrepareError::PageNumberOutOfRange { page_number: 0, maximum: 10 }),
        );
        assert_eq!(
            prepare_passages(&[page(2, "a"), page(1, "b")], limits()),
            Err(PrepareError::PageNumbersNotStrictlyIncreasing),
        );
    }

    #[test]
    fn rejects_page_and_document_character_limits() {
        let mut small_page = limits();
        small_page.max_chars_per_page = 3;
        assert!(matches!(
            prepare_passages(&[page(1, "four")], small_page),
            Err(PrepareError::PageTooLarge { .. })
        ));

        let mut small_document = limits();
        small_document.max_total_chars = 4;
        assert!(matches!(
            prepare_passages(&[page(1, "abc"), page(2, "def")], small_document),
            Err(PrepareError::DocumentTooLarge { .. })
        ));
    }

    #[test]
    fn rejects_inconsistent_extraction_kind() {
        let mut bad = page(1, "text");
        bad.kind = ExtractionKind::Empty;
        assert_eq!(
            prepare_passages(&[bad], limits()),
            Err(PrepareError::TextOnEmptyPage { page_number: 1 }),
        );
        let whitespace_only = ExtractedPage {
            page_number: 1,
            kind: ExtractionKind::Text,
            text: "      ".to_owned(),
        };
        assert_eq!(
            prepare_passages(&[whitespace_only], limits()),
            Err(PrepareError::MissingTextForNonEmptyPage { page_number: 1 }),
        );
        assert_eq!(
            prepare_passages(&[ExtractedPage {
                page_number: 1,
                kind: ExtractionKind::Ocr,
                text: String::new(),
            }], limits()),
            Err(PrepareError::MissingTextForNonEmptyPage { page_number: 1 }),
        );
    }

    #[test]
    fn chunks_are_bounded_and_ordinals_restart_per_page() {
        let result = prepare_passages(
            &[page(1, "one two three four five six"), page(2, "seven eight nine")],
            limits(),
        ).unwrap();
        assert!(result.iter().all(|p| p.text.chars().count() <= 12));
        assert_eq!(result.iter().find(|p| p.page_number == 2).unwrap().ordinal, 0);
        assert!(result.iter().all(|p| !p.text.starts_with("o three")));
    }

    #[test]
    fn supports_unicode_without_splitting_utf8_sequences() {
        let result = prepare_passages(&[page(1, "नमस्ते दुनिया नमस्ते दुनिया")], limits()).unwrap();
        assert!(!result.is_empty());
        assert!(result.iter().all(|p| !p.text.is_empty()));
    }

    #[test]
    fn rejects_invalid_overlap_and_zero_limits() {
        let mut invalid = limits();
        invalid.overlap_chars = invalid.chunk_chars;
        assert_eq!(
            prepare_passages(&[page(1, "x")], invalid),
            Err(PrepareError::InvalidLimits(LimitError::OverlapMustBeSmallerThanChunk)),
        );
        invalid = limits();
        invalid.max_pages = 0;
        assert_eq!(
            prepare_passages(&[page(1, "x")], invalid),
            Err(PrepareError::InvalidLimits(LimitError::ZeroMaxPages)),
        );
    }

    #[test]
    fn rejects_passage_count_over_limit() {
        let mut constrained = limits();
        constrained.chunk_chars = 4;
        constrained.overlap_chars = 0;
        constrained.max_chunks_per_page = 1;
        assert!(matches!(
            prepare_passages(&[page(1, "one two three four")], constrained),
            Err(PrepareError::TooManyPassages { page_number: 1, maximum: 1 })
        ));
    }

    #[test]
    fn rejects_too_many_pages() {
        let mut constrained = limits();
        constrained.max_pages = 1;
        assert_eq!(
            prepare_passages(&[page(1, "one"), page(2, "two")], constrained),
            Err(PrepareError::TooManyPages { actual: 2, maximum: 1 }),
        );
    }
}
