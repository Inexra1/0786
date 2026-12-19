//! Crash-recoverable import lifecycle primitives.
//!
//! This module models the metadata/state transitions for a document import.
//! It deliberately performs no filesystem or database operations: Android and
//! storage adapters must execute the returned recovery actions transactionally.

use std::fmt;

/// A lowercase hexadecimal SHA-256 digest supplied by the streaming importer.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct ContentDigest(pub [u8; 32]);

impl ContentDigest {
    pub fn from_hex(value: &str) -> Result<Self, MetadataError> {
        if value.len() != 64 || !value.bytes().all(|byte| byte.is_ascii_hexdigit()) {
            return Err(MetadataError::InvalidDigest);
        }
        let mut bytes = [0u8; 32];
        let (pairs, remainder) = value.as_bytes().as_chunks::<2>();
        if !remainder.is_empty() {
            return Err(MetadataError::InvalidDigest);
        }
        for (index, pair) in pairs.iter().enumerate() {
            let high = hex_value(pair[0]).ok_or(MetadataError::InvalidDigest)?;
            let low = hex_value(pair[1]).ok_or(MetadataError::InvalidDigest)?;
            bytes[index] = (high << 4) | low;
        }
        Ok(Self(bytes))
    }

    pub fn to_hex(&self) -> String {
        const HEX: &[u8; 16] = b"0123456789abcdef";
        let mut output = String::with_capacity(64);
        for byte in self.0 {
            output.push(HEX[(byte >> 4) as usize] as char);
            output.push(HEX[(byte & 0x0f) as usize] as char);
        }
        output
    }
}

fn hex_value(byte: u8) -> Option<u8> {
    match byte {
        b'0'..=b'9' => Some(byte - b'0'),
        b'a'..=b'f' => Some(byte - b'a' + 10),
        b'A'..=b'F' => Some(byte - b'A' + 10),
        _ => None,
    }
}

/// Display-safe metadata. This is not a filesystem path.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ImportMetadata {
    pub id: String,
    pub display_name: String,
    pub media_type: String,
    pub byte_size: u64,
    pub digest: ContentDigest,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ImportLimits {
    pub max_source_bytes: u64,
    pub max_display_name_chars: usize,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MetadataError {
    InvalidId,
    EmptyDisplayName,
    InvalidDisplayName,
    DisplayNameTooLong,
    InvalidMediaType,
    EmptySource,
    SourceTooLarge,
    InvalidDigest,
}

impl fmt::Display for MetadataError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{self:?}")
    }
}

impl ImportMetadata {
    /// Validate metadata without interpreting the display name as a path.
    pub fn validate(&self, limits: ImportLimits) -> Result<(), MetadataError> {
        if self.id.is_empty()
            || self.id.len() > 64
            || !self.id.bytes().all(|byte| {
                byte.is_ascii_alphanumeric() || byte == b'-' || byte == b'_'
            })
        {
            return Err(MetadataError::InvalidId);
        }
        let name = self.display_name.trim();
        if name.is_empty() {
            return Err(MetadataError::EmptyDisplayName);
        }
        if name.chars().count() > limits.max_display_name_chars {
            return Err(MetadataError::DisplayNameTooLong);
        }
        if name.chars().any(char::is_control) {
            return Err(MetadataError::InvalidDisplayName);
        }
        if !matches!(self.media_type.as_str(), "application/pdf" | "text/plain") {
            return Err(MetadataError::InvalidMediaType);
        }
        if self.byte_size == 0 {
            return Err(MetadataError::EmptySource);
        }
        if self.byte_size > limits.max_source_bytes {
            return Err(MetadataError::SourceTooLarge);
        }
        Ok(())
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ImportState {
    Staging,
    Ready { page_count: u32, extractor_version: String },
    Failed { error_code: String },
    Deleting,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ImportRecord {
    pub metadata: ImportMetadata,
    pub state: ImportState,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TransitionError {
    NotStaging,
    NotDeletable,
    InvalidPageCount,
    InvalidExtractorVersion,
    InvalidErrorCode,
}

impl ImportRecord {
    pub fn new(metadata: ImportMetadata, limits: ImportLimits) -> Result<Self, MetadataError> {
        metadata.validate(limits)?;
        Ok(Self { metadata, state: ImportState::Staging })
    }

    pub fn mark_ready(
        &mut self,
        page_count: u32,
        extractor_version: &str,
    ) -> Result<(), TransitionError> {
        if self.state != ImportState::Staging {
            return Err(TransitionError::NotStaging);
        }
        if page_count == 0 {
            return Err(TransitionError::InvalidPageCount);
        }
        if extractor_version.is_empty()
            || extractor_version.len() > 64
            || !extractor_version.bytes().all(|byte| {
                byte.is_ascii_alphanumeric() || matches!(byte, b'.' | b'-' | b'_' | b'+')
            })
        {
            return Err(TransitionError::InvalidExtractorVersion);
        }
        self.state = ImportState::Ready {
            page_count,
            extractor_version: extractor_version.to_owned(),
        };
        Ok(())
    }

    /// Store only a stable, bounded code; never persist parser error text or
    /// extracted source content in the import-state record.
    pub fn mark_failed(&mut self, error_code: &str) -> Result<(), TransitionError> {
        if self.state != ImportState::Staging {
            return Err(TransitionError::NotStaging);
        }
        if error_code.is_empty()
            || error_code.len() > 48
            || !error_code.bytes().all(|byte| {
                byte.is_ascii_lowercase() || byte.is_ascii_digit() || byte == b'_'
            })
        {
            return Err(TransitionError::InvalidErrorCode);
        }
        self.state = ImportState::Failed { error_code: error_code.to_owned() };
        Ok(())
    }

    pub fn begin_delete(&mut self) -> Result<(), TransitionError> {
        match &self.state {
            ImportState::Ready { .. } | ImportState::Failed { .. } => {
                self.state = ImportState::Deleting;
                Ok(())
            }
            ImportState::Staging => Err(TransitionError::NotDeletable),
            ImportState::Deleting => Err(TransitionError::NotDeletable),
        }
    }

    /// The storage adapter uses this after a crash/restart to decide what
    /// cleanup is required. It must not expose non-ready records to search.
    pub fn recovery_action(&self) -> RecoveryAction {
        match &self.state {
            ImportState::Staging => RecoveryAction::RemoveOrResumeStaging,
            ImportState::Ready { .. } => RecoveryAction::KeepAvailable,
            ImportState::Failed { .. } => RecoveryAction::KeepFailedForUserAction,
            ImportState::Deleting => RecoveryAction::FinishDeletion,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RecoveryAction {
    RemoveOrResumeStaging,
    KeepAvailable,
    KeepFailedForUserAction,
    FinishDeletion,
}

#[cfg(test)]
mod tests {
    use super::*;

    fn metadata() -> ImportMetadata {
        ImportMetadata {
            id: "doc_123".to_owned(),
            display_name: "Physics notes.pdf".to_owned(),
            media_type: "application/pdf".to_owned(),
            byte_size: 1024,
            digest: ContentDigest([0xab; 32]),
        }
    }

    fn limits() -> ImportLimits {
        ImportLimits { max_source_bytes: 4096, max_display_name_chars: 100 }
    }

    #[test]
    fn digest_hex_round_trip_is_stable_and_case_insensitive() {
        let digest = ContentDigest([0xab; 32]);
        assert_eq!(ContentDigest::from_hex(&digest.to_hex()).unwrap(), digest);
        assert_eq!(ContentDigest::from_hex(&"AB".repeat(32)).unwrap(), digest);
        assert_eq!(ContentDigest::from_hex("bad").unwrap_err(), MetadataError::InvalidDigest);
    }

    #[test]
    fn metadata_rejects_paths_and_unsupported_content() {
        let mut record = metadata();
        record.id = "../private".to_owned();
        assert_eq!(record.validate(limits()), Err(MetadataError::InvalidId));
        record = metadata();
        record.media_type = "application/octet-stream".to_owned();
        assert_eq!(record.validate(limits()), Err(MetadataError::InvalidMediaType));
    }

    #[test]
    fn metadata_enforces_source_and_name_bounds() {
        let mut record = metadata();
        record.byte_size = 0;
        assert_eq!(record.validate(limits()), Err(MetadataError::EmptySource));
        record = metadata();
        record.byte_size = 4097;
        assert_eq!(record.validate(limits()), Err(MetadataError::SourceTooLarge));
        record = metadata();
        record.display_name = "x".repeat(101);
        assert_eq!(record.validate(limits()), Err(MetadataError::DisplayNameTooLong));
    }

    #[test]
    fn staging_is_never_searchable_and_can_be_recovered() {
        let record = ImportRecord::new(metadata(), limits()).unwrap();
        assert_eq!(record.recovery_action(), RecoveryAction::RemoveOrResumeStaging);
    }

    #[test]
    fn ready_transition_requires_pages_and_version() {
        let mut record = ImportRecord::new(metadata(), limits()).unwrap();
        assert_eq!(record.mark_ready(0, "v1"), Err(TransitionError::InvalidPageCount));
        assert_eq!(record.mark_ready(3, "../bad"), Err(TransitionError::InvalidExtractorVersion));
        record.mark_ready(3, "pdftext-1.0").unwrap();
        assert_eq!(record.recovery_action(), RecoveryAction::KeepAvailable);
        assert_eq!(record.mark_ready(3, "pdftext-1.0"), Err(TransitionError::NotStaging));
    }

    #[test]
    fn failures_store_codes_not_arbitrary_parser_messages() {
        let mut record = ImportRecord::new(metadata(), limits()).unwrap();
        assert_eq!(record.mark_failed("parser failed: secret text"), Err(TransitionError::InvalidErrorCode));
        record.mark_failed("malformed_pdf").unwrap();
        assert_eq!(
            record.recovery_action(),
            RecoveryAction::KeepFailedForUserAction
        );
    }

    #[test]
    fn deletion_is_explicit_and_recoverable() {
        let mut record = ImportRecord::new(metadata(), limits()).unwrap();
        assert_eq!(record.begin_delete(), Err(TransitionError::NotDeletable));
        record.mark_ready(2, "v1").unwrap();
        record.begin_delete().unwrap();
        assert_eq!(record.recovery_action(), RecoveryAction::FinishDeletion);
        assert_eq!(record.begin_delete(), Err(TransitionError::NotDeletable));
    }
}
