**Outcome:** I found no blocking findings in the reviewed scope. Accepted findings 1, 2, 4, 5 and 7 are fixed correctly, and so is device finding E1, with no regression in the changed files. I accept the reasons for deferring finding 3 and rejecting finding 6. The docs describe the code accurately, apart from three small wording inaccuracies (findings A to C below).

## Repairs checked

- **Finding 1 (shared database test):** `ListPersistenceTest.kt:199-221` now starts `observeWeek` before any write and `observeList` before the scheduling and completion writes. It waits for a live emission in both directions, so a second database instance would now make it fail.
- **Finding 2 (bought rows' spoken names):** `ListsText.preparingRowLabel` (lines 172-183) appends ", bought" or ", done" only when the row is bought and not skipped. `TripScreen.kt:205` passes the bought state and the kind. The parameters have no defaults, so dropping one won't compile, and `ListsRowsTest` checks both kinds, extras and the skipped case.
- **Finding 4 (precondition failures):** these are now caught separately in `perform`, `addItem`, `addExtra`, `schedule` and `runImport` (`ListsViewModel.kt:656, 697, 724, 763, 798`). Each clears its guard and posts no message. Storage errors still get Retry, because `IllegalStateException` and SQLite exceptions are not `IllegalArgumentException`.
- **Finding 5 (delete wording by kind):** `deleteListMessage(name, hasTrip, kind)` (`ListsText.kt:137-141`) gets the kind from the required `DeleteListConfirmation.kind` (`ListsUiState.kt:162`, `ListsViewModel.kt:279`), and the text is tested for all three kinds.
- **Finding 7 (stuck schedule sheet):** `schedule()` (lines 750-755) clears `isBusy` on the sheet that asked. `confirmingWhileTheItemHasAnotherWriteInFlightLeavesTheSheetUsable` covers it, including scheduling once the other write ends.
- **E1 (keyboard covering the trip list):** `TripScreen.kt:100` and `ListDetailScreen.kt:126` hide only the pinned buttons while `WindowInsets.isImeVisible`; the field stays.
  - On the risk that the keyboard check misfires on older Android: AC-76 passing on the repaired build on API 26 means "Start shopping" and "Finish trip" reappeared there once the keyboard closed. That rests on the coordinator's device summary; I did not read `002-device.md`.

## Findings

**A. Minor (docs accuracy).** `docs/V1_SPEC.md` AC-75 says "Reordering and each swipe have a non-drag, non-swipe path in the row menu." The row menu does have Delete, Move up and Move down, but not check off. The tap path for the left-to-right check-off swipe is the row's checkbox (`ListDetailScreen.kt`, `ItemRowContent` menu).
- **Fix:** "Reordering (Move up/Move down) and delete are in the row menu; the check-off swipe's tap path is the checkbox."

**B. Minor (docs consistency).** `docs/DECISIONS.md` D-43 describes List as "(direct check-off, "Schedule as task", import)", which implies import is List-only. In the code, "Add from tasks" works on every kind when no trip is active, and the V1_SPEC kinds table lists it for Shopping lists too.
- **Fix:** remove "import" from the List parenthetical, or add "import on every kind, outside a trip".

**C. Nit (docs precision).** D-46 says "The item delete dialog and a List's delete dialog say the scheduled task or tasks stay". The item dialog says so only for a linked item (`ListDialogs.kt`, `DeleteItemDialog`); V1_SPEC's Deletion paragraph and P-31 (9) already state this correctly.
- **Fix:** add "(for a linked item)" after "item delete dialog".

**D. Nit (test gap, optional).** The precondition tests cover only the row-write path (move, check, delete). If the `rejected` flag were removed from `schedule()` or `runImport()`, or the separate catch from `addItem` or `addExtra`, no test would fail.
- **Fix:** one `failNext(..., IllegalArgumentException)` case for `scheduleItem` and one for `addTripExtra`, each asserting no message and the guard cleared.

**E. Nit (UX, optional; disposition accepted).** The buttons hide whenever the keyboard is open, in portrait as well. The extra field keeps the keyboard open after Done, so "Finish trip" stays hidden until the user presses Back. This is documented in P-31 (6), DESIGN and V1_SPEC, so the docs are accurate. Limiting it to short windows would be a refinement, not a fix.

## Docs: no other issues found

- P-31 is headed "pending owner review; none is an approved design". V1_SPEC, DESIGN, CLAUDE.md and ROADMAP all call it a pending default, and nothing presents a P-31 item as owner-approved. D-42 to D-48 match the owner's answers.
- The delete text by kind (P-31 (9), AC-58, the DESIGN dialogs row), the keyboard behaviour, the precondition handling ("posts nothing; the screen shows the stored state") and the spoken names (", bought" / ", done") all match the code.
- DATA_MODEL matches the entities, the link rules, the dangling-link rule (W-4), the unlink on task delete, the trip lock and the import rules. P-30 and DATA_MODEL record the hash `e3fd4f7b…` and the version-6 downgrade check.
- AGENTS.md and CLAUDE.md agree on scope and exclusions.

## Gate status

Clear for content `2210f64d…94cb59`. The build on this content passed (exit 0, 1,218 tests with 0 failures, lint and assembles), and only Markdown changed after it.

Findings A and B are prose-only and worth fixing before delivery. No Android code or test reads these docs, so the fixes don't require re-running the Android build; the workflow tooling CI runs on the PR head anyway. C to E are optional.

Still not verified by me: spoken TalkBack (deferred), and the device and visual evidence itself.
