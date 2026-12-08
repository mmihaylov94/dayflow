Repair round 1. Dispositions are in `docs/tasks/2026-12-07-task-flows/decisions/004-review-dispositions.md`. Your items are F1, N1 and N2. The evidence:
- device walk 1, `evidence/002-device-walk-1.md` and screenshot `evidence/device/29-dark-360-200-weekly.png`;
- the code review, `agents/020-code-reviewer-result.md` ("Nits" and "Additions to the known items").

Work in the main worktree `C:/Users/mmiha/Programming/dayflow-task-flows`. Implementer C is also committing UI fixes there, so pull nothing and reset nothing. Edit only these:
- `WeekRangeText.kt` and `WeekRangeFormat*`;
- `WeekPickerDialog.kt`;
- the header composable in `WeeklyPlannerScreen.kt`;
- their tests.

1. **F1.** At 360 dp with 200% text, the header range breaks inside the year ("Dec 7–13, 202" / "6"). The same-month display form has no space after the dash, and `rangeForDisplay` makes every other space no-break.
   - Add a break opportunity after the dash in the display form only, for example U+200B. `format()` and the spoken form must not change, and snackbars and other plain text must not gain the character unless they use the display form.
   - Add a host test showing that the display form's only break opportunity is after the dash, for en-US and en-GB, same-month and cross-month.

2. **N1.** The header button speaks "choose week" twice, once in the content description and once in the click label. Make it speak once. Keep the accessible name "{spoken range}[, {caption}], choose week" or the equivalent click label, and keep `HeaderSemanticsAcceptanceTest` and the host tests consistent.

3. **N2.** Week picker rows declare the click twice, through `selectable` and `clearAndSetSemantics`. Keep one, and keep the role Button, the selected state and the row name (AC-TF7).

**Then:**
1. Run `./gradlew.bat :composeApp:testAndroidHostTest` and `./gradlew.bat :composeApp:checkSharedSources`. First check that no other Gradle daemon build is running in this worktree; if C is running one, wait for it to finish.
2. If a device is free, run `HeaderSemanticsAcceptanceTest` on emulator-5554.
3. Commit on `feat/2026-12-07-task-flows` with a plain message and no attribution lines. Do not push.
4. Report:
   - the commit hash;
   - the changed files;
   - any changed test expectations (old → new);
   - the check results.
