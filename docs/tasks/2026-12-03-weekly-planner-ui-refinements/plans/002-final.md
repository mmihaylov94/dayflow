<!-- Plan revision 002 (final). Author: dayflow-planner. Reason: incorporates clarification answers C1-C4 (U-03..U-06) and accepted agent choices A-01..A-12. Source report: agents/002-planner-result.md (identical body). Saved by coordinator 2026-12-03T15:19Z. -->

# Final plan, revision 002: weekly planner UI refinements

Path shorthands:
- `planner/` = `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\`
- `ptest/` = `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\planner\`
- `hosttest/` = `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\planner\`

**Where each requirement comes from:**
- **Confirmed by the user:** `prompts/001.md` and U-01 to U-06. C1 to C4 all took the recommended option.
- **Agent choices:** A-01 to A-12. They are bounded and open to the user's review on PR #3.
- **Unresolved product decisions:** none.

## 1. Goal and exclusions (unchanged)

**Goal.** Refine the planner UI on `feat/weekly-planner-ui` in five areas:
- category-first creation
- a compact editor
- collapsible categories with completed/total counts
- validation feedback you can see
- responsive week navigation

Then verify it, update the docs (superseding D-24), push to the same branch and update the description of draft PR #3.

**Excluded:**
- Schema, entity, DAO or `TaskOperations`/`TaskRepository` contract changes.
- Saving expansion state anywhere.
- Deletion UI, backend, networking, accounts, daily planning, category management.
- Android-specific code in shared UI.
- New dependencies, including Compose UI-test libraries (U-05) and icon libraries (A-07).
- A new PR, marking PR #3 ready, or merging.
- Any install or testing on the personal phone.

## 2. Acceptance criteria

How each is proved: **H** = host test (commonTest), **E** = emulator, **D** = docs or diff review.

### Rules that apply throughout

- **Expansion.** A week/category pair shows as expanded if there is a recorded choice for it. With no recorded choice, it is expanded when the category has more than 0 tasks.
- **Recording a choice.** A toggle records the opposite of what is currently shown. Choices are kept per week in the ViewModel (A-01).
- **Expand on save or Show.** A save into the viewed week (create, edit or unchanged edit), or tapping Show, records "expanded" for the destination (A-04).
- **Reveal target (U-04).** The task row should sit fully inside the list viewport, with its bottom edge above the floating button's top edge.
  - If it already does, nothing scrolls.
  - Otherwise the list scrolls the row to the top of the viewport. At the end of the list, the bottom content padding keeps the last row above the button.
  - If the row is taller than the available space, its top is aligned to the viewport top.
  - There is no highlight and screen-reader focus is not moved.
- **Focus request.** It targets the first field with an error, in the order title, category, notes. Each failed attempt issues a new request ID.

### R1 Category-first creation (V1 "Add task action", AC-03, AC-04, AC-13; supersedes D-24)

- 1.1 The weekly screen has exactly one floating button. It shows only a plus icon and has contentDescription "Add task". (E)
- 1.2 Tapping it opens a modal bottom sheet with six buttons in `Category.entries` order, each with an icon and a text label. The open state survives rotation. (H state, E rendering and rotation)
- 1.3 Choosing category X while viewing week W:
  - opens the editor with `EditorTarget.New` and fields `("", X, "", W)`
  - leaves `hasUnsavedChanges` false
  - closes the sheet

  Also tested with W set to next week. (H)
- 1.4 Dismissing the sheet by scrim, swipe or Back closes it, opens no editor and makes `createCalls == 0`. Opening the sheet does nothing while an editor is open. (H state, E gestures)
- 1.5 Each header's plus icon button is labelled "Add task to {Category}". It opens the editor with that category and W, and leaves that category's expansion and recorded choice unchanged. (H state, E touch area separate from the toggle)
- 1.6 `startNewTask` requires a `Category` and `EditorFields.category` is non-null, so no category-less editor can be opened. (D, H via compilation)

### R2 Compact editor (AC-04, AC-05, AC-06, AC-11; D-11, D-12, D-21, D-23, D-25)

- 2.1 Category is a read-only exposed dropdown labelled "Category" that shows the current value. Its menu lists all six in order, and choosing one updates the field. (H for `selectCategory`, E for the menu and its spoken label, value and expanded state)
- 2.2 Field order is title, category, notes, week. The failure banner stays above the fields. (E)
- 2.3 Week controls (U-03):
  - The week shows as a compact row: label, range and a "Change" button.
  - Change reveals inline previous and next arrow buttons labelled "Move to previous week" and "Move to next week". Each tap moves the week by one.
  - The open flag starts false in every new editor and survives rotation.
  - The flag does not affect `hasUnsavedChanges`, and week changes are ignored while saving.

  (H flag and moves, E layout and rotation)
- 2.4 With the on-screen keyboard open, Save and Cancel are visible and tappable in portrait and landscape at 100% and 200% text. (E)
- 2.5 Regressions: these existing behaviours stay unchanged and their existing tests pass with only the adaptations listed in section 3:
  - 200 / 10,000 code-point limits
  - multiline notes
  - rapid Save creates one task
  - Retry after a storage failure
  - a missing task cannot be retried
  - the discard prompt appears only when something changed
  - fields are read-only while saving

  (H) On the emulator: rotating with the editor open keeps the fields, the week-control flag and the discard dialog. (E)

### R3 Collapsible categories (P-02 now confirmed, D-15, AC-01, AC-07, AC-13)

- 3.1 For a loaded week, the row model always has six headers in catalog order, including when the week is empty. Tasks within a group follow D-15 order. (H)
- 3.2 Defaults: with no recorded choice, a category with 0 tasks is collapsed and one with more than 0 is expanded. (H)
- 3.3 Live defaults (U-06), with no recorded choice for the category:
  - a task added to the week from outside, via `seed`, expands it
  - when its last task moves to another week or category, it collapses

  No choice is recorded in either case. (H)
- 3.4 Recorded choices hold across emissions:
  - A manually collapsed populated category stays collapsed when its tasks are completed or reopened, when tasks are saved to other categories, and when a task is seeded into it.
  - Only a save or Show targeting that category expands it.
  - A manually expanded empty category stays expanded and shows its header with no task rows.

  (H)
- 3.5 Recorded choices also survive opening and closing the editor, and leaving the week and coming back. Each week keeps its own choices. A new ViewModel instance starts with defaults only. (H) Rotation keeps the choices; force-stop and relaunch resets them. (E) The diff has no changes under `data/` or `schemas/`. (D)
- 3.6 Each header shows "completed/total", including "0/0", also when collapsed. The numbers come only from the latest repository emission: with `changeGate` stalling a completion they stay the same, and after the emission they update. (H)
- 3.7 Header accessibility (A-10):
  - The header exposes its expanded or collapsed state and an action label.
  - The spoken text includes the category name and the count in words, for example "Work Tasks, 3 of 6 completed" or "Fitness, no tasks". The exact strings are fixed in `PlannerText`.
  - No live region.

  (H strings, E semantics where observable)
- 3.8 Saving into the viewed week:
  - The destination category gets a recorded "expanded" choice, even if it was manually collapsed.
  - A pending reveal is set with the created task's ID or the edited task's ID.
  - Once the content contains the task, the row model returns its index.
  - The task ends up fully visible above the floating button. (E)
  - Moving a task to another category in the same week expands the new category, and the old one follows 3.3.

  (H)
- 3.9 Saving to another week:
  - The viewed week's choices do not change.
  - `SavedToWeek` carries the week, the task ID and the category, and the message text is unchanged.
  - Show selects that week, records "expanded" for the category there and sets the pending reveal.

  (H) The task ends up visible on screen. (E)
- 3.10 Pending reveal lifecycle:
  - Acknowledging with the current ID clears it; a stale ID is ignored.
  - It is dropped if a different week is selected before it is handled.
  - It survives rotation because it lives in the ViewModel.

  (H, E)
- 3.11 No category has a "No tasks" row, and a collapsed category contributes only its header. An empty week keeps one "Nothing planned…" row (A-09). (H via the row model, E spacing)

### R4 Validation feedback (AC-04, AC-13)

- 4.1 Reproduction: a new task with a blank title, enough notes to push Title offscreen, Notes focused, then Save.
  - No repository call is made.
  - The focus request targets TITLE.
  - Title and notes text are unchanged.

  (H) On screen, Title scrolls fully into view (field plus error text), takes input focus, and shows "Enter a title." (E)
- 4.2 Field order rule:
  - Notes over the limit on its own targets NOTES.
  - A title error plus a notes error targets TITLE.
  - A scripted repository rejection targets the first rejected field. A `CategoryUnknown` rejection targets CATEGORY and shows the dropdown error.

  (H) A CATEGORY target focuses the dropdown without opening its menu. (E)
- 4.3 Every failed Save issues a new request ID, even for the same field. Acknowledging with the current ID clears it. There is no request on success, on STORAGE_ERROR or on TASK_MISSING. (H)
- 4.4 Title and notes errors have `isError`, supporting text and `error(message)` semantics. (code review, E)

### R5 Week navigation (AC-02, AC-13; V1 "explicit date range")

- 5.1 Previous and next are chevron icon buttons labelled "Previous week" and "Next week". "This week" stays as a text button labelled "Go to current week". Existing navigation tests still pass. (H, E)
- 5.2 `formatWeekRange` output is unchanged ("7 – 13 Dec 2026", "28 Sep – 4 Oct 2026", "28 Dec 2026 – 3 Jan 2027"). The display variant keeps each date together with non-breaking spaces and allows a single break only after the dash. (H)
- 5.3 The week header sits outside the fixed-height top bar and grows with the text. At 200% text, nothing is clipped or overlapping in portrait or landscape. Checked in light and dark themes. (E)

### Verification and delivery

- New H tests cover every H item. `checkSharedSources`, the full `testAndroidHostTest` and `build` pass, with counts reported against the V-00 baseline of 168.
- The emulator walkthrough runs on emulator-5554 only, and PR #3 states that focus, scrolling and semantics were verified manually only (U-05).
- Docs are updated as in section 3.
- Changes are committed and pushed to `feat/weekly-planner-ui`, and PR #3's description is updated. It stays a draft.

## 3. Ordered steps and file ownership

### Implementer (one agent; steps 1–6 in order)

1. **State and ViewModel.**
   - Files: `planner/PlannerUiState.kt`, `planner/WeeklyPlannerViewModel.kt`, `planner/TaskGrouping.kt` (count properties), new `planner/PlannerRows.kt` (row model and `rowIndexOf`).
   - Adds:
     - sheet open, choose and dismiss
     - toggle and per-week recorded choices
     - pending reveal and focus request, each with an acknowledgement
     - the week-controls flag
     - the `SavedToWeek(taskId, category)` fields
     - the non-null category
2. **Strings.** `planner/PlannerText.kt` (count, state and action labels; remove obsolete strings) and `planner/WeekLabels.kt` (display variant).
3. **Icons.** New `planner/PlannerIcons.kt`: add, chevron left and right, expand indicator, six category icons, with a source comment.
4. **Weekly screen.** `planner/WeeklyPlannerScreen.kt`, plus an optional new `planner/CategoryChooserSheet.kt`.
5. **Editor.** `planner/TaskEditorScreen.kt`.
6. **Wiring and test adaptation.**
   - Wire `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\App.kt`.
   - Make only these test adaptations:
     - **`ptest/WeeklyPlannerEditorTest.kt`**
       - Add a category argument at lines 39, 94, 109, 516, 526 and 538.
       - Rewrite 46–63 as "category Add opens in the viewed week with `("", X, "", W)`".
       - Reduce 117–132 to the blank-title case (title error, no category error, notes kept).
       - Drop the category-missing steps in 151–166.
     - **`ptest/WeeklyPlannerWeekNavigationTest.kt:263`**: add a category argument.
     - **`hosttest/WeeklyPlannerRepositoryIntegrationTest.kt:83`**: use `startNewTask(Category.PERSONAL_DEVELOPMENT)`.
     - **`ptest/PlannerTextTest.kt:56`**: add the new `SavedToWeek` arguments only (signature change from A-03); assertions stay the same.
   - If any other existing test fails, fix the code, not the test.
   - Run `checkSharedSources` and the planner host tests.

### Test writer (after step 6)

- **New files:**
  - `ptest/WeeklyPlannerCreationTest.kt`: 1.2–1.5
  - `ptest/WeeklyPlannerExpansionTest.kt`: 3.2–3.6 and 3.8–3.10
  - `ptest/WeeklyPlannerValidationFocusTest.kt`: 4.1–4.3
  - `ptest/WeeklyPlannerEditorWeekControlsTest.kt`: 2.3
  - `ptest/PlannerRowsTest.kt`: 3.1, 3.11 and `rowIndexOf`
- **Extended files:** `ptest/PlannerTextTest.kt` (3.7 strings) and `ptest/WeekLabelsTest.kt` (5.2 display variant).
- **May change if needed:** `...\commonTest\kotlin\app\dayflow\testing\FakeTaskOperations.kt`.
- **Off limits:** the implementer's adapted tests, except to fix an error in them.

### Docs updater (after review fixes)

- **`docs\V1_SPEC.md`**
  - Weekly screen: floating button and sheet, headers always shown, collapsible with counts, no per-category empty message, arrow navigation.
  - Editor: field order, dropdown, compact week with Change.
  - Replace the D-24 sentence.
  - Clarify AC-07 as "visible when expanded".
  - Add AC-14 for counts and session-scoped expansion.
- **`docs\DECISIONS.md`**
  - New confirmed D-27, category-first creation, from U-02. Mark D-24 "Superseded by D-27".
  - New confirmed D-28 covering:
    - all six headers always shown (P-02 moves out of the proposed table)
    - the expansion defaults, with live defaults per U-06
    - expand on save or Show
    - reveal means scroll only, per U-04
  - Add agent choices A-01 (session expansion in the ViewModel) and A-07 (icons defined in code) as proposed defaults (P-11, P-12), not as confirmed decisions.
- **Other files:** `docs\ARCHITECTURE.md` (Screen state), `README.md:118` (usage), `docs\IMPLEMENTATION_PLAN.md` (step 3 status, using only the checks that actually ran).

### Coordinator

The task record (`verification.md`, `status.md` and so on), the commit and push, and PR #3's description.

## 4. Verification

### Commands (PowerShell, from `apps\mobile`)

```
.\gradlew.bat :composeApp:checkSharedSources
.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'   # while iterating
.\gradlew.bat :composeApp:testAndroidHostTest                                   # full; compare with 168 (V-00)
.\gradlew.bat build
.\gradlew.bat :androidApp:assembleDebug
adb devices -l                                                                  # confirm emulator-5554
adb -s emulator-5554 shell getprop ro.build.version.sdk
adb -s emulator-5554 install -r androidApp\build\outputs\apk\debug\androidApp-debug.apk
adb -s emulator-5554 shell monkey -p app.dayflow -c android.intent.category.LAUNCHER 1
```

**Install rule.** Never run a bare `installDebug` (A-12): it installs on every connected device, including the personal phone.

**Collecting evidence.**
- Run `uiautomator dump` or `screencap` to a file on the emulator's `/sdcard`, then `adb -s emulator-5554 pull` it to the scratchpad.
- Do not use `exec-out ... >`, because PowerShell redirection corrupts binary output.

**Emulator settings.**
- Record the original values with `settings get` before changing anything, and restore them at the end.
- The settings are:
  - `cmd uimode night yes|no`
  - `settings put system font_scale 2.0`
  - `settings put system accelerometer_rotation 0` plus `user_rotation 1|0`
  - `settings put secure show_ime_with_hard_keyboard 1`, so the on-screen keyboard appears

### Walkthrough (what each step proves)

1. **Empty week.** Six collapsed headers showing "0/0", no "No tasks" rows, one "Nothing planned…" line, and the floating button's content-desc is "Add task". Proves 1.1, 3.1, 3.2, 3.11.
2. **Open and dismiss the sheet** by scrim, swipe and Back; rotate with it open. Check order, icons and labels, and that nothing is created. Proves 1.2, 1.4.
3. **On next week, choose Shopping.** The editor shows Shopping and next week, in the field order title, category, notes, week. The dropdown lists six items. Change shows the inline arrows; rotate. Proves 1.3, 2.1–2.3.
4. **Keyboard open** in portrait and landscape at 100% and 200% text: Save and Cancel are visible. Proves 2.4, A-11.
5. **Validation repro** as in 4.1. Title is scrolled into view, focused and shows the error, and the notes are kept. Proves 4.1, 4.4.
6. **Save into the viewed week** (with the category manually collapsed first): it expands and the row is fully visible above the floating button. Completing the task changes the count to "1/1". Proves 3.6, 3.8.
7. **Tap a header's plus**: expansion does not change. Proves 1.5.
8. **Collapse a category, then:**
   - open and close the editor
   - rotate
   - change week and come back
   - complete a task in another category

   It stays collapsed. Then move the last task out of an untouched category: that category collapses. Proves 3.3–3.5.
9. **Save to another week and tap Show.** The app shows that week, the category is expanded and the task is visible. Proves 3.9, 3.10.
10. **Force-stop and relaunch** (`adb -s emulator-5554 shell am force-stop app.dayflow`): defaults are back and the tasks are still there. Proves 3.5, AC-03.
11. **Navigate with the arrows** across 28 Dec 2026 – 3 Jan 2027 and a month boundary, then tap "This week". Proves 5.1, 5.2, AC-02.
12. **Repeat steps 1, 3 and 6 in dark mode, at 200% text and in landscape.** Proves 5.3, AC-13.
13. **Accessibility.** Use TalkBack if the image has it; otherwise use a `uiautomator dump` and record its limits. Proves 3.7, 4.4 as far as can be observed.

### What state-only tests cannot prove

- actual scrolling and reveal position
- input focus and the on-screen keyboard
- whether Save and Cancel are covered by the keyboard
- how the sheet and dropdown render, and how they respond to gestures and Back
- spoken state, counts and error announcements
- wrapping and clipping at 200% text, and landscape and dark rendering
- that the header plus is wired separately from the toggle
- that the framework keeps the ViewModel across rotation
- whether the icons look right

## 5. Remaining risks

- **Material APIs.** `ModalBottomSheet` needs an opt-in to an experimental API, and the `ExposedDropdownMenuBox` anchor API may differ in 1.13. Both fail at compile time if wrong. The sheet's edge-to-edge insets need an emulator check.
- **Timing.**
  - Reveal can race the repository emission; it waits until the content contains the task (3.10).
  - Bring-into-view and focus can race the keyboard animation.
- **Landscape at 200% text.** A header that grows with text can leave little room for the list.
- **Icons.** Hand-copied icon paths may be wrong, and only a visual check catches that.
- **Emulator setup.**
  - Settings changes must be restored afterwards.
  - TalkBack may not be on the image.
  - A hardware-keyboard setting can hide the on-screen keyboard.
- **Test coverage.** The `CategoryMissing` UI test is narrowed; reviewers should confirm that 4.2's `CategoryUnknown` test covers the dropdown error path.
- **Observed, not in scope, not changed.** The storage-failure banner sits at the top of the editor, so it can be offscreen when the editor is scrolled down. Left for the user's review.
- **Rollback.** No data or schema changes, so rolling back means reverting the new commits on top of `4a2ddac`. PR #3 stays a draft and no force-push is needed.

**New material questions:** none. The answers did not create any.
