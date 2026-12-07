Follow-up F001 on task docs/tasks/2026-12-07-task-flows (PR #23). Read follow-ups/F001/prompt.md and plan.md for the
four review findings. You are W-test, resumed. This assignment is reproduction only: write failing regressions for FU1
and FU2 before any fix exists.

Worktree: C:/Users/mmiha/Programming/dayflow-task-flows (branch feat/2026-12-07-task-flows, HEAD 4b54a9a; code is the
reviewed head 0496a0d). You are the only Gradle runner in this worktree for this assignment. Do not commit.

Ownership (test files only):
- apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerEditorMoreTest.kt
- apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerDraftTest.kt
- a new androidHostTest file app/dayflow/data/TaskSplitReminderTest.kt (or extend TaskSeriesReminderTest.kt), using
  the existing Room harness
- test fakes in commonTest only if a fake must expose something it already stores (no product code)

FU1 (explicit vs inherited reminder on a "This and following" split; rule in plan.md):
1. In WeeklyPlannerEditorMoreTest replace `aSplitThatMovesTheRowAWeekMeasuresTheReminderMovedWithIt` (it asserts the
   refusal). New expectation: Fri 11 Dec 2026's undated Daily row changed to Weekly → Choose days Tue/Thu, reminder
   explicitly picked as Tue 15 Dec 09:00, This and following → saved; the row's occurrence date is Tue 15 Dec, week
   14 Dec, reminder Tue 15 Dec 09:00. Also: an explicitly picked Fri 11 Dec 09:00 saves unchanged (not Fri 18 Dec),
   and an explicit reminder outside the window measured from Tue 15 Dec (for example Wed 23 Dec 09:00) is still
   refused as ReminderError.OUTSIDE_OCCURRENCE_WINDOW with nothing written.
2. Inherited (ViewModel): the same row stored with reminder Fri 11 Dec 09:00, changing only the schedule → saved with
   reminder Tue 15 Dec 09:00.
3. Repository (Room harness): an undated Daily series whose Fri 11 Dec occurrence is edited to Tue/Thu with
   This and following:
   a. explicit reminder Tue 15 Dec 09:00 (stored row had a different or no reminder) → the row's persisted reminder
      is Tue 15 Dec 09:00, and the next generated occurrence (Thu 17 Dec) has Thu 17 Dec 09:00. If the harness
      exposes the reminder scheduler or reconciler candidates, assert the alarm time too.
   b. inherited: the series template gives Fri 11 Dec 09:00 and the save leaves it unchanged → the row's reminder
      is Tue 15 Dec 09:00 and Thu 17 Dec's is Thu 17 Dec 09:00.
   c. a dated control: an inherited reminder on a row whose deadline moves by k weeks still moves by k weeks (keep
      or reference an existing test if one covers it; do not duplicate).

FU2 (draft of an existing checklist task while its checklist is pending or failed; plan.md section FU2):
4. Replace `noDraftIsWrittenWhileAStoredChecklistIsLoadingAndARestoreThenKeepsEveryItem` and
   `aChecklistThatFailedToLoadWritesNoDraftSoARestartDeletesNothing` with behavioural tests, without referencing any
   new production API (assert through the fake draft store's stored values and the restored editor):
   a. delayed load: a title change while the checklist is still loading is written to the draft after the debounce
      (and by flush); a new process over the same draft store restores the title, and once the checklist loads the
      rows are the stored items with their original IDs and order. Save then stores the title and leaves the items'
      IDs, order and checked states intact.
   b. failed load: the title change is still recoverable after a restart; the stored items are intact.
   c. retry: after a failed load, retry loads the items and the next draft carries them.
   d. Save while the checklist is unknown performs no write (existing "Save waiting" behaviour).
   e. Discard while the checklist is unknown clears the draft and leaves the stored task and items intact.
   Use stored items with at least one checked item and a non-trivial order.

Run only the affected classes with `./gradlew.bat :composeApp:testAndroidHostTest --tests <class>` from apps/mobile.
Expected: the new FU1 and FU2 tests fail on the current code for the reasons in the findings; tests kept as controls
pass. Report each test with pass/fail and the failure message (one line each), the exact files changed, and anything
in the findings you could not reproduce. Keep assertions strict; do not weaken them to pass.
