Slice B2 is finished. Every check you listed passes and I didn't touch any frozen contract or storage code. The emulator tests compile but haven't been run, as you asked; they're yours for device acceptance.

## Checks
| Check | Result |
|---|---|
| Baseline `:composeApp:testAndroidHostTest` (before changes) | BUILD SUCCESSFUL; the log has no test count |
| Final `:composeApp:testAndroidHostTest` | BUILD SUCCESSFUL: 1557 tests, 0 failed, 0 skipped |
| `:composeApp:checkSharedSources` | It reported UP-TO-DATE, so I forced a rerun (`--rerun`): passed |
| `:androidApp:assembleDebug` | passed |
| `:composeApp:assembleAndroidDeviceTest` | passed |
| `./gradlew.bat build`, once, last | BUILD SUCCESSFUL, 156 tasks, lint included |

The only new warning is a deprecation on `rememberModalBottomSheetState` in the new template sheet; the existing week sheets get the same one.

## Changed files (all paths under `C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/`)

**App code** (in `composeApp/src/commonMain/kotlin/app/dayflow/` unless noted)
- `planner/PlannerUiState.kt`:
  - details state, the list-open request and the template-sheet state;
  - editor fields hold subtasks and weekdays;
  - the editor state gains More, title-focus, restored and trailing-row fields;
  - the old template and week-arrow state is removed.
- `planner/WeeklyPlannerViewModel.kt`:
  - details open, close and edit, with immediate ticks;
  - the editor week picker and the Repeat actions (Weekly schedule, weekday toggles);
  - subtask rows and the template sheet;
  - More, and opening it on a refused save;
  - `syncToday()` and the undated reminder-window check before save;
  - the draft write, flush, clear and restore logic;
  - reminder taps waiting for the restore and opening details.
- `planner/TaskEditorScreen.kt`: the restructure. It now takes a `TaskEditorActions` bundle, and includes:
  - title focus with the keyboard for new tasks, and no focus with the keyboard hidden for edits;
  - More with Week, Due date, Repeat (weekday chips), Reminder and a "Delete task" text button;
  - the week picker in editor mode, with "Use week" and Move to Inbox;
  - focus targets for Week, Weekdays and Reminder.
- `planner/ChecklistEditorSection.kt`: inline subtask rows emitted from one keyed loop, so a trailing row that becomes a subtask keeps its field and composition; Next moves to the next row; the template entry row; per-row errors.
- `planner/TaskDetailScreen.kt` (new): the details page, following the prototype.
- `planner/TemplatePickerSheet.kt` (new): the template sheet.
- `planner/WeekLabels.kt`: `describeRepeat`, `describeRepeatChoice` and `occurrenceDay` replace `describeRepeatRule`.
- `planner/PlannerText.kt`: new copy, old copy removed. Removed constants:
  - `DELETE_TASK_LABEL`, `MOVE_EARLIER_LABEL`, `MOVE_LATER_LABEL`, `tickLabel`;
  - the template, will-attach and first-due-date strings.
- `planner/CompactDueLabel.kt`: rows show "Scheduled Mon" for undated occurrences.
- `WeeklyPlannerScreen.kt`, `ReviewScreen.kt`, `HistoryScreen.kt` (all in `planner/`): the new label signature and the "Open" click label.
- `planner/EditorScope.kt`: the scope decision now compares the weekday schedule as well as the rule; stored content uses saved subtasks.
- `App.kt`:
  - new required `drafts` parameter, plus a `stopEffect: PlatformStopEffect` parameter;
  - draws the editor, then details, then the destination;
  - row taps call `openTask`;
  - reports the open list to the ViewModel and handles a restored draft's list-open request.
- `androidApp/src/main/kotlin/app/dayflow/MainActivity.kt`: passes `editorDraftStore` and calls `flushDraft()` on stop.

**Tests**
- New, in `commonTest/.../planner/`:
  - `WeeklyPlannerTaskDetailTest`: the details flow, title focus, save returning to details and the moved-week case.
  - `WeeklyPlannerEditorMoreTest`: More and validation focus, and the undated reminder window.
  - `WeeklyPlannerDraftTest`: draft races and restore on virtual time (AC-TF23a–c), and reminder-tap routing.
  - `EditorWeekSteps.kt`: test helpers that move the editor week through the real picker.
- `WeeklyPlannerEditorWeekControlsTest` is replaced by `WeeklyPlannerEditorWeekPickerTest`. The worktree shows a delete plus a new file because I unstaged the `git mv` to leave the index alone.
- `WeeklyPlannerChecklistEditorTest` is rewritten for inline rows, the template copy, retained checks and ticks on the details page.
- Updated: the Lists, OpenTask, Inbox, Recurrence, Editor, Deletion, WeekHeaderLabels, EditorScope, CompactDueLabel and PlannerText tests, plus `WorkedExampleIntegrationTest`. The other ViewModel tests only gained `FakeEditorDraftStore()`.
- Device tests: `AcceptanceSupport` passes a draft store and gains `openEditorFromRow` and `expandMore`; the Retry and MondayFirstDatePicker acceptance tests go through details and More.

## Expectations that changed (old → new, why)
- **Row tap, Lists "Open task", reminder tap:** editor → details page (AC-TF13, D-64).
- **Reminder tap over an editor:**
  - a clean editor on another task was replaced by that task's editor; now it closes and the details page opens;
  - a restored editor now asks "Discard changes?" even with no edits.
- **Repeat:**
  - choosing a repeat no longer opens a first-date picker or takes the week from the due date;
  - Save now refuses a repeat with no week (RepeatNeedsWeek) and focuses Week;
  - Clear due date works while a repeat is set (D-67).
- **Week:** the inline arrows, `showWeekControls` and `isWeekControlsOpen` are gone; the week picker replaces them (AC-TF6).
- **Repeat text:** `describeRepeatRule` "Repeats every Saturday" → the help line "Repeats every Saturday." (prototype copy).
- **Checklist:** the add field, Will attach list, rename/remove and "Add from template" for existing tasks → inline rows; templates are offered only for new tasks (AC-TF18). Ticks happen only on the details page.
- **Failed-tick message:** it now clears when the details page closes, instead of when the editor closes.
- **Delete:** the icon with a content description → a "Delete task" text button inside More.

## Deviations from the plan or prototype (each is my implementation default, for review)
1. Once per week with a deadline reads "Weekly · Fri" on the details page; the prototype says "Once per week".
2. Editor rows have no checkbox. A checked stored subtask shows a check icon; ticking happens on the details page.
3. A refused Save opens More if any error is inside More, not only the focused one. Focus still goes to the first error in form order.
4. Template copies get new IDs but keep their source list and item IDs, as the old template attach did.
5. A details page is marked "no longer exists" only when a save returns TaskNotFound. A reminder tap now closes any open details page, and its tick-failure message, before opening the new one.
6. Subtask ticks stay enabled on a completed task; storage decides whether it reopens.
7. The template sheet's dropdown has no "None" entry; Cancel adds nothing.
8. `startEditing` (open the editor directly) is kept for tests but no longer wired to the UI.

## Manual device items
- **IME composition:** type into the trailing "Add subtask" row (including a multi-character composition in Gboard) and check the field, caret and composition carry on while the new empty row appears; Next and Enter move between rows.
- **Keyboard:**
  - Title is focused with the keyboard open after the add button and a category, after a category's plus, and on a restored new-task draft;
  - Edit task opens with nothing focused and the keyboard closed;
  - the Cancel/Save row stays above the keyboard;
  - a refused save opens More and focuses Week, Weekdays, Due date or Reminder.
- **Draft restore:** check the draft and its return context come back after `am kill` in the background and after force-stop, for:
  - Weekly, Inbox and History;
  - from the details page;
  - from a list's detail (the list reopens; a deleted list falls back to the Lists overview).
- **Reminder tap:** with no editor; over a dirty editor; over a restored editor; and while the app is starting (it should open once the draft is restored).
- **TalkBack:** weekday chips announce the full day and their selected state; More announces Expanded or Collapsed.

The coordinator's `docs/tasks/...` changes in the worktree are not mine; I left them alone.
