# Final review and prose deltas (coordinator)

## Code gate

- **D027:** all five round-1 fixes were confirmed, and there were no new blocker or should-fix findings in the code.
- **D028:** the code gate **passes** on snapshot `47dc4929…115a`, given the D026 build (exit 0, 1402 host tests, 0 failures, lint passed, manifest unchanged).
- **Deferred optional nits (D027):**
  - `TaskEditorScreen.kt:361` uses `saveBlocked = showValidation`. This is cosmetic: "Try again before saving." can appear after an earlier, unrelated validation failure.
  - The test that applies a round-one `SetTo` to a task that fits by round two pins accepted semantics, and DATA_MODEL now states them (D029 finding 3).

## Prose delta 1 (after the D026 build)

From D027: the README device harness section now lists `NavigationSemanticsAcceptanceTest` and `CompactRowAcceptanceTest` and records the 2026-12-07 device runs. D-55 and DESIGN now read "only when no conflicting task belongs to a series". D029 confirmed both. Manifest: `evidence/010-prose-delta.json` (only README, DECISIONS and DESIGN changed).

## Prose delta 2 (D029 findings, applied verbatim by the coordinator)

| # | File | Disposition |
| --- | --- | --- |
| 1 | DESIGN.md item 6 | **Accept.** The text no longer claims a 2026-12-06 device check of the bar and menu. |
| 2 | ARCHITECTURE.md status | **Accept.** It no longer describes Shopping lists or trips as implemented. |
| 3 | DATA_MODEL.md Move | **Accept.** It adds "pending owner review" to C-4 and states the choice contract. |
| 4 | DATA_MODEL.md Ticks | **Accept.** It separates a manual reopen from an untick that reopens. |
| nit | ARCHITECTURE.md lines 51 and 75 | **Accept.** "Lists add no `TaskOperations` method", and the checklist methods are listed. |
| nit | DESIGN.md item 7 | **Accept.** "the Lists entry (now in the Profile menu, D-49)". |

Manifest: `evidence/011-final-prose-delta.json`. Against the D026 build snapshot, only README.md and docs/{ARCHITECTURE,DATA_MODEL,DECISIONS,DESIGN}.md changed, with no code, test, configuration or workflow files. Under WORKFLOW_EXECUTION "pure prose deltas", the D026 build evidence and the D028 code-gate verdict are retained for the delivered code. The reviewer is D029, which supplied the exact replacements. I copied them into the files without changing their meaning.
