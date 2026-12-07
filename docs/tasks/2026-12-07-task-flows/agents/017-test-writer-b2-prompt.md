# Test writer brief (D017): integrated coverage for slice B2

Next assignment. **Work in the main worktree `C:/Users/mmiha/Programming/dayflow-task-flows`** (branch `feat/2026-12-07-task-flows`, commit c94df07). It now holds every slice, including your A1 tests. Do not commit, push or switch branches. You are the only writer and Gradle runner there now. I am using a different emulator for manual checks, so `emulator-5554` is yours.

## Context
- B2's report is `agents/016-implementer-c-result.md`. It covers new code, the tests it added (`WeeklyPlannerTaskDetailTest`, `WeeklyPlannerEditorMoreTest`, `WeeklyPlannerDraftTest`, `WeeklyPlannerEditorWeekPickerTest`, a rewritten `WeeklyPlannerChecklistEditorTest`), changed expectations and the manual items.
- Acceptance criteria:
  - Revision 001 section 3: AC-TF13 to AC-TF28. Labels: AC-TF16 to AC-TF26.
  - Revision 003 section E: AC-TF14a, AC-TF15a, AC-TF23a–c, AC-TF27a and AC-TF27b.
- Read B2's tests first, and add only what is missing.

## Goal
1. **Host gaps (commonTest planner)**, only where B2's tests miss them:
   - AC-TF21: Save keeps retained IDs and checked flags, deletes cleared rows, and Cancel leaves the stored task byte-identical.
   - AC-TF22: mode switch keeps both drafts and confirms on Save.
   - AC-TF24/25: details ticks complete and reopen the task, including the last item that triggered completion.
   - AC-TF26: I3/I5 notices; removing rows never completes.
   - AC-TF27b: `describeRepeat` outputs ("Every day", "Once per week", "Weekly · Mon, Wed, Fri"), without a deadline.
   - AC-TF28 labels: "Scheduled Mon" on undated rows, and the details "This occurrence: Mon".
   - AC-TF23b: every `editor_return` value is restored, plus the fallbacks.
2. **Device tests** (new, under `androidDeviceTest/.../acceptance/`, following the existing harness and `ForcedDisplay`):
   - `SubtaskImeAcceptanceTest` (AC-TF20, harness level):
     - Typing the first character into the trailing row appends exactly one empty row.
     - Focus stays in the typed row and the text continues.
     - IME Next moves focus to the next row.
     - Use `performTextInput` and IME actions. Real Gboard composition is my manual check, so note that limitation.
   - `EditorFocusAcceptanceTest` (AC-TF14a / AC-TF14 D part):
     - Title is focused after FAB → category and after a category's plus.
     - Edit task from details opens with no focused node.
     - The Cancel/Save row is displayed and inside the window at 360 dp, 200% font.
     - A refused save with an error inside collapsed More expands More and focuses the field (AC-TF17 D part).
   - `WeekdayChipSemanticsAcceptanceTest` (AC-TF27a): each chip exposes toggleable or selected state and the full weekday name.
   - `TaskDetailSemanticsAcceptanceTest`: a row tap opens details, subtask checkboxes are toggleable with labels, and Edit and Back have labels.
3. Run all your new device classes on `emulator-5554`, one class at a time (a comma list only runs the first). Then run the whole device suite once with `./gradlew.bat :composeApp:connectedAndroidDeviceTest` (all classes), so B2's changes to existing acceptance tests are exercised. Report per-class results.

If a test reveals a product defect, do not change production code. Report it with the failing test, the expected and actual behaviour, and the file and line.

## Ownership
Test files under `commonTest/.../planner/`, `androidHostTest/.../planner/` and `androidDeviceTest/.../acceptance/`, plus `commonTest/.../testing/` fixtures. No production code.

## Checks (`apps/mobile`)
1. `./gradlew.bat :composeApp:testAndroidHostTest`
2. `./gradlew.bat :composeApp:checkSharedSources`
3. `./gradlew.bat :composeApp:assembleAndroidDeviceTest`
4. The device runs above.

Report exact commands, exit status and counts.

## Return
- New and changed files, with the ACs each covers.
- Check and device results.
- Defects.
- Gaps left on purpose.
