Assignment: D014, dayflow-implementer, W-impl-b, resume, repair round 1 (UI)

Goal: fix the accepted findings in `docs/tasks/2026-12-06-lists-checklists/reviews/002-code.md` that you own. Done when items E1, 2, 4, 5 and 7 are implemented as specified below, the code compiles, and the existing tests in your area still pass with a scoped run.

Settled interfaces (the test writer is writing tests against these in parallel, so keep them exact):
- **E1 (device, major).** In landscape with the keyboard open on the trip's "Add extra", the pinned field plus "Change items" and "Finish trip" fill the screen and hide the list (at 200% text the buttons are clipped).
  - Fix: while the IME is visible, do not show the pinned action buttons. This covers "Start shopping"/"Start" and "Change items"/"Finish trip"/"Finish" on `TripScreen`, and "Start shopping trip"/"Start checklist" on `ListDetailScreen`.
  - The text field stays visible.
  - Use `WindowInsets.isImeVisible` (`@OptIn(ExperimentalLayoutApi::class)`, compose foundation, available in commonMain).
  - The buttons come back when the keyboard closes.
  - No other layout changes.
- **Finding 2.** `ListsText.preparingRowLabel(title: String, skipped: Boolean, isExtra: Boolean, isBought: Boolean, kind: ListKind): String`. The output is the current text plus a final ", bought" (SHOPPING) or ", done" (CHECKLIST) when `isBought && !skipped`. Examples:
  - "bread, selected for this trip, bought"
  - "coffee, selected for this trip, just this trip, done"

  Update the call site in `TripScreen`.
- **Finding 5.**
  - `DeleteListConfirmation(listId, name, hasTrip, kind: ListKind)` gains the `kind` field.
  - `ListsText.deleteListMessage(name: String, hasTrip: Boolean, kind: ListKind)` appends "Scheduled tasks stay in your planner." only for `ListKind.LIST`. Without that sentence the text is "Delete “{name}”? Its items will be deleted." (no trailing space), plus " The trip in progress will be discarded." when there is a trip.
  - Update `ListsViewModel` and `ListDialogs`.
- **Finding 4.** In `ListsViewModel`, a write that throws `IllegalArgumentException` (a failed precondition) clears its pending state and posts no message, so there is no Retry. `CancellationException` is still rethrown, and every other `Exception` still posts `WriteFailed` as today. Apply this to every write path that currently maps all exceptions to `WriteFailed` (the catch sites near lines 647, 686, 711 and 742). Dialog storage failures stay inline as today.
- **Finding 7.** When `schedule()` returns early because the item already has a write in flight, and the request came from the schedule sheet, reset the sheet's `isBusy` to false.

Ownership: only these files in `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/lists/ui/`: `ListsText.kt`, `ListsUiState.kt`, `ListsViewModel.kt`, `TripScreen.kt`, `ListDetailScreen.kt` and `ListDialogs.kt`. Do not edit tests; the test writer owns them and will update any call sites in tests. Fix existing commonTest call sites only if they no longer compile, and list each one you touched.

Checks: compile with `.\gradlew.bat :composeApp:compileKotlinAndroid` or a similar scoped task (cwd apps/mobile). Do not run the full build; the test writer is the sole runner afterwards.

Return (at most 250 words): the files changed, how E1 is implemented, the exact signatures, the compile result, and anything that deviates.
