//! Bounded, deterministic scheduling primitives for Novamp AI OS.
//!
//! This crate does not run inference or create threads. It limits queued work,
//! tracks one active job, applies primary-client preference with bounded
//! fairness, and models the lifecycle of a single resident model.
use std::collections::VecDeque;
use std::sync::{atomic::{AtomicBool, Ordering}, Arc};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ModelKind { General, Mathematics, Vision, Ocr }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ClientClass { Primary, Secondary }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Job { pub id: u64, pub client: ClientClass, pub model: ModelKind }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum EnqueueError { QueueFull, DuplicateId }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CancelResult { RemovedFromQueue, CancellationRequested, NotFound }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ScheduleError { JobAlreadyActive, NoQueuedJob, ModelNotReady }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ModelState {
    Unloaded, Loading(ModelKind), Ready(ModelKind), Unloading(ModelKind), Failed(ModelKind),
}
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LifecycleError { InvalidTransition, DifferentModelStillResident }
#[derive(Debug, Clone)]
pub struct CancellationToken(Arc<AtomicBool>);
impl Default for CancellationToken {
    fn default() -> Self { Self(Arc::new(AtomicBool::new(false))) }
}
impl CancellationToken {
    pub fn cancel(&self) { self.0.store(true, Ordering::Release); }
    pub fn is_cancelled(&self) -> bool { self.0.load(Ordering::Acquire) }
}
impl PartialEq for CancellationToken {
    fn eq(&self, other: &Self) -> bool { Arc::ptr_eq(&self.0, &other.0) }
}
impl Eq for CancellationToken {}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ActiveJob { pub job: Job, cancellation: CancellationToken }
impl ActiveJob {
    pub fn cancellation_token(&self) -> CancellationToken { self.cancellation.clone() }
    pub fn cancellation_requested(&self) -> bool { self.cancellation.is_cancelled() }
}
#[derive(Debug, Clone)]
struct QueuedJob { job: Job, cancellation: CancellationToken }

/// Explicit state machine for at most one resident specialist model.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ModelLifecycle { state: ModelState }
impl Default for ModelLifecycle {
    fn default() -> Self { Self { state: ModelState::Unloaded } }
}
impl ModelLifecycle {
    pub fn state(&self) -> ModelState { self.state }
    pub fn begin_load(&mut self, model: ModelKind) -> Result<(), LifecycleError> {
        match self.state {
            ModelState::Unloaded => { self.state = ModelState::Loading(model); Ok(()) }
            ModelState::Ready(existing) if existing == model => Ok(()),
            ModelState::Ready(_) | ModelState::Loading(_) | ModelState::Unloading(_) =>
                Err(LifecycleError::DifferentModelStillResident),
            ModelState::Failed(_) => Err(LifecycleError::InvalidTransition),
        }
    }
    pub fn mark_ready(&mut self, model: ModelKind) -> Result<(), LifecycleError> {
        if self.state == ModelState::Loading(model) {
            self.state = ModelState::Ready(model); Ok(())
        } else { Err(LifecycleError::InvalidTransition) }
    }
    pub fn begin_unload(&mut self) -> Result<(), LifecycleError> {
        if let ModelState::Ready(model) = self.state {
            self.state = ModelState::Unloading(model); Ok(())
        } else { Err(LifecycleError::InvalidTransition) }
    }
    pub fn mark_unloaded(&mut self) -> Result<(), LifecycleError> {
        if matches!(self.state, ModelState::Unloading(_)) {
            self.state = ModelState::Unloaded; Ok(())
        } else { Err(LifecycleError::InvalidTransition) }
    }
    pub fn mark_failed(&mut self) -> Result<(), LifecycleError> {
        self.state = match self.state {
            ModelState::Loading(model) | ModelState::Ready(model) | ModelState::Unloading(model) => ModelState::Failed(model),
            _ => return Err(LifecycleError::InvalidTransition),
        };
        Ok(())
    }
    pub fn is_ready_for(&self, model: ModelKind) -> bool {
        self.state == ModelState::Ready(model)
    }
}

/// In-memory policy layer only; the runtime must enforce actual memory limits.
pub struct Scheduler {
    capacity: usize,
    primary_burst_limit: usize,
    primary_streak: usize,
    queue: VecDeque<QueuedJob>,
    active: Option<ActiveJob>,
}
impl Scheduler {
    /// Capacity limits waiting jobs, not the currently active job.
    pub fn new(capacity: usize) -> Self { Self::with_primary_burst_limit(capacity, 3) }
    pub fn with_primary_burst_limit(capacity: usize, primary_burst_limit: usize) -> Self {
        Self {
            capacity, primary_burst_limit: primary_burst_limit.max(1),
            primary_streak: 0, queue: VecDeque::new(), active: None,
        }
    }
    pub fn queued_len(&self) -> usize { self.queue.len() }
    pub fn active(&self) -> Option<ActiveJob> { self.active.clone() }
    /// Obtain a cancellation handle before handing execution to a worker thread.
    /// The handle can be signalled without locking the scheduler itself.
    pub fn cancellation_token(&self, id: u64) -> Option<CancellationToken> {
        self.queue.iter().find(|queued| queued.job.id == id).map(|queued| queued.cancellation.clone())
            .or_else(|| self.active.as_ref().filter(|active| active.job.id == id).map(ActiveJob::cancellation_token))
    }
    pub fn enqueue(&mut self, job: Job) -> Result<(), EnqueueError> {
        if self.active.as_ref().map(|a| a.job.id) == Some(job.id)
            || self.queue.iter().any(|queued| queued.job.id == job.id) {
            return Err(EnqueueError::DuplicateId);
        }
        if self.queue.len() >= self.capacity { return Err(EnqueueError::QueueFull); }
        self.queue.push_back(QueuedJob { job, cancellation: CancellationToken::default() }); Ok(())
    }
    /// Queued work is removed; active work receives a cooperative cancel flag.
    pub fn cancel(&mut self, id: u64) -> CancelResult {
        if let Some(index) = self.queue.iter().position(|queued| queued.job.id == id) {
            // Signal first so any previously issued handle observes cancellation,
            // even though the queued entry is immediately removed.
            if let Some(queued) = self.queue.get(index) {
                queued.cancellation.cancel();
            }
            self.queue.remove(index);
            return CancelResult::RemovedFromQueue;
        }
        if let Some(active) = self.active.as_ref() {
            if active.job.id == id {
                active.cancellation.cancel();
                return CancelResult::CancellationRequested;
            }
        }
        CancelResult::NotFound
    }
    /// Identifies the model needed next; it does not load the model.
    pub fn next_required_model(&self) -> Option<ModelKind> {
        self.select_next_index().map(|index| self.queue[index].job.model)
    }
    /// Starts work only when its specialist model is already ready.
    pub fn start_next(&mut self, lifecycle: &ModelLifecycle) -> Result<Job, ScheduleError> {
        if self.active.is_some() { return Err(ScheduleError::JobAlreadyActive); }
        let index = self.select_next_index().ok_or(ScheduleError::NoQueuedJob)?;
        let queued = self.queue[index].clone();
        let job = queued.job;
        if !lifecycle.is_ready_for(job.model) { return Err(ScheduleError::ModelNotReady); }
        self.queue.remove(index);
        self.active = Some(ActiveJob { job, cancellation: queued.cancellation });
        if job.client == ClientClass::Primary {
            self.primary_streak = self.primary_streak.saturating_add(1);
        } else { self.primary_streak = 0; }
        Ok(job)
    }
    pub fn finish_active(&mut self, id: u64) -> bool {
        if self.active.as_ref().map(|active| active.job.id) == Some(id) {
            self.active = None; true
        } else { false }
    }
    fn select_next_index(&self) -> Option<usize> {
        let has_secondary = self.queue.iter().any(|queued| queued.job.client == ClientClass::Secondary);
        if has_secondary && self.primary_streak >= self.primary_burst_limit {
            return self.queue.iter().position(|queued| queued.job.client == ClientClass::Secondary);
        }
        self.queue.iter().position(|queued| queued.job.client == ClientClass::Primary)
            .or_else(|| (!self.queue.is_empty()).then_some(0))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn job(id: u64, client: ClientClass, model: ModelKind) -> Job { Job { id, client, model } }
    fn ready(model: ModelKind) -> ModelLifecycle {
        let mut state = ModelLifecycle::default();
        state.begin_load(model).unwrap(); state.mark_ready(model).unwrap(); state
    }
    #[test]
    fn queued_cancellation_signals_previously_issued_token() {
        let mut s = Scheduler::new(2);
        s.enqueue(job(11, ClientClass::Primary, ModelKind::General)).unwrap();
        let token = s.cancellation_token(11).unwrap();
        assert_eq!(s.cancel(11), CancelResult::RemovedFromQueue);
        assert!(token.is_cancelled());
        assert!(s.cancellation_token(11).is_none());
    }

    #[test]
    fn token_obtained_before_dispatch_tracks_active_cancellation() {
        let mut s = Scheduler::new(2);
        s.enqueue(job(12, ClientClass::Primary, ModelKind::General)).unwrap();
        let token = s.cancellation_token(12).unwrap();
        s.start_next(&ready(ModelKind::General)).unwrap();
        assert!(!token.is_cancelled());
        assert_eq!(s.cancel(12), CancelResult::CancellationRequested);
        assert!(token.is_cancelled());
        assert!(s.active().unwrap().cancellation_requested());
    }

    #[test]
    fn finished_job_id_can_be_reused_without_stale_cancellation_state() {
        let mut s = Scheduler::new(2);
        let state = ready(ModelKind::General);
        s.enqueue(job(13, ClientClass::Primary, ModelKind::General)).unwrap();
        s.start_next(&state).unwrap();
        assert!(s.finish_active(13));
        s.enqueue(job(13, ClientClass::Primary, ModelKind::General)).unwrap();
        assert!(!s.cancellation_token(13).unwrap().is_cancelled());
    }

    #[test]
    fn queue_is_bounded_and_rejects_overflow() {
        let mut s = Scheduler::new(1);
        s.enqueue(job(1, ClientClass::Primary, ModelKind::General)).unwrap();
        assert_eq!(s.enqueue(job(2, ClientClass::Secondary, ModelKind::Ocr)), Err(EnqueueError::QueueFull));
        assert_eq!(s.queued_len(), 1);
    }
    #[test]
    fn duplicate_ids_are_rejected() {
        let mut s = Scheduler::new(3);
        s.enqueue(job(7, ClientClass::Primary, ModelKind::General)).unwrap();
        assert_eq!(s.enqueue(job(7, ClientClass::Secondary, ModelKind::Ocr)), Err(EnqueueError::DuplicateId));
    }
    #[test]
    fn primary_client_is_preferred() {
        let mut s = Scheduler::new(4);
        s.enqueue(job(1, ClientClass::Secondary, ModelKind::General)).unwrap();
        s.enqueue(job(2, ClientClass::Primary, ModelKind::General)).unwrap();
        assert_eq!(s.start_next(&ready(ModelKind::General)).unwrap().id, 2);
    }
    #[test]
    fn secondary_gets_a_turn_after_bounded_primary_burst() {
        let mut s = Scheduler::new(8);
        for id in 1..=4 { s.enqueue(job(id, ClientClass::Primary, ModelKind::General)).unwrap(); }
        s.enqueue(job(9, ClientClass::Secondary, ModelKind::General)).unwrap();
        let state = ready(ModelKind::General);
        for expected in 1..=3 {
            assert_eq!(s.start_next(&state).unwrap().id, expected);
            assert!(s.finish_active(expected));
        }
        assert_eq!(s.start_next(&state).unwrap().id, 9);
    }
    #[test]
    fn only_one_job_can_be_active() {
        let mut s = Scheduler::new(3);
        s.enqueue(job(1, ClientClass::Primary, ModelKind::General)).unwrap();
        s.enqueue(job(2, ClientClass::Primary, ModelKind::General)).unwrap();
        let state = ready(ModelKind::General);
        s.start_next(&state).unwrap();
        assert_eq!(s.start_next(&state), Err(ScheduleError::JobAlreadyActive));
    }
    #[test]
    fn wrong_model_must_not_start() {
        let mut s = Scheduler::new(2);
        s.enqueue(job(1, ClientClass::Primary, ModelKind::Vision)).unwrap();
        assert_eq!(s.start_next(&ready(ModelKind::General)), Err(ScheduleError::ModelNotReady));
        assert_eq!(s.next_required_model(), Some(ModelKind::Vision));
    }
    #[test]
    fn cancellation_removes_queued_or_flags_active_job() {
        let mut s = Scheduler::new(3);
        s.enqueue(job(1, ClientClass::Primary, ModelKind::General)).unwrap();
        s.enqueue(job(2, ClientClass::Secondary, ModelKind::General)).unwrap();
        assert_eq!(s.cancel(2), CancelResult::RemovedFromQueue);
        s.start_next(&ready(ModelKind::General)).unwrap();
        assert_eq!(s.cancel(1), CancelResult::CancellationRequested);
        assert!(s.active().unwrap().cancellation_requested());
    }
    #[test]
    fn cancellation_handle_can_signal_active_job_from_another_thread() {
        let mut s = Scheduler::new(2);
        s.enqueue(job(11, ClientClass::Primary, ModelKind::General)).unwrap();
        let handle = s.cancellation_token(11).unwrap();
        s.start_next(&ready(ModelKind::General)).unwrap();
        std::thread::spawn(move || handle.cancel()).join().unwrap();
        assert!(s.active().unwrap().cancellation_requested());
    }

    #[test]
    fn lifecycle_prevents_two_resident_models() {
        let mut state = ModelLifecycle::default();
        state.begin_load(ModelKind::General).unwrap();
        assert_eq!(state.begin_load(ModelKind::Vision), Err(LifecycleError::DifferentModelStillResident));
        state.mark_ready(ModelKind::General).unwrap();
        state.begin_unload().unwrap(); state.mark_unloaded().unwrap();
        state.begin_load(ModelKind::Vision).unwrap(); state.mark_ready(ModelKind::Vision).unwrap();
        assert!(state.is_ready_for(ModelKind::Vision));
    }
    #[test]
    fn invalid_lifecycle_transition_is_rejected() {
        let mut state = ModelLifecycle::default();
        assert_eq!(state.mark_ready(ModelKind::General), Err(LifecycleError::InvalidTransition));
    }
}
