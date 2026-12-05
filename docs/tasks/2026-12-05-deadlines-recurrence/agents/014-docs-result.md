Outcome: patches drafted for all 12 assigned files. Nothing was written and no commands were run. I read the task records, the current docs and the frozen code (`PlannerText.kt`, `Recurrence.kt`, `WeekLabels.kt`, `TaskOrdering.kt`, `DayflowDatabase.kt`, `AndroidTaskStorage.kt`, `2.json`, `MainActivity.kt`, `TaskOperations.kt`). Unless stated, "old" is an exact substring of the current file and "new" replaces it. All paths are under `c:\Users\mmiha\Programming\Dayflow\`.

Wording rule used throughout: code is "implemented". Host-test results are "pending the final check". Device and visual items are "pending". Nothing claims emulator acceptance.

---

## 1. docs/ROADMAP.md

**Edit 1.** Insert a row after the v1 row, and change the v2 and v3 rows.

old:
```
| v2 — Planning basics | Inbox for unassigned tasks; optional day assignment and Today view; unfinished-task review/rescheduling; dedicated completion history | Manual backup and restore |
| v3 — Organization and routines | User-managed categories; basic daily/weekly recurrence | Projects/lists beyond categories; task priorities; search and filters; one reminder per task |
```
new:
```
| v1.1: Trial readiness | Implemented in code, device acceptance pending: compact one-row week header; optional deadlines with due labels and ordering; inline due overview on the current week; basic daily/weekly recurrence (schema v2). Planned follow-ups, not started: Inbox for unassigned tasks; unfinished-task review/rescheduling; dedicated completion history; one reminder per task | None committed |
| v2 — Planning basics | Optional day assignment, to be reviewed against use after the trial | Manual backup and restore |
| v3 — Organization and routines | User-managed categories | Projects/lists beyond categories; task priorities; search and filters |
```

**Edit 2.** Replace the paragraph below the table.

old:
```
The weekly view and basic manual movement between weeks already ship in v1. v2 extends planning with unscheduled tasks and optional days; it does not replace the weekly experience.
```
new:
```
The weekly view and basic manual movement between weeks already ship in v1. v1.1 (D-32) is the milestone after v1. The owner plans a one-week trial of Dayflow once v1.1 is complete, so the trial follows the milestone and is not part of it. v1.1 is delivered in parts: this part covers the header, deadlines, due overview and recurrence, and the four follow-ups above remain. The separate Today view was removed from the roadmap; due tasks show inline in the weekly planner. v2 keeps optional day assignment and backup/restore. None of these replaces the weekly experience.
```

---

## 2. docs/PRODUCT_SPEC.md

**Edit 1.** Status line.

old: `Status: agreed product scope, with implementation defaults identified in the [decision log](DECISIONS.md). Updated 2026-12-02.`
new: `Status: agreed product scope, with implementation defaults identified in the [decision log](DECISIONS.md). Updated 2026-12-05 for milestone v1.1.`

**Edit 2.** Insert the milestone requirements after the categories line.

old: `Categories: Work Tasks, Personal Development, Events, Shopping, Random, Fitness.`
new:
```
Categories: Work Tasks, Personal Development, Events, Shopping, Random, Fitness.

## Milestone v1.1: Trial readiness (first part)

v1.1 follows v1 (D-32). The owner will start using Dayflow after the whole milestone, so the one-week trial comes after it. Status of this part: implemented in code. Final automated checks and device acceptance are pending (see the task audit `docs/tasks/2026-12-05-deadlines-recurrence/`). Acceptance criteria are AC-18 to AC-31 in the [V1 specification](V1_SPEC.md#milestone-11-trial-readiness).

| ID | Requirement |
| --- | --- |
| FR-09 | Compact week navigation: one pinned row with previous week, the date range and next week. Tapping the range away from the current week returns to it (D-33). |
| FR-10 | An optional deadline (a local calendar date) on any task, independent of the assigned week, shown as a text label on the row and used for ordering inside a category (D-34). |
| FR-11 | An inline overview on the current week of unfinished tasks due today and overdue, across all assigned weeks (D-35). |
| FR-12 | Daily and weekly recurrence. Each occurrence is its own task with its own deadline and completion. Edits and deletes can apply to "This occurrence" or "This and following" (D-36). |

Follow-ups, recorded and not started: Inbox for unassigned tasks, unfinished-task review/rescheduling, dedicated completion history and one reminder per task.
```

**Edit 3.** Scope boundary.

old: `Not in v1: inbox, daily view, date-specific scheduling, reminders, recurring tasks, priorities, projects,`
new: `Not in v1 (v1.1 adds deadlines and recurring tasks; see above): inbox, daily view, date-specific scheduling, reminders, recurring tasks, priorities, projects,`

Add a sentence at the end of that paragraph, after `...iPhone delivery.`:
```
 v1.1 adds deadlines and daily/weekly recurrence to the weekly planner. It still has no daily planning or Today screen, reminders, Inbox, review, completion history, networking or accounts.
```

**Edit 4.** Fix the roadmap pointer in the manual-backup sentence only if you want to be explicit. No change is required; backup stays in v2.

---

## 3. docs/V1_SPEC.md

**Edit 1.** Intro.

old: `Details marked **proposed default** can be changed during review without changing the agreed product scope.`
new: `Details marked **proposed default** can be changed during review without changing the agreed product scope. The [Milestone 1.1](#milestone-11-trial-readiness) section adds to this specification. Lines marked "Superseded by Milestone 1.1" no longer describe the current app.`

**Edit 2.** Range and relative label.

old: `Below it, a relative label names the current, next or last week.`
new: `Below it, a relative label names the current, next or last week. *Superseded by Milestone 1.1 (AC-18, D-33): the relative label is removed.*`

**Edit 3.** "This week" button.

old: `and a "This week" button that returns to the current week. **Confirmed design target (D-31):** the centered control row sits above the range;`
new: `and a "This week" button that returns to the current week. *Superseded by Milestone 1.1 (AC-18, D-33): there is no "This week" button; tapping the range away from the current week returns to it.* **Confirmed design target (D-31, header part superseded by D-33):** the centered control row sits above the range;`

**Edit 4.** In-category order.

old: `The shared ordering is implemented, and the weekly planner screen shows it.`
new: `The shared ordering is implemented, and the weekly planner screen shows it. *Order inside a category superseded by Milestone 1.1 (AC-22, D-34): unfinished tasks with a deadline first, then unfinished tasks without one, then completed tasks.*`

**Edit 5.** Editor field order.

old: `Fields appear in the table's order: title, category, notes, week.`
new: `Fields appear in the table's order: title, category, notes, week. *Superseded by Milestone 1.1 (D-34): Due date and Repeat follow Week.*`

**Edit 6.** Trash position.

old: `ends with a red trash button labelled "Delete task", directly below the Week field; a new task has none.`
new: `ends with a red trash button labelled "Delete task"; a new task has none. *Position superseded by Milestone 1.1 (D-34): it is at the end of the form, after Repeat. In v1 it sat directly below the Week field.*`

**Edit 7.** Spoken heading.

old: `The week heading speaks the range together with its relative label.`
new: `The week heading speaks the range together with its relative label. *Superseded by AC-18: it speaks the range, then "current week" or the return action.*`

**Edit 8.** AC-02.

old: `| AC-02 | Previous/next controls select adjacent weeks, including year boundaries; current-week control returns correctly. |`
new: `| AC-02 | Previous/next controls select adjacent weeks, including year boundaries; current-week control returns correctly. *The "This week" control is superseded by AC-18.* |`

**Edit 9.** Insert the milestone section and a boundary sentence.

old:
```
## Release boundary

v1 is ready when
```
new:
```
## Milestone 1.1: Trial readiness

Status: **implemented** in code (first part of milestone v1.1, D-32 to D-36). Final host-test results and device/emulator acceptance are **pending**; see the task audit. AC-01 and AC-03 to AC-17 stay valid. The exact AC-09 dialog text stays for tasks that do not repeat. Agent choices are in P-17 to P-21.

**Header (D-33).** One pinned row: Previous week, the date range, Next week. There is no "This week" text and no relative label. The arrows move exactly one week. Away from the current week, tapping the range returns to the current local week and a return icon shows inside the same target. On the current week the range has no tap action.

**Deadline (D-34).** Each task may have a due date: a local calendar date, independent of its assigned week. The editor order is Title, Category, Notes, Week, Due date, Repeat, then Delete at the end of the form (U-3). The Due date row offers Today, Tomorrow, Pick date and Clear; a week-only task is saved with the same taps as before. Rows show "Due today", "Due Fri 11 Dec" or "Overdue · 4 Dec". Inside a category the order is unfinished with a deadline (earliest first), unfinished without one, then completed; ties go by creation time, then ID.

**Due overview (D-35).** The current week's list starts with "Due today" (only when unfinished tasks are due today; up to 3 shown, "Show all N" expands inline) and a collapsed "Overdue (N)" row. Empty sections are hidden, and other weeks show none. Deadlines are read across all assigned weeks, so a task assigned to next week and due today appears in the overview and in next week's category, and does not change this week's counts.

**Recurrence (D-36).** Repeat offers None, Daily and Weekly. Each occurrence is its own task, placed in the week containing its due date. Edits and deletes that could affect later occurrences offer "This occurrence" and "This and following".

| ID | Scenario and expected result |
| --- | --- |
| AC-18 | The header is one row: Previous, range, Next, with no "This week" text and no relative label. The arrows move one week, including 28 Dec 2026 – 3 Jan 2027. On another week, tapping the range selects the current week and the return icon shows. On the current week the range has no click action. At 200% text the range breaks only after the dash. Every target is at least 48 dp. The spoken name is the range plus "current week", or "Return to current week" when away. Supersedes the AC-02 "This week" control and the relative-label part of the spoken heading. |
| AC-19 | A v1 database with tasks (incomplete, completed, notes absent and present) upgrades to v2 with every field unchanged and no due date or series. Nothing is wiped. |
| AC-20 | The editor has a Due date row (Today, Tomorrow, Pick date, Clear). Save stores the local date. A week-only task saves with the same taps as before. Changing the week keeps the due date and the reverse. |
| AC-21 | Dated rows show "Due today", "Due {EEE d MMM}" (year added when it differs from today's) or "Overdue · {d MMM}". A completed task never shows "Overdue"; a past due date shows the plain label (C-4). |
| AC-22 | Order inside a category: unfinished with a deadline (earliest first), unfinished without one, then completed in creation order. Ties go by `createdAt`, then ID. Category order and counts are unchanged. Supersedes D-15 inside a category. |
| AC-23 | Current week: "Due today" appears only with at least one unfinished task due today and shows at most 3 rows, then "Show all N" expands inline. "Overdue (N)" starts collapsed. Both are hidden when empty and absent on other weeks. |
| AC-24 | A task assigned to next week and due today appears in the overview and in next week's category; this week's counts are unchanged. Completing it from the overview updates both after one storage call. Editing from the overview returns to the browsed week. Saving such an edit without changing the week closes quietly. "Saved to…" appears only for a new task, or when the week changed to one other than the browsed week. |
| AC-25 | Local midnight, resume and a time-zone change recompute today, the overview, labels and the return icon, and run generation. A view on the old current week follows to the new one only when no editor, dialog or sheet is open. No task's week or deadline changes. |
| AC-26 | Repeat offers None, Daily and Weekly. Without a due date, choosing one asks for the first due date; cancelling leaves Repeat at None. The rule shows in words before Save ("Repeats every Saturday", "Repeats daily"). |
| AC-27 | Occurrences are separate tasks with their own deadline and completion, placed in the week of their due date. Completing a Saturday occurrence on Sunday leaves exactly one occurrence on the next Saturday. A weekly series anchored Sat 26 Dec 2026, prepared with today = 27 Dec 2026, puts one occurrence in the week of 28 Dec 2026, due 2 Jan 2027. A series across 28 Mar 2027 keeps one occurrence per Saturday. |
| AC-28 | Editing an occurrence's title, category, notes, due date or repeat asks for the scope. "This occurrence" changes only that row. "This and following" changes it and later unfinished occurrences (including individually changed ones, U-2); earlier ones and completed ones are untouched. A week-only change asks nothing. A Repeat change offers only "This and following". Changing the due date from Saturday to Sunday with "This and following" leaves exactly one row for this occurrence, and every later generated occurrence is a Sunday. |
| AC-29 | Deleting an occurrence (editor or swipe) offers both scopes and the confirm button names the scope. Stopping a series (Repeat None, "This and following") keeps this occurrence and all earlier and completed ones. Reopening the kept occurrence shows Repeat None and saving it asks no scope question. |
| AC-30 | Repeated browsing, relaunch, a retried save and completion toggles never create a second row for the same series and date, and an early-completed occurrence is not duplicated by a rename-only split. Generation stops at the horizon. After an absence only missed occurrences in the last 7 days are created (U-1). If generation fails, the week and the due list still load and the next trigger retries. |
| AC-31 | All new flows work offline and survive a restart. |

Not part of this part of the milestone: Inbox, unfinished-task review, completion history and one reminder per task (follow-ups); notifications; recurrence rules other than daily and weekly.

## Release boundary

v1 is ready when
```
and append at the end of the Release boundary paragraph:
```
 Milestone 1.1 is complete only after its follow-ups are delivered. The owner's one-week trial follows the milestone. This part is ready for owner review when AC-18 to AC-31 are checked on a device or emulator; that check is pending.
```

---

## 4. docs/DECISIONS.md

**Edit 1.** Header.

old: `Updated 2026-12-04.`
new: `Updated 2026-12-05.`

**Edit 2.** Annotate superseded rows by changing their opening text.

- old `| D-15 | Task order within a week:` → new `| D-15 | **Order inside a category superseded by D-34.** Task order within a week:`
- old `| D-30 | Task deletion UI.` → new `| D-30 | **The trash button's position (directly below Week) is superseded by D-34: it is at the end of the form.** Task deletion UI.`
- old `| D-31 | Use the I2 Damson colors` → new `| D-31 | **The header part is superseded by D-33.** Use the I2 Damson colors`
- old `| P-13 | The weekly header puts` → new `| P-13 | **Superseded by D-33.** The weekly header puts`
- In P-15, old `**C7:** the editor's trash button is start-aligned right after the Week field and disabled` → new `**C7:** the editor's trash button is start-aligned at the end of the form (after Repeat since D-34; it was right after the Week field) and disabled`
- In P-12, old `Planner icons are 14 `ImageVector`s` → new `Planner icons are 15 `ImageVector`s`. Also old `Controls (add, check, chevrons, delete, expand, undo)` → new `Controls (add, check, chevrons, delete, expand, undo, today)`. `today` is the Material `today` v17 icon, copied verbatim from the Android Studio bundle, and its source comment stays in `PlannerIcons.kt`.

**Edit 3.** New confirmed rows, inserted after the D-31 row.

```
| D-32 | Roadmap milestone "v1.1: Trial readiness" follows v1. It contains this task's delivered items (compact header, deadlines, due overview, daily/weekly recurrence, schema v2) and the follow-ups Inbox, unfinished-task review/rescheduling, dedicated completion history and one reminder per task. The separate Today view is removed from the roadmap; due tasks show inline in the weekly planner. v2 keeps optional day assignment and backup/restore. Basic daily/weekly recurrence leaves v3 and one reminder per task leaves v3 P1. The owner's one-week trial follows the milestone. | The owner wants a complete trial-ready set before real use, with the weekly planner as the main experience (D-01). Confirmed by the owner on 2026-12-05 (task prompt and answer U-4). Refines D-07 and the roadmap: the Today view is no longer planned. |
| D-33 | Compact week header: one pinned row of Previous week, the date range and Next week. The "This week" label and the relative-label row are removed. The arrows move exactly one week. Away from the current week, tapping the range returns to the current local week and a return icon shows inside the same target; on the current week the range has no tap action. The year stays clear across New Year, the range wraps only between its two dates at 200% text, targets are at least 48 dp, and the accessible name is the range plus "current week" or the return action. Supersedes the header part of D-31 and P-13. | Saves vertical space and removes a permanent control the new range tap replaces. Confirmed by the owner on 2026-12-05 (task prompt). Implemented; device verification pending. |
| D-34 | Deadline. An optional due date per task, stored as a local calendar date (`yyyy-MM-dd`), independent of the assigned week. The editor has a Due date row with Today, Tomorrow, Pick date and Clear. Existing tasks migrate with no deadline. Rows show "Due today", "Due Fri 11 Dec" or "Overdue · 4 Dec", always as text. Inside each category: unfinished dated tasks (earliest first), unfinished undated tasks, then completed tasks; ties by `createdAt`, then ID. This supersedes the in-category order of D-15. The editor order is Title, Category, Notes, Week, Due date, Repeat, and the delete button moves to the end of the form (U-3), which supersedes the "directly below Week" position of D-30. | Deadlines and the weekly assignment answer different questions, so they stay independent. Confirmed by the owner on 2026-12-05 (task prompt and answer U-3). Implemented; device verification pending. |
| D-35 | Due overview. On the current week only, the top of the list shows "Due today" (only with unfinished tasks due today; up to 3 titles with checkboxes, and "Show all N" expands inline) and a separate collapsed "Overdue (N)". Empty sections are hidden. Deadlines are read across all assigned weeks, and category counts still count only tasks assigned to the week. An overview row and its category row are the same task: either opens the same editor, completing from either updates both once after storage confirms, and closing the editor keeps the browsed week. It refreshes at local midnight, on resume and on a time-zone change. | Due work stays visible without a separate screen. Confirmed by the owner on 2026-12-05 (task prompt). Implemented; device verification pending. |
| D-36 | Recurrence. Repeat offers None, Daily and Weekly. Without a due date a repeat asks for the first due date, and weekly repeats on that weekday. Each occurrence has its own identity, deadline and completion, and lives in the week containing its due date, whether or not earlier ones are finished. A late completion does not shift the series. Completed and missed occurrences are kept. Complete and reopen affect one occurrence, and moving an occurrence's week keeps its deadline and the series. Edits and deletes that could affect later occurrences offer "This occurrence" and "This and following", and the confirmation names the scope. Stopping a series keeps its history. Generation is bounded and creates no duplicates. After an absence, only missed occurrences from the last 7 days are created (U-1). "This and following" replaces later unfinished occurrences, including individually changed ones, and keeps completed ones (U-2). | Recurring work becomes a schedule without a backlog. Confirmed by the owner on 2026-12-05 (task prompt and answers U-1 and U-2). Implemented; device verification pending. |
```

**Edit 4.** New proposed rows, appended after P-16 (agent choices, not owner-approved).

```
| P-17 | Schema v2 and migration. `tasks` gains nullable `due_date`, `series_id` and `occurrence_date` (TEXT), indexes `index_tasks_due_date` and a UNIQUE `index_tasks_series_id_occurrence_date`, and a new `task_series` table (`repeat_rule` as stable ids `daily`/`weekly`, never ordinals). There is no foreign key, because adding one would need a table rebuild; the repository enforces the link and never deletes series rows. The upgrade is Room `AutoMigration(1, 2)`, accepted by the implementer (F-12, C-11) because the configured Room 2.8.5 KMP/KSP setup supports it. Destructive fallback stays off. | Non-destructive upgrade with the least hand-written SQL. Room's generated SQL rebuilds `tasks` inside one transaction. The v1-fixture migration test passed in the integration check; the final run and an upgrade in place on the emulator remain required. Once a device is on v2, an older APK cannot open its database. |
| P-18 | Generation. `prepareOccurrences(today, through)` runs in one immediate write transaction and touches only series that need generation. Dates in `(max(generated_through, today − CATCH_UP_DAYS), min(through, until_date)]` are inserted with `INSERT OR IGNORE`; `CATCH_UP_DAYS = 7` (the value is U-1; the constant name is an agent choice). `through = min(max(selected.endDate, current.next().endDate), today + MAX_HORIZON_DAYS)`, with `MAX_HORIZON_DAYS = 366`. `generated_through` is a high-water mark, so a deleted occurrence is not regenerated. The 7-day floor applies only here, never to create, edit, split or delete. Create and edit write only the current row. The ViewModel calls `prepareOccurrences` at start-up, on each week selection, on each date check and after a successful recurring save. A failure is caught and the next trigger retries. | Bounded work and no duplicates by construction (unique index plus high-water mark), without the repository reading a time zone. |
| P-19 | Contract details from test preparation and implementation. C-4: a completed task with a past due date shows the plain due label, never "Overdue", with ordinary spaces around the "·". C-5: completed tasks in a category keep creation order regardless of due date. C-6: a repeat change wins as "This and following" only, and field comparison uses the normalized values that would be saved. C-7: an occurrence reports "repeats after" only while the series has a later grid date on or before its end, so the last occurrence of a stopped series opens with Repeat None and asks no scope question. C-8: repository preconditions throw before not-found or validation results and before any write. C-9: `prepareOccurrences` with `through` at or below `generated_through` writes nothing. C-10: the `headerSecondary` palette token is kept although the compact header no longer uses it. | Makes the owner decisions testable. The palette token is a design-doc decision outside this task. |
| P-20 | Date changes. "Today" and the current week are recomputed at local midnight (a ViewModel timer using `durationUntilNextLocalMidnight`), on activity resume, and on time-zone, time and date changes. `App` takes a `PlatformDateChangeEffect` slot (default no-op), and `MainActivity` implements it with ON_RESUME and a not-exported broadcast receiver. A view on the old current week follows to the new one only when no editor, dialog or category sheet is open. The overview expansion resets when the date changes. | Keeps shared code free of Android imports and uses no new dependency. The current week is not left behind, and a user in the middle of an edit is never moved. |
| P-21 | UI choices without a design target, **implementation defaults pending owner review, not approved design** (C-12). (1) Overview: "Due today" styled like a category header with name and count and no toggle or plus; its rows reuse the task row without swipe and repeat the "Due today" label; "Show all N" is a text button with no "Show fewer" (only a date change collapses it); "Overdue (N)" looks like a category toggle with a chevron; the overview sits above the "Nothing planned…" line; nothing shows while it loads, and a failure shows one inline row with "Try again". (2) Due date row: filter chips Today, Tomorrow and Pick date plus a Clear text button; the value shows as "Fri 11 Dec 2026" or "None"; Clear is disabled while a repeat is set. (3) Repeat row: None, Daily and Weekly chips with the rule in secondary text. (4) Date picker: Material 3 `DatePickerDialog` with OK and Cancel, titled "Choose a due date" or "Choose the first due date". (5) Scope dialogs: stacked full-width buttons. The save prompt reads "This task repeats. Which occurrences should change?" with "This occurrence" and "This and following"; when only the latter applies it reads "Changing the repeat changes this and the following occurrences." Delete keeps the existing question with "Delete this occurrence" and "Delete this and following". (6) Header: away from the current week, the range and a 20 dp `today` icon form one pill-shaped button of at least 48 dp; header bottom padding went from 16 to 12 dp. (7) Due label colour: overdue uses the error colour plus the word "Overdue"; other labels use secondary text, and "Due today" has no extra emphasis. | These are the implementer's choices from existing components and theme colours. They are listed in the PR for owner review. Device and visual verification is pending. |
```

---

## 5. docs/DATA_MODEL.md

**Edit 1.** Status line.

old: `Status: implemented local schema v1 (Room), updated 2026-12-03.`
new: `Status: implemented local schema v2 (Room), updated 2026-12-05; v2 is the milestone v1.1 schema (D-34 to D-36). Final host tests and an upgrade in place on a device are pending.`

**Edit 2.** Columns and indexes.

old: `| completedAt | `completed_at` | INTEGER NULL | Epoch milliseconds UTC; NULL means incomplete |`
new: the same row plus:
```
| dueDate | `due_date` | TEXT NULL | ISO-8601 local date (`yyyy-MM-dd`) of the deadline; independent of `week_start` (D-34). NULL for tasks without a deadline and for every task migrated from v1 |
| seriesId | `series_id` | TEXT NULL | The `task_series.id` this occurrence belongs to; NULL for tasks that do not repeat. No foreign key |
| occurrenceDate | `occurrence_date` | TEXT NULL | ISO date: this row's key within its series. It does not change when this occurrence alone is edited; it is reassigned only when the row moves to a new series (create, one-off to recurring, split) |
```
old: `Index: `index_tasks_week_start` on `week_start`.`
new:
```
Indexes: `index_tasks_week_start` on `week_start`; `index_tasks_due_date` on `due_date`; and the UNIQUE `index_tasks_series_id_occurrence_date` on (`series_id`, `occurrence_date`). SQLite allows many NULLs in a unique index, so tasks that do not repeat are unaffected.
```

**Edit 3.** New section before the category catalog.

old: `## Category catalog`
new:
```
## Task series

Table `task_series` (entity `TaskSeriesEntity`) holds the template and bounds of a repeating task. Series rows are never deleted, so history keeps its link. There is no foreign key (adding one would rebuild `tasks`); the repository enforces the link.

| Column | SQL type | Meaning |
| --- | --- | --- |
| `id` | TEXT NOT NULL, primary key | Series ID |
| `title`, `category_id`, `notes` | TEXT, TEXT, TEXT NULL | Template for generated occurrences, with the same rules as `tasks` |
| `repeat_rule` | TEXT NOT NULL | Stable ID `daily` or `weekly`, never an ordinal |
| `anchor_date` | TEXT NOT NULL | First due date; fixes the weekday of a weekly series |
| `until_date` | TEXT NULL | Last date, inclusive; set when the series is stopped or split |
| `generated_through` | TEXT NOT NULL | High-water mark: dates up to it have already been generated, so a deleted occurrence does not return |
| `created_at`, `updated_at` | INTEGER NOT NULL | Epoch milliseconds UTC |

The domain `Task` reads its `Occurrence` (series ID, occurrence date, rule, series end) through a LEFT JOIN, so observing a week also follows `task_series`.

**Generation (P-18).** Occurrence n is the anchor plus n days (daily) or 7n days (weekly), computed only on local dates, so time zones, daylight saving and New Year do not change it. Each new row copies the series template, sets `week_start` to the Monday containing the date, `due_date = occurrence_date = d`, and is incomplete. `prepareOccurrences(today, through)` inserts dates in `(max(generated_through, today − 7 days), min(through, until_date)]` with `INSERT OR IGNORE`, then sets `generated_through`. `through` is the later of the selected week's end and the end of next week, capped at today + 366 days. Dates older than the 7-day window are never stored (U-1); weeks more than a year ahead show only what is already stored.

**Series operations** (each in one immediate write transaction; "later" means a greater occurrence date in the same series):

| Operation | Effect |
| --- | --- |
| Create with repeat | Inserts the series (`anchor = generated_through = due date`) and its first row; no further generation |
| One-off task becomes recurring | New series; the task becomes its first occurrence |
| Edit, "This occurrence" | Updates only that row; its `occurrence_date` stays |
| Edit, "This and following", Repeat None (stop) | `until_date` becomes this occurrence's date; later unfinished rows are deleted; this row and completed rows are kept |
| Edit, "This and following", with a repeat (split) | Old series ends the day before. Later unfinished rows are deleted, including individually changed ones (U-2). A new series starts at this row's due date, and this row moves to it. Later completed rows on the new schedule move to it. The new series is filled from its anchor up to the old `generated_through`, without the 7-day floor |
| Delete, "This occurrence" | Physical delete; the high-water mark keeps it from returning |
| Delete, "This and following" | `until_date` becomes the day before; this row and later unfinished rows are deleted; completed rows are kept |

Scope is ignored for tasks that do not repeat. Preconditions (`IllegalArgumentException`, before any write): a repeat without a due date, and "This occurrence" with a changed repeat on a recurring task.

## Category catalog
```

**Edit 4.** Storage bullets.

old: `- **Ordering (confirmed, D-15).** Catalog category order, then incomplete before complete, then ascending `createdAt`, then ID. It is applied`
new: `- **Ordering (confirmed, D-15 as superseded by D-34).** Catalog category order; then unfinished tasks with a due date (earliest first), unfinished tasks without one, and completed tasks (in creation order, whatever their due date); ties by ascending `createdAt`, then ID. It is applied`

old: `- **Week reads.** Tasks are read by `week_start`.`
new: `- **Week and due reads.** Tasks are read by `week_start`; the due overview reads unfinished tasks with `due_date` on or before a date across all weeks (`observeUnfinishedDueThrough`).`

old: `- **Focused, atomic updates.** Each repository operation is one SQL statement:`
new: `- **Focused, atomic updates.** Each non-series repository operation is one SQL statement (series operations use several statements in one transaction):`
and the edit statement `an edit updates title, category, notes and week together (D-20)` → `an edit updates title, category, notes, week and due date together (D-20)`.

**Edit 5.** Migration policy bullet 1.

old: `- The current schema is version 1. Its exported JSON is committed at `apps/mobile/composeApp/schemas/app.dayflow.data.DayflowDatabase/1.json`; the build regenerates it, so schema drift shows up in review.`
new:
```
- The current schema is version 2. The exported JSON of each version is committed under `apps/mobile/composeApp/schemas/app.dayflow.data.DayflowDatabase/` (`1.json`, `2.json`); the build regenerates it, so schema drift shows up in review.
- **1 to 2 (implemented).** Room `AutoMigration(1, 2)` declared on `DayflowDatabase` (P-17). It adds three nullable columns to `tasks`, two indexes and the `task_series` table. Every v1 task keeps all its fields and gets no due date and no series. `TaskMigrationTest` builds a v1 file from the `1.json` statements and opens it with the v2 database. Its final run and an upgrade in place on a device or emulator are pending.
```

**Edit 6.** Last paragraph.

old: `No recurrence, priority, project, day, reminder, account, agent assignment or remote version fields are required for v1.`
new: `No priority, project, day, reminder, account, agent assignment or remote version fields exist yet. v2 (v1.1 follow-ups included) also needs fields for Inbox, review and completion history; they are not designed yet.`

Also change "v2 introduces unassigned tasks" paragraph's lead to `The Inbox follow-up (v1.1) and day assignment (v2) introduce unassigned tasks, so `weekStart` may become nullable;`.

---

## 6. docs/ARCHITECTURE.md

**Edit 1.** Status paragraph. Append:
```
 The milestone v1.1 additions (compact header, deadlines, due overview, daily/weekly recurrence, schema v2, date-change hook) are implemented in code; their final host-test results and device verification are pending.
```

**Edit 2.** Repository table: replace three rows and add two.

old rows for `observeWeek`, `editTask(id, draft)` and `deleteTask(id)` → new:
```
| `observeWeek(weekStart)` | `Flow<List<Task>>` in display order (`TaskDisplayOrder`, D-34); emits after every committed change to that week |
| `observeUnfinishedDueThrough(date)` | `Flow<List<Task>>` of unfinished tasks with `dueDate` on or before `date`, any assigned week, ordered by due date, `createdAt`, ID |
| `prepareOccurrences(today, through)` | Idempotent generation of series occurrences (P-18); writes nothing when no series needs it; throws on storage failure |
| `editTask(id, draft, scope)` (title, category, notes, week, due date and repeat together) | `TaskUpdated`, `TaskUnchanged`, `TaskInputRejected`, `TaskNotFound`. `scope` (`ChangeScope.THIS_OCCURRENCE` by default, or `THIS_AND_FOLLOWING`) applies only to a recurring task |
| `deleteTask(id, scope)` | `TaskDeleted`, `TaskNotFound`; `scope` as for edit |
```
The `createTask` row also covers `draft.repeat`: it writes the task and, with a repeat, its series only. Replace the sentence "Each change is one SQL statement, run with its read-back in one immediate write transaction." with: `Each change runs with its read-back in one immediate write transaction; series operations use several statements in that transaction.` Add: `The repository never reads a time zone; "today" is always passed in. Preconditions throw `IllegalArgumentException` before any write.`

**Edit 3.** Android construction. After `...MainActivity passes the repository to the shared App.` add: ` The database declares `AutoMigration(1, 2)`, so the builder registers no migration and still has no destructive fallback.`

**Edit 4.** Screen state. The `TaskOperations` bullet: `(observe, create, edit, complete, reopen, delete)` → `(observe week, observe due, prepare occurrences, create, edit, complete, reopen, delete)`. Add bullets after "Deletion and swipes":
```
- **Due overview and rows.** `WeeklyPlannerUiState` adds `today`, `dueOverview` (`Hidden`, `Loaded(dueToday, overdue)` or `Failed`, with its own request counter and `retryDueOverview`) and the session-only `isDueTodayExpanded` and `isOverdueExpanded`. `plannerRows()` puts the pure `dueOverviewRows` first, only when the selected week is the current week: `DueTodayHeader`, up to `DUE_TODAY_PREVIEW = 3` `DueItem`s, `ShowAllDue`, `OverdueHeader`, `DueFailed`. Overview keys are prefixed `due-` or `overdue-`, so a task shown twice never collides, and `rowIndexOf` still matches only `TaskItem`. Overview tasks count as shown for completion and delete locks.
- **Editor additions.** `EditorFields` gains `dueDate` and `repeat`; `TaskEditorState` gains `datePicker` (`Due` or `RepeatStart`), `scopePrompt` and `deleteScope`. The pure `EditorScope.kt` decides when a save needs a scope (`saveScopeChoice`: none, both, or "This and following" only) and what Repeat an opened task shows (`initialRepeat`). "Saved to…" shows only when the saved week differs from the browsed week and the task is new or its week changed (F-8).
- **Date changes and generation.** The ViewModel owns a midnight timer built on the pure `durationUntilNextLocalMidnight` (`task/DayBoundary.kt`). `onDateMayHaveChanged` recomputes today and the current week, restarts the due observation and the timer, resets the expansion flags and generates occurrences. `prepare()` calls `prepareOccurrences(today, generationThrough(...))` in its own coroutine at start-up, on each week selection, on each date check and after a successful recurring save. Failures are swallowed and the next trigger retries, and the week and due observations never wait for it. The pure rules are in `task/Recurrence.kt` (`CATCH_UP_DAYS = 7`, `MAX_HORIZON_DAYS = 366`).
- **Platform date-change hook.** `App(tasks, backHandler, dateChangeEffect)` takes a `PlatformDateChangeEffect` slot (default no-op), like `PlatformBackHandler`. `MainActivity` calls it on lifecycle resume and from a not-exported receiver for the time-zone, time and date changes. No new dependency.
```
Edit the Back and Android wiring bullet: `calls App(tasks, backHandler)` → `calls App(tasks, backHandler, dateChangeEffect)`.

**Edit 5.** Source layout: after `app/dayflow/theme: ...` add `#   app/dayflow/task: categories, weeks, task model, validation, ordering, recurrence and day-boundary rules`. Also change `schemas/ # Exported Room schema JSON, committed` to keep, unchanged.

---

## 7. docs/DESIGN.md

**Edit 1.** After the status paragraph, before the design-comparison paragraph.

old: `The [design comparison](design-comparison.html) preserves exploratory alternatives`
new:
```
**Milestone v1.1 UI status.** Implemented in code and under `commonMain`: the compact week header, the due overview, the due label on rows, the editor's Due date and Repeat rows, the date picker and the scope dialogs. Device and visual verification is **pending**: header and overview at 100% and 200% text with zero and many due tasks, the editor with the keyboard open (AC-17 with the new rows), current-week, other-week and recurring-editor screenshots, and spoken TalkBack. The header is a confirmed requirement (D-33). The overview, the Due date and Repeat rows, the date picker, the scope dialogs, the header's pill shape and padding, and the due-label colour are **implementation defaults pending owner review** (P-21), not approved targets. Where this guide still describes the v1 centered header with a "This week" action, the milestone rows below take precedence.

The [design comparison](design-comparison.html) preserves exploratory alternatives
```

**Edit 2.** Header row (exact old row from the file, line 13).
new:
```
| Week header · I2 Damson (compact, D-33) | A full-width plum surface extends behind the status bar. Below the safe inset, one row: Previous week at the start, the date range in the center, Next week at the end. There is no "This week" action and no relative label. Away from the current week, the range and a 20 dp return icon form one pill-shaped button of at least 48 dp that selects the current week; on the current week the range is a heading with no tap action. Keep the header pinned as the task list scrolls. |
```

**Edit 3.** New row inserted before the Category row.
```
| Due overview (current week only, P-21) | At the top of the scrolling list. "Due today" appears only with unfinished tasks due today: a header with the name and count, up to three task rows with checkboxes and no swipe, and a text "Show all N" that expands inline. A collapsed "Overdue (N)" row with a chevron follows. Empty sections are hidden, and a load failure shows one inline "Couldn't load due tasks." row with Try again. Other weeks show no overview. |
```

**Edit 4.** Task row row.
old: `Let long titles wrap.`
new: `Let long titles wrap. A task with a deadline shows a text due label under the title: "Due today", "Due Fri 11 Dec" or "Overdue · 4 Dec" (P-21). Overdue uses the error colour; the other labels use secondary text. The word always carries the meaning.`

**Edit 5.** Paragraph below the table.
old: `Open on the current local Monday–Sunday week. The center action always returns to it. Show enough year information to distinguish a cross-year range. Wrap only between complete dates. Use “Current week”, “Next week” or “Last week” when applicable.`
new: `Open on the current local Monday–Sunday week. Tapping the range from any other week returns to it. Show enough year information to distinguish a cross-year range. Wrap only between complete dates.`

**Edit 6.** Ordering sentence.
old: `Within each category, list incomplete tasks first, then completed tasks, oldest first within each group.`
new: `Within each category, list unfinished tasks with a deadline first (earliest first), then unfinished tasks without one, then completed tasks; oldest created first within each group.`

**Edit 7.** Editor form row.
old: `Stack **Title**, **Category**, **Notes (optional)** and **Week** with persistent labels and outlined fields.`
new: `Stack **Title**, **Category**, **Notes (optional)**, **Week**, **Due date** and **Repeat** with persistent labels.`
old: `For an existing task only, place a start-aligned error-colored trash icon directly below Week.`
new: `**Due date** (P-21) offers Today, Tomorrow and Pick date chips (a Material date picker) and a Clear button, with the value shown as "Fri 11 Dec 2026" or "None"; Clear is disabled while a repeat is set. **Repeat** offers None, Daily and Weekly chips with the rule in words below. Choosing a repeat without a due date opens the picker titled "Choose the first due date". For an existing task only, place a start-aligned error-colored trash icon at the end of the form, after Repeat.`

**Edit 8.** Color table header row: `| Secondary header text | ... | Relative week label |` → use `Retained token; the compact header no longer uses it (C-10)`.

**Edit 9.** Typography.
old: `24/32 semibold for the I2 “This week” action, 20/28 medium for the date range, 14/20 regular for the relative label.`
new: `20/28 medium for the date range. The 24/32 “This week” style and the relative label are removed (D-33).`

**Edit 10.** Delete row in the interaction table. Append: ` For a recurring task the same dialog adds the scope: **Delete this occurrence** (filled) and **Delete this and following** (outlined), plus Cancel (P-21).` Add a row:
```
| Save a recurring task | If title, category, notes or due date changed, a dialog asks "This task repeats. Which occurrences should change?" with **This occurrence** and **This and following**. If only the repeat changed, it reads "Changing the repeat changes this and the following occurrences." with only **This and following**. A week-only change asks nothing (P-21). |
```

**Edit 11.** Accessibility paragraph.
old: `Read the date range and relative week together.`
new: `Read the date range with "current week", or with the return action away from the current week.`

**Edit 12.** Add a design-acceptance step 5 (pending):
```
5. Milestone v1.1 (pending): check the compact header at 100% and 200% text, on a cross-year week and away from the current week. Check the overview with none and with more than three due tasks plus overdue, and the editor's Due date and Repeat rows and scope dialogs with the keyboard open. Capture the current week, another week and the recurring-task editor for owner review.
```

---

## 8. docs/IMPLEMENTATION_PLAN.md

**Edit 1.** Status paragraph: append `Milestone v1.1 (step 3b) is implemented in code; its final checks and device acceptance are pending.`

**Edit 2.** Insert before `## 4. Verify and try it with real tasks`:
```
## 3b. Milestone v1.1: Trial readiness (first part)

Adds the compact week header, deadlines with labels and ordering, the inline due overview and daily/weekly recurrence on schema v2 (D-32 to D-36, AC-18 to AC-31). Follow-ups not started: Inbox, unfinished-task review, completion history, one reminder per task. The one-week trial follows the whole milestone.

Status (implemented, with checks pending):

- **Implemented.** Schema v2 with `AutoMigration(1, 2)` and `2.json`; the pure recurrence, day-boundary and scope helpers; repository series operations and `prepareOccurrences`; the ViewModel overview, date-change and scope state; the header, overview rows, due labels, editor rows, date picker and scope dialogs; the `App` date-change slot and the `MainActivity` hook. Agent choices: P-17 to P-21.
- **Tests written.** Pure tests for recurrence, day boundary, ordering, labels and scope; ViewModel tests with the fake; Robolectric tests for the v1 migration fixture, cross-week deadlines, generation, series operations and week placement across New Year and daylight saving; and a device harness test for the header semantics.
- **Host-test result.** PENDING: the final `testAndroidHostTest` count and result for the stable snapshot. An earlier integration run is not recorded here as a verified result.
- **Not verified.** A device or emulator run of `HeaderSemanticsAcceptanceTest`; an upgrade in place from a v1 install; the cross-week, Saturday-series, editing and stopping and offline-restart scenarios; header and overview at 200% text; the editor with the keyboard open; time-zone change in the foreground; spoken TalkBack.
- **Rollback note.** Once a device database is v2, an older APK cannot open it and destructive fallback is banned. Going back means a fix forward, or uninstalling and losing local data.
```

**Edit 3.** Verification plan paragraph.

old: `Add migration tests when a schema change is introduced.`
new: `Add migration tests when a schema change is introduced; v2 has a Robolectric test that upgrades a v1 file built from `1.json`.`

---

## 9. AGENTS.md (Scope)

old: `Build only the active release. v1 is an offline Android weekly planner with fixed categories. Do not add daily planning, account screens, networking, MCP, web, category management or agent execution to v1. Worca is development tooling, not an app runtime dependency.`
new: `Build only the active release: v1, an offline Android weekly planner with fixed categories, plus milestone v1.1 ([roadmap](docs/ROADMAP.md), D-32), which adds a compact week header, optional deadlines, an inline due overview and daily/weekly recurrence. Its follow-ups (Inbox, unfinished-task review, completion history, one reminder per task) are not started. Do not add a daily planning or Today screen, account screens, networking, MCP, web, category management or agent execution. Worca is development tooling, not an app runtime dependency.`

## 10. CLAUDE.md

old: `The first weekly planner UI (week navigation, grouped list, task editor, completion, task deletion and swipe actions) is implemented.`
new: `The first weekly planner UI (week navigation, grouped list, task editor, completion, task deletion and swipe actions) is implemented. Milestone v1.1 (compact header, deadlines, due overview, daily/weekly recurrence, schema v2) is implemented in code; its final checks and device acceptance are pending in the task audit. There is still no daily planning screen, networking or accounts.`

Also change `For Android UI/UX work, ... The approved redesign is implemented` only if you want it explicit. I left it unchanged.

## 11. README.md

**Edit 1.** The stated count in line 91.

old: `(326 host tests, 0 failures; lint passed with the two expected warnings).`
new: `(326 host tests, 0 failures; lint passed with the two expected warnings). That was before milestone v1.1; the result for this branch is PENDING: [PLACEHOLDER: final host-test count, failures and lint warnings from the check run].`

**Edit 2.** Device harness classes (line 177).

old: `and `HarnessSmokeTest`.`
new: ``HeaderSemanticsAcceptanceTest`` (the compact header's semantics; written, device run pending) and `HarnessSmokeTest`.`

I did not touch the README status paragraph. It describes v1 flows and no count.

---

## Accuracy uncertainties

1. **Follow-ups in v2.** U-4 says "remove only the Today view from v2", yet v1.1 lists Inbox, review and history. My ROADMAP patch moves those out of v2 to avoid duplicate scope, and v2 keeps day assignment and backup/restore. The coordinator should confirm.
2. **Due label placement.** The patch says "under the title". The code puts it in the title column before the Notes indicator (WeeklyPlannerScreen ~L632). Exact placement relative to the title is inferred from that.
3. **Header range style.** I kept "20/28 medium for the date range". `DayflowTheme.kt` sets `titleLarge` to 20/28 medium, but I did not confirm the header range uses `titleLarge`.
4. **P-12 count.** `PlannerIcons.kt` has 15 vectors (9 control and back, 6 category), so I changed 14 to 15. The icon's source comment was not re-read.
5. **Fake edge.** P-18 says "`prepareOccurrences` at start-up, week selection...". I took this from the implementer result, not from re-reading the ViewModel.
6. **AC-24.** I merged the "quiet save" rule from the revised planner result into the criterion. Please check it against the final tests.
7. **C-11 wording.** "Passed in the integration check" comes from decisions.md, not from a run I saw.
8. **DESIGN.md typography.** The "Header typography" row also lists the editor title. My replacement text covers only the header part, so keep the "Editor title 20/28 medium" sentence when applying.

## Placeholders left

- README: `[PLACEHOLDER: final host-test count, failures and lint warnings from the check run]`.
- IMPLEMENTATION_PLAN 3b: "Host-test result. PENDING".
- Device and emulator acceptance for AC-18 to AC-31, labelled pending in V1_SPEC, DESIGN, DECISIONS, DATA_MODEL and IMPLEMENTATION_PLAN.

I changed no stale claims outside this scope. I left the D-31 row's v1 device-acceptance text and the README status paragraph alone.
