I added the host and device tests for B2 and ran them on `emulator-5554`. They found one product defect: a refused Save opens More but does not move focus to the Week control or the weekday chips. All checks are green except the two tests that show that defect, which I kept failing. Nothing is committed and no production code changed.

## Check results (main worktree, `apps/mobile`)
| Command | Exit | Result |
|---|---|---|
| `./gradlew.bat :composeApp:testAndroidHostTest` | 0 | 1600 tests, 0 failures. `WeeklyPlannerTaskFlowsGapsTest` has 15 tests. |
| `./gradlew.bat :composeApp:checkSharedSources --rerun` | 0 | Passed. |
| `./gradlew.bat :composeApp:assembleAndroidDeviceTest` | 0 | Passed. |

## Device results
Each class ran alone with `ANDROID_SERIAL=emulator-5554 ./gradlew.bat :composeApp:connectedAndroidDeviceTest "-Pandroid.testInstrumentationRunnerArguments.class=app.dayflow.acceptance.<Class>"`.

| Class | Tests | Result |
|---|---|---|
| `SubtaskImeAcceptanceTest` | 4 | 4 passed |
| `WeekdayChipSemanticsAcceptanceTest` | 4 | 4 passed |
| `TaskDetailSemanticsAcceptanceTest` | 5 | 5 passed |
| `EditorFocusAcceptanceTest` | 8 | 6 passed, 2 failed (the defect) |

Two of my first runs failed because of test mistakes, which I fixed:
- A chip-order check measured positions after scrolling.
- The "Choose days keeps its choice" test expected the chip off instead of on.

The one full `./gradlew.bat :composeApp:connectedAndroidDeviceTest` run (exit 1) ran 972 tests, 4 failed:
- **Defect tests:** `aRefusedSaveThatNeedsAWeekFocusesTheWeekControl` and `aRefusedSaveWithNoWeekdayFocusesTheFirstWeekdayChip`. I am keeping both.
- **`EditorValidationAcceptanceTest` (2 tests):** `v1_notesTooLong_errorVisibleAndActionsReachableWithGboard` and `v2_categoryRejected_errorVisibleAndActionsReachable`. They need font scale 2.0, landscape and Gboard, which the emulator did not have. I set those temporarily with `adb shell settings`, re-ran the class (2 of 2 passed), then restored 1.0, auto-rotate and portrait.
- **Everything else:** all other acceptance classes passed, including B1's two, the Retry and MondayFirstDatePicker tests B2 changed, and 909 commonTest tests across 56 classes.

## Defect
- **Failing tests:** `aRefusedSaveWithNoWeekdayFocusesTheFirstWeekdayChip` and `aRefusedSaveThatNeedsAWeekFocusesTheWeekControl`, in `EditorFocusAcceptanceTest.kt`.
- **Expected (AC-TF17, D part):** a refused Save with an error in collapsed More expands More and focuses the failing control (the first weekday chip, or the Schedule week button).
- **Actual:** More expands, the error text shows and nothing is written, but focus stays on the Title field. The focused node after Save holds the typed title "Gym".
- **Code:** `TaskEditorScreen.kt`, `LaunchedEffect(focusRequest)` at lines 210–241, calling `target.focus.requestFocus()` at line 225. The chip's requester is at line ~1102 and the Week button's at ~931.
- **Likely cause (not verified):** programmatic focus on non-text controls does not move focus after a touch in Compose, so the request is a silent no-op. I did not run a keyboard-input-mode variant to confirm. Text-field targets such as Title, Category and Notes are covered by `EditorValidationAcceptanceTest`.
- **Not covered by these tests:** the Due date and Reminder controls. Their requesters are also buttons, so I would expect the same behaviour.

## New files (`apps/mobile/composeApp/src/`)
- **`commonTest/.../planner/WeeklyPlannerTaskFlowsGapsTest.kt`** (15 tests):
  - **AC-TF21:** Save keeps retained IDs, `checkedAt` and `checkedByCompletion`, trims, drops blank rows and deletes cleared rows. Cancel and Back leave the task and items byte-identical.
  - **AC-TF22:** switching modes keeps both drafts for new and existing tasks. Save asks first, and Keep editing keeps both.
  - **AC-TF24/25:**
    - The last tick on the details page completes the task, History lists it, and an untick reopens it.
    - Manual complete ticks the outstanding items flagged, and reopen unticks exactly those.
    - A manual reopen after the last tick leaves that item actionable and keeps the earlier ticks.
  - **AC-TF27b and AC-TF28:** the "Weekly · Mon, Wed, Fri · This occurrence: Wed" line for undated, dated, Daily and Once-per-week occurrences, and repeat descriptions with and without a deadline.
  - **AC-TF23b:** every non-details `editor_return` value restores its destination, viewed week and an editor to discard. Details drafts restore over each origin. A deleted list hands over one list-open request.
- **`androidDeviceTest/.../acceptance/SubtaskImeAcceptanceTest.kt`** (AC-TF20):
  - The first character appends exactly one empty row.
  - Focus and caret stay in the typed row while text continues.
  - IME Next moves to the next row.
  - Clearing a row adds no row.
- **`.../EditorFocusAcceptanceTest.kt`** (AC-TF14/14a/16/17):
  - Title is focused with the keyboard open after the add button and after a category's plus.
  - Edit from details opens with nothing focused and no keyboard.
  - Cancel and Save stay inside the window and above the keyboard at 360 dp and 200%.
  - A refused Save opens More and shows the error, for the weekday case and the missing-week case.
  - The two focus tests are the defect above.
- **`.../WeekdayChipSemanticsAcceptanceTest.kt`** (AC-TF27a): seven checkbox chips in a Monday-first group, each named with the full weekday, with its toggleable state and a 48 dp touch target. Once per week hides them and Choose days keeps the choice.
- **`.../TaskDetailSemanticsAcceptanceTest.kt`** (AC-TF13/15/24): a row tap opens details. Back and Edit have labels, click actions and a 48 dp Edit button. Subtask rows are checkbox toggles named by their title, and a tick is stored at once. The last tick completes the task and an untick reopens it. A notes task shows its notes and no checkboxes.

## Gaps left on purpose
- **Real Gboard composition:** `performTextInput` proves focus, row identity and caret survive an append. It does not cover an uncommitted composing word, which stays your manual check.
- **Deleted-list fallback:** the host test proves the planner hands over one list-open request. The "stay on the Lists overview" part lives in `App.kt` and is not tested on the device.
- **Reminder candidate and linked list item (AC-TF24):** these are repository-level and covered by A1's tests. At planner level I did not duplicate them.
- **AC-TF23c and AC-TF15a:** B2's `WeeklyPlannerDraftTest` and `WeeklyPlannerTaskDetailTest` already cover them.
- **TalkBack speech and an external-keyboard focus path:** not tested.
