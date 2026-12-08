# Plan revision 001 (draft): task-flows

Task: `docs/tasks/2026-12-07-task-flows`, branch `feat/2026-12-07-task-flows`, repository root `C:/Users/mmiha/Programming/dayflow-task-flows`, app `apps/mobile`. All paths below are relative to `apps/mobile/composeApp/src/` unless stated otherwise. File and line citations come from reading the worktree on 2026-12-07. Anything marked **Assumption** was not checked in code; the critic or implementers should confirm it.

---

## 1. Goal and exclusions

**Goal.** Make the native Compose app match the approved task flows in `docs/DESIGN.md` → "Current design reference" and the phone canvas of `docs/task-flow-prototype.html`. That covers nine flows: weekly navigation, the week picker, navigation and Profile, task entry and details, the editor, subtasks and templates, completion, recurrence, and existing planner behaviour. Behaviour that already works stays, along with data integrity across a schema migration.

**Excluded:**
- The app stays offline: no networking, accounts, sign-in or sync. Log out, Categories and Profile settings are visible but disabled.
- No Today screen or daily planning, no category management, no list sharing, prices, budgeting, pantry or automatic shopping schedules.
- Spoken TalkBack stays deferred. Semantics are still implemented and checked through the semantics tree.
- Prototype-only parts are not implemented: the desktop rail, device frame, sample data, storage simulation, reset button and simulated permissions. The prototype's display name is preview data.
- Dates other than week ranges keep today's fixed English formats: due labels, editor dates and history headings (`WeekLabels.kt:65-91`). Only week ranges, the picker's month title and the picker's weekday headings become locale-aware (see Q3).
- No new Gradle dependency is planned, in particular no kotlinx-serialization.

---

## 2. Flow-by-flow gap table

| # | Flow | Current app (cite) | What changes | What must be kept |
|---|---|---|---|---|
| 1 | Weekly navigation | `WeeklyPlannerScreen.kt:243-283`: the header row holds the Profile button (267), the chevrons and the range. `WeekRange` (292-341): on the current week it is a plain heading; on other weeks it is a pill with a Today icon (328-330) that **returns to the current week** (302-313). The relative label exists (`WeekLabels.kt:36-47`, shown at 332-339). Ranges are fixed English, day-month (`WeekLabels.kt:22-33,108-117`). | Remove the Profile button from the header. On **every** week the range and caption form one fully rounded button (CircleShape ripple, like the chevrons) that opens the week picker (Browse). Remove the Today icon and the return-to-current action. New accessible name: "{range}[, {relative}], choose week", with dialog semantics. Ranges use the locale formatter everywhere (section 5). | Previous/next step one week. Caption only for −1/0/+1. Header pinned and edge to edge. Wrapping only between whole dates. `relativeWeek` logic. |
| 2 | Week picker | No month calendar. `WeekChooserSheet.kt:34-62` (title, This/Next week chips, arrows, confirm) serves Inbox Schedule, Review "Move N to…" and list scheduling. The editor's Week field uses inline prev/next controls (`WeeklyPlannerViewModel.kt:739-765`, `TaskEditorScreen.kt:425-435`, `isWeekControlsOpen`). | New shared `WeekPickerDialog` (Monday-first month grid, "Wk" column of ISO week numbers, each Mon–Sun row one selectable target, adjacent-month days muted). It shows the selected-week line, month arrows, This week / Next week, then Cancel plus **Show week** (Browse) or **Use week** (Editor). The Editor variant adds **Move to Inbox** when `canMoveToInbox` (`PlannerUiState.kt:468`). It opens on the viewed or assigned week (the current week for an Inbox task). Cancel, Back or scrim keeps the original. The editor's inline week arrows and `showWeekControls` are removed. | `WeekChooserSheet` stays unchanged in behaviour for Inbox Schedule, Review Move and list scheduling (only its range text becomes locale-aware). Deadline conflict dialogs after a move. |
| 3 | Navigation and Profile | `BottomBar.kt:17-50`: Inbox, Weekly and a **disabled "Unavailable"** third item. `ProfileMenu.kt:20-41` is a dropdown with Lists, History, Review, and Categories and Profile settings disabled. `PlannerTab` holds Week and Inbox only (`PlannerUiState.kt:128-131`). `navigateBack` sends Review, History and Lists back to the tab (`WeeklyPlannerViewModel.kt:194-206`). The viewed week is kept across tabs (AC-79). | The third bar item becomes **Profile** (enabled). New `PlannerTab.Profile` and `PlannerDestination.Profile`. New `ProfileScreen`: Back plus "Profile" toolbar, the bottom bar, no FAB. Top card has an avatar and display name (local fallback, Q1). Compact rounded **outlined** rows with leading icons: Lists, Completion history, Review unfinished tasks (enabled, chevron); Categories and Profile settings (disabled visually and semantically). **Log out** is pinned at the bottom, disabled. Back from Lists, History or Review returns to **Profile** (prototype `closePage`). Back from Profile returns to the last tab. `ProfileMenuButton` and the menu state (`isProfileMenuOpen`, `openProfileMenu`, `dismissProfileMenu`) are deleted. | Inbox and Weekly tab behaviour. The viewed week survives Profile, Lists, History and Review. Inbox Back goes to Weekly. Lists ViewModel reset on leaving Lists (`App.kt:114-116`). Offline. |
| 4 | Task entry and details | The global FAB opens `CategoryChooserSheet` (`WeeklyPlannerViewModel.kt:533-547`). A category's plus goes straight to `startNewTask` (568-572): the viewed week on Weekly, null on Inbox. **Already correct; keep.** The category order is enum declaration order (`Category.kt:9-16`: Work, PD, Events, Shopping, Random, Fitness), used by `CategoryChooserSheet.kt:54`, `TaskEditorScreen.kt:737` and `TaskGrouping.kt:12`. A row tap opens the **editor** (`startEditing` 579-582). There is no details page. **Assumption:** the new editor does not force the keyboard open today. | Reorder the enum: Work Tasks, Personal Development, Fitness, Events, Shopping, Random. IDs are unchanged and ordinals are never persisted. After choosing a category, Title gets focus and `LocalSoftwareKeyboardController.show()` opens the keyboard. New **TaskDetail** layer (`detail: TaskDetailState?` with origin) opened by a row tap from Weekly, the due overview, Inbox, History, Lists "Open task" and reminder taps (Assumption: reminder taps open details, not the editor). Details shows the category, title, "{range} · Due {date}" or "Inbox", the recurrence line ("Weekly · Mon, Wed, Fri · This occurrence: Mon"), the reminder line, and either notes or "Subtasks n of m" with a meter and tappable items. A tick persists immediately through `setChecklistItemChecked`. A full-width bottom **Edit task** opens the editor with no focused field and the keyboard closed. Saving from details returns to the updated details. Back returns to the origin and its week. | Category-first creation. Inbox creation has no week. Retry on a failed tick (`PlannerMessage.ChecklistTickFailed`). Swipes and the checkbox on rows (the checkbox still toggles completion; only the body opens details). |
| 5 | Task editor | `CompactTopBar` with Back and title already exists (`TaskEditorScreen.kt:258-276,565`). `EditorActions` is a pinned bottom bar (277-285). **All** fields are visible: Week, Due, Repeat, Reminder and Delete (425-482). The focus effect scrolls to the invalid field (213-240). | Add a **More** toggle, collapsed by default, holding Week, Due date, Repeat (with the Weekly schedule) and Reminder, plus "Delete task" (text button, error colour) for existing tasks. Only Title, Category and Notes/Subtasks show by default. Cancel and Save become a full-width pinned row that stays above the IME. When validation fails inside More, set `moreExpanded = true` first, then run the existing focus and bring-into-view request. New `TaskInputField` values: `WEEK`, `WEEKDAYS`, `REMINDER`. | The short-editor handling (`isShort`), retry banners, the discard confirmation (`requestCloseEditor` 995-1003), the scope dialogs, the date and time pickers, reminder notices and permission flow, the grandfathered deadline notice. |
| 6 | Subtasks and templates | `ChecklistEditorSection.kt:106-264`: the stored items carry an in-editor tick, a rename field and Remove. There are "Add from template" (164-175), a Template dropdown with Select all and Clear (177-203), one-off items, an "Add item" field with a trailing **plus** (222-251) and "**Will attach (N)**" (253-260). `EditorFields.checklist/template/oneOffItems/willAttach` (`PlannerUiState.kt:235-251`). U-2 confirmation when switching modes (`contentRemovalPrompt`, VM 1650-1658). The repository's `saveChecklist` keeps the ID and tick of retained items (`TaskRepository.kt:899-911`). | Replace the section with compact inline `subInput` rows plus **one trailing empty row**, no plus button, no Remove icon (clearing a row removes it on Save). On the first nonblank character in the trailing row, a new empty row is appended (a pre-generated id, rows keyed by id) without moving the caret or recomposing the active field's state. ImeAction.Next moves focus to the next row; the last row's Next goes to the new trailing row. **Create only:** a "Use a checklist template" button opens a sheet listing templates, then the chosen template's items, all preselected, with Select all/Clear and "Use N items". The chosen items are **copied** into rows with new ids, and the user can keep adding rows. **Edit:** the rows show directly. No template picker, no "From template", no "Add from template", no "Will attach", no ticks in the editor (ticks live in details). Keep the I3 and I5 notices (prototype copy). The draft autosaves (section 4). EditorFields becomes `subtasks: List<ChecklistDraftItem>`, and `template`, `oneOffItems`, `newItemText` and `willAttach` go. | Save commits trimmed nonblank rows in order. Retained IDs keep their tick and flag (repository unchanged). Cancel or discard never writes the task. The U-2 confirmation before discarding Notes or Subtasks. The checklist load-failure row blocks Save. |
| 7 | Completion | `planTick`, `planCompletion` and `planReopen` (`TaskChecklist.kt:94-120`) already flag the item that completed the task (`checkedByCompletion = completes`, line 114), so reopening unticks it. Manual completion ticks outstanding items (I4). `setChecklistItemChecked` completes and reopens through `TaskCompletionWriter` (`TaskRepository.kt:511-529`). Saving rows never completes; adding an item reopens (`saveChecklist` 909). History and list links follow completion, and the reminder is cancelled (`ChecklistCompletionReminderTest` exists). | **No logic change.** The tick entry point moves from the editor to details, and details shows "Task completed" when done. | Everything listed in the left column. Add regression tests through the new details entry point. |
| 8 | Recurrence | `RepeatRule` is DAILY or WEEKLY (`Task.kt:35-44`). The grid is `anchor + n·step` (`Recurrence.kt:21-55`). A repeat **needs a due date**, which becomes the anchor (`TaskRepository.kt:1051-1054`, 258-260; `TaskDraft` precondition `Task.kt:116-118`). The editor forces a date picker for a repeat (`selectRepeat` VM 806-817, `DatePickerPurpose.RepeatStart`) and refuses to clear the deadline (VM 800). Generated rows take `dueDate = occurrence date` (`occurrenceRow` 1017-1031). Identity is the unique index `(series_id, occurrence_date)`. Split, stop and restart logic is in `editStored`, `split`, `restart`, `clearChainFrom` and `adoptFromChain` (571-835). Stop already keeps earlier rows (`updateUntil(date)`, `deleteUnfinishedAfter(date)`, 605-615). | Add **Weekly → Once per week / Choose days** (new rule `weekdays` with a weekday set). A repeat needs a **week**, and the deadline is optional. Generated rows get `due = clamp(occurrence + dueOffset, occurrence's week)` or null. The reminder template is based on the deadline when there is one, otherwise on the occurrence date. Remove `RepeatStart` and the date-picker detour. Allow clearing the deadline on a repeat. Validation adds: repeat needs a week, and at least one weekday. The grid functions become schedule-aware. The split anchor rule (`split` line 658) is rewritten for undated and weekday schedules (section 4). | This occurrence / This and following. Stop or split on Friday keeps Monday and Wednesday, finished or not. Completed history is never relinked out of range (`adoptFromChain`). High-water mark and catch-up floor. No duplicates on revisit, restart or re-enable. Independent checklist copies per occurrence (`insertOccurrence` 787-812). Reminder reconciliation in androidMain. |
| 9 | Existing planner behaviour | Due overview with Show all N / Show fewer and no repeated subtitle. Overdue. Compact trailing weekday labels (D-56). Week-bounded deadlines. Monday-first date pickers (`CalendarLocale.kt`). Swipes, confirmations, Retry, Show. Inbox scheduling and conflicts. Grouped History. List link and import. | Only knock-on changes: range text, category order, details as the open action. | All of it. Covered by the regression ACs below. |

---

## 3. Acceptance criteria

Test type: **H** = host test (commonTest or androidHostTest via `android-host-tests`), **D** = device test (androidDeviceTest harness), **M** = manual device acceptance with screenshot evidence.

**Weekly navigation and ranges**
1. AC-TF1 (H, M): On every week the header range and caption are one button that opens the Browse picker. The previous and next chevrons step exactly one week. No calendar icon or Profile button is in the header.
2. AC-TF2 (H): The caption reads "Current week", "Next week" or "Previous week" only for 0/+1/−1, including across 2026→2027. The accessible name is "{spoken range}[, {caption}], choose week".
3. AC-TF3 (H, androidHostTest with Robolectric, Locale.US and Locale.UK): The Android range formatter returns en-US "Dec 7–13, 2026" and en-GB "7–13 Dec 2026", with whitespace around the dash normalised per Q3. Cross-month weeks give en-US "Sep 28 – Oct 4, 2026" and en-GB "28 Sep – 4 Oct 2026". Cross-year weeks give en-US "Dec 28, 2026 – Jan 3, 2027" and en-GB "28 Dec 2026 – 3 Jan 2027". The display variant only breaks around the dash.
4. AC-TF4 (M, API 26 and 36): Header, editor Week field, Review headings, chooser sheet and snackbars ("Saved to…", "Moved…") show the locale range under en-US and en-GB, matching evidence `prototype/en-US/01` and `en-GB/01`.

**Week picker**
5. AC-TF5 (H): The ISO week number of every row is correct. For December 2026 the rows are weeks 49–53. Week 53 (Mon 28 Dec 2026–Sun 3 Jan 2027) shows 1–3 Jan muted. January 2027 starts with the week-53 row, then week 1 from 4 Jan. Next week from week 53 is 2027-01-04. 2020 (53 weeks) and 2021 (52) are also correct.
6. AC-TF6 (H): The picker opens on the viewed week (Browse) or the assigned week (Editor; the current week for an Inbox task). Month arrows change only the displayed month. This week / Next week select. Tapping any day of a row selects that row's Monday, including adjacent-month days. Show week navigates the planner. Use week updates only the draft. Cancel or Back keeps the original week in both modes.
7. AC-TF7 (D): Each row is a single semantic node with role Button, selected state and a name containing the week number and range. The muted dates are not separate targets.
8. AC-TF8 (H): The Editor picker offers Move to Inbox only when `canMoveToInbox`. Inbox Schedule, Review Move and list scheduling still use `WeekChooserSheet` with the arrows. Their existing tests pass unchanged apart from range text.

**Navigation and Profile**
9. AC-TF9 (H): The bottom bar order is Inbox, Weekly, Profile, all enabled. Profile is a destination with the bar and no FAB. The selected week is unchanged after Weekly → Profile → Lists → Back → Back → Weekly, and likewise for History and Review.
10. AC-TF10 (H): Back from Lists, History or Review returns to Profile. Back from Profile returns to the last tab. Inbox Back goes to Weekly.
11. AC-TF11 (D, M): The Profile page shows the avatar and display name (Q1 fallback). Lists, Completion history and Review rows are enabled with chevrons. Categories, Profile settings and Log out have `disabled()` semantics, no click action and dimmed colour. Log out sits at the bottom. No network permission is added (manifest diff).

**Task entry and details**
12. AC-TF12 (H): The category order is Work Tasks, Personal Development, Fitness, Events, Shopping, Random in the Weekly groups, `CategoryChooserSheet` and the editor dropdown. `Category.fromId` round-trips all six stored IDs unchanged.
13. AC-TF13 (H): The FAB opens the category chooser. A category's plus opens the editor directly with that category. Weekly creation defaults to the viewed week; Inbox creation has a null week.
14. AC-TF14 (M, plus a D focus assertion): After category selection, Title is focused and the keyboard is visible. Edit task from details opens with no focused node and the keyboard hidden.
15. AC-TF15 (H): Tapping a row opens details from Weekly, the due overview, Inbox and History. Details shows notes, or subtasks with progress. Ticking a subtask there persists immediately (a repository read shows it). Saving from details returns to the updated details. Back returns to the origin destination and week.

**Editor**
16. AC-TF16 (H, M): A new or edit editor shows Title, Category and Notes/Subtasks, plus More collapsed. Expanding More shows Week, Due date, Repeat and Reminder, plus Delete for an existing task. Cancel and Save are one full-width pinned row and stay visible with the keyboard open (screenshot at 412 dp and 360 dp).
17. AC-TF17 (H, D): A Save that fails on week, weekdays, due date or reminder while More is collapsed expands More and issues a focus request for that control. Validation order: title, category, repeat needs a week, at least one weekday, deadline within the week, reminder in the future, reminder window.

**Subtasks, templates and draft**
18. AC-TF18 (H): A new task in Subtasks mode offers "Use a checklist template". Choosing all or some items and confirming appends copies with new ids. Further rows can be typed. Editing or deleting the template afterwards does not change the task's saved items.
19. AC-TF19 (H): Editing an existing subtask task shows its rows with no template control, no "Will attach" and no plus button.
20. AC-TF20 (D, M): Typing the first character into the trailing empty row appends exactly one new empty row. Focus and caret stay in the typed row, and Gboard composition, including an uncommitted word, is not interrupted. Enter/Next moves to the following row.
21. AC-TF21 (H): Save stores the trimmed nonblank rows in order. Retained IDs keep their `checkedAt` and `checkedByCompletion`. A cleared row is deleted. Cancel or discard leaves the stored task and items byte-identical.
22. AC-TF22 (H): Switching Notes↔Subtasks keeps both drafts. Saving with content in the hidden mode asks "Remove the notes?" or "Remove the checklist?" first.
23. AC-TF23 (H with a fake store; M on device): Draft recovery. Typing autosaves the editor draft (debounced, flushed on app stop). After process death (`adb shell am kill` while backgrounded, and also force-stop, see Q2), relaunch reopens the editor with the same fields, rows, More state, target task and origin and viewed week. A draft for a task deleted meanwhile is dropped. Save or discard clears the draft.

**Completion**
24. AC-TF24 (H): Ticking the last unchecked subtask in details completes the task. History lists it, the linked List item is checked, and the reminder candidate disappears. Unticking any item reopens it.
25. AC-TF25 (H): Manual completion ticks the outstanding items, flagged. Manual reopen unticks exactly the flagged items. When the last item's tick completed the task, manual reopen makes that last item unchecked and actionable again while the earlier user ticks stay.
26. AC-TF26 (H): Removing rows so that every remaining row is checked never completes the task (the I3 notice shows). Adding an unchecked row to a completed task and saving reopens it (the I5 notice shows before Save).

**Recurrence**
27. AC-TF27 (H): A repeat without a week is rejected (`WEEK`). Weekly → Choose days with no days is rejected (`WEEKDAYS`). A repeat with no deadline saves.
28. AC-TF28 (H, M): The undated Mon/Wed/Fri task assigned to the week of 7 Dec 2026 produces exactly three rows (Mon 7, Wed 9, Fri 11), each with `due_date` null and distinct `occurrence_date`. Each completes independently with its own checklist copy. None appears in the due overview or Overdue. The rows show "Scheduled Mon/Wed/Fri" and details shows "Weekly · Mon, Wed, Fri · This occurrence: Mon" (matching `prototype/en-US/18`).
29. AC-TF29 (H): Revisiting the week, calling `prepareOccurrences` again, recreating the repository (restart) and browsing two weeks ahead adds exactly three rows per week and never duplicates.
30. AC-TF30 (H): **Friday "This and following" change.** With Mon/Wed/Fri, Monday completed and Wednesday unfinished, editing Friday to Tue/Thu (or to a new title) with This and following leaves Monday (completed) and Wednesday (unfinished) unchanged in the old series. The old series ends Thursday. The new piece begins at Friday's chain position, with no duplicate Friday row. Stopping the series on Friday (Repeat None, This and following) also keeps Monday and Wednesday, and Friday stays as the last occurrence.
31. AC-TF31 (H): This occurrence edits change only that row. A rule change offers only This and following (existing `FOLLOWING_ONLY`).
32. AC-TF32 (H): Re-enabling the repeat on a stopped occurrence does not relink completed history before its chain position and does not duplicate rows (extends `TaskSeriesChainTest`).
33. AC-TF33 (H): Once per week, dated: rows fall 7 days apart with the deadline on the anchor weekday, identical to v6 WEEKLY behaviour. Once per week, undated: one undated row per week. Daily, undated: seven undated rows per assigned week (subject to Q4). Dated weekday schedules clamp the deadline inside each occurrence's week.
34. AC-TF34 (H): Reminder timing. A dated series keeps the reminder offset from the deadline, within ±6 days. An undated series with an explicit reminder gives each occurrence the same offset from its occurrence date, within ±6 days, and the reminder reconciler schedules them (`ReminderReconcilerTest` extended).

**Migration**
35. AC-TF35 (H, androidHostTest `TaskMigrationV7Test`): A v6 database migrates to v7 with every row and column of `tasks`, `task_series`, `task_checklist_items`, `series_checklist_items`, `lists` and `list_items` preserved. Its contents are a notes task, a checklist task with user and completion ticks, an Inbox task, a daily and a weekly series with a reminder template, a split chain, a stopped series with completed history, and a list-linked task. Every series gets `due_offset_days = 0` and `weekdays = NULL`. The draft tables are empty. Generation after migration yields the same dates, deadlines and reminders as v6 would. The full 1→7 chain also validates against the exported schemas.

**Existing behaviour (regression)**
36. AC-TF36 (H, existing suites pass): due overview (Show all N / Show fewer, no subtitle), Overdue, compact weekday labels, week-bounded deadlines and grandfathering, Monday-first date pickers, swipes, delete confirmations, Retry, Show feedback, Inbox scheduling, single and bulk deadline conflicts with reminder shifts, grouped History, linked List completion, selective task import.
37. AC-TF37 (M): The flows above are checked through their normal entry points on a device (see the section 7 list).

---

## 4. Data model and migration: schema v7

Answers to the brief's model questions:

| Need | Schema change? | Decision |
|---|---|---|
| Weekly → Choose days (several weekdays per week) | **Yes** | `task_series.weekdays TEXT NULL`: ascending ISO day numbers joined by commas, e.g. `"1,3,5"`. These are standard numbers, not enum ordinals. Set only for the new rule. New `RepeatRule.WEEKDAYS("weekdays")`. `"weekly"` now means Once per week, and v6 weekly series keep their meaning exactly. |
| Undated repeats, occurrence identity separate from the deadline | **Yes (series only)** | `task_series.due_offset_days INTEGER NULL`: a generated occurrence's deadline is `occurrence_date + offset`, clamped to that occurrence's Mon–Sun week (prototype `ensureWeek`). **NULL means undated.** `tasks` is unchanged: `occurrence_date` stays the identity (unique `(series_id, occurrence_date)`), and `due_date` was already nullable. |
| Reminder base for undated repeats | No column change | `reminder_offset_days` is redefined as relative to the occurrence's deadline when the series has one, otherwise relative to its occurrence date. Every v6 series is dated with `due = occurrence_date`, so no data rewrite is needed. |
| Tracking auto-checked items for reopen | **No** | `task_checklist_items.checked_by_completion` already exists and covers the last-item case (`TaskChecklist.kt:113-114,119-120`). |
| Recoverable editor draft | **Yes (new tables)**, subject to Q2 | `editor_draft` (one row, `id INTEGER PRIMARY KEY CHECK(id = 1)` or a fixed 1): `target_task_id TEXT NULL`, `origin TEXT` (stable destination id), `viewed_week TEXT`, `title TEXT`, `category_id TEXT`, `notes TEXT`, `content_mode TEXT`, `week_start TEXT NULL`, `due_date TEXT NULL`, `repeat_rule TEXT NULL`, `weekdays TEXT NULL`, `reminder_at TEXT NULL`, `more_expanded INTEGER`, `initial_category_id TEXT`, `initial_week_start TEXT NULL` (the new-task baseline for discard detection), `updated_at INTEGER`. `editor_draft_items`: `item_id TEXT PK`, `position INTEGER`, `title TEXT`, `source_list_id TEXT NULL`, `source_item_id TEXT NULL`. Stable string IDs only. This avoids a serialization dependency and keeps the draft behind a repository (`EditorDraftStore` interface in commonMain, Room implementation). |

**Domain model (commonMain `task/`)**
- `data class RepeatSchedule(val rule: RepeatRule, val weekdays: Set<DayOfWeek> = emptySet())`, with `weekdays` non-empty if and only if the rule is WEEKDAYS. `TaskDraft.repeat: RepeatSchedule?` replaces `RepeatRule?` and drops the "repeat needs dueDate" precondition (it keeps "needs weekStart"). `Occurrence` gains `weekdays: Set<DayOfWeek>`.
- `occurrenceDates`, `nextOccurrenceDate` and `isOccurrenceDate` take the schedule. DAILY steps 1 day, WEEKLY steps 7, WEEKDAYS takes every date on or after the anchor whose day is in the set. Everything stays local-date only.
- **Anchor of a new series** (create, add-repeat, restart):
  - WEEKLY dated: anchor = the deadline (as in v6), offset 0.
  - WEEKLY undated: anchor = the assigned week's Monday.
  - DAILY or WEEKDAYS: the first slot of the assigned week (Q4). The edited row takes the slot on its deadline weekday when that day is a slot, otherwise the first slot. `due_offset_days` = deadline − that slot, or null.
  - The new series' high-water mark is the anchor. The remaining slots of the week come from normal generation, as in v6 (`createTask` 256-269, then `prepare()` after save, VM 1788).
- **Split anchor** (replaces `TaskRepository.kt:658`): the new piece is anchored at the split occurrence's date when it is a slot of the new schedule, otherwise at the first slot after it. The edited row moves there, possibly to the next week (as the prototype does). Steps 2 and 5–6 of `split` (end the old series the day before D, delete its unfinished rows after D, `clearChainFrom`, `adoptFromChain`, `GenerationRange`) are unchanged. That is what keeps Monday and Wednesday. `changesSeries` also compares weekdays and the deadline offset.
- `occurrenceRow` (1017-1031) sets `dueDate` = the clamped offset date or null, and `reminderAt` from the template against `due ?: date`. `reminderTemplateFor`, `draftReminderFitsTemplate` and `takesReminderTemplateFromDraft` take the base date `due ?: anchor occurrence date`.
- `MoveConflict.canClear` and `conflictsWith(Clear)` (`PlannerUiState.kt:180`, `TaskRepository.kt:410`) keep refusing Clear for occurrences. **Assumption:** this is acceptable. Allowing it is a possible follow-up for the critic to weigh.

**Migration 6 → 7**
- `AutoMigration(from = 6, to = 7, spec = Migration6To7Spec::class)`. Room generates two `ALTER TABLE task_series ADD COLUMN` statements (nullable, no default) and two `CREATE TABLE` statements. No `tasks` rebuild.
- `Migration6To7Spec.onPostMigrate`: `UPDATE task_series SET due_offset_days = 0`. This runs on the same connection inside the migration transaction, following the `Migration5To6Spec` pattern (`DayflowDatabase.kt:78-82`), so a failure leaves the file at v6.
- Commit `schemas/app.dayflow.data.DayflowDatabase/7.json`. Update the KDoc version list. Destructive fallback stays forbidden.
- **Tests:** `TaskMigrationV7Test` (AC-TF35), the full 1→7 chain, `TaskMappingTest` for the new columns and invalid `weekdays` strings (fail loudly, as `rule()` does), and generation parity before and after migration.

---

## 5. Locale-aware range formatting

**Mechanism**
- commonMain `planner/WeekRangeFormat.kt`:
  ```kotlin
  interface WeekRangeFormat {
      fun format(week: WeekStart): String        // "Dec 7–13, 2026"
      fun formatForDisplay(week: WeekStart): String // no-break inside each date, breakable only around the dash
      fun describe(week: WeekStart): String      // spoken: "December 7 to 13, 2026"-style, locale long form
      fun monthTitle(year: Int, month: Month): String // picker header
  }
  object EnglishWeekRangeFormat : WeekRangeFormat  // today's functions (WeekLabels.kt:22-33,108-117), kept for commonTest
  val LocalWeekRangeFormat = staticCompositionLocalOf<WeekRangeFormat> { EnglishWeekRangeFormat }
  @Composable internal expect fun rememberWeekRangeFormat(): WeekRangeFormat
  ```
  This follows the existing `rememberWeekdayNames` pattern (`WeekdayNames.kt:30-31`, `WeekdayNames.android.kt:10-24`).
- androidMain `WeekRangeFormat.android.kt`: keyed on `LocalConfiguration.current.locales[0]`. It uses `android.icu.text.DateIntervalFormat.getInstance("yMMMd", locale)` for the visible form and `"yMMMMd"` for the spoken form (API 24+, so fine at minSdk 26). The formatter's time zone is set to `android.icu.util.TimeZone.GMT_ZONE` and Monday and Sunday are passed as UTC-midnight millis, so no zone shifts a date. `formatForDisplay` turns spaces into NBSP everywhere except next to the interval separator. Month titles use `"yMMMM"` via `android.icu.text.DateFormat.getInstanceForSkeleton`.
- Spoken "to": ICU's long form uses a dash. `describe` uses the ICU long form, and TalkBack reads the dash as "to" or a pause. **Assumption, deferred with TalkBack.**
- Normalisation (pending Q3): ICU 72+ (API 34+) puts thin spaces around the en dash on same-month ranges, and older ICU puts regular spaces. To match the owner's examples, apply this rule in Android code: **remove spaces (U+0020, U+2009, U+202F) around the dash only when both dates share month and year**. Keep the spacing for cross-month and cross-year ranges.

**Where it is used** (every current caller found by grep):
- `WeeklyPlannerScreen.kt:294,323` (header)
- `TaskEditorScreen.kt:797-798` (Week field)
- `WeekChooserSheet.kt:98,103`
- `ReviewScreen.kt:185,191`
- `ImportTasksScreen.kt:125`
- `ListsText.kt:88,141`
- `PlannerText.kt:217,222,224,228,343,347,348` (conflict text, "Saved to", "Moved")
- the new week picker and details
- `describeWeekHeader` (`WeekLabels.kt:54-58`)

Non-composable text functions (`PlannerText.messageText`, `ListsText.*`, conflict strings) get a `ranges: WeekRangeFormat = EnglishWeekRangeFormat` parameter. Composables pass `LocalWeekRangeFormat.current`. `App.kt` provides it once at the root. No global mutable state.

**Host tests**
- commonTest keeps `WeekLabelsTest` against `EnglishWeekRangeFormat` (expectations updated if the English fallback is changed to match en-GB).
- androidHostTest `AndroidWeekRangeFormatTest` (Robolectric, whose ICU is the host JDK's or android-all's, an **assumption** to confirm) covers en-US and en-GB same-month, cross-month and cross-year, the NBSP display rule, and the week-53 range.
- Because the ICU version differs by API level, AC-TF4 is also checked on API 26 and API 36 devices.

---

## 6. Code map and work split

At most two implementers at once plus one test writer, with disjoint file ownership.

**Slice 0: shared contracts (Implementer A writes, B reviews, both start once they are merged on the branch)**
- `task/Task.kt`: `RepeatRule.WEEKDAYS`, `RepeatSchedule`, `TaskDraft.repeat: RepeatSchedule?`, `Occurrence.weekdays`.
- `task/TaskInputValidation.kt`: `TaskInputField.WEEK`, `WEEKDAYS`, `REMINDER`; new `TaskInputError` cases (`RepeatNeedsWeek`, `NoWeekdays`), validation order per AC-TF17.
- `data/EditorDraftStore.kt` (commonMain interface: `suspend fun load(): EditorDraft?`, `suspend fun save(draft: EditorDraft)`, `suspend fun clear()`) plus the `EditorDraft` model.
- `planner/WeekRangeFormat.kt`: interface and English fallback (B owns it after slice 0).
- `task/Category.kt` reorder.

**Implementer A: storage and domain (slice 1, then support)**
- `task/Recurrence.kt`, `task/Reminder.kt`, `task/DeadlineRule.kt` (if touched), `task/Task.kt`, `task/Category.kt`, `task/TaskInputValidation.kt`
- `data/TaskSeriesEntity.kt`, `TaskEntity.kt` (KDoc only), `TaskMapping.kt`, `TaskDao.kt` (the `TaskWithSeries` select adds `series_weekdays`), `TaskRepository.kt`, `TaskOperations.kt`, `DayflowDatabase.kt`, new `EditorDraftEntities.kt`, `EditorDraftDao.kt`, `RoomEditorDraftStore.kt`, `schemas/.../7.json`
- `androidMain/.../data/AndroidTaskStorage.kt` (wiring)
- `commonTest/.../testing/FakeTaskOperations.kt` and a new `FakeEditorDraftStore.kt`: A keeps them compiling against the new contracts; the test writer extends them afterwards.

**Implementer B: UI and state (slice 1 in parallel for the storage-independent parts, slice 2 after A's slice 1 lands)**
- Slice 1 (B), independent of storage:
  - the WeekRangeFormat Android actual and call sites (`WeekLabels.kt`, `PlannerText.kt`, `ListsText.kt`, `ImportTasksScreen.kt`, `ReviewScreen.kt`, `WeekChooserSheet.kt`)
  - the header (`WeeklyPlannerScreen.kt`)
  - new `WeekPickerDialog.kt` plus `isoWeekNumber` (a pure function next to it, in planner or `task/WeekStart.kt`; **B owns it** if placed in planner)
  - `BottomBar.kt`, new `ProfileScreen.kt`, deletion of `ProfileMenu.kt`
  - `PlannerUiState.kt` (destinations, tabs, `WeekPickerState`, `TaskDetailState`)
  - `WeeklyPlannerViewModel.kt` navigation and picker actions, `App.kt`, `InboxScreen.kt` (bar or Profile wiring)
- Slice 2 (B), after A:
  - new `TaskDetailScreen.kt`
  - editor restructure (`TaskEditorScreen.kt` More and pinned row, `ChecklistEditorSection.kt` rewritten as inline rows, new `TemplatePickerSheet.kt`), the Repeat field with the Weekly schedule and weekday chips
  - ViewModel editor, draft autosave (debounce about 400 ms plus `flushDraft()`) and restore
  - a platform hook for flush on stop: a new optional `App` parameter, Android lifecycle ON_STOP in `androidApp` (**B owns `androidApp`**)
  - `CompactDueLabel.kt` and `PlannerRows.kt` for "Scheduled Mon"

**Test writer (after each slice lands, in parallel with the next)**
- New tests:
  - `RecurrenceTest` additions and `WeekdayScheduleTest`
  - `TaskWeekdaySeriesTest` and `TaskUndatedSeriesTest` (androidHostTest)
  - `TaskMigrationV7Test`
  - `EditorDraftStoreTest`
  - `AndroidWeekRangeFormatTest`
  - `IsoWeekNumberTest`
  - `WeeklyPlannerWeekPickerTest`, `WeeklyPlannerProfileTest`, `WeeklyPlannerDetailTest`, `WeeklyPlannerSubtaskRowsTest`, `WeeklyPlannerDraftRecoveryTest`
  - device tests `WeekPickerSemanticsAcceptanceTest`, `ProfileSemanticsAcceptanceTest`, `SubtaskImeAcceptanceTest`, `EditorFocusAcceptanceTest`
- Existing tests expected to change because behaviour changes on purpose:
  - `WeekLabelsTest`, `WeekHeaderLabelsTest`: the header name drops "Return to current week" and adds "choose week".
  - `HeaderSemanticsAcceptanceTest`: the range is clickable on every week and opens the picker.
  - `NavigationSemanticsAcceptanceTest`: the Profile tab replaces Unavailable; the menu becomes a page.
  - `WeeklyPlannerNavigationTest`: Back from Lists, History and Review goes to Profile; the profile menu tests are removed.
  - `CategoryTest`, `TaskGroupingTest`, `PlannerRowsTest` and `CompactRowAcceptanceTest`: category order.
  - `WeeklyPlannerChecklistEditorTest`: the template dropdown, Will attach, add-item, add-from-template and editor ticks are removed; replaced by inline rows and the create-only template sheet.
  - `WeeklyPlannerEditorWeekControlsTest`: inline arrows become the picker.
  - `WeeklyPlannerRecurrenceTest`: no `RepeatStart` date picker; clearing the deadline is allowed with a repeat.
  - `RecurrenceTest` and `OccurrenceTest`: the schedule-aware API.
  - `TaskInputValidationTest`: new fields and order.
  - `WeeklyPlannerOpenTaskTest`: a row tap opens details; reminder taps open details (Assumption).
  - `WeeklyPlannerEditorTest`, `WeeklyPlannerValidationFocusTest` and `EditorValidationAcceptanceTest`: More expansion.
  - `TaskMappingTest`, `WeeklyPlannerCreationTest`, `WeeklyPlannerReviewTest` and Lists text tests: only if the range text or fakes change.

**Order:** slice 0 → (A slice 1 ‖ B slice 1) → B slice 2 → test writer fills gaps → verification → docs.

---

## 7. Verification plan

Verification rules from `kordrun.config.json`:

| Rule | Applies because | Commands |
|---|---|---|
| `storage` | Schema v7, repository, draft store, migration | `android-host-tests` |
| `shared-kotlin` | Recurrence and validation domain | `android-host-tests`, `android-shared-check` |
| `shared-ui` | Planner state and Compose screens | `android-host-tests`, `android-assemble-debug` |
| `gradle-config` | Only if the Room schema location or a dependency changes (none planned) | `android-build` |
| `prose` | Docs | diff, link and factual review |

Run order:
1. After each slice: `android-host-tests` (filters allowed), `android-shared-check`. Expect expect/actual plus `android.icu` only in androidMain.
2. Before review: `android-build` once on the joined snapshot. It covers lint, release assemble, host tests, shared check and device-test APK compilation, and catches Room schema consistency as CI does.
3. Device: `android-assemble-debug`, then `android-install-debug` on each emulator. Run the androidDeviceTest harness through the procedure in `.claude/skills/dayflow-ui-review/SKILL.md` (no configured command exists for connected device tests; report the exact command used).
4. PR: the three required CI checks on the final head.

**Manual device acceptance (`android-ui`), screenshots compared with `evidence/prototype/` at 412 dp**
- Pixel_8 (API 36), en-US and en-GB:
  - Weekly current, next and distant week
  - picker for December 2026 (weeks 49–53) and January 2027, the week-53 row, Cancel, Show week
  - Profile page; Profile → Lists, History, Review → Back
  - category picker order; new editor with the keyboard up and Title focused
  - Subtasks typing with Gboard: the appended row and composition kept
  - template sheet, partial selection; More expanded with Weekly → Choose days Mon/Wed/Fri and no deadline
  - the three occurrences, absent from Due today
  - details tick to completion and untick; manual reopen of a last-item-completed task
  - Edit from details with the keyboard closed; editor Week picker with Use week
  - Friday "This and following" change and Stop, with Monday and Wednesday intact
  - draft recovery after `am kill` and after force-stop
  - reminder on an undated repeat; notification denial notice
- `Medium_Phone_API_36.1` at 360 dp: header, picker, editor with the keyboard open, Profile.
- 200% font scale: header wrapping, picker rows, editor pinned row with the keyboard, details.
- Dark theme: Weekly, picker, Profile, details, editor.
- `Dayflow_API_26` and `Dayflow_API_32`: locale ranges (old ICU), picker, editor keyboard behaviour, migration from an installed v6 build. Install the main-branch APK, create the series, upgrade, check the data.
- Regression pass through the normal entry points: due overview Show all/fewer, Overdue, swipes, delete confirm, Retry (harness), Inbox scheduling with single and bulk conflicts and reminder shifts, grouped History, linked List completion, selective import.
- Record each check as done, deviated or not run. Spoken TalkBack is recorded as deferred.

---

## 8. Documentation to update

- `docs/DESIGN.md`: keep the "Current design reference" and the prototype link. Add an implementation status for the task flows pointing at this task's audit. Mark the superseded baseline rows: header pill, bottom bar "Unavailable", Profile menu, editor field list, checklist editor. Do not rewrite the owner's reference text.
- `docs/V1_SPEC.md`: new or amended acceptance criteria for header, picker, Profile, details, editor More, subtasks, draft, recurrence schedules, undated repeats and locale ranges. Mark superseded ACs (AC-83 return-to-current, AC-78 third slot, AC-80 menu, the checklist editor ACs).
- `docs/DECISIONS.md`: continue after D-58 and P-33. Proposed:
  - D-59: the HTML prototype is the Android design source.
  - D-60: Inbox/Weekly/Profile tabs and the Profile page (supersedes D-49's menu); Back from Lists, History and Review goes to Profile.
  - D-61: the range opens the month week picker on every week (amends D-33).
  - D-62: locale week ranges through the platform interval formatter.
  - D-63: category display order, IDs unchanged.
  - D-64: task details page and keyboard rules.
  - D-65: editor More section, inline subtasks, templates copied on create only (amends the D-5x checklist editor decisions).
  - D-66: recoverable editor draft in local storage.
  - D-67: repeat needs a week, optional deadline, Once per week / Choose days, schema v7.
  - D-68: undated repeat reminders based on the occurrence date.
  - P-34 for any layout default the owner has not approved (e.g. details meter, fallback name).
- `docs/DATA_MODEL.md`: schema v7 columns and tables, `reminder_offset_days` semantics, the weekday encoding.
- `docs/ARCHITECTURE.md`: the `WeekRangeFormat` expect/actual, `EditorDraftStore`, the platform stop hook for the draft flush.
- `README.md`, `AGENTS.md`, `CLAUDE.md`: scope lines (bottom bar Inbox/Weekly/Profile, Profile page, task details, Choose days and undated repeats, schema v7, design source is the prototype). Keep AGENTS.md and CLAUDE.md consistent.
- `docs/IMPLEMENTATION_PLAN.md` and `docs/ROADMAP.md`: only if they list v1.1 items that are now superseded (**Assumption:** check during the docs pass).

---

## 9. Clarification questions (each with a recommended default)

1. **Display name fallback.** No account data exists. *Default:* show "Dayflow user" with the generic avatar. Do not use the owner's name from the prototype.
2. **Draft recovery scope.** Should the draft survive only system-initiated process death (SavedStateHandle, no schema change), or also force-stop and swipe-away like the prototype's reload (Room tables)? *Default:* Room, in `editor_draft` and `editor_draft_items` in v7, restored silently into the editor on next launch when its target still exists.
3. **Range punctuation.** Android ICU gives "Dec 7 – 13, 2026", with thin spaces on API 34+ and regular spaces on older versions. *Default:* remove the spaces around the dash for same-month ranges to match "Dec 7–13, 2026" and "7–13 Dec 2026". Keep the platform spacing for cross-month and cross-year ranges.
4. **First week of a Daily or Choose-days series created mid-week.** The prototype generates every selected day of the assigned week, including days already past, which become Overdue if the task has a deadline. *Default:* follow the prototype (all slots of the assigned week), matching "creates three occurrences in that week". The alternative is to start from today in the current week.

---

## 10. Risks and containment

| Risk | Containment |
|---|---|
| **Data loss in the migration** | Additive AutoMigration only (ADD COLUMN, CREATE TABLE). The data step runs inside the migration transaction. Exported 7.json. `TaskMigrationV7Test` with a rich v6 fixture and the full 1→7 chain. A device upgrade from an installed main-branch build on API 26 and 36. No destructive fallback. |
| **Recurrence duplicates or lost history** | Identity stays `(series_id, occurrence_date)` with the unique index and `insertOrIgnore`. Generation stays high-water-mark bounded. The weekday grid is deterministic local-date code. `adoptFromChain` only adopts grid dates of the new schedule. Tests for revisit, restart (new repository instance), re-enable and two-week look-ahead (AC-TF29, AC-TF32). The split and stop paths keep the existing until/delete-after semantics that preserve Monday and Wednesday (AC-TF30). |
| **v6 weekly series changing meaning** | `"weekly"` keeps its grid and gets `due_offset_days = 0`, so generated rows are identical. A parity test generates before and after migration. |
| **IME disruption in inline rows** | Rows keyed by stable item id. The trailing row's id is pre-generated, so appending never re-keys the focused field. Text state is held per row and never rewritten by the append. Focus is moved only by an explicit ImeAction.Next. Device test plus Gboard composition checked manually (AC-TF20). |
| **Keyboard rules** | Focus and `keyboardController.show()` run only for `EditorTarget.New` after category selection. Edit-from-details clears focus. Device assertions plus screenshots (AC-TF14). |
| **Discard damaging the saved task** | The draft lives in separate tables. Only Save calls the repository's task write. Discard and Cancel only clear the draft. The test compares stored rows before and after (AC-TF21). |
| **Draft write amplification and stale drafts** | Writes are debounced, with one flush on stop. A draft whose target is missing is dropped. Save and discard clear it in the same flow. |
| **Locale formatter differences across API levels** | Narrow normalisation rule. The English fallback is used only in tests. Device checks on API 26 and 36. |
| **Large editor refactor breaking existing behaviour** | The repository checklist semantics (`saveChecklist`, `planTick`) stay unchanged. The UI state migration is covered by the updated `WeeklyPlannerChecklistEditorTest` and the new tests. The U-2 prompt and load-failure blocking are kept. |
| **Reminder regressions for undated repeats** | The template base changes only when `due_offset_days` is null. Reconciler tests are extended. The notification-denial notice is checked on a device. |
| **Parallel work collisions** | Slice 0 contracts are merged first. File ownership is disjoint as in section 6. `FakeTaskOperations` is owned by A until slice 1 lands, then by the test writer. |

**Assumptions for the critic to confirm:** reminder taps open details; the new editor does not force the keyboard today; Robolectric's ICU supports `DateIntervalFormat`; Clear stays refused for occurrences in move conflicts; "Saved to {range}" with Show stays as it works today rather than the prototype's auto-navigation after a list save (the request says to keep Show feedback); IMPLEMENTATION_PLAN and ROADMAP need edits only where they list superseded items.
