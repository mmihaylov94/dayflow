# Plan 003 (draft, prompt 002: 200% validation error)

Author: dayflow-planner, dispatch D020 (replacement worker W-planner). The exact plan is the planner's report: [agents/020-planner-result.md](../agents/020-planner-result.md). Not copied here.

Summary: in one file, `TaskEditorScreen.kt`, add an error/supporting-text `BringIntoViewRequester` to `FieldTarget`. After the existing field-area `bringIntoView()`, call it in the same `try`. Covers Title, Category and Notes. Update the P-16 docs only after device verification.
