//! Conservative model-load admission policy for Novamp AI OS.
//!
//! This crate does not load or execute models and cannot enforce kernel/process
//! memory limits. It evaluates explicit model profiles against a fresh memory
//! snapshot. Profiles must be populated from measurements for the chosen
//! runtime/model/device; placeholder or guessed values must not be treated as
//! evidence that a model fits.

use novamp_scheduler::{CancellationToken, ModelKind};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ModelProfile {
    pub model: ModelKind,
    pub resident_model_bytes: u64,
    pub runtime_overhead_bytes: u64,
    pub kv_cache_bytes_per_token: u64,
    pub inference_scratch_bytes: u64,
    pub max_context_tokens: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MemorySnapshot {
    pub available_bytes: u64,
    pub captured_at_ms: u64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MemoryPolicy {
    pub reserve_after_load_bytes: u64,
    pub max_snapshot_age_ms: u64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ProfileError {
    ZeroContextLimit,
    ZeroResidentModelSize,
    ContextExceedsProfile,
    ArithmeticOverflow,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AdmissionRejection {
    StaleMemorySnapshot,
    SnapshotFromFuture,
    InvalidProfile(ProfileError),
    InsufficientAvailableMemory { available_bytes: u64, required_bytes: u64 },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Admission {
    pub model: ModelKind,
    pub projected_peak_bytes: u64,
    pub available_before_load_bytes: u64,
    pub required_available_bytes: u64,
    pub projected_available_after_peak_bytes: u64,
}

impl ModelProfile {
    pub fn projected_peak_bytes(&self, context_tokens: u32) -> Result<u64, ProfileError> {
        if self.max_context_tokens == 0 { return Err(ProfileError::ZeroContextLimit); }
        if self.resident_model_bytes == 0 { return Err(ProfileError::ZeroResidentModelSize); }
        if context_tokens > self.max_context_tokens { return Err(ProfileError::ContextExceedsProfile); }
        let kv_bytes = self.kv_cache_bytes_per_token
            .checked_mul(u64::from(context_tokens)).ok_or(ProfileError::ArithmeticOverflow)?;
        self.resident_model_bytes
            .checked_add(self.runtime_overhead_bytes)
            .and_then(|v| v.checked_add(kv_bytes))
            .and_then(|v| v.checked_add(self.inference_scratch_bytes))
            .ok_or(ProfileError::ArithmeticOverflow)
    }
}

impl MemoryPolicy {
    /// now_ms and the snapshot timestamp must use the same monotonic clock.
    pub fn evaluate(
        &self,
        profile: &ModelProfile,
        context_tokens: u32,
        snapshot: MemorySnapshot,
        now_ms: u64,
    ) -> Result<Admission, AdmissionRejection> {
        if snapshot.captured_at_ms > now_ms {
            return Err(AdmissionRejection::SnapshotFromFuture);
        }
        if now_ms - snapshot.captured_at_ms > self.max_snapshot_age_ms {
            return Err(AdmissionRejection::StaleMemorySnapshot);
        }
        let projected_peak_bytes = profile.projected_peak_bytes(context_tokens)
            .map_err(AdmissionRejection::InvalidProfile)?;
        let required_available_bytes = projected_peak_bytes
            .checked_add(self.reserve_after_load_bytes)
            .ok_or(AdmissionRejection::InvalidProfile(ProfileError::ArithmeticOverflow))?;
        if snapshot.available_bytes < required_available_bytes {
            return Err(AdmissionRejection::InsufficientAvailableMemory {
                available_bytes: snapshot.available_bytes,
                required_bytes: required_available_bytes,
            });
        }
        Ok(Admission {
            model: profile.model,
            projected_peak_bytes,
            available_before_load_bytes: snapshot.available_bytes,
            required_available_bytes,
            projected_available_after_peak_bytes: snapshot.available_bytes - projected_peak_bytes,
        })
    }

    /// Check only additional inference-time memory when the model is already
    /// resident; resident model bytes must not be counted a second time.
    pub fn evaluate_resident(
        &self,
        profile: &ModelProfile,
        context_tokens: u32,
        snapshot: MemorySnapshot,
        now_ms: u64,
    ) -> Result<Admission, AdmissionRejection> {
        if snapshot.captured_at_ms > now_ms {
            return Err(AdmissionRejection::SnapshotFromFuture);
        }
        if now_ms - snapshot.captured_at_ms > self.max_snapshot_age_ms {
            return Err(AdmissionRejection::StaleMemorySnapshot);
        }
        let peak = profile.projected_peak_bytes(context_tokens)
            .map_err(AdmissionRejection::InvalidProfile)?;
        let incremental = peak.checked_sub(profile.resident_model_bytes)
            .ok_or(AdmissionRejection::InvalidProfile(ProfileError::ArithmeticOverflow))?;
        let required = incremental.checked_add(self.reserve_after_load_bytes)
            .ok_or(AdmissionRejection::InvalidProfile(ProfileError::ArithmeticOverflow))?;
        if snapshot.available_bytes < required {
            return Err(AdmissionRejection::InsufficientAvailableMemory {
                available_bytes: snapshot.available_bytes,
                required_bytes: required,
            });
        }
        Ok(Admission {
            model: profile.model,
            projected_peak_bytes: incremental,
            available_before_load_bytes: snapshot.available_bytes,
            required_available_bytes: required,
            projected_available_after_peak_bytes: snapshot.available_bytes - incremental,
        })
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MemInfoParseError {
    MissingMemAvailable,
    DuplicateMemAvailable,
    MalformedMemAvailable,
    UnsupportedUnit,
    ArithmeticOverflow,
}

/// Parse Linux/Android /proc/meminfo's MemAvailable line into bytes.
/// This parser does not read the file itself; the Android adapter supplies text.
pub fn parse_mem_available_bytes(meminfo: &str) -> Result<u64, MemInfoParseError> {
    let mut found: Option<u64> = None;
    for line in meminfo.lines() {
        let Some((key, value)) = line.split_once(':') else { continue };
        if key.trim() != "MemAvailable" { continue; }
        if found.is_some() { return Err(MemInfoParseError::DuplicateMemAvailable); }
        let mut fields = value.split_whitespace();
        let amount = fields.next().ok_or(MemInfoParseError::MalformedMemAvailable)?
            .parse::<u64>().map_err(|_| MemInfoParseError::MalformedMemAvailable)?;
        let unit = fields.next().ok_or(MemInfoParseError::UnsupportedUnit)?;
        if unit != "kB" || fields.next().is_some() { return Err(MemInfoParseError::UnsupportedUnit); }
        found = Some(amount.checked_mul(1024).ok_or(MemInfoParseError::ArithmeticOverflow)?);
    }
    found.ok_or(MemInfoParseError::MissingMemAvailable)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn profile() -> ModelProfile {
        ModelProfile {
            model: ModelKind::General,
            resident_model_bytes: 1_000,
            runtime_overhead_bytes: 200,
            kv_cache_bytes_per_token: 2,
            inference_scratch_bytes: 100,
            max_context_tokens: 1_000,
        }
    }
    fn policy() -> MemoryPolicy {
        MemoryPolicy { reserve_after_load_bytes: 500, max_snapshot_age_ms: 1_000 }
    }
    fn snapshot(available_bytes: u64) -> MemorySnapshot {
        MemorySnapshot { available_bytes, captured_at_ms: 5_000 }
    }

    #[test]
    fn parses_android_meminfo_available_value() {
        let input = "MemTotal:        3900000 kB\nMemFree:          100000 kB\nMemAvailable:    1250000 kB\n";
        assert_eq!(parse_mem_available_bytes(input), Ok(1_280_000_000));
    }
    #[test]
    fn rejects_missing_memavailable() {
        assert_eq!(parse_mem_available_bytes("MemTotal: 100 kB\n"), Err(MemInfoParseError::MissingMemAvailable));
    }
    #[test]
    fn rejects_duplicate_memavailable() {
        assert_eq!(parse_mem_available_bytes("MemAvailable: 1 kB\nMemAvailable: 2 kB\n"), Err(MemInfoParseError::DuplicateMemAvailable));
    }
    #[test]
    fn rejects_malformed_or_unsupported_meminfo() {
        assert_eq!(parse_mem_available_bytes("MemAvailable: nope kB\n"), Err(MemInfoParseError::MalformedMemAvailable));
        assert_eq!(parse_mem_available_bytes("MemAvailable: 10 MB\n"), Err(MemInfoParseError::UnsupportedUnit));
    }
    #[test]
    fn detects_meminfo_unit_conversion_overflow() {
        assert_eq!(parse_mem_available_bytes("MemAvailable: 18446744073709551615 kB\n"), Err(MemInfoParseError::ArithmeticOverflow));
    }

    #[test]
    fn accepts_when_peak_and_reserve_fit() {
        let decision = policy().evaluate(&profile(), 100, snapshot(2_000), 5_100).unwrap();
        assert_eq!(decision.projected_peak_bytes, 1_500);
        assert_eq!(decision.required_available_bytes, 2_000);
        assert_eq!(decision.projected_available_after_peak_bytes, 500);
    }
    #[test]
    fn rejects_when_available_memory_is_below_peak_plus_reserve() {
        assert_eq!(policy().evaluate(&profile(), 100, snapshot(1_999), 5_100),
            Err(AdmissionRejection::InsufficientAvailableMemory { available_bytes: 1_999, required_bytes: 2_000 }));
    }
    #[test]
    fn rejects_stale_snapshot() {
        assert_eq!(policy().evaluate(&profile(), 100, snapshot(10_000), 6_001),
            Err(AdmissionRejection::StaleMemorySnapshot));
    }
    #[test]
    fn rejects_snapshot_timestamp_from_future() {
        assert_eq!(policy().evaluate(&profile(), 100, snapshot(10_000), 4_999),
            Err(AdmissionRejection::SnapshotFromFuture));
    }
    #[test]
    fn rejects_zero_resident_model_size() {
        let mut p = profile(); p.resident_model_bytes = 0;
        assert_eq!(policy().evaluate(&p, 100, snapshot(10_000), 5_100),
            Err(AdmissionRejection::InvalidProfile(ProfileError::ZeroResidentModelSize)));
    }
    #[test]
    fn rejects_context_above_validated_limit() {
        assert_eq!(policy().evaluate(&profile(), 1_001, snapshot(10_000), 5_100),
            Err(AdmissionRejection::InvalidProfile(ProfileError::ContextExceedsProfile)));
    }
    #[test]
    fn rejects_zero_context_profile() {
        let mut p = profile(); p.max_context_tokens = 0;
        assert_eq!(policy().evaluate(&p, 1, snapshot(10_000), 5_100),
            Err(AdmissionRejection::InvalidProfile(ProfileError::ZeroContextLimit)));
    }
    #[test]
    fn detects_arithmetic_overflow() {
        let mut p = profile(); p.kv_cache_bytes_per_token = u64::MAX;
        assert_eq!(policy().evaluate(&p, 2, snapshot(u64::MAX), 5_100),
            Err(AdmissionRejection::InvalidProfile(ProfileError::ArithmeticOverflow)));
    }
    #[test]
    fn rejects_overflow_when_adding_reserved_headroom() {
        let mut p = profile();
        p.resident_model_bytes = u64::MAX - 1_000;
        p.runtime_overhead_bytes = 0; p.kv_cache_bytes_per_token = 0;
        p.inference_scratch_bytes = 0; p.max_context_tokens = 10;
        let strict = MemoryPolicy { reserve_after_load_bytes: 2_000, max_snapshot_age_ms: 1_000 };
        assert_eq!(strict.evaluate(&p, 1, snapshot(u64::MAX), 5_100),
            Err(AdmissionRejection::InvalidProfile(ProfileError::ArithmeticOverflow)));
    }
    #[test]
    fn preserves_model_kind_in_admission() {
        let mut p = profile(); p.model = ModelKind::Vision;
        assert_eq!(policy().evaluate(&p, 100, snapshot(2_000), 5_100).unwrap().model, ModelKind::Vision);
    }

    #[test]
    fn resident_admission_does_not_double_count_model_memory() {
        let decision = policy().evaluate_resident(&profile(), 100, snapshot(1_000), 5_100).unwrap();
        assert_eq!(decision.projected_peak_bytes, 500);
        assert_eq!(decision.required_available_bytes, 1_000);
    }

    #[test]
    fn resident_admission_rejects_insufficient_incremental_memory() {
        assert_eq!(policy().evaluate_resident(&profile(), 100, snapshot(999), 5_100),
            Err(AdmissionRejection::InsufficientAvailableMemory { available_bytes: 999, required_bytes: 1_000 }));
    }
}


/// Operation being performed by a concrete model backend.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BackendOperation { Load, Unload, Infer }

/// A backend failure with an operation label and diagnostic message.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BackendError {
    pub operation: BackendOperation,
    pub message: String,
}

/// Platform adapter contract for a single-resident-model inference backend.
///
/// Implementations may wrap llama.cpp or another engine. Methods are
/// synchronous by design in this first contract: an Android service can place
/// them on its dedicated worker thread. Implementations must return only after
/// load/unload has actually completed; they must not report success early.
pub trait ModelBackend {
    fn load(&mut self, model: ModelKind) -> Result<(), BackendError>;
    fn unload(&mut self, model: ModelKind) -> Result<(), BackendError>;
    fn infer(&mut self, model: ModelKind, input: &str, cancellation: &CancellationToken) -> Result<String, BackendError>;
}
