use novamp_controller::{plan_request, Intent, RequestContext};

#[test]
fn references_to_this_book_route_to_document_retrieval() {
    let plan = plan_request("Solve the equation from this book", RequestContext::default());
    assert_eq!(plan.intent, Intent::DocumentQuestion);
    assert!(plan.retrieve_documents);
    assert!(plan.use_calculator);
}

#[test]
fn references_to_this_pdf_route_to_document_retrieval() {
    let plan = plan_request("Explain the diagram from this PDF", RequestContext::default());
    assert_eq!(plan.intent, Intent::DocumentQuestion);
    assert!(plan.retrieve_documents);
}
