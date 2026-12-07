**Outcome:** Revision 002 is ready as a delta against 001-draft. It reflects U-1, U-2, U-3, U-4/C-2 and C-1. Every legacy-trip flow and interface is gone. The acceptance criteria are renumbered AC-78 to AC-108 (old AC-87 removed). It also settles the Room question and states what happens to each existing test. I wrote no files and ran no commands.

**Room 2.8.5 finding (summary):** Room's AutoMigration processor treats a table that is in `5.json` but not in `6.json` as deleted. That fails at compile time unless the spec annotates it `@DeleteTable`, and that annotation drops the table. So to keep the trip tables in an AutoMigration, their entities must stay in `@Database`. Full detail is in section 7.

---

# Plan 002 (final): amends 001-draft

This revision amends `plans/001-draft.md` with:
- the owner's answers U-1 to U-4 (`clarifications.md`);
- the coordinator's decisions C-1 and C-2 (`decisions.md`);
- acceptance of the navigation placement defaults as agent defaults pending owner review (P-33).

Sections 2, 4 and 5 are **unchanged**. Every other section is replaced in full below.

## 1. Goal and exclusions

**Goal (owner-approved pre-trial scope change, prompt 001).**
- Replace the weekly planner's shortcut chips with a bottom bar (Inbox, Weekly, a disabled third slot) and a top-left Profile menu.
- Add a relative-week label to the header.
- Reduce the list kinds to List and Checklist (a template).
- Let a task carry either notes or its own checklist, with automatic completion through the normal path.
- Allow a deadline only inside the task's assigned week.
- Make task rows compact.
- Carry forward the PR #20 audit items: import reporting, stale state, Show behind an open editor, and the device checks.
- Upgrade schema v5 to v6 without losing data.

**Exclusions:**
- No new destinations beyond Inbox, Weekly, the Profile menu and the three existing menu destinations.
- Categories and Profile settings are disabled entries only. There is no category management, account or settings screen.
- The disabled bar slot has no destination.
- No networking.
- No list sharing, prices, budgeting, pantry inventory, automatic shopping schedules, trip history or item quantities.
- No way to use a checklist outside the task editor.
- **No legacy-trip UI, view, discard or conversion (U-4, C-2).** Retained v5 trip rows are never shown.
- No daily or Today screen.
- No change to the reminder rules (D-40, P-24), recurrence generation (P-18, P-22) or the category catalog.
- Spoken TalkBack stays deferred.
- No Kordrun migration (W-1).

## 2. Current behavior

Unchanged.

## 3. Confirmed requirements, implementation choices and product decisions

**Confirmed by the owner:**
- Everything in prompt 001.
- U-1: manual complete ticks the outstanding items, and reopen unticks only the items the completing action ticked.
- U-2: both modes stay in the draft, Save confirms removal of the other mode's content, and only one mode is stored.
- U-3: one dialog for bulk-move conflicts.
- U-4: there are no live in-progress trips.

**Coordinator decisions (open to owner review):**
- C-1: existing deadline/week mismatches are grandfathered.
- C-2: no legacy-trip flow. The trip tables and rows are kept unchanged in v6.

**Reasonable implementation choices (no product impact):**
- The schema shape.
- AutoMigration with a spec, keeping the trip entities (see section 7).
- The interfaces in section 13.
- Client-generated checklist item IDs, so a retried save cannot duplicate items.
- Device-locale weekday names through an expect/actual, as `CalendarLocale` does today.

**Agent UX defaults (P-33, pending owner review):**
- Profile icon in the week-control row.
- An anchored dropdown for the Profile menu.
- A badge on the Inbox tab.
- The Review count shown in the menu.
- An outlined-circle glyph named "Unavailable" for the disabled slot.
- Back from the Inbox tab goes to Weekly.
- The checklist editor layout and copy, with every template item preselected.
- The editor's inline conflict state.
- The conflict copy.
- "Overdue" as a word on the row's second line.
- "Mon 7 Dec" on Inbox and Overdue rows.
- "7 Dec" on grandfathered rows.
- Disabled checkboxes on unsaved items.
- All new copy.

**Unresolved product decisions:** none.

## 4. Navigation model

Unchanged.

## 5. Week-header relative label

Unchanged.

## 6. List vs Checklist model

- **List** (`list`). PR #20 behaviour is unchanged (D-45, D-46, D-47; AC-58 to AC-65, AC-71):
  - direct check-off;
  - one linked task per item, and scheduling again opens it;
  - completion updates both ways;
  - Move up and Move down;
  - import;
  - safe unlinking.
- **Checklist** (`checklist`). A reusable template:
  - You can rename or delete it, add, edit, delete and reorder its items, and use "Add from tasks".
  - It has no check-off, scheduling or trips.
  - The former Shopping list and Checklist kinds both become this type. New list offers List and Checklist only.
  - The trip lock (D-48), trip operations and `TripScreen` are removed.
  - The task editor is the only place a template is used (section 8).
  - Editing or deleting a template never writes to task checklists.
- **Retained v5 trip rows (C-2).** The rows stay in `checklist_trips` and `checklist_trip_items`, unchanged and never shown.
  - Nothing in the app reads or writes them after the upgrade. `deleteList` no longer touches them, so a retained row of a deleted list stays as an orphan.
  - DATA_MODEL records that they are kept for recovery, and that showing or converting them would be a later forward change.

## 7. Schema v6 and migration (5 to 6)

| Change | Detail |
| --- | --- |
| `tasks.content_mode` | TEXT NOT NULL DEFAULT `'notes'`. Stable ids `notes` and `checklist` |
| `task_series.content_mode` | Same; the series template's mode |
| New `task_checklist_items` | Columns: `id` TEXT PK; `task_id` TEXT NOT NULL; `title` TEXT NOT NULL; `position` INTEGER NOT NULL; `checked_at` INTEGER NULL; `checked_by_completion` INTEGER NOT NULL DEFAULT 0 (U-1); `source_list_id` TEXT NULL; `source_item_id` TEXT NULL; `created_at` and `updated_at` INTEGER NOT NULL. Index (`task_id`, `position`) |
| New `series_checklist_items` | Columns: `id` TEXT PK; `series_id` TEXT NOT NULL; `title`; `position`; `source_list_id`; `source_item_id`; `created_at`; `updated_at`. Index (`series_id`, `position`) |
| `lists.kind` data | `UPDATE lists SET kind='checklist' WHERE kind='shopping'` |
| `checklist_trips`, `checklist_trip_items` | Kept in the schema, unchanged, rows untouched (C-2) |

**Data rules:**
- There are no foreign keys (the P-17 pattern), and source ids only record where an item came from.
- Every path that deletes task rows also deletes their checklist items in the same transaction. Those paths are `deleteTask`, delete-following, split and stop deletions, and `clearChainFrom`.
- Generation copies the series checklist template as unchecked items, but only for rows whose `insertOrIgnore` returned a row ID. This includes the background generation in P-24.

**Keeping the trip tables (Room 2.8.5).**
- The AutoMigration processor compares `5.json` with `6.json`. A table that is present in 5 but absent from 6 is a deleted table, and compilation fails unless the spec declares `@DeleteTable` (which drops it) or `@RenameTable`. No spec option keeps an unmapped table.
- A manual `Migration` could leave unmapped tables in place, because Room validates only declared entities. But `6.json` would then not record them, and later AutoMigrations would not know they exist.
- **Choice:** keep `ChecklistTripEntity` and `ChecklistTripItemEntity` in `@Database(entities = …)` with unchanged definitions, so `6.json` keeps both tables and their indexes. All trip DAO methods are removed, and Room needs none for the tables to exist. The implementer confirms at KSP compile time that no `@DeleteTable` is required.

**Mechanism.**
- Room's `AutoMigration(5, 6, spec = Migration5To6Spec::class)`. The generated part is two `ALTER TABLE … ADD COLUMN … DEFAULT` statements and two new tables with their indexes, with no table rebuild. The spec's `onPostMigrate` runs the kind UPDATE.
- If the post-migrate step does not run inside the migration transaction, fall back to a manual `Migration(5, 6)` matching `6.json`. The migration test validates either one.
- Destructive fallback stays off. Commit `6.json`.

**Preserved:**
- every list id, name and timestamp;
- every item id, title, position, `checked_at` and `linked_task_id`, including dangling links (W-4);
- every trip and trip-item row and column;
- every task and series field, with mode `notes`.

The only intended data change is relabelling `shopping` to `checklist`; the shopping wording goes away by owner direction.

## 8. Task notes vs checklist, ownership and completion

- **Editor order:** Title, Category, Notes/Checklist, Week, Due date, Repeat, Reminder, Delete. A Notes | Checklist segmented choice takes the Notes slot. New tasks default to Notes.
- **Choosing a checklist (new task, or attaching one to an existing task):**
  - A template dropdown listing Checklist templates, or "None".
  - Template items with selection boxes, all preselected (default), plus "Select all" and "Clear".
  - An "Add item for this task" field, using the D-11/D-12 title rule.
  - A "Will attach (N)" summary showing exactly what Save stores, in order: the selected template items, then the one-off items.
  - An empty checklist can be saved.
- **Editing an existing checklist task:**
  - Ticks are written immediately. Closing and reopening the task, or restarting the app, resumes the progress. A tick on its own never triggers "Discard changes?".
  - Adding, removing or renaming items, and attaching a different template, are draft changes stored on Save.
  - Items that have not been saved yet have disabled checkboxes (default).
- **Ownership:**
  - Items belong to one task.
  - Two tasks made from the same template get distinct item IDs and independent progress.
- **Recurrence:**
  - A repeating checklist task keeps its template in `series_checklist_items`, and each generated occurrence gets its own unchecked copy.
  - A change to the checklist's structure counts as a content change. "This occurrence" changes only that row. "This and following" updates the template and replaces later unfinished occurrences (U-2 of D-36).
  - Ticks never ask for a scope.
- **Mode switching (U-2):**
  - Both modes' content stays in the draft while you switch back and forth.
  - When the other mode holds content (non-blank notes, or any checklist item), Save asks "Remove the notes?" or "Remove the checklist? 2 of 5 items are checked.", with Keep editing and Remove and save.
  - Only the selected mode is stored. Choosing Remove and save clears `tasks.notes`, or deletes the task's checklist items, in the same transaction as the edit.
- **Completion semantics.** Each rule runs in one repository transaction using the existing complete and reopen statements. So the D-17 no-ops, `reopened_at`, History, reminder reconciliation and any linked List item all follow automatically.
  - **I1, auto-complete.** A tick that leaves a non-empty checklist fully checked completes an unfinished task. The completing item gets `checked_by_completion = 1`.
  - **I2, auto-reopen.** Unticking an item on a completed task reopens it and clears every flag.
  - **I3.** An empty checklist never completes automatically, and removing items never completes a task.
  - **I4, manual paths (U-1).** These are the checkbox, swipe, due overview, Inbox, and checking or unchecking a linked List item.
    - Complete ticks every outstanding item and flags it.
    - Reopen unticks the flagged items and clears the flags. Items the user ticked stay ticked.
    - Invariant: a completed task has every item checked.
    - Edge: a task completed with nothing outstanding (all items already ticked) has no flags, so a reopen leaves every item ticked.
  - **I5, editor.** Adding items to a completed task reopens it on Save. The editor says so before you save (default).
- **Retry and restart:**
  - Operations are idempotent by target state. Ticking an item that is already ticked returns Unchanged and does not complete the task again.
  - Client-side item IDs mean a retried edit-save never duplicates items.
  - Transactions are atomic, so a restart sees either the state before the operation or after it.
  - A failed tick shows "Couldn't update “{title}”." with Retry.

## 9. Week-bounded deadlines

- **Rule (pure, shared):** `deadlineFitsWeek(week, due)` is true when `week == null || due == null || week.date <= due <= week.endDate`.
- **Write boundary.** `validateTaskDraft(draft, stored)` is used by `TaskRepository` and by the fakes.
  - `createTask`, and any `editTask` that changes the week or the due date, reject a violation with `TaskInputRejected(DueOutsideWeek)`. The error belongs to the DUE_DATE field, focus follows D-29, and nothing is written.
  - `moveTasks(ids, week, deadlines)` checks, inside its transaction, every task whose week changes. An unresolved or invalid choice returns `DeadlineConflicts` and writes nothing. This also catches stale snapshots.
  - Moving a task to the Inbox never conflicts.
- **Pickers.**
  - For a task with a week, the due-date picker and the repeat's first-date picker allow only that week's Monday to Sunday, and open on that month.
  - Today and Tomorrow are disabled when they fall outside the week.
  - For an Inbox task the pickers stay unbounded, and a repeat still sets the week of the first date (AC-38).
- **Changing the week in the editor** (arrows, Schedule, Move to Inbox) never changes the due date. When the result conflicts:
  - The Due date row shows "Deadline {Fri 11 Dec} is outside {range}.".
  - It offers Pick date (bounded, preselected on the same weekday) and Clear (hidden for repeating tasks).
  - Save is blocked and focuses that row.
  - Cancel and Back use the discard flow, so the stored task is preserved.
- **Inbox Schedule, or a move of a single task:** a dialog offers "Choose date" (bounded picker), "Clear deadline" and "Cancel". Cancel returns to the chooser and writes nothing.
- **Bulk move in Review (U-3).** One dialog: "{N} tasks have deadlines outside {range}."
  - "Use the same weekday in {range}" applies to every conflicting task, repeating ones included.
  - "Clear deadlines" appears only when no conflicting task belongs to a series.
  - "Cancel" writes nothing for any selected task.
  - Tasks without a conflict move only together with a confirmed resolution, in the same transaction.
- **Recurrence.**
  - Generated rows get `week = Monday(due)` by construction. A property test covers generation, split, re-enable, adoption, catch-up and the horizon.
  - Moving an occurrence needs a date in the destination week. Clear is not offered, because a repeat requires a deadline.
  - A moved row keeps its `occurrence_date`, series and reminder, counts as individually changed (U-2 of D-36), and is never regenerated.
- **Existing v5 mismatches (C-1).**
  - The upgrade writes nothing.
  - Writes that change neither week nor due date keep the mismatch: complete, reopen, title, notes or checklist edits, ticks and delete.
  - Writes that change either one must satisfy the rule.
  - The row shows "7 Dec", never a bare weekday, spoken as "Due Monday 7 December, outside this week".
  - The editor shows the conflict notice.
  - Recurrence is unaffected.
- **Superseded:** parts of D-34, D-36, D-37 and D-38, and AC-20's reverse independence. AC-24's cross-week "Due today" example now needs an Inbox task or a grandfathered row; overdue tasks from earlier weeks still appear.
- **Compact rows.**
  - Weekly category and Review rows show the title on the left. The trailing short weekday uses the device locale; it never wraps or truncates, and the title wraps instead. The bell stays.
  - The second line shows "Overdue" (error colour, unfinished tasks past their date), "Notes" or "Checklist · 1/3".
  - A task without a deadline shows no weekday.
  - Inbox rows and Overdue overview rows show "Mon 7 Dec", with the year when it differs.
  - Rows in the Due today overview show no date (P-21 b). History is unchanged.

## 10. Carry-forward items

- **Import reporting.** `ItemsImported(added, skippedAlreadyOnList, skippedRepeatedInSelection, missing)` counts tasks, so `added + skippedAlreadyOnList + skippedRepeatedInSelection + missing = |taskIds|`.
  - Default copy: "Added 2 items. Skipped 2: 1 already on the list, 1 repeated in your selection.", plus "1 task no longer exists." when relevant.
  - Supersedes P-31 (8) and (11).
- **Show vs an open editor.**
  - Opening any editor dismisses the visible snackbar.
  - `onMessageAction(Show)` is ignored while `editor != null`. This applies to "Saved to", "Scheduled in", "Moved N" and "Saved to Inbox".
  - Supersedes P-31 (11).
- **Stale state:**
  - Scheduling a deleted item, or one that is already linked: existing results.
  - Importing into a deleted list: "This list no longer exists." and no write. Tasks deleted meanwhile are reported as missing.
  - Adding a List item to a deleted list: a message, with the typed text kept.
  - Adding a one-off item in an editor whose task was deleted: Save returns TaskNotFound, shows "This task no longer exists." and writes nothing.
  - A template deleted while the editor is open: the drafted items still attach.
  - A move whose conflicts changed after the chooser opened: `DeadlineConflicts`, and the dialog shows again with fresh data.

## 11. Recorded answers (no open questions)

| Draft question | Answer | Effect |
| --- | --- | --- |
| Q1, manual complete and reopen | U-1 (owner): A | Section 8 I4; `checked_by_completion` column; AC-92 |
| Q2, mode switching | U-2 (owner): A | Section 8; AC-93 |
| Q3, v5 mismatches | C-1 (coordinator, open to owner review): A | Section 9; AC-101 |
| Q4, bulk conflicts | U-3 (owner): A | Section 9; AC-99 |
| Q5, legacy trip | U-4 (owner: "The app is not live yet, so there shouldn't be any") and C-2 | No trip UI or flow; tables and rows kept; draft AC-87 removed; sections 6, 7 and 13 |
| Navigation placement (no reference app) | Agent defaults accepted pending owner review | P-33; screenshots support the review |

## 12. Acceptance criteria (V1_SPEC AC-78 to AC-108)

Draft AC-87 (legacy trip) is removed, and draft AC-88 to AC-109 are renumbered AC-87 to AC-108.

**Navigation and header**

- **AC-78 (D-01, AC-01):**
  - A cold launch opens Weekly on the current week.
  - The bottom bar shows Inbox (left), Weekly (middle, selected) and a right item that looks disabled, exposes disabled semantics and does nothing when tapped.
  - The bar appears only on Weekly and Inbox.
- **AC-79:**
  - Browsing to 14 to 20 Dec 2026, then Inbox, then Weekly shows 14 to 20 Dec 2026.
  - System Back on Inbox shows Weekly.
  - Add on the Inbox saves a task with no week (AC-35). Add on Weekly uses the displayed week (AC-15).
- **AC-80:**
  - The Profile icon (top left, named "Profile") on Weekly and Inbox opens exactly: Lists, Completion history, Review unfinished tasks, Categories, Profile settings.
  - The first three open their screens.
  - Categories and Profile settings are disabled visually and semantically, and tapping them does nothing.
  - Review opens even with zero unfinished tasks.
  - Back or a tap outside closes the menu without navigating.
- **AC-81:**
  - Back from the Lists overview, History or Review returns to the tab the menu was opened from, with the same week. Test this after browsing away from the current week.
  - From a list's detail, Back goes to the overview, then to the tab.
  - An editor opened from any of these screens closes back to it with the week unchanged.
- **AC-82 (supersedes the AC-34, AC-39 and AC-57 entry points):** the weekly list shows no Inbox, Review, History or Lists chips. The due overview still follows AC-23.
- **AC-83 (amends AC-18):**
  - "Current week", "Next week" and "Previous week" appear under the range for 0, +1 and −1 weeks. Two or more weeks away, only the range shows.
  - With today = Wed 30 Dec 2026: 4 to 10 Jan 2027 shows "Next week", and 21 to 27 Dec 2026 shows "Previous week".
  - With today = Mon 4 Jan 2027: 28 Dec 2026 to 3 Jan 2027 shows "Previous week".
  - The arrows and tap-to-return are unchanged.
  - At 200% text the range breaks only after the dash, with the label below.
  - The accessible name is the range, then the label, then the return action.

**Lists, Checklists and migration**

- **AC-84 (AC-58 to AC-65 and AC-71 preserved):**
  - New list offers only List and Checklist.
  - A List keeps check-off, one linked task per item, scheduling again opening that task, completion updating both ways, Move up and Move down, import and safe unlinking.
- **AC-85 (supersedes AC-66 to AC-70, AC-72 and the trip parts of AC-75 and AC-76):**
  - A Checklist supports rename, delete, add, edit, delete, reorder and import, with no check-off, trips or scheduling.
  - Editing or deleting a template, or its items, leaves every task checklist's titles, order, count and checks unchanged.
- **AC-86 (migration; AC-73 pattern).** Start from a v5 fixture containing:
  - one list of each kind, with item positions;
  - a linked item whose task is completed, and one whose task is unfinished;
  - a checked unlinked item;
  - a dangling link;
  - a shopping list with an `in_progress` trip (one skipped row, one bought row, one extra);
  - a checklist with a `preparing` trip.

  After the upgrade to v6:
  - every list, item and trip-item column is unchanged, except that the kinds `shopping` and `checklist` both read `checklist`;
  - every trip and trip-item row is byte-identical, and no screen or Lists read exposes them;
  - every task and series field is unchanged, with `content_mode = 'notes'`;
  - the new tables are empty;
  - upgrades from v1, v2, v3 and v4 through to v6 pass;
  - `6.json` is committed and still contains both trip tables;
  - destructive fallback is off;
  - a file stamped version 7 fails with Room's missing-migration error and keeps every row.

**Task checklists**

- **AC-87:**
  - The editor offers Notes | Checklist in the Notes slot, with the field order from section 8.
  - Checklist mode offers a template, all its items preselected, toggling, Select all, Clear and one-off items. A blank item or one over 200 code points is rejected inline and the text is kept.
  - "Will attach (N)" matches the items Save stores, in the same order.
- **AC-88:** two tasks made from "Usual groceries" have no item IDs in common. A tick in one changes neither the other task nor the template.
- **AC-89 (recurrence):**
  - Each generated occurrence of a weekly checklist task gets its own unchecked copy, including occurrences generated in the background.
  - A tick affects one occurrence only.
  - "This and following" changes the template and the later unfinished occurrences; "This occurrence" changes only that row.
  - No checklist rows are orphaned after a split, stop, delete-following or re-enable.
- **AC-90:**
  - Ticks in an existing task's editor are stored without Save and survive closing the task, reopening it and a force-stop.
  - A tick on its own causes no discard prompt.
  - The row shows "Checklist · 1/3".
- **AC-91 (auto rules; AC-43, AC-44, AC-49, AC-64).** Ticking the last unchecked item of a non-empty checklist:
  - sets `completed_at` once;
  - adds one History entry;
  - cancels the task's alarm and notification;
  - shows a linked List item as checked.

  Unticking an item reopens the task: `reopened_at` is set, the History entry is gone and the linked item shows unchecked. An empty checklist never completes automatically, and removing items never completes a task.
- **AC-92 (U-1).** Applies to the checkbox, swipe, due overview, Inbox and checking a linked List item.
  - Complete ticks the outstanding items.
  - Reopen unticks exactly the items the completing action ticked. After an auto-completion, that is the last item ticked.
  - After every path, a completed task has all its items checked.
  - A retry after an injected failure, and a database reopen, both give the state of one successful call.
- **AC-93 (U-2):**
  - Switching modes keeps both kinds of content in the draft.
  - If the other mode holds content, Save asks "Remove the notes?" or "Remove the checklist? N of M items are checked.".
  - Keep editing writes nothing. Remove and save stores only the selected mode.
  - A clean switch back writes nothing.
- **AC-94 (walkthrough, verbatim):** "Configure “Usual groceries” with bread, eggs and yogurt. Attach bread and eggs to a Thursday shopping task, add coffee only for Thursday, check bread, close and reopen the task, then check eggs and coffee. Verify Thursday completes once and appears in History. Open a second task using the same template: bread, eggs and yogurt are available unchecked, and coffee is absent. Separately schedule an idea from “Dayflow features” and verify the existing two-way completion link."

**Week-bounded deadlines and rows**

- **AC-95 (supersedes AC-20's independence; amends AC-24's example):**
  - For the week 30 Nov to 6 Dec 2026, a deadline of Mon 7 Dec 2026 is rejected by `createTask` and `editTask` (`DueOutsideWeek`, no write, `updatedAt` unchanged).
  - For the week 7 to 13 Dec 2026, Mon 7 Dec is accepted.
  - For the week 30 Nov 2026, Sun 6 Dec is accepted and Sun 29 Nov is rejected.
  - An Inbox task accepts any date.
- **AC-96:**
  - For a task with a week, the due-date and first-repeat pickers allow only that week's Monday to Sunday.
  - Today and Tomorrow are disabled outside the week.
  - Inbox pickers are unbounded.
- **AC-97:**
  - A week change in the editor that creates a conflict shows the inline conflict.
  - Save is blocked and focuses the Due date row.
  - The options are Pick date (bounded), Clear (tasks that do not repeat only) and Cancel/Discard. Discard leaves the stored task byte-identical.
- **AC-98 (amends AC-36):**
  - Scheduling an Inbox task into a week that excludes its deadline offers Choose date, Clear deadline and Cancel.
  - Cancel leaves the task in the Inbox with its deadline and `updatedAt` unchanged.
  - Choose date and Clear deadline store a valid pair.
- **AC-99 (U-3; amends AC-41):**
  - A bulk move with conflicts shows one dialog: "Use the same weekday in {range}", "Clear deadlines" (only when no conflicting task belongs to a series) and Cancel.
  - Cancel writes nothing.
  - "Use the same weekday" moves every selected task in one transaction, and each conflicting task gets the same weekday in the destination week.
  - When a conflict appears after the chooser opened, `moveTasks` writes nothing and returns `DeadlineConflicts`.
- **AC-100 (amends AC-42 and D-36):**
  - Every generated occurrence satisfies the rule.
  - Moving an occurrence needs a date in the destination week, with no Clear option.
  - The moved occurrence keeps its `occurrence_date`, series and reminder.
  - No duplicate appears after browsing, a relaunch or a database reopen.
- **AC-101 (C-1):**
  - The upgrade changes no week and no deadline.
  - A grandfathered row shows "7 Dec", never a bare weekday.
  - Writes that change neither week nor due date succeed and keep the mismatch.
  - A write that changes either one must be valid.
- **AC-102 (amends AC-21 for weekly rows):**
  - The weekday sits at the trailing edge of the title line, with notes or checklist progress beneath.
  - A task without a deadline shows no weekday.
  - A 200-code-point title at 200% text and 360 dp width keeps the weekday fully visible.
  - Inbox and Overdue rows show the weekday, day and month. Due today overview rows show no date.

**Carry-forward items**

- **AC-103 (supersedes P-31 (8)):** with "Bread" already on the list, importing tasks titled Bread, Eggs, Eggs and Milk plus one deleted task adds Eggs and Milk. The report says 1 already on the list, 1 repeated and 1 missing, and the section 10 equation holds.
- **AC-104:**
  - Opening an editor dismisses a visible snackbar that has a Show action.
  - A Show action that arrives while an editor is open changes neither the week nor the destination.
- **AC-105:** each stale case in section 10 shows its stated message and makes no unintended write.
- **AC-106 (device):**
  - Screens: Weekly, Inbox, the Profile menu, the Lists overview, a List, a Checklist template, the editor in Checklist mode with the one-off field focused, and the conflict dialog.
  - Conditions: 360 dp width, 200% text, dark mode, and landscape with the keyboard open.
  - The item being edited and the action that finishes the task (Save or Add) stay reachable.
- **AC-107 (AC-52, AC-74):** the merged manifest has no `INTERNET` permission, and every new flow works offline and survives a restart.
- **AC-108 (device):**
  - A non-shopping checklist ("Packing") is used in a task.
  - Completing the task linked to a List item, while it has an active reminder, cancels the alarm (checked with `dumpsys alarm`) and posts no notification.

## 13. Code map, ownership, settled interfaces and existing tests

### Join J1: settled interfaces

Implementer A lands these signatures first, compiling, with stub bodies allowed. Implementer B and the test writer start from J1.

**`task/TaskChecklist.kt` (new):**
- `ChecklistItemId` (value class, `random()`).
- `TaskContentMode(id)`: `NOTES("notes")`, `CHECKLIST("checklist")`, `fromId`.
- `ChecklistItem(id, title, position, checkedAt, sourceListId: String?, sourceItemId: String?)`.
- `ChecklistProgress(done, total)`.
- `TaskChecklist(taskId, items)`.
- `ChecklistDraftItem(id, title, sourceListId, sourceItemId)`.

**`task/DeadlineRule.kt` (new):**
- `WeekStart.contains(date)`.
- `deadlineFitsWeek(week, due)`.
- `validateTaskDraft(draft, stored: Task?): List<TaskInputError>`, which grandfathers per C-1.
- `sealed DeadlineChoice { Clear; SetTo(date) }`.

**`task/Task.kt`:**
- `Task` gains `contentMode = NOTES` and `checklistProgress: ChecklistProgress? = null`.
- `TaskDraft` gains `contentMode = NOTES` and `checklist: List<ChecklistDraftItem> = emptyList()`.

**`task/TaskInputValidation.kt`:**
- Fields: TITLE, CATEGORY, NOTES, CHECKLIST, DUE_DATE.
- New errors: `ChecklistItemBlank(index)`, `ChecklistItemTooLong(index, cp, max)`, `DueOutsideWeek(week, due)`.

**`task/TaskResults.kt`:**
- `MoveTasksResult` becomes sealed: `TasksMoved(moved, missing)` and `DeadlineConflicts(conflicts: List<Task>, missing)`.
- New `ChecklistItemResult`: `ChecklistItemUpdated(task, item)`, `ChecklistItemUnchanged(task, item)` and `ChecklistItemNotFound(id)`.

**`data/TaskOperations.kt`:**
- New: `observeTaskChecklist(id): Flow<TaskChecklist?>`.
- New: `observeChecklistTemplates(): Flow<List<ChecklistTemplate>>`.
- New: `setChecklistItemChecked(id, checked): ChecklistItemResult`.
- Changed: `moveTasks(ids, week, deadlines: Map<TaskId, DeadlineChoice> = emptyMap())`.
- `createTask(draft)` and `editTask(id, draft, scope)` keep their signatures. The contract documents the week rule and grandfathering, the checklist diff (by item ID), the U-2 single-mode storage, and the U-1 complete and reopen semantics.

**`lists/ListModels.kt`:**
- `ListKind {LIST("list"), CHECKLIST("checklist")}`.
- `ListSummary(list, itemCount)`; `tripPhase` is removed.
- `ListDetail(list, items)`; `trip` is removed.
- New `ChecklistTemplate(listId, name, items: List<TemplateItem(id, title)>)`.
- Removed: `TripId`, `TripItemId`, `TripPhase`, `Trip` and `TripItem`.

**`lists/ListResults.kt`:**
- `ItemsImported(added, skippedAlreadyOnList, skippedRepeatedInSelection, missing)`.
- `TripResult` and all trip outcomes are removed.

**`data/ListOperations.kt`:** remove `startTrip`, `setTripItemSkipped`, `addTripExtra`, `removeTripExtra`, `setTripPhase`, `setTripItemBought` and `finishTrip`, and the trip-lock preconditions.

### Implementer A: data and domain

- The J1 files above.
- `data/DayflowDatabase.kt`: version 6; `AutoMigration(5, 6, spec)`; trip entities kept.
- New `data/TaskChecklistEntities.kt` and the checklist DAO methods.
- `TaskEntity.kt`, `TaskSeriesEntity.kt`, `TaskDao.kt`, `TaskMapping.kt`.
- `TaskRepository.kt`: write boundary, checklist transactions, generation copy, delete paths, U-2 mode storage.
- `ListEntities.kt`: trip entities unchanged, comments updated; `ListSummaryRow` drops `trip_phase`.
- `ListDao.kt`: trip queries removed; `deleteList` no longer deletes trip rows.
- `ListMapping.kt`, `ListRepository.kt`.
- `schemas/.../6.json`.

### Implementer B: view models and UI

- `App.kt`.
- In `planner/`:
  - **Changed:** `WeeklyPlannerViewModel.kt` (tabs, menu, back, Show guard, conflict flows, checklist editor state, immediate ticks, U-2 confirmation), `PlannerUiState.kt`, `PlannerRows.kt` (`PlannerShortcut` removed), `WeeklyPlannerScreen.kt`, `TaskEditorScreen.kt`, `InboxScreen.kt`, `InboxRows.kt`, `ReviewScreen.kt`, `ReviewRows.kt`, `HistoryScreen.kt`, `WeekLabels.kt`, `WeekChooserSheet.kt`, `PlannerText.kt`, `PlannerIcons.kt`.
  - **New:** `BottomBar.kt`, `ProfileMenu.kt`, `ChecklistEditorSection.kt`, `DeadlineConflictDialog.kt`, an expect `WeekdayNames.kt` and its androidMain actual.
- In `lists/ui/`:
  - Delete `TripScreen.kt`.
  - Change `ListsViewModel`, `ListsUiState`, `ListDetailScreen`, `ListsOverviewScreen`, `ListDialogs`, `ListsText` and `ListsRows`. That means removing trips, offering two kinds, and the new import message.

### Test writer: existing tests

The test writer owns all of `commonTest`, `androidHostTest` and `androidDeviceTest`.

**Deleted:**
- `androidHostTest/data/ListTripRepositoryTest.kt` (trips removed).
- `commonTest/planner/PlannerRowsShortcutsTest.kt` (shortcut row removed).

**Rewritten (behaviour changes in their subject):**
- `commonTest/testing/FakeTaskOperations.kt`: new operations, week rule, checklists, U-1 and U-2, sealed move result.
- `commonTest/testing/FakeListOperations.kt`: trips removed, two kinds, import counts.
- `androidHostTest/data/ListOperationsParityTest.kt`.
- `androidHostTest/data/ListTestSupport.kt` (trip helpers removed).
- `androidHostTest/data/ListRepositoryTest.kt` (trip lock and kinds).
- `androidHostTest/data/ListPersistenceTest.kt` (trip persistence removed).
- `androidHostTest/data/ListImportTest.kt` (counts).
- `commonTest/lists/ui/ListsViewModelTest.kt`.
- `commonTest/lists/ui/ListsRowsTest.kt`.
- `commonTest/planner/WeeklyPlannerListsTest.kt` (entry through the Profile menu, Back to the originating tab, Show guard).
- `commonTest/planner/WeekHeaderLabelsTest.kt` (relative label and accessible name).
- `androidDeviceTest/acceptance/HeaderSemanticsAcceptanceTest.kt`.
- `androidHostTest/data/TaskDeadlineRepositoryTest.kt`: the tests `weekAndDueDateAreIndependent` and `editingDueKeepsWeekAndEditingWeekKeepsDue` become rule tests, and the cross-week due-query fixtures become Inbox tasks or grandfathered rows.

**Amended (kept, with targeted edits):**
- `TaskMigrationTest`, `TaskMigrationV3Test`, `TaskMigrationV4Test`, `ListMigrationV5Test`: target v6, the newer-version stamp becomes 7, and `content_mode` is asserted.
- `TaskMoveReviewRepositoryTest`, `TaskInboxRepositoryTest`, `TaskOperationsParityTest`: sealed move result and conflict cases.
- `WorkedExampleIntegrationTest`: move result.
- `ListLinkedTaskTest`: kinds.
- `TaskMappingTest`: mode mapping.
- `TaskInputValidationTest`: new fields.
- `WeeklyPlannerEditorWeekControlsTest`: inline conflict.
- `WeeklyPlannerInboxTest`, `WeeklyPlannerReviewTest`: chooser conflicts; Review always reachable.
- `WeeklyPlannerEditorTest`: the field order.
- `WeeklyPlannerDueOverviewTest`, `PlannerRowsDueTest`: the cross-week "due today" fixtures become Inbox tasks or grandfathered rows.
- `PlannerTextTest`, `PlannerIconsTest`: shortcut texts removed, new texts and icons added.
- `EditorValidationAcceptanceTest`, `MondayFirstDatePickerAcceptanceTest`: navigation, and the bounded picker's dates.

**Kept (compile fixes only).** Any fixture written through `createTask` or `editTask` with a deadline outside its week is fixed by the convention below.
- `CategoryTest`, `TaskOrderingTest`, `TaskTest`, `WeekStartTest`, `TaskGroupingTest`, `PlannerRowsTest`.
- `WeeklyPlannerCreationTest`, `WeeklyPlannerExpansionTest`, `WeeklyPlannerValidationFocusTest`, `WeeklyPlannerWeekNavigationTest`, `WeeklyPlannerCompletionTest`, `WeeklyPlannerDeletionTest`.
- `DueLabelTest` (`formatDueLabel` stays for History and notifications), `WeekLabelsTest`.
- `WeeklyPlannerGenerationTest`, `WeeklyPlannerRecurrenceTest`, `WeeklyPlannerHistoryTest`, `WeeklyPlannerOpenTaskTest`, `WeeklyPlannerReminderTest`.
- `DayBoundaryTest`, `OccurrenceTest`, `RecurrenceTest`, `TaskOrderingDueDateTest`, `DayflowThemeTest`, `ListValidationTest`, `EditorScopeTest`, `ReminderTest`, `TestClock`.
- `WeeklyPlannerRepositoryIntegrationTest`, `RecurrenceReviewRegressionTest`, `RecurrenceTestSupport`, `TaskSeriesOperationsTest`, `TaskStoragePersistenceTest`, `TaskStorageTestSupport`, `MondayFirstLocaleTest`.
- `TaskHistoryRepositoryTest`, `TaskOccurrenceGenerationTest`, `TaskReminderRepositoryTest`, `TaskReopenedAtRepositoryTest`, `TaskRepositoryTest`, `TaskSeriesChainTest`, `TaskSeriesReminderTest`, `TrialReadinessTestSupport`.
- All five `reminder/*` host tests.
- `AcceptanceHostActivity`, `AcceptanceSupport`, `HarnessSmokeTest`, `RetryAcceptanceTest`.

**Fixture convention.**
- Use a valid week and deadline pair wherever the test is not about cross-week reads.
- For cross-week reads, use an Inbox task, or insert a raw grandfathered row through a new host helper, `insertLegacyRow` in `TaskStorageTestSupport` (owned by the test writer).
- If a test in the Kept list needs more than this convention, the test writer records the reason in the result.

**New test files:**
- Host: `TaskMigrationV6Test`, `TaskDeadlineWeekRepositoryTest`, `TaskChecklistRepositoryTest`, `TaskChecklistRecurrenceTest`, `ChecklistCompletionReminderTest` (with the reconciler).
- Common: `DeadlineRuleTest`, `CompactDueLabelTest`, `WeeklyPlannerNavigationTest`, `WeeklyPlannerChecklistEditorTest`, `WeeklyPlannerDeadlineConflictTest`, `WeeklyPlannerShowGuardTest`.
- Device: `CompactRowAcceptanceTest`, plus bounded-picker cases.

**Join J2.** B publishes the view-model function and state names. The view-model tests start after that.

## 14. Ordered steps

1. **A: J1 signatures.** Then the test writer updates both fakes, the parity scaffolding and the Deleted list. B starts navigation and the header, which do not depend on data changes.
2. **A: data work,** in this order:
   1. v6 entities, the trip entities kept, the migration spec and `6.json`;
   2. the write boundary and `moveTasks`;
   3. checklist CRUD, the U-1 rules and U-2 storage;
   4. the generation copy;
   5. the delete paths;
   6. the Lists simplification (trips and lock removed, kinds, import counts).
3. **Test writer, in parallel:**
   - `TaskMigrationV6Test` (AC-86, including trip-row preservation, the upgrade chains and the version-7 stamp);
   - `DeadlineRuleTest` and the repository rule tests (AC-95, AC-101);
   - checklist repository tests (AC-88 to AC-92, retry, reopen, orphans, reminders);
   - the recurrence invariant (AC-100);
   - import counts (AC-103);
   - the Rewritten and Amended lists.
4. **B: UI work:** navigation, rows and header, the checklist editor including the U-2 dialog, conflict flows including the U-3 dialog, the Lists simplification, the Show guard, then texts and icons. Then J2.
5. **Test writer: view-model and device tests:**
   - view-model tests for AC-78 to AC-83, AC-93, AC-97 to AC-99, AC-104 and AC-105;
   - device tests: header semantics, the compact row at font scale 2, the bounded picker.
6. **Joint finish:** a fix round, then one full host build, the device route, docs (section 15), review and publication.

## 15. Documentation updates

- **DECISIONS.md:**
  - Owner-approved D-49 to D-58: navigation; the relative label; List vs Checklist; task checklists; completion semantics (U-1); mode switching (U-2); week-bounded deadlines, including the bulk dialog (U-3); compact rows; import reporting; Show vs an open editor.
  - Each entry cites prompt 001, U-1 to U-4, C-1 or C-2 as applicable.
  - What they supersede:
    - S-05 and P-26 (shortcut row);
    - P-31 (1), (6), (7), (8), (10) and (11);
    - D-33's relative-label part;
    - D-43, D-44 and D-48;
    - D-42's trip wording;
    - D-34, D-36 and D-37 where they say the deadline is independent of the week;
    - D-38's "keeps the deadline".
  - New P-32 (schema v6, the C-2 table retention, the Room entity choice) and P-33 (UI defaults pending review).
- **DESIGN.md:**
  - A new Navigation section.
  - The Weekly planner table: header with profile and label, shortcut row removed, row layout.
  - Task editor: Notes | Checklist, the U-2 dialog, the conflict state.
  - Lists: List and Checklist template; trip rows and screens removed.
  - Interaction: the single and bulk conflict dialogs.
  - Adaptation item 8, and the status lines.
- **V1_SPEC.md:**
  - A new section with AC-78 to AC-108.
  - Supersession markers on AC-18, 20, 21, 24, 34, 36, 39, 41, 42, 57, 66 to 72, 75 and 76.
  - An upgrade note: trip rows are retained and not shown.
- **PRODUCT_SPEC.md:** rewrite FR-18 to FR-21; add FR-22 (navigation) and FR-23 (task checklists).
- **DATA_MODEL.md:**
  - The v6 tables, mode columns and rules.
  - The 5-to-6 migration policy, saying that `checklist_trips` and `checklist_trip_items` keep their v5 rows, are not read or shown, are not cleaned by `deleteList`, and that showing or converting them would be a later forward change (C-2).
  - The grandfathering policy (C-1).
- **ARCHITECTURE.md:** screen state (tabs and back), the TaskOperations and ListOperations tables, source layout.
- **ROADMAP.md:** the v1.1 contents line.
- **README.md, AGENTS.md, CLAUDE.md:** scope lines. "Shopping lists and checklists with reusable trips" becomes "Lists, and Checklist templates used inside tasks; a Profile menu whose Categories and Profile settings entries are disabled (no account screens)".

## 16. Verification (one route per stable snapshot)

- **Host:** the README full build, `gradlew build`, which runs the host tests, lint and the Room schema export check against `6.json`. Report the counts and any limitations. The workflow tooling validation runs only if workflow files change (not expected).
- **Device, API 26 and API 36 emulators:**
  - An in-place upgrade from a PR #20 (v5) install holding a List with a linked task, a Shopping list and a Checklist, with no active trip (U-4). Check the kinds, items, links and completion afterwards. Preservation of trip rows is host-tested only.
  - The walkthrough (AC-94).
  - Scheduling from "Dayflow features" and the completion link both ways.
  - The deadline regression through the UI (AC-95).
  - The bounded picker.
  - The Inbox schedule conflict, and the bulk Review conflict (U-3).
  - The U-2 mode-switch dialog.
  - Navigation and the back stack, keeping the selected week.
  - A "Packing" checklist (AC-108).
  - A linked task with an active reminder, cancelled on completion (AC-108).
- **Screenshots:**
  - the header on the current, next, previous and a distant week;
  - the tabs;
  - the Profile menu;
  - a checklist task in the editor;
  - the compact deadline row, including a long title at 200% text.
- **Display checks:** 360 dp width, 200% text, dark mode, and landscape with the keyboard open (AC-106).
- **Reporting:** the audit separates device observations from host tests. TalkBack is deferred.

## 17. Risks and rollback

**Risks:**
- Room behaviour:
  - Whether the AutoMigration spec's `onPostMigrate` runs inside the migration transaction. Mitigated by the migration test and the manual-Migration fallback.
  - Whether keeping the trip entities, with no DAO use, compiles without `@DeleteTable`. Confirmed at KSP time.
- Data:
  - Orphaned checklist rows on one of the many series delete paths. Mitigated by an orphan-sweep assertion in the series tests.
  - Copying checklists for generated rows whose insert was ignored.
  - The U-1 flag bookkeeping.
  - Retained trip rows becoming orphans when their list is deleted. Accepted (C-2), and none are expected (U-4).
- UI:
  - Size and merge risk in the 1450-line `WeeklyPlannerViewModel`. B owns all of it.
  - A device-locale weekday shown next to English month text, and long short forms at 200% text.
  - The 360 dp header with the profile icon, where the range wraps more often.
- Tests:
  - Many existing fixtures that assume deadlines independent of the week.
  - Reminder cancellation depending on `tasks` invalidation, which needs a host test with the reconciler.

**Rollback.** v6 is one-way, and an older APK cannot open it. Before merge, roll back by reverting the branch. After install, a fix needs a forward v7. The trip rows are kept, so recovering them later stays possible.

---

**Remaining gaps:**
- **Two Room points are not compile-verified, because no commands ran:**
  - That the trip entities, kept with no DAO, need no `@DeleteTable`.
  - That `onPostMigrate` runs inside the migration transaction.

  Implementer A must confirm both at J1/KSP time and record the outcome in P-32.
- **`deleteList` stops removing trip rows (C-2's "no DAO use").** That leaves orphans if a list with a retained trip is deleted. This is harmless given U-4. If the coordinator would rather keep the two existing delete statements, it is a one-line change to section 6 and P-32.
- **Some test classifications are inferred.** I classified the Amended and Kept tests from file names, keyword hits and `TaskDeadlineRepositoryTest`'s test names, not from reading every file. The fixture convention in section 13 covers any test I misclassified.
