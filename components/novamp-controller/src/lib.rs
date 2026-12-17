//! Lightweight, deterministic request routing for Novamp AI OS.
//!
//! This crate intentionally has no third-party dependencies and does not load
//! any model. It produces an execution plan; the scheduler and specialist
//! processes remain separate components.

/// The request class selected by the controller.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Intent {
    General,
    Mathematics,
    DocumentQuestion,
    Ocr,
    ImageUnderstanding,
}

/// A specialist capability. This is a logical capability, not a process name.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Specialist {
    GeneralLanguage,
    Mathematics,
    DocumentRetrieval,
    Ocr,
    VisionLanguage,
}

/// Input facts supplied by the gateway after validating the request payload.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct RequestContext {
    pub has_image: bool,
    pub has_pdf: bool,
}

/// A small plan for the scheduler. No model is loaded by this crate.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ExecutionPlan {
    pub intent: Intent,
    pub specialist: Specialist,
    pub retrieve_documents: bool,
    pub run_ocr: bool,
    pub use_calculator: bool,
}

/// Classify a request using conservative keyword rules.
///
/// Routing precedence:
/// 1. An attached image is routed to vision unless the user explicitly asks
///    only to extract/read text, in which case OCR is selected.
/// 2. An attached PDF is routed through document retrieval.
/// 3. Explicit OCR requests are routed to OCR.
/// 4. Mathematical language is routed to the maths specialist.
/// 5. Everything else goes to the general language specialist.
///
/// This is a first-stage router, not a semantic model. Unknown or ambiguous
/// requests safely fall back to general language.
pub fn plan_request(text: &str, context: RequestContext) -> ExecutionPlan {
    let normalized = text.to_lowercase();
    let wants_ocr = contains_any(
        &normalized,
        &["ocr", "extract text", "read the text", "transcribe", "อ่านข้อความ"],
    );

    if context.has_image && wants_ocr {
        return ExecutionPlan {
            intent: Intent::Ocr,
            specialist: Specialist::Ocr,
            retrieve_documents: false,
            run_ocr: true,
            use_calculator: false,
        };
    }

    if context.has_image {
        return ExecutionPlan {
            intent: Intent::ImageUnderstanding,
            specialist: Specialist::VisionLanguage,
            retrieve_documents: false,
            run_ocr: wants_ocr,
            use_calculator: false,
        };
    }

    if context.has_pdf || contains_any(
        &normalized,
        &["in this pdf", "in the pdf", "from this pdf", "in this book", "from this book", "from the document", "according to the chapter"],
    ) {
        return ExecutionPlan {
            intent: Intent::DocumentQuestion,
            specialist: Specialist::DocumentRetrieval,
            retrieve_documents: true,
            run_ocr: false,
            use_calculator: looks_mathematical(&normalized),
        };
    }

    if wants_ocr {
        return ExecutionPlan {
            intent: Intent::Ocr,
            specialist: Specialist::Ocr,
            retrieve_documents: false,
            run_ocr: true,
            use_calculator: false,
        };
    }

    if looks_mathematical(&normalized) {
        return ExecutionPlan {
            intent: Intent::Mathematics,
            specialist: Specialist::Mathematics,
            retrieve_documents: false,
            run_ocr: false,
            use_calculator: true,
        };
    }

    ExecutionPlan {
        intent: Intent::General,
        specialist: Specialist::GeneralLanguage,
        retrieve_documents: false,
        run_ocr: false,
        use_calculator: false,
    }
}

fn contains_any(text: &str, needles: &[&str]) -> bool {
    needles.iter().any(|needle| text.contains(needle))
}

fn looks_mathematical(text: &str) -> bool {
    contains_any(
        text,
        &[
            "solve",
            "equation",
            "calculate",
            "differentiate",
            "integrate",
            "derivative",
            "integral",
            "probability",
            "mathematics",
            "maths",
            "algebra",
            "geometry",
            "trigonometry",
            "factorise",
            "factorize",
            "simplify",
            "quadratic",
            "matrix",
            "matrices",
            "coordinate",
            "circle",
            "3d",
            "unit conversion",
        ],
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn plain_question_uses_general_model() {
        let plan = plan_request("Explain photosynthesis simply", RequestContext::default());
        assert_eq!(plan.intent, Intent::General);
        assert_eq!(plan.specialist, Specialist::GeneralLanguage);
        assert!(!plan.retrieve_documents);
    }

    #[test]
    fn explicit_math_uses_math_specialist_and_calculator() {
        let plan = plan_request("Solve this quadratic equation", RequestContext::default());
        assert_eq!(plan.intent, Intent::Mathematics);
        assert_eq!(plan.specialist, Specialist::Mathematics);
        assert!(plan.use_calculator);
    }

    #[test]
    fn attached_pdf_uses_document_retrieval() {
        let plan = plan_request(
            "Summarise chapter three",
            RequestContext { has_pdf: true, has_image: false },
        );
        assert_eq!(plan.intent, Intent::DocumentQuestion);
        assert_eq!(plan.specialist, Specialist::DocumentRetrieval);
        assert!(plan.retrieve_documents);
    }

    #[test]
    fn maths_question_about_pdf_retrieves_and_validates() {
        let plan = plan_request(
            "Solve the equation from this book",
            RequestContext::default(),
        );
        assert_eq!(plan.intent, Intent::DocumentQuestion);
        assert!(plan.retrieve_documents);
        assert!(plan.use_calculator);
    }

    #[test]
    fn image_question_uses_vision_specialist() {
        let plan = plan_request(
            "Explain this diagram",
            RequestContext { has_pdf: false, has_image: true },
        );
        assert_eq!(plan.intent, Intent::ImageUnderstanding);
        assert_eq!(plan.specialist, Specialist::VisionLanguage);
    }

    #[test]
    fn image_text_extraction_uses_ocr() {
        let plan = plan_request(
            "Extract text from this image",
            RequestContext { has_pdf: false, has_image: true },
        );
        assert_eq!(plan.intent, Intent::Ocr);
        assert_eq!(plan.specialist, Specialist::Ocr);
        assert!(plan.run_ocr);
    }

    #[test]
    fn unknown_request_falls_back_safely() {
        let plan = plan_request("Can you help me with this?", RequestContext::default());
        assert_eq!(plan.specialist, Specialist::GeneralLanguage);
    }
}
