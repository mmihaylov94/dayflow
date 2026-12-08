# Implementer brief (D014): slice B2, task details, editor, subtasks, draft, recurrence UI

Task `docs/tasks/2026-12-07-task-flows`. Worktree `C:/Users/mmiha/Programming/dayflow-task-flows`, branch `feat/2026-12-07-task-flows`. A1 (storage) and B1 (navigation) are already joined on it. App in `apps/mobile`; source paths below are relative to `apps/mobile/composeApp/src/` unless stated. Do not commit, push or switch branches. You are the only agent writing code and running Gradle in this worktree. Read `AGENTS.md` and `docs/DESIGN.md` ("Current design reference").

## Target
- **Design:** `docs/task-flow-prototype.html` (phone canvas only). Screenshots of my walk at 412 px are in `evidence/prototype/en-US/*.png` and notes in `evidence/001-prototype-walk.md`. Open the screenshots for details, the editor, More, subtasks, the template sheet, the Repeat field and the weekday chips, and match them in native Compose with the existing theme.
- **Plan, read in this order (later wins):**
  1. Revision 001, sections 2–4 and 6: `agents/002-planner-result.md`.
  2. Revision 002: `agents/003-planner-result.md`.
  3. Revision 003: `agents/005-planner-result.md`, sections A, D, E, G and H.
- **Owner answers:** `questions/001.md`. Drafts must survive process kill and force-stop.
- **What landed before you:**
  - Slice 0 contracts: `agents/007-implementer-a-result.md`, frozen per `decisions/002-f0-contract-freeze.md`.
  - A1 storage: `agents/011-implementer-a-result.md` plus its deviation fix; dispositions in `decisions/003-a1-deviation-dispositions.md`. Read its "Notes for B2" section: draft store access, rejections, undated reminder pre-check, week shift on save.
  - B1 navigation, picker and Profile: `agents/010-implementer-b-result.md`. Read its "Notes for B2" section on reusing `WeekPickerDialog` in editor mode with "Use week".
  - Do not change the frozen contracts. If you need a change, stop and report it.

## Scope: row "B2" of revision 003 section G
1. **Task details** (new `TaskDetailScreen.kt`, `TaskDetailState`):
   - Opens on a row tap from Weekly, the due overview, Inbox and History.
   - Compact, with notes or actionable subtasks and progress. A subtask tick persists immediately (AC-TF15, AC-TF24, AC-TF25).
   - Edit task opens the editor with no focus and the keyboard closed. Save returns to the updated details, including AC-TF15a relocation. Back returns to the origin and week.
   - Repeat description (AC-TF27b `describeRepeat(schedule, deadline?)`, replacing `describeRepeatRule`) and "This occurrence: Mon" per `prototype/en-US/18`.
2. **Editor restructure** (`TaskEditorScreen.kt`):
   - Compact Back-and-title header.
   - Pinned full-width Cancel/Save row that stays visible with the keyboard open (IME insets).
   - Title, Category and Notes/Subtasks always visible. More is collapsed by default and holds Week (opens `WeekPickerDialog` in editor mode with "Use week" and Move to Inbox when allowed), Due date, Repeat and Reminder, plus Delete for an existing task.
   - On a validation failure inside More, expand it, then bring the control into view and focus it (AC-TF16, AC-TF17, validation order in AC-TF17).
   - Replace the slice 0 placeholders in `PlannerText` and the `TaskEditorScreen` focus mapping for WEEK, WEEKDAYS and REMINDER.
   - Call `syncToday()` before saving.
3. **Subtasks** (`ChecklistEditorSection.kt` rewritten as inline rows, new `TemplatePickerSheet.kt`):
   - Compact inline inputs with exactly one trailing empty row and no plus button. The first nonblank input appends the next empty row without moving the caret or disrupting IME composition: use stable keys and do not recreate the focused field's state. Enter/Next advances focus.
   - Only new tasks offer the template picker (all or selected items, copied with new ids). Existing tasks show rows directly, with no picker and no "Will attach".
   - Save keeps retained IDs and checked states. Cancel leaves the saved task intact.
   - Keep the Notes↔Subtasks mode-switch confirmation (AC-TF18–22) and the completion notices I3/I5 (AC-TF26).
4. **Repeat UI:**
   - None / Daily / Weekly. Weekly offers "Once per week" or "Choose days" with weekday chips that expose toggleable state and the weekday name (AC-TF27a).
   - A repeat needs a week. The deadline is optional.
   - Produce `NoWeekdays` from editor state before building a `RepeatSchedule`.
   - Pre-check the undated reminder window per A1's notes.
   - Remove the `RepeatStart` date picker if the plan says so. Keep the This occurrence / This and following scope prompt.
   - "Saved to {range}" with Show when the save relocated the task (use the returned task's week).
   - Rows show "Scheduled Mon" for undated weekday occurrences (`CompactDueLabel.kt`, `PlannerRows.kt`). Undated rows stay out of the due overview.
5. **Draft lifecycle** (revision 003 section D, all six points):
   - One debounced `draftJob` (400 ms) through `EditorDraftStore`, with `flushDraft()`.
   - Save, discard and clear cancel and join first.
   - `newTaskId` is stored in the draft and used for create. Drop the draft on restore when that ID exists or the target is gone.
   - Restore with return-context fallbacks. Confirm or add the Lists open-list action for `lists` / `list_detail`.
   - `draftReady` gates reminder taps. Reminder taps open details, with "Discard changes?" over a dirty editor.
   - Keyboard rules (point 6).
6. **Wiring:**
   - `App.kt` takes the draft store as a parameter.
   - `androidApp` `MainActivity.kt` passes `(application as DayflowApplication).editorDraftStore` and calls `flushDraft()` on lifecycle ON_STOP.
   - Title focus with the keyboard open after FAB → category, after a category's plus, and on a restored new-task draft.

## Ownership
- **Yours:**
  - `planner/` (all screens, state, ViewModel, text, labels), `lists/` only for the open-list action, `App.kt`, `androidApp/` (`MainActivity.kt`).
  - Planner and lists tests in `commonTest`/`androidHostTest`, device tests in `androidDeviceTest/.../acceptance/`, and `commonTest/.../testing/` fixtures except the storage fakes' semantics.
  - You may use `FakeEditorDraftStore` and `FakeTaskOperations` as they are.
- **Not yours:** `task/`, `data/`, `androidMain/.../data/`, `DayflowApplication.kt`, `schemas/`. If storage behaviour blocks you, report it rather than changing it.
- List every intentionally changed existing test expectation with old → new and the reason. Plan section 6 names the tests expected to change: ChecklistEditor, EditorWeekControls, Recurrence, OpenTask, Editor, ValidationFocus, EditorValidationAcceptance and others. Never weaken an assertion to pass.

## Tests you add
Focused host tests for the details flow, editor More and validation focus, inline subtask rows, template copy, and draft races and restore with a test dispatcher (AC-TF23a–c), plus reminder-tap routing. A separate test writer fills gaps afterwards, so cover the core logic and do not chase exhaustiveness.

## Checks (`apps/mobile`)
1. **First**, before you edit anything, run `./gradlew.bat :composeApp:testAndroidHostTest` on the joined snapshot and report the baseline result.
2. At the end:
   - `./gradlew.bat :composeApp:testAndroidHostTest`
   - `./gradlew.bat :composeApp:checkSharedSources`
   - `./gradlew.bat :androidApp:assembleDebug`
   - `./gradlew.bat :composeApp:assembleAndroidDeviceTest`
   - `./gradlew.bat build` once, last.

Do not run device tests on the emulator; I do device acceptance. Report exact commands, exit status and failures. Everything must pass before you return. If you approach your turn limit, stop at a compiling state and report precisely what remains.

## Return
- Changed files with a reason each.
- The changed-expectation list.
- Check results (baseline and final).
- Deviations from the plan or the prototype, with the reason for each.
- Anything I must exercise manually on the device: IME composition, keyboard, draft restore after `am kill` and force-stop, reminder tap.
