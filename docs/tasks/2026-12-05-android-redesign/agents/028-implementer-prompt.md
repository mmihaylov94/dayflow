Assignment: D028, dayflow-implementer, W-impl, resume, phase repair (prompt 002, round 1; decision P2-11). Comments only.
Delta: the independent review (agents/026-reviewer-result.md finding 3) found the KDoc and comments overstate the guarantee. Fix wording only in TaskEditorScreen.kt; no executable code may change:
- FieldTarget KDoc (around 104-105): the complete error is shown even when the area does not fit, unless the viewport shrinks afterwards, for example when the keyboard opens only after the scroll (P-16).
- LabeledField KDoc (around 457-459): callers attach [FieldTarget.error] to the field's error (or supporting) text; LabeledField does not.
- Focus effect comments (around 166-169): the second scroll is skipped if the first is cancelled, and the request is acknowledged only once both scrolls have ended ("both scrolls", not "the scroll").
Keep the lines within 120 characters.
Ownership: TaskEditorScreen.kt only.
Checks: NONE. Do not run Gradle; the test runner reruns the full build. Do not install.
Return: outcome, the exact comment diff, confirmation that no non-comment line changed.
