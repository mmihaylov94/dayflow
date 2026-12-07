Repair round 1. Dispositions are in `docs/tasks/2026-12-07-task-flows/decisions/004-review-dispositions.md`. The findings in detail:
- the code review, `agents/020-code-reviewer-result.md`;
- device walk 1, `evidence/002-device-walk-1.md`;
- the test writer's report, `agents/017-test-writer-b2-result.md`.

Work in the main worktree `C:/Users/mmiha/Programming/dayflow-task-flows`. Its HEAD is 55488e7: c8db9f3 plus audit records. Your ownership is the same as D014: the editor, details, checklist section, template sheet, `WeekLabels.kt`, `CompactDueLabel.kt`, `EditorScope.kt`, `WeeklyPlannerViewModel.kt`, `App.kt`, `MainActivity.kt` and their tests. Do not edit `task/Recurrence.kt`, `data/*`, `WeekRangeText.kt`, `WeekRangeFormat*`, `WeekPickerDialog.kt` or the header in `WeeklyPlannerScreen.kt`. Others own those this round.

Fix the following.

1. **D1.** A refused Save expands More but leaves focus on Title for Week and the weekday chips. Due date and Reminder are probably affected too.
   - Likely cause: `TextButton` and `FilterChip` are not focusable in touch mode. Make each focus target focusable, for example with `focusProperties { canFocus = true }`, and keep `bringIntoView`.
   - Cover Due date and Reminder as well.
   - Done when `EditorFocusAcceptanceTest` passes. Extend it for Due date and Reminder.

2. **F2.** Subtask rows are full `OutlinedTextField`s (about 56 dp, boxed). The prototype has compact borderless inline rows; see `evidence/prototype/en-US/13*.png` and `16*.png`, and `docs/task-flow-prototype.html`.
   - Use a borderless `BasicTextField`, or an equivalent, with a leading marker and a subtle divider or underline.
   - Keep 48 dp touch height, Next/Enter advance, the single keyed loop that keeps the typing field's state when a row is appended, and the stored-checked icon.
   - `SubtaskImeAcceptanceTest` and the host tests must stay green.

3. **m1.** Write no draft for an existing checklist task until its items have loaded, or store "items not loaded" and reload them on restore. Add a host test: if the load fails or is pending when the draft is written, a restore followed by Save deletes no stored item.

4. **m3.** For Once per week, the details line must use the occurrence date's weekday (the series weekday), not the row's deadline. Keep the "Weekly · {day}" format. Add a test with a "This occurrence" deadline move.

5. **m4.** Dropping a stale draft during start-up restore must not cancel the current editor's pending write or reset `lastWrittenDraft`. Add a test.

6. **m5.**
   - Make `startEditing` and `showCurrentWeek` `internal`.
   - Add ViewModel tests that open through `openTask` then `editFromDetail` for:
     - a plain save;
     - a save that moves the week ("Saved to" with Show);
     - a recurring "This and following" save;
     - a reminder save.
   - Do not rewrite the existing tests.

Do not do m2 yet. A is adding a shared pure split-placement function in `task/Recurrence.kt`, and I will send you its signature afterwards to use in the reminder pre-check.

**Then:**
1. Run `./gradlew.bat :composeApp:testAndroidHostTest` and `./gradlew.bat :composeApp:checkSharedSources`. You are the only Gradle runner in this worktree until you report.
2. Compile the device tests: `./gradlew.bat :composeApp:compileAndroidDeviceTestKotlinAndroid`, or the task name the test writer used.
3. If a device is connected (`adb devices` lists emulator-5554 and emulator-5556), run `EditorFocusAcceptanceTest` and `SubtaskImeAcceptanceTest` on emulator-5554 only.
4. Commit on `feat/2026-12-07-task-flows` with plain messages and no attribution lines. Do not push.
5. Report:
   - the commit hashes;
   - the changed files;
   - any changed test expectations (old → new);
   - the check results;
   - screenshots, if you take any, saved under `docs/tasks/2026-12-07-task-flows/evidence/device/` with the prefix `r1-`.
