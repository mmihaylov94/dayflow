# v1 data model

Status: implemented local schema v6 (Room), updated 2026-12-07; v3 and v4 complete milestone v1.1 (D-37 to D-41 and follow-up F001; v2 is D-34 to D-36); v5 adds Lists (D-42 to D-48, P-30); v6 adds task checklists, week-bounded deadlines and the Lists kind change (D-49 to D-58, P-32). It lives in `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/`. It is the on-device storage format, not a future API contract.

## Task

Domain model: `app.dayflow.task.Task`. Storage entity: `app.dayflow.data.TaskEntity`, table `tasks`. Mapping functions convert between them; there are no Room TypeConverters.

| Field | Column | SQL type | Encoding and rule |
| --- | --- | --- | --- |
| id | `id` | TEXT NOT NULL, primary key | Canonical lowercase UUID (`TaskId`). Generated once on creation; immutable |
| title | `title` | TEXT NOT NULL | Required; trimmed; maximum 200 Unicode code points (D-11) |
| categoryId | `category_id` | TEXT NOT NULL | Catalog `Category.id`, never the display name or enum ordinal |
| notes | `notes` | TEXT NULL | Plain text, multiline allowed; maximum 10,000 Unicode code points (D-11); blank stored as NULL |
| weekStart | `week_start` | TEXT NULL | ISO-8601 date (`yyyy-MM-dd`) of the Monday of the assigned week (D-13), or NULL for an Inbox task (D-37, relaxes D-14 for Inbox only). The repository never stores NULL for a row linked to a series, and rejects a repeating draft with no week before any write |
| createdAt | `created_at` | INTEGER NOT NULL | Epoch milliseconds UTC. Recorded once on creation |
| updatedAt | `updated_at` | INTEGER NOT NULL | Epoch milliseconds UTC. Changes only when a real change is saved |
| completedAt | `completed_at` | INTEGER NULL | Epoch milliseconds UTC; NULL means incomplete |
| dueDate | `due_date` | TEXT NULL | ISO-8601 local date (`yyyy-MM-dd`) of the deadline (D-34). A task with a week must have it inside that week (D-55, enforced at the write boundary); an Inbox task is unrestricted. Rows saved before v6 may sit outside their week and are grandfathered (see Migration policy). NULL for tasks without a deadline and for every task migrated from v1 |
| seriesId | `series_id` | TEXT NULL | The `task_series.id` this occurrence belongs to; NULL for tasks that do not repeat. No foreign key |
| occurrenceDate | `occurrence_date` | TEXT NULL | ISO date: this row's key within its series. It does not change when this occurrence alone is edited; it is reassigned only when the row moves to a new series (create, one-off to recurring, split, re-enable) |
| reminderAt | `reminder_at` | TEXT NULL | Local wall-clock reminder, `yyyy-MM-ddTHH:mm` (minute precision, so text order is time order). It is resolved to an instant only when scheduled, in the zone the device is in then; the repository never reads a time zone |
| reopenedAt | `reopened_at` | INTEGER NULL | Epoch milliseconds UTC: when the task was last reopened, or NULL if it never was (added in v4). Set only by reopen, in the same statement that clears `completed_at`, to the same instant as `updated_at`. Every other write keeps it, including edits, moves, completion, series splits and adoption; only newly inserted rows (create, generated occurrences) start NULL. The reminder check uses it: a passed reminder is not delivered late when the task was reopened after the reminder time. An edit or a move after the reminder time does not suppress it |
| contentMode | `content_mode` | TEXT NOT NULL DEFAULT `'notes'` | Stable id `notes` or `checklist` (D-52), never an ordinal. A checklist task keeps its notes column NULL (only one mode is stored, D-54) |

Indexes: `index_tasks_week_start` on `week_start`; `index_tasks_due_date` on `due_date`; the UNIQUE `index_tasks_series_id_occurrence_date` on (`series_id`, `occurrence_date`); `index_tasks_completed_at`; and `index_tasks_reminder_at`. SQLite allows many NULLs in a unique index, so tasks that do not repeat are unaffected.

`completedAt` is the completion source of truth; there is no completion boolean column (`Task.isCompleted` is derived). Reopening clears the timestamp. Completing again records a new timestamp. There is no completion log (U-6): history is read from the current `completed_at`, so reopening removes an entry, completing again shows the new time and deleting removes it. Existing completions keep their real times; nothing was backfilled.

## Task series

Table `task_series` (entity `TaskSeriesEntity`) holds the template and bounds of a repeating task. Series rows are never deleted, so history keeps its link. There is no foreign key (adding one would rebuild `tasks`); the repository enforces the link.

| Column | SQL type | Meaning |
| --- | --- | --- |
| `id` | TEXT NOT NULL, primary key | Series ID |
| `chain_id` | TEXT NOT NULL, indexed (`index_task_series_chain_id`) | The chain this piece belongs to (see below) |
| `title`, `category_id`, `notes` | TEXT NOT NULL, TEXT NOT NULL, TEXT NULL | Template for generated occurrences, with the same rules as `tasks` |
| `repeat_rule` | TEXT NOT NULL | Stable ID `daily` or `weekly`, never an ordinal |
| `anchor_date` | TEXT NOT NULL | First due date on the grid; fixes the weekday of a weekly series |
| `start_date` | TEXT NOT NULL | The piece's position in its chain: the anchor for a created or converted series; the occurrence's chain position for a split or re-enabled piece |
| `until_date` | TEXT NULL | Last date, inclusive; set when the series is stopped, split or ended |
| `generated_through` | TEXT NOT NULL | High-water mark: dates up to it have already been generated, so a deleted occurrence does not return |
| `reminder_offset_days` | INTEGER NULL | Reminder template: each generated occurrence's reminder is its due date plus this many days, −6..+6. Enforced by the repository, with no SQL CHECK |
| `reminder_time` | TEXT NULL | Template time of day, `HH:mm`. Both template columns are set or both are NULL |
| `content_mode` | TEXT NOT NULL DEFAULT `'notes'` | The template's mode, copied to generated occurrences (D-52) |
| `created_at`, `updated_at` | INTEGER NOT NULL | Epoch milliseconds UTC |

The domain `Task` reads its `Occurrence` (series ID, occurrence date, rule, series end, whether the chain continues and `chainActiveAfter`: another active piece of the chain starts on or before the row's chain position and has no end or ends on or after it) through a LEFT JOIN, so observing a week also follows `task_series`.

**Chains (P-22).** A split creates a new series piece, so the pieces of one repeating task form a chain that shares `chain_id`. A series created with a repeat, or by converting a task that never had a series, starts its own chain. An occurrence's chain position is the later of its `occurrence_date` and its series' `start_date`. Later pieces of an occurrence are pieces of the same chain whose `start_date` is after that position. The chain end is the `until_date` of the active piece (`until_date` null or on or after its `anchor_date`) with the greatest `start_date`; inactive pieces are ignored. Invariant I-1: within a chain, no chain position after a piece's high-water mark lies in the ranges of two active pieces, so generation never produces two unfinished rows at one chain position. Split, stop, delete-following and re-enable first clear the chain from the position (`clearChainFrom`): another active piece reaching the position is ended (starting at or after it) or cut back to position − 1 day (starting before it), and its unfinished rows from the position are deleted. Completed rows are never deleted.

**Generation (P-18).** Occurrence n is the anchor plus n days (daily) or 7n days (weekly), computed only on local dates, so time zones, daylight saving and New Year do not change it. Each new row copies the series template, sets `week_start` to the Monday containing the date, `due_date = occurrence_date = d`, and is incomplete. `prepareOccurrences(today, through)` inserts dates in `(max(generated_through, today − 7 days), min(through, until_date)]` with `INSERT OR IGNORE`, then sets `generated_through`. `through` is the later of the selected week's end and the end of next week, capped at today + 366 days. Dates older than the 7-day window are never stored (U-1); weeks more than a year ahead show only what is already stored. The Android reminder check also calls it in the background, but only for series that have a reminder template, through today + 14 days (P-24), so those series' reminders keep coming without the app being opened and their rows can exist two weeks ahead. Series without a template are generated only as above. Generating template series ahead of browsing is a relaxation of U-1 for them alone and is a default for owner review. The high-water mark and the unique index still prevent duplicates.

**Series operations** (each in one immediate write transaction):

| Operation | Effect |
| --- | --- |
| Create with repeat | Inserts the series (`anchor = start = generated_through = due date`, its own chain) and its first row; no further generation |
| One-off task becomes recurring | New series (inheriting the chain if the task already had a series); the task becomes its first occurrence |
| Edit, "This occurrence" | Updates only that row; its `occurrence_date` stays |
| Edit, "This and following", Repeat None (stop) | The occurrence's series ends at the occurrence date; later pieces are ended and their unfinished rows deleted; this row and completed rows are kept |
| Edit, "This and following", with a repeat (split) | The old series ends the day before. Unfinished rows after the position are deleted in the old series and later pieces (including individually changed ones, U-2), and later pieces are ended. A new piece in the same chain starts, ending at the chain end; the row moves to it. When the due date is unchanged the new anchor is the occurrence date and the row keeps its own due date. Regeneration starts after the later of the new anchor and position − 1 day, up to the highest high-water mark of the pieces involved, without the 7-day floor. Adoption candidates are rows of the chain dated on or after the position that are completed, or unfinished and dated after their own series' last date (stray rows a reopen leaves behind). A candidate moves into the new piece only when after its anchor, on its grid and within its end, one row per date with a completed row first, and only its series link changes. A stray row on a date already taken stays in its old series, and off-grid stray rows stay and nothing is generated on them (same class as R-6). The cleared range is regenerated through the same helper as re-enable |
| Reminder template | The template comes from the draft's reminder and due date when a repeat is created or added, on "This and following" with a changed reminder, and on re-enabling a repeat (the new piece takes the draft's reminder, window enforced). A deadline-only split keeps the old piece's template unless the reminder itself changed. Moved or adopted rows keep their own `reminder_at` |
| Re-enable a repeat on an occurrence of an ended chain | The row's own series is kept as it was: it has no grid date left at or after the chain position P within its end, and its high-water mark is at or past that end, so it never generates there. Its rule, completed rows and edits are history. The row moves to a new piece that inherits the chain, starts at P, is anchored at the new due date and has no end. Other active pieces are cleared from P (`clearChainFrom`). Adoption is bounded by P as for a split: earlier history is never relinked (R-14 fixed). Generation then fills (max(anchor, P − 1 day), max(anchor, G*)] with no catch-up floor, where G* is the greatest high-water mark of the cleared pieces, and sets the high-water mark to that bound; with nothing cleared it generates nothing. A moved row can sit beside a completed old row on its new date; that is accepted behaviour (R-6) |
| Delete, "This occurrence" | Physical delete; the high-water mark keeps it from returning |
| Delete, "This and following" | The series ends the day before; this row and later unfinished rows are deleted, later pieces are ended; completed rows are kept |

Scope is ignored for tasks that do not repeat. Preconditions (`IllegalArgumentException`, before any write): a repeat without a due date, and "This occurrence" with a changed repeat on a recurring task.

## Task checklists (schema v6)

Domain: `app.dayflow.task.TaskChecklist.kt`. Storage: `app.dayflow.data.TaskChecklistEntities.kt` and `TaskChecklistDao`. There are no foreign keys (as P-17).

| Table | Columns | Rules |
| --- | --- | --- |
| `task_checklist_items` | `id` TEXT PK; `task_id` TEXT NOT NULL; `title` TEXT NOT NULL; `position` INTEGER NOT NULL; `checked_at` INTEGER NULL; `checked_by_completion` INTEGER NOT NULL DEFAULT 0; `source_list_id`, `source_item_id` TEXT NULL; `created_at`, `updated_at` INTEGER NOT NULL | Index (`task_id`, `position`). `id` is client-generated, so a retried save never duplicates an item; inserts abort on a reused id. `checked_by_completion` records that a completion ticked the item, so a reopen unticks exactly those items (D-53). Source ids record the template an item came from and are read only by the editor of an existing checklist task |
| `series_checklist_items` | `id` TEXT PK; `series_id` TEXT NOT NULL; `title`; `position`; `source_list_id`; `source_item_id`; `created_at`; `updated_at` | Index (`series_id`, `position`). The series template; every generated occurrence gets its own unchecked copy with new ids. Series rows are never deleted, so these rows are never orphaned |

- **Save.** `createTask` writes the task, its items and, for a repeat, the series and its items in one transaction; a failure writes nothing. An edit applies a diff by item id: new ids are inserted unchecked, missing ids deleted, existing ids get only `title` and `position`. A save never writes `checked_at` or `checked_by_completion` for an existing id, so a tick made during the session survives it.
- **Ticks.** `setChecklistItemChecked` is stored immediately. Ticking the last item of a non-empty checklist completes an unfinished task, and unticking an item reopens a completed one, both through `TaskCompletionWriter`, the one writer shared with `ListRepository` (a linked List item). A manual complete ticks and flags every outstanding item, and a manual reopen unticks the flagged items and clears every flag; unticking an item of a completed task reopens it and clears every flag without unticking the other items. An empty checklist never auto-completes, and a save that only removes items never completes a task. A save that inserts items into a completed task reopens it.
- **Mode (D-54).** Only the selected mode is stored; confirming the removal clears `tasks.notes` or deletes the task's items in the same transaction.
- **Series template.** Each new series gets its `content_mode` and items from the draft at create, when a repeat is added to a task with no series, and on re-enabling a repeat. A "This and following" split uses the draft when the mode or items changed, and otherwise copies the old piece's template. A checklist-only change counts as a series change. Generation copies the template only for rows whose insert actually created a row. A split deletes later unfinished occurrences with their ticks.
- **Orphan sweep.** Every transaction that deletes task rows (delete, stop, split, delete-following, the chain clearing) ends with a delete of `task_checklist_items` whose task no longer exists.
- **Progress.** `observeWeek`, `observeInbox`, `observeUnfinishedBefore`, `observeUnfinishedDueThrough` and `observeCompleted` compute `checklistProgress` in their own SQL, so a tick that does not complete the task re-emits them.

## Lists (schema v5)

Domain models: `app.dayflow.lists` (`ItemList`, `ListItem`, `LinkedTask`, `ChecklistTemplate` and the others). Storage entities: `app.dayflow.data.ListEntities.kt`. Kinds and phases are stored as stable ids, never ordinals. There are no foreign keys (as P-17), so the repository keeps the rules below.

| Table | Columns | Rules |
| --- | --- | --- |
| `lists` | `id` TEXT PK; `name` TEXT NOT NULL; `kind` TEXT NOT NULL; `created_at`, `updated_at` INTEGER NOT NULL | `kind` is `list` or `checklist` (D-51). The v5 id `shopping` is relabelled `checklist` by the 5-to-6 migration, and a leftover value still reads as Checklist; set at creation and never updated. `name` follows the D-11/D-12 title rule (trimmed, at most 200 code points). Lists are read ordered by `created_at`, then `id` |
| `list_items` | `id` TEXT PK; `list_id` TEXT NOT NULL; `title` TEXT NOT NULL; `position` INTEGER NOT NULL; `checked_at` INTEGER NULL; `linked_task_id` TEXT NULL; `created_at`, `updated_at` INTEGER NOT NULL | Index `index_list_items_list_id_position`; UNIQUE `index_list_items_linked_task_id` (many NULLs allowed). Positions run 0..n-1 within a list and are rewritten in the same transaction as a move or delete. `checked_at` is the direct check-off of an unlinked item in a `list`-kind list. While an item is linked, its check state is `tasks.completed_at` and `checked_at` is NULL. Only `list`-kind lists can hold a link or a check |
| `checklist_trips` (retained, unused since v6, C-2) | `id` TEXT PK; `list_id` TEXT NOT NULL; `phase` TEXT NOT NULL; `started_at`, `updated_at` INTEGER NOT NULL | UNIQUE `index_checklist_trips_list_id`: one active trip per list. `phase` is `preparing` or `in_progress`. Finishing deletes the row; there is no trip history |
| `checklist_trip_items` (retained, unused since v6, C-2) | `id` TEXT PK; `trip_id` TEXT NOT NULL; `source_item_id` TEXT NULL; `title` TEXT NOT NULL; `position` INTEGER NOT NULL; `skipped` INTEGER NOT NULL (0/1); `bought_at` INTEGER NULL | Index `index_checklist_trip_items_trip_id`. A snapshot taken at start (D-44: every item, `skipped = 0`); a NULL `source_item_id` marks a one-off extra. `skipped` and `bought_at` are separate and a row is never both: skipping a bought row clears `bought_at`, and buying a skipped row is a precondition failure |

**Link rules.**
- **Reading.** Items are read with `LEFT JOIN tasks` on `linked_task_id`. A link to a task that no longer exists (for example after a series operation deleted unfinished rows) reads as unlinked and unchecked. Only `setItemChecked(true)` or `scheduleItem` replaces the stored link; edit, move and uncheck leave it (W-4).
- **Scheduling (D-45).** `scheduleItem` is allowed on `list`-kind lists only. If the item is linked to an existing task it returns that task and writes nothing. Otherwise it inserts one task (item title, chosen category and week, no notes, deadline, repeat or reminder), sets `linked_task_id` and clears `checked_at`, in one transaction.
- **Completion.** Checking or unchecking a linked item goes through `TaskCompletionWriter`, which uses the task's own complete and reopen statements, so the no-op rules (D-17) and `reopened_at` (P-29) apply and a checklist task's items follow (D-53).
- **Task deletion (D-46).** `deleteTask` first unlinks every item linked to the task and sets its `checked_at` to the task's `completed_at`, in the same transaction, so the item keeps the state it showed.
- **List and item deletion.** `deleteList` removes the list's items in one transaction. It does not touch the retained trip tables, so a trip row of a deleted list stays as an orphan (C-2). Neither it nor `deleteItem` writes `tasks`, and editing or deleting a Checklist template never writes task checklists.
- **Import (D-47).** `addFromTasks` writes only `list_items`: it trims titles, keeps the first of identical titles (exact, case-sensitive), skips titles already on the list, appends the rest unlinked in candidate order (Inbox first, weeks newest first, unfinished before completed, then `createdAt`, then ID) and reports task counts: added, already on the list (which takes precedence), repeated in the selection, and missing; together they equal the selected tasks (D-57). `observeImportCandidates` reads every task.

## Category catalog

| Stable ID | Display name |
| --- | --- |
| work_tasks | Work Tasks |
| personal_development | Personal Development |
| events | Events |
| shopping | Shopping |
| random | Random |
| fitness | Fitness |

The catalog is implemented as `app.dayflow.task.Category` in shared code, with `id` as the persisted key.

The catalog is hardcoded in v1. Persist IDs rather than display names or enum ordinal positions. This allows future category management to preserve existing task associations. A category-management table and UI are deferred to v3. A stored category ID outside the catalog can only come from an out-of-band database edit; reading such a row fails loudly rather than silently re-categorizing it.

## Storage and behavior

- **Inbox, review and history reads.** `observeInbox` (`week_start IS NULL`, finished or not), `observeUnfinishedBefore(week)` (unfinished, `week_start` before the week, never Inbox, never generates) and `observeCompleted` (`completed_at IS NOT NULL`, newest first). The due overview reads across all weeks, so a due Inbox task appears in it without changing any category count.
- **Move.** `moveTasks(ids, week?, deadlines)` runs in one immediate write transaction. `week_start` and `updated_at` change, and only for rows not already there (D-17). A row whose due date would fall outside the destination week needs a choice: a date in that week (the reminder shifts by the same number of days at the same time of day; task decision C-4, pending owner review) or clearing the deadline (not for a series row). A choice given for any moving row is applied, even when its deadline already fits. A missing choice for a conflicting row, a date outside the week or Clear on a series row writes nothing and returns those rows. A move to the Inbox never conflicts (D-55). Missing IDs are skipped. A null week for a series-linked row throws before any write.
- **Reminder reads.** `reminderCandidates` returns unfinished tasks with a reminder. `hasActiveReminderTemplate(today)` says whether any series with a template can still generate on or after today. The scheduled and delivered reminder records live in app-private SharedPreferences, not in the database.
- **Week and due reads.** Tasks are read by `week_start`; the due overview reads unfinished tasks with `due_date` on or before a date across all weeks (`observeUnfinishedDueThrough`). The week is a calendar date, so no instant-to-date conversion happens in the storage path, and changing the device timezone or clock never moves a task (D-14).
- **Ordering (confirmed, D-15 as superseded by D-34).** Catalog category order; then unfinished tasks with a due date (earliest first), unfinished tasks without one, and completed tasks (in creation order, whatever their due date); ties by ascending `createdAt`, then ID. It is applied in shared Kotlin (`TaskDisplayOrder`), not in SQL, because the catalog order is not stored.
- **Focused, atomic updates.** Each non-series repository operation is one SQL statement (series operations use several statements in one transaction): an edit updates title, category, notes, week and due date together (D-20); move, complete and reopen write only their own columns. `id` and `created_at` are never updated. Updates and their read-back run in one immediate write transaction.
- **No-op semantics (D-17).** An edit that matches the stored values, a move to the same week, completing a completed task and reopening an incomplete task write nothing and leave `updatedAt` unchanged.
- **Deletion (D-16).** Deletion physically removes the row. The UI asks for confirmation first (D-30). The same transaction unlinks any list item linked to the task (see [Lists](#lists-schema-v5)). Every transaction that deletes task rows also removes their checklist items (see [Task checklists](#task-checklists-schema-v6)). Synchronizable deletion markers belong to the v4 migration and sync design.
- **Validation.** Title, category and notes are validated in shared code (`validateTaskInput`) before any storage access; invalid input is never written. `validateTaskDraft` adds the checklist item titles and the week-bounded deadline rule at the same boundary (D-55). The week is type-safe: `WeekStart` can only hold a Monday (D-19).
- **Instants.** UTC instants are stored at millisecond precision and truncated before they are returned, so a returned task equals the same task read later.
- **Clock.** The clock is injected for deterministic tests. Device timestamps do not provide reliable cross-device conflict ordering.

## Migration policy

- The current schema is version 6. The exported JSON of each version is committed under `apps/mobile/composeApp/schemas/app.dayflow.data.DayflowDatabase/` (`1.json` to `6.json`); identity hashes: v2 `00082b7445d88d81d02f0982c07b7168`, v3 `c053cff890f22db3d3b8bee53b2a56af`, v4 `82eb8c4e2b3d60ec233996423e0866c7`, v5 `e3fd4f7bfbc27950751336202df1b223`, v6 `e3c346fb5832de2c6709d622c19d0339`. The build regenerates them, so schema drift shows up in review.
- **1 to 2 (implemented).** Room's generated `AutoMigration(1, 2)`, declared on `DayflowDatabase` (P-17), rebuilds `tasks` inside one transaction with the three new nullable columns and two indexes, and creates `task_series` and its index. Every v1 task keeps all its fields and gets no due date and no series. `TaskMigrationTest` builds a v1 file from the `1.json` statements and opens it with the v2 database; it passes in the final host run. On the emulator, a v1 database rebuilt from 23 rows upgraded in place to user_version 2 with the expected identity hash and every row field for field identical.
- **2 to 3 (implemented).** Room's generated `AutoMigration(2, 3)` (P-23). SQLite cannot drop NOT NULL, so Room rebuilds `tasks` in one transaction, copying every v2 column, with a nullable `week_start`, the new nullable `reminder_at` and the two new indexes, and adds `task_series.reminder_offset_days` and `reminder_time`. Existing rows keep every field and ID and get no reminder or template. `TaskMigrationV3Test` builds a v2 file from `2.json` (split weekly chain, stopped daily series, completed rows, notes, deadlines), opens it with v3 and checks every field, history, generation without duplicates (also after a reopen) and that a split, reopen and complete still work; `TaskMigrationTest` takes v1 through 2 to 3. On an API 36 emulator a v2 install with a split weekly series, a completed occurrence, a deadline task and an unfinished earlier task upgraded in place to `user_version` 3 with every task ID and field and every series field unchanged, the completed occurrence's `completed_at` kept and the series continuing without duplicate dates.
- **3 to 4 (implemented).** Room's generated `AutoMigration(3, 4)` (follow-up F001) adds the nullable `tasks.reopened_at`. Every existing row keeps every field and ID and gets NULL, so no earlier reopen is invented. `TaskMigrationV4Test` covers the upgrade, and the test that a newer database version is not wiped stamps the current version plus one. Once a device is on v4, an older APK cannot open its database.
- **4 to 5 (implemented).** Room's generated `AutoMigration(4, 5)` (P-30) only creates the four Lists tables and their four indexes. `tasks` and `task_series` are untouched, every existing row keeps every field and ID, and the new tables start empty. `5.json` differs from `4.json` only by those tables and the new identity hash. `ListMigrationV5Test` builds a v4 file from the `4.json` statements and checks that every task and series row keeps every field, that the four tables start empty and keep their unique links, that reopening wipes nothing, and that a file stamped with a newer version (6) fails with Room's missing-migration error and keeps its rows; the existing migration suites (`TaskMigrationTest`, `TaskMigrationV3Test`, `TaskMigrationV4Test`) now upgrade to v5, and `TaskMigrationV3Test` also stamps version 6 for the same check. Once a device is on v5, an older APK cannot open its database.
- **5 to 6 (implemented).** Room's generated `AutoMigration(5, 6, spec = Migration5To6Spec::class)` (P-32) adds `tasks.content_mode` and `task_series.content_mode` (default `'notes'`), creates `task_checklist_items` and `series_checklist_items` with their indexes, and the spec's `onPostMigrate` relabels the list kind `shopping` as `checklist`. Every list, item, trip, trip-item, task and series row otherwise keeps every field. The trip tables stay in `6.json` unchanged. Grandfathering (task decision C-1, pending owner review): the upgrade writes no week and no deadline; rows whose deadline lies outside their week stay, and later writes that change neither the week nor the due date keep the mismatch, while writes that change either must satisfy the rule. A shopping trip or checklist trip that was in progress before this update cannot be resumed or converted in the app. Its rows are kept unchanged in the database. A later update could show such a trip read-only or turn it into a task checklist; that is not built (owner answer U-4: the app was not live, so none are expected). `deleteList` does not clean retained rows. A file stamped with a newer version (7) fails with Room's missing-migration error. Once a device is on v6, an older APK cannot open its database. Test results: see the task audit.
- Every schema change bumps the database version and adds a Room `Migration` with a migration test.
- Destructive fallback is never enabled. A database at an unknown version fails to open instead of being wiped.

## Future migrations

Day assignment (v2) needs a defined relationship between optional planned days and weeks. v3 introduces managed category records. v4 adds account ownership and the metadata required by the chosen sync protocol. Specify and test each migration when that release is built.

No priority, project, day, account, agent assignment or remote version fields exist yet.
