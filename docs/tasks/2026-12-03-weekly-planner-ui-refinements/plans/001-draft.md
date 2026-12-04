<!-- Plan revision 001 (draft). Author: dayflow-planner. Reason: initial draft from prompts/001.md. Source report: agents/001-planner-result.md (identical body). Saved by coordinator 2026-12-03T15:20Z. -->

# Draft plan: weekly planner UI refinements (task 2026-12-03-weekly-planner-ui-refinements)

Paths below use two shorthands:
- `planner/` = `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\`
- `ptest/` = `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\planner\`

## 1. Goal and explicit exclusions

**Goal.** Refine the existing planner UI on `feat/weekly-planner-ui` in five areas:
- category-first creation
- a compact editor
- collapsible categories with completed/total counts
- validation that you can actually see
- responsive week navigation

Then verify it, update the docs (superseding D-24's general Add), push to the same branch and update the description of draft PR #3.

**Excluded:**
- Schema, entity, DAO or `TaskOperations`/`TaskRepository` contract changes.
- Saving expansion state anywhere.
- Deletion UI, backend, networking, accounts, daily planning, category management.
- Android-specific code in shared UI.
- A new PR, marking PR #3 ready, or merging.
- Any testing or install on the connected personal phone.

## 2. Current behaviour

- **Main Add button.** An `ExtendedFloatingActionButton` "Add task" calls `onAddTask(null)`, which opens the editor with category `null` (`planner/WeeklyPlannerScreen.kt:80-82`, `planner/WeeklyPlannerViewModel.kt:77-80`).
- **Category list.**
  - Each header is a text label plus an "Add" `TextButton`, with 16dp top padding.
  - Every empty category gets its own "No tasks" row, and an empty week also gets "Nothing planned…".
  - There is no expansion and no count (`WeeklyPlannerScreen.kt:156-202`). Groups come from `groupByCategory` (`planner/TaskGrouping.kt`).
- **Week navigation.**
  - The range and the relative label sit inside a `TopAppBar` title, which has a fixed height. At large text sizes it may clip (to confirm on the emulator).
  - Below it is a row of three equal-width text buttons: "‹ Previous", "This week", "Next ›" (`WeeklyPlannerScreen.kt:54-120`).
  - `formatWeekRange` already handles month and year boundaries (`planner/WeekLabels.kt`).
- **Editor.**
  - Field order is title, category (six radio rows), week ("‹ Earlier"/"Later ›"), notes (`planner/TaskEditorScreen.kt:99-149`).
  - Save and Cancel are in the `TopAppBar`. The content uses `imePadding()` + `verticalScroll`, and edge-to-edge is enabled (`androidApp\src\main\kotlin\app\dayflow\MainActivity.kt:11`).
- **Validation.**
  - `save()` only sets `showValidation`. Nothing moves focus or scrolls (`WeeklyPlannerViewModel.kt:102-111`).
  - The category error has explicit `error()` semantics. Title and notes errors rely on `isError` and the supporting text only (`TaskEditorScreen.kt:100-149, 209-216`).
- **After saving.**
  - The editor closes. A save to another week produces `SavedToWeek(week)`, which carries no task ID or category (`WeeklyPlannerViewModel.kt:262-265`, `planner/PlannerUiState.kt:97`).
  - Show calls `showWeek` only (`WeeklyPlannerViewModel.kt:163`). Nothing scrolls the saved task into view.
- **State holders.** One shared ViewModel is created via `viewModel {}` (D-25), and `rememberLazyListState` lives in `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\App.kt:30-33`.
- **Icons: none available.**
  - The material3 1.13.0 module metadata in the Gradle cache lists no material-icons dependency, and no material-icons artifact is cached.
  - The `org.jetbrains.compose` plugin, which Compose resources would need, is not applied.
  - So `Icons.*` cannot be used without adding a dependency.
- **Tests that encode the old general-Add behaviour:**
  - `ptest/WeeklyPlannerEditorTest.kt:46-63, 117-132, 151-166`
  - `ptest/WeeklyPlannerWeekNavigationTest.kt:263`
  - `...\src\androidHostTest\kotlin\app\dayflow\planner\WeeklyPlannerRepositoryIntegrationTest.kt:83`
- **Docs that encode superseded behaviour:**
  - `docs\V1_SPEC.md:12,15,29`
  - `docs\DECISIONS.md:32` (D-24) and `:40` (P-02)
  - `README.md:118`
  - `docs\IMPLEMENTATION_PLAN.md:41-42`
  - `docs\ARCHITECTURE.md:46-53`

## 3. Acceptance criteria

How each is proved: **H** = host test (commonTest), **E** = emulator, **D** = docs or diff review.

**R1 Category-first creation** (maps to V1 "Add task action", AC-03, AC-04, AC-13; D-24 superseded)
- 1.1 The weekly screen has a single FAB showing only a plus icon, with contentDescription "Add task". (E)
- 1.2 The FAB opens a modal bottom sheet with six buttons in `Category.entries` order. Each button has an icon and a text label. (H for state, E for rendering)
- 1.3 Choosing X while viewing week W opens the new-task editor with `("", X, "", W)` and `hasUnsavedChanges == false`, and closes the sheet. Also tested with W ≠ current week. (H)
- 1.4 Dismissing the sheet by scrim, swipe or Back opens no editor, makes `createCalls == 0` and stores nothing. (H for state, E for gestures)
- 1.5 Each header has a plus icon button labelled "Add task to {Category}". It opens the editor with that category and W, and does not change that category's expansion. (H for state, E for touch)
- 1.6 No path opens a new-task editor without a category. (H/D: `startNewTask` requires a `Category`)

**R2 Compact editor** (AC-04, AC-05, AC-06, AC-11; D-11, D-12, D-21, D-23, D-25)
- 2.1 Category is a read-only exposed dropdown labelled "Category" that shows the current value. Its menu lists all six in order, and choosing one updates the field. (H for `selectCategory`, E for menu and screen-reader output)
- 2.2 The visual field order is title, category, notes, week. (E)
- 2.3 The week shows as one compact row (label, range, "Change"). Change reveals the week controls (shape depends on Q1). Their open state survives rotation and does not count as an unsaved change. (H, E)
- 2.4 With the keyboard open, in portrait and landscape, at 100% and 200% text, Save and Cancel stay visible and usable. (E)
- 2.5 Regressions: these existing behaviours stay unchanged and their tests stay green (H):
  - 200 / 10,000 code-point limits
  - multiline notes
  - rapid Save creates one task
  - Retry after a storage failure
  - a missing task cannot be retried
  - the discard prompt appears only when something changed
  - fields are read-only while saving

  On the emulator: rotating with the editor open keeps the fields, the week-control state and the discard dialog.

**R3 Collapsible categories** (P-02, D-15, AC-01, AC-07, AC-13)
- 3.1 All six headers always show, in catalog order, including in an empty week. (H via the row model, E)
- 3.2 Without a manual choice, a category with 0 tasks is collapsed and one with more than 0 is expanded. (H)
- 3.3 The header shows "completed/total" (for example "3/6"), also when collapsed. It is computed only from the latest repository emission, so with the completion call stalled by `changeGate` the count does not change. (H)
- 3.4 The header toggle exposes expanded/collapsed state and an action label. The spoken description includes the name and the count in words, for example "Work Tasks, 3 of 6 completed" or "no tasks". (H for strings, E for semantics)
- 3.5 A manual choice for (week, category) survives repository emissions (complete, reopen, create, edit), opening and closing the editor, leaving the week and coming back, and rotation. Each week keeps its own choices. (H; rotation by E)
- 3.6 A new ViewModel instance uses the defaults (H). A force-stop and relaunch on the emulator does too (E). The diff contains no `data/` or `schemas/` changes (D).
- 3.7 After a successful save into the viewed week, the destination category expands, even if it was manually collapsed, and the task scrolls into view. (H for expansion, reveal request and row index; E for what is visible)
- 3.8 After a save to another week, the "Saved to {range}." snackbar's Show switches to that week, expands the destination category and reveals the task. (H, E)
- 3.9 A collapsed category renders only its header. No category has a "No tasks" row. (H, E)

**R4 Validation feedback** (AC-04, AC-13)
- 4.1 Reproduction: Title is blank and scrolled offscreen while Notes is focused, then Save.
  - No repository call is made and the notes text is unchanged. (H)
  - A focus request targets TITLE. (H)
  - Title scrolls into view and takes focus. (E)
  - "Enter a title." shows under the field as an accessibility error. (E)
- 4.2 The first invalid field follows field order. Notes over the limit on its own focuses Notes. A repository rejection focuses the first rejected field. (H)
- 4.3 Every failed Save issues a fresh request (new ID), even for the same field. (H)
- 4.4 Title and notes errors carry `error(message)` semantics. (code review, E)

**R5 Week navigation** (AC-02, AC-13)
- 5.1 Previous and next are chevron icon buttons labelled "Previous week" and "Next week". "This week" stays, labelled "Go to current week". (E; the existing navigation tests are H)
- 5.2 Range strings are unchanged: "7 – 13 Dec 2026", "28 Sep – 4 Oct 2026", "28 Dec 2026 – 3 Jan 2027". (H)
- 5.3 At 200% text the range only breaks between the two dates, never inside "28 Dec 2026". The header grows instead of clipping, and no controls overlap. (E)
- 5.4 Checked in portrait, landscape, light, dark and 200% text. (E)

**Verification and delivery**
- New H tests cover every H item above. Existing tests change only where they encode the superseded general Add.
- `checkSharedSources`, `testAndroidHostTest` and `build` pass, with counts reported.
- The emulator walkthrough runs on emulator-5554 only, and its limitations are stated.
- These docs are updated: V1_SPEC, DECISIONS (D-24 marked superseded), ARCHITECTURE, README usage, IMPLEMENTATION_PLAN.
- Changes are committed and pushed to `feat/weekly-planner-ui`. PR #3's description is updated and it stays a draft.

## 4. Material questions

**Q1 – What should "Change" open in the editor?**
- **Recommendation:** an inline section under the week row with previous and next chevron buttons (one week per press, as today). The open flag lives in `TaskEditorState`.
- **Consequences:** smallest change, easy to test and survives rotation. Moving many weeks takes many taps.
- **Alternatives:**
  - A dialog with OK/Cancel. This adds a pending-week state and revert logic.
  - A Material DatePicker. This changes the product: you pick a date that maps to its week, with UTC-to-local conversion risks. Not recommended.

**Q2 – What does "reveal the task" mean?**
- **Recommendation:** scroll only. If the row is not already fully visible, scroll until it is, without hiding it under the FAB. No highlight and no forced focus.
- **Consequences:** TalkBack focus does not move to the task automatically.
- **Alternatives:**
  - Add a brief highlight. This adds animation code and is not testable.
  - Also move focus to the row. Accessibility-focus behaviour differs between Android versions.

**Q3 – Should this task add a Compose UI-test dependency?**
- **Recommendation:** no. Use host tests at the state level plus the emulator walkthrough, and record in PR #3 that focus, scrolling and semantics wiring are proven only manually.
- **Consequences:** a regression in that wiring would not fail CI.
- **Alternative:** add `ui-test` / `ui-test-junit4` / `ui-test-manifest` under Robolectric in `androidHostTest`. That means new dependencies and setup risk with AGP 9's KMP host tests, and no keyboard simulation. Better as a separate follow-up task if wanted.

**Q4 – What happens to categories you have not toggled when their contents change?**
- **Recommendation:** they follow the default rule against the current contents. A category that becomes populated expands, and one whose last task moves away collapses. Manual choices are never overridden except by the required expand-on-save.
- **Consequences:** no stale empty expanded sections.
- **Alternative:** freeze the defaults when the week first loads.

## Implementation choices (agent decisions, to record; not user-approved)

- **Expansion state.**
  - Held in the ViewModel as overrides only: `Map<WeekStart, Map<Category, Boolean>>`.
  - Lasts for the ViewModel's lifetime, so it survives the editor and rotation but resets on process death or a fresh launch. Matches D-25, with no database involvement.
  - `rememberSaveable` was rejected because it would restore expansion after process death while the selected week resets.
- **Sheet visibility.** The chooser's open/closed state lives in UI state, so it is testable and survives rotation.
- **One-time requests.** `pendingReveal: TaskId?` and `TaskEditorState.focusRequest(field, id)` are acknowledged by callbacks, following the existing pattern of message IDs plus `onMessageShown`. `SavedToWeek` gains `taskId` and `category`.
- **Expanding on save or Show** counts as a session-long manual choice.
- **Row model.** A pure function builds the LazyColumn rows (headers, plus tasks only for expanded groups) and finds a task's row index. It is shared by the screen and the tests.
- **Counts** are computed properties on `CategoryGroup`.
- **Non-null category.** `startNewTask(category: Category)` and `EditorFields.category` become non-null. The dropdown still shows a CATEGORY error if the repository rejects one.
- **Icons.**
  - About ten `ImageVector`s in a new `planner/PlannerIcons.kt`, using Material Symbols path data (Apache-2.0) with a source comment. No new dependency or plugin.
  - The dropdown arrow comes from `ExposedDropdownMenuDefaults.TrailingIcon`; this needs confirming at compile time.
  - Alternative: the `material-icons-core` dependency (version and publishing status not checked here).
- **Week header.**
  - Moves out of the `TopAppBar` into a header that can grow with the text.
  - Non-breaking spaces inside each date, for display only, so lines break only between the dates.
- **Empty states.**
  - Keep the single week-level "Nothing planned…" line. The prompt targets messages inside collapsed sections.
  - Empty categories can still be toggled, and expanding one shows nothing below the header.
- **Count announcements** are read when the header gets focus. No live region.
- **Save and Cancel** stay in the top bar, which is already above the keyboard. Labels stay on one line at 200%.
- **Decision log.** P-02 ("all six headings") becomes confirmed, because the prompt says "keep all six headers visible".

## 5. Ordered steps and file ownership (one implementer)

1. **Implementer: state and ViewModel.**
   - Files: `planner/PlannerUiState.kt`, `planner/WeeklyPlannerViewModel.kt`, `planner/TaskGrouping.kt` (counts), new `planner/PlannerRows.kt`.
   - Adds: chooser actions, toggle, expansion overrides, reveal and focus requests with their acknowledgements, the week-controls flag, the `SavedToWeek` payload, and the non-null category.
2. **Implementer: strings.** `planner/PlannerText.kt` (count, state and action labels; remove obsolete strings) and, if needed, the display variant in `planner/WeekLabels.kt`.
3. **Implementer: icons.** New `planner/PlannerIcons.kt`.
4. **Implementer: weekly screen.** `planner/WeeklyPlannerScreen.kt`, optionally plus a new `planner/CategoryChooserSheet.kt`. Covers the FAB, sheet, header (toggle, count, plus), the row-model list, the reveal effect and the week header.
5. **Implementer: editor.** `planner/TaskEditorScreen.kt`. Covers field order, the dropdown, the compact week row, bring-into-view and focus on errors, and error semantics.
6. **Implementer: wiring and broken tests.**
   - Wire `App.kt`.
   - Minimally update the tests that break, preserving their intent: `ptest/WeeklyPlannerEditorTest.kt`, `ptest/WeeklyPlannerWeekNavigationTest.kt`, the androidHostTest integration test.
   - Run `checkSharedSources` and the planner host tests.
7. **Test writer: new and extended tests.**
   - New: `ptest/WeeklyPlannerCreationTest.kt`, `ptest/WeeklyPlannerExpansionTest.kt` (defaults, counts, persistence, per-week, new ViewModel, reveal, Show), `ptest/WeeklyPlannerValidationFocusTest.kt`, `ptest/PlannerRowsTest.kt`.
   - Extend: `ptest/PlannerTextTest.kt`, and `ptest/WeekLabelsTest.kt` if the display variant exists.
   - Change `FakeTaskOperations.kt` only if necessary.
8. **Coordinator: verification.** Full build and the emulator walkthrough.
9. **Code reviewer, then implementer fixes.**
10. **Documenter.**
    - `docs\V1_SPEC.md`: weekly screen, editor, the D-24 line, and a note that AC-07 means visible when expanded. Optionally a new AC-14 for counts and expansion.
    - `docs\DECISIONS.md`: a new decision that supersedes D-24, decisions for the expansion state and the icon source, and P-02 moved to confirmed.
    - `docs\ARCHITECTURE.md`, `README.md:118`, `docs\IMPLEMENTATION_PLAN.md`.
11. **Coordinator: delivery.** Task record, commit, push, PR #3 description.

Steps 1→6 run in order. Step 7 follows because it touches the same test files. Docs could run alongside step 7 (separate files), but they should come after step 9 so they describe the final behaviour.

## 6. Verification, risks and rollback

**Automated checks** (from `apps\mobile`):
- `.\gradlew.bat :composeApp:checkSharedSources`
- `.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'` while iterating, then the full `testAndroidHostTest`
- `.\gradlew.bat build`

**Installing on the emulator only.** Use `.\gradlew.bat :androidApp:assembleDebug`, then `adb -s emulator-5554 install -r androidApp\build\outputs\apk\debug\androidApp-debug.apk`. Do not use `installDebug`: it installs on every connected device, including the personal phone, unless `ANDROID_SERIAL=emulator-5554` is set.

**Emulator walkthrough** (record the API level with `getprop ro.build.version.sdk`):
1. Empty week: six collapsed headers showing 0/0, no "No tasks" rows, FAB content-desc "Add task".
2. Open the sheet: order, icons and labels. Dismiss it by scrim, swipe and Back; nothing is created.
3. On next week, choose Shopping. Check the editor's category and week, the field order, the six dropdown items, and the Change controls.
4. With the keyboard open, check Save and Cancel in portrait and landscape.
5. Validation repro from R4.
6. Save into the viewed week: the category expands, the task is visible, and the count updates. Complete it and see 1/1.
7. Tap a header's plus: expansion does not change.
8. Manually collapse a category. Then open and close the editor, rotate, change week and come back, and complete a task in another category. It stays collapsed.
9. Save into another week and tap Show: correct week, category expanded, task visible.
10. Force-stop and relaunch: defaults are back and the data is still there.
11. Arrow navigation across the 28 Dec 2026 – 3 Jan 2027 boundary and a month boundary, then "This week".
12. Repeat the key screens in dark mode, at 200% text and in landscape:
    - `cmd uimode night yes`
    - `settings put system font_scale 2.0`
    - `user_rotation` with auto-rotate off

    Restore all of these settings afterwards.
13. Check accessibility with TalkBack if the image has it. Otherwise use a `uiautomator dump`, which shows content-desc but may not show state or error semantics; record that limitation.

**What state-only tests cannot prove:**
- actual scrolling or reveal position, input focus and keyboard behaviour
- how the sheet and dropdown render and respond to gestures
- what TalkBack announces (state, count and error semantics)
- wrapping and clipping at 200% text, landscape and dark rendering
- the keyboard covering Save or Cancel
- that the header plus is wired separately from the toggle
- that the framework keeps the ViewModel across rotation

**Risks:**
- Experimental Material APIs: `ModalBottomSheet` needs an opt-in, and the `ExposedDropdownMenuBox` anchor API may differ. Both fail at compile time if wrong.
- Reveal may race the repository emission; it waits until the content contains the task and is dropped if the week changes.
- Bring-into-view may race the keyboard animation.
- Hand-copied icon paths could be wrong, which only a visual check catches.
- The sheet's edge-to-edge insets need checking.
- Emulator system settings must be restored after the walkthrough.
- Reviewers should confirm that rewritten tests do not lose coverage.

**Rollback.** No data or schema changes, so rolling back means reverting the new commits on `feat/weekly-planner-ui` (on top of `4a2ddac`). No migration or data-loss concerns. PR #3 stays a draft throughout and no force-push is needed.

**Next action for the coordinator:** put Q1–Q4 to the user, then finalize the plan with their answers.
