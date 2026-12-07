**Outcome:** I drafted the complete plan below. It needs owner answers to the five material questions (Q1 to Q5) before finalization. Every recommended answer is an agent recommendation, not approval. I wrote no files and ran no commands.

---

# Plan 001 (draft): navigation, task checklists, week-bounded deadlines

## 1. Goal and exclusions

**Goal (owner-approved pre-trial scope change, prompt 001).** The task has four parts:
- Replace the weekly planner's shortcut chips with a bottom bar (Inbox, Weekly, a disabled third slot) and a top-left Profile menu.
- Add a relative-week label to the header.
- Collapse the three list kinds into List and Checklist (a template), and let a task carry either notes or its own checklist, with completion handled automatically.
- Allow a deadline only inside the task's assigned week, and make task rows compact.

It also carries forward the PR #20 audit items: import reporting, stale state, the Show action behind an open editor, and the device checks. Schema v5 becomes v6 without losing data.

**Exclusions:**
- No new destinations beyond Inbox, Weekly, the Profile menu and the three menu destinations that already exist.
- Categories and Profile settings are disabled entries only. There is no category management, account or settings screen. The disabled right-hand bar slot has no destination.
- No networking.
- Lists get no sharing, prices, budgeting, pantry inventory, automatic shopping schedules, trip history or item quantities. There is no "use this checklist" action outside the task editor, except the legacy-trip conversion.
- No daily or Today screen.
- No change to the reminder rules (D-40, P-24), recurrence generation rules (P-18, P-22) or category catalog.
- Spoken TalkBack stays deferred (owner).
- No Kordrun migration (W-1).

## 2. Current behavior (file references)

All paths are under `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/`.

- **Navigation:**
  - `planner/PlannerUiState.kt:103` has `enum PlannerDestination { Week, Inbox, Review, History, Lists }`.
  - `planner/WeeklyPlannerViewModel.kt:133-191` handles `openInbox/openReview/openHistory/openLists/returnToWeek`. Every Back returns to Week.
  - `App.kt:207-296` switches screens, and the editor replaces the whole screen (`App.kt:165-205`).
  - Shortcut chips: `planner/WeeklyPlannerScreen.kt:317-354` (`ShortcutRow`), `planner/PlannerRows.kt:145-188` (`PlannerShortcut`) and `App.kt:231-238`. Review is hidden at 0 (AC-39).
- **Header:** `WeeklyPlannerScreen.kt:240-315` has Previous, the range pill and Next, with no relative label (D-33). The accessible name comes from `planner/WeekLabels.kt:39-42`.
- **Rows:** `WeeklyPlannerScreen.kt:743-844` (`TaskRow`) puts the due label under the title ("Due Fri 11 Dec", "Overdue · 4 Dec"), then the category (Inbox), then a "Notes" indicator. `formatDueLabel` (`WeekLabels.kt:49-56`) uses English names only.
- **Deadlines:** independent of the week everywhere. See D-34, D-37 ("week and deadline stay independent"), D-36 (moving an occurrence keeps its deadline), D-38 (a move keeps the deadline) and AC-20.
  - `TaskOperations.kt:23-41` has no week/deadline precondition.
  - `moveTasks(ids, week)` (`TaskOperations.kt:70-76`) returns the data class `MoveTasksResult` (`task/TaskResults.kt:36`).
  - The editor's week arrows change only the week (`WeeklyPlannerViewModel.kt:502`). Today and Tomorrow are always enabled (`:528`).
- **Lists:**
  - `lists/ListModels.kt:56-72` defines `ListKind {LIST, SHOPPING, CHECKLIST}` (stable ids `list`, `shopping`, `checklist`).
  - Trip operations and the trip lock: `data/ListOperations.kt:32-118`.
  - The v5 tables `lists`, `list_items`, `checklist_trips` and `checklist_trip_items` are in `data/ListEntities.kt`.
  - `data/DayflowDatabase.kt:34-51`: version 5, AutoMigrations 1→2 through 4→5.
  - Trip UI: `lists/ui/TripScreen.kt`, with the trip parts of `lists/ui/ListsViewModel.kt` (976 lines).
- **Import:** `ItemsImported.skippedDuplicates` (`lists/ListResults.kt:58-66`) counts only distinct titles already on the list. Duplicates within one selection collapse silently (P-31 (8) and (11)).
- **Show behind an editor:** a known limitation (P-31 (11)). `App.kt:140-143` and `WeeklyPlannerViewModel.kt:187-191` (`showTaskInWeek`) change the week whether or not an editor is open.
- **Task content:** `task/Task.kt` has only `notes` and no checklist. Validation fields are TITLE, CATEGORY and NOTES (`task/TaskInputValidation.kt:9`).
- **Completion side effects:**
  - The reminder check runs on any committed write to the reminder candidates (Room invalidation of `tasks`). See `androidApp/.../DayflowApplication.kt:30-33` and `androidMain/.../reminder/ReminderChecks.kt`.
  - History reads `completed_at` (D-39).
  - A linked List item reads `tasks.completed_at` live (DATA_MODEL "Link rules").
  - Generation uses `insertOrIgnore` (`data/TaskDao.kt:48-49`).

## 3. Confirmed requirements, implementation choices and open product decisions

- **Confirmed (prompt):** everything stated in sections 1 to 5 of the prompt and the walkthrough. The agent-default copy and layout below are not confirmed.
- **Reasonable implementation choices (no product impact):**
  - Schema shape.
  - Interfaces.
  - AutoMigration with a spec.
  - Legacy trip tables kept.
  - Client-generated checklist item IDs for retry-safe saves.
  - Weekday names from the device locale through an expect/actual like `CalendarLocale`.
- **Agent UX defaults (pending owner review, recorded as P-33):**
  - Profile icon in the same row as the week controls.
  - Profile menu as an anchored dropdown.
  - Inbox badge count on the Inbox tab.
  - Review count shown in the menu.
  - A neutral outlined-circle glyph for the disabled slot, named "Unavailable".
  - Back from the Inbox tab goes to Weekly.
  - Checklist UI layout and copy, with all template items preselected.
  - Conflict copy, and the editor's inline conflict state instead of a dialog.
  - "Overdue" shown as a word on the second line.
  - Inbox and overview rows show "Mon 7 Dec".
  - Legacy-mismatch rows show "7 Dec".
  - Disabled checkboxes on unsaved new items.
  - The converted-trip task defaults to the selected week.
  - All new copy.
- **Unresolved product decisions:** Q1 to Q5 in section 11.

## 4. Navigation model

- **State.** Add `enum PlannerTab { Week, Inbox }` and keep `PlannerDestination`. `WeeklyPlannerUiState` gains `tab` and `isProfileMenuOpen`.
  - Review, History and Lists record the tab they were opened from.
  - `selectedWeek` is never reset by navigation; only the existing date-change follow rule (P-20) moves it.
  - The tab is not kept across process death (D-25). A fresh launch opens Weekly on the current week (D-01, AC-01).
- **Bottom bar** (Weekly and Inbox only). A Material 3 `NavigationBar` with three fixed items:
  - Inbox on the left, with a badge for unfinished Inbox tasks (default).
  - Weekly in the middle.
  - A right item with `enabled = false`, no click action, disabled semantics and the name "Unavailable" (default glyph).
  - Iris surface with a Damson selected indicator. The FAB and snackbars sit above the bar. Review, History, Lists and the editor have no bar.
- **Profile icon.** At the top left of the Damson header on Weekly and Inbox, named "Profile". The glyph is Material `account_circle` (outlined), with path data copied as in P-12.
  - It opens a menu with exactly these entries in order: Lists, Completion history, Review unfinished tasks, Categories, Profile settings.
  - Categories and Profile settings are disabled `DropdownMenuItem`s.
  - Review is always enabled. It opens the existing screen, including the empty state "No unfinished tasks in earlier weeks."
- **Back stack:**
  - Editor: unchanged (D-23).
  - Open menu: dismiss it.
  - List import, then list detail, then Lists overview: unchanged inside Lists.
  - Overview, History or Review: back to the originating tab, same week.
  - Inbox tab: back to the Weekly tab (default).
  - Weekly tab: not handled, so the system leaves the app (unchanged).
  - A notification tap opens the editor over Weekly or Inbox, based on the task's week.
  - Show from a snackbar goes to the Weekly tab with that week. It is ignored while an editor is open (section 10).
- **Weekly header (default layout).** Row: Profile (48 dp), Previous, then the range pill with the relative label beneath it, then Next. The range wraps only after the dash (D-33 kept). The editor keeps its compact Back-and-title header (D-31).

## 5. Week-header relative label

`relativeWeek(selected, current): RelativeWeek?` returns:
- CURRENT if `selected == current`;
- NEXT if `selected == current.next()`;
- PREVIOUS if `selected == current.previous()`;
- otherwise null.

It works on `WeekStart` Mondays, so year boundaries need no special case. The visible text is "Current week", "Next week" or "Previous week" directly under the range, inside the same target. The accessible name is the range, then the label (if any), then the return action ("Return to current week") away from the current week. The previous/next arrows and tap-to-return are unchanged. This supersedes the "relative label removed" part of D-33 and AC-18.

## 6. List vs Checklist model

- **List** (`list`): PR #20 behaviour unchanged (D-45, D-46, D-47; AC-58 to AC-65 and AC-71): direct check-off, one linked task per item (scheduling again opens it), two-way completion, Move up/down, import and safe unlinking.
- **Checklist** (`checklist`): a reusable template.
  - You can rename it, delete it, add, edit, delete and reorder items, and use "Add from tasks".
  - It has no check-off, scheduling or trips.
  - The former Shopping list and Checklist kinds both become this type. New list offers List and Checklist only.
  - The trip lock (D-48) disappears.
  - Templates are consumed only in the task editor (section 8).
  - Editing or deleting a template never writes to task checklists.
- **Legacy trip** (Q5, recommended A). The v5 trip rows are kept untouched in v6.
  - The Checklist detail shows a card "Unfinished trip from before the update · N of M done" with:
    - **View**: read-only rows showing selected or skipped, "Just this trip" for extras, and done marks.
    - **Continue in a task**: the category sheet, then New task prefilled with title = list name, Checklist mode, source = this template, attached = non-skipped items plus extras in trip order, with `checked_at = bought_at`. Skipped items appear as unselected template options. Saving creates the task and deletes the trip rows in one transaction. Cancel keeps the trip.
    - **Discard trip**: confirmed; deletes only the trip rows.
  - The overview row adds "Unfinished trip".
  - Documented in the DATA_MODEL migration policy and the V1_SPEC upgrade note.

## 7. Schema v6 and migration (5 to 6)

**Changes:**

| Change | Detail |
| --- | --- |
| `tasks.content_mode` | TEXT NOT NULL DEFAULT `'notes'`; stable ids `notes` / `checklist` |
| `task_series.content_mode` | Same; the template's mode for generated occurrences |
| New `task_checklist_items` | `id` TEXT PK; `task_id` TEXT NOT NULL; `title` TEXT NOT NULL; `position` INTEGER NOT NULL; `checked_at` INTEGER NULL; `checked_by_completion` INTEGER NOT NULL DEFAULT 0 (needed only if Q1 = A); `source_list_id` TEXT NULL; `source_item_id` TEXT NULL; `created_at`, `updated_at` INTEGER NOT NULL. Index (`task_id`, `position`) |
| New `series_checklist_items` | `id` TEXT PK; `series_id` TEXT NOT NULL; `title`; `position`; `source_list_id`; `source_item_id`; `created_at`; `updated_at`. Index (`series_id`, `position`) |
| `lists.kind` data | `UPDATE lists SET kind='checklist' WHERE kind='shopping'` |
| `checklist_trips`, `checklist_trip_items` | Kept, unchanged (legacy, read, convert and discard only) |

**Rules:**
- There are no foreign keys (P-17 pattern), and source ids are provenance only.
- Every path that deletes task rows must delete their checklist items in the same transaction: `deleteTask`, delete-following, split or stop deletions, and `clearChainFrom`.
- Generation copies the series checklist template as unchecked items only for rows whose `insertOrIgnore` returned a row ID. This also covers the background generation in P-24.

**Mechanism.** Use Room's `AutoMigration(5, 6, spec = Migration5To6Spec::class)`, where the spec's `onPostMigrate` runs the kind UPDATE. The generated part is only two `ALTER TABLE ADD COLUMN ... DEFAULT` statements and two `CREATE TABLE`/`CREATE INDEX` pairs, with no table rebuild. If the spec cannot run inside the migration transaction, switch to a manual `Migration(5, 6)` whose SQL matches `6.json`; the migration test validates either one. Destructive fallback stays off, and `6.json` is committed.

**Preserved:**
- Every list id, name and timestamp.
- Every item id, title, position, `checked_at` and `linked_task_id`, including dangling links (W-4).
- Every trip and trip-item column.
- Every task and series field, with mode `notes`.

The only intended change is the kind relabelling from shopping to checklist; the shopping wording disappears by owner direction.

## 8. Task notes vs checklist, ownership and completion

- **Editor.** A Notes | Checklist segmented choice takes the Notes slot. The order becomes Title, Category, Notes/Checklist, Week, Due date, Repeat, Reminder, Delete. New tasks default to Notes.
- **Checklist mode, new task or attaching to an existing one:**
  - Template dropdown (Checklist templates, or "None").
  - Template items with selection boxes, all preselected (default), plus "Select all" and "Clear".
  - An "Add item for this task" field (D-11/D-12 title rule).
  - A "Will attach (N)" summary listing exactly what Save stores, in order: selected template items, then one-off items.
  - Saving with zero items is allowed and stores an empty checklist.
- **Existing checklist task:**
  - Ticks write immediately (not draft state). Closing and reopening, or a restart, resumes progress, and a tick alone never triggers "Discard changes?".
  - Adding, removing or renaming items and re-attaching a template are draft changes saved with Save.
  - Unsaved new items have disabled checkboxes (default).
- **Ownership.** Items belong to one task. Two tasks from the same template have distinct item IDs and independent progress.
- **Recurrence:**
  - A repeating checklist task stores the series template (`series_checklist_items`), and each generated occurrence gets its own unchecked copy.
  - A checklist structure change counts as a content change: "This occurrence" changes the row; "This and following" updates the template and replaces later unfinished occurrences (U-2).
  - Ticks never ask for a scope.
- **Mode switching** depends on Q2 (recommended A: content stays in the draft until Save, then Save confirms what is removed).
- **Completion semantics** (one repository transaction each, using the existing complete and reopen statements, so D-17 no-ops, `reopened_at`, History, reminder reconciliation and the linked List item all follow):
  - **I1 auto-complete:** an item tick that leaves a non-empty checklist fully checked completes an incomplete task.
  - **I2 auto-reopen:** unticking an item on a completed task reopens it.
  - **I3:** an empty checklist never auto-completes, and removing items never completes.
  - **I4 manual paths** (checkbox, swipe, due overview, Inbox, linked List item check or uncheck, History→editor): per Q1, recommended A:
    - Complete ticks every outstanding item and flags them `checked_by_completion`. For an auto-completion, the completing item is flagged.
    - Reopen unticks the flagged items and clears the flags; items the user ticked stay ticked.
    - The invariant: a completed task has every item checked.
  - **I5 editor:** adding items to a completed task reopens it on Save, and the editor says so beforehand (default).
- **Retry and restart:**
  - Every operation is idempotent by target state: ticking a ticked item returns Unchanged and does not re-complete.
  - Item IDs are client-generated, so a retried edit-save never duplicates items.
  - Atomic transactions mean an app restart sees either the before or the after state.
  - A failed tick shows "Couldn't update “{title}”." with Retry.

## 9. Week-bounded deadlines

- **Rule (pure, shared):** `deadlineFitsWeek(week, due)` is true when `week == null || due == null || week.date <= due <= week.endDate`.
- **Write boundary:** `validateTaskDraft(draft, stored)` is used by `TaskRepository` and the fakes.
  - `createTask`, and an `editTask` that changes week or due date, reject with `TaskInputRejected(DueOutsideWeek)`. The field is DUE_DATE, focus order follows D-29, and nothing is written.
  - `moveTasks(ids, week, deadlines)` checks every task whose week changes, inside the transaction. Unresolved or invalid choices return `DeadlineConflicts` and write nothing. This covers stale snapshots.
  - Inbox targets are never in conflict.
- **Picker:**
  - For a week task, the due picker and the repeat first-date picker allow only Monday to Sunday of that week (`selectableDates`) and open on that month.
  - Today and Tomorrow are disabled when outside the week.
  - Inbox pickers stay unbounded; a repeat on an Inbox task still sets the week of the first date (AC-38).
- **Editor week change** (arrows, Schedule, Move to Inbox) never edits the due date. On conflict, the Due date row shows "Deadline {Fri 11 Dec} is outside {range}." with Pick date (bounded, preselected on the same weekday) and Clear (hidden for repeating tasks). Save is blocked with focus on the Due date row. Cancel and Back use the discard flow, so the stored task is preserved (default: inline rather than a dialog).
- **Inbox Schedule / single-task move:** a dialog with "Choose date" (bounded picker), "Clear deadline" and "Cancel" (back to the chooser, nothing written).
- **Bulk review move:** per Q4 (recommended A: one dialog with "Use the same weekday in {range}", "Clear deadlines" only when no conflicting task belongs to a series, and "Cancel").
- **Recurrence:**
  - Generated rows have `week = Monday(due)` by construction; add a property test across generation, split, re-enable, adoption, catch-up and horizon.
  - Moving an occurrence requires a date in the destination week; clearing is not offered because a repeat needs a deadline.
  - The moved row keeps `occurrence_date`, its series and its reminder, counts as individually changed (U-2) and is never regenerated (high-water mark).
- **Existing v5 mismatches:** per Q3 (recommended A, grandfathering):
  - The upgrade writes nothing.
  - Writes that change neither week nor due date keep the mismatch: complete, reopen, title or notes edits, ticks, delete.
  - The row shows "7 Dec", never a bare weekday, spoken as "Due Monday 7 December, outside this week".
  - The editor shows the conflict notice.
  - Recurrence is unaffected: the grid uses the anchor, and "This and following" regenerates later rows correctly.
  - Supersedes D-34 (independent), D-36 (moving keeps the deadline), D-37 (independent), D-38 (a move keeps the deadline) and AC-20 (reverse).
- **Compact rows:**
  - Weekly category and Review rows: title on the left, trailing short weekday from the device locale (`softWrap = false`, never truncated, title wraps), bell kept. The second line holds "Overdue" (error colour, unfinished past dates), "Notes", or "Checklist · 1/3".
  - No weekday when there is no deadline.
  - Inbox rows and Overdue overview rows: "Mon 7 Dec" (year when different).
  - Due-today overview rows: no label (P-21 b kept). History: unchanged.

## 10. Carry-forward items

- **Import:** `ItemsImported(added, skippedAlreadyOnList, skippedRepeatedInSelection, missing)` counts tasks, so that `added + skippedAlreadyOnList + skippedRepeatedInSelection + missing = |taskIds|`.
  - Snackbar (default): "Added 2 items. Skipped 2: 1 already on the list, 1 repeated in your selection.", plus "1 task no longer exists." when relevant.
  - Supersedes P-31 (8) and (11).
- **Show vs editor:** opening any editor dismisses the visible snackbar, and `onMessageAction(Show)` is ignored while `editor != null`. This covers "Saved to", "Scheduled in", "Moved N" and "Saved to Inbox". Supersedes P-31 (11).
- **Stale state:**
  - Scheduling a deleted or already-linked item (existing results).
  - Import with a deleted list ("This list no longer exists.", no write) or deleted tasks (reported).
  - Adding a List item to a deleted list (message, input kept).
  - Adding a one-off item in an editor whose task was deleted (Save returns TaskNotFound, "This task no longer exists.", nothing written).
  - A template deleted while the editor is open (the drafted items still attach).
  - A legacy trip converted or discarded elsewhere (`LegacyTripNotFound`: no task created, editor message, draft kept).

## 11. Material questions (recommendations; the coordinator asks the owner)

1. **Manual complete/reopen on a checklist task.**
   - **A (recommended):** complete ticks the outstanding items; reopen unticks only the items the completing action ticked (the last tick for an auto-completion), so progress is protected and "completed ⇒ all checked" always holds.
   - B: complete ticks all; reopen unticks all (progress reset).
   - C: complete and reopen leave items untouched (a completed task can show 2/3).
   - D: as A, but ask "2 items unchecked. Complete anyway?" first.
   - *Consequences:* A needs the `checked_by_completion` column and the most tests. C is simplest but conflicts with "consistent".
2. **Switching modes on an existing task.**
   - **A (recommended):** the other mode's content is kept in the draft until Save. Save then confirms "Remove the notes?" or "Remove the checklist? 2 of 5 items are checked." with Keep editing or Remove and save. Only one mode is stored.
   - B: store both and show only the selected one, so switching back restores it (hidden data).
   - C: block switching until the other mode's content is cleared.
   - *Consequences:* B never loses data but keeps invisible notes. A is explicit with one extra dialog.
3. **Existing v5 deadline/week mismatches.**
   - **A (recommended):** grandfather. No upgrade change; the row shows the full date; only writes that change week or due date must be valid.
   - B: strict. Any save of a mismatched task (even a title edit) forces choose, clear or cancel.
   - C: as A, plus a one-time list of mismatched tasks to fix after the upgrade (a new screen; adds scope).
   - *Consequences:* B is the most uniform but intrusive. C adds UI not requested.
4. **Bulk review move with conflicts.**
   - **A (recommended):** one dialog with "Use the same weekday in {range}" (series tasks included), "Clear deadlines" (only when no conflicting task belongs to a series) and "Cancel".
   - B: resolve each conflicting task in turn with Choose date, Clear or Cancel all.
   - C: move only the non-conflicting tasks and leave the conflicting ones selected with a notice.
   - *Consequences:* B is the most precise but slow for many tasks. C contradicts "explicitly choose" for the skipped ones.
5. **In-progress legacy trip.**
   - **A (recommended):** keep it untouched, with a card offering View, "Continue in a task" (prefilled editor) and "Discard trip".
   - B: convert automatically at upgrade into an Inbox task with that checklist (changes the Inbox count unasked).
   - C: keep it read-only with Discard only (recoverable to view, not to resume).
   - *Consequences:* A needs `createTask(..., legacyTrip)` and a small card. B runs with no user action.

## 12. Acceptance criteria (proposed V1_SPEC AC-78 to AC-109)

Each criterion is mapped to the requirement or acceptance criterion it implements or supersedes.

- **AC-78 (navigation; D-01, AC-01):**
  - A cold launch opens Weekly on the current week.
  - The bottom bar shows Inbox (left), Weekly (middle, selected) and a right item that is visibly disabled, exposes disabled semantics and does nothing on tap.
  - The bar appears on Weekly and Inbox only.
- **AC-79:**
  - Browsing to 14 to 20 Dec 2026, then Inbox, then Weekly shows 14 to 20 Dec again.
  - System Back on Inbox shows Weekly.
  - Inbox Add saves with no week (AC-35), and Weekly Add uses the displayed week (AC-15).
- **AC-80:**
  - The Profile icon (top left, named "Profile") on Weekly and Inbox opens exactly: Lists, Completion history, Review unfinished tasks, Categories, Profile settings.
  - The first three open their screens. The last two are disabled visually and semantically, and a tap does nothing.
  - Review opens with zero unfinished tasks.
  - Back or an outside tap closes the menu without navigating.
- **AC-81:**
  - Back from Lists overview, History or Review returns to the originating tab with the same week, after browsing away from the current week first.
  - Detail goes back to the overview, then to the tab.
  - An editor opened from any of these closes back to it with the week unchanged.
- **AC-82 (supersedes AC-34, AC-39 and AC-57 shortcuts):** the weekly list shows no Inbox, Review, History or Lists chips. The due overview behaves as in AC-23.
- **AC-83 (amends AC-18):**
  - "Current week", "Next week" and "Previous week" appear under the range for 0, +1 and −1 weeks; ±2 or more shows only the range.
  - Today Wed 30 Dec 2026: 4 to 10 Jan 2027 shows "Next week", and 21 to 27 Dec 2026 shows "Previous week".
  - Today Mon 4 Jan 2027: 28 Dec 2026 to 3 Jan 2027 shows "Previous week".
  - Arrows and tap-to-return are unchanged. At 200% text the range breaks only after the dash with the label below. The accessible name is the range, the label, then the return action.
- **AC-84 (List; AC-58 to AC-65 and AC-71 preserved):** New list offers List and Checklist only. A List keeps check-off, one linked task, scheduling again opening it, two-way completion, Move up/down, import and safe unlinking.
- **AC-85 (Checklist; supersedes AC-66 to AC-70 and AC-72):**
  - A Checklist supports rename, delete, add, edit, delete, reorder and import, with no check-off, trips or scheduling.
  - Editing or deleting a template, or its items, leaves every task checklist's titles, order, count and checks unchanged.
- **AC-86 (migration; AC-73 pattern):** use a v5 fixture with:
  - one list of each kind;
  - positions;
  - a linked item whose task is completed and one whose task is unfinished;
  - a checked unlinked item;
  - a dangling link;
  - a shopping list whose trip is `in_progress`, with a skipped, a bought and an extra row;
  - a checklist whose trip is `preparing`.

  Upgrading to v6 must:
  - keep every list, item, trip and trip-item column, except kinds `shopping` and `checklist`, which both become `checklist`;
  - keep every task and series field, with `content_mode = 'notes'`;
  - create the new tables empty;
  - pass v1, v2, v3 and v4 through to v6;
  - commit `6.json`;
  - keep destructive fallback off;
  - make a file stamped 7 fail with the missing-migration error and keep every row.
- **AC-87 (legacy trip, per Q5):**
  - The card shows the done and selected counts, and View shows each row's state.
  - "Continue in a task" prefills as described in section 6. Save creates one task and deletes only that trip in one transaction. Cancel keeps it.
  - "Discard trip" deletes only the trip rows.
  - A trip already gone gives `LegacyTripNotFound` with nothing written.
- **AC-88:**
  - The editor shows Notes | Checklist in the Notes slot, and the field order is as in section 8.
  - Checklist mode supports template choice, all items preselected, toggling, Select all, Clear and one-off items (blank or over 200 code points rejected inline, text kept).
  - "Will attach (N)" equals the stored items and their order after Save.
- **AC-89:** two tasks from "Usual groceries" have disjoint item IDs. A tick in one changes neither the other nor the template.
- **AC-90 (recurrence):**
  - Each generated occurrence of a weekly checklist task has its own unchecked copy, including occurrences generated in the background.
  - A tick affects one occurrence.
  - "This and following" changes the template and later unfinished occurrences; "This occurrence" changes only the row.
  - No orphan checklist rows remain after split, stop, delete-following or re-enable.
- **AC-91:**
  - Ticks in an existing task's editor persist without Save and survive close, reopen and force-stop.
  - A tick alone triggers no discard prompt.
  - The row shows "Checklist · 1/3".
- **AC-92 (auto rules; AC-43/AC-44, AC-49, AC-64):**
  - Ticking the last unchecked item of a non-empty checklist sets `completed_at` once, adds one History entry, cancels the task's alarm and notification, and shows the linked List item checked.
  - Unticking reopens the task: `reopened_at` set, History entry gone, item unchecked.
  - An empty checklist never auto-completes, and removing items never completes.
- **AC-93 (manual paths, per Q1):**
  - Covers the checkbox, swipe, due overview, Inbox and linked List item check.
  - With A: complete ticks the outstanding items; reopen unticks exactly those ticked by the completing action.
  - After every path, a completed task has all items checked.
  - Retrying after an injected failure, and a database reopen, give the state of one successful call.
- **AC-94:** mode switching behaves per Q2, and no notes or ticks are lost without an explicit confirmation.
- **AC-95 (walkthrough, verbatim):** "Configure “Usual groceries” with bread, eggs and yogurt. Attach bread and eggs to a Thursday shopping task, add coffee only for Thursday, check bread, close and reopen the task, then check eggs and coffee. Verify Thursday completes once and appears in History. Open a second task using the same template: bread, eggs and yogurt are available unchecked, and coffee is absent. Separately schedule an idea from “Dayflow features” and verify the existing two-way completion link."
- **AC-96 (deadline rule; supersedes AC-20's independence):**
  - Week 30 Nov to 6 Dec 2026 with a deadline of Mon 7 Dec 2026 is rejected by `createTask` and `editTask` (`DueOutsideWeek`, no write, `updatedAt` unchanged).
  - Week 7 to 13 Dec with Mon 7 Dec is accepted.
  - Sun 6 Dec is accepted and Sun 29 Nov rejected for 30 Nov.
  - An Inbox task accepts any date.
- **AC-97:**
  - For a week task, the due and first-repeat pickers allow only that week's Monday to Sunday.
  - Today and Tomorrow are disabled outside the week.
  - Inbox pickers are unbounded.
- **AC-98:**
  - An editor week change that causes a conflict shows the inline conflict.
  - Save is blocked with focus on the Due date row.
  - Pick date (bounded), Clear (non-repeating only) or Cancel/Discard, where Discard leaves the stored task byte-identical.
- **AC-99 (amends AC-36):**
  - Inbox Schedule into a week that excludes the deadline shows Choose date, Clear deadline and Cancel.
  - Cancel leaves the task in the Inbox with its deadline and `updatedAt` unchanged.
  - Choose date and Clear store a valid pair.
- **AC-100 (amends AC-41):**
  - A review bulk move with conflicts follows Q4.
  - Cancel writes nothing for any selected task.
  - `moveTasks` with an unresolved conflict, including one created after the chooser opened, writes nothing and returns `DeadlineConflicts`.
- **AC-101 (amends AC-42 and D-36):**
  - Every generated occurrence satisfies the rule.
  - Moving an occurrence needs a date in the destination week (no Clear), keeps `occurrence_date`, its series and its reminder, and causes no duplicate after browsing, relaunch or a database reopen.
- **AC-102 (legacy mismatch, per Q3):**
  - The upgrade changes no week or deadline.
  - The row shows "7 Dec", never a bare weekday.
  - Writes that change neither week nor due date succeed and keep the mismatch; a write that changes either must be valid.
- **AC-103 (rows; amends AC-21 for weekly rows):**
  - The weekday sits at the trailing edge of the title line, with notes or progress beneath.
  - No weekday without a deadline.
  - A 200-code-point title at 200% text at 360 dp keeps the weekday fully visible.
  - Inbox and Overdue rows show the weekday, day and month; Due-today overview rows show none.
- **AC-104 (import; supersedes P-31 (8)):** a list holding "Bread", importing tasks titled Bread, Eggs, Eggs and Milk plus one deleted task, adds Eggs and Milk and reports 1 already on the list, 1 repeated and 1 missing. The section 10 equation holds.
- **AC-105:**
  - Opening an editor dismisses a visible Show snackbar.
  - A Show action delivered while an editor is open changes neither the week nor the destination.
- **AC-106:** each stale case in section 10 gives the stated message and no unintended write.
- **AC-107 (device):**
  - Covers Weekly, Inbox, the Profile menu, the Lists overview, a List, a Checklist template, the legacy card, the Checklist-mode editor with the one-off field focused, and the conflict dialog.
  - Checked at 360 dp, 200% text, in dark mode, and in landscape with the keyboard open.
  - The edited item and the finishing action (Save or Add) stay reachable.
- **AC-108 (AC-52, AC-74):** no `INTERNET` permission. Every new flow works offline and survives a restart.
- **AC-109 (device):**
  - A non-shopping checklist ("Packing") is used in a task on a device.
  - Completing a linked List item's task that has an active reminder cancels the alarm (`dumpsys alarm`) and posts no notification.

## 13. Code map, ownership and settled interfaces

**Join J1.** Implementer A first lands only the signatures below, compiling (stubbed bodies allowed). Implementer B and the test writer start from J1.
- **`task/TaskChecklist.kt` (new):**
  - `ChecklistItemId` (value class, `random()`)
  - `TaskContentMode(id)`: `NOTES("notes")`, `CHECKLIST("checklist")`, `fromId`
  - `ChecklistItem(id, title, position, checkedAt, sourceListId: String?, sourceItemId: String?)`
  - `ChecklistProgress(done, total)`
  - `TaskChecklist(taskId, items)`
  - `ChecklistDraftItem(id, title, sourceListId, sourceItemId, checked = false)` (`checked` is honoured on create only)
- **`task/DeadlineRule.kt` (new):**
  - `WeekStart.contains(date)`
  - `deadlineFitsWeek(week, due)`
  - `validateTaskDraft(draft, stored: Task?): List<TaskInputError>`, with grandfathering per Q3
  - `sealed DeadlineChoice { Clear; SetTo(date) }`
- **`task/Task.kt`:** `Task` gains `contentMode = NOTES` and `checklistProgress: ChecklistProgress? = null`. `TaskDraft` gains `contentMode = NOTES` and `checklist: List<ChecklistDraftItem> = emptyList()`.
- **`task/TaskInputValidation.kt`:** fields become TITLE, CATEGORY, NOTES, CHECKLIST, DUE_DATE. New errors: `ChecklistItemBlank(index)`, `ChecklistItemTooLong(index, cp, max)`, `DueOutsideWeek(week, due)`.
- **`task/TaskResults.kt`:**
  - `MoveTasksResult` becomes sealed: `TasksMoved(moved, missing)` and `DeadlineConflicts(conflicts: List<Task>, missing)`.
  - New `ChecklistItemResult`: `ChecklistItemUpdated(task, item)`, `ChecklistItemUnchanged(task, item)`, `ChecklistItemNotFound(id)`.
  - `CreateTaskResult` gains `LegacyTripNotFound(tripId)`.
- **`data/TaskOperations.kt`:**
  - `observeTaskChecklist(id): Flow<TaskChecklist?>`
  - `observeChecklistTemplates(): Flow<List<ChecklistTemplate>>`
  - `setChecklistItemChecked(id, checked): ChecklistItemResult`
  - `createTask(draft, legacyTrip: TripId? = null)`
  - `moveTasks(ids, week, deadlines: Map<TaskId, DeadlineChoice> = emptyMap())`
  - Complete and reopen semantics per Q1 are documented in the contract.
- **`lists/ListModels.kt`:**
  - `ListKind {LIST, CHECKLIST}`
  - `ListSummary.hasLegacyTrip`
  - `ListDetail.legacyTrip: LegacyTrip?` (reuses `TripItem`)
  - `ChecklistTemplate(listId, name, items: List<TemplateItem(id, title)>)`
- **`lists/ListResults.kt`:** `ItemsImported(added, skippedAlreadyOnList, skippedRepeatedInSelection, missing)` and `LegacyTripDiscarded`.
- **`data/ListOperations.kt`:** remove the trip mutations and the trip lock; add `discardLegacyTrip(id)`.

**Implementer A (data and domain):**
- The J1 files above.
- `data/DayflowDatabase.kt` (v6, `AutoMigration(5, 6, spec)`).
- New `data/TaskChecklistEntities.kt` and the checklist DAO methods.
- `TaskEntity.kt`, `TaskSeriesEntity.kt`, `TaskDao.kt`, `TaskMapping.kt` and `TaskRepository.kt`: write boundary, checklist transactions, generation copy, delete paths, legacy conversion.
- `ListEntities.kt`, `ListDao.kt`, `ListMapping.kt`, `ListRepository.kt`.
- `composeApp/schemas/.../6.json`.
- `androidMain/.../data/AndroidTaskStorage.kt`, only if construction changes.

**Implementer B (view models and UI):**
- `App.kt`.
- In `planner/`:
  - Changed: `WeeklyPlannerViewModel.kt` (tabs, menu, back, Show guard, conflict flows, checklist editor state, immediate ticks), `PlannerUiState.kt`, `PlannerRows.kt` (remove `PlannerShortcut`), `WeeklyPlannerScreen.kt`, `TaskEditorScreen.kt`, `InboxScreen.kt`, `InboxRows.kt`, `ReviewScreen.kt`, `ReviewRows.kt`, `HistoryScreen.kt`, `WeekLabels.kt`, `WeekChooserSheet.kt`, `PlannerText.kt`, `PlannerIcons.kt`.
  - New: `BottomBar.kt`, `ProfileMenu.kt`, `ChecklistEditorSection.kt`, `DeadlineConflictDialog.kt`, and an expect `WeekdayNames.kt` with its androidMain actual.
- In `lists/ui/`: delete `TripScreen.kt`; add `LegacyTripCard.kt`; change `ListsViewModel`, `ListsUiState`, `ListDetailScreen`, `ListsOverviewScreen`, `ListDialogs`, `ListsText` and `ListsRows`. The continue-trip request is routed through `App` to the planner view model's `startNewTaskFromPrefill`.

**Test writer:**
- All of `commonTest` (fakes first, after J1), `androidHostTest` and `androidDeviceTest`.
- Join J2: after B publishes the view-model function and state names, the view-model tests start.

**Removed or rewritten tests:** `ListTripRepositoryTest`, the trip parts of `ListRepositoryTest`/`ListPersistenceTest`/`ListOperationsParityTest`, the shortcut-row and header tests (`WeekHeaderLabelsTest`, `HeaderSemanticsAcceptanceTest`), `DueLabelTest` (row formats), the ListsViewModel trip tests, and the AC-20 independence assertions.

## 14. Ordered steps

1. A: J1 signatures. Then the test writer updates the fakes and parity scaffolding, and B starts the navigation and header work, which needs no data changes.
2. A: v6 entities, migration and `6.json`, then the write boundary and `moveTasks`, then checklist CRUD, auto rules and generation copy, then the delete paths, then Lists changes and legacy conversion.
3. In parallel, test writer: `TaskMigrationV6Test` (AC-86, chains, downgrade sentinel); `DeadlineRuleTest` (AC-96, AC-102); `TaskChecklistRepositoryTest` (AC-89 to AC-93, retry, reopen, orphans, reminder reconciler on auto-complete); recurrence invariant (AC-101); `ListImportTest` counts (AC-104); legacy conversion (AC-87).
4. B: navigation, then rows and header, then editor checklist and conflict flows, then Lists changes, then Show guard, then texts and icons. J2 hands the names to the test writer.
5. Test writer: view-model tests (AC-78 to AC-83, AC-94, AC-98 to AC-100, AC-105, AC-106) and device tests (header semantics, compact row at fontScale 2, bounded picker).
6. Joint fix round, then one full host build, then the device route, then docs (section 15), then review, then publication.

## 15. Documentation updates

- **DECISIONS.md:** new owner-approved D-49 to D-58:
  - navigation, superseding S-05/P-26, P-31 (1) and the AC-34/39/57 entry points;
  - relative label, superseding part of D-33;
  - List vs Checklist, superseding D-43, D-44 and D-48 and amending the D-42 exclusions;
  - task checklists;
  - completion semantics (Q1);
  - week-bounded deadlines, superseding parts of D-34, D-36, D-37, D-38 and AC-20;
  - mismatch policy (Q3);
  - compact rows;
  - import reporting, superseding P-31 (8)/(11);
  - Show vs editor.

  Also P-32 (schema v6) and P-33 (UI defaults pending review), and supersession notes on P-31 (6), (7) and (10) trip items.
- **DESIGN.md:** a Navigation section; the Weekly planner table (header with profile and label, shortcut row removed, row layout); Task editor (Notes | Checklist, conflict state); Lists (List, Checklist template, legacy card, trip rows removed); Interaction (conflict dialog); Adaptation item 8; status lines.
- **V1_SPEC.md:** the new section with AC-78 to AC-109, supersession markers on AC-18, 20, 21, 34, 36, 39, 41, 42, 57, 66 to 72, 75 and 76, and the upgrade note.
- **PRODUCT_SPEC.md:** FR-18 to FR-21 rewritten, plus FR-22 (navigation) and FR-23 (task checklists).
- **DATA_MODEL.md:** v6 tables, mode columns, rules and the migration policy (5 to 6, legacy trip).
- **ARCHITECTURE.md:** Screen state (tabs and back), TaskOperations and ListOperations tables, source layout.
- **ROADMAP.md:** the v1.1 contents line.
- **README.md, AGENTS.md, CLAUDE.md:** scope lines. Replace "shopping lists and checklists with reusable trips" with "Lists and Checklist templates used inside tasks; Profile menu with disabled Categories/Profile settings (no account screens)".

## 16. Verification (one route per stable snapshot)

- **Host:** the README full build (`gradlew build`: host tests, lint, Room schema export consistency with `6.json`), plus the workflow tooling validate step if workflow files change (not expected). Report counts and limitations.
- **Device (API 26 and API 36 emulators):**
  - An in-place upgrade from a PR #20 (v5) install holding a List with a linked task, a Shopping list with an in-progress trip (skip, bought, extra) and a Checklist. Check the data and continue the legacy trip.
  - The walkthrough (AC-95).
  - "Dayflow features" scheduling and two-way completion.
  - The deadline regression in the UI (AC-96), the bounded picker, Inbox schedule conflict, review bulk conflict.
  - Navigation and back stack, keeping the selected week.
  - "Packing" checklist (AC-109).
  - Linked task with an active reminder, cancelled on completion (AC-109).
- **Screenshots:** header (current, next, previous, distant), tabs, Profile menu, checklist task editor, compact deadline row (including a long title at 200%).
- **Display checks:** 360 dp, 200% text, dark mode, landscape with the keyboard open (AC-107).
- **Audit:** device observations recorded separately from host tests. TalkBack deferred.

## 17. Risks and rollback

**Risks:**
- Room AutoMigration `onPostMigrate` transaction semantics. Mitigation: migration test plus a manual Migration fallback.
- Checklist rows orphaned by one of the many series delete paths. Mitigation: an orphan sweep assertion in every series test.
- Generation copying for ignored inserts.
- The Q1 flag logic.
- Size and conflict risk in the 1450-line `WeeklyPlannerViewModel` (B owns all of it).
- Mixed locales: a device-locale weekday beside English month text, and long short-forms at 200%.
- The 360 dp header width with the profile icon (the range wraps more often).
- Many existing tests to rewrite.
- `observeWeek` progress aggregation.
- Reminder cancellation relies on invalidation of `tasks`; a host test with the reconciler is required.

**Rollback:** v6 is one-way, and an older APK cannot open it. Before merge, roll back by reverting the branch. After install, a fix needs a forward v7. The legacy trip tables are kept, so trip data stays recoverable in either case.

---

## Open risks and gaps for the coordinator

- No reference app exists. The header and profile placement, the menu form and the disabled-slot glyph are agent defaults; the screenshots support owner review.
- Q1 and Q2 change the schema (`checked_by_completion`) and the editor flows. Finalize them before J1.
- I did not read `TaskEditorScreen.kt`, `TaskRepository.kt` internals, `ListsViewModel.kt` or the README build commands in detail. The implementers must confirm the delete-path inventory and the `insertOrIgnore` call sites.

**Relevant files:**
- `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-06-navigation-task-checklists\prompts\001.md`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\App.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerRows.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekLabels.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\DayflowDatabase.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskOperations.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\ListOperations.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\ListEntities.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\lists\ListModels.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\lists\ListResults.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\task\Task.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\task\TaskResults.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\task\TaskInputValidation.kt`
- `c:\Users\mmiha\Programming\Dayflow\docs\DECISIONS.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\DATA_MODEL.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\V1_SPEC.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\DESIGN.md`
