Assignment: D015, dayflow-test-writer, W-tests, resume, repair round 1 (tests)

Goal: add regression tests for the accepted findings in `docs/tasks/2026-12-06-lists-checklists/reviews/002-code.md`. Implementer B is changing the product code in parallel (D014) against these settled signatures:

- **Finding 1 (yours alone).** In `ListPersistenceTest`, prove that `createDayflowStorage` shares one database. Start a FlowRecorder on `storage.tasks.observeWeek(week)` before calling `storage.lists.scheduleItem(...)`, and wait for the live emission that contains the new task. Do the reverse too: start an observer on `storage.lists.observeList(id)`, complete the linked task through `storage.tasks`, and wait for the live emission showing the item checked. Do not use first-read-only assertions.
- **Finding 2.** `ListsText.preparingRowLabel(title, skipped, isExtra, isBought, kind)` appends ", bought" (SHOPPING) or ", done" (CHECKLIST) when `isBought && !skipped`. Examples:
  - "bread, selected for this trip, bought"
  - "coffee, selected for this trip, just this trip, done"
  - A skipped row never shows the mark.
- **Finding 5.**
  - `DeleteListConfirmation` gains a `kind: ListKind` field.
  - `ListsText.deleteListMessage(name, hasTrip, kind)` includes "Scheduled tasks stay in your planner." only for `ListKind.LIST`.
  - Without that sentence the text is "Delete “{name}”? Its items will be deleted.", plus " The trip in progress will be discarded." when there is a trip.
- **Finding 4.** A `ListsViewModel` write whose operation throws `IllegalArgumentException` (for example `moveItem` with a stale index) clears pending and posts no message. Other exceptions still post `WriteFailed` with Retry. Use `FakeListOperations`; add a failure hook there if it has none.
- **Finding 7.** If `confirmSchedule` runs while the item already has a write in flight, the schedule sheet's `isBusy` returns to false.

Write finding 1 now. Write the other tests against the signatures above, and update any existing test call sites of `preparingRowLabel`, `deleteListMessage` or `DeleteListConfirmation`.

**Do not run Gradle until I resume you.** The product code is changing. I will then ask you to run the verification once, as the sole runner.

Ownership: test files under `apps/mobile/composeApp/src/commonTest/` and `src/androidHostTest/`, including `testing/FakeListOperations.kt`. No product code.

Return (at most 200 words): the files and tests added or changed, and what each would catch.
