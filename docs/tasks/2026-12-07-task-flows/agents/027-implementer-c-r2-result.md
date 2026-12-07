R4 and R5 are fixed and committed as `40f6c19` on `feat/2026-12-07-task-flows`, on top of `85ff4ac`. Not pushed, no attribution lines. Host tests and `checkSharedSources` pass. The R5 fix has no automated test and I did not look at it on a device.

**R4: `WeeklyPlannerViewModel.kt`**
- The checklist observer now schedules a draft write only on the first successful load of the open editor's checklist.
- Later updates, such as a tick, only refresh the stored checklist. Ticks are not part of the draft, so these updates no longer cancel a pending debounced write or stop flush.
- After a failed load, Try again starts a new observer, and its first successful load still schedules the write.

**R5: `ChecklistEditorSection.kt`**
- A subtask row now always draws its divider, red when it has an error, whether or not it is focused.
- The focus tint is drawn underneath the divider instead of replacing it.
- The trailing "Add subtask" row is unchanged.

**New tests in `WeeklyPlannerDraftTest.kt`**
- `aTickAfterTheChecklistLoadedDoesNotDelayThePendingDraftWrite`: the title changes, a stored tick arrives 100 ms before the debounce ends, and the draft is still written one debounce after the title change.
- `aTickDuringAStopFlushLetsTheFlushFinish`: a stop flush is held at the store, a tick arrives, then the store is released. The flush writes immediately, with no time passing and no second write.
- I put the old unconditional schedule back temporarily: both tests failed (2 of 27 in the class). With the fix restored, the class passes again.

**Changed expectations:** none.

**Checks**
- `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources`: BUILD SUCCESSFUL, 1627 tests, 0 failures, 0 errors, 0 skipped. Both new tests are in the results.
- I did not run any device tests this round.

**Files changed** (under `C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/`)
- `commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt`
- `commonMain/kotlin/app/dayflow/planner/ChecklistEditorSection.kt`
- `commonTest/kotlin/app/dayflow/planner/WeeklyPlannerDraftTest.kt`

The working tree also has uncommitted changes to `AGENTS.md`, `CLAUDE.md`, `README.md`, several `docs/` specs and the task's `execution.md` and `status.md`. I didn't make them and left them as they were.
