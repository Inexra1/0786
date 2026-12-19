//! Safe query construction and citation types for the document search adapter.
//!
//! SQL adapters must bind the returned FTS expression as a parameter. This
//! module does not open SQLite or execute a query.

use std::fmt;

const MAX_QUERY_CHARS: usize = 256;
const MAX_RESULT_LIMIT: usize = 20;
const MAX_EXCERPT_CHARS: usize = 480;

const SEARCH_SQL_ALL_DOCUMENTS: &str = r#"
SELECT searchable_chunks.document_id,
       searchable_chunks.display_name,
       searchable_chunks.page_number,
       searchable_chunks.ordinal,
       searchable_chunks.text
FROM chunk_fts
JOIN searchable_chunks ON searchable_chunks.chunk_id = chunk_fts.rowid
WHERE chunk_fts MATCH ?1
ORDER BY bm25(chunk_fts) ASC,
         searchable_chunks.page_number ASC,
         searchable_chunks.ordinal ASC
LIMIT ?2
"#;

const SEARCH_SQL_ONE_DOCUMENT: &str = r#"
SELECT searchable_chunks.document_id,
       searchable_chunks.display_name,
       searchable_chunks.page_number,
       searchable_chunks.ordinal,
       searchable_chunks.text
FROM chunk_fts
JOIN searchable_chunks ON searchable_chunks.chunk_id = chunk_fts.rowid
WHERE chunk_fts MATCH ?1
  AND searchable_chunks.document_id = ?2
ORDER BY bm25(chunk_fts) ASC,
         searchable_chunks.page_number ASC,
         searchable_chunks.ordinal ASC
LIMIT ?3
"#;

/// Unicode combining marks must stay attached to their preceding letter.
/// Rust's standard library does not expose the Unicode General_Category
/// property, so cover the combining-mark blocks used by common scripts.
fn is_combining_mark(character: char) -> bool {
    matches!(
        character as u32,
        0x0300..=0x036F
            | 0x0483..=0x0489
            | 0x0591..=0x05BD | 0x05BF..=0x05C7
            | 0x0610..=0x061A | 0x064B..=0x065F | 0x0670
            | 0x06D6..=0x06ED
            | 0x0711 | 0x0730..=0x074A
            | 0x07A6..=0x07B0
            | 0x0816..=0x082D | 0x0859..=0x085B
            | 0x08D3..=0x0903
            | 0x093A..=0x094F | 0x0951..=0x0957 | 0x0962..=0x0963
            | 0x0981..=0x0983 | 0x09BC..=0x09CD | 0x09D7
            | 0x0A01..=0x0A03 | 0x0A3C..=0x0A4D | 0x0A70..=0x0A71
            | 0x0A81..=0x0A83 | 0x0ABC..=0x0ACD
            | 0x0B01..=0x0B03 | 0x0B3C..=0x0B4D | 0x0B56..=0x0B57
            | 0x0C00..=0x0C04 | 0x0C3E..=0x0C56
            | 0x0D00..=0x0D03 | 0x0D3B..=0x0D4D | 0x0D57
            | 0x0E31..=0x0E4E
            | 0x0EB1..=0x0ECD
            | 0x0F18..=0x0FBC
            | 0x102B..=0x103E
            | 0x135D..=0x135F
            | 0x1712..=0x1715 | 0x1732..=0x1734
            | 0x1AB0..=0x1AFF | 0x1DC0..=0x1DFF
            | 0x20D0..=0x20FF | 0xFE20..=0xFE2F
    )
}

fn is_query_character(character: char) -> bool {
    character.is_alphanumeric() || character == '_' || is_combining_mark(character)
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SearchError {
    EmptyQuery,
    QueryTooLong,
    QueryHasNoSearchTerms,
    InvalidResultLimit,
    InvalidDocumentId,
    InvalidHit,
}

impl fmt::Display for SearchError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{self:?}")
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SearchRequest {
    original_query: String,
    fts_expression: String,
    result_limit: u8,
    document_id: Option<String>,
}

impl SearchRequest {
    pub fn new(
        query: &str,
        result_limit: u8,
        document_id: Option<&str>,
    ) -> Result<Self, SearchError> {
        let trimmed = query.trim();
        if trimmed.is_empty() {
            return Err(SearchError::EmptyQuery);
        }
        if trimmed.chars().count() > MAX_QUERY_CHARS {
            return Err(SearchError::QueryTooLong);
        }
        if !(1..=MAX_RESULT_LIMIT as u8).contains(&result_limit) {
            return Err(SearchError::InvalidResultLimit);
        }

        let document_id = match document_id {
            Some(value)
                if !value.is_empty()
                    && value.len() <= 64
                    && value.bytes().all(|byte| {
                        byte.is_ascii_alphanumeric() || byte == b'_' || byte == b'-'
                    }) => Some(value.to_owned()),
            Some(_) => return Err(SearchError::InvalidDocumentId),
            None => None,
        };

        let mut terms = Vec::new();
        let mut current = String::new();
        for character in trimmed.chars() {
            if is_query_character(character) {
                current.push(character);
            } else if !current.is_empty() {
                terms.push(std::mem::take(&mut current));
            }
        }
        if !current.is_empty() {
            terms.push(current);
        }
        if terms.is_empty() {
            return Err(SearchError::QueryHasNoSearchTerms);
        }

        let fts_expression = terms
            .iter()
            .map(|term| format!("\"{}\"", term.replace('"', "\"\"")))
            .collect::<Vec<_>>()
            .join(" AND ");

        Ok(Self {
            original_query: trimmed.to_owned(),
            fts_expression,
            result_limit,
            document_id,
        })
    }

    pub fn original_query(&self) -> &str {
        &self.original_query
    }

    /// Bind this value to the FTS MATCH placeholder; never interpolate SQL.
    pub fn fts_expression(&self) -> &str {
        &self.fts_expression
    }

    pub fn result_limit(&self) -> u8 {
        self.result_limit
    }

    pub fn document_id(&self) -> Option<&str> {
        self.document_id.as_deref()
    }

    /// Produce a ready-to-bind SQL plan. The adapter must bind every value
    /// separately in placeholder order and must not interpolate user input.
    pub fn into_plan(self) -> SearchPlan {
        SearchPlan {
            fts_expression: self.fts_expression,
            document_id: self.document_id,
            result_limit: self.result_limit,
        }
    }
}

/// A bounded FTS5 query and its values, ready for a SQLite adapter to bind.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SearchPlan {
    fts_expression: String,
    document_id: Option<String>,
    result_limit: u8,
}

impl SearchPlan {
    /// SQL uses ?1 for the FTS expression, optional ?2 for document ID,
    /// and the final placeholder for the bounded result limit.
    pub fn sql(&self) -> &'static str {
        if self.document_id.is_some() {
            SEARCH_SQL_ONE_DOCUMENT
        } else {
            SEARCH_SQL_ALL_DOCUMENTS
        }
    }

    pub fn fts_expression(&self) -> &str {
        &self.fts_expression
    }

    pub fn document_id(&self) -> Option<&str> {
        self.document_id.as_deref()
    }

    pub fn result_limit(&self) -> u8 {
        self.result_limit
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SearchCitation {
    pub document_id: String,
    pub display_name: String,
    pub page_number: u32,
    pub chunk_ordinal: u32,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SearchHit {
    pub citation: SearchCitation,
    pub excerpt: String,
}

impl SearchHit {
    pub fn validate(&self) -> Result<(), SearchError> {
        let id = &self.citation.document_id;
        if id.is_empty()
            || id.len() > 64
            || !id.bytes().all(|byte| {
                byte.is_ascii_alphanumeric() || byte == b'_' || byte == b'-'
            })
            || self.citation.page_number == 0
            || self.citation.display_name.trim().is_empty()
            || self.citation.display_name.chars().count() > 240
            || self.excerpt.trim().is_empty()
            || self.excerpt.chars().count() > MAX_EXCERPT_CHARS
        {
            return Err(SearchError::InvalidHit);
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn query_terms_are_quoted_and_combined_without_fts_operators() {
        let request = SearchRequest::new("gravity OR mass", 5, None).unwrap();
        assert_eq!(request.fts_expression(), "\"gravity\" AND \"OR\" AND \"mass\"");
        assert_eq!(request.original_query(), "gravity OR mass");
    }

    #[test]
    fn unicode_terms_are_preserved() {
        let request = SearchRequest::new("गुरुत्वाकर्षण बल", 3, None).unwrap();
        assert_eq!(request.fts_expression(), "\"गुरुत्वाकर्षण\" AND \"बल\"");
    }

    #[test]
    fn combining_marks_remain_attached_across_supported_scripts() {
        let hindi = SearchRequest::new("कक्षा गति", 3, None).unwrap();
        assert_eq!(hindi.fts_expression(), "\"कक्षा\" AND \"गति\"");

        let accented = SearchRequest::new("cafe\\u{301} physics", 3, None).unwrap();
        assert_eq!(accented.fts_expression(), "\"cafe\\u{301}\" AND \"physics\"");
    }

    #[test]
    fn creates_bounded_sql_plans_with_stable_parameter_order() {
        let all_documents = SearchRequest::new("gravity OR mass", 7, None)
            .unwrap()
            .into_plan();
        assert!(all_documents.sql().contains("chunk_fts MATCH ?1"));
        assert!(all_documents.sql().contains("LIMIT ?2"));
        assert!(!all_documents.sql().contains("document_id = ?2"));
        assert_eq!(all_documents.fts_expression(), "\"gravity\" AND \"OR\" AND \"mass\"");
        assert_eq!(all_documents.document_id(), None);
        assert_eq!(all_documents.result_limit(), 7);

        let one_document = SearchRequest::new("motion", 4, Some("doc_12"))
            .unwrap()
            .into_plan();
        assert!(one_document.sql().contains("document_id = ?2"));
        assert!(one_document.sql().contains("LIMIT ?3"));
        assert_eq!(one_document.document_id(), Some("doc_12"));
        assert_eq!(one_document.result_limit(), 4);
    }

    #[test]
    fn rejects_empty_oversized_and_punctuation_only_queries() {
        assert_eq!(SearchRequest::new("   ", 5, None), Err(SearchError::EmptyQuery));
        assert_eq!(
            SearchRequest::new(&"x".repeat(257), 5, None),
            Err(SearchError::QueryTooLong)
        );
        assert_eq!(
            SearchRequest::new("... !!!", 5, None),
            Err(SearchError::QueryHasNoSearchTerms)
        );
    }

    #[test]
    fn enforces_result_and_document_filter_bounds() {
        assert_eq!(
            SearchRequest::new("motion", 0, None),
            Err(SearchError::InvalidResultLimit)
        );
        assert_eq!(
            SearchRequest::new("motion", 21, None),
            Err(SearchError::InvalidResultLimit)
        );
        assert_eq!(
            SearchRequest::new("motion", 5, Some("../private")),
            Err(SearchError::InvalidDocumentId)
        );
        let request = SearchRequest::new("motion", 5, Some("doc_12")).unwrap();
        assert_eq!(request.document_id(), Some("doc_12"));
    }

    #[test]
    fn citation_requires_a_real_page_and_bounded_excerpt() {
        let hit = SearchHit {
            citation: SearchCitation {
                document_id: "doc_1".to_owned(),
                display_name: "Physics.pdf".to_owned(),
                page_number: 12,
                chunk_ordinal: 2,
            },
            excerpt: "Newton's laws describe motion.".to_owned(),
        };
        assert_eq!(hit.validate(), Ok(()));
        let mut invalid = hit;
        invalid.citation.page_number = 0;
        assert_eq!(invalid.validate(), Err(SearchError::InvalidHit));
    }
}
