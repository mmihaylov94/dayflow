# D021 proposed documentation patch (DRAFT, read only, no files written, no commands run)

All paths are under `c:\Users\mmiha\Programming\Dayflow\`. All files except PRODUCT_SPEC.md, ARCHITECTURE.md and ROADMAP.md are drafted; those three are drafted below in short form (section 6). The one file not drafted at all is DESIGN.md, which has a short draft in section 4 and needs a second pass for the Lists-section rows (see the end).

**Conventions**
- `REPLACE` means old_text → new_text, with old_text a unique substring.
- `LINE-REPLACE` means replace the whole line that begins with the quoted start.
- `LINE-DELETE` means remove the whole line that begins with the quoted start.
- Task decisions C-1 and C-4 are cited as "task decisions C-1, C-4".
- Device verification is not claimed anywhere. The status lines say "Device verification: see the task audit `docs/tasks/2026-12-06-navigation-task-checklists/`".

---

## 1. docs/DECISIONS.md

**1a. Header.** REPLACE `Updated 2026-12-06.` → `Updated 2026-12-07.`

**1b. Markers on superseded entries.** Each is a REPLACE of the row start.

| old_text | new_text |
| --- | --- |
| `\| D-33 \| Compact week header: one pinned row` | `\| D-33 \| **The removal of the relative label is superseded by D-50, and the Profile button joins the row (D-49).** Compact week header: one pinned row` |
| `\| D-34 \| Deadline. An optional due date per task,` | `\| D-34 \| **Independence from the assigned week is superseded by D-55.** Deadline. An optional due date per task,` |
| `\| D-36 \| Recurrence. Repeat offers` | `\| D-36 \| **"Moving keeps its deadline" is superseded by D-55: the occurrence needs a date in the destination week.** Recurrence. Repeat offers` |
| `\| D-37 \| Inbox. A task may be saved with no week` | `\| D-37 \| **"Week and deadline stay independent" is superseded by D-55 for tasks with a week.** Inbox. A task may be saved with no week` |
| `\| D-38 \| Unfinished-task review.` | `\| D-38 \| **"A move keeps the deadline and reminder" is superseded by D-55.** Unfinished-task review.` |
| `\| D-42 \| Lists. Standalone lists` | `\| D-42 \| **Trip wording superseded by D-51.** Lists. Standalone lists` |
| `\| D-43 \| List kinds. Three fixed kinds` | `\| D-43 \| **Superseded by D-51: two kinds, List and Checklist.** List kinds. Three fixed kinds` |
| `\| D-44 \| Usual items.` | `\| D-44 \| **Superseded by D-51: trips are removed.** Usual items.` |
| `\| D-48 \| Trip lock.` | `\| D-48 \| **Superseded by D-51: trips and the lock are removed.** Trip lock.` |
| `\| P-26 \| Entry points and screens. **S-05:**` | `\| P-26 \| **The shortcut row (S-05) is superseded by D-49. The Inbox, Review and History screens, the editor's Week row and the bell stay.** Entry points and screens. **S-05:**` |
| `\| P-31 \| Lists UI implementation defaults, **pending owner review; none is an approved design.**` | `\| P-31 \| **Items (1), (2), (6), (7), (8), (9), (10) and (11) are superseded in part by D-49, D-51, D-57 and D-58. Wherever it says Shopping list or trip, D-51 applies.** Lists UI implementation defaults, **pending owner review; none is an approved design.**` |

**1c. New Confirmed rows.**
REPLACE the end of the D-48 row:
- old_text: `Editing can be allowed later without a schema change. | Confirmed by the owner on 2026-12-06 (answers Q1–Q6), Q6. Implemented. |`
- new_text: the same text, then these ten rows on new lines:

```
| D-49 | Navigation. A bottom bar on Weekly and Inbox only: Inbox (left, no badge), Weekly (middle) and a right item that is disabled, named "Unavailable", with no action. A Profile icon at the top left of the header opens a menu: Lists, Completion history, Review unfinished tasks, Categories, Profile settings, with no counts. Categories and Profile settings are disabled entries with no screen; Review is always enabled. Review, History, Lists and the editor show no bar. Back from those screens returns to the tab they were opened from, on the same week. Back from Inbox returns to Weekly. Selecting a tab never changes the selected week. The shortcut chips are removed. No account, settings or category screen is added. | Owner prompt 001 (2026-12-06). Placement details are agent defaults pending owner review (P-33). Implemented in code. Device verification: see the task audit `docs/tasks/2026-12-06-navigation-task-checklists/`. |
| D-50 | Relative week label. "Current week", "Next week" or "Previous week" appears under the range for 0, +1 and −1 weeks; two or more weeks away shows the range alone. The accessible name is the range, then the label, then the return action. The arrows and tap-to-return are unchanged. | Owner prompt 001. Implemented. Supersedes the relative-label removal in D-33. |
| D-51 | List vs Checklist. List keeps the PR #20 behaviour (check-off, one linked task per item, two-way completion, Move up and Move down, import, safe unlinking). Checklist is a reusable template: rename, delete, add, edit, delete and reorder items, and "Add from tasks"; no check-off, scheduling or trips. The former Shopping list and Checklist kinds both become Checklist. Trips, the trip lock and the trip screen are removed. A template is used only in the task editor, and editing or deleting it never writes to task checklists. A trip in progress before the update cannot be resumed or converted; its rows stay unchanged and are never shown. | Owner prompt 001; owner answer U-4 ("The app is not live yet, so there shouldn't be any"). Keeping the trip rows is a coordinator reading (task decision C-2), open to owner review. Supersedes D-43, D-44, D-48 and the trip wording of D-42. Implemented. |
| D-52 | Task checklists. A task holds either notes or its own checklist (Notes \| Checklist choice in the Notes slot). A checklist can start from a Checklist template: items preselected, Select all and Clear, one-off items, "Will attach (N)". Items belong to one task, so two tasks from one template have distinct item IDs and independent progress. Ticks on an existing task are stored at once. A repeating task keeps a series checklist template, and each occurrence gets its own unchecked copy. "This and following" edits the template; a split discards ticks on the deleted future occurrences. | Owner prompt 001. Implemented (schema v6, P-32). |
| D-53 | Checklist completion (U-1). Ticking the last item of a non-empty checklist completes the task through the normal completion path (History, reminder cancellation, linked List item); unticking an item reopens it. An empty checklist never auto-completes, and removing items never completes a task. A manual complete (checkbox, swipe, due overview, Inbox, or a linked List item) ticks every outstanding item; reopen unticks only the items that completion ticked. A save that adds items to a completed task reopens it. | Owner answer U-1 for the manual paths. The notice wording is a P-33 default. Implemented. |
| D-54 | Mode switching (U-2). Both modes stay in the draft while switching. Save asks "Remove the notes?" or "Remove the checklist? N of M items are checked." with Keep editing and Remove and save. Only the selected mode is stored. | Owner answer U-2. Implemented. |
| D-55 | Week-bounded deadlines. A task with a week has its due date inside that week; an Inbox task is unrestricted. The rule is enforced at the write boundary (create, an edit that changes the week or due date, and moves). Pickers allow only the task's week. A week change in the editor never changes the due date; a conflict shows inline with Pick date and Clear (not for repeating tasks) and blocks Save. Scheduling one Inbox task, or moving one task, offers Choose date, Clear deadline and Cancel. A bulk Review move with conflicts shows one dialog: "Use the same weekday in {range}", "Clear deadlines" (only when no conflicting task repeats) and Cancel (U-3). Moving an occurrence needs a date in the destination week. **Pending owner review (task decision C-1):** existing v5 mismatches are grandfathered; the upgrade writes nothing, and a write that changes neither week nor due date keeps the mismatch. **Pending owner review (task decision C-4):** a move that sets a new deadline shifts the task's reminder by the same number of days at the same time of day. | Owner prompt 001 and answer U-3. Supersedes the independence in D-34, D-36 and D-37, and "keeps the deadline" in D-38. Implemented. |
| D-56 | Compact rows. Weekly category rows and Review rows show the title on the left and the short weekday of the deadline (device locale) at the trailing edge; the weekday never wraps or truncates, and the title wraps instead. The second line shows "Overdue", "Notes" or "Checklist · 1/3". Inbox and Overdue overview rows show "Mon 7 Dec" (with the year when it differs); Due today rows show no date. A grandfathered row outside its week shows "7 Dec". History and notifications are unchanged. | Owner prompt 001. Implemented. |
| D-57 | Import reporting. The report counts tasks: added, already on the list (exact, case-sensitive trimmed title match against the list before the import; this takes precedence), repeated in the selection, and no longer existing. The four counts add up to the selected tasks. | Owner prompt 001. Supersedes P-31 (8). Implemented. |
| D-58 | Show vs an open editor. Opening any editor dismisses a visible snackbar, and a Show action that arrives while an editor is open is ignored. | Owner prompt 001. Supersedes the Show limitation in P-31 (11). Implemented. |
```

**1d. New P-32 and P-33.**
REPLACE:
- old_text: `listed for owner review. Implemented in code; verification is recorded in the task audit. |`
- new_text: the same text, then:

```
| P-32 | Schema v6 and migration (D-51, D-52, D-55). `tasks.content_mode` and `task_series.content_mode` are TEXT NOT NULL DEFAULT 'notes' (stable ids `notes` and `checklist`). New tables: `task_checklist_items` (`id` PK, `task_id`, `title`, `position`, `checked_at`, `checked_by_completion` DEFAULT 0, `source_list_id`, `source_item_id`, `created_at`, `updated_at`; index `index_task_checklist_items_task_id_position`) and `series_checklist_items` (`id` PK, `series_id`, `title`, `position`, `source_list_id`, `source_item_id`, `created_at`, `updated_at`; index `index_series_checklist_items_series_id_position`). There are no foreign keys (as P-17). The upgrade is `AutoMigration(5, 6, spec = Migration5To6Spec::class)`; the spec's `onPostMigrate` runs `UPDATE lists SET kind = 'checklist' WHERE kind = 'shopping'` on the migration's connection. The trip tables `checklist_trips` and `checklist_trip_items` stay declared with unchanged definitions, so `6.json` keeps them and no `@DeleteTable` is declared (Room treats a table present in 5 and absent in 6 as deleted). No DAO method reads or writes them, and `deleteList` does not touch them, so the trip rows of a deleted list remain as orphans (task decision C-2, owner review). Destructive fallback stays off. Identity hash of `6.json`: `e3c346fb5832de2c6709d622c19d0339`. The newer-version stamp for the downgrade test is now 7. | Non-destructive upgrade, following P-17, P-23, P-29 and P-30. Once a device is on v6, an older APK cannot open its database. The trip rows are kept, so recovering them later stays possible. Migration test results: see the task audit `docs/tasks/2026-12-06-navigation-task-checklists/`. |
| P-33 | Navigation, checklist and deadline UI defaults, **pending owner review; none is an approved design.** Layout: the Profile icon sits in the week-control row on Weekly (at the start of the header on Inbox); the Profile menu is an anchored dropdown; the disabled bar slot uses an outlined-circle glyph named "Unavailable"; Back from the Inbox tab goes to Weekly. Checklist editor: layout and copy, every template item preselected, disabled checkboxes on unsaved items, the "From “{template}”" line with an "Add from template" offer for not-yet-attached items, and the notices "Every remaining item is checked. You can complete the task from its checkbox after saving." and "Adding items reopens this task.". Deadline conflicts: the inline editor conflict, the dialog copy, and "Reminders move with their deadlines." when an affected task has a reminder. **When a move sets a new deadline, the reminder shifts with it (task decision C-4).** Grandfathering of v5 mismatches (task decision C-1). Rows: "Overdue" as a word on the second line, "Mon 7 Dec" on Inbox and Overdue rows, "7 Dec" on grandfathered rows. All new copy. | Chosen from existing components and theme colours, listed for owner review. Implemented in code. Device verification: see the task audit. Spoken TalkBack is deferred by the owner. |
```

---

## 2. docs/V1_SPEC.md

**2a. Inline markers (REPLACE each start)**

| old_text | new_text |
| --- | --- |
| `*Superseded by Milestone 1.1 (AC-18, D-33): the relative label is removed.*` | same, then ` *The label returns in AC-83 (D-50).*` |
| `*Superseded by Milestone 1.1 (D-34): Due date and Repeat follow Week.*` | same, then ` *The Notes slot becomes Notes \| Checklist (D-52, AC-87).*` |
| `**Deadline (D-34).** Each task may have a due date: a local calendar date, independent of its assigned week.` | `**Deadline (D-34).** *Independence from the week is superseded by D-55 and AC-95: a task with a week has its due date inside that week.* Each task may have a due date: a local calendar date, independent of its assigned week.` |
| `the shortcut row (S-05), 24-hour History times and generating template series ahead are defaults pending owner review.` | same, then ` *The shortcut row is replaced by the bottom bar and the Profile menu (AC-78 to AC-82).*` |
| `\| AC-18 \| The header is one row:` | `\| AC-18 \| *The relative-label removal is superseded by AC-83 (D-50); the Profile button joins the row (AC-80).* The header is one row:` |
| `\| AC-20 \| The editor has a Due date row` | `\| AC-20 \| *"Changing the week keeps the due date and the reverse" is superseded by AC-95 to AC-97.* The editor has a Due date row` |
| `\| AC-21 \| Dated rows show` | `\| AC-21 \| *Weekly, Review, Inbox and Overdue rows follow AC-102; History and notifications keep this label.* Dated rows show` |
| `\| AC-24 \| A task assigned to next week and due today appears` | `\| AC-24 \| *The example needs an Inbox task or a grandfathered row (AC-95, AC-101).* A task assigned to next week and due today appears` |
| `\| AC-34 \| Every week shows an Inbox shortcut` | `\| AC-34 \| *Superseded by AC-78 to AC-82: the shortcut chips are replaced by the bottom bar and the Profile menu.* Every week shows an Inbox shortcut` |
| `\| AC-36 \| Scheduling from Inbox` | `\| AC-36 \| *Amended by AC-98: a deadline outside the chosen week asks first.* Scheduling from Inbox` |
| `\| AC-39 \| The Review shortcut counts` | `\| AC-39 \| *Superseded by AC-80 and AC-82: Review is a Profile menu entry with no count and is always enabled.* The Review shortcut counts` |
| `\| AC-41 \| Moving N selected tasks` | `\| AC-41 \| *Amended by AC-99 and AC-109: conflicting deadlines need a resolution, and a deadline-changing move shifts the reminder.* Moving N selected tasks` |
| `\| AC-42 \| Moving a missed occurrence` | `\| AC-42 \| *Amended by AC-100: the moved occurrence needs a date in the destination week.* Moving a missed occurrence` |
| `\| AC-46 \| The Reminder row sets` | `\| AC-46 \| *The editor keeps the reminder when the deadline changes; a move that sets a new deadline shifts it (AC-109).* The Reminder row sets` |
| `\| AC-57 (extends AC-34) \| Every week shows a "Lists" chip` | `\| AC-57 (extends AC-34) \| *Superseded by AC-80 and AC-81: Lists opens from the Profile menu.* Every week shows a "Lists" chip` |
| `\| AC-58 \| "New list" takes a name` | `\| AC-58 \| *Kinds superseded by AC-84: List or Checklist only.* "New list" takes a name` |
| `\| AC-61 \| In a List, checking and unchecking` | `\| AC-61 \| *The Shopping list and Checklist remark is superseded by AC-84 and AC-85: a Checklist has no check-off.* In a List, checking and unchecking` |
| `\| AC-66 \| "Start shopping trip"` | `\| AC-66 \| *Superseded by AC-85 (trips removed, D-51).* "Start shopping trip"` |
| `\| AC-67 \| While shopping,` | `\| AC-67 \| *Superseded by AC-85.* While shopping,` |
| `\| AC-68 (persistence) \| Phase,` | `\| AC-68 (persistence) \| *Superseded by AC-85.* Phase,` |
| `\| AC-69 (finish) \| Finishing deletes` | `\| AC-69 (finish) \| *Superseded by AC-85.* Finishing deletes` |
| `\| AC-70 (trip lock) \| While a trip` | `\| AC-70 (trip lock) \| *Superseded by AC-85.* While a trip` |
| `\| AC-71 (import) \| "Add from tasks" lists every task` | `\| AC-71 (import) \| *The snackbar wording is superseded by AC-103 (D-57); the rest stays (AC-84).* "Add from tasks" lists every task` |
| `\| AC-72 (wording) \| A Shopping list says` | `\| AC-72 (wording) \| *Superseded by AC-85.* A Shopping list says` |
| `\| AC-73 (migration; AC-55 pattern) \| Upgrading v4 to v5` | `\| AC-73 (migration; AC-55 pattern) \| *The database is now at v6; the newer-version stamp is 7 (AC-86).* Upgrading v4 to v5` |
| `\| AC-75 (accessibility) \| Targets are at least 48 dp` | `\| AC-75 (accessibility) \| *The trip-row names and sizes are superseded by AC-85.* Targets are at least 48 dp` |
| `\| AC-76 (emulator example 1, verbatim) \|` | `\| AC-76 (emulator example 1, verbatim) \| *Superseded by AC-94 (trips removed).*` |

**2b. Lists part**
- REPLACE `Status: **implemented** (D-42 to D-48, P-30, P-31; schema v5), an owner-approved change to the pre-trial scope.` → same, then ` **Superseded in part by AC-78 to AC-109 (D-49 to D-58):** the Shopping list kind, trips and the trip lock are removed (D-51), the Lists chip is replaced by the Profile menu (D-49), and the import report changed (D-57). The kind table, the Trips paragraph and the AC rows marked above no longer describe the app.`
- REPLACE `**Trips (D-44, D-48).** Starting a trip` → `**Trips (D-44, D-48): removed in v6 (D-51).** *Historical description; no trip screen, operation or lock exists.* Starting a trip`
- LINE-REPLACE `| Shopping list | Reusable items and trips` → `| Shopping list | *Removed in v6: the kind became Checklist (D-51).* |`
- LINE-REPLACE `| Checklist | The same, with neutral wording` → `| Checklist | A reusable template: rename, delete, add, edit, delete and reorder items, "Add from tasks". No check-off, scheduling or trips. Used only in the task editor (D-51). |`

**2c. New section.**
Insert after the AC-77 row. Anchor: REPLACE `(Created as a List.) |` → same, then the section below, before `## Release boundary`.

```
### Navigation, Checklists and week-bounded deadlines part (AC-78 to AC-109)

Status: **implemented in code** (D-49 to D-58, P-32, P-33; schema v6), an owner-approved change to the pre-trial scope. Device verification: see the task audit `docs/tasks/2026-12-06-navigation-task-checklists/`. **Pending owner review:** the layout and copy defaults (P-33), the grandfathering of v5 deadline mismatches (task decision C-1) and the reminder shift on deadline-changing moves (task decision C-4). Spoken TalkBack is deferred by the owner. AC-01 and AC-03 to AC-17 stay valid. Not included: category management, account or settings screens, sharing, prices, budgeting, pantry inventory, automatic shopping schedules, trips.

**Upgrade note.** A shopping trip or checklist trip that was in progress before this update cannot be resumed or converted in the app. Its rows are kept unchanged in the database. A later update could show such a trip read-only or turn it into a task checklist; that is not built (owner answer U-4: the app was not live, so none are expected).

| ID | Scenario and expected result |
| --- | --- |
| AC-78 (D-01, AC-01) | A cold launch opens Weekly on the current week. The bar shows Inbox (left, no badge), Weekly (middle, selected) and a right item that is disabled visually and semantically and does nothing on click. The bar appears only on Weekly and Inbox. The device test `NavigationSemanticsAcceptanceTest` asserts `assertIsNotEnabled()` and that a click changes neither destination nor week. |
| AC-79 | Browsing to 14 to 20 Dec 2026, then Inbox, then Weekly shows 14 to 20 Dec 2026. Back on Inbox shows Weekly. Add on the Inbox saves a task with no week (AC-35); Add on Weekly uses the displayed week (AC-15). |
| AC-80 | The Profile icon ("Profile") on Weekly and Inbox opens exactly: Lists, Completion history, Review unfinished tasks, Categories, Profile settings, with no counts. The first three open their screens. Categories and Profile settings are disabled visually and semantically and a click does nothing. Review is enabled with zero unfinished tasks and opens its empty state. Back or a tap outside closes the menu without navigating. |
| AC-81 | Back from Lists, History or Review returns to the tab they were opened from, on the same week (test after browsing away from the current week). From a list's detail: back to the overview, then the tab. An editor closes back to the screen it was opened from. |
| AC-82 | No Inbox, Review, History or Lists chips. The due overview follows AC-23. |
| AC-83 (amends AC-18) | "Current week", "Next week" and "Previous week" appear for 0, +1 and −1 weeks; two or more weeks away shows the range alone. With today = Wed 30 Dec 2026: 4 to 10 Jan 2027 shows "Next week" and 21 to 27 Dec 2026 shows "Previous week". With today = Mon 4 Jan 2027: 28 Dec 2026 to 3 Jan 2027 shows "Previous week". Arrows and tap-to-return are unchanged. At 200% text the range breaks only after the dash. The accessible name is the range, then the label, then the return action. |
| AC-84 (AC-58 to AC-65, AC-71 preserved) | New list offers only List and Checklist. A List keeps check-off, one linked task per item, scheduling again opening it, two-way completion, Move up and Move down, import and safe unlinking. |
| AC-85 (supersedes AC-66 to AC-70, AC-72 and the trip parts of AC-75 and AC-76) | A Checklist supports rename, delete, add, edit, delete, reorder and import, with no check-off, trips or scheduling. Editing or deleting a template leaves every task checklist unchanged. |
| AC-86 (migration) | Starting from a v5 fixture (one list of each kind, a linked item with a completed task and one with an unfinished task, a checked unlinked item, a dangling link, a shopping list with an in-progress trip, a checklist with a preparing trip): after the upgrade every list, item and trip-item column is unchanged except that the kinds `shopping` and `checklist` both read `checklist`; the trip rows are byte-identical and no screen or Lists read exposes them; tasks and series are unchanged with `content_mode = 'notes'`; the new tables are empty; upgrades from v1, v2, v3 and v4 through to v6 pass; `6.json` is committed with both trip tables; destructive fallback is off; a file stamped version 7 fails with Room's missing-migration error and keeps every row; a raw `shopping` kind written after the upgrade reads as Checklist. |
| AC-87 | Notes \| Checklist sits in the Notes slot. Checklist mode offers a template, every item preselected, toggles, Select all, Clear and one-off items; invalid text is rejected inline and kept. "Will attach (N)" matches what is stored, in order. `createTask` is atomic: a create whose item insert aborts (for example on a reused item id) leaves no task row. An existing task shows "From “{template}”" and offers that template's not-yet-attached items; neither shows once the template is deleted. |
| AC-88 | Two tasks made from "Usual groceries" share no item ids. A tick in one changes neither the other nor the template. |
| AC-89 (recurrence) | Every generated occurrence, including background ones, gets its own unchecked copy of the series template. The template comes from the draft at each of the four series-creation points (create with a repeat, adding a repeat, re-enabling a repeat, a split that changes mode or items; otherwise a split copies the old piece's template). A "This and following" edit that changes only the checklist updates the template and later unfinished occurrences. After a "This and following" edit that changes only the due date, the new piece's occurrences carry the old template's items. "This occurrence" changes only that row. A split discards ticks on the deleted future occurrences, and their replacements start unchecked. No orphan `task_checklist_items` remain after deletes, split, stop, delete-following or re-enable. |
| AC-90 | Ticks in an existing task's editor are stored without Save and survive closing, reopening and a force-stop. A tick alone triggers no discard prompt. Tick an item, rename another, then Save: the tick is kept. The row shows "Checklist · 1/3", and a tick that does not complete the task updates the Weekly, Inbox and Review rows. |
| AC-91 (auto rules) | Ticking the last unchecked item of a non-empty checklist sets `completed_at` once, adds one History entry, cancels the task's alarm and notification, and shows the linked List item checked. Unticking reopens the task: `reopened_at` is set, the History entry goes and the linked item shows unchecked. An empty checklist never auto-completes. Removing an item in the draft so that every remaining item is ticked does not complete the task on Save; the editor shows "Every remaining item is checked. You can complete the task from its checkbox after saving." and the row shows 3/3, unfinished. |
| AC-92 (U-1) | For the checkbox, swipe, due overview, Inbox, and checking or unchecking a linked List item: complete ticks the outstanding items; reopen unticks exactly the items the completion ticked. A completed task has every item checked. A Save that adds items to a completed task reopens it and unticks those items; the editor says "Adding items reopens this task." A retry after an injected failure, and a database reopen, give the state of one successful call. |
| AC-93 (U-2) | Switching modes keeps both kinds of content in the draft. Save asks "Remove the notes?" or "Remove the checklist? N of M items are checked." Keep editing writes nothing. Remove and save stores only the selected mode. |
| AC-94 (walkthrough, verbatim) | "Configure “Usual groceries” with bread, eggs and yogurt. Attach bread and eggs to a Thursday shopping task, add coffee only for Thursday, check bread, close and reopen the task, then check eggs and coffee. Verify Thursday completes once and appears in History. Open a second task using the same template: bread, eggs and yogurt are available unchecked, and coffee is absent. Separately schedule an idea from “Dayflow features” and verify the existing two-way completion link." |
| AC-95 | For the week 30 Nov to 6 Dec 2026, a deadline of Mon 7 Dec 2026 is rejected by `createTask` and `editTask` (`DueOutsideWeek`, no write). For the week 7 to 13 Dec 2026, Mon 7 Dec is accepted. For the week 30 Nov, Sun 6 Dec is accepted and Sun 29 Nov is rejected. An Inbox task accepts any date. `TaskRepository` has no `moveTask` method. |
| AC-96 | For a task with a week, the due-date and first-repeat pickers allow only that week. Today and Tomorrow are disabled outside it. Inbox pickers are unbounded. |
| AC-97 | A week change in the editor that creates a conflict shows "Deadline {Fri 11 Dec} is outside {range}." on the Due date row. Save is blocked and focuses that row. The options are Pick date, Clear (tasks that do not repeat) and Cancel/Discard; Discard leaves the stored task unchanged. An editor due-date change keeps the reminder (AC-46). |
| AC-98 | Scheduling an Inbox task into a week that excludes its deadline offers Choose date, Clear deadline and Cancel. Cancel changes nothing, `updatedAt` included. |
| AC-99 (U-3) | A bulk move with conflicts shows one dialog: "{N} tasks have deadlines outside {range}.", "Use the same weekday in {range}", "Clear deadlines" (only when no conflicting task belongs to a series) and Cancel. Cancel writes nothing. "Use the same weekday" moves every selected task in one transaction. A conflict that appears after the chooser opened gives `DeadlineConflicts` with no write. |
| AC-100 | Generated occurrences satisfy the rule. Moving an occurrence needs a date in the destination week and keeps its `occurrence_date` and series. Browsing, a relaunch or a database reopen creates no second row for the same series and occurrence date. A moved occurrence may share a day with the next occurrence of its series; both rows are expected. |
| AC-101 (task decision C-1, pending owner review) | The upgrade changes no week and no deadline. A grandfathered row shows "7 Dec", spoken "Due Monday 7 December, outside this week". Writes that change neither week nor due date keep the mismatch; a write that changes either must be valid. |
| AC-102 | The weekday sits at the trailing edge of the title line, with notes or progress beneath. No weekday without a deadline. A 200-code-point title at 200% text and 360 dp keeps the weekday fully visible. Inbox and Overdue rows show weekday, day and month; Due today rows show none. |
| AC-103 | With "Bread" on the list, importing tasks titled Bread, Eggs, Eggs and Milk plus one deleted task adds Eggs and Milk and reports 1 already on the list, 1 repeated in the selection and 1 missing ("Added 2 items. Skipped 2: 1 already on the list, 1 repeated in your selection. 1 task no longer exists."). With "Eggs" already on the list, two selected "Eggs" tasks both count as already on the list. Added + already on the list + repeated + missing equals the number of selected tasks. |
| AC-104 | Opening an editor dismisses a visible Show snackbar. A Show action that arrives while an editor is open changes neither the week nor the destination. |
| AC-105 | Stale cases show their message with no unintended write: importing into a deleted list ("This list no longer exists."), adding a one-off item to a deleted task ("This task no longer exists."), scheduling a deleted or linked item, a template deleted while the editor is open (drafted items still attach), and conflicts that changed after the chooser opened. |
| AC-106 (device) | At 360 dp, 200% text, dark mode, and landscape with the keyboard open: Weekly, Inbox, the Profile menu, the Lists overview, a List, a Checklist template, the editor in Checklist mode with the one-off field focused, and the conflict dialog. The edited item and the finishing action stay reachable. |
| AC-107 | No `INTERNET` permission. Every new flow works offline and survives a restart. |
| AC-108 (device) | A "Packing" checklist is used in a task. Completing a linked task that has an active reminder cancels the alarm and posts no notification. |
| AC-109 (task decision C-4, pending owner review; amends AC-41 and D-38) | A task due Thu 3 Dec 2026 with a reminder on Wed 2 Dec at 18:00, moved to 7 to 13 Dec with "Use the same weekday" or "Choose date" Thu 10 Dec, is stored as due Thu 10 Dec with a reminder on Wed 9 Dec at 18:00. "Clear deadline", and moves that keep the due date, leave the reminder unchanged. A weekly occurrence with a −1-day reminder moved this way can then be edited with "This and following" (reminder unchanged, or changed inside the window) or have its repeat re-enabled, and none throws. Both dialogs show "Reminders move with their deadlines." when an affected task has a reminder. |
```
Device-test results (AC-78, AC-80, AC-102, AC-106, AC-108): see the task audit.

**2d. Release boundary.** REPLACE `Remaining: owner review of the P-21, P-26 and P-31 defaults and a spoken TalkBack check (deferred).` → `Navigation, Checklists and week-bounded deadlines (AC-78 to AC-109) are implemented as a second owner-approved pre-trial change; verification is recorded in the task audit. Remaining: owner review of the P-21, P-26, P-31 and P-33 defaults and of task decisions C-1 and C-4, and a spoken TalkBack check (deferred).`

---

## 3. docs/DATA_MODEL.md

| old_text | new_text |
| --- | --- |
| `Status: implemented local schema v5 (Room), updated 2026-12-06;` | `Status: implemented local schema v6 (Room), updated 2026-12-07;` |
| `v5 adds Lists (D-42 to D-48, P-30).` | `v5 adds Lists (D-42 to D-48, P-30); v6 adds task checklists, week-bounded deadlines and the Lists kind change (D-49 to D-58, P-32).` |
| `ISO-8601 local date (`yyyy-MM-dd`) of the deadline; independent of `week_start` (D-34).` | `ISO-8601 local date (`yyyy-MM-dd`) of the deadline (D-34). A task with a week must have it inside that week (D-55, enforced at the write boundary); an Inbox task is unrestricted. Rows saved before v6 may sit outside their week and are grandfathered (see Migration policy).` |
| `An edit or a move after the reminder time does not suppress it \|` | same, then new row: `\| contentMode \| `content_mode` \| TEXT NOT NULL DEFAULT `'notes'` \| Stable id `notes` or `checklist` (D-52), never an ordinal. A checklist task keeps its notes column NULL (only one mode is stored, D-54) \|` |
| `\| `reminder_time` \| TEXT NULL \| Template time of day, `HH:mm`. Both template columns are set or both are NULL \|` | same, then new row: `\| `content_mode` \| TEXT NOT NULL DEFAULT `'notes'` \| The template's mode, copied to generated occurrences (D-52) \|` |
| `## Lists (schema v5)` | the new section below, then `## Lists (schema v5)` |
| `(`ItemList`, `ListItem`, `LinkedTask`, `Trip`, `TripItem` and the others)` | `(`ItemList`, `ListItem`, `LinkedTask`, `ChecklistTemplate` and the others)` |
| `` `kind` is `list`, `shopping` or `checklist` (D-43), `` | `` `kind` is `list` or `checklist` (D-51). The v5 id `shopping` is relabelled `checklist` by the 5-to-6 migration, and a leftover value still reads as Checklist; `` |
| `\| `checklist_trips` \| `id` TEXT PK;` | `\| `checklist_trips` (retained, unused since v6, C-2) \| `id` TEXT PK;` |
| `\| `checklist_trip_items` \| `id` TEXT PK;` | `\| `checklist_trip_items` (retained, unused since v6, C-2) \| `id` TEXT PK;` |
| `uses the task's own complete and reopen statements, so the no-op rules (D-17) and `reopened_at` (P-29) apply.` | `goes through `TaskCompletionWriter`, which uses the task's own complete and reopen statements, so the no-op rules (D-17) and `reopened_at` (P-29) apply and a checklist task's items follow (D-53).` |
| `` `deleteList` removes the list's trip items, trip and items in one transaction. Neither it nor `deleteItem` writes `tasks`. `` | `` `deleteList` removes the list's items in one transaction. It does not touch the retained trip tables, so a trip row of a deleted list stays as an orphan (C-2). Neither it nor `deleteItem` writes `tasks`, and editing or deleting a Checklist template never writes task checklists. `` |
| LINE-DELETE `- **Trip lock (D-48).**` | (removed in v6, D-51) |
| LINE-DELETE `- **Finish.** Trip operations` | (removed in v6, D-51) |
| `and reports missing task IDs.` | `and reports task counts: added, already on the list (which takes precedence), repeated in the selection, and missing; together they equal the selected tasks (D-57).` |
| `- **Move.** `moveTasks(ids, week?)` runs in one immediate write transaction. Only `week_start` and `updated_at` change, and only for rows not already there (D-17).` | `- **Move.** `moveTasks(ids, week?, deadlines)` runs in one immediate write transaction. `week_start` and `updated_at` change, and only for rows not already there (D-17). A row whose due date would fall outside the destination week needs a choice: a date in that week (the reminder shifts by the same number of days at the same time of day, task decision C-4) or clearing the deadline (not for a series row). An unresolved or invalid choice writes nothing and returns the conflicting rows. A move to the Inbox never conflicts (D-55).` |
| `The same transaction unlinks any list item linked to the task (see [Lists](#lists-schema-v5)).` | same, then ` Every transaction that deletes task rows also removes their checklist items (see [Task checklists](#task-checklists-schema-v6)).` |
| `invalid input is never written. The week is type-safe:` | `invalid input is never written. `validateTaskDraft` adds the checklist item titles and the week-bounded deadline rule at the same boundary (D-55). The week is type-safe:` |
| `- The current schema is version 5.` | `- The current schema is version 6.` |
| `(`1.json` to `5.json`)` | `(`1.json` to `6.json`)` |
| `v5 `e3fd4f7bfbc27950751336202df1b223`. The build regenerates them` | `v5 `e3fd4f7bfbc27950751336202df1b223`, v6 `e3c346fb5832de2c6709d622c19d0339`. The build regenerates them` |
| `Once a device is on v5, an older APK cannot open its database.` | same, then new bullet below |

New bullet after the 4-to-5 bullet:

```
- **5 to 6 (implemented).** Room's generated `AutoMigration(5, 6, spec = Migration5To6Spec::class)` (P-32) adds `tasks.content_mode` and `task_series.content_mode` (default `'notes'`), creates `task_checklist_items` and `series_checklist_items` with their indexes, and the spec's `onPostMigrate` relabels the list kind `shopping` as `checklist`. Every list, item, trip, trip-item, task and series row otherwise keeps every field. The trip tables stay in `6.json` unchanged. Grandfathering (task decision C-1, pending owner review): the upgrade writes no week and no deadline; rows whose deadline lies outside their week stay, and later writes that change neither the week nor the due date keep the mismatch, while writes that change either must satisfy the rule. A shopping trip or checklist trip that was in progress before this update cannot be resumed or converted in the app. Its rows are kept unchanged in the database. A later update could show such a trip read-only or turn it into a task checklist; that is not built (owner answer U-4: the app was not live, so none are expected). `deleteList` does not clean retained rows. A file stamped with a newer version (7) fails with Room's missing-migration error. Once a device is on v6, an older APK cannot open its database. Test results: see the task audit.
```

New section "Task checklists (schema v6)":

```
## Task checklists (schema v6)

Domain: `app.dayflow.task.TaskChecklist.kt`. Storage: `app.dayflow.data.TaskChecklistEntities.kt` and `TaskChecklistDao`. There are no foreign keys (as P-17).

| Table | Columns | Rules |
| --- | --- | --- |
| `task_checklist_items` | `id` TEXT PK; `task_id` TEXT NOT NULL; `title` TEXT NOT NULL; `position` INTEGER NOT NULL; `checked_at` INTEGER NULL; `checked_by_completion` INTEGER NOT NULL DEFAULT 0; `source_list_id`, `source_item_id` TEXT NULL; `created_at`, `updated_at` INTEGER NOT NULL | Index (`task_id`, `position`). `id` is client-generated, so a retried save never duplicates an item; inserts abort on a reused id. `checked_by_completion` records that a completion ticked the item, so a reopen unticks exactly those items (D-53). Source ids record the template an item came from and are read only by the editor of an existing checklist task |
| `series_checklist_items` | `id` TEXT PK; `series_id` TEXT NOT NULL; `title`; `position`; `source_list_id`; `source_item_id`; `created_at`; `updated_at` | Index (`series_id`, `position`). The series template; every generated occurrence gets its own unchecked copy with new ids. Series rows are never deleted, so these rows are never orphaned |

- **Save.** `createTask` writes the task, its items and, for a repeat, the series and its items in one transaction; a failure writes nothing. An edit applies a diff by item id: new ids are inserted unchecked, missing ids deleted, existing ids get only `title` and `position`. A save never writes `checked_at` or `checked_by_completion` for an existing id, so a tick made during the session survives it.
- **Ticks.** `setChecklistItemChecked` is stored immediately. Ticking the last item of a non-empty checklist completes an unfinished task, and unticking an item reopens a completed one, both through `TaskCompletionWriter`, the one writer shared with `ListRepository` (a linked List item). A manual complete ticks and flags every outstanding item; a reopen unticks the flagged items and clears every flag. An empty checklist never auto-completes, and a save that only removes items never completes a task. A save that inserts items into a completed task reopens it.
- **Mode (D-54).** Only the selected mode is stored; confirming the removal clears `tasks.notes` or deletes the task's items in the same transaction.
- **Series template.** Each new series gets its `content_mode` and items from the draft at create, when a repeat is added to a task with no series, and on re-enabling a repeat. A "This and following" split uses the draft when the mode or items changed, and otherwise copies the old piece's template. A checklist-only change counts as a series change. Generation copies the template only for rows whose insert actually created a row. A split deletes later unfinished occurrences with their ticks.
- **Orphan sweep.** Every transaction that deletes task rows (delete, stop, split, delete-following, the chain clearing) ends with a delete of `task_checklist_items` whose task no longer exists.
- **Progress.** `observeWeek`, `observeInbox`, `observeUnfinishedBefore`, `observeUnfinishedDueThrough` and `observeCompleted` compute `checklistProgress` in their own SQL, so a tick that does not complete the task re-emits them.
```

---

## 4. docs/DESIGN.md (partial)

| old_text | new_text |
| --- | --- |
| `spoken TalkBack was not run.\n\nThe [design comparison]` (anchor: end of the Lists UI status paragraph) | insert a new paragraph between them: `**Navigation, Checklists and deadlines UI status.** Implemented in \`commonMain\` and \`androidMain\` (the weekday names): the bottom bar, the Profile menu, the week header's Profile button and relative label, the Notes \| Checklist editor, the deadline conflict dialogs and compact rows. The layout and copy are implementation defaults pending owner review (P-33), not approved targets. Device verification: see the task audit \`docs/tasks/2026-12-06-navigation-task-checklists/\`. Spoken TalkBack is deferred. Where this guide still describes the shortcut row, trips or three list kinds, this paragraph and the Navigation section take precedence.` |
| `Below the safe inset, one row: Previous week at the start, the date range in the center, Next week at the end. There is no "This week" action and no relative label.` | `Below the safe inset, one row: the Profile button (outlined account circle, named "Profile", at least 48 dp) at the start, then Previous week, the date range in the center and Next week at the end. Beneath the range, a relative label reads "Current week", "Next week" or "Previous week" for 0, +1 or −1 weeks and is absent two or more weeks away. There is no "This week" action.` |
| LINE-REPLACE `| Shortcut row (S-05, P-26) |` | `\| Bottom bar (D-49, P-33) \| A Material 3 navigation bar on Weekly and Inbox only, on the Iris surface with a Damson selected indicator, with three fixed items: Inbox (left, no badge), Weekly (middle) and a disabled right item (outlined circle glyph, named "Unavailable", no action). The floating button and snackbars sit above it. Review, History, Lists and the editor have no bar. \|` |
| `A task with a deadline shows a text due label under the title: "Due today", "Due Fri 11 Dec" or "Overdue · 4 Dec" (P-21). Rows inside the Due today overview omit it. Overdue uses the error colour; the other labels use secondary text. The words carry the meaning.` | `The title wraps, and a task with a deadline shows its short weekday (device locale) at the trailing edge of the title line, never wrapped or truncated (D-56). A deadline outside the task's week (a grandfathered row) shows "7 Dec" instead. The second line shows "Overdue" (error colour, unfinished tasks past their date), "Notes" or "Checklist · 1/3". Inbox and Overdue overview rows show "Mon 7 Dec"; Due today overview rows show no date. History keeps its own labels. The words carry the meaning.` |
| `**Notes (optional)**, **Week**, **Due date** and **Repeat** with persistent labels` | `the **Notes \| Checklist** slot, **Week**, **Due date** and **Repeat** with persistent labels` |
| `System Back returns to the week. An open editor is drawn over the screen it was opened from and closes back to it.` | `System Back returns to the tab the screen was opened from, on the same week (Inbox returns to Weekly). An open editor is drawn over the screen it was opened from and closes back to it.` |
| `\| Inbox \| Title "Inbox". A flat list:` | `\| Inbox \| Title "Inbox" in the Damson header, with the Profile button at the start and the bottom bar below. A flat list:` |
| `\| Overview \| Title "Lists". Rows of at least 56 dp, oldest list first: the name and a detail line, "List · 5 items" or "Shopping list · 3 items · Trip in progress" ("Trip in progress" also for a Checklist).` | `\| Overview \| Title "Lists". Rows of at least 56 dp, oldest list first: the name and a detail line, "List · 5 items" or "Checklist · 3 items".` |
| `a "Kind" radio group (List, Shopping list, Checklist)` | `a "Kind" radio group (List, Checklist)` |
| LINE-REPLACE `| Shopping list or Checklist detail, no trip |` | `\| Checklist detail \| The same, without checkboxes, scheduling, "Done (N)" or swipes (delete is in the row menu); Move up, Move down and "Add from tasks" remain. A template is used only in the task editor. \|` |
| LINE-DELETE `| Trip, preparing |` and LINE-DELETE `| Trip, in progress |` | (removed, D-51) |
| `for a Shopping list or Checklist, "Delete “{name}”? Its items will be deleted."; either adds "The trip in progress will be discarded." when it has a trip.` | `for a Checklist, "Delete “{name}”? Its items will be deleted."` |
| `Success: "Added N items", plus ", M already on the list".` | `Success: "Added 2 items. Skipped 2: 1 already on the list, 1 repeated in your selection." plus "1 task no longer exists." when relevant (D-57).` |

Insert the new Navigation section before `## Inbox, Review, History and week chooser (P-26)`:

```
## Navigation (D-49, D-50, P-33)

Status: implemented; the placement is a P-33 default pending owner review.

| Element | Appearance and interaction |
| --- | --- |
| Profile button | At the start of the Damson header on Weekly and Inbox: the outlined `account_circle` icon (copied as in P-12), named "Profile". It opens an anchored dropdown with exactly: Lists, Completion history, Review unfinished tasks, Categories, Profile settings, each at least 48 dp and with no counts. Categories and Profile settings are disabled (greyed, disabled semantics, no action). Review is always enabled and opens its empty state at zero. Back or a tap outside closes the menu without navigating. |
| Back | Editor: the existing discard flow. Menu open: Back closes it. Lists: import, then detail, then overview. Overview, History and Review: back to the originating tab on the same week. Inbox: back to Weekly. Weekly: the system handles it. A notification tap opens the editor over Weekly, or over Inbox for a task with no week. |
| Selected week | Switching tabs never changes the selected week. A fresh launch opens Weekly on the current week. |
```

Add after the Editor additions paragraph. Anchor: REPLACE `and "Couldn't open the task." with Retry.` → same, then:

```

**Checklist mode and deadline conflicts (D-52 to D-55, P-33).** Notes \| Checklist is a segmented choice in the Notes slot. Switching keeps both drafts. Checklist mode shows, top to bottom:
- an existing task's "From “{template}”" line and its items (a checkbox that ticks a stored item at once, disabled for items added in this draft; an editable title; Remove);
- "Add from template" for the source template's items not yet attached (hidden when the template is gone);
- a Template dropdown ("None" or a Checklist) with its items preselected, Select all and Clear;
- one-off items and an "Add item for this task" field whose rejected text stays with its error;
- "Will attach (N)" with the titles in the order Save stores them;
- the notices "Every remaining item is checked. You can complete the task from its checkbox after saving." and "Adding items reopens this task.".

Save with the other mode's content asks "Remove the notes?" or "Remove the checklist? N of M items are checked." with Keep editing and Remove and save. The due-date and first-repeat pickers allow only the task's week, and Today and Tomorrow are disabled outside it. A week change that leaves the deadline outside the week shows "Deadline {Fri 11 Dec} is outside {range}." on the Due date row with Pick date and Clear (hidden for repeating tasks); Save is blocked and focuses that row. Scheduling or moving one task from the Inbox or Review shows a dialog with the same sentence and Choose date, Clear deadline and Cancel. A bulk move shows "{N} tasks have deadlines outside {range}." with "Use the same weekday in {range}", "Clear deadlines" (only when no conflicting task repeats) and Cancel. Both add "Reminders move with their deadlines." when an affected task has a reminder.
```

Not drafted for DESIGN.md: the verification items 6 and 7 in "Adaptation and design acceptance" (item 7 describes trips), and the Lists UI status paragraph's trip wording.

---

## 5. README.md, AGENTS.md, CLAUDE.md

**README.md**

| old_text | new_text |
| --- | --- |
| `Lists (standalone lists, shopping lists and checklists with reusable trips, scheduling an item as a task and importing task titles; schema v5, D-42 to D-48) followed as an owner-approved pre-trial addition. Their verification is in the task audit (`docs/tasks/2026-12-06-lists-checklists/`).` | `Lists (standalone Lists and reusable Checklist templates, scheduling an item as a task and importing task titles; schema v5, D-42 to D-48) followed as an owner-approved pre-trial addition (verification: task audit `docs/tasks/2026-12-06-lists-checklists/`). A second owner-approved pre-trial change (D-49 to D-58, schema v6) replaced the shortcut row with a bottom bar and a Profile menu, and added a relative week label, per-task checklists attached from Checklist templates (trips were removed), week-bounded deadlines and compact rows. It is implemented; verification: see the task audit `docs/tasks/2026-12-06-navigation-task-checklists/`. Its layout defaults (P-33) are pending owner review.` |
| `\| Implemented local schema v5 and storage rules \|` | `\| Implemented local schema v6 and storage rules \|` |
| `Above the category list, the shortcut row opens **Inbox** (tasks without a week; "Add to Inbox", "Schedule" and a collapsed Completed section), **Review** (unfinished tasks from earlier weeks; select some and "Move N to…" a chosen week) and **History** (completed tasks, newest first; tap to open).` | `The bottom bar switches between **Inbox** (tasks without a week; "Add to Inbox", "Schedule" and a collapsed Completed section) and **Weekly**; its right-hand item is disabled. The Profile icon at the top left opens a menu with **Lists**, **Completion history** (completed tasks, newest first; tap to open) and **Review unfinished tasks** (unfinished tasks from earlier weeks; select some and "Move N to…" a chosen week). Categories and Profile settings are disabled.` |
| `up to an hour late, with **Allow exact timing**. The app needs no network.` | `up to an hour late, with **Allow exact timing**. In the editor, choose Notes or Checklist; a checklist can start from a Checklist template made under Lists, and ticking its last item completes the task. A task with a week can only have a deadline inside that week. The app needs no network.` |
| `The schema is version 4; upgrading is non-destructive, and an older APK cannot open a v4 database.` | `The schema is version 6; upgrading is non-destructive, and an older APK cannot open a v6 database.` |

**AGENTS.md** (scope)

| old_text | new_text |
| --- | --- |
| `D-32, D-37 to D-48)` | `D-32, D-37 to D-58)` |
| `standalone lists, shopping lists and checklists with reusable trips, scheduling a list item as one linked task, and importing task titles into a list.` | `standalone Lists, Checklist templates used inside tasks, scheduling a list item as one linked task, and importing task titles into a list. A second owner-approved pre-trial change (D-49 to D-58) adds a bottom bar (Inbox, Weekly, a disabled third slot), a Profile menu whose Categories and Profile settings entries are disabled (no account screens), a relative week label, per-task checklists, week-bounded deadlines and compact rows.` |
| `list sharing, prices, budgeting, pantry inventory or automatic shopping schedules.` | `list sharing, shopping trips, prices, budgeting, pantry inventory or automatic shopping schedules.` |

**CLAUDE.md** (scope paragraph)
- old_text: `Lists (standalone lists, shopping lists and checklists with reusable trips, scheduling an item as a task and importing task titles; schema v5) were added as an owner-approved pre-trial change (D-42 to D-48). Their verification is in the task audit, and their UI layout is an implementation default pending owner review (P-31).`
- new_text: `Lists (standalone Lists and reusable Checklist templates, scheduling an item as a task and importing task titles; schema v5) were added as an owner-approved pre-trial change (D-42 to D-48), and a second one (D-49 to D-58, schema v6) added a bottom bar with a Profile menu, a relative week label, per-task checklists, week-bounded deadlines and compact rows. Verification is in the task audits; the Lists layout (P-31) and the navigation and checklist layout (P-33) are implementation defaults pending owner review.`
- Also REPLACE `and no list sharing, prices,` → `and no list sharing, shopping trips, prices,`.

---

## 6. PRODUCT_SPEC.md, ARCHITECTURE.md, ROADMAP.md

**PRODUCT_SPEC.md**

| old_text | new_text |
| --- | --- |
| `Their verification is recorded in the task audit, not here.` | same, then ` Navigation and task checklists (FR-22, FR-23, with changes to FR-10, FR-13, FR-18, FR-20 and FR-21) followed as a second owner-approved pre-trial change (D-49 to D-58); their criteria are AC-78 to AC-109, and verification is recorded in the task audit, not here.` |
| `on any task, independent of the assigned week, shown as a text label on the row and used for ordering inside a category (D-34).` | `on any task; a task with a week has its deadline inside that week (D-55). It is shown on the row and used for ordering inside a category (D-34, D-56).` |
| `found from a shortcut on the weekly planner and scheduled` | `found from the Inbox tab and scheduled` |
| `Lists, reached from a "Lists" shortcut on the weekly planner. Create, rename and delete lists of three fixed kinds (List, Shopping list, Checklist; D-43);` | `Lists, reached from the Profile menu. Create, rename and delete lists of two fixed kinds (List and Checklist; D-51);` |
| LINE-REPLACE `| FR-20 |` | `\| FR-20 \| Checklist templates (kind Checklist): a reusable set of items with no check-off, scheduling or trips, used when creating or editing a task (FR-23). Editing or deleting a template never changes tasks that used it (D-51). \|` |
| `Duplicates are skipped and the original tasks are unchanged (D-47). \|` | same, with the pipe retained, then ` The report counts tasks added, already on the list, repeated in the selection and no longer existing (D-57). \|`, then the two rows below |
| `no trip history, no item notes or quantities, no moving items between lists, no change of a list's kind, and no editing of a reusable list during a trip.` | `no trips (removed, D-51), no item notes or quantities, no moving items between lists and no change of a list's kind. Categories and Profile settings are disabled menu entries only; there is no category management, account or settings screen.` |

New rows:
- `| FR-22 | Navigation: a bottom bar on Weekly and Inbox (Inbox, Weekly, a disabled third item) and a Profile menu (Lists, Completion history, Review unfinished tasks, and disabled Categories and Profile settings). The week header names the current, next or previous week. Selecting a tab never changes the selected week (D-49, D-50). |`
- `| FR-23 | Task checklists: a task holds notes or its own checklist, optionally attached from a Checklist template. Items tick off per task. Ticking the last item completes the task, and completing the task ticks the rest (D-52 to D-54). |`

**ROADMAP.md**

| old_text | new_text |
| --- | --- |
| `Implemented (D-32, D-37 to D-48):` | `Implemented (D-32, D-37 to D-58):` |
| `standalone lists, shopping lists and checklists with reusable trips, "Schedule as task" linked to one planner task, and import of task titles.` | `standalone Lists and reusable Checklist templates, "Schedule as task" linked to one planner task, and import of task titles; then a second owner-approved pre-trial change (D-49 to D-58, schema v6): a bottom bar (Inbox, Weekly, a disabled third slot) with a Profile menu, a relative week label, Checklist templates attached to tasks as per-task checklists that complete the task, week-bounded deadlines and compact rows. Trips were removed.` |
| `Lists verification is in its task audit.` | `Lists and navigation/checklist verification is in their task audits (`docs/tasks/2026-12-06-lists-checklists/`, `docs/tasks/2026-12-06-navigation-task-checklists/`).` |
| `Lists UI defaults (P-31) \| None committed \|` | `Lists UI defaults (P-31), the navigation and checklist defaults (P-33), and the grandfathering and reminder-shift choices (task decisions C-1, C-4) \| None committed \|` |
| `v1.1 was delivered in three parts:` | `v1.1 was delivered in four parts:` |
| `an owner-approved addition before the trial (D-42).` | same, then ` Then navigation, task checklists and week-bounded deadlines (schema v6, D-49 to D-58).` |

**ARCHITECTURE.md**

| old_text | new_text |
| --- | --- |
| `their verification is recorded in the task audit `docs/tasks/2026-12-06-lists-checklists/`. The verified toolchain` | `their verification is recorded in the task audit `docs/tasks/2026-12-06-lists-checklists/`. Navigation (bottom bar and Profile menu), per-task checklists, week-bounded deadlines and compact rows (schema v6, `AutoMigration(5, 6)`, D-49 to D-58) are implemented; device verification: see the task audit `docs/tasks/2026-12-06-navigation-task-checklists/`. The verified toolchain` |
| `\| `moveTasks(ids, week?)` \| `MoveTasksResult(moved, missing)`; one transaction, only `week_start` and `updated_at` change, null week only for non-series rows \|` | `\| `moveTasks(ids, week?, deadlines)` \| Sealed `MoveTasksResult`: `TasksMoved(moved, missing)`, or `DeadlineConflicts(conflicts, missing)` which writes nothing; one transaction; `week_start`, `updated_at` and, for a resolved deadline, `due_date` and `reminder_at` change; null week only for non-series rows \|` |
| `\| `moveTask`, `completeTask`, `reopenTask` \|` | `\| `completeTask`, `reopenTask` \|` (there is no `moveTask`) |
| the same row, after it | add rows: `observeTaskChecklist(id)` and `observeChecklistTemplates()` (`Flow`s); `setChecklistItemChecked(id, checked)` → `ChecklistItemUpdated`, `ChecklistItemUnchanged`, `ChecklistItemNotFound` |
| `writes the task and, with a repeat, its series only.` | `writes the task, its checklist items and, with a repeat, its series and series items, in one transaction.` |
| `Schema and storage rules are in the [data model](DATA_MODEL.md).` | same, then a new paragraph: `The write boundary also runs the pure `validateTaskDraft` (`task/DeadlineRule.kt`: checklist titles and the week-bounded deadline rule, with grandfathering). `TaskCompletionWriter` (`data/`, internal) is the one complete and reopen writer, used by `TaskRepository` and by `ListRepository.setItemChecked` for linked items, so a checklist task's items follow every completion path. The pure planners `planCompletion`, `planTick` and `planReopen` (`task/TaskChecklist.kt`) are shared with the test fakes.` |
| `` `Trip`, `TripItem`, the ID value classes, `ListKind` and `TripPhase` with stable ids)`` | `` `ChecklistTemplate`, the ID value classes and `ListKind` (`list` or `checklist`; a stored `shopping` reads as `checklist`))`` |
| `is the only entry point to the four list tables.` | `is the only entry point to the list tables `lists` and `list_items`. The trip tables stay in the schema with their v5 rows and are not read or written.` |
| `re-reads the list, its items and its trip in one read transaction whenever any of the four list tables or `tasks` changes.` | `re-reads the list and its items in one read transaction whenever a list table or `tasks` changes.` |
| `and `setItemChecked` on a linked item (the planner's complete and reopen statements) write `tasks`` | `and `setItemChecked` on a linked item (through `TaskCompletionWriter`, the planner's complete and reopen path) write `tasks`` |
| `` `ItemsImported(added, skippedDuplicates, missing)` `` | `` `ItemsImported(added, skippedAlreadyOnList, skippedRepeatedInSelection, missing)` `` |
| LINE-DELETE `| `startTrip`, `setTripItemSkipped`` | (trips removed) |
| `delete item, finish trip), the schedule flow, the quick-add and extra text entries` | `delete item), the schedule flow, the quick-add text entry` |
| `; a trip is restored from the database.` | `.` |
| `(`listDetailRows`, `tripRows`, `importRows`)` | `(`listDetailRows`, `importRows`)` |
| `` `PlannerShortcut.Lists` (after History), `` | (delete) |
| `The pure helpers `plannerShortcuts`, `inboxRows`,` | `The pure helpers `inboxRows`,` |
| `and `AutoMigration(4, 5)`, so the builder registers no migration` | `, `AutoMigration(4, 5)` and `AutoMigration(5, 6, spec = Migration5To6Spec::class)` (the spec relabels the `shopping` list kind), so the builder registers no migration` |
| `list, item and trip models, results and validation` | `list and item models, the Checklist template model, results and validation` |
| `the reminder runtime and TimeFormat.android` | `the reminder runtime, TimeFormat.android and WeekdayNames.android` |

Insert before `- **Platform slots.**`:
- `- **Navigation (D-49).** `PlannerTab` (Week, Inbox) and `PlannerDestination` (Week, Inbox, Review, History, Lists) are in `WeeklyPlannerUiState` with `isProfileMenuOpen`; the tab is not kept across process death (D-25). `selectTab` never changes `selectedWeek`. `navigateBack` closes the menu first, then returns Review, History and Lists to the originating tab and Inbox to Weekly; it is ignored while an editor is open. `PlannerBottomBar` and `ProfileMenuButton` are shared Compose. `onMessageAction(Show)` is ignored while an editor is open (D-58).`
- `- **Checklist editor and conflicts (D-52 to D-55).** `EditorFields` carries `contentMode`, the checklist draft and a template draft; `TaskEditorState` tracks stored items and `pendingTicks` (ticks are immediate writes through `setChecklistItemChecked`). `ContentRemovalPrompt` drives the U-2 dialog. `ChecklistEditorSection` and `ContentModeChoice` render the Notes slot. `MoveChooser` and `MoveConflictDialog` run the single and bulk conflict flows over `moveTasks`; `sameWeekdayIn` and `boundedPickerStart` are pure helpers. `compactDueLabel` and `compactDetail` build the compact rows; weekday names come from the `WeekdayNames` expect/actual.`

---

## 7. Facts confirmed in code

- **Strings in `PlannerText.kt`.** All of these exist.
  - Menu: `PROFILE`, `MENU_LISTS`, `MENU_HISTORY`, `MENU_REVIEW`, `MENU_CATEGORIES`, `MENU_PROFILE_SETTINGS`.
  - Bar: `INBOX`, `WEEKLY`, `UNAVAILABLE`.
  - Checklist editor: `ALL_CHECKED_NOTICE`, `ADDING_REOPENS_NOTICE`, `REMOVE_NOTES`, `REMOVE_AND_SAVE`, `fromTemplate`, `willAttach`, `removeChecklist(checked, total)`.
  - Conflicts: `CHOOSE_DATE`, `CLEAR_DEADLINE`, `CLEAR_DEADLINES`, `REMINDERS_MOVE`, `deadlineOutsideWeek`, `bulkDeadlineConflict`, `useSameWeekday`.
  - Rows: `checklistProgress` ("Checklist · 1/3"), `dueOutsideWeekLabel`, and `ChecklistTickFailed` ("Couldn't update “…”.").
- **`ProfileMenu.kt`.**
  - It has five entries in the plan order.
  - Categories and Profile settings use `enabled = false` and an empty click.
  - Review is always enabled.
  - Each item is at least 48 dp.
- **`BottomBar.kt`.**
  - It is a Material 3 `NavigationBar` with three items.
  - The Inbox and Weekly items have no badge.
  - The right item has `enabled = false`, an empty click and a content description of "Unavailable".
  - It sits on the Iris (surface) container, and its selected indicator is the header colour.
- **`ListKind` and `DayflowDatabase`.**
  - `ListKind` has `LIST` and `CHECKLIST`, and `fromId("shopping")` returns `CHECKLIST`.
  - `DayflowDatabase` is at version 6, with `AutoMigration(5, 6, spec = Migration5To6Spec::class)`. `onPostMigrate` runs the `UPDATE lists SET kind = 'checklist' WHERE kind = 'shopping'` statement. The trip entities are still declared, with no `@DeleteTable`.
- **`6.json`.** Identity hash `e3c346fb5832de2c6709d622c19d0339`. It contains both trip tables, and `content_mode` appears on `tasks` and `task_series`. Index names are `index_task_checklist_items_task_id_position` and `index_series_checklist_items_series_id_position`.
- **Deadline rule and moves.**
  - `DeadlineRule.kt` implements `deadlineFitsWeek`, `validateTaskDraft` (grandfathering is applied when both the week and the due date are unchanged), `DeadlineChoice` and `shiftedReminder`.
  - `moveTasks` returns `DeadlineConflicts` without writing.
  - A `SetTo` choice shifts the reminder. A `Clear` choice and a move with no choice leave it unchanged. `Clear` is a conflict for a series row.
  - `TaskRepository` has no `moveTask`.
- **Completion and checklists.**
  - `TaskCompletionWriter` is shared by `TaskRepository` and `ListRepository`.
  - `deleteOrphans` is called after the task deletes in `deleteTask` and the other delete paths.
  - `insertSeriesItems` and `copySeriesItems` cover the four series-creation points (create, add a repeat, split, restart).
  - `planCompletion`, `planTick` and `planReopen` match the U-1 behaviour.
- **Navigation.**
  - `navigateBack` behaves as drafted.
  - `Show` is ignored while an editor is open for the `SavedToInbox` and `MovedTasks` messages. The `SavedToWeek` case goes through a guard at line 1055 (`editor != null -> Unit`), which I did not read in full.
  - The Inbox header has the Profile button at the start and a title, with no Back arrow.
  - On Weekly, the Profile button is passed into `WeekHeader`.
- **Rows and Lists text.**
  - `compactDueLabel` and `compactDetail` match D-56.
  - Lists text has the new import report wording. Lists rows use `supportsCheckOff`.
  - The trip UI is gone from `lists/ui` (only one `Trip` reference remains, in `ListsText.kt`).
  - `PlannerShortcut` and `plannerShortcuts` no longer exist anywhere in `src`.

## 8. Items I could not confirm

- **Test and device results.** I did not read any test results, the host test count or the device evidence. Every status line therefore defers to the task audit.
- **Migration transaction.** The code comment says `onPostMigrate` runs inside the migration's transaction. I did not confirm this at runtime; `TaskMigrationV6Test` is the evidence.
- **`SavedToWeek` Show guard.** The line-1055 guard I saw (`editor != null -> Unit`) is presumably the Show guard. I did not read its context.
- **Pieces I did not read.**
  - The `observeWeek` SQL progress subqueries (AC-90).
  - `Review` row rendering (the weekday on Review rows).
  - The chooser dialogs' exact button order in `InboxScreen` and `ReviewScreen`.
  - The `WeekdayNames` actual.
- **Icon count.** P-12 says "15 `ImageVector`s". The count is now higher (Inbox, Profile, Weekly and Unavailable were added). I did not count, so P-12 is not patched.

## 9. Contradictions the plan did not anticipate (patched above unless noted)

1. **P-31.** Items (2), (3) and (9) also describe three kinds and trip dialogs, not only the items the plan lists. The marker covers these.
2. **V1_SPEC AC rows.**
   - AC-46 (the editor keeps the reminder, but moves now shift it).
   - AC-58 and AC-61 (kinds).
   - AC-71 (snackbar wording).
   - AC-73 (the newer-version stamp 6 now fails to describe the app, since v6 is current).
   - AC-75 (trip rows).
3. **V1_SPEC narrative.**
   - The Task editor field order sentence.
   - The "Trial-readiness" status line mentions the shortcut row.
   - The AC-83 label reverses a sentence in the Weekly screen bullets.
4. **DESIGN.md.**
   - The Inbox, Review and History intro says system Back returns to the week.
   - The Lists dialog row mentions trips.
   - Adaptation items 6 and 7 mention the shortcut row and trips. These are not patched; they need a second pass.
5. **DATA_MODEL.md.** The Move bullet, the Deletion bullet, the `dueDate` row and the lines on `deleteList` and the trip lock.
6. **README.** The "Using the planner" paragraph is already stale from before this task ("This week" button, trash button "under the week" in the editor). I did not touch it, except for the shortcut-row sentence and the schema version, which this task changes. The "schema is version 4" line was stale for v5 as well.
7. **DECISIONS.md P-30.** Its downgrade sentinel ("stamp version 6") is a v5 record. It is left as history, and P-32 states the new stamp of 7.
8. **Other docs.** A grep found `shopping`/`trip` hits in `docs/WORKFLOW_CONFIG_CONTRACT.md` (one hit, probably unrelated, not read). The workflow and implementation-plan docs are outside this assignment.
9. **AGENTS.md exclusion.** I added "shopping trips" to the exclusions. The owner removed trips, but this is a new prohibition, so please confirm before applying.

## 10. Files not drafted

Every assigned file has a draft in sections 1 to 6. DESIGN.md is partial, and its second pass is listed at the end of section 4. No file was edited and no command was run.
