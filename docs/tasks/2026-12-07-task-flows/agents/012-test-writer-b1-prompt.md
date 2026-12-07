# Test writer brief (D012): tests for slice B1 (week picker, navigation, Profile, ranges)

Task `docs/tasks/2026-12-07-task-flows`. Worktree `C:/Users/mmiha/Programming/dayflow-task-flows`, branch `feat/2026-12-07-task-flows`, at commit d872a66. App in `apps/mobile`; source paths below are relative to `apps/mobile/composeApp/src/`. Do not commit, push or switch branches.

## Context
- Plan:
  - Acceptance criteria in revision 001 section 3 (`agents/002-planner-result.md`), with the changes in `agents/003-planner-result.md` and `agents/005-planner-result.md` section E.
  - Test list in revision 001 section 6 and revision 003 section G, row "Tests".
- B1's report: `agents/010-implementer-b-result.md`. It lists the new code and the tests it already added: `WeeklyPlannerWeekPickerTest`, `AndroidWeekRangeFormatTest`, the rewritten navigation and header tests, and the device `HeaderSemanticsAcceptanceTest` and `NavigationSemanticsAcceptanceTest`.
- Implementer A is changing storage in a separate worktree (`dayflow-task-flows-a1`). Do not touch that worktree, or anything under `task/`, `data/` or `testing/FakeTaskOperations.kt`.

## Goal
Fill the meaningful gaps in B1's coverage. Do not duplicate tests B1 already wrote. Read them first. Target these acceptance criteria:
1. **Week picker** (common host tests on `WeekPickerDialog` helpers and the ViewModel picker state):
   - The grid is Monday-first, with ISO week numbers.
   - December 2026 shows W49–W53, and the rollover is correct: the row 28 Dec 2026–3 Jan 2027 is W53, 4 Jan 2027 is W1.
   - Rows include days outside the month; one row selects the whole week.
   - Month arrows across the year boundary.
   - This week / Next week.
   - Show week navigates; Cancel and Back keep the original week.
   - The picker opens on the viewed week, not the current week.
   Add only what is missing.
2. **Navigation:**
   - The viewed week is preserved across Inbox → Weekly → Profile → Lists/History/Review → Back.
   - Profile's disabled rows (Categories, Profile settings, Log out) have no action in state.
   - The "Dayflow user" name fallback.
3. **Device tests** (androidDeviceTest; these are new files):
   - `WeekPickerSemanticsAcceptanceTest`: each week row is a single selectable target with a meaningful accessible name that includes its week number and range. Selected-state semantics. Month arrows and Show/Cancel have labels. The dialog fits a 360 dp width with 200% font scale, if the existing harness supports font scale; otherwise note it.
   - `ProfileSemanticsAcceptanceTest`: the disabled rows are semantically disabled, the enabled rows are clickable with labels, and Log out is disabled.
   Follow the conventions of the existing acceptance tests in that folder.
4. **Ranges:** add the en-US/en-GB `AndroidWeekRangeFormatTest` cases only where they are missing: month boundary, year boundary, and the `monthTitle` locale order.

If a test reveals a product defect, do not change production code. Report it as a defect, with the failing test kept or shown, the expected and actual behaviour, and the file and line.

## Ownership
New and existing test files under `commonTest/.../planner/`, `androidHostTest/.../planner/` and `androidDeviceTest/.../acceptance/`, plus test fixtures in `commonTest/.../testing/` except `FakeTaskOperations.kt`. No production code.

## Checks (you are the sole Gradle runner in this worktree; A runs Gradle in the other worktree)
From `apps/mobile`:
1. `./gradlew.bat :composeApp:testAndroidHostTest`
2. `./gradlew.bat :composeApp:checkSharedSources`
3. Compile device tests: `./gradlew.bat :composeApp:assembleAndroidDeviceTest`.
4. Then run only your two new device test classes, plus B1's rewritten `HeaderSemanticsAcceptanceTest` and `NavigationSemanticsAcceptanceTest`, on the running emulator `emulator-5554` (Pixel 8, API 36). Use the project's connected device-test task with a class filter; find the right task and the instrumentation filter argument in the build files.

Report exact commands, exit status and per-class results. If the emulator run cannot be done, say why.

## Return
- New and changed test files, with what each covers (AC references).
- Check results.
- Any product defects found.
- Gaps you deliberately left, with reasons.
