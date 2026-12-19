//! Small orchestration boundary joining request classification and scheduling.
//!
//! This crate owns the scheduler and model lifecycle together so callers cannot
//! independently unload a model while an inference job using it is active.
//! It still does not load files, run inference, or enforce operating-system RAM limits.

use novamp_controller::{plan_request, ExecutionPlan, RequestContext, Specialist};
use novamp_runtime::{AdmissionRejection, BackendError, MemoryPolicy, MemorySnapshot, ModelBackend, ModelProfile};
use novamp_scheduler::{
    CancelResult, ClientClass, EnqueueError, Job, LifecycleError, ModelKind, ModelLifecycle,
    ModelState, ScheduleError, Scheduler,
};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OrchestrationError {
    Enqueue(EnqueueError),
    Lifecycle(LifecycleError),
    Schedule(ScheduleError),
    ModelInUse,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ExecutionError {
    NoQueuedJob,
    ProfileModelMismatch { queued: ModelKind, profile: ModelKind },
    Admission(AdmissionRejection),
    Backend(BackendError),
    Orchestration(OrchestrationError),
    ModelUnavailable(ModelState),
    ActiveJobLost(u64),
}

impl From<EnqueueError> for OrchestrationError {
    fn from(value: EnqueueError) -> Self { Self::Enqueue(value) }
}
impl From<LifecycleError> for OrchestrationError {
    fn from(value: LifecycleError) -> Self { Self::Lifecycle(value) }
}
impl From<ScheduleError> for OrchestrationError {
    fn from(value: ScheduleError) -> Self { Self::Schedule(value) }
}

/// Owns both pieces of mutable runtime policy; do not split these into
/// independently managed objects.
pub struct Orchestrator {
    scheduler: Scheduler,
    lifecycle: ModelLifecycle,
}

impl Orchestrator {
    pub fn new(queue_capacity: usize) -> Self {
        Self { scheduler: Scheduler::new(queue_capacity), lifecycle: ModelLifecycle::default() }
    }

    /// Classify and enqueue a request. Document retrieval currently uses the
    /// general language model plus a retrieval step, not a separate model kind.
    pub fn submit(
        &mut self,
        id: u64,
        client: ClientClass,
        text: &str,
        context: RequestContext,
    ) -> Result<ExecutionPlan, OrchestrationError> {
        let plan = plan_request(text, context);
        let job = Job { id, client, model: model_for_specialist(plan.specialist) };
        self.scheduler.enqueue(job)?;
        Ok(plan)
    }

    pub fn queued_len(&self) -> usize { self.scheduler.queued_len() }
    pub fn active_job(&self) -> Option<novamp_scheduler::ActiveJob> { self.scheduler.active() }

    /// Obtain this before dispatching execution so another thread can signal
    /// cancellation without needing a mutable borrow of the orchestrator.
    pub fn cancellation_token(&self, id: u64) -> Option<novamp_scheduler::CancellationToken> {
        self.scheduler.cancellation_token(id)
    }
    pub fn model_state(&self) -> ModelState { self.lifecycle.state() }

    pub fn next_required_model(&self) -> Option<ModelKind> {
        self.scheduler.next_required_model()
    }

    pub fn mark_model_failed(&mut self) -> Result<(), OrchestrationError> {
        self.lifecycle.mark_failed()?;
        Ok(())
    }

    /// Executes one queued job through a concrete backend.
    ///
    /// The caller must supply a fresh memory snapshot and a timestamp from the
    /// same monotonic clock. Profiles must contain measured values for the
    /// exact model/runtime/device. This method serializes load, inference and
    /// unload through the orchestrator's single-model lifecycle; it does not
    /// make memory admission a hard reservation.
    pub fn execute_next<B: ModelBackend>(
        &mut self,
        backend: &mut B,
        policy: MemoryPolicy,
        profile: &ModelProfile,
        context_tokens: u32,
        snapshot: MemorySnapshot,
        now_ms: u64,
        input: &str,
    ) -> Result<String, ExecutionError> {
        let model = self.scheduler.next_required_model().ok_or(ExecutionError::NoQueuedJob)?;
        if profile.model != model {
            return Err(ExecutionError::ProfileModelMismatch { queued: model, profile: profile.model });
        }

        match self.lifecycle.state() {
            ModelState::Ready(resident) if resident != model => {
                self.begin_model_unload().map_err(ExecutionError::Orchestration)?;
                if let Err(error) = backend.unload(resident) {
                    let _ = self.mark_model_failed();
                    return Err(ExecutionError::Backend(error));
                }
                self.mark_model_unloaded().map_err(ExecutionError::Orchestration)?;
            }
            ModelState::Unloaded => {}
            ModelState::Ready(_) => {}
            state => return Err(ExecutionError::ModelUnavailable(state)),
        }

        if self.lifecycle.state() == ModelState::Unloaded {
            policy.evaluate(profile, context_tokens, snapshot, now_ms)
                .map_err(ExecutionError::Admission)?;
            self.begin_model_load(model).map_err(ExecutionError::Orchestration)?;
            if let Err(error) = backend.load(model) {
                let _ = self.mark_model_failed();
                return Err(ExecutionError::Backend(error));
            }
            self.mark_model_ready(model).map_err(ExecutionError::Orchestration)?;
        } else {
            policy.evaluate_resident(profile, context_tokens, snapshot, now_ms)
                .map_err(ExecutionError::Admission)?;
        }

        let job = self.start_next().map_err(ExecutionError::Orchestration)?;
        let cancellation = self.scheduler.active().map(|active| active.cancellation_token())
            .ok_or(ExecutionError::ActiveJobLost(job.id))?;
        let result = backend.infer(job.model, input, &cancellation);
        let finished = self.finish_active(job.id);
        if !finished {
            return Err(ExecutionError::ActiveJobLost(job.id));
        }
        result.map_err(ExecutionError::Backend)
    }

    pub fn begin_model_load(&mut self, model: ModelKind) -> Result<(), OrchestrationError> {
        self.lifecycle.begin_load(model)?;
        Ok(())
    }

    pub fn mark_model_ready(&mut self, model: ModelKind) -> Result<(), OrchestrationError> {
        self.lifecycle.mark_ready(model)?;
        Ok(())
    }

    /// Refuses to begin unloading while an active job is using this model.
    pub fn begin_model_unload(&mut self) -> Result<(), OrchestrationError> {
        if let Some(active) = self.scheduler.active() {
            if self.lifecycle.state() == ModelState::Ready(active.job.model) {
                return Err(OrchestrationError::ModelInUse);
            }
        }
        self.lifecycle.begin_unload()?;
        Ok(())
    }

    /// Call only after the platform runtime confirms the model is actually unloaded.
    pub fn mark_model_unloaded(&mut self) -> Result<(), OrchestrationError> {
        self.lifecycle.mark_unloaded()?;
        Ok(())
    }

    pub fn start_next(&mut self) -> Result<Job, OrchestrationError> {
        Ok(self.scheduler.start_next(&self.lifecycle)?)
    }

    pub fn finish_active(&mut self, id: u64) -> bool { self.scheduler.finish_active(id) }
    pub fn cancel(&mut self, id: u64) -> CancelResult { self.scheduler.cancel(id) }
}

fn model_for_specialist(specialist: Specialist) -> ModelKind {
    match specialist {
        Specialist::GeneralLanguage | Specialist::DocumentRetrieval => ModelKind::General,
        Specialist::Mathematics => ModelKind::Mathematics,
        Specialist::Ocr => ModelKind::Ocr,
        Specialist::VisionLanguage => ModelKind::Vision,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ready(orchestrator: &mut Orchestrator, model: ModelKind) {
        orchestrator.begin_model_load(model).unwrap();
        orchestrator.mark_model_ready(model).unwrap();
    }

    #[test]
    fn general_request_is_classified_and_scheduled() {
        let mut o = Orchestrator::new(4);
        let plan = o.submit(1, ClientClass::Primary, "Explain photosynthesis", RequestContext::default()).unwrap();
        assert_eq!(plan.specialist, Specialist::GeneralLanguage);
        ready(&mut o, ModelKind::General);
        assert_eq!(o.start_next().unwrap().model, ModelKind::General);
    }

    #[test]
    fn maths_request_maps_to_math_model() {
        let mut o = Orchestrator::new(4);
        let plan = o.submit(1, ClientClass::Primary, "Solve this equation", RequestContext::default()).unwrap();
        assert_eq!(plan.specialist, Specialist::Mathematics);
        ready(&mut o, ModelKind::Mathematics);
        assert_eq!(o.start_next().unwrap().model, ModelKind::Mathematics);
    }

    #[test]
    fn pdf_request_maps_to_general_model_and_keeps_retrieval_plan() {
        let mut o = Orchestrator::new(4);
        let plan = o.submit(1, ClientClass::Primary, "Summarise this file", RequestContext { has_pdf: true, has_image: false }).unwrap();
        assert!(plan.retrieve_documents);
        ready(&mut o, ModelKind::General);
        assert_eq!(o.start_next().unwrap().model, ModelKind::General);
    }

    #[test]
    fn image_question_maps_to_vision_model() {
        let mut o = Orchestrator::new(4);
        let plan = o.submit(1, ClientClass::Primary, "Explain this diagram", RequestContext { has_pdf: false, has_image: true }).unwrap();
        assert_eq!(plan.specialist, Specialist::VisionLanguage);
        ready(&mut o, ModelKind::Vision);
        assert_eq!(o.start_next().unwrap().model, ModelKind::Vision);
    }

    #[test]
    fn text_extraction_maps_to_ocr_model() {
        let mut o = Orchestrator::new(4);
        let plan = o.submit(1, ClientClass::Primary, "Extract text", RequestContext::default()).unwrap();
        assert_eq!(plan.specialist, Specialist::Ocr);
        ready(&mut o, ModelKind::Ocr);
        assert_eq!(o.start_next().unwrap().model, ModelKind::Ocr);
    }

    #[test]
    fn cannot_unload_model_while_job_is_active() {
        let mut o = Orchestrator::new(4);
        o.submit(1, ClientClass::Primary, "Hello", RequestContext::default()).unwrap();
        ready(&mut o, ModelKind::General);
        o.start_next().unwrap();
        assert_eq!(o.begin_model_unload(), Err(OrchestrationError::ModelInUse));
        assert!(o.finish_active(1));
        o.begin_model_unload().unwrap();
    }

    #[test]
    fn unsupported_model_readiness_does_not_start_job() {
        let mut o = Orchestrator::new(4);
        o.submit(1, ClientClass::Primary, "Solve equation", RequestContext::default()).unwrap();
        ready(&mut o, ModelKind::General);
        assert_eq!(o.start_next(), Err(OrchestrationError::Schedule(ScheduleError::ModelNotReady)));
    }

    #[test]
    fn duplicate_job_id_is_rejected_across_submissions() {
        let mut o = Orchestrator::new(4);
        o.submit(9, ClientClass::Primary, "Hello", RequestContext::default()).unwrap();
        assert_eq!(o.submit(9, ClientClass::Secondary, "Solve equation", RequestContext::default()), Err(OrchestrationError::Enqueue(EnqueueError::DuplicateId)));
    }

    struct MockBackend {
        calls: Vec<String>,
        fail_on: Option<novamp_runtime::BackendOperation>,
    }
    impl MockBackend {
        fn new() -> Self { Self { calls: Vec::new(), fail_on: None } }
        fn failing(operation: novamp_runtime::BackendOperation) -> Self {
            Self { calls: Vec::new(), fail_on: Some(operation) }
        }
        fn record(&mut self, operation: novamp_runtime::BackendOperation, label: String) -> Result<(), BackendError> {
            self.calls.push(label);
            if self.fail_on == Some(operation) {
                return Err(BackendError { operation, message: "mock backend failure".into() });
            }
            Ok(())
        }
    }
    impl ModelBackend for MockBackend {
        fn load(&mut self, model: ModelKind) -> Result<(), BackendError> {
            self.record(novamp_runtime::BackendOperation::Load, format!("load:{model:?}"))
        }
        fn unload(&mut self, model: ModelKind) -> Result<(), BackendError> {
            self.record(novamp_runtime::BackendOperation::Unload, format!("unload:{model:?}"))
        }
        fn infer(&mut self, model: ModelKind, input: &str, _cancellation: &novamp_scheduler::CancellationToken) -> Result<String, BackendError> {
            self.record(novamp_runtime::BackendOperation::Infer, format!("infer:{model:?}:{input}"))?;
            Ok("mock response".into())
        }
    }
    fn test_profile(model: ModelKind) -> ModelProfile {
        ModelProfile { model, resident_model_bytes: 1_000, runtime_overhead_bytes: 100,
            kv_cache_bytes_per_token: 2, inference_scratch_bytes: 50, max_context_tokens: 128 }
    }
    fn test_policy() -> MemoryPolicy {
        MemoryPolicy { reserve_after_load_bytes: 100, max_snapshot_age_ms: 1_000 }
    }
    fn test_snapshot(available_bytes: u64) -> MemorySnapshot {
        MemorySnapshot { available_bytes, captured_at_ms: 100 }
    }
    #[test]
    fn memory_admission_happens_before_backend_load() {
        let mut o = Orchestrator::new(2);
        o.submit(1, ClientClass::Primary, "Explain this", RequestContext::default()).unwrap();
        let mut backend = MockBackend::new();
        let error = o.execute_next(&mut backend, test_policy(), &test_profile(ModelKind::General),
            10, test_snapshot(1_000), 101, "question").unwrap_err();
        assert!(matches!(error, ExecutionError::Admission(AdmissionRejection::InsufficientAvailableMemory { .. })));
        assert!(backend.calls.is_empty());
        assert_eq!(o.model_state(), ModelState::Unloaded);
    }
    #[test]
    fn backend_load_then_inference_runs_in_order() {
        let mut o = Orchestrator::new(2);
        o.submit(1, ClientClass::Primary, "Explain this", RequestContext::default()).unwrap();
        let mut backend = MockBackend::new();
        let output = o.execute_next(&mut backend, test_policy(), &test_profile(ModelKind::General),
            10, test_snapshot(2_000), 101, "question").unwrap();
        assert_eq!(output, "mock response");
        assert_eq!(backend.calls, vec!["load:General", "infer:General:question"]);
        assert_eq!(o.model_state(), ModelState::Ready(ModelKind::General));
        assert_eq!(o.active_job(), None);
    }
    #[test]
    fn backend_load_failure_is_reported_and_model_is_failed() {
        let mut o = Orchestrator::new(2);
        o.submit(1, ClientClass::Primary, "Explain this", RequestContext::default()).unwrap();
        let mut backend = MockBackend::failing(novamp_runtime::BackendOperation::Load);
        let error = o.execute_next(&mut backend, test_policy(), &test_profile(ModelKind::General),
            10, test_snapshot(2_000), 101, "question").unwrap_err();
        assert!(matches!(error, ExecutionError::Backend(BackendError { operation: novamp_runtime::BackendOperation::Load, .. })));
        assert_eq!(o.model_state(), ModelState::Failed(ModelKind::General));
        assert_eq!(backend.calls, vec!["load:General"]);
    }
    #[test]
    fn switching_models_unloads_before_loading_the_next() {
        let mut o = Orchestrator::new(3);
        let mut backend = MockBackend::new();
        o.submit(1, ClientClass::Primary, "Explain this", RequestContext::default()).unwrap();
        o.execute_next(&mut backend, test_policy(), &test_profile(ModelKind::General),
            10, test_snapshot(2_000), 101, "first").unwrap();
        o.submit(2, ClientClass::Primary, "Solve equation", RequestContext::default()).unwrap();
        o.execute_next(&mut backend, test_policy(), &test_profile(ModelKind::Mathematics),
            10, test_snapshot(2_000), 102, "second").unwrap();
        assert_eq!(backend.calls, vec!["load:General", "infer:General:first", "unload:General",
            "load:Mathematics", "infer:Mathematics:second"]);
        assert_eq!(o.model_state(), ModelState::Ready(ModelKind::Mathematics));
    }
    #[test]
    fn inference_failure_is_reported_and_active_job_is_finished() {
        let mut o = Orchestrator::new(2);
        o.submit(1, ClientClass::Primary, "Explain this", RequestContext::default()).unwrap();
        let mut backend = MockBackend::failing(novamp_runtime::BackendOperation::Infer);
        let error = o.execute_next(&mut backend, test_policy(), &test_profile(ModelKind::General),
            10, test_snapshot(2_000), 101, "question").unwrap_err();
        assert!(matches!(error, ExecutionError::Backend(BackendError { operation: novamp_runtime::BackendOperation::Infer, .. })));
        assert_eq!(o.active_job(), None);
        assert_eq!(o.model_state(), ModelState::Ready(ModelKind::General));
    }

    #[test]
    fn unload_failure_marks_resident_model_failed_and_does_not_load_next() {
        let mut o = Orchestrator::new(3);
        let mut backend = MockBackend::new();
        o.submit(1, ClientClass::Primary, "Explain this", RequestContext::default()).unwrap();
        o.execute_next(&mut backend, test_policy(), &test_profile(ModelKind::General),
            10, test_snapshot(2_000), 101, "first").unwrap();
        o.submit(2, ClientClass::Primary, "Solve equation", RequestContext::default()).unwrap();
        backend.fail_on = Some(novamp_runtime::BackendOperation::Unload);
        let error = o.execute_next(&mut backend, test_policy(), &test_profile(ModelKind::Mathematics),
            10, test_snapshot(2_000), 102, "second").unwrap_err();
        assert!(matches!(error, ExecutionError::Backend(BackendError { operation: novamp_runtime::BackendOperation::Unload, .. })));
        assert_eq!(o.model_state(), ModelState::Failed(ModelKind::General));
        assert_eq!(backend.calls, vec!["load:General", "infer:General:first", "unload:General"]);
    }
}
