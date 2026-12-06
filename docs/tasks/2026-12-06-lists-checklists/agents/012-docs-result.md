**Outcome.** Draft patches are ready for AGENTS.md, CLAUDE.md, README.md, docs/DECISIONS.md, ROADMAP.md, PRODUCT_SPEC.md, V1_SPEC.md, DATA_MODEL.md, ARCHITECTURE.md and DESIGN.md. I wrote no files and ran no commands.

I checked every behaviour claim against the source in `lists/`, `lists/ui/`, `data/` and the planner. I read `ListRepository`, `ListDao`, `ListEntities`, `ListMapping`, `ListsText`, `ListsRows`, `ListsOverviewScreen`, `ListDetailScreen`, `TripScreen`, `ListDialogs` and the `ListsViewModel` navigation, schedule, import and trip methods. I also read the `DayflowDatabase` annotation, the `App.kt` wiring, the shortcut row, `TaskRepository.detachListItems` and the `TaskMigrationV3Test` sentinel.

Two choices to know about:
- No patch states test counts or device results. Verification is pointed at the task audit only.
- The `<<DEVICE-EVIDENCE>>` placeholder appears once, in the DESIGN.md patch.

All `old_text` blocks are single-line anchors that appear once in their file, so they should survive CRLF endings. Where I insert a new section, the `new_text` starts or ends with that section and keeps the anchor line.

---

## AGENTS.md (shared source)

Edit 1
```
old_text:
D-37 to D-41), which adds a compact week header
new_text:
D-37 to D-48), which adds a compact week header
```
Edit 2
```
old_text:
and the launcher icon and native splash. Do not add a daily planning or Today screen, account screens, networking, MCP, web, category management or agent execution.
new_text:
the launcher icon and native splash, and Lists (an owner-approved pre-trial addition, D-42 to D-48): standalone lists, shopping lists and checklists with reusable trips, scheduling a list item as one linked task, and importing task titles into a list. Do not add a daily planning or Today screen, account screens, networking, MCP, web, category management, agent execution, or list sharing, prices, budgeting, pantry inventory or automatic shopping schedules.
```

## CLAUDE.md

```
old_text:
and spoken TalkBack is outstanding. There is still no daily planning or Today screen, networking or accounts.
new_text:
and spoken TalkBack is outstanding. Lists (standalone lists, shopping lists and checklists with reusable trips, scheduling an item as a task and importing task titles; schema v5) were added as an owner-approved pre-trial change (D-42 to D-48). Their verification is in the task audit, and their UI layout is an implementation default pending owner review (P-31). There is still no daily planning or Today screen, networking or accounts, and no list sharing, prices, budgeting, pantry inventory or automatic shopping schedules.
```

## README.md

The status line says "(schema v4)" and the docs table says "schema v4", so both become wrong.

Edit 1
```
old_text:
native splash (schema v4). Its host tests pass, and the new flows
new_text:
native splash (schema v4). The v1.1 host tests pass, and the new flows
```
Edit 2
```
old_text:
notification denial are host-tested only). The planner's refined flows
new_text:
notification denial are host-tested only). Lists (standalone lists, shopping lists and checklists with reusable trips, scheduling an item as a task and importing task titles; schema v5, D-42 to D-48) followed as an owner-approved pre-trial addition. Their verification is in the task audit (`docs/tasks/2026-12-06-lists-checklists/`). The planner's refined flows
```
Edit 3
```
old_text:
| Implemented local schema v4 and storage rules |
new_text:
| Implemented local schema v5 and storage rules |
```

## docs/DECISIONS.md

Edit 1: insert D-42 to D-48 after D-41.
```
old_text:
`docs/branding/` is unedited. After the scale the corner is square on both. |
new_text:
`docs/branding/` is unedited. After the scale the corner is square on both. |
| D-42 | Lists. Standalone lists and reusable checklists are added to milestone v1.1 before the owner's one-week trial, as an owner-approved change to the pre-trial scope. The weekly planner stays home (D-01), everything is offline, and list items are independent of the Inbox and the planner: only an explicit scheduling action creates a task or changes planner counts. Excluded by the owner: sharing, prices, budgeting, pantry inventory and automatic shopping schedules. Also not built: trip history, item notes or quantities, moving items between lists, changing a list's kind, bulk deletion of tasks after import, promoting an extra to a usual item and editing a reusable list during a trip. | Owner prompt 001, 2026-12-06: "Record this as an owner-approved change to the pre-trial scope". Implemented (schema v5, P-30); the UI layout is an implementation default pending review (P-31). Verification is recorded in the task audit `docs/tasks/2026-12-06-lists-checklists/`. |
| D-43 | List kinds. Three fixed kinds, chosen when a list is created and fixed afterwards: List (direct check-off, "Schedule as task", import), Shopping list (trips with shopping wording) and Checklist (trips with neutral wording, such as packing). Stored as the stable ids `list`, `shopping` and `checklist`. | Confirmed by the owner on 2026-12-06 (answers Q1–Q6), Q1. Implemented. |
| D-44 | Usual items. Every item of a Shopping list or Checklist is a usual item and starts selected on each trip; the user skips what is not needed that time. There is no per-item "usual" flag. | Confirmed by the owner on 2026-12-06 (answers Q1–Q6), Q2. Implemented. |
| D-45 | Scheduling an item. "Schedule as task" opens the category sheet (D-27), then a week chooser, and creates the task at once with the item's title only, that category and that week. A deadline or reminder is added later in the editor. Scheduling the same item again opens the existing task; completing or reopening the task shows on the item. | Confirmed by the owner on 2026-12-06 (answers Q1–Q6), Q3. Implemented. |
| D-46 | Deletion across the link. Nothing cascades. The task delete dialog stays exactly as in D-30. A deleted task leaves its item on the list, unlinked, with the last state it showed, and "Schedule as task" is offered again. The item and list delete dialogs say the scheduled task stays in the planner. | Confirmed by the owner on 2026-12-06 (answers Q1–Q6), Q4. Implemented. |
| D-47 | Import. "Add from tasks" offers all tasks, unfinished and completed, from the Inbox and every week, deduplicated: identical titles collapse to one item and titles already on the list are skipped. The original tasks keep every field; retiring them is a separate choice. | Confirmed by the owner on 2026-12-06 (answers Q1–Q6), Q5. Implemented. |
| D-48 | Trip lock. While a trip is active, the reusable items of its list cannot be edited; only one-off extras can be added. Editing can be allowed later without a schema change. | Confirmed by the owner on 2026-12-06 (answers Q1–Q6), Q6. Implemented. |
```

Edit 2: insert P-30 and P-31 after P-29.
```
old_text:
Existing rows get NULL, so no earlier reopen is invented. An older APK cannot open a v4 database. |
new_text:
Existing rows get NULL, so no earlier reopen is invented. An older APK cannot open a v4 database. |
| P-30 | Schema v5 and migration (Lists, D-42). Four new tables: `lists`, `list_items`, `checklist_trips` and `checklist_trip_items`, with the indexes `index_list_items_list_id_position`, the UNIQUE `index_list_items_linked_task_id`, the UNIQUE `index_checklist_trips_list_id` and `index_checklist_trip_items_trip_id`. There are no SQL foreign keys (as P-17): the repository deletes child rows in one transaction, `TaskRepository.deleteTask` detaches linked items in its own transaction, and reads treat a link to a missing task as unlinked. The upgrade is Room's generated `AutoMigration(4, 5)`, which only creates those tables and indexes; `tasks` and `task_series` are untouched. Destructive fallback stays off. Identity hash of `5.json`: `e3fd4f7bfbc27950751336202df1b223` (`4.json`: `82eb8c4e2b3d60ec233996423e0866c7`). Downgrade sentinel: the host test for a newer database version stamps version 6 and expects Room's missing-migration failure "from 6 to 5" with every row kept. | Follows P-17, P-23 and P-29: non-destructive upgrade with the least hand-written SQL. Once a device is on v5, an older APK cannot open its database. Verification is recorded in the task audit. |
| P-31 | Lists UI implementation defaults, **pending owner review; none is an approved design.** (1) Entry: a "Lists" chip after History with the Material outlined `checklist` icon (copied as in P-12); the chips wrap at large text. Lists are ordered by creation time, then ID; rows read "List · 5 items" or "Shopping list · 3 items · Trip in progress" ("Trip in progress" also for a Checklist); the row menu offers Rename and Delete; a round plus "New list"; empty copy "No lists yet. Create one for ideas, groceries or packing." (2) New list: a name (the D-11/D-12 title rule) and three kinds with one help line each; List is preselected and the created list opens at once. (3) List detail: tapping a row edits its title; checked items, and linked items whose task is completed, sit in a collapsed "Done (N)"; a linked item shows "Scheduled · {range}" or "Scheduled · Inbox"; "Schedule as task" is offered on every unlinked item, checked or not, and scheduling clears the check. **Swipe only on List rows** (right to left asks to delete, left to right toggles); Shopping list and Checklist rows delete from the menu. **No drag:** reordering is Move up and Move down (row menu and accessibility actions), to the neighbour in the same section. "Add from tasks" is a text button at the top; a quick-add field pinned at the bottom keeps focus. (4) Schedule flow: the week chooser is titled "Schedule in week" with a "Schedule" button and opens on the current week; success shows "Scheduled in {range}" with Show; an already scheduled item opens the existing task's editor over Lists (only while Lists is still shown); a missing item shows "This item no longer exists." (5) **Dangling links (W-4):** a link whose task row is gone, for example after a series operation, reads as unlinked and unchecked. Only checking the item or scheduling it replaces the stored link; edit, move and uncheck leave it. (6) Trips: a list with an active trip opens straight on it. **Skipping a bought item clears its bought mark** (skip wins), and "Change items" keeps the other bought marks. Extras can be removed only while preparing. "Bought (N)" is a plain heading. Finishing asks only while chosen items are not bought ("1 item not bought."). **Checklist wording:** "Start checklist", "Start", "Finish", "Done (N)", "Mark “{t}” done" and "1 item not done."; Shopping list wording: "Start shopping trip", "Start shopping", "Finish trip", "Bought (N)" and "Mark “{t}” bought". (7) **Trip-lock edges** (answer Q6 covers the items only): renaming a list during a trip is allowed, and deleting it is allowed and discards the trip, which its dialog says. (8) Import: titles match **exactly and case-sensitively** after trimming ("Bread" and "bread" become two items), and the skipped count counts distinct titles. Candidates run Inbox first, then weeks newest first, unfinished before completed, then by creation time and ID. A completed task shows "Completed" in secondary text with no strikethrough. A row already on the list shows "Already on the list" but can still be selected, and nothing is preselected. The button reads "Add N to list" and the snackbar "Added N items, M already on the list". "Add from tasks" is unavailable during a trip. (9) Dialogs: item and list delete copy as in `ListsText`; a dialog's storage failure shows inline ("Couldn't save. Try again."), and every other failed write posts a Retry snackbar. (10) Lists state survives rotation but not process death (D-25); a trip is restored from the database, and leaving Lists clears its transient state. | These are the implementers' choices from existing components and theme colours, listed for owner review. Implemented in code; verification is recorded in the task audit. |
```

## docs/ROADMAP.md

Edit 1
```
old_text:
Implemented (D-32, D-37 to D-41):
new_text:
Implemented (D-32, D-37 to D-48):
```
Edit 2
```
old_text:
adaptive and themed launcher icon with the native splash (schema v4). Host-tested and checked on Android 8.0 and 16 emulators. Remaining: spoken TalkBack walkthrough (deferred by the owner) and owner review of the default copy and limits |
new_text:
adaptive and themed launcher icon with the native splash (schema v4); Lists, an owner-approved addition before the trial (D-42 to D-48, schema v5): standalone lists, shopping lists and checklists with reusable trips, "Schedule as task" linked to one planner task, and import of task titles. The pre-Lists items were host-tested and checked on Android 8.0 and 16 emulators; Lists verification is in its task audit. Remaining: spoken TalkBack walkthrough (deferred by the owner) and owner review of the default copy, limits and Lists UI defaults (P-31) |
```
Edit 3
```
old_text:
| v3 — Organization and routines | User-managed categories | Projects/lists beyond categories; task priorities; search and filters |
new_text:
| v3 — Organization and routines | User-managed categories | Projects beyond categories (Lists shipped in v1.1, D-42, and are not projects); task priorities; search and filters |
```
Edit 4
```
old_text:
v1.1 was delivered in two parts:
new_text:
v1.1 was delivered in three parts:
```
Edit 5
```
old_text:
(schema v3, then v4 for a reminder fix).
new_text:
(schema v3, then v4 for a reminder fix), then Lists (schema v5), an owner-approved addition before the trial (D-42).
```
Edit 6
```
old_text:
| Dedicated shopping lists | P2 | After v3; try ordinary categorized tasks first |
new_text:
| Dedicated shopping lists | Resolved | Delivered in v1.1 as Lists (D-42). Sharing, prices, budgeting, pantry inventory and automatic shopping schedules remain unscheduled |
```

## docs/PRODUCT_SPEC.md

Edit 1
```
old_text:
Acceptance criteria are AC-18 to AC-56 in the [V1 specification](V1_SPEC.md#milestone-11-trial-readiness).
new_text:
Acceptance criteria are AC-18 to AC-56 in the [V1 specification](V1_SPEC.md#milestone-11-trial-readiness). Lists (FR-18 to FR-21) are an owner-approved addition to this milestone (D-42 to D-48); they are implemented, and their criteria are AC-57 to AC-77 ([V1 specification](V1_SPEC.md#lists-part-ac-57-to-ac-77)). Their verification is recorded in the task audit, not here.
```
Edit 2
```
old_text:
| FR-17 | Adaptive and themed launcher icon and a native splash screen on the brand colour (D-41). |
new_text:
| FR-17 | Adaptive and themed launcher icon and a native splash screen on the brand colour (D-41). |
| FR-18 | Lists, reached from a "Lists" shortcut on the weekly planner. Create, rename and delete lists of three fixed kinds (List, Shopping list, Checklist; D-43); add, edit, remove and reorder items. Items are independent of the Inbox and the planner; only an explicit scheduling action creates a task (D-42). |
| FR-19 | Persistent lists (kind List): check items off directly; "Schedule as task" (category, then week) creates exactly one linked task, scheduling again opens it, and completing or reopening it shows on the item. Deleting either side never deletes the other (D-45, D-46). |
| FR-20 | Reusable checklists (Shopping list, Checklist): start a trip with every item selected, skip items for this trip, add one-off extras, check items off while shopping. The trip survives closing the app; finishing restores the reusable list. The reusable items are locked during a trip (D-44, D-48). |
| FR-21 | Import: explicitly select tasks, unfinished or completed, and copy their titles into a list. Duplicates are skipped and the original tasks are unchanged (D-47). |
```
Edit 3
```
old_text:
Not in v1 (v1.1 adds deadlines, recurring tasks, Inbox, review, history and reminders; see above):
new_text:
Not in v1 (v1.1 adds deadlines, recurring tasks, Inbox, review, history, reminders and Lists; see above):
```
Edit 4
```
old_text:
and no reminder rule other than a time relative to a repeating task's due date.
new_text:
and no reminder rule other than a time relative to a repeating task's due date. Lists have no sharing, prices, budgeting, pantry inventory or automatic shopping schedules, no trip history, no item notes or quantities, no moving items between lists, no change of a list's kind, and no editing of a reusable list during a trip.
```

## docs/V1_SPEC.md

Edit 1: insert the new section before the release boundary.
```
old_text:
## Release boundary
new_text:
### Lists part (AC-57 to AC-77)

Status: **implemented** (D-42 to D-48, P-30, P-31; schema v5), an owner-approved change to the pre-trial scope. This section describes the code. Host and device results are recorded in the task audit (`docs/tasks/2026-12-06-lists-checklists/`), not here. The screen copy, list order, swipe rules, reordering by Move up/Move down instead of dragging, and the other items of P-31 are implementation defaults pending owner review. AC-01 and AC-03 to AC-17 stay valid. Not included: sharing, prices, budgeting, pantry inventory, automatic shopping schedules, trip history, item notes or quantities, moving items between lists, changing a list's kind.

| Kind (D-43, fixed at creation) | Behaviour |
| --- | --- |
| List | Direct check-off, "Schedule as task", "Add from tasks". No trips. |
| Shopping list | Reusable items and trips with shopping wording ("Start shopping trip", "Bought", "Finish trip"). "Add from tasks". No check-off outside a trip. |
| Checklist | The same, with neutral wording ("Start checklist", "Done", "Finish"), for example packing. |

**Independence (D-42).** A list's items live in their own tables. They never appear in the Inbox, week lists, category counts, the due overview, Review or History. Only "Schedule as task" inserts a task, and only checking or unchecking a linked item completes or reopens its task.

**Scheduling (D-45).** In a List, an unlinked item's menu offers "Schedule as task": the category sheet (D-27), then the week chooser titled "Schedule in week" (opens on the current week, button "Schedule"). The task has only the item's title, the category and the week. A linked item shows "Scheduled · {range}" (or "Scheduled · Inbox" if the task is later moved there) and its menu offers "Open task". Its check state is its task's.

**Deletion (D-46).** Deleting a task leaves its item unlinked with the last state it showed. Deleting an item or a list leaves the task unchanged, and both dialogs say the task stays.

**Trips (D-44, D-48).** Starting a trip snapshots every item as selected. While preparing, tapping a row skips it for this trip or includes it again, and one-off extras can be added and removed. "Start shopping" shows only the chosen rows and the extras, and a tap marks one bought. "Change items" returns to preparing. Finishing deletes the trip. Trip operations never write the reusable items, so finishing restores the list by construction.

**Import (D-47).** "Add from tasks" lists every task. Confirming appends the selected titles as unlinked items and writes no task.

| ID | Scenario and expected result |
| --- | --- |
| AC-57 (extends AC-34) | Every week shows a "Lists" chip after History. It opens the Lists overview, and Back from the overview returns to the week. The Inbox, Review and History chips and the Add path (AC-15) are unchanged. A cold launch still opens the weekly planner. |
| AC-58 | "New list" takes a name and one of List (preselected), Shopping list or Checklist; the kind cannot be changed afterwards. A blank name or one over 200 code points is rejected inline and the text is kept. A created list opens at once. A rename (also during a trip) persists across a restart. Delete asks for confirmation ("Delete “{name}”? Its items will be deleted. Scheduled tasks stay in your planner.", plus "The trip in progress will be discarded." with a trip) and removes the list, its items and its trip, with no task change. |
| AC-59 | The pinned "Add item" field appends an item and keeps focus. Tapping an item edits its title. Delete (confirmed) is in the row menu, and in a List also by a right-to-left swipe. Reordering is Move up and Move down in the row menu and as accessibility actions, to the neighbour in the same section; there is no drag. Order and titles persist across a restart. Invalid titles are rejected with the text kept. Rapid Add taps create one item. |
| AC-60 | No list, item, trip or import action changes any task, except AC-62 (scheduling inserts exactly one task) and AC-64 (checking a linked item completes or reopens its task). |
| AC-61 | In a List, checking and unchecking an unlinked item persists across a restart and a date change. Checked items move to a collapsed "Done (N)". Items stay on the list in every week. Shopping lists and Checklists have no check-off outside a trip. |
| AC-62 | In a List, "Schedule as task", a category, then a week creates exactly one task: the item's title, that category and week, and no notes, deadline, repeat or reminder. The item shows its linked week and its own check is cleared. The count for that week and category goes up by exactly one. The snackbar "Scheduled in {range}" has Show, which opens that week and reveals the task. "Schedule as task" is offered on checked and unchecked unlinked items. |
| AC-63 (duplicate scheduling) | A linked item offers "Open task", which opens the existing task's editor over the list. Calling `scheduleItem` on a linked item (rapid double confirms, a stale screen, concurrent calls) returns the existing task and creates no row. When the UI receives that result, it closes the schedule flow and opens the existing task's editor over the list. |
| AC-64 (completion; AC-07, AC-43/44, AC-49) | Completing the linked task from the week, the due overview, the Inbox, the editor or a swipe shows the item checked; reopening shows it unchecked. Checking the item completes the task: the count updates, a History entry appears and its reminder is cancelled. Unchecking reopens the task and sets `reopenedAt`. |
| AC-65 (deletion; AC-09 unchanged) | Deleting a linked task (D-30 dialog, unchanged) leaves the item on its list, unlinked, with the task's last completion state, checked or unchecked, and "Schedule as task" is offered. A link whose task row no longer exists (for example after a series operation) shows as unlinked and unchecked and offers "Schedule as task"; scheduling or checking it replaces the stale link (W-4). Deleting a linked item, or its list, leaves every field of the task unchanged. Both of those dialogs say the task stays. |
| AC-66 | "Start shopping trip" (Shopping list) or "Start checklist" (Checklist) opens preparation with every item selected, in list order. A tap on a row marks "Skip for this trip" or includes it again. Extras can be added and removed and show "Just this trip". "Start shopping" (Checklist: "Start") shows only the chosen items and the extras. |
| AC-67 | While shopping, tapping a row toggles bought. Skipped and bought are stored separately: a skipped item never appears while shopping and cannot be bought. "Change items" returns to preparation and keeps the bought marks. Skipping a bought item there clears its bought mark, so no row is both. |
| AC-68 (persistence) | Phase, skips, extras and bought marks survive a force-stop, process death and a reboot. Opening the list again lands on the same trip. Starting while a trip is active resumes it and never creates a second one. |
| AC-69 (finish) | Finishing deletes the trip. The reusable items keep their IDs, titles, order and count, with no bought marks and no extras. The next trip preselects every item again. "Finish trip" asks first only while chosen items are not bought. |
| AC-70 (trip lock) | While a trip is active, the reusable items cannot be added, edited, deleted, reordered or imported: the repository rejects each before writing, and the UI shows only the trip with extras and no "Add from tasks". Renaming the list stays allowed; deleting it discards the trip. After finishing, editing works again. |
| AC-71 (import) | "Add from tasks" lists every task, unfinished and completed, from the Inbox and every week, grouped Inbox first and then weeks newest first. Completed tasks are marked "Completed", rows already on the list say "Already on the list", and nothing is preselected. Confirming ("Add N to list") appends the selected titles as unlinked items in one transaction. Identical trimmed titles collapse to one item, and titles already on the list are skipped; matching is exact and case-sensitive. The snackbar reads "Added N items", plus ", M already on the list" when some were skipped. Every original task keeps every field, none is deleted and the scheduled reminders are unchanged. |
| AC-72 (wording) | A Shopping list says "Start shopping trip", "Bought" and "Finish trip". A Checklist uses neutral wording ("Start checklist", "Done", "Finish"), with no "shopping" or "bought" text on its screens. |
| AC-73 (migration; AC-55 pattern) | Upgrading v4 to v5, and v1, v2 and v3 through to v5, keeps every task and series row, field and ID, and creates the four new tables empty. `5.json` (identity hash `e3fd4f7bfbc27950751336202df1b223`) is committed. The upgrade is the generated `AutoMigration(4, 5)` with destructive fallback off. A file stamped with a newer version (6) fails to open with Room's missing-migration (downgrade) error and keeps every row. |
| AC-74 (AC-10, AC-52) | The merged manifest has no `INTERNET` permission. Every Lists flow works offline and survives a restart. |
| AC-75 (accessibility) | Targets are at least 48 dp, and trip rows at least 56 dp. Spoken names include "Bread, selected for this trip", "Skip “Yogurt” for this trip", "Mark “Bread” bought" and "Select “Bread”, completed". Reordering and each swipe have a non-drag, non-swipe path in the row menu. Layout is to hold at 200% text, at 360 dp width, in landscape with the keyboard open on a quick-add field, and in dark theme; results are in the task audit. |
| AC-76 (emulator example 1, verbatim) | "Create “Usual groceries” with bread, eggs, and yogurt. Start a trip, skip yogurt, add coffee just for today, and check off bread. Close and reopen Dayflow, resume the same trip, and finish it. Start a second trip: bread, eggs, and yogurt are available and unchecked, coffee is absent, and no grocery tasks appeared in the planner." (Created as a Shopping list.) |
| AC-77 (emulator example 2, verbatim) | "Create “Dayflow features,” add two ideas, and schedule one into next week. Confirm that exactly one planner task exists, the other idea stays list-only, and completing and reopening the linked task updates the roadmap item." (Created as a List.) |

## Release boundary
```
Edit 2
```
old_text:
Remaining: owner review of the P-21 and P-26 defaults and a spoken TalkBack check (deferred).
new_text:
Lists (AC-57 to AC-77) are implemented as an owner-approved pre-trial addition; their verification is recorded in the task audit. Remaining: owner review of the P-21, P-26 and P-31 defaults and a spoken TalkBack check (deferred).
```

## docs/DATA_MODEL.md

Edit 1
```
old_text:
Status: implemented local schema v4 (Room), updated 2026-12-06; v3 and v4 complete milestone v1.1 (D-37 to D-41 and follow-up F001; v2 is D-34 to D-36).
new_text:
Status: implemented local schema v5 (Room), updated 2026-12-06; v3 and v4 complete milestone v1.1 (D-37 to D-41 and follow-up F001; v2 is D-34 to D-36); v5 adds Lists (D-42 to D-48, P-30).
```
Edit 2: new section before the category catalog.
```
old_text:
## Category catalog
new_text:
## Lists (schema v5)

Domain models: `app.dayflow.lists` (`ItemList`, `ListItem`, `LinkedTask`, `Trip`, `TripItem` and the others). Storage entities: `app.dayflow.data.ListEntities.kt`. Kinds and phases are stored as stable ids, never ordinals. There are no foreign keys (as P-17), so the repository keeps the rules below.

| Table | Columns | Rules |
| --- | --- | --- |
| `lists` | `id` TEXT PK; `name` TEXT NOT NULL; `kind` TEXT NOT NULL; `created_at`, `updated_at` INTEGER NOT NULL | `kind` is `list`, `shopping` or `checklist` (D-43), set at creation and never updated. `name` follows the D-11/D-12 title rule (trimmed, at most 200 code points). Lists are read ordered by `created_at`, then `id` |
| `list_items` | `id` TEXT PK; `list_id` TEXT NOT NULL; `title` TEXT NOT NULL; `position` INTEGER NOT NULL; `checked_at` INTEGER NULL; `linked_task_id` TEXT NULL; `created_at`, `updated_at` INTEGER NOT NULL | Index `index_list_items_list_id_position`; UNIQUE `index_list_items_linked_task_id` (many NULLs allowed). Positions run 0..n-1 within a list and are rewritten in the same transaction as a move or delete. `checked_at` is the direct check-off of an unlinked item in a `list`-kind list. While an item is linked, its check state is `tasks.completed_at` and `checked_at` is NULL. Only `list`-kind lists can hold a link or a check |
| `checklist_trips` | `id` TEXT PK; `list_id` TEXT NOT NULL; `phase` TEXT NOT NULL; `started_at`, `updated_at` INTEGER NOT NULL | UNIQUE `index_checklist_trips_list_id`: one active trip per list. `phase` is `preparing` or `in_progress`. Finishing deletes the row; there is no trip history |
| `checklist_trip_items` | `id` TEXT PK; `trip_id` TEXT NOT NULL; `source_item_id` TEXT NULL; `title` TEXT NOT NULL; `position` INTEGER NOT NULL; `skipped` INTEGER NOT NULL (0/1); `bought_at` INTEGER NULL | Index `index_checklist_trip_items_trip_id`. A snapshot taken at start (D-44: every item, `skipped = 0`); a NULL `source_item_id` marks a one-off extra. `skipped` and `bought_at` are separate and a row is never both: skipping a bought row clears `bought_at`, and buying a skipped row is a precondition failure |

**Link rules.**
- **Reading.** Items are read with `LEFT JOIN tasks` on `linked_task_id`. A link to a task that no longer exists (for example after a series operation deleted unfinished rows) reads as unlinked and unchecked. Only `setItemChecked(true)` or `scheduleItem` replaces the stored link; edit, move and uncheck leave it (W-4).
- **Scheduling (D-45).** `scheduleItem` is allowed on `list`-kind lists only. If the item is linked to an existing task it returns that task and writes nothing. Otherwise it inserts one task (item title, chosen category and week, no notes, deadline, repeat or reminder), sets `linked_task_id` and clears `checked_at`, in one transaction.
- **Completion.** Checking or unchecking a linked item uses the task's own complete and reopen statements, so the no-op rules (D-17) and `reopened_at` (P-29) apply.
- **Task deletion (D-46).** `deleteTask` first unlinks every item linked to the task and sets its `checked_at` to the task's `completed_at`, in the same transaction, so the item keeps the state it showed.
- **List and item deletion.** `deleteList` removes the list's trip items, trip and items in one transaction. Neither it nor `deleteItem` writes `tasks`.
- **Trip lock (D-48).** `addItem`, `editItem`, `deleteItem`, `moveItem` and `addFromTasks` fail a precondition before any write while the list has a trip. Renaming and deleting the list stay allowed.
- **Finish.** Trip operations never write `list_items`; finishing deletes the trip and its items, which restores the list exactly.
- **Import (D-47).** `addFromTasks` writes only `list_items`: it trims titles, keeps the first of identical titles (exact, case-sensitive), skips titles already on the list, appends the rest unlinked in candidate order (Inbox first, weeks newest first, unfinished before completed, then `createdAt`, then ID) and reports missing task IDs. `observeImportCandidates` reads every task.

## Category catalog
```
Edit 3
```
old_text:
- **Deletion (D-16).** Deletion physically removes the row. The UI asks for confirmation first (D-30).
new_text:
- **Deletion (D-16).** Deletion physically removes the row. The UI asks for confirmation first (D-30). The same transaction unlinks any list item linked to the task (see [Lists](#lists-schema-v5)).
```
Edit 4
```
old_text:
- The current schema is version 4. The exported JSON of each version is committed under `apps/mobile/composeApp/schemas/app.dayflow.data.DayflowDatabase/` (`1.json` to `4.json`); identity hashes: v2 `00082b7445d88d81d02f0982c07b7168`, v3 `c053cff890f22db3d3b8bee53b2a56af`, v4 `82eb8c4e2b3d60ec233996423e0866c7`.
new_text:
- The current schema is version 5. The exported JSON of each version is committed under `apps/mobile/composeApp/schemas/app.dayflow.data.DayflowDatabase/` (`1.json` to `5.json`); identity hashes: v2 `00082b7445d88d81d02f0982c07b7168`, v3 `c053cff890f22db3d3b8bee53b2a56af`, v4 `82eb8c4e2b3d60ec233996423e0866c7`, v5 `e3fd4f7bfbc27950751336202df1b223`.
```
Edit 5
```
old_text:
- Every schema change bumps the database version and adds a Room `Migration` with a migration test.
new_text:
- **4 to 5 (implemented).** Room's generated `AutoMigration(4, 5)` (P-30) only creates the four Lists tables and their four indexes. `tasks` and `task_series` are untouched, every existing row keeps every field and ID, and the new tables start empty. `5.json` differs from `4.json` only by those tables and the new identity hash. `ListMigrationV5Test` covers the upgrade and the existing migration suites now upgrade to v5. The newer-version test (`TaskMigrationV3Test`) stamps version 6 and expects Room's missing-migration failure "from 6 to 5" with every row kept. Once a device is on v5, an older APK cannot open its database.
- Every schema change bumps the database version and adds a Room `Migration` with a migration test.
```

## docs/ARCHITECTURE.md

Edit 1
```
old_text:
The verified toolchain versions are listed in the README.
new_text:
Lists (standalone lists, shopping lists and checklists with reusable trips; schema v5, `AutoMigration(4, 5)`) are implemented as an owner-approved pre-trial addition (D-42 to D-48); their verification is recorded in the task audit `docs/tasks/2026-12-06-lists-checklists/`. The verified toolchain versions are listed in the README.
```
Edit 2: new Lists section before "Android construction".
```
old_text:
### Android construction
new_text:
### Lists

The shared package `app.dayflow.lists` holds the models (`ItemList`, `ListSummary`, `ListItem`, `LinkedTask`, `ListDetail`, `Trip`, `TripItem`, the ID value classes, `ListKind` and `TripPhase` with stable ids), the result types, `validateListText` (D-11 counting) and `ImportCandidateOrder`. `app.dayflow.data.ListOperations` is the UI's seam, as `TaskOperations` is; `ListRepository` implements it over `ListDao` (and `TaskDao` for scheduling, linked completion and import reads) and is the only entry point to the four list tables. `TaskOperations` is unchanged. Rules match `TaskRepository`: IDs and text in, never snapshots; each write and its read-back in one immediate transaction; preconditions throw `IllegalArgumentException` before any text rejection, not-found result or write; a no-op returns `Unchanged`; storage errors propagate; no time zone is read. `observeList` re-reads the list, its items and its trip in one read transaction whenever any of the four list tables or `tasks` changes. Only `scheduleItem` (inserts one task) and `setItemChecked` on a linked item (the planner's complete and reopen statements) write `tasks`, and `TaskRepository.deleteTask` unlinks linked items through `ListDao.detachTask` in its own transaction. Rules are in the [data model](DATA_MODEL.md#lists-schema-v5).

| Operation | Outcomes |
| --- | --- |
| `observeLists()`, `observeList(id)`, `observeImportCandidates()` | `Flow` of summaries; of a `ListDetail?` (null when gone); of every task in `ImportCandidateOrder` |
| `createList`, `renameList`, `deleteList` | `ListCreated`, `ListUpdated`, `ListUnchanged`, `ListDeleted`, `ListTextRejected`, `ListNotFound` |
| `addItem`, `editItem`, `deleteItem`, `moveItem`, `setItemChecked` | `ItemAdded`, `ItemUpdated`, `ItemUnchanged`, `ItemDeleted`, `ListTextRejected`, `ItemNotFound`, `ListNotFound` |
| `scheduleItem(id, category, week)` | `ItemScheduled`, `AlreadyScheduled` (writes nothing), `ItemNotFound` |
| `addFromTasks(listId, taskIds)` | `ItemsImported(added, skippedDuplicates, missing)`, `ListNotFound` |
| `startTrip`, `setTripItemSkipped`, `addTripExtra`, `removeTripExtra`, `setTripPhase`, `setTripItemBought`, `finishTrip` | `TripStarted`, `TripAlreadyActive`, `TripUpdated`, `TripUnchanged`, `TripFinished`, `ListTextRejected`, `TripNotFound`, `TripItemNotFound`, `ListNotFound` |

`app.dayflow.lists.ui.ListsViewModel` is shared code built by `App` with `viewModel { … }`, like the planner's. Its `ListsUiState` holds the screen (Overview, Detail or Import), the overview and detail load states, the dialog states (new list, rename, delete list, item edit, delete item, finish trip), the schedule flow, the quick-add and extra text entries, the import candidates and selection, a `pending` set, one message and one open-task request. It survives rotation, not process death (D-25); a trip is restored from the database. Every write is guarded against duplicate taps and nothing is shown optimistically. A dialog's storage failure shows in the dialog; any other failure posts a message with Retry. `reset()` clears every transient state and returns to the Overview. Pure row builders (`listDetailRows`, `tripRows`, `importRows`) carry the logic that host tests cover.

The planner side adds `PlannerDestination.Lists`, `PlannerShortcut.Lists` (after History), `openLists()`, `openTaskInPlace(id)` (opens a task's editor over the current destination without navigating) and `showTaskInWeek(week, category, taskId)`. `WeekChooserSheet` and `CategoryChooserSheet` take a title (and the chooser a button text) so Lists reuses them. `App` shows both ViewModels' messages through one `SnackbarHostState`, calls `listsViewModel.reset()` whenever the destination leaves Lists, and on an `AlreadyScheduled` request calls `openTaskInPlace` only while Lists is still shown.

### Android construction
```
Edit 3
```
old_text:
`DayflowApplication` in `androidApp` holds one lazily created repository per process; the planner's first week observation at launch opens the database. `MainActivity` passes the repository to the shared `App`.
new_text:
`createDayflowStorage(context)` builds one `DayflowDatabase` and returns a `DayflowStorage(tasks, lists)`, so `TaskRepository` and `ListRepository` share it. `DayflowApplication` in `androidApp` holds one lazily created storage per process and exposes `taskRepository` and `listRepository`; the planner's first week observation at launch opens the database. `MainActivity` passes both repositories to the shared `App`.
```
Edit 4
```
old_text:
`AutoMigration(2, 3)` and `AutoMigration(3, 4)`, so the builder
new_text:
`AutoMigration(2, 3)`, `AutoMigration(3, 4)` and `AutoMigration(4, 5)`, so the builder
```
Edit 5
```
old_text:
`PlannerDestination` (Week, Inbox, Review, History) is part of
new_text:
`PlannerDestination` (Week, Inbox, Review, History, Lists) is part of
```
Edit 6
```
old_text:
`App(tasks, backHandler, dateChangeEffect, reminderAccess, openTaskRequest, onOpenTaskRequestHandled)`
new_text:
`App(tasks, lists, backHandler, dateChangeEffect, reminderAccess, openTaskRequest, onOpenTaskRequestHandled)`
```
Edit 7
```
old_text:
`MainActivity` takes the repository from `DayflowApplication` and calls `App(tasks, backHandler, dateChangeEffect)`;
new_text:
`MainActivity` takes both repositories from `DayflowApplication` and calls `App(tasks, lists, backHandler, dateChangeEffect)`;
```
Edit 8: source layout.
```
old_text:
#   app/dayflow/theme: DayflowTheme (Material colour scheme plus header roles via LocalDayflowColors, named text styles)
new_text:
#   app/dayflow/theme: DayflowTheme (Material colour scheme plus header roles via LocalDayflowColors, named text styles)
                       #   app/dayflow/lists: list, item and trip models, results and validation; lists/ui: ListsViewModel, screens, row builders and texts
```
Edit 9
```
old_text:
Android database factory (driver, app-private file), createTaskRepository,
new_text:
Android database factory (driver, app-private file), createDayflowStorage, createTaskRepository,
```

## docs/DESIGN.md

Edit 1: status paragraph, inserted before the design-comparison paragraph.
```
old_text:
The [design comparison](design-comparison.html) preserves exploratory alternatives
new_text:
**Lists UI status.** Implemented in `commonMain`: the Lists shortcut, the overview, the list detail, trip preparation and shopping, "Add from tasks", the schedule flow and the list dialogs. They use the same frame (Damson bar over the Iris panel) and components as Inbox, Review and History. The layout is an implementation default pending owner review (P-31), not an approved target; the Iris/I2 direction and the one-handed shopping priority come from the owner's prompt. <<DEVICE-EVIDENCE>>

The [design comparison](design-comparison.html) preserves exploratory alternatives
```
Edit 2: shortcut row.
```
old_text:
Three assist chips:
new_text:
Four assist chips (they wrap at large text):
```
```
old_text:
and "History" with a history icon. Spoken as
new_text:
"History" with a history icon and "Lists" with a checklist icon (P-31). Spoken as
```
(If the second `old_text` does not match because of quote characters, use `with a history icon. Spoken as` → `with a history icon, then "Lists" with a checklist icon (P-31). Spoken as`.)

Edit 3: new section before the launcher icon section.
```
old_text:
## Launcher icon and splash (D-41, P-27)
new_text:
## Lists (P-31)

Every Lists screen uses the Inbox, Review and History frame. Back goes from "Add from tasks" to the list, from the list to the overview, and from the overview to the same week. An open editor is drawn over Lists and closes back to it. The layout below is the implemented default (P-31), not an approved target.

| Screen | Content |
| --- | --- |
| Overview | Title "Lists". Rows of at least 56 dp, oldest list first: the name and a detail line, "List · 5 items" or "Shopping list · 3 items · Trip in progress" ("Trip in progress" also for a Checklist). A tap opens the list; a trailing menu named "More actions for “{name}”" offers Rename and Delete. A round plus-only button named "New list". Empty: "No lists yet. Create one for ideas, groceries or packing." Failure: "Couldn't load your lists." with Retry. |
| New list dialog | A "Name" field and a "Kind" radio group (List, Shopping list, Checklist), each with one help line; List is preselected. "Create" reads "Creating…" while saving. A new list opens at once. |
| List detail (kind List) | Title is the list name. "Add from tasks" text button first. Rows of at least 52 dp: a square checkbox named "Check off “{title}”", the wrapping title, and for a linked item "Scheduled · 14 – 20 Dec 2026" (or "Scheduled · Inbox") in secondary text. Checked items (also linked items whose task is completed) have a Damson box and struck-through secondary text and sit in a collapsed "Done (N)". A tap on the body edits the title. A right-to-left swipe asks to delete, a left-to-right swipe checks or unchecks. The trailing menu offers "Schedule as task" (unlinked items, checked or not) or "Open task", then Edit, Move up, Move down and Delete; Move up and Move down are also accessibility actions, and there is no drag. A quick-add field "Add item" with a trailing plus is pinned at the bottom above the keyboard. Empty: "No items yet." |
| Shopping list or Checklist detail, no trip | The same, without checkboxes, scheduling, "Done (N)" or swipes (delete is in the row menu). A full-width "Start shopping trip" (Checklist: "Start checklist") button is pinned under the quick-add. |
| Trip, preparing | A hint "Tap an item to skip it this time." Each row is one target of at least 56 dp (checkbox and title): selected by default, a skipped row has an empty box and secondary text; an extra adds "Just this trip" and a remove button. A pinned "Add extra" field and a full-width "Start shopping" (Checklist: "Start"). Spoken "Bread, selected for this trip", action "Skip “Bread” for this trip". |
| Trip, in progress | Only chosen rows, each at least 56 dp and one target; a tap marks it bought (Checklist: done), with a checked box and struck-through secondary text, under a "Bought (N)" (Checklist: "Done (N)") heading after the open rows. Pinned: the "Add extra" field, an outlined "Change items" and a filled "Finish trip" (Checklist: "Finish"). Finishing asks "1 item not bought." (Checklist: "1 item not done.") only while chosen items remain. Empty: "Nothing to show. Use Change items to choose items." |
| Add from tasks | Title "Add from tasks". Groups headed "Inbox" and then week ranges newest first, with counts; unfinished tasks first, then completed ones with "Completed" in secondary text and no strikethrough. A row already on the list says "Already on the list". Every row has a selection checkbox named "Select “{title}”" (never completion); nothing is preselected. A pinned "Add N to list" ("Add to list" at 0, "Adding…" while busy). Empty: "No tasks to add yet." Success: "Added N items", plus ", M already on the list". |
| Schedule as task | The category sheet (D-27), then the week chooser sheet titled "Schedule in week" with a "Schedule" button ("Scheduling…" while busy), opening on the current week. Success: "Scheduled in {range}" with Show. |
| Dialogs | "Rename list" and "Edit item" (Save, Cancel; a storage failure shows "Couldn't save. Try again." under the field). Item delete: "Are you sure you want to delete?", plus "The scheduled task stays in your planner." for a linked item. List delete: "Delete “{name}”? Its items will be deleted. Scheduled tasks stay in your planner.", plus "The trip in progress will be discarded." with a trip. All use a text Cancel and a filled primary confirm button. |
| Messages | Retry snackbars for failed writes ("Couldn't add “{title}”." and similar), "This item no longer exists." and "This list no longer exists." |

## Launcher icon and splash (D-41, P-27)
```
Edit 4: acceptance checklist item.
```
old_text:
the new screens at 200% text and in landscape were not run.
new_text:
the new screens at 200% text and in landscape were not run.

7. Lists: check the shortcut row with its fourth chip, the overview, a List (add, check off, Done (N), schedule through both sheets, Open task, Move up and Move down, swipes), a Shopping list and a Checklist (start, skip, extra, shop, change items, finish, resume after closing the app), "Add from tasks" with a completed task and a duplicate title, and every dialog. Include 200% text, 360 dp, landscape with the keyboard open on a quick-add field, dark theme, and a tap path for each swipe. Results are recorded in the task audit; spoken TalkBack remains deferred.
```

---

## Claims I could not verify in code

1. **Test and device results.** Nothing in the patches states a test count, host result or emulator result. The patches only point at the task audit, so confirm the audit path and its `evidence/` contents exist at apply time.
2. **`ListMigrationV5Test` content.** The file exists, but I did not read it. The DATA_MODEL line "covers the upgrade" and "existing migration suites now upgrade to v5" follow the plan and the git status. I confirmed only the version-6 sentinel in `TaskMigrationV3Test`.
3. **`App` parameter order.** I confirmed `lists: ListOperations` is an `App` parameter (App.kt line 68). I did not confirm that it directly follows `tasks`. `MainActivity` passes it by name.
4. **`createTaskRepository` and `DayflowStorage` details.** These come from implementer A's report. I did not read `AndroidTaskStorage.kt`, only the `DayflowApplication` grep. The "kept" claim for `createTaskRepository` is in the layout line only.
5. **Back from the overview returning to the same week.** `App` calls `returnToWeek()`, which navigates to `Week`. I did not trace that the selected week is preserved, though planner state is the same ViewModel.
6. **"Rapid Add taps create one item" and "the field keeps focus".** `isSaving` guards exist in the ViewModel. I did not trace the focus retention in the composables.
7. **Trip survival across force-stop, process death and reboot (AC-68).** It follows from storing the trip in the database, but no device or host proof was read. AC-68 is written as the expected behaviour.
8. **AC-75 layout and accessibility.** Min-height values (52, 56 and 48 dp) and the spoken-name strings are in the code. 200% text, 360 dp, landscape, dark theme and TalkBack are not verified, and the patch says so.
9. **"Failure: Retry" on the overview.** I saw `FailedBody(message, onRetry)` but did not read what `FailedBody` renders.
10. **DESIGN "Inbox" scheduled label.** "Scheduled · Inbox" is in `ListsText.scheduledLabel` for a null week. I did not confirm a linked task can be moved to the Inbox from the UI, only that the code path exists.
11. **DATA_MODEL "Only `list`-kind lists can hold a check".** `setItemChecked` and `scheduleItem` enforce the kind. Nothing stops an out-of-band row, which is fine for a rule the repository enforces.

**Documentation ambiguity for you:**
- Lists is described as part of milestone v1.1, per your brief ("v1.1 row gains Lists"). The ROADMAP prose now says "three parts". If you would rather call it a separate pre-trial item, only the ROADMAP row, the FR/AC grouping text and CLAUDE.md need a wording change.
- The README line 149 matched "Inbox" but is the device-harness text. I left it alone.
