**Outcome:** Revision 003 below reflects every accepted disposition in `reviews/001-plan.md`: findings 1 to 13, 14a to 14c, and the reminders-on-moves gap. Before writing it I checked the cited code: `TaskRepository.kt:290-595` and `Reminder.kt:41-93`, plus the callers of `moveTask`. The changes that need your attention:
- **New agent default (needs owner review).** When a move changes a task's deadline, its reminder shifts by the same number of days.
- **Build sequencing.** J1 now only adds code. Removals and type changes move to a frozen J1b step, in which Implementer A may make compile-only fixes in files owned by the others.
- **One new acceptance criterion.** AC-109 covers the reminder shift.

No other scope changes. I wrote no files and ran no commands.

---

# Plan 003 (final): amends 002-final

This revision applies the coordinator's dispositions (`reviews/001-plan.md`) of the independent critique (`agents/003-critic-result.md`) to `plans/002-final.md`, which itself amends `plans/001-draft.md`. The binding decisions U-1 to U-4, C-1, C-2 and the P-33 defaults are unchanged.

Sections 1, 2, 5, 11 and 17 are **unchanged**. Every other section is replaced in full below.

## 1. Goal and exclusions

Unchanged.

## 2. Current behavior

Unchanged.

## 3. Confirmed requirements, implementation choices and product decisions

**Confirmed by the owner:**
- Everything in prompt 001.
- U-1: complete ticks the outstanding items; reopen unticks only the items the completing action ticked.
- U-2: both modes stay in the draft, Save confirms removal of the other mode's content, and only one mode is stored.
- U-3: one dialog for bulk-move conflicts.
- U-4: there are no live in-progress trips.

**Coordinator decisions (open to owner review):**
- C-1: existing deadline/week mismatches are grandfathered.
- C-2: no legacy-trip flow, and the trip tables and rows are kept unchanged in v6.

**Implementation choices (no product impact):**
- The schema shape.
- AutoMigration with a spec, keeping the trip entities.
- The interfaces in section 13, with an additive J1 and a coordinated J1b.
- One shared completion writer used by both repositories, plus pure completion-planning functions that the fakes also use.
- Client-generated checklist item IDs.
- Weekday names from the device locale.

**Agent UX defaults (P-33, pending owner review):**
- Layout:
  - The profile icon sits in the week-control row.
  - The Profile menu is an anchored dropdown.
  - The disabled bar slot uses an outlined-circle glyph named "Unavailable".
  - Back from the Inbox tab goes to Weekly.
- Checklist editor:
  - The layout and copy, with every template item preselected.
  - Unsaved items have disabled checkboxes.
  - The "From “{template}”" line and the offer of not-yet-attached items.
  - The "every remaining item is checked" notice.
- Deadline conflicts:
  - The editor shows conflicts inline.
  - The conflict copy.
  - **When a move changes a deadline, the reminder shifts with it** (section 9).
- Row text:
  - "Overdue" appears as a word on the second line.
  - Inbox and Overdue rows show "Mon 7 Dec".
  - Grandfathered rows show "7 Dec".
- All new copy.

**Dropped as unrequested (14c):** the Inbox tab badge and the Review count in the menu.

**Unresolved product decisions:** none.

## 4. Navigation model

- **State.**
  - `enum PlannerTab { Week, Inbox }` is new; `PlannerDestination` stays.
  - `WeeklyPlannerUiState` gains `tab` and `isProfileMenuOpen`. Review, History and Lists remember the tab they were opened from.
  - Navigation never resets `selectedWeek`; only the date-change follow rule (P-20) moves it.
  - The tab is not kept across process death (D-25). A fresh launch opens Weekly on the current week.
- **Bottom bar (Weekly and Inbox only).** A Material 3 `NavigationBar` with three fixed items:
  - Inbox on the left, with no badge.
  - Weekly in the middle.
  - On the right, an item with `enabled = false`, no click action, disabled semantics and the name "Unavailable".

  It uses an Iris surface with a Damson selected indicator. The FAB and snackbars sit above the bar. Review, History, Lists and the editor have no bar.
- **Profile icon.**
  - It sits at the top left of the Damson header on Weekly and Inbox, uses the outlined Material `account_circle` glyph (copied as in P-12), and is named "Profile".
  - It opens a menu with exactly these entries, in order: Lists, Completion history, Review unfinished tasks, Categories, Profile settings. The menu shows no counts.
  - Categories and Profile settings are disabled `DropdownMenuItem`s.
  - Review is always enabled.
- **Back stack:**
  - In the editor: unchanged (D-23).
  - With the menu open: Back closes it.
  - Inside Lists: import, then detail, then overview, as today.
  - From the overview, History or Review: back to the originating tab, on the same week.
  - From the Inbox tab: back to Weekly.
  - From Weekly: not handled, so the system takes it.
  - A notification tap opens the editor over Weekly, or over Inbox for a task with no week.
  - Show goes to the Weekly tab on that week. It is ignored while an editor is open.
- **Weekly header row:** Profile, Previous, the range pill with the label beneath it, then Next. The range wraps only after the dash (D-33). The editor keeps its compact header (D-31).

## 5. Week-header relative label

Unchanged.

## 6. List vs Checklist model

- **List** (`list`). PR #20 behaviour is unchanged (D-45, D-46, D-47; AC-58 to AC-65, AC-71):
  - direct check-off;
  - one linked task per item;
  - two-way completion, where checking or unchecking an item goes through the shared completion writer (section 8, U-1);
  - Move up and Move down;
  - import;
  - safe unlinking.
- **Checklist** (`checklist`). A reusable template:
  - Rename, delete, add, edit, delete and reorder items, and "Add from tasks".
  - No check-off, scheduling or trips.
  - The former Shopping list and Checklist kinds become this type. New list offers only List and Checklist.
  - The trip lock (D-48), the trip operations and `TripScreen` are removed.
  - Templates are used only in the task editor (section 8).
  - Editing or deleting a template never writes to task checklists.
  - `ListKind.fromId("shopping")` returns `CHECKLIST` (14a), so a leftover value can never crash a read.
- **Pre-update trips (U-4, C-2).**
  - A trip that was in progress before the update **cannot be resumed or converted in the app**. The owner confirmed none exist, because the app is not live.
  - Its rows stay unchanged in `checklist_trips` and `checklist_trip_items`. No screen, query or operation reads or writes them, and `deleteList` does not touch them, so a retained row of a deleted list becomes an orphan.
  - A later forward change could show such a trip read-only, or convert it into a task checklist (non-skipped items and extras attached, done marks as ticks). That is not built.

## 7. Schema v6 and migration (5 to 6)

| Change | Detail |
| --- | --- |
| `tasks.content_mode` | TEXT NOT NULL DEFAULT `'notes'`; stable ids `notes` and `checklist` |
| `task_series.content_mode` | Same, for the series template |
| New `task_checklist_items` | `id` TEXT PK; `task_id` TEXT NOT NULL; `title` TEXT NOT NULL; `position` INTEGER NOT NULL; `checked_at` INTEGER NULL; `checked_by_completion` INTEGER NOT NULL DEFAULT 0; `source_list_id` TEXT NULL; `source_item_id` TEXT NULL; `created_at`, `updated_at` INTEGER NOT NULL. Index (`task_id`, `position`) |
| New `series_checklist_items` | `id` TEXT PK; `series_id` TEXT NOT NULL; `title`; `position`; `source_list_id`; `source_item_id`; `created_at`; `updated_at`. Index (`series_id`, `position`) |
| `lists.kind` data | `UPDATE lists SET kind='checklist' WHERE kind='shopping'` |
| `checklist_trips`, `checklist_trip_items` | Kept in the schema and unchanged; rows untouched (C-2) |

**Data rules:**
- No foreign keys (the P-17 pattern).
- Source ids have one reader: the editor of an existing checklist task (section 8, 14b).
- **Inserts.** Checklist and series-item inserts use `OnConflictStrategy.ABORT`.
- **Atomic `createTask`.** It writes the task row, its checklist items, and, for a repeat, the series row and its series items in **one** `writeTransaction`. A failure, including an ABORT on a reused item ID, writes nothing (finding 6).
- **Orphan sweep (finding 7).** Every transaction that deletes task rows ends with `DELETE FROM task_checklist_items WHERE task_id NOT IN (SELECT id FROM tasks)`, run after the task deletes. Those transactions are:
  - `deleteTask` (both scopes);
  - stop;
  - split;
  - `clearChainFrom`, through its callers (`deleteById`, `deleteUnfinishedAfter`, `deleteUnfinishedInSeries`, `deleteUnfinishedFrom`).

  `series_checklist_items` cannot be orphaned, because no path deletes `task_series` rows.
- **Generation.** It copies `series_checklist_items` as unchecked `task_checklist_items` only for rows whose `insertOrIgnore` returned a row ID. That covers `prepareOccurrences`, the background generation in P-24, and `generate()` after a split or restart. Generated rows take the series `content_mode`.

**Keeping the trip tables (Room 2.8.5).**
- The AutoMigration processor treats a table that is in `5.json` but missing from `6.json` as deleted. It fails at compile time unless `@DeleteTable` (which drops the table) or `@RenameTable` is declared.
- So `ChecklistTripEntity` and `ChecklistTripItemEntity` stay unchanged in `@Database(entities = …)`, and every trip DAO method is removed. Implementer A confirms at KSP time that no `@DeleteTable` is required.

**Mechanism.**
- Room's `AutoMigration(5, 6, spec = Migration5To6Spec::class)` makes two `ALTER TABLE … ADD COLUMN … DEFAULT` changes and creates the two new tables and their indexes. The spec's `onPostMigrate` runs the kind UPDATE.
- If that step does not run inside the migration transaction, fall back to a manual `Migration(5, 6)` that matches `6.json`.
- Destructive fallback stays off, and `6.json` is committed.

**Preserved:**
- every list id, name and timestamp;
- every item id, title, position, `checked_at` and `linked_task_id`, including dangling links;
- every trip and trip-item row;
- every task and series field, with mode `notes`.

The only intended data change is relabelling `shopping` to `checklist`.

## 8. Task notes vs checklist, ownership and completion

- **Editor layout.**
  - Field order: Title, Category, Notes/Checklist, Week, Due date, Repeat, Reminder, Delete.
  - A Notes | Checklist segmented choice takes the Notes slot. New tasks start in Notes.
- **Attaching a checklist (new task, or a different template on an existing one):**
  - A template dropdown (Checklist templates, or "None").
  - The template's items, all preselected, with "Select all" and "Clear".
  - An "Add item for this task" field, using the D-11/D-12 title rule.
  - A "Will attach (N)" summary that matches what Save stores, in order: the selected template items, then the one-off items.
  - An empty checklist is allowed.
- **Editing an existing checklist task:**
  - Ticks are written immediately and resume after closing the task or restarting the app. A tick alone never triggers "Discard changes?".
  - Adding, removing and renaming items, and attaching a template, are draft changes stored on Save.
  - Unsaved items have disabled checkboxes.
  - **Reading source ids (14b).** The editor shows "From “{template name}”" by reading `source_list_id`, and offers that template's items whose ids are not yet in any `source_item_id` as "Add from template". When the template no longer exists, neither is shown.
- **What Save writes for a checklist (finding 8).** Save applies a diff by item id:
  - new ids are inserted unchecked and unflagged;
  - missing ids are deleted;
  - existing ids get only their `title` and `position` updated.

  Save **never** writes `checked_at` or `checked_by_completion` for existing ids, so a tick made during the session survives the Save.
- **Ownership.** Items belong to one task. Two tasks made from one template have distinct ids and independent progress.
- **Series template source (finding 3).** Each new series row gets its `content_mode` and `series_checklist_items` from the source below, written immediately after `insertSeries` and before `generate()`, `adoptFromChain` or any row copy:

  | Series creation point (TaskRepository) | Source |
  | --- | --- |
  | `createTask` with a repeat | The draft's mode and checklist structure |
  | Adding a repeat to a task that never had a series (`editStored`, `previous == null`) | The draft's mode and structure |
  | `restart` (re-enabling a repeat) | The draft's mode and structure, because the row may have been edited since its series stopped. This mirrors `draftTemplate()` for reminders |
  | `split` ("This and following" with a repeat) | The draft's mode and structure when either changed in this save; otherwise a copy of the old piece's mode and series items. This mirrors `pieceTemplate` |

  - **Structure** means the ordered list of trimmed titles. Ticks and source ids are not part of it.
  - `changesSeries` also returns true when `contentMode` or the checklist structure differs from the stored row. So a "This and following" edit that changes only the checklist takes the split path and updates the template.
  - A tick never asks for a scope.
- **Split discards future progress (finding 9).** A split deletes later unfinished occurrences, including individually changed ones (U-2 of D-36). Ticks made in advance on those occurrences are discarded with them, and the regenerated occurrences start unchecked from the new template. This matches the existing regeneration and is stated in the docs.
- **Mode switching (U-2).**
  - Both modes' content stays in the draft.
  - When the other mode holds content, Save asks "Remove the notes?" or "Remove the checklist? 2 of 5 items are checked.", with Keep editing and Remove and save.
  - Only the selected mode is stored. Remove and save clears `tasks.notes`, or deletes the task's items, in the same transaction.
- **Completion.** One internal writer in `data/`, `TaskCompletionWriter`, runs inside the caller's transaction. `TaskRepository` (`completeTask`, `reopenTask`, `setChecklistItemChecked`, I5) and `ListRepository.setItemChecked` (linked items) both use it (finding 2). It uses the existing `markCompleted` and `markIncomplete` statements, so D-17 no-ops, `reopened_at`, History, the reminder reconciliation and the linked List item all still apply. Its item planning comes from the pure functions `planCompletion` and `planReopen` (section 13), which the fakes also use.
  - **I1, auto-complete.** A tick that leaves a non-empty checklist fully checked completes an unfinished task, and the completing item is flagged.
  - **I2, auto-reopen.** Unticking an item on a completed task reopens it and clears every flag.
  - **I3, only a tick auto-completes.**
    - An empty checklist never auto-completes.
    - Removing items, or a Save that leaves every remaining item ticked, never completes the task (finding 9).
    - When the draft leaves every remaining item ticked on an unfinished task, the editor shows "Every remaining item is checked. You can complete the task from its checkbox after saving." After Save, the row shows "Checklist · 3/3" with an unticked task checkbox.
  - **I4, manual paths (U-1).** Covers the checkbox, swipe, due overview, Inbox, and checking or unchecking a linked List item.
    - Complete ticks every outstanding item and flags it.
    - Reopen unticks the flagged items and clears the flags.
    - A task completed with nothing outstanding has no flags, so a reopen leaves every item ticked.
  - **I5, adding to a completed task (finding 9).** When a Save inserts at least one item into a completed checklist task, the same transaction then calls the writer's reopen. That unticks the flagged items, clears the flags and sets `reopened_at`. The editor says "Adding items reopens this task." before Save.
- **Retry and restart.**
  - Operations are idempotent by target state.
  - Client-generated ids mean a retried edit-save never duplicates items.
  - Transactions are atomic.
  - A failed tick shows "Couldn't update “{title}”." with Retry.
- **Progress freshness (finding 10).** `observeWeek`, `observeInbox`, `observeUnfinishedBefore`, `observeUnfinishedDueThrough` and `observeCompleted` compute `checklistProgress` with subqueries on `task_checklist_items` inside their own SQL. Room therefore re-emits them after a tick that does not complete the task.

## 9. Week-bounded deadlines

- **Rule (pure, shared).** `deadlineFitsWeek(week, due)` is true when `week == null || due == null || week.date <= due <= week.endDate`.
- **Write boundary.** `validateTaskDraft(draft, stored)` is used by `TaskRepository` and the fakes.
  - `createTask`, and any `editTask` that changes week or due date, reject a violation with `TaskInputRejected(DueOutsideWeek)`. The field is DUE_DATE, focus follows D-29, and nothing is written.
  - `moveTasks(ids, week, deadlines)` checks every task whose week changes, inside its transaction. Unresolved or invalid choices return `DeadlineConflicts` and write nothing.
  - A move to the Inbox never conflicts.
  - **`TaskRepository.moveTask` is deleted** (finding 5). It is not part of `TaskOperations`, and its only callers are `TaskRepositoryTest:307-355` and `TaskStoragePersistenceTest:82`, which switch to `moveTasks`.
- **Pickers.**
  - For a task with a week, the due-date and first-repeat pickers allow only that week's Monday to Sunday, and open on that month.
  - Today and Tomorrow are disabled outside the week.
  - Inbox pickers are unbounded (AC-38).
- **Week change in the editor** (arrows, Schedule, Move to Inbox):
  - It never changes the due date.
  - On a conflict, the Due date row shows "Deadline {Fri 11 Dec} is outside {range}." with Pick date (bounded, preselected on the same weekday) and Clear (hidden for repeating tasks).
  - Save is blocked and focuses that row.
  - Cancel and Back use the discard flow.
  - As in the editor today (AC-46), changing the due date there keeps the reminder.
- **Inbox Schedule, or moving one task:** a dialog with "Choose date", "Clear deadline" and "Cancel". Cancel returns to the chooser and writes nothing.
- **Bulk move in Review (U-3):** one dialog, "{N} tasks have deadlines outside {range}.", with:
  - "Use the same weekday in {range}";
  - "Clear deadlines" (only when no conflicting task belongs to a series);
  - "Cancel" (writes nothing).

  The tasks without a conflict move in the same transaction as the confirmed resolution.
- **Reminders when a move changes the deadline** (critique gap; agent default for owner review):
  - When `moveTasks` applies `DeadlineChoice.SetTo(newDue)` to a task with a reminder, `reminder_at` shifts by `daysBetween(oldDue, newDue)` and keeps its time of day, in the same statement as the move.
  - `DeadlineChoice.Clear` and moves that keep the due date leave `reminder_at` unchanged (D-38).
  - This keeps the reminder's offset from the deadline, so a reminder that was within the ±6-day template window (`reminderTemplateFor`, `Reminder.kt:60-64`) stays within it. A later "This and following" with a changed reminder, adding a repeat, or a `restart` then passes `draftReminderFitsTemplate`, and `Details.draftTemplate()` (`TaskRepository.kt:363-365`) cannot throw.
  - A split that leaves the reminder unchanged keeps the old template (`pieceTemplate`) as today.
  - The shifted value is a reminder change, so the reconciler reschedules it, dismisses any notification for the old value (F1-2), and can deliver it once.
  - Both dialogs add "Reminders move with their deadlines." when any affected task has a reminder.
  - A reminder that shifts into the past is a passed reminder and is not delivered late (C-14).
- **Recurrence.**
  - Generated rows get `week = Monday(due)`; a property test covers generation, split, re-enable, adoption, catch-up and the horizon.
  - Moving an occurrence needs a date in the destination week (no Clear option). The row keeps its `occurrence_date` and series; its reminder shifts as above. It counts as individually changed, and is never regenerated.
  - It may land on the same date as the next occurrence of its series. That is two distinct occurrences, not a duplicate (finding 12).
- **Existing v5 mismatches (C-1).**
  - The upgrade writes nothing.
  - Writes that change neither week nor due date keep the mismatch.
  - Writes that change either must satisfy the rule.
  - The row shows "7 Dec", spoken "Due Monday 7 December, outside this week".
  - The editor shows the conflict notice.
  - Recurrence is unaffected, including a split anchor taken from a grandfathered row whose due date is unchanged (R-4).
- **Superseded:** parts of D-34, D-36, D-37 and D-38, and AC-20's reverse independence. AC-24's cross-week "Due today" example now needs an Inbox task or a grandfathered row.
- **Compact rows.**
  - Weekly category and Review rows: the title on the left and the trailing short weekday from the device locale. The weekday never wraps or truncates; the title wraps instead. The bell stays.
  - Second line: "Overdue" (error colour), "Notes" or "Checklist · 1/3".
  - No weekday without a deadline.
  - Inbox and Overdue overview rows: "Mon 7 Dec", with the year when it differs.
  - Due today overview rows: no date. History: unchanged.

## 10. Carry-forward items

- **Import reporting.** `ItemsImported(added, skippedAlreadyOnList, skippedRepeatedInSelection, missing)` counts tasks. Each selected task that still exists is classified in `ImportCandidateOrder`:
  - **already on the list**, when its trimmed title matches an item on the list before the import (exact and case-sensitive). This takes precedence over "repeated" (finding 13);
  - otherwise **repeated in your selection**, when an earlier selected task has the same trimmed title;
  - otherwise **added**.

  `added + skippedAlreadyOnList + skippedRepeatedInSelection + missing = |taskIds|`.
  - Default copy: "Added 2 items. Skipped 2: 1 already on the list, 1 repeated in your selection.", plus "1 task no longer exists."
  - Supersedes P-31 (8) and (11).
- **Show vs an open editor.**
  - Opening any editor dismisses the visible snackbar.
  - `onMessageAction(Show)` is ignored while `editor != null`. This applies to "Saved to", "Scheduled in", "Moved N" and "Saved to Inbox".
  - Supersedes P-31 (11).
- **Stale state:**
  - Scheduling a deleted or already-linked item: the existing results.
  - Importing into a deleted list: "This list no longer exists." and no write. Tasks deleted meanwhile are reported as missing.
  - Adding a List item to a deleted list: a message, with the input kept.
  - Adding a one-off item in an editor whose task was deleted: TaskNotFound, "This task no longer exists." and no write.
  - A template deleted while the editor is open: the drafted items still attach, and the "From" line disappears.
  - Conflicts that change after the chooser opened: `DeadlineConflicts`, and the dialog shows again with fresh data.

## 11. Recorded answers

Unchanged.

## 12. Acceptance criteria (V1_SPEC AC-78 to AC-109)

Numbering follows plan 002 (draft AC-87 removed), and AC-109 is new.

**Navigation and header**

- **AC-78 (D-01, AC-01):**
  - A cold launch opens Weekly on the current week.
  - The bar shows Inbox (left, no badge), Weekly (middle, selected) and a right item that is disabled visually and semantically and does nothing on click.
  - The bar appears only on Weekly and Inbox.
  - Verified by the Compose device test `NavigationSemanticsAcceptanceTest`, which asserts `assertIsNotEnabled()` and that a click changes neither destination nor week.
- **AC-79:**
  - Browsing to 14 to 20 Dec 2026, then Inbox, then Weekly shows 14 to 20 Dec 2026.
  - Back on Inbox shows Weekly.
  - Add on the Inbox saves a task with no week (AC-35); Add on Weekly uses the displayed week (AC-15).
- **AC-80:**
  - The Profile icon ("Profile") on Weekly and Inbox opens exactly: Lists, Completion history, Review unfinished tasks, Categories, Profile settings, with no counts.
  - The first three open their screens.
  - Categories and Profile settings are disabled visually and semantically, and a click does nothing.
  - Review is enabled with zero unfinished tasks and opens its empty state.
  - Back or a tap outside closes the menu without navigating.
  - The disabled entries and Review's enabled state are asserted in `NavigationSemanticsAcceptanceTest`.
- **AC-81:**
  - Back from Lists, History or Review returns to the tab they were opened from, on the same week. Test this after browsing away from the current week.
  - From a list's detail: back to the overview, then the tab.
  - An editor closes back to the screen it was opened from.
- **AC-82:** no Inbox, Review, History or Lists chips. The due overview follows AC-23.
- **AC-83 (amends AC-18):**
  - "Current week", "Next week" and "Previous week" appear for 0, +1 and −1 weeks; two or more weeks away shows the range alone.
  - With today = Wed 30 Dec 2026: 4 to 10 Jan 2027 shows "Next week" and 21 to 27 Dec 2026 shows "Previous week".
  - With today = Mon 4 Jan 2027: 28 Dec 2026 to 3 Jan 2027 shows "Previous week".
  - The arrows and tap-to-return are unchanged.
  - At 200% text the range breaks only after the dash.
  - The accessible name is the range, then the label, then the return action.

**Lists, Checklists and migration**

- **AC-84:**
  - New list offers only List and Checklist.
  - A List keeps check-off, one linked task, scheduling again opening it, two-way completion, reorder, import and safe unlinking (AC-58 to AC-65, AC-71).
- **AC-85 (supersedes AC-66 to AC-70, AC-72, and the trip parts of AC-75 and AC-76):**
  - A Checklist supports rename, delete, add, edit, delete, reorder and import, with no check-off, trips or scheduling.
  - Editing or deleting a template leaves every task checklist unchanged.
- **AC-86 (migration).** Use the v5 fixture of plan 002. After the upgrade:
  - every list, item and trip-item column is unchanged, except that the kinds `shopping` and `checklist` both read `checklist`;
  - the trip rows are byte-identical and are never exposed by a screen or by a Lists read;
  - tasks and series are unchanged, with `content_mode = 'notes'`;
  - the new tables are empty;
  - upgrades from v1, v2, v3 and v4 through to v6 pass;
  - `6.json` is committed with both trip tables;
  - destructive fallback is off;
  - a file stamped version 7 fails with Room's missing-migration error and keeps every row;
  - a raw `shopping` kind written after the upgrade reads as Checklist (14a).

**Task checklists**

- **AC-87:**
  - Notes | Checklist sits in the Notes slot.
  - Checklist mode offers a template, every item preselected, toggles, Select all, Clear and one-off items. Invalid text is rejected inline and kept.
  - "Will attach (N)" matches what is stored, in order.
  - `createTask` is atomic: a create whose item insert aborts (for example on a reused item id) leaves no task row.
  - An existing task shows "From “{template}”" and offers that template's not-yet-attached items. Neither shows once the template is deleted.
- **AC-88:** two tasks made from "Usual groceries" share no item ids. A tick in one changes neither the other nor the template.
- **AC-89 (recurrence):**
  - Every generated occurrence, including background ones, gets its own unchecked copy of the series template.
  - The template comes from the source table in section 8 at each of the four series-creation points.
  - A "This and following" edit that changes only the checklist updates the template and later unfinished occurrences.
  - After a "This and following" edit that changes only the due date, the split piece's generated occurrences carry the old template's items.
  - "This occurrence" changes only that row.
  - A split discards ticks on the deleted future occurrences, and their replacements start unchecked.
  - No orphan `task_checklist_items` remain after deletes, split, stop, delete-following or re-enable.
- **AC-90:**
  - Ticks in an existing task's editor are stored without Save and survive closing, reopening and a force-stop. A tick alone triggers no discard prompt.
  - Tick an item, rename another, then Save: the tick is kept.
  - The row shows "Checklist · 1/3", and a tick that doesn't complete the task updates the Weekly, Inbox and Review rows without any other write.
- **AC-91 (auto rules).** Ticking the last unchecked item of a non-empty checklist:
  - sets `completed_at` once;
  - adds one History entry;
  - cancels the task's alarm and notification;
  - shows the linked List item checked.

  Unticking reopens the task: `reopened_at` is set, the History entry goes and the linked item shows unchecked. An empty checklist never auto-completes. Removing an item in the draft so that every remaining item is ticked does not complete the task on Save; the editor shows the "every remaining item is checked" notice and the row shows 3/3, unfinished.
- **AC-92 (U-1).** Applies to the checkbox, swipe, due overview, Inbox, **and checking or unchecking a linked List item through `ListRepository.setItemChecked`**:
  - Complete ticks the outstanding items; reopen unticks exactly the flagged ones.
  - After every path, a completed task has every item checked.
  - A Save that adds items to a completed task reopens it and unticks the flagged items (I5).
  - A retry after an injected failure, and a database reopen, give the state of one successful call.
- **AC-93 (U-2):**
  - Switching modes keeps both kinds of content in the draft.
  - Save asks "Remove the notes?" or "Remove the checklist? N of M items are checked.".
  - Keep editing writes nothing. Remove and save stores only the selected mode.
- **AC-94 (walkthrough, verbatim):** "Configure “Usual groceries” with bread, eggs and yogurt. Attach bread and eggs to a Thursday shopping task, add coffee only for Thursday, check bread, close and reopen the task, then check eggs and coffee. Verify Thursday completes once and appears in History. Open a second task using the same template: bread, eggs and yogurt are available unchecked, and coffee is absent. Separately schedule an idea from “Dayflow features” and verify the existing two-way completion link."

**Week-bounded deadlines and rows**

- **AC-95:**
  - For the week 30 Nov to 6 Dec 2026, a deadline of Mon 7 Dec 2026 is rejected by `createTask` and `editTask` (`DueOutsideWeek`, no write).
  - For the week 7 to 13 Dec 2026, Mon 7 Dec is accepted.
  - For the week 30 Nov, Sun 6 Dec is accepted and Sun 29 Nov is rejected.
  - An Inbox task accepts any date.
  - `TaskRepository` has no `moveTask` method.
- **AC-96:** for a task with a week, the pickers allow only that week. Today and Tomorrow are disabled outside it, and Inbox pickers are unbounded.
- **AC-97:**
  - A week change in the editor that creates a conflict shows the inline conflict.
  - Save is blocked and focuses the Due date row.
  - The options are Pick date, Clear (tasks that don't repeat) and Cancel/Discard, where Discard leaves the stored task byte-identical.
  - An editor due-date change keeps the reminder (AC-46).
- **AC-98:**
  - Scheduling an Inbox task into a week that excludes its deadline offers Choose date, Clear deadline and Cancel.
  - Cancel changes nothing, `updatedAt` included.
- **AC-99 (U-3):**
  - A bulk move with conflicts shows one dialog: same weekday, Clear deadlines (only when no conflicting task belongs to a series) and Cancel.
  - Cancel writes nothing.
  - "Use the same weekday" moves every selected task in one transaction.
  - A conflict that appears after the chooser opened gives `DeadlineConflicts` with no write.
- **AC-100:**
  - Generated occurrences satisfy the rule.
  - Moving an occurrence needs a date in the destination week and keeps its `occurrence_date` and series.
  - Browsing, a relaunch or a database reopen creates no second row for the same series and occurrence date.
  - A moved earlier occurrence may share a day with the next occurrence of its series. Both rows are expected and are not a duplicate.
- **AC-101 (C-1):**
  - The upgrade changes nothing.
  - A grandfathered row shows "7 Dec".
  - Writes that change neither week nor due date keep the mismatch; a write that changes either must be valid.
- **AC-102:**
  - The weekday sits at the trailing edge of the title line, with notes or progress beneath.
  - No weekday without a deadline.
  - A 200-code-point title at 200% text and 360 dp keeps the weekday fully visible.
  - Inbox and Overdue rows show the weekday, day and month; Due today rows show none.

**Carry-forward items and reminders**

- **AC-103:**
  - With "Bread" on the list, importing tasks titled Bread, Eggs, Eggs and Milk plus one deleted task adds Eggs and Milk and reports 1 already on the list, 1 repeated and 1 missing.
  - With "Eggs" already on the list, two selected "Eggs" tasks both count as "already on the list" and none as "repeated".
  - The section 10 equation holds.
- **AC-104:**
  - Opening an editor dismisses a visible Show snackbar.
  - A Show action that arrives while an editor is open changes neither the week nor the destination.
- **AC-105:** each stale case in section 10 shows its message, with no unintended write.
- **AC-106 (device).** Checked at 360 dp, 200% text, dark mode, and landscape with the keyboard open:
  - Screens: Weekly, Inbox, the Profile menu, the Lists overview, a List, a Checklist template, the editor in Checklist mode with the one-off field focused, and the conflict dialog.
  - The edited item and the finishing action stay reachable.
- **AC-107:** no `INTERNET` permission. Every new flow works offline and survives a restart.
- **AC-108 (device):**
  - A "Packing" checklist is used in a task.
  - Completing a linked task that has an active reminder cancels the alarm and posts no notification.
- **AC-109 (reminders on deadline-changing moves; amends AC-41 and D-38):**
  - A task due Thu 3 Dec 2026 with a reminder on Wed 2 Dec at 18:00 is moved to 7 to 13 Dec with "Use the same weekday" (or "Choose date": Thu 10 Dec). It is stored as due Thu 10 Dec with a reminder on Wed 9 Dec at 18:00.
  - "Clear deadline", and moves that keep the due date, leave the reminder unchanged.
  - A weekly occurrence with a −1-day reminder moved this way can then:
    - be edited with "This and following" without a reminder change (the new piece keeps the old template);
    - be edited with "This and following" with a reminder change inside the window;
    - after a stop, have its repeat re-enabled (`restart`).

    All three succeed with the template still at −1 day, and none throws.
  - Both dialogs show "Reminders move with their deadlines." when an affected task has a reminder.

## 13. Code map, ownership, settled interfaces and existing tests

### J1: additive only (Implementer A, first)

J1 compiles with no change to any caller (finding 1).

**`task/TaskChecklist.kt` (new):**
- `ChecklistItemId`.
- `TaskContentMode(id)` (`NOTES`, `CHECKLIST`, `fromId`).
- `ChecklistItem(id, title, position, checkedAt, checkedByCompletion, sourceListId, sourceItemId)`.
- `ChecklistProgress(done, total)`.
- `TaskChecklist(taskId, items)`.
- `ChecklistDraftItem(id, title, sourceListId, sourceItemId)`.
- `checklistStructure(items): List<String>`.
- Pure U-1 planners:
  - `planCompletion(items, now): List<ChecklistItem>` ticks and flags the outstanding items.
  - `planTick(items, id, checked, now): TickPlan(items, completes: Boolean, reopens: Boolean)`.
  - `planReopen(items): List<ChecklistItem>` unticks the flagged items and clears all flags.

**`task/DeadlineRule.kt` (new):**
- `WeekStart.contains(date)`.
- `deadlineFitsWeek(week, due)`.
- `validateTaskDraft(draft, stored): List<TaskInputError>`, with the grandfathering rule (uses the new error types after J1b; returns an empty list until then).
- `sealed DeadlineChoice { Clear; SetTo(date) }`.
- `shiftedReminder(reminderAt, oldDue, newDue): LocalDateTime?`.

**Other J1 additions:**
- **`task/Task.kt`:** `Task` gains `contentMode = NOTES` and `checklistProgress = null`; `TaskDraft` gains `contentMode = NOTES` and `checklist = emptyList()`.
- **`task/TaskResults.kt`:** the standalone `TasksMoved(moved, missing)`, `DeadlineConflicts(conflicts, missing)` and the `ChecklistItemResult` family.
- **`data/TaskOperations.kt`:** new methods with default bodies:
  - `observeTaskChecklist(id)`, defaulting to `flowOf(null)`;
  - `observeChecklistTemplates()`, defaulting to `flowOf(emptyList())`;
  - `setChecklistItemChecked(id, checked)`, defaulting to an error;
  - `moveTasksResolving(ids, week, deadlines): Any`, a temporary bridge that J1b removes.
- **`lists/ListModels.kt`:** `ChecklistTemplate(listId, name, items)`.
- **`lists/ListResults.kt`:** `ItemsImported` gains `skippedAlreadyOnList` and `skippedRepeatedInSelection` with defaults. `skippedDuplicates` stays, deprecated.

### J1b: breaking changes (coordinated freeze)

B and the test writer pause at their join. Implementer A applies J1b and **may make compile-only fixes in files owned by others**. That means imports, renamed or removed members, placeholder branches in exhaustive `when` expressions mapped to existing text, deleting `TripScreen.kt` and trip-only code paths in `lists/ui`, deleting `ListTripRepositoryTest.kt` and trip cases in fakes and tests, and switching the `moveTask` callers in `TaskRepositoryTest` and `TaskStoragePersistenceTest` to `moveTasks`. A lists every touched file in its result, and ownership returns to the original owner afterwards. J1b is complete when the build compiles. The breaking changes:
- `MoveTasksResult` becomes sealed (`TasksMoved`, `DeadlineConflicts`), and `moveTasks(ids, week, deadlines = emptyMap())` replaces the bridge.
- `TaskInputField` gains CHECKLIST and DUE_DATE, and `TaskInputError` gains `ChecklistItemBlank`, `ChecklistItemTooLong` and `DueOutsideWeek`.
- `ListKind.SHOPPING` is removed (`fromId("shopping")` returns `CHECKLIST`).
- `ListSummary.tripPhase` and `ListDetail.trip` are removed, along with `Trip`, `TripItem`, `TripId`, `TripItemId`, `TripPhase`, `TripResult` and its outcomes, and the seven trip operations.
- `ItemsImported.skippedDuplicates` is removed.
- `TaskRepository.moveTask` is deleted.
- The default bodies of the new `TaskOperations` methods are removed, once the test writer's fakes implement them.

### Implementer A: data and domain

- The J1 and J1b files.
- `DayflowDatabase.kt`, `TaskChecklistEntities.kt` and the checklist DAO, including the orphan sweep and the progress subqueries.
- `TaskEntity.kt`, `TaskSeriesEntity.kt`, `TaskDao.kt`, `TaskMapping.kt`.
- **New `data/TaskCompletionWriter.kt`**, the shared complete and reopen writer.
- `TaskRepository.kt`:
  - atomic create;
  - the week rule and the reminder shift in `moveTasks`;
  - the checklist diff;
  - the series template sources and `changesSeries`;
  - I1 to I5;
  - the delete sweep.
- `ListEntities.kt`, `ListDao.kt`, `ListMapping.kt`, and `ListRepository.kt` (where `setItemChecked` uses `TaskCompletionWriter`).
- `6.json`.

### Implementer B: view models and UI

As in plan 002 (App, `planner/*`, `lists/ui/*`, the new UI files and the weekday expect/actual), with these changes:
- no Inbox badge and no menu counts;
- the U-2 dialog, the I3 and I5 editor notices, the "From" line and "Add from template";
- the reminder line in the conflict dialogs.

### Test writer

**Fake state sharing (finding 2).**
- `FakeListOperations` takes the `FakeTaskOperations` instance in its constructor.
- Checking or unchecking a linked item calls the task fake's internal `completeLinked(id)` / `reopenLinked(id)`, which apply `planCompletion` and `planReopen` to the task fake's checklist state.
- Both fakes apply `validateTaskDraft` and `shiftedReminder`, so the parity tests compare them with the repositories.

**Deleted:**
- `ListTripRepositoryTest.kt` (at J1b);
- `PlannerRowsShortcutsTest.kt`.

**Rewritten:**
- `FakeTaskOperations.kt`, `FakeListOperations.kt`.
- `ListOperationsParityTest`, `ListTestSupport`, `ListRepositoryTest`, `ListPersistenceTest`, `ListImportTest` (including the finding 13 precedence).
- `ListsViewModelTest`, `ListsRowsTest`.
- `WeeklyPlannerListsTest`, `WeekHeaderLabelsTest`.
- `HeaderSemanticsAcceptanceTest`.
- `TaskDeadlineRepositoryTest`.

**Amended:**
- `TaskMigrationTest`, `TaskMigrationV3Test`, `TaskMigrationV4Test`, `ListMigrationV5Test`.
- `TaskMoveReviewRepositoryTest`, `TaskInboxRepositoryTest`, `TaskOperationsParityTest`.
- `WorkedExampleIntegrationTest`.
- **`ListLinkedTaskTest`**: the kinds, plus U-1 cases. Checking a linked item whose task is a checklist task with outstanding items ticks and flags them; unchecking reopens and unticks only the flagged items.
- `TaskMappingTest`, `TaskInputValidationTest`.
- `WeeklyPlannerEditorWeekControlsTest`, `WeeklyPlannerInboxTest`, `WeeklyPlannerReviewTest`, `WeeklyPlannerEditorTest`, `WeeklyPlannerDueOverviewTest`.
- `PlannerRowsDueTest`, `PlannerTextTest`, `PlannerIconsTest`.
- `EditorValidationAcceptanceTest`, `MondayFirstDatePickerAcceptanceTest`.
- **`TaskRepositoryTest`** (the `moveTask` cases move to `moveTasks`).
- **`TaskStoragePersistenceTest`** (line 82 moves to `moveTasks`).

**Kept (compile fixes only):** the plan 002 list, minus `TaskRepositoryTest` and `TaskStoragePersistenceTest`.

**Fixture convention:** as in plan 002.

**New test files:**
- `TaskMigrationV6Test`.
- `TaskDeadlineWeekRepositoryTest`: includes the AC-109 reminder-shift sequence and its later edit, repeat and restart.
- `TaskChecklistRepositoryTest`:
  - atomic create with a duplicate item id;
  - tick, rename, Save keeps the tick;
  - I3 removal does not complete; I5 reopens;
  - the orphan sweep;
  - a tick that doesn't complete re-emits progress from `observeWeek`, `observeInbox` and `observeUnfinishedBefore`.
- `TaskChecklistRecurrenceTest`:
  - the four creation points;
  - a checklist-only "This and following";
  - split after a due-date-only change;
  - split discards future ticks;
  - no orphans.
- `ChecklistCompletionReminderTest`.
- `DeadlineRuleTest` (including `shiftedReminder`), `CompactDueLabelTest`.
- `WeeklyPlannerNavigationTest`, `WeeklyPlannerChecklistEditorTest`, `WeeklyPlannerDeadlineConflictTest`, `WeeklyPlannerShowGuardTest`.
- **`NavigationSemanticsAcceptanceTest`** (device, finding 4): the disabled bar slot, Categories and Profile settings are `assertIsNotEnabled()` and a click changes nothing; Review is enabled with zero unfinished tasks and opens its empty state.
- `CompactRowAcceptanceTest`, plus bounded-picker cases.

**J2:** B publishes the view-model names, and the view-model tests start.

## 14. Ordered steps

1. **J1 (A).** Additive signatures that compile. Then B starts navigation and the header, and the test writer implements the new fake methods (with the shared state) and the parity scaffolding.
2. **Join, then J1b.** B and the test writer pause. A applies J1b (section 13) with compile-only fixes elsewhere and lists the touched files. Ownership returns, and work resumes.
3. **A: data work**, in this order:
   1. v6 entities, the trip entities kept, the migration spec and `6.json`;
   2. the write boundary, `moveTasks` with the reminder shift, and deleting `moveTask`;
   3. checklist CRUD with atomic create, the Save diff that never writes checks, U-2 storage, and the progress subqueries;
   4. `TaskCompletionWriter` and I1 to I5;
   5. the series template sources, `changesSeries`, the generation copy, and the orphan sweep on every delete path;
   6. Lists: `setItemChecked` through `TaskCompletionWriter`, the kinds and `fromId`, import counts with the precedence rule, and no trip DAO use.
4. **Test writer, in parallel with step 3:** the migration, deadline and reminder-shift, checklist repository and recurrence tests, `ListLinkedTaskTest` with U-1, import, and the Rewritten and Amended lists.
5. **B: UI work:** navigation (no badge or counts), rows and header, the checklist editor (U-2, I3 and I5 notices, the "From" line), the conflict flows (U-3 and the reminder line), Lists, the Show guard, then texts and icons. Then J2.
6. **Test writer:** the view-model tests, `NavigationSemanticsAcceptanceTest`, header semantics, the compact row and the bounded picker.
7. **Finish:** a fix round, one full host build, the device route, docs, review and publication.

## 15. Documentation updates

- **DECISIONS.md:**
  - D-49 to D-58 as in plan 002.
  - The deadline entry now includes the reminder shift on deadline-changing moves, listed as an agent default in P-33.
  - P-32 records the schema v6, the C-2 table retention and the Room entity choice.
  - P-33 lists the defaults in section 3, without the badge or counts.
- **DESIGN.md:** as in plan 002, plus:
  - no badge;
  - a menu without counts;
  - the U-2 dialog, the I3 and I5 notices, the "From" line, and the reminder line in the conflict dialogs.
- **V1_SPEC.md:**
  - AC-78 to AC-109 and the supersession markers from plan 002, with AC-41 and D-38 also amended by AC-109.
  - **Upgrade note (finding 11):** "A shopping trip or checklist trip that was in progress before this update cannot be resumed or converted in the app. Its rows are kept unchanged in the database. A later update could show such a trip read-only or turn it into a task checklist; that is not built (owner answer U-4: the app was not live, so none are expected)."
- **DATA_MODEL.md:**
  - The v6 tables and rules, the atomic create, the orphan sweep, the series template sources and the reminder shift on moves.
  - The C-2 paragraph, using the upgrade note's wording, plus the fact that `deleteList` does not clean retained rows.
  - The grandfathering rule.
- **PRODUCT_SPEC, ARCHITECTURE (including `TaskCompletionWriter`), ROADMAP, README, AGENTS, CLAUDE:** as in plan 002.

## 16. Verification (one route per stable snapshot)

- **Host:** the README full build, `gradlew build` (host tests, lint and the Room schema check against `6.json`). Report the counts and any limitations.
- **Device, API 26 and API 36 emulators:**
  - **Automated:** `NavigationSemanticsAcceptanceTest`, `HeaderSemanticsAcceptanceTest`, `CompactRowAcceptanceTest` and the bounded-picker cases.
  - **Manual:**
    - an in-place upgrade from a PR #20 install (a List with a linked task, a Shopping list and a Checklist, no active trip);
    - the walkthrough (AC-94);
    - scheduling from "Dayflow features" and the two-way completion link;
    - the deadline regression (AC-95);
    - the Inbox and bulk conflicts, including one task with a reminder (AC-109);
    - the U-2 dialog;
    - navigation and the back stack;
    - "Packing" (AC-108);
    - linked-task reminder cancellation (AC-108).
- **Screenshots:** the header (current, next, previous and distant weeks), the tabs, the Profile menu, the checklist task and the compact row.
- **Layout checks:** 360 dp, 200% text, dark mode, and landscape with the keyboard open (AC-106).
- **Reporting:** device observations are kept separate from host tests. TalkBack is deferred.

## 17. Risks and rollback

Unchanged.

---

**Remaining gaps:**
- **The reminder shift on deadline-changing moves is my default, not the owner's.** It mainly reflects the ±6-day window rule. The alternative is to keep the reminder unchanged. With that alternative, a later repeat would be blocked inline until the reminder is moved back into the window, and the editor already does that. List it for owner review.
- **Not compile-verified (no commands ran):**
  - that the trip entities can stay without `@DeleteTable`;
  - that `onPostMigrate` runs inside the migration transaction;
  - the exact `when` sites the J1b mechanical fixes will touch.

  Implementer A confirms these at J1 and J1b.
- **Still unread code, covered by the new tests:**
  - `occurrenceRow` (the docs say generated rows use the Monday of the due date) and `moveToSeries`;
  - how the fakes share state today;
  - the Show-guard site in `WeeklyPlannerViewModel`.
