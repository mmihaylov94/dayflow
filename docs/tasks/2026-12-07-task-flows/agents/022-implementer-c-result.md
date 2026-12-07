Repair round 1 is done except m2, which I held as instructed. Every check below passes, and the work is committed on `feat/2026-12-07-task-flows` in three commits, not pushed.

**Commits**
- `1050c9a` Focus refused-save controls in touch mode and make subtask rows compact (D1, F2)
- `3bf2f64` Keep checklist drafts safe and name weekly series by their own day (m1, m3, m4, m5)
- `61a7a10` Add repair round 1 device screenshots

Another agent committed `f8d2a57` (the header change) on the branch while I was working, so my commits sit on top of it. I committed nothing else; the coordinator's files (`execution.md`, `status.md`, prompts, records) are still uncommitted.

**What changed** (paths under `C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/`)
- **D1:** buttons and chips can only take focus from a keyboard by default, so a refused Save's focus request did nothing. A new helper in `commonMain/.../planner/TaskEditorScreen.kt` fixes this:
  ```kotlin
  internal fun Modifier.touchFocusTarget(target: FieldTarget): Modifier =
      focusRequester(target.focus).focusProperties { canFocus = true }
  ```
  It is applied to the Week Change button, Pick date, the first weekday chip, the Reminder Set/Change buttons and Try again (`ChecklistEditorSection.kt`). Scrolling the target into view is unchanged.
- **F2:** in `ChecklistEditorSection.kt`, subtask rows are now borderless single-line fields:
  - a leading ring marker, or the check icon for a checked stored subtask;
  - a thin bottom divider (error colour when the row has an error);
  - a light tint while focused, and a filled rounded "Add subtask" row last;
  - still 48 dp tall, Next/Enter advance, one keyed loop.
  - The field I used, `BasicTextField(value: String, …)`, is deprecated in Compose 1.13. I kept it with a narrow `@Suppress("DEPRECATION")` and a comment. The replacement keeps its own copy of the text, which would need syncing with the ViewModel's copy and could clash with typing.
- **m1:** no draft is written for an existing task until its checklist has loaded. Once it loads, a draft write is scheduled.
  - **Trade-off:** while the checklist is loading, or if it fails to load, a title edit is not saved to the draft either.
- **m3:** `describeTaskRepeat(task, names)` in `WeekLabels.kt` names a dated Once per week series by its occurrence day; the details page uses it. The `describeRepeat` parameter is renamed from `deadline` to `seriesDay`.
  - **Limitation:** a series with no deadline whose row was given a "This occurrence" deadline will read "Weekly · {occurrence day}". Nothing in the stored data says whether a series is dated.
- **m4:** a stale draft found at start-up is ignored if an editor is already open. With no editor open, it is cleared in a way that cancels no pending write and keeps `lastWrittenDraft`.
- **m5:** `startEditing` and `showCurrentWeek` are now `internal`.

**Tests added** (no existing expectation changed or weakened)
- `WeeklyPlannerTaskDetailTest`:
  - the "This and following" save from the details page;
  - the reminder save from the details page;
  - the moved-deadline case for m3.
  - The plain save and the week-moving save with "Saved to" and Show were already covered by `saveReturnsToTheUpdatedDetailsPage` and `aMovedWeekReturnsToTheDetailsPageWithSavedToAndShow`.
- `WeekHeaderLabelsTest`: one test for the details-page repeat line.
- `WeeklyPlannerDraftTest`:
  - two for m1: a pending load and a failed load, each followed by a restore and Save that deletes no item;
  - three for m4: the open editor's pending write is kept, its written draft is kept, and an editor opened while a drop is running writes after it.
- `EditorFocusAcceptanceTest`: two device tests where a refused Save puts focus on Pick date, and on the reminder Change button.

**Check results**
- `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources`: BUILD SUCCESSFUL, 1612 tests, 0 failures, 0 errors, 0 skipped. This was rerun on the final code, and the new tests are in the results.
- `./gradlew.bat :composeApp:compileAndroidDeviceTest`: BUILD SUCCESSFUL. The `compileAndroidDeviceTestKotlinAndroid` task name does not exist in this project.
- `adb devices` listed emulator-5554 and emulator-5556. On emulator-5554 only:
  - `EditorFocusAcceptanceTest`: 10/10 passed, including the existing Week and weekday tests.
  - `SubtaskImeAcceptanceTest`: 4/4 passed.
  - My first run of the two classes together failed with no test results. At the same moment another agent ran `HeaderSemanticsAcceptanceTest` on emulator-5554 (its 17:33–17:34 results and screenshots are on the device), so the two runs probably collided. Running each class separately then passed.

**Screenshots** (in `C:/Users/mmiha/Programming/dayflow-task-flows/docs/tasks/2026-12-07-task-flows/evidence/device/`)
- `r1-focus-due-date.png`: Pick date has the focus highlight under the out-of-week deadline error.
- `r1-focus-reminder.png`: the reminder Change button has the focus highlight above the reminder-window error.
- `r1-subtasks-compact-rows.png`: the new row styling. The floating keyboard toolbar covers the leading markers, and the divider doesn't show because the only subtask row has focus.

**Still open**
- m2 waits for the signature of A's split-placement function in `task/Recurrence.kt`.
