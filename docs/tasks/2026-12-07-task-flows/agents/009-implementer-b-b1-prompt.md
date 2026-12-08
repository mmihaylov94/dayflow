# Implementer B brief (D009): slice B1, navigation, week picker, Profile and ranges

Task `docs/tasks/2026-12-07-task-flows`. Worktree `C:/Users/mmiha/Programming/dayflow-task-flows`, branch `feat/2026-12-07-task-flows`. App in `apps/mobile`; source paths below are relative to `apps/mobile/composeApp/src/` unless stated. Do not commit, push or switch branches. Read `AGENTS.md`, `docs/DESIGN.md` ("Current design reference") and the functional spec sections the plan points to.

## Target and plan

- **Design target:** `docs/task-flow-prototype.html` (the phone canvas only; the desktop rail, device frame, sample tasks and simulated permissions are prototype-only). Screenshots of my walk through it, at 412 px width, are in `docs/tasks/2026-12-07-task-flows/evidence/prototype/en-US/*.png` and `en-GB/01,02,19.png`. Notes are in `evidence/001-prototype-walk.md`.
- **Plan:** read in this order; later revisions win.
  1. Revision 001: `agents/002-planner-result.md`, sections 2, 3, 5 and 6.
  2. Revision 002: `agents/003-planner-result.md`.
  3. Revision 003: `agents/005-planner-result.md`, sections E, F and G.
- **Owner answers:** `questions/001.md`. Profile name fallback "Dayflow user". Range dash spacing as the examples: en-US "Dec 7–13, 2026", en-GB "7–13 Dec 2026".
- **Frozen contracts** (slice 0, commit 77309b3; `decisions/002-f0-contract-freeze.md`): `planner/WeekRangeFormat.kt` interface, `task/WeekStart.kt` `isoWeekNumber`, the category order and `TaskEditorState.newTaskId`. Do not change them; if you need a change, stop and report it.

## Scope: row "B1" of section G

1. **Ranges:**
   - Android actual of `WeekRangeFormat` (`android.icu.text.DateIntervalFormat`, skeleton "yMMMd"; spoken form "yMMMMd" with " to "; same-month dash without spaces; `monthTitle`), provided through a CompositionLocal or constructor parameter from `App.kt`.
   - Put the English test double in `commonTest/.../testing/`. Production code has no English fallback.
   - Replace every range call site: `WeekLabels.kt`, `PlannerText.kt`, `ListsText.kt`, `ImportTasksScreen.kt`, `ReviewScreen.kt`, `WeekChooserSheet.kt` and any other place found by searching. Cover month and year boundaries.
2. **Header** (`WeeklyPlannerScreen.kt`):
   - Previous chevron, centered range, next chevron.
   - The range is clickable on **every** week and opens the week picker. It has fully rounded ripple and shape matching the chevrons, and no calendar icon.
   - Below it, "Current week" / "Previous week" / "Next week" only when applicable.
   - Accessible name per plan section 3/E.
3. **`WeekPickerDialog.kt`** (new), reusable by the editor's Week field in B2:
   - Monday-first month grid, with ISO week numbers on the left from `isoWeekNumber`.
   - The whole Mon–Sun row is one selection target, including days outside the month, with row semantics as in the plan.
   - Opens on the viewed week.
   - Month arrows browse; This week / Next week select.
   - Confirm label "Show week" for browsing; the B2 editor mode will use "Use week", so make the label a parameter.
   - Cancel or Back keeps the original week.
   - Must work across week 53 and the year rollover (Dec 2026 has W53; 4 Jan 2027 is W1).
   - Keep the existing Inbox, Review and list-scheduling chooser behaviour (`WeekChooserSheet`) unless the plan says otherwise.
4. **Bottom bar and Profile:**
   - Tabs Inbox, Weekly, Profile (`BottomBar.kt`).
   - New full-page `ProfileScreen.kt`: avatar and name card ("Dayflow user" fallback), compact rounded outlined rows with leading icons, Log out at the bottom.
   - Lists, Completion history and Review unfinished tasks work. Categories, Profile settings and Log out are visibly and semantically disabled.
   - Delete `ProfileMenu.kt`.
   - Back from Lists, History and Review returns to Profile when opened from there.
   - The viewed week is preserved across all tab navigation.
   - The app stays offline.
5. **State:** navigation, tab and picker state in `PlannerUiState.kt` and `WeeklyPlannerViewModel.kt` (destinations, `WeekPickerState`; a `TaskDetailState` placeholder only if needed). `InboxScreen.kt` bar/Profile wiring. `App.kt` (formatter provider, Profile destination).

**Not in B1** (B2 does these later): task details, editor restructure, subtasks, template sheet, draft autosave, Repeat UI, reminder-tap routing, `MainActivity` / `androidApp` changes. Leave the editor's Week field as it is for now, unless a compile change forces otherwise.

## Ownership

- **Yours:** `planner/` (WeeklyPlannerScreen, WeekLabels, PlannerText, PlannerUiState, WeeklyPlannerViewModel, BottomBar, ProfileMenu → ProfileScreen, WeekPickerDialog, WeekChooserSheet, ReviewScreen, InboxScreen and the planner range helpers), `lists/ListsText.kt` and `lists/ImportTasksScreen.kt` (range call sites only), `App.kt`, a new androidMain formatter actual, commonTest `testing/` English double.
- **Tests:** planner/lists host tests and device tests whose expectations change on purpose. Plan section 6 names `WeekLabelsTest`, `WeekHeaderLabelsTest`, `HeaderSemanticsAcceptanceTest`, `NavigationSemanticsAcceptanceTest` and `WeeklyPlannerNavigationTest`. You may also add focused picker, Profile and range tests.
- **Not yours:** anything under `task/`, `data/`, `androidMain/.../data/`, `DayflowApplication.kt` or `schemas/`. Implementer A is changing storage in a separate worktree right now. Do not touch `FakeTaskOperations.kt`.
- List every intentionally changed test expectation with old → new and the reason. Never weaken an assertion to pass.

## Checks (your worktree, `apps/mobile`; A runs Gradle in a different worktree in parallel)

1. `./gradlew.bat :composeApp:testAndroidHostTest`
2. `./gradlew.bat :composeApp:checkSharedSources`
3. `./gradlew.bat :androidApp:assembleDebug`

Also compile the device-test sources you change. Do not run them on an emulator; I do device acceptance later. Report exact commands, exit status and failures. All must pass before you return.

## Return

- Changed files with a reason each.
- The changed-expectation list.
- The formatter outputs you verified: en-US and en-GB, same month, cross-month and cross-year.
- Check results.
- Deviations from the plan or the prototype, with the reason for each.
- Notes for B2, especially how to reuse the picker in editor mode.
