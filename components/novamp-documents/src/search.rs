//! Safe query construction and citation types for the document search adapter.
//!
//! SQL adapters must bind the returned FTS expression as a parameter. This
//! module does not open SQLite or execute a query.

use std::fmt;

const MAX_QUERY_CHARS: usize = 256;
const MAX_RESULT_LIMIT: usize = 20;
const MAX_EXCERPT_CHARS: usize = 480;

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
            if character.is_alphanumeric() || character == '_' {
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

        // Quote each token for FTS5 and join with AND.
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
