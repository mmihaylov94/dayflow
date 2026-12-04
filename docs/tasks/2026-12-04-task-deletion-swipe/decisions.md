# Decisions

| ID | Recorded | Source | Decision | Reason / evidence |
| --- | --- | --- | --- | --- |
| T-01 | 2026-12-04 | User (clarifications Q1) | Swipe-delete: row snaps back to rest, then the dialog opens; task stays visible. | clarifications.md Q1 |
| T-02 | 2026-12-04 | User (clarifications Q2) | Delete is a filled primary `Button`; Cancel is a `TextButton`. | clarifications.md Q2 |
| T-03 | 2026-12-04 | User (clarifications Q3) | "Red" = `MaterialTheme.colorScheme.error` for both trash icons. | clarifications.md Q3 |
| T-04 | 2026-12-04 | Coordinator | Updating README and CLAUDE.md:5 deletion statements is in scope as documentation consistency. | AGENTS.md "Keep this guide and CLAUDE.md consistent"; behavior changes those statements. |
| T-05 | 2026-12-04 | Planner (agent choice) | C1-C8 from plan D001 section 3 are bounded implementation choices, to be recorded as P-15 in docs/DECISIONS.md. | agents/002-planner-result.md section 1 |

## Plan critique dispositions (review: agents/004-critic-result.md)

| Finding | Severity | Disposition | Reason / evidence |
| --- | --- | --- | --- |
| 1 SwipeToDismissBox settles off-screen; velocity triggers | Blocker | Accept | Confirmed in resolved source, evidence/001-swipetodismiss-source.md. Replace with a small shared row on `Modifier.draggable(Horizontal)` + `Animatable` offset, position-only 40% threshold, always animate back to 0. Updates C2. Behavior chosen by the user (T-01) is unchanged. |
| 2 Delete retry concurrent with save | Should-fix | Accept | Guard `retryEditorDelete` with `!isSaving`; clear `deleteFailed` when a save starts; add test. |
| 3 List Retry snackbar deletes task open in editor | Should-fix | Accept | `onMessageAction(DeletionFailed)` no-op while editor is open (on any task, simplest consistent with `requestDelete`) and skips ids already pending; add test. |
| 4 Checkbox enabled during pending delete | Should-fix | Accept | Row pending = pendingCompletion or pendingDeletion; `changeCompletion` ignores ids in pendingDeletion; add test. |
| 5 ARCHITECTURE:3 and IMPLEMENTATION_PLAN:3 omitted | Should-fix (docs) | Accept | Add to docs list. |
| 6 Shared dialog cannot be private | Optional | Accept | `internal` in an implementer-owned file. |
| 7 Disabled trash still red | Optional | Accept | Use `IconButtonDefaults.iconButtonColors(contentColor = error)` so disabled dims. |
| 8 Edge Back gesture at both edges | Optional | Accept | Report as known limit for both edges; emulator step 7 covers it. |

## Implementer deviations (agents/006-implementer-result.md)

| Deviation | Disposition | Reason |
| --- | --- | --- |
| Defaults for `deleteConfirmation`/`pendingDeletion` | Accept | Keeps unowned `PlannerRowsTest.kt` compiling; ViewModel sets both explicitly. |
| UNDISPATCHED drag-delta application | Accept | Within plan's allowed discretion (plan 003 risk 1); avoids a late delta cancelling the return animation. Superseded in repair if the gesture detector changes (code finding 1). |
| Row background, derivedStateOf, width guard, shared FailureBanner | Accept | Small, behavior-preserving; reviewed in D010. |

## Code review dispositions (review: agents/010-reviewer-result.md, verdict approve with nits)

| Finding | Severity | Disposition | Reason / evidence |
| --- | --- | --- | --- |
| 1 Cancelled drag past 40% fires action | Optional | Accept (repair) | User requirement: "abandoned drag snaps back without triggering either action". Use a detector whose cancel path only animates back (e.g. `detectHorizontalDragGestures` with `onDragCancel`). Deviation from plan 003 §3 `Modifier.draggable` recorded here. |
| 2 Row briefly re-enabled before list emission | Optional | Accept (repair) | Keeps "no duplicate writes" robust. Keep a confirmed id in `pendingDeletion` until an emission without it; prune only ids whose storage delete already returned; editor-confirmed ids too. |
| 3 List Retry no-op while editor open | Optional | Reject | Plan-accepted behavior (critique finding 3, C3). Retry remains available by swiping again; changing snackbar action wiring adds complexity for a rare state. |
| 4 `requestDelete` ignores pending completion | Nit | Accept (repair) | Use `isTaskPending(id)` in the guard. |
| 5 `deleteIsIgnoredWhileSaving` does not exercise confirm/retry guards | Nit | Accept (repair) | Test writer strengthens or splits the test so removing each guard fails it. |
| 6 `offset` mirrors in RTL | Nit | Accept (repair) | `absoluteOffset` keeps physical directions true (C8). |
| 7 Test comment names wrong plan | Nit | Accept (repair) | Correct to plan revision 003. |

## Targeted re-review dispositions (agents/016-reviewer-result.md, verdict approve conditional on D015 + emulator)

| Item | Disposition | Reason |
| --- | --- | --- |
| F1, F2, F4, F5, F7 verified fixed | Accept | Reviewer verification. |
| F6 remainder: reveal icons use relative alignment; KDoc claims physical in every layout | Defer | Not visible: app is left-to-right only (no `supportsRtl`); docs state C8 as physical with LTR-only layout. A code change now would invalidate the verified build and emulator evidence for a non-visible nit. Candidate for a later RTL task. |
| D1 D-30 timing wording | Accept | Applied in docs patch. |
| D2 V1_SPEC primary colour | Accept | Applied in docs patch. |
| D3 ARCHITECTURE pendingDeletion lifetime | Accept | Applied in docs patch. |
| Conditions: D015 pass, post-repair emulator | Met | agents/015-test-writer-result.md; evidence/006-emulator-snapshot2.md. |

## Docs-delta review dispositions (agents/017-reviewer-result.md, verdict: code approved; docs approved once finding 1 is resolved by option A or B, no further review)

| Finding | Severity | Disposition | Reason / evidence |
| --- | --- | --- | --- |
| 1 "both swipe directions and their reveals" recorded on the pre-repair build only | Should-fix | Accept (option B, 2026-12-04) | Held-drag reveals captured on the repaired build (APK b7341966): evidence/008-emulator-reveals-repaired.md. The docs text is unchanged, as option B allows. Kept as a separate addendum so evidence 006 stays immutable. |
| 2 Add the C6 row-lock sentence to "Not verified (deletion)" | Optional | Accept | Reviewer's exact sentence applied to docs/IMPLEMENTATION_PLAN.md. Pure prose; manifest evidence/009-content.json (eb9a9299…) differs from 007 only in that file. |
| F6 KDoc wording, remaining gaps | — | Unchanged (deferred / disclosed) | As in the targeted re-review dispositions. |
