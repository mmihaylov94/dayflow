The finishing-pass tests are in. All of them pass on `f1813a5`, with nothing weakened.

The full `./gradlew.bat :composeApp:testAndroidHostTest` run from `apps/mobile` was a single run. It exited 0 (BUILD SUCCESSFUL, 5m12s) with 1679 tests, 0 failures, 0 errors and 0 skipped. Nothing is committed.

## Added
1. **Content mode while the checklist is unknown.** `WeeklyPlannerDraftTest` has two new tests:
   - `theContentModeCannotBeChangedWhileTheChecklistIsLoadingAndWorksAfterTheLoad`
   - `theContentModeCannotBeChangedAfterAFailedLoadAndWorksAfterARetry`

   Each test checks four things:
   - `selectContentMode(NOTES)` leaves the mode on Subtasks.
   - There are no unsaved changes.
   - The draft store sees no new write and the stored draft is identical.
   - After a successful load or retry, the same call switches to Notes and the draft carries Notes.

2. **A pending draft whose load fails again.** `WeeklyPlannerDraftTest.aPendingDraftWhoseLoadFailsAgainStaysPendingAndARetryRestoresTheStoredItems` runs the whole sequence:
   - It writes a pending draft, then kills the process.
   - The restart's load fails. The title is kept, `checklistLoadFailed` is set, and the stored draft is still `checklistPending` with no items.
   - Save is held with no write.
   - Retry loads the stored items with their IDs, order and checked states.
   - The next draft is complete.
   - Save stores the title and leaves the checklist identical.

3. **FU1 add-repeat check.** `WeeklyPlannerEditorMoreTest` has two new tests. A k > 0 case is reachable: an undated one-off in an earlier week (30 Nov, with the clock on Wed 9 Dec) gets a Daily repeat, so the series starts Wed 9 Dec and k = 1.
   - `anUnchangedReminderOfAnUndatedOneOffIsCheckedAfterTheMoveWhenARepeatIsAdded`: the unchanged reminder Mon 30 Nov 09:00 would be 9 days before the slot if checked unmoved. It is saved as Mon 7 Dec 09:00 on the row Wed 9 Dec, in the week of 7 Dec.
   - `anUnchangedReminderStillOutsideTheWindowAfterTheMoveIsRefusedAsAReminderError`: Mon 23 Nov 09:00 moves to Mon 30 Nov, still 9 days before the slot. It gets `OUTSIDE_OCCURRENCE_WINDOW`, no storage error and no write.

4. **Formatting is display only.** The new file `TaskDateDisplayOnlyTest.kt` has `aLocaleChangeChangesTheDueAndReminderTextButNotTheStoredTaskOrTheDraft`. It opens the details page and then the editor for a task due Fri 1 Jan 2027 with a reminder on Sun 3 Jan 2027 at 09:05.
   - It formats five texts under `EnglishTaskDateFormat` and `TaggingTaskDateFormat` and compares them against exact expected strings. The five are the due label, the editor date, the 24-hour reminder, the 12-hour reminder and the History heading.
   - Each pair differs.
   - Afterwards the stored task, the editor fields and the stored draft are unchanged, with no extra draft write.

The new test files use the existing fakes only, so no production code or fake changed.

## Files changed (under `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/`)
- `WeeklyPlannerDraftTest.kt` (now 37 tests)
- `WeeklyPlannerEditorMoreTest.kt` (now 14 tests)
- `TaskDateDisplayOnlyTest.kt` (new, 1 test)
