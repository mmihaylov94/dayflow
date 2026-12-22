# Dayflow synchronization protocol

Status: V3-06 delivers the [backend planner model](DATA_MODEL.md#backend-planner-v3-06), validation of merged results and domain fixtures. Transport, revision allocation, retention, uploads and Android sync remain planned.

This document specifies how the Android app and the backend keep one account's planner data consistent across devices, how existing local data moves into an account, and what happens when something fails. It is the single home for the protocol and for proposals P-74 to P-86, P-93 to P-95 and the synchronization part of P-90 (see the [decision log](DECISIONS.md) for individual approvals). The owner approved P-74, P-77, P-78, P-81, P-95 and the post-purge policy P-96 on 2026-12-20. P-76 remains pending. User-visible behavior is in [V3_SPEC](V3_SPEC.md#5-offline-planning-and-synchronization), sessions and sign-in in [AUTHENTICATION](AUTHENTICATION.md), API versioning and errors in [ARCHITECTURE](ARCHITECTURE.md#connected-architecture-v3-planned), and the local tables of schemas 15 and 16 in [DATA_MODEL](DATA_MODEL.md#planned-v3-changes-schemas-15-and-16). Acceptance criteria are cited by ID from [V3_SPEC](V3_SPEC.md#ac-sy-synchronization) (AC-SY, AC-MG).

Everything below describes planned behavior. Statements about the current app say "currently" and refer to the v2 code (Room schema 14, backup format 3).

## 1. Status and principles

Status: specified by V3-01. The server side is built by V3-06 to V3-09, the Android side by V3-11 to V3-17, and nothing is active in the everyday installation before the gate V3-19 ([V3_TASKS](V3_TASKS.md), D-166). V3-07 implements the server push ([§6](#6-push), [as implemented](#push-as-implemented-v3-07)); pull, snapshot and the retention job (V3-08), migration upload and account replace (V3-09) and everything on Android remain planned.

Principles:

1. **Room stays the source of the UI (D-165).** Every planner read and write goes to the local Room database exactly as today. Synchronization is a background exchange that never blocks a save and never makes a screen wait for the network (AC-SY1).
2. **The server orders changes; device clocks never decide.** The server assigns revisions. No merge or conflict decision compares device timestamps. `updated_at` is kept for display and is stamped by whichever side writes the row.
3. **No silent loss.** Every local change ends in exactly one of four ways: applied; a no-op because the other side already has the same value (same intent); dropped silently only when it is derived data (an untouched generated occurrence, which the series regenerates or the account deliberately removed); or kept as a conflict entry or notice that the user can act on (AC-SY8).
4. **Merge by unit, then validate.** Updates merge by value per [merge unit](#merge-units): a column on its own, or the columns that form one semantic value together (P-95). The merged result is checked against the [invariant catalog](#invariant-catalog) before it commits. Only explicit groups (series operations and the other intents in [Series operations](#series-operations)) are all-or-nothing.
5. **One account per installation.** The server scopes every query by the session's account and keys every row by (`account_id`, `id`). A response for another account stops synchronization ([AUTHENTICATION](AUTHENTICATION.md#10-sign-out-switching-and-isolation)).
6. **Fail closed.** If change capture is misconfigured, the local write fails visibly instead of committing a change that would never sync.
7. **Clients generate occurrences.** The server never generates recurring rows; it only arbitrates the rows devices create.

Terms used below:

| Term | Meaning |
| --- | --- |
| Installation | One app install, identified by a random installation ID; the server's `devices` row |
| Binding | The local record of the account this database belongs to (`sync_state`) |
| Outbox | `sync_outbox`: the captured local changes not yet acknowledged by the server |
| Revision | The server's per-account commit counter; every row written by one server transaction carries the same revision |
| Cursor | The last server revision this device has fully applied |
| Tombstone | The server's (and the device's) record that a row was deleted, with a reason |
| Batch | One push request: a prefix of the outbox cut at local transaction boundaries |
| Group | An explicit multi-row intent (for example a series split) that the server applies all-or-nothing |
| Untouched | A generated occurrence that no captured `user` change has touched since it was generated |
| Row image | The captured-column values of a row, written into `sync_row_images` by the capture trigger in the writing transaction (P-94) |
| Merge unit | One or more columns captured, sent and compared as one value ([Merge units](#merge-units)) |
| Invariant catalog | The list of row and cross-row rules every merged result must satisfy ([Invariant catalog](#invariant-catalog)) |
| Outbox cutoff | The `tx_seq` recorded when a signed-in restore is confirmed: entries at or below it are discarded by the restore, later ones are replayed onto the restored data ([Account replace journal](#account-replace-journal)) |

## 2. Data classification

Every store of the current app (Room schema 14 has 15 tables; five SharedPreferences files) and every planned store is classified here (P-74). "Synced" tables have a server table with the same name and primary key (`account_id`, `id`); their columns are listed in [Captured columns](#captured-columns). Device-local stores never leave the device (AC-SY20).

| Store | Class | ID source | Server | Rules |
| --- | --- | --- | --- | --- |
| `tasks` | Synced | Currently random UUIDs everywhere (create, clone, schedule, convert and generated occurrences, `TaskRepository.insertOccurrence`); from schema 16 generated occurrences get UUIDv5 IDs; existing IDs are kept | `tasks`, UNIQUE (`account_id`, `series_id`, `occurrence_date`) | [Recurring generation](#recurring-generation), [Completion](#completion); M1–M8, M12–M20, M25–M28, M32, M33 |
| `task_series` | Synced; `generated_through` merges by `max`; `chain_id` and `created_at` are create-only | Random UUID | `task_series` | [Series operations](#series-operations); M12–M14, M25, M31 |
| `task_checklist_items` | Synced; `checked_at` and `checked_by_completion` move as one unit; `sort_key` replaces `position` (schema 15) | Random UUID; generated copies UUIDv5 from schema 16 | `task_checklist_items` | [Ordering](#ordering), [Completion](#completion); M9–M11, M18, M19 |
| `series_checklist_items` | Synced; `sort_key` (schema 15) | Random UUID | `series_checklist_items` | M9, M12 |
| `lists` | Synced; `kind` is create-only | Random UUID | `lists` | M1–M6 |
| `list_items` | Synced; `sort_key` (schema 15) | Random UUID | `list_items`, UNIQUE (`account_id`, `linked_task_id`) | [List links](#list-links); M9–M11, M17 |
| `categories` | Synced; `name_key` derived; `sort_key` (schema 15); seeding is origin `seed` | Fixed seed IDs (`work_tasks`, …, `random`) or random UUID | `categories`, UNIQUE (`account_id`, `name_key`), `sort_key COLLATE "C"` | [Categories](#categories); M8, M15, M29 |
| `goals` | Synced; progress is derived, never stored | Random UUID | `goals` | [Goals](#goals); M3, M16 |
| `checklist_trips`, `checklist_trip_items` | Device-local; retained and unused since schema 6 (C-2); still in the backup | As stored | None | Never read or written by the app |
| `editor_draft`, `editor_draft_items`, `editor_draft_removed_items` | Device-local; in the backup | Fixed draft row `1`; item IDs from the editor | None | [Preferences and drafts](#preferences-and-drafts); M23 |
| `collapsed_categories` | Device-local presentation state, keyed by category ID; in the backup | Category ID | None | M21 |
| `app_preferences` `show_completed` | Device-local preference; in the backup | Key | None | M21 |
| `app_preferences` `backup.pending_restore` | Device-local restore bookkeeping; never exported | Key | None | [Backup and restore](#backup-and-restore) |
| Derived values: `title_key`, `notes_key`, `name_key`, checklist progress, goal progress, display order | Derived; never captured or sent | n/a | The server derives its own `name_key` with the same rule (conformance fixtures include Cyrillic) | — |
| SharedPreferences `app.dayflow.reminders.scheduled` | Device-local alarm state | n/a | None | [Reminders and time zones](#reminders-and-time-zones); M20 |
| SharedPreferences `app.dayflow.reminders.delivered` | Device-local (still in the backup, as today) | n/a | None | M20 |
| SharedPreferences `app.dayflow.permissions` | Device-local | n/a | None | — |
| SharedPreferences `app.dayflow.backup.restore_journal`, `app.dayflow.backup.notice` | Device-local | n/a | None | — |
| `sync_state` (schema 16) | Device-local: account ID, email, `binding_state` (`none`, `migrating`, `bound`), `capture_enabled`, cursor, `data_generation`, installation-ID copy | Single row | None | [§3](#3-identifiers-and-ownership), [§14](#14-existing-data-migration-protocol) |
| `sync_row_state` (16) | Device-local per (`entity`, `id`): known revision, `generated_untouched` | Entity and row ID | None | M4, M25, M28 |
| `sync_outbox` (16) | Device-local: captured changes | Local sequence | None | [§5](#5-local-change-capture) |
| `sync_row_images` (16) | Device-local: the row image of each captured create and delete (P-94) | Outbox `seq` | None | [Row images](#row-images) |
| `sync_tx_context` (16) | Device-local; one row, only inside a write transaction | Single row | None | [Origins and transaction context](#origins-and-transaction-context) |
| `sync_tombstones` (16) | Device-local copy of tombstones (`reason`, `replaced_by`, revision); pruned after 180 days | Entity and row ID | None | [§9](#9-deletion-and-tombstones); M4, M25 |
| `sync_conflicts` (16) | Device-local conflict entries and notices, including full-row snapshots; never pruned automatically | Random UUID | None | [What the user sees](#what-the-user-sees) |
| `sync_stage_rows`, `sync_stage_meta` (16) | Device-local staging for pull and snapshot; cleared after apply | Entity and row ID | None | [Staged apply](#staged-apply), [§12](#12-bootstrap-and-full-resynchronization) |
| `sync_replace_journal` (16) | Device-local: restore ID, phase, outbox cutoff, upload ID, restore payload digests and sizes, device-local section fingerprints (P-93) | Restore ID | None | [Account replace journal](#account-replace-journal) |
| Restore payload (`noBackupFilesDir/restore/<restoreId>/`: `payload`, `upload`, `manifest`) | Device-local private copy for a signed-in restore: the exact validated backup bytes, the synced sections in wire format and a manifest; kept while the journal names it; deleted on completion, on a definitive cancel and by logout; orphans and `.tmp` directories swept at start-up; outside Auto Backup and device transfer by location and listed in the P-90 exclusions | Restore ID | None (only `upload` is sent, as the replace upload) | [Restore payload](#restore-payload) |
| `editor_draft_baseline` (16) | Device-local; outside the backup | Single row | None | [Preferences and drafts](#preferences-and-drafts) |
| Session token ciphertext and installation ID (`noBackupFilesDir`) | Device-local secret | Random | `sessions` and `devices` | [AUTHENTICATION](AUTHENTICATION.md#8-credential-storage-on-android) |
| Upload snapshot file (`files/sync/`) | Device-local, wire format; deleted after commit, on cancel and on logout; excluded from Auto Backup | Upload ID | None | [Upload snapshot](#upload-snapshot) |
| Automatic pre-migration backup (app-private, format 3) | Device-local; deleted on logout; excluded from Auto Backup; an exported copy is the user's own file | n/a | None | [§14](#14-existing-data-migration-protocol) |
| Server `account_sync` | `last_revision`, `data_generation`, `pruned_through`; the lock every server writer takes | Account | Server only | [§4](#4-revisions-and-cursors) |
| Server `tombstones` | `entity`, `id`, `revision`, `reason` (`deleted` or `replaced`), `replaced_by`; kept for the configured retention (180 days) | (`account_id`, `entity`, `id`) | Server only | [§9](#9-deletion-and-tombstones) |
| Server `sync_processed_ops` | Per (account, device, batch): stored results, kept for the configured retention (180 days) | Batch ID | Server only | [§8](#8-idempotency-and-retries) |
| Server `migration_uploads`, `migration_upload_rows` | Upload sessions (mode `initial`, `merge` or `replace`, restore ID) and staged chunks; expire after 7 days | Upload ID | Server only | [§14](#14-existing-data-migration-protocol) |
| Server authentication tables | `accounts`, `password_identities`, `pending_registrations`, `email_challenges`, `auth_limits`, `devices`, `sessions`, `google_identities`, `google_nonces`, `deleted_sessions`, `cancellations` | — | Server only | [AUTHENTICATION](AUTHENTICATION.md#3-architecture-and-library-containment) |

The schema 16 tables are listed in the backup inventory exclusions (`BackupInventoryTest`) and never appear in a backup file ([BACKUP_FORMAT](BACKUP_FORMAT.md#accounts-and-synchronization-v3-planned)).

## 3. Identifiers and ownership

- **Row IDs.** Synced rows keep the IDs they have today: canonical lowercase UUID strings, plus the six fixed seed category IDs (`work_tasks`, `personal_development`, `fitness`, `events`, `shopping`, `random`, from `CategorySeed.kt`). IDs are never remapped by the protocol; collisions are resolved by keeping or detaching rows, never by renaming IDs.
- **Generated rows (schema 16, P-77).** A generated occurrence gets a UUIDv5 ID in a fixed Dayflow namespace (one UUID chosen in V3-12, recorded in the code and in `packages/contracts`, never changed) with the name `dayflow:occurrence:<seriesId>:<yyyy-MM-dd>`; its copied checklist items get `dayflow:occurrence-item:<occurrenceId>:<seriesItemId>`. SHA-1 comes through a `fun interface` digest seam in `commonMain` with its implementation in `androidMain`, the way `BackupDigest` (`backup/BackupPlatform.kt`) and its `androidMain` implementation `object Sha256BackupDigest : BackupDigest` work today. Two devices generating the same date therefore create the same IDs (AC-SY9). Rows generated before schema 16 keep their random IDs; the natural key below covers them.
- **Deterministic IDs.** UUIDv5 occurrences, their copied checklist items, and the six seed categories have deterministic IDs: another device can hold or create the same ID without ever seeing this device's row. The protocol therefore never lets such a row's create and delete cancel each other ([Coalescing and batches](#coalescing-and-batches)). Every other row has a random ID.
- **Server keys.** Every synced server table has primary key (`account_id`, `id`). IDs are not unique across accounts (seed IDs; one backup restored into two accounts). The account always comes from the session; requests never carry an account ID, and every sync response carries `accountId` for the device to check.
- **Natural keys.** `tasks` UNIQUE (`account_id`, `series_id`, `occurrence_date`) (as the local unique index); `list_items` UNIQUE (`account_id`, `linked_task_id`); `categories` UNIQUE (`account_id`, `name_key`). A collision is answered with a specific code and handled without remapping (M8, M17, M28, M29).
- **Devices.** The installation ID (random, in `noBackupFilesDir`) identifies a `devices` row and its session ([AUTHENTICATION](AUTHENTICATION.md#7-sessions)). Pushes carry it as `deviceId`; the server records `origin_device_id` on rows it writes for that device. A copy in `sync_state` detects an operating-system restore (see [§14](#14-existing-data-migration-protocol)).
- **Ownership.** One account per installation (P-70). `sync_state.binding_state` is `none`, `migrating` or `bound`; only `bound` counts as signed in. A binding is made only after the account is verified and an upload or bootstrap has committed ([AUTHENTICATION](AUTHENTICATION.md#verification-before-binding)). A sync response whose `accountId` differs from the binding stops synchronization ([§17](#17-failure-modes)).

## 4. Revisions and cursors

P-76.

- **Commit counter.** `account_sync` holds `last_revision` per account. Every server write transaction for an account first takes the account lock (`SELECT … FOR UPDATE` on its `account_sync` row), uses revision `last_revision + 1`, stamps every row and tombstone it writes with that revision, stores it and commits. **Every server writer takes the lock**: push, migration commit, account replace, account deletion and the retention job (which takes it to serialize but writes no revision). Because one account's writes are serialized, commit order equals revision order, and a pull of `revision > cursor` can never miss a lower revision that commits later (AC-BE8).
- **Implemented (V3-07).** Migration `20261220120000_sync_push` creates `account_sync` with one row per existing account, `last_revision` = the highest revision in the planner tables and tombstones (0 when there is none); a missing row is created the same way when an account is first locked ([DATA_MODEL](DATA_MODEL.md#backend-sync-state-v3-07)). Today the push, `Planner.apply`, account deletion, cancellation and purge take the lock; the migration commit, the account replace and the retention job will when they exist (V3-08, V3-09). A batch that writes nothing uses no revision. `pruned_through` stays 0 until the retention job exists.
- **Row metadata.** Each server row carries `revision`, `updated_at` (server clock, informational) and `origin_device_id`. Tombstones carry `revision`, `deleted_at`, `reason` and `replaced_by`.
- **Cursor.** `sync_state.cursor` is the last revision the device has fully applied. It moves only inside the transaction that applies pulled data ([Staged apply](#staged-apply)) or seeds row state after an upload commit.
- **Known row revision.** `sync_row_state.known_revision` is the revision of the last server state of that row the device saw (pull, push acknowledgment, snapshot, upload commit). Deletes send it as `baseRevision`; updates send it for diagnostics only, because updates merge by value ([Field merge](#field-merge)).
- **Data generation.** `account_sync.data_generation` starts at 1 and is incremented only by an account replace ([Account replace journal](#account-replace-journal)). Every sync request carries the device's value in `Dayflow-Data-Generation`, and every response returns the current one. A request with another value gets 409 `resetRequired` (M30, AC-SY25).
- **Horizon.** `account_sync.pruned_through` is the highest revision whose tombstones and processed-op records the retention job has removed (the configured retention, 180 days by default and in production, [§9](#9-deletion-and-tombstones)). A pull or push whose cursor is below it gets 409 `resetRequired`, so a device past the horizon resets before it may push (AC-SY5).

## 5. Local change capture

P-75. Capture is transactional: a change and its outbox entries commit or roll back together, and a write rejected by the data epoch leaves no entry, because the epoch check is the first statement of the transaction (AC-SY2). Capture is done by SQLite triggers on the eight synced tables, not by repository code: the repositories have too many write paths for hand-written capture to stay complete. The tables, columns and trigger shape are in [DATA_MODEL](DATA_MODEL.md#schema-16-sync-metadata).

Capture is dormant until a binding starts: while `sync_state.capture_enabled = 0` (every installation before sign-in, and the everyday installation before V3-19) the triggers do nothing. The transaction that starts a binding turns it on and sets `migrating`: the snapshot transaction of an upload or "Use account data", or the first transaction of a fresh-install bootstrap ([§14](#14-existing-data-migration-protocol)). Every write made while an upload or bootstrap runs is therefore captured; `bound` is set only when it commits.

### Origins and transaction context

Each write transaction declares where its changes come from:

| Origin | Captured | Used by |
| --- | --- | --- |
| `user` | Yes | Every user action through a repository write helper, conflict resolution actions, and the detach and rename steps inside a pull apply |
| `generated` | Yes | Occurrence generation (`prepareOccurrences`, the reminder check's generation, and the regeneration inside series operations), its checklist copies and the `generated_through` advance |
| `remote` | No | Applying pulled data and push results |
| `seed` | No | Seeding the default categories on database creation (`CategorySeed.kt`) |
| `replace` | No | Bootstrap, full resynchronization, the local phase of an account replace, the logout wipe and a signed-out restore (`replaceAll`) |
| `schema` | No | A future Room migration that changes synced values (O-2). The backend task that ships the matching change applies the same data change on the server ([DATA_MODEL](DATA_MODEL.md#migration-policy)) |

**Context lifecycle.**

1. The top-level write helper runs `requireCurrent()` first, as today (`DataEpoch.kt`).
2. It then increments `sync_state.last_tx_seq` and INSERTs the single `sync_tx_context` row (`origin`, `group_id`, `intent`, `tx_seq`). The INSERT is a plain INSERT on a one-row table, so a leftover row from a bug fails the write instead of mislabeling it.
3. It switches `origin` per statement where needed (for example `generated` around generation inserts inside a split, then back to `user`). Group ID and intent are per transaction.
4. It DELETEs the context row as the transaction's last statement. A rollback removes both the row and every captured entry.

**Fail closed.** While capture is on, a write to a synced table with no context row fails with `RAISE(ABORT)`, exactly as a stale epoch fails a write today. The extended `WriteHelperGateTest` requires the context write in every write helper (including the sync helpers), so the case is unreachable in a correct build, and a missed path shows up as a failed write rather than a silent divergence (AC-SY22).

**Untouched flag.** `sync_row_state.generated_untouched` is set by a `generated` insert into `tasks` and cleared by any captured `user` change to that task or to one of its checklist items. An occurrence that a series operation inserts with a carried goal (D-114) is written with origin `user`, so it never counts as untouched. Rows that exist before schema 16 start with the flag cleared: legacy rows count as touched, so they are never dropped silently.

### Captured columns

The column list below was verified against the `@Entity` classes in `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/` (schema 14) with the schema 15 change applied (`position` replaced by `sort_key`). `id` is the identity of every entry. AC-SY24 compares the triggers with this table on fresh and migrated databases.

| Table | Captured on update | Create only | Never captured |
| --- | --- | --- | --- |
| `tasks` | `title`, `category_id`, `notes`, `week_start`, `completed_at`, `due_date`, `series_id`, `occurrence_date`, `reminder_at`, `reopened_at`, `content_mode`, `priority`, `planned_time`, `goal_id` | `created_at` | `updated_at`, `title_key`, `notes_key` |
| `task_series` | `title`, `category_id`, `notes`, `repeat_rule`, `anchor_date`, `start_date`, `until_date`, `generated_through` (merge `max`), `reminder_offset_days`, `reminder_time`, `weekdays`, `due_offset_days`, `content_mode`, `priority`, `planned_time`, `end_count` | `chain_id`, `created_at` | `updated_at` |
| `task_checklist_items` | `task_id`, `title`, `sort_key`, `checked_at` + `checked_by_completion` (one unit), `source_list_id`, `source_item_id` | `created_at` | `updated_at`, `title_key` |
| `series_checklist_items` | `series_id`, `title`, `sort_key`, `source_list_id`, `source_item_id` | `created_at` | `updated_at` |
| `lists` | `name` | `kind`, `created_at` | `updated_at` |
| `list_items` | `list_id`, `title`, `sort_key`, `checked_at`, `linked_task_id` | `created_at` | `updated_at` |
| `categories` | `name`, `icon`, `color`, `sort_key` | `created_at` | `updated_at`, `name_key` |
| `goals` | `name`, `kind`, `target_hundredths`, `current_hundredths`, `unit` | `created_at` | `updated_at` |

- `updated_at` is never captured: each side stamps its own, and pulled rows carry the server's value. Derived keys are rebuilt by each side. `position` no longer exists from schema 15.
- **Unit capture (P-95).** The captured columns are grouped into the [merge units](#merge-units) of §10. When any column of a multi-column unit changes, the AFTER UPDATE trigger writes one entry for every column of that unit, with `from` = OLD and `to` = NEW even for the columns that did not change, so the entry set records the whole unit as it was and as it became. `checked_at` and `checked_by_completion` were already captured this way (the `checked` unit); the other units follow the same rule. Single-column units are captured as before.
- An update entry carries one column with its `from` and `to` values, stored as text (`CAST(… AS TEXT)`, NULL as NULL) and converted back to the column's JSON type by Kotlin. A create entry and a delete entry carry identity; their values are in the [row image](#row-images) written in the same transaction. No outgoing operation reads the live tables (P-94, AC-SY30).

### Row images

P-94. The fix for operations that span batch boundaries (F002 of the external review of the plan):

- **Image at capture.** The AFTER INSERT trigger of each synced table writes, besides the create entry, the full captured-column image of the new row (`NEW` values) into `sync_row_images`, keyed by the `seq` of the create entry it just wrote. The AFTER DELETE trigger does the same with the `OLD` values for the delete entry. Images are written by plain `INSERT … SELECT` statements, one row per column, so they need no JSON1 and stay within the SQLite 3.18 floor ([DATA_MODEL](DATA_MODEL.md#schema-16-sync-metadata)).
- **Immutable.** An image is never updated. It is removed only, and always, with its outbox entry, whatever removes the entry: an acknowledgment or a rejection, a cancel by coalescing, a drop by the [outbox replay](#outbox-replay) (a skipped create included), the drop of a pre-cutoff entry by an account replace, or a migration cancel or logout. No rule keeps an image after its entry: a delete that needs a `base` after its create's entry is gone uses its own `OLD` image (rule 4 of [Coalescing and batches](#coalescing-and-batches)).
- **What an image is used for.** A create is sent as its image with the `to` values of updates folded into it in the same [coalescing unit](#coalescing-and-batches). The `base` of a delete sent with `baseRevision: null` is the create image when the pair is coalesced in one coalescing unit, otherwise the delete's `OLD` image (rule 4). A conflict snapshot of a row deleted locally is taken from the delete's `OLD` image. Rows themselves are read from the live tables only for local purposes (the replay of [§12](#12-bootstrap-and-full-resynchronization) and conflict snapshots of rows that still exist), never to build an outgoing operation.
- **A missing live row never blocks a batch.** A create whose row was deleted before its batch was built is still sent from its image, and the delete follows in a later batch with the base revision the create's `applied` result fixed ([delete base](#coalescing-and-batches)).
- **Alternatives considered.** Reducing the whole unfrozen outbox before batching (folding later deletes and updates into earlier creates) was rejected: it moves the effect of a later transaction into an earlier one, which breaks transaction boundaries and the all-or-nothing rule of groups, and a create whose updates stay in later batches would still need values that are not in the live row. Reading the live row at build time, the earlier design, sends values that belong to later batches and has no outcome when the row is gone.
- **Storage and performance.** One image row per captured column of each create (about 20 rows for a task) and of each delete. A large offline queue of 10,000 task creates therefore holds about 200,000 small text rows, a few megabytes. Batches are read by `seq` page, so memory is bounded by the batch size; optional compaction is not required for correctness.

**Trigger creation.** One definition list in shared code creates the triggers, both in the schema 16 migration and in the database-creation callback (before seeding). A schema test compares the trigger set with the synced-table list on fresh and migrated databases. A later migration that rebuilds a synced table recreates its triggers ([DATA_MODEL](DATA_MODEL.md#migration-policy)).

**Statement rules.** Synced tables are written only with INSERT (abort or ignore), UPDATE and DELETE. REPLACE and UPSERT are forbidden on them, and a test scans the DAO SQL to enforce it (AC-SY23): REPLACE's implicit delete fires no delete trigger unless recursive triggers are on, so it would hide a change. Currently only device-local tables use REPLACE (`app_preferences`, `editor_draft`), and occurrence generation uses `INSERT OR IGNORE`, which fires no trigger when the row exists.

**SQLite feature floor.** minSdk 26 ships SQLite 3.18, and Dayflow opens Room through `AndroidSQLiteDriver` (`AndroidTaskStorage.kt:26`), the platform SQLite. Triggers and the planned migrations therefore use only 3.18 features: `WHEN`, `IS NOT`, `RAISE` and `INSERT … SELECT`. They use no UPSERT (3.24), no window functions (3.25), no `RENAME COLUMN` (3.25) or `DROP COLUMN` (3.35), and no JSON1 functions. JSON values (intents, staged rows, snapshots) are built and parsed in Kotlin and stored as plain text.

### Coalescing and batches

P-94. A push batch is built in Kotlin, in one local transaction that freezes it:

1. **One batch at a time.** At most one frozen, unacknowledged batch exists. The next batch is built only after the previous one's results are applied, so the `baseRevision` of every update is read from `sync_row_state` at build time and already includes the revisions the previous batch returned (AC-SY31). A delete is the exception: its base revision is the one fixed on its entry (**delete base**, below), never read at build time.
2. **Cut.** A batch is a prefix of the unfrozen outbox (by `seq`) cut only at local transaction boundaries (`tx_seq`). A transaction is never split across batches, so an explicit group is always intact. The batch target is 400 coalesced operations (min(500, N_max) with N_max = 400, D-173). The server accepts at most 16 MiB of body and 400 changes per push counting group members (`maxChanges`), and per group 10,000 members and an `intent` of 64 KiB serialized ([§8](#push-limits-and-recovery)). So the builder cuts at transaction boundaries at no more than `maxChanges` counted members and by serialized bytes. Within protocol 1 `maxChanges` is never below 400 (the floor guarantee, D-173). The server cannot see local transaction boundaries, so the device keeps every transaction pushable (Android requirement, V3-15a): **every non-group local transaction has at most 400 counted entries.** Occurrence generation advances `generated_through` in steps, each one transaction whose creates, their checklist items and the advance stay within 400 entries; this is valid because the server evaluates each batch's generated creates against the `generated_through` stored before that batch, so a later step's creates are never answered `already_generated` by an earlier step's advance (worked example 3, "A batch cut at a transaction boundary", in [Recurring generation](#recurring-generation)). Bulk user actions are cut into transactions of at most 400 entries, or are explicit groups. A batch with exactly one top-level change is never refused for its size (the single-change exemption), so a transaction that is one group with more members than `maxChanges` is sent alone, as a one-change batch. A transaction that still exceeds a limit (a non-group transaction over 400 entries, a group over 10,000 members or over 64 KiB of `intent`, or anything over 16 MiB) is never split; it takes the [unsyncable path](#push-limits-and-recovery), a defensive fallback, never a designed outcome. A category delete with more than 10,000 rows to reassign would be such a transaction; P-97 (pending) would make it small. **Same-batch cut:** a batch is also cut before a transaction that deletes a row whose create lies earlier in the same batch in a *different* coalescing unit (rule 3): an ordinary create followed by a delete group (every task, series and list delete is one, [§9](#9-deletion-and-tombstones)), or a create inside an explicit group followed by any delete of that row. The delete is then built in the next batch, after the create's result is applied, as in worked examples 2 and 8. Within one coalescing unit rule 4 applies instead.
3. **Coalescing units.** Entries are coalesced only within the batch and only within one coalescing unit: all ordinary (non-group) entries of the batch form one unit, and each explicit group forms its own. Group members are never folded into or out of their group, so a group's effect never travels inside an ordinary operation and is never applied when the group is rejected (the latent defect F002-b of the review). An entry also never folds across an entry of another coalescing unit for the same row: an ordinary create, a group's update of that row and a later ordinary update of it are sent as three operations in `seq` order.
4. **Rules within a coalescing unit**, per (entity, id):
   - create followed by updates → one create: the create's [row image](#row-images) with the last `to` of each folded column; never the live row;
   - create followed by delete, random ID → both cancelled (no other device can know the ID);
   - create followed by delete, [deterministic ID](#3-identifiers-and-ownership) → never cancelled: the pair becomes one `delete` with `baseRevision: null` and `base` = the create image as generated or seeded (not a recomputation over current templates). This still applies, for example to the ordinary delete of a copied checklist item of a generated occurrence;
   - updates → per [merge unit](#merge-units) the first `from` and the last `to` of every column of the unit; a unit whose `from` equals its `to` in every column is dropped. A `reminder_at` change derived from a planned-day change travels inside its `schedule` change ([derived reminder shift](#merge-units)): it stays dependent after folding only when every folded `reminder_at` entry was derived, and is otherwise sent as its own unit;
   - update(s) followed by delete → one delete with the delete's base revision;
   - `generated_through` → the maximum.
5. **Across batches** nothing is coalesced. A create in batch 1 and a delete in batch 3 are sent as a create from its image, then a delete with the base revision that batch 1's `applied` result fixed on it; an update in batch 2 is sent with its own `from` and `to`.
6. **Freeze.** Each resulting operation gets an `op_id`, the batch gets a `batch_id`, and the coalesced form (including a create's values as JSON text built from the image) is written back to the batch's outbox rows in the same transaction. The request is rebuilt from these frozen rows, so a retry resends byte-identical content until it is acknowledged, and a lost acknowledgment returns the stored results ([§8](#8-idempotency-and-retries)). The freeze is a write transaction, so a concurrent local write commits either before it (and may join the batch) or after it (and is captured with a higher `seq` and `tx_seq`, which never joins a frozen batch). Later writes therefore cannot change a frozen batch (AC-SY31).
7. **Create flags.** A create carries `origin` and, for `generated`, `untouched` from `sync_row_state`. A generated create is touched when a `user` entry for the row or one of its checklist items is folded into it or is pending later in the outbox (the triggers clear `generated_untouched` on exactly those entries, [§5](#5-local-change-capture)). A touched generated create also carries `base`: its create image as generated, so the server can merge it as updates if the row already exists (M7). A seed category create (only the fresh-device bootstrap of an empty account enqueues one, [§14](#14-existing-data-migration-protocol)) carries origin `seed` and `base` = the seed values; it counts as untouched while its values equal `base`. A delete sent with `baseRevision: null` carries `base` as described under delete base, below.
8. A create answered with `natural_key_conflict` is released from its batch after the detach ([M28](#conflict-matrix)) and rebuilt from its image and the detach in a later batch. A touched create answered with `series_ended` is released the same way but held until the user chooses in its Ended entry (M14). Neither applies to a row with a pending delete (below).
9. A reset ([§12](#12-bootstrap-and-full-resynchronization)) releases every frozen batch: processed-op records of an older data generation or past the horizon are not valid, and the replayed operations resolve by value instead (M2, M6, M7). **Creates after a reset carry `base`.** A create that a reset releases from a frozen batch, and every create the replay re-sends (its first push may have been applied before the reset), carries `base`: the create image, with the updates that were folded into it when it was last frozen (the values its first push may have created). A create that already carries `base` (touched generated, seed) keeps its own. Create step 1 then merges the units that differ from `base` as updates (M7 with `base`), so an edit folded into the create after the reset is applied instead of being absorbed by a `noop`, and a pending delete of the row compares against the right values.

**Delete base.** A delete's base is fixed by what this device had seen when the delete was captured, and is stored on its outbox entry (`base_revision`, [DATA_MODEL](DATA_MODEL.md#schema-16-sync-metadata)):

- The AFTER DELETE trigger writes the row's `known_revision` at capture.
- When the row's create was still pending at capture, the revision returned by that create's own `applied` result becomes the base, written in the transaction that applies the result: that revision describes exactly the values the device sent.
- An `applied` update of the row that was sent before the delete but acknowledged after its capture advances the base to the update's revision when the result's `previousRevision` (the row's revision as stored before that batch, returned with every `applied` update) is not newer than the base: the only change in between is the device's own. Otherwise the base stays. An `applied` group does the same for each member row: it returns every member row's `revision` and `previousRevision` ([§6](#6-push)), so a completion group still in flight when the user deletes the task does not turn the delete into a false M5.
- Nothing else moves it. A pull, a reset, the local phase of an account replace, a `noop` result and a merged or `conflict` create result (M7) never do; the only exception is the rebase of the [account replace journal](#account-replace-journal).
- A delete that has no base revision is sent with `baseRevision: null` and `base`: the create image when the pair is coalesced in one coalescing unit (rule 4), otherwise the delete's `OLD` image. This happens for a deterministic ID whose create never reached the server, and for any ID, random ones included, whose create was answered `noop`, merged, `conflict` or rejected while the delete waited (below). The server handles every such delete alike ([§6](#6-push)).

**Results for a row with a pending delete.** When a create's result arrives for a row that has a pending local delete (the user deleted the row after the create was frozen, or the same-batch cut moved the delete to the next batch):

- `applied`: the returned revision becomes the delete's base;
- `noop`, merged or `conflict` (M7, [§9](#9-deletion-and-tombstones) step 1; a touched create whose merge conflicts on a unit answers `conflict`): the returned row is not written locally, no Field entry is stored, and its revision is not given to the delete. The delete follows and meets M5 if the server row differs, so one change gives at most one entry;
- any rejection (`already_generated`, `deleted`, `series_ended`, `natural_key_conflict`, `invariant_conflict` and the others): nothing is written locally, no detach is made, and no conflict entry or notice is stored for the row, because the user already deleted it (M6). The row's pending updates before the delete are dropped with the create, because the server holds no live row for them.

The delete is then sent in every case: with its base revision after `applied`, otherwise with `baseRevision: null` and `base`. The deleted row therefore never reappears on this device, and on the server and other devices it ends with a `deleted` tombstone in every outcome (`applied`, `noop`, M7, `already_generated`, `deleted`), unless another device changed it first, which is M5 (AC-SY32).

**Batch rule (O-3, as narrowed by C-003).** A push batch is cut at local transaction boundaries and is applied as one server commit revision; only explicit groups are all-or-nothing. The server applies the batch's operations in order and evaluates generated creates against each series' `generated_through` as stored before the batch, so a generation transaction's creates and its `generated_through` advance, which share one `tx_seq` and therefore one batch, never reject each other; generation runs in steps of at most 400 entries, each such a transaction ([§5 rule 2](#coalescing-and-batches); worked example in [Recurring generation](#recurring-generation)). An ordinary multi-field save is not a group: each merge unit merges on its own (M1, M3).

**Worked examples (batches and images).** The batch limit is shown as 3 operations to keep them short.

1. **Create, update and delete across three batches.** Offline, the user creates task T (tx 1), makes three unrelated changes (tx 2 to 4), renames T (tx 5), makes three more changes (tx 6 to 8) and deletes T (tx 9). Batch 1 holds tx 1 to 3: T is sent as its create image with the original title, although the live row is already gone. Its `applied` result returns revision 501, which becomes the base of T's delete (captured at tx 9 while the create was pending, so it had no base yet). Batch 2 holds the rename as an update from the original title to the new one, `baseRevision` 501, applied at 502 with `previousRevision` 501, so the delete's base advances to 502. Batch 3 holds the delete with `baseRevision` 502: applied, tombstone. Before P-94, batch 1 had to read T from a table where it no longer existed.
2. **Create and delete across batches, row gone before the first build.** As example 1 without the rename: the create is sent from its image in batch 1, and its `applied` revision becomes the delete's base; the delete follows in a later batch. Nothing blocks, and every device ends with a tombstone. Had the create and the delete fallen into one batch, the same-batch cut (rule 2) would end the batch before the delete's transaction, because a task delete is a delete group, another coalescing unit than the ordinary create (example 8). Only within one coalescing unit, such as an ordinary create and an ordinary delete of a checklist item, does a random ID cancel and a deterministic ID become one delete with `baseRevision: null` and `base` = the create image (rule 4).
3. **Create with updates that belong to later batches.** T is created titled "Gym" (tx 1, batch 1); after two unrelated transactions the user retitles it "Gym 45m" (tx 4, batch 2). Batch 1 sends "Gym" from the image, not the live "Gym 45m"; batch 2 sends the update from "Gym" to "Gym 45m". Another device that renamed T to "Gym 1h" between the batches meets an M3 conflict on the title, exactly as if the two had happened online.
4. **Parent and child.** Task P and its checklist items C1 and C2 are created in one transaction, so they share a batch, sent in `seq` order (parent first) from their images. Deleting C1 later (an ordinary delete) is its own delete with the base revision fixed for C1 (delete base). Deleting P later is a [delete group](#9-deletion-and-tombstones) with C2's delete. If P's create is rejected, its children's creates in the same batch take P's result, as for the [checklist items of a generated occurrence](#9-deletion-and-tombstones).
5. **A deterministic occurrence across batches.** A generation transaction creates occurrence O (UUIDv5) untouched in batch 1. The user deletes O before batch 1's results return; the delete (a delete group) waits for batch 2, with no base revision. The [results for a row with a pending delete](#coalescing-and-batches) decide what follows:
   - `applied`: the returned revision becomes the delete's base, and the delete applies;
   - `noop` (another device already holds O): the returned row is not written, so O does not reappear here; the delete is sent with `baseRevision: null` and `base` = its `OLD` image (O as generated), applies when the server's O still equals it, and otherwise meets M5;
   - `already_generated` (another device's tombstone or `generated_through` covers O): nothing is written and no entry is stored; the delete is sent the same way and writes or meets the `deleted` tombstone.

   The account holds a `deleted` tombstone in every outcome, and O never reappears (AC-SY32). If instead the user had edited O after batch 1 was frozen without deleting it, the `already_generated` answer meets a row with pending `user` entries: O becomes a Deleted conflict entry with its snapshot, and those entries are dropped (M4, [§6](#6-push)), never a silent drop.
6. **A lost acknowledgment.** Batch 4 is sent; the server commits it at revision 610; the response is lost. Because only one batch may be unacknowledged, nothing new is built. The device resends batch 4 with the same `Idempotency-Key` and byte-identical body and receives the stored results, applies them in one transaction and only then builds batch 5 (AC-SY31).
7. **A group after an ordinary create (F002-b).** The user creates task T (ordinary, tx 1) and then adds a repeat to it (group g, tx 2), which inserts a series and writes T's series identity. Both fall into one batch. T's create is sent from its image without a series; g carries its own update of T. If g is rejected (for example `invariant_conflict`), T exists as a one-off task and the conflict entry holds g's intent. Before P-94, g's update could have been folded into T's create, linking T to a series the server never created.
8. **Create and delete in what would be one batch (same-batch cut).** Offline, the user creates task T with a random ID (ordinary, tx 1) and deletes it a minute later (a delete group, tx 2); nothing else is pending. The builder starts the batch with tx 1 and cuts before tx 2, because tx 2 deletes a row whose create lies earlier in the batch in another coalescing unit (rule 2). Batch 1 sends T's create from its image; its `applied` result fixes revision 701 as the delete's base. Batch 2 sends the delete group with `baseRevision` 701: applied, tombstone. Without the cut, the delete group would have reached the server with no base at all. The same holds for an occurrence O generated and deleted before any push: its create goes first, and the delete follows according to the create's result (example 5), so O never reappears on this device and ends with a `deleted` tombstone. A checklist item copied with O and deleted on its own (an ordinary delete in the generation's coalescing unit) is not cut: rule 4 turns its create and delete into one delete with `baseRevision: null` and `base` = its create image.

## 6. Push

`POST /v1/sync/push` with `Authorization: Bearer …`, `Dayflow-Sync-Protocol: 1`, `Dayflow-Data-Generation: <n>` and `Idempotency-Key: <batchId>`.

```text
POST /v1/sync/push   Dayflow-Sync-Protocol: 1   Dayflow-Data-Generation: 3   Idempotency-Key: b-7f…
```

```json
{"deviceId":"…","batchId":"b-7f…","cursor":1290,"changes":[
  {"opId":"o1","entity":"task_series","id":"s1","kind":"update","baseRevision":1200,
   "fields":{"generated_through":{"from":"2027-01-10","to":"2027-01-24"}}},
  {"opId":"o2","entity":"task","id":"5b0e…(uuidv5)","kind":"create","origin":"generated","untouched":true,"values":{…}},
  {"opId":"o3","entity":"task","id":"t9","kind":"update","baseRevision":1188,
   "fields":{"title":{"from":"Gym","to":"Gym 45m"}}},
  {"opId":"o4","entity":"task","id":"t4","kind":"update","baseRevision":1240,
   "fields":{"schedule":{"from":{"week_start":"2027-01-04","due_date":"2027-01-04","planned_time":"10:00"},
                         "to":{"week_start":"2027-01-04","due_date":null,"planned_time":null}}}},
  {"opId":"o5","entity":"task","id":"a1…","kind":"create","origin":"user","values":{…}},
  {"groupId":"g1","intent":{"type":"series_split",…},"changes":[…]}]}
```

Response:

```json
{"accountId":"…","dataGeneration":3,"revision":1301,"results":[
  {"opId":"o1","status":"applied","revision":1301},
  {"opId":"o2","status":"rejected","code":"already_generated"},
  {"opId":"o3","status":"conflict","code":"field_conflict","field":"title","server":"Gym 1h","row":{…}},
  {"opId":"o4","status":"rejected","code":"deleted","tombstone":{"reason":"deleted","revision":1250}},
  {"opId":"o5","status":"rejected","code":"natural_key_conflict","existingId":"…","row":{…}},
  {"groupId":"g1","status":"rejected","code":"chain_changed"}]}
```

`fields` is keyed by [merge unit](#merge-units): a single-column unit by its column name with scalar `from` and `to`, a multi-column unit by its unit name with `from` and `to` objects holding every column of the unit (o4). A `schedule` change may also carry `dependent` with a derived `reminder_at` shift, which merges only together with the unit ([derived reminder shift](#merge-units)). A create's `values` is built from its [row image](#row-images). An `applied` group answers with every member row's `revision` and `previousRevision`, for example `{"groupId":"g2","status":"applied","revision":1301,"rows":[{"entity":"task","id":"t7","revision":1301,"previousRevision":1270}]}`; the device uses them like an applied update's ([delete base](#coalescing-and-batches)).

Reset response (any sync request):

```json
HTTP/1.1 409
{"type":"about:blank","title":"Conflict","status":409,"code":"resetRequired",
 "detail":"Synchronization must restart from the account data.","requestId":"…",
 "dataGeneration":4,"accountId":"…"}
```

V3-07 serves this problem as every other one: `type` is `about:blank`, `title` the status phrase, with the extensions `dataGeneration` and `accountId` (approved by the owner, D-175; V3-01 sketched a problem-type URI).

**Server processing.** One database transaction per batch under the account lock, with a savepoint per operation or group, so one failing operation never undoes the others; the whole batch shares revision `last_revision + 1` (when nothing changes, no revision is used). Before anything else the server checks the protocol header ([§15](#15-sync-protocol-compatibility)), the data generation and the cursor against `pruned_through` (409 `resetRequired`), then the idempotency key ([§8](#8-idempotency-and-retries)). Kinds:

- `create`: the create evaluation order of [§9](#9-deletion-and-tombstones).
- `update`: the [field merge](#field-merge), merge unit by merge unit. An `applied` result also returns `previousRevision`, the row's revision as stored before this batch, which the device uses to advance the base of a waiting delete ([delete base](#coalescing-and-batches)).
- `delete` with a known revision: applied when the row's revision as stored before this batch is not newer than `baseRevision` (an earlier operation of the same batch on the row is the device's own change); otherwise rejected `changed` (M5). A delete of an ID with a `deleted` tombstone is a `noop` (M6); a delete of an ID with only a `replaced` tombstone (a deterministic delete replayed after a replace removed the row) is applied by writing a `deleted` tombstone.
- `delete` with `baseRevision: null` and `base` (a deterministic ID whose create never reached the server, or any ID whose create was answered `noop`, merged, `conflict` or rejected while the delete waited; [delete base](#coalescing-and-batches)):
  - ID not live (missing, or only a `replaced` tombstone): applied by writing a `deleted` tombstone, so a later create with the same ID meets step 3 of the [create evaluation order](#9-deletion-and-tombstones);
  - ID with a `deleted` tombstone: `noop` (M6);
  - ID live and its captured values equal `base`: the delete is applied;
  - otherwise: rejected `changed`, and the row is returned (M5).
- `update` or `delete` of an ID that is neither live nor tombstoned (the account never had the row, for example one edited while "Use account data" ran): rejected `not_found`.
- `restore`: re-creates a row deleted with reason `deleted`, or a row the account does not have after a `not_found` (M33). **Not part of protocol 1 as implemented (V3-07):** the server answers a `restore` like any unknown kind, `rejected` with `invalid` for that operation only. Clients may not send it until the owner approves an addition to protocol 1 or a protocol bump introduces it.
- A group, including a [delete group](#9-deletion-and-tombstones): applied all-or-nothing ([Series operations](#series-operations)).
- **Post-merge validation (P-95).** After an operation or group is merged inside its savepoint, the server checks the resulting rows and the cross-row references it affected against the [invariant catalog](#invariant-catalog). A violation rolls the savepoint back and rejects the operation or the whole group with `invariant_conflict` (M34); nothing partial is applied.

Per-operation statuses: `applied`, `noop`, `conflict`, `rejected` and `adjusted`. Codes: `field_conflict`, `deleted` (row or parent tombstoned), `changed` (M5), `not_found` (no live row and no tombstone), `already_generated` (M25), `natural_key_conflict` (M28), `series_ended` (M14), `chain_changed` and `group_conflict` (M13), `invariant_conflict` (M34, with the broken rule's ID and the current rows), `category_replaced`, `goal_deleted`, `link_taken` and `name_taken` (adjusted, M15–M17, M8), `invalid` (a value the schema rejects; field errors as in [ARCHITECTURE](ARCHITECTURE.md#validation-and-errors)).

### Push as implemented (V3-07)

The server side of this section is implemented in `apps/backend/src/sync`; the contract is the `syncPush` operation in `packages/contracts/openapi/openapi.yaml`. Where this specification was silent, V3-07 made the choices marked *(choice)*; they are current behavior and open to owner review, not approved decisions. The owner approved ten of them on 2026-12-21; those are marked *(approved, D-…)* with their [decision](DECISIONS.md).

- **Headers.** `Dayflow-Sync-Protocol` (missing or not an integer → 400 `invalid`; below 1 → 426 `client_upgrade_required`; above 1 → 400 `unsupported_protocol` *(approved, D-172)*, for any well-formed integer whatever its number of digits), `Dayflow-Data-Generation` (an integer of at least 1) and `Idempotency-Key`, which must equal `batchId`. Every `/v1/sync` response, problems included, carries `Dayflow-Sync-Protocol-Min: 1` and `Dayflow-Sync-Protocol-Max: 1` *(choice: the header names)*.
- **Envelope.** `{deviceId, batchId, cursor, changes}` and nothing else. `deviceId`, `batchId`, `opId` and `groupId` are tokens `[A-Za-z0-9._:-]{1,64}` *(choice)*; `deviceId` must be the session's installation ID. A change is an operation `{opId, entity, kind, id, baseRevision?, fields?, values?, base?, origin?, untouched?}` or a group `{groupId, intent, changes}`. The body is limited to 16 MiB on this route only (413 `payload_too_large`; every other route keeps 100 kB), and the request schema allows at most 10,000 changes per batch and 10,000 members per group; within protocol 1 neither is ever tightened *(approved, D-173)*. A schema violation, duplicate `opId` or `groupId` values and an `Idempotency-Key` that differs from `batchId` are 400 `invalid` for the whole batch; nothing is written. The measured limits (400 changes per batch, 10,000 members and a 64 KiB `intent` per group, the work budget of 40,000) are checked only after the idempotency lookup, so a stored batch always replays (see the order of checks).
- **Per-operation `invalid`.** Unknown entities, kinds (including `restore`, which is not part of protocol 1 *(approved, D-175)*), columns, origins or malformed values never fail the batch: that operation or group is `rejected` with `invalid` and `errors[]`, and the rest of the batch applies. Field-error paths name catalog columns only; an unknown client key is reported at its container (`values` or `fields`) as `unknown_field` *(choice)*.
- **Order of checks.** One transaction (at most 5 s waiting for a connection, `SYNC_TRANSACTION_TIMEOUT_MS` in total, 60 s by default, `lock_timeout` 10 s):
  1. authenticate the session under the account lock without the authentication advisory locks ([AUTHENTICATION](AUTHENTICATION.md#11-account-deletion-and-recovery)); `deviceId`; the data generation (409); the cursor, 409 when below `pruned_through` or above `last_revision` *(choice: above)*;
  2. the idempotency record ([§8](#8-idempotency-and-retries)): a record of another data generation answers 409 `resetRequired`, then a record past retention 409, then a different body 422; otherwise the stored bytes are replayed;
  3. the batch size: more than 400 changes, counting group members but not the groups rejected as too large, answers 413 `batch_too_large` with `maxChanges`, and nothing is stored. A batch with exactly one top-level change (one operation, or one group within the group limit) is never refused here (single-change exemption);
  4. one snapshot of the rows, tombstones, `generated_through` values and chain revisions the batch names;
  5. each operation or group in order in its own savepoint. A group with more than 10,000 members, or an `intent` over 64 KiB serialized, is rejected `invalid` with `errors` code `too_large` at `changes[i].changes` or `changes[i].intent`, without being evaluated, and the rest of the batch goes on. **Work budget:** each change costs 10 per operation or group member plus the rows it loaded and wrote, and the category catalog is charged once per batch; before each change, once at least 400 changes (counting group members) have been evaluated and the cost already exceeds 40,000 (`SYNC_MAX_BATCH_WORK`), the batch stops with 413 `batch_too_complex` and `processedChanges` (the changes evaluated, counting group members, at least 400); the whole transaction rolls back and nothing is stored. The budget never refuses within the first 400 changes, so while `maxChanges` is 400 it cannot trigger;
  6. `last_revision + 1` committed only if something was written; the response serialized once and stored with those exact bytes.

  A lock or statement wait over 10 s, the 5 s wait for a connection, or a transaction timeout before the batch was identified (step 2) rolls back and answers 503 `sync_busy` with `reason: "busy"` and `Retry-After: 5`. A transaction timeout after that is followed by a lookup in a new transaction under the account lock, because the commit may have won the race with the timeout: a record found is answered like a replay in step 2 (normally the stored bytes with 200), no record answers 503 `sync_busy` with `reason: "timeout"` (nothing was committed), and a lookup that itself fails answers `reason: "busy"` (the outcome is undetermined). Any other failure rolls the whole batch back (500 `internal`, logged with only its Prisma error code and SQLSTATE) and stores no record. The recovery for each answer is in [§8](#push-limits-and-recovery).
- **Request hash.** The idempotency hash covers the whole body, `cursor` included ([§8](#8-idempotency-and-retries)) *(approved, D-181)*. This matches [§5](#5-local-change-capture) rule 6: a retry resends the frozen batch byte-identically, cursor included, so a retry that changed only its cursor is a different request and gets 422 `idempotency_mismatch`.
- **Database rejections.** In a savepoint, a unique violation of the task occurrence key answers `natural_key_conflict`; any other integrity violation (SQLSTATE class 23) `invariant_conflict` without a rule; a data exception (class 22) `invalid`. Only that operation or group is rolled back.
- **Revisions.** An operation's `revision` appears only when it wrote. `previousRevision` is the row's revision before the batch, or null for a row the batch created. The top-level `revision` is `last_revision` after the batch.
- **Wire names and values.** Entities are named `task`, `task_series`, `task_checklist_item`, `series_checklist_item`, `list`, `list_item`, `category` and `goal` *(choice: singular names)*. Dates are `YYYY-MM-DD`; the instants `created_at`, `completed_at`, `reopened_at` and `checked_at` are `YYYY-MM-DDTHH:mm:ss.sssZ`; `reminder_at` is wall-clock `YYYY-MM-DDTHH:mm`; `planned_time` and `reminder_time` are `HH:mm`; amounts are integer hundredths. Origins are `user`, `generated` and `seed`; a create without `origin` counts as `user` *(choice)*. A category delete names its replacement as `values: {"replaced_by": "<id>"}` *(approved, D-180)*.
- **Operation results** `{opId, status, code?, revision?, previousRevision?, field?, server?, conflicts?, units?, row?, current?, tombstone?, existingId?, rule?, adjustments?, errors?}`. Any unit in conflict makes the status `conflict` (with `revision` if another unit of the operation was written); otherwise `adjusted`, `applied` when anything was written, else `noop`. An operation that wrote returns `previousRevision` when it is an update, a merged create or a delete: for an applied delete this is the row's revision before the batch, or null when the delete only wrote a tombstone *(choice)*. `field` and `server` name the first conflict, `conflicts` lists all of them and `units` gives each unit's outcome *(choice: the shape for mixed outcomes)*. `row` is returned on `conflict`, `adjusted`, `noop`, merged creates, `changed` and `natural_key_conflict` (with `existingId`); `tombstone` on `deleted`; `current` on `invariant_conflict` *(choice)*. A row rejected `deleted` because its parent is tombstoned carries the parent's tombstone in `tombstone` and the parent as a deleted row in `current`, plus its own `row` if it is live *(choice)*. The same holds for a checklist-item create whose task's create in the same batch was rejected `deleted`: the child is rejected `deleted` and carries the task's tombstone in `tombstone` and `current` *(choice)*.
- **Group results** `{groupId, status, code?, revision?, rows?, current?, chain?, rule?, adjustments?, errors?}` with status `applied`, `adjusted` or `rejected`. `rows` lists every written member row with `revision`, `previousRevision` and `deleted` for a removal. Every rejected group, whatever its code, returns `current`: the members' rows or tombstones as stored after the rollback, plus, for a group rejected `deleted` because a member's parent is tombstoned, that parent as a deleted row *(choice)*. Every rejected `series` group, whatever its code, also returns `chain`, the chain's pieces and their tasks read after the rollback.
- **Satisfied groups.** Every member of a group is first evaluated against the current rows. When each one is skipped (for example a create of a row the server already has without a `base`, or a delete of a row already tombstoned `deleted`), is redundant under D-177, merges to `noop` (M2, M7, the `max` rule of `generated_through`, set timestamps) or only meets M17, the group is answered `{groupId, status: "applied"}` with no revision, before the convert-source and chain checks, so a replay of a group that already applied is never a spurious `group_conflict` or `chain_changed`. A delete without a base of an absent or `replaced` row still writes its tombstone, so such a group is never satisfied this way. A partly satisfied group follows the ordinary rules: it applies what is missing, or is still rejected (`group_conflict`, `chain_changed`, `changed`).
- **Adjustments** `{entity, id, code, field, value}`: `field` and `value` are the rewritten column and its final value: `category_id` and the final category (`category_replaced`), `goal_id` and null (`goal_deleted`), `linked_task_id` and the final link (`link_taken`), `name` and the final name (`name_taken`) (D-180).
- **Rows** are `{entity, id, revision, values}` with every captured and create-only column, or `{entity, id, revision, deleted: true, reason, replacedBy?}`.
- **Redundant changes inside groups** *(approved, D-177)*: inside any group, a member delete of a row the server does not have counts as done, and inside a delete group an update of a row already gone is skipped when every unit it carries only cleans up after a deletion in the same group (a `category_id` away from a category deleted there; a `goal_id` from a goal deleted there to null; a task's `series_link` from a series deleted there to no series, the D-178 detach; a list item's `link` from a task deleted there to null, with `checked_at` null or, under D-46, that task's `completed_at` as of that point in the batch, including the batch's earlier operations). Only such genuinely redundant changes are passed over: an unrelated failure, a malformed operation, a meaningful edit or a conflict still rejects the group, and a deterministic delete or a delete without a base still writes its `deleted` tombstone (M6).
- **Convert sources** *(approved, D-179)*: in a `convert` group a source item that moved to another task, or is gone, passes to the domain, which leaves it alone and still saves the new task (D-94), while one edited in place but not moved answers `group_conflict`, so the other device's edit is kept.
- **Other choices of V3-07** *(choice)*: a checklist-item create takes a `noop` from its parent only when the parent's create is generated, and every rejection of the parent passes to its children; a response that does not match the contract rolls the batch back with 500 and stores no record. The group kinds are in [Series operations](#series-operations).

**Applying the response on the device** (one local transaction, origin `remote`, epoch-checked, after checking `accountId`):

- `applied` and `noop`: the frozen entries are removed and `sync_row_state.known_revision` set from the result (or from the returned row). An `applied` result may also advance the base of a waiting delete of the row ([delete base](#coalescing-and-batches)).
- **A create for a row with a pending local delete** follows the [results for a row with a pending delete](#coalescing-and-batches) instead of the bullets here: after `applied` the revision becomes the delete's base; after `noop`, a merge or `conflict` the returned row is not written, no Field entry is stored and its revision is not given to the delete; after any rejection nothing is written and no entry or notice is stored for the row (M6).
- `conflict`: the returned server row is written locally, and a conflict entry holds both values.
- `adjusted`: the returned row is written locally, and a notice is stored.
- `rejected`: handled per code, as in the [conflict matrix](#conflict-matrix): `already_generated` deletes the local untouched row, unless the row has `user` entries pending after the frozen create, in which case the row and its children are snapshotted into one Deleted entry and those entries dropped (M4, AC-SY32); `deleted` stores the tombstone and, unless the row is untouched generated, snapshots the row and its children into a conflict entry before deleting it locally; `changed` writes the returned row (and, for a delete group, its returned children) and stores the M5 notice; `not_found` for an update is handled like `deleted` without a tombstone (snapshot into a Deleted entry, then the row is deleted locally, M4), and for a delete the entry is dropped, because the row is absent everywhere; `series_ended` stores an Ended entry or deletes an untouched row (M14); `natural_key_conflict` detaches or yields; `chain_changed` adopts the returned chain; `invariant_conflict` writes the returned rows (the server state of every row the operation or group touched) in one transaction, removes rows that only the rejected operation or group created, and stores one Invariant entry holding the device's whole intended operation (M34).
- **One entry per change.** A row and its children have at most one open Deleted entry. When a rejection snapshots a row, the row's and its children's later pending entries are dropped with it, because the snapshot holds their values; when the [outbox replay](#outbox-replay) has already snapshotted a row, its pending entries were dropped then, so no push rejection follows; and a rejection or replay that meets a row with an open entry updates that entry's snapshot instead of opening a second one.
- A response carrying another `dataGeneration` than the device's triggers the reset of [§12](#12-bootstrap-and-full-resynchronization) first.

## 7. Pull

`GET /v1/sync/changes?cursor=1234&upTo=1410&limit=500`, with the same headers (no idempotency key).

- Changes are returned in revision order, and pages end on revision boundaries, so the rows of one revision (one batch) never straddle two pages.
- The first page fixes `upTo`: the account's `last_revision` at that moment. The run stops at `upTo` even under continuous writes from other devices, and the next run continues from there (O-4).
- Each change is the row's current state (`values`) or a tombstone. Rows changed several times since the cursor appear once, at their latest revision; a row whose latest revision is above `upTo` is left to the next run.
- **Groups and `upTo`.** A group is therefore applied whole unless one of its members changed again after `upTo`: that member keeps its previous local state in this run and arrives at its newer state in the next run.
- **`lastRevision`.** The final page (`hasMore` false) reports `lastRevision`, the account's `last_revision` when that page was read. When `lastRevision > upTo`, the device starts the next run immediately after the apply, so such a gap lasts one run.

```json
{"accountId":"…","dataGeneration":3,"upTo":1410,"changes":[
  {"entity":"task","id":"…","revision":1250,"values":{…}},
  {"entity":"task","id":"…","revision":1251,"deleted":true,"reason":"deleted"},
  {"entity":"category","id":"…","revision":1251,"deleted":true,"reason":"deleted","replacedBy":"random"}],
 "nextCursor":1251,"hasMore":true}
```

The final page of this run ends with `"nextCursor":1410,"hasMore":false,"lastRevision":1412`, so the device starts another run at once.

### Staged apply

1. Pages are written to `sync_stage_rows` (with `sync_stage_meta` holding `upTo`, the next cursor and the data generation) until `hasMore` is false or `upTo` is reached. A newer state of a row replaces its staged state. Staging writes only device-local tables, so the planner keeps working.
2. One local transaction (epoch-checked; context `remote`) applies everything at once, so the UI never sees a partial page set. A group is seen whole unless one of its members changed again after `upTo`; that member arrives at its newer state in the next run, which starts at once because the final page reported `lastRevision > upTo` (AC-SY26):
   - Rows without pending local entries: overwritten from staging, then `sync_row_state` set.
   - [Merge units](#merge-units) with pending local entries keep their local value whole (every column of the unit); their entries keep their `from`, so the next push resolves them by value. The apply then checks the kept entries with the same rule set as the server's [post-merge validation](#invariant-catalog), on the state after the apply: only the rules whose columns or rows the pending entries change (step 2, including related rows: the items of a task, the linked list item, the parent of an item), with the server's legacy exception (step 3: a rule that already fails on the pulled rows and whose columns the pending entries do not change is not evaluated). When a rule fails, the pulled rows are applied whole, the rows that only those pending entries created are removed, and the entries become one Invariant entry holding the device's intent (M34). This guarantees that the apply keeps no pending change that the server's validation would reject against the pulled state, and that a grandfathered value never turns an unrelated pending edit into an entry. It does not guarantee more: a row that changes again on the server before the push is still validated there, and the server's answer stays authoritative (M34).
   - **Pending create with the same ID** (both devices generated the same occurrence, two fresh devices pushed the same seed category, or this device's own create was applied before a reset lost its acknowledgment): an untouched generated local row is overwritten by the pulled row and its create entry dropped; any other keeps its values and its create, which the push merges from `base` (M7, [rule 9](#coalescing-and-batches)).
   - **Pending local delete:** the pulled update is not applied, and the delete's base stays as fixed at capture ([delete base](#coalescing-and-batches)), so the push meets M5 (M26). This includes a pending delete of a deterministic ID whose row the device has never pulled (it generated the row and the user deleted it): the pulled row is not written, the delete takes precedence over the same-ID create rule above, and the pending create and delete are pushed by the push rules: in one coalescing unit as one delete with `baseRevision: null` and `base`, otherwise the create first and the delete after the create's result ([results for a row with a pending delete](#coalescing-and-batches); worked example 4 in [Recurring generation](#recurring-generation)).
   - **Pulled `deleted` tombstone on a row with pending entries** (on the row or its children): the row and its children are snapshotted into `sync_conflicts`, then the tombstone is applied and the pending entries dropped (M27). A touched row has pending entries until they are acknowledged; after that the deleting device's `baseRevision` check (M5) guarantees it had seen them, so the tombstone applies silently. A row whose pending entries end in a local delete is not snapshotted: both sides deleted it, so the tombstone is stored and the pending entries are dropped (M6).
   - **(series, date) collision** with a local row of another ID: an untouched local row is deleted and its entries dropped; a touched one is detached as a captured `user` change, with a conflict entry (M28).
   - **`name_key` collision** with a pending local category: the local one is renamed to the next free "Name (n)" as a captured `user` change, with a notice (M29).
   - **Category moves.** When the apply moves local tasks or series out of a category that the same apply tombstones with `replaced_by`, the device stores one notice with the count ("2 tasks moved to Random", M15).
   - **References that would dangle.** A row kept with pending entries (or a pending create) whose category, goal or collapsed-category row points at something the apply removed is rewritten as in the [outbox replay](#outbox-replay): to the end of the category's replacement chain or, when it ends at nothing, to the fallback category (the first category by (`sort_key`, `id`)); a goal link is cleared; a collapsed row is removed. The rewrite is local, and the server's `adjusted` answer to the pending entry returns the same result (M15, M16), so no dangling reference reaches the database or a manual export.
   - `generated_through` takes the maximum of the local and pulled values (M31).
   - Pulled tombstones are stored in `sync_tombstones`.
   - The cursor becomes the last staged revision; staging is cleared.
3. A crash before the apply commits leaves staging in place; the next run resumes paging from `sync_stage_meta` with the same `upTo`, or applies what is complete.

## 8. Idempotency and retries

- **Push.** `Idempotency-Key` equals `batchId`. `sync_processed_ops` stores, per (account, device, batch), a hash of the request and every operation's result, for the retention period ([§9](#9-deletion-and-tombstones)). As implemented (V3-07): the hash is SHA-256 over the canonical JSON of the whole parsed body, `cursor` included (keys sorted at every level, no whitespace), so a retry must resend the frozen batch with its original cursor ([§5](#5-local-change-capture) rule 6, approved as D-181); the record holds the exact response bytes, which a replay sends unchanged; every batch stores a record, with a null revision when nothing was written; a failed batch stores none; a concurrent duplicate waits for the account lock and then replays. The retention period is `SYNC_RETENTION_DAYS` (180 by default); a record older than that answers 409 `resetRequired` and is never replayed or reprocessed *(approved, D-174)*, while a record exactly at the boundary still replays. A record of another `dataGeneration` also answers 409 `resetRequired`, before the expiry and hash checks, and is never replayed or reprocessed (D-174). A replay with the same key and body returns the stored results without writing (AC-SY3); the same key with a different body is rejected (422 `idempotency_mismatch`, a client bug). A device past the horizon resets before it may push, and operations replayed after a reset resolve by value (M2, M6, M7).
- **Pull and snapshot** are reads; repeating one is harmless.
- **Migration and replace commits** are idempotent by upload ID, and a replace also by restore ID ([§14](#14-existing-data-migration-protocol)). Chunk uploads are idempotent by chunk index.

Retry policy (P-84, 001 DD-31):

| Outcome | Device behavior | Status |
| --- | --- | --- |
| Network error, timeout, 5xx | Retry the same frozen batch with exponential backoff from 30 s to a 1 h cap, with jitter; for a push, 503 `sync_busy` and repeated 5xx follow the [push recovery table](#push-limits-and-recovery) | `Offline(n)` or `Error` |
| 429 | Wait at least `Retry-After`, then as above | `Offline(n)` |
| 409 `resetRequired` | Full resynchronization with outbox replay ([§12](#12-bootstrap-and-full-resynchronization)), then continue | `ResetRequired`, then `Syncing` |
| 401 `session_revoked` | Stop sync and isolate the outbox. Resume only for the same account ID. After purge this can also be the only signal. See [P-96, approved for V3-16](AUTHENTICATION.md#offline-devices-after-purge). | `AuthRequired` |
| 401 `account_deleted` | Stop sync. Follow the [export and wipe flow](AUTHENTICATION.md#11-account-deletion-and-recovery). Never replay old changes into a newly registered account. | `AuthRequired` |
| 426 `client_upgrade_required` | Stop the loop; keep the outbox | `UpgradeRequired` |
| 400 `unsupported_protocol` (D-172) | Stop automatic retries of the incompatible request; keep the frozen batch and the outbox, and keep planning usable offline. Re-evaluate on an app update, a cold start or return to the foreground, Sync now and a probe every 6 hours by resending the frozen batch, and resume when it is accepted; sync is never permanently disabled | `UpgradeRequired` |
| Per-operation `invalid` | Store a conflict entry with Discard; the queue continues | Conflict count |
| A malformed request (400 `invalid` for the whole batch) | A client bug: stop automatic sync, keep the batch and the outbox, report; resume on an app update or Sync now; never rebatch ([push recovery](#push-limits-and-recovery) row 2) | `Error` |

### Push limits and recovery

D-173. **Limits.** Within protocol 1 the 16 MiB body limit and the request schema (at most 10,000 changes per batch and per group) are never tightened; lowering either needs a protocol bump. The server's measured limits are 400 changes per batch counting group members (`maxChanges`), 10,000 members per group (equal to the schema's member limit, so the per-group member check cannot trigger in protocol 1), an `intent` of 64 KiB and a work budget of 40,000 (each change costs 10 per operation or member plus the rows it loads and writes, and the category catalog is charged once per batch; `SYNC_MAX_BATCH_WORK`). They are checked after the idempotency lookup, so a committed batch always replays even if a limit is later lowered. **Single-change exemptions:** a batch with exactly one top-level change is never 413 `batch_too_large`, and the budget never refuses before 400 changes have been evaluated, so a single local transaction within the Android size requirement (at most 400 entries, or one group) is never refused by either limit. **Floor guarantee:** within protocol 1 `maxChanges` is never below 400; the constant may be raised, never lowered below 400. **Work budget floor:** the budget refuses only after at least 400 evaluated changes, so `processedChanges` is at least 400. Since every non-group transaction has at most 400 entries and a group is admitted as the first change, the row-10 prefix always holds at least one whole transaction and a rebatch always makes progress. With `maxChanges` at 400 the budget is inert in production; it applies only if `MAX_CHANGES` is raised above the floor (after the EC2 re-measure, D-182). Within the floor a slow batch is bounded by the transaction timeout instead (row 13), whose recovery halves the batch and terminates. The numbers come from the benchmark (`pnpm run bench:sync`, [ARCHITECTURE](ARCHITECTURE.md#backend-testing)): N_max is the largest measured size whose worst workload's slowest run takes at most 12.5 s and whose 2 to 4 concurrent pushes take at most 25 s, against 50 s of usable time (the 60 s transaction timeout minus the 10 s lock timeout). With current planner statistics 500 passed only after setting aside an unexplained 503 in W9's setup push, which a separate rerun passed; with stale statistics (an account that grew after the last ANALYZE) only 400 passed. The limit is 400, which that 503 does not affect. At 400 the slowest observed single run took 11.1 s under load and typical runs 5.4 to 6.1 s. Row-heavy edits are measured too: after the RH1 load change, 400 title edits on tasks with 1,000 checklist items each, and 10 chained edits on each of 40 tasks with 10,000 items, took 1.3 to 3.2 s ([Large operations](#large-operations)). The transaction timeout is never raised to make a batch fit. The numbers were measured on the owner's laptop and are measured again on the EC2 deployment (D-182); a later increase is compatible, because devices read `maxChanges` from the 413. The device's batch target is 400 operations, min(500, N_max), cut at transaction boundaries and at `maxChanges`; its HTTP timeout is at least 90 s.

**Recovery.** Every push answer belongs to one row. "Before the lookup" answers are given before the idempotency record is read; "after" ones after it. Permanent failures are never retried unchanged; transient ones resend the identical frozen batch. An unacknowledged frozen batch gets a new `batchId` only when its non-commit is confirmed (rows 1, 9, 10 and 13) or after a reset; an atomic group or local transaction is never split.

| # | Answer | When | Commit outcome | Retry class | Device action |
| --- | --- | --- | --- | --- | --- |
| 1 | 413 `payload_too_large` (body over 16 MiB) | Before (body parser) | Not committed; a body accepted once is never refused later (never-tighten rule) | Permanent | Rebatch smaller under a new `batchId`, cut at transaction boundaries; a single transaction over 16 MiB takes the unsyncable path |
| 2 | 400 `invalid` for the whole batch (request schema, which limits top-level changes, and members per group, to 10,000 each; counted members over `maxChanges` are 413 `batch_too_large`, row 9, not 400; duplicate IDs; `Idempotency-Key` missing or not `batchId`; `deviceId` not the session's installation) | Before | Not committed; a client bug | Permanent | Stop automatic sync; keep the outbox; `Error`; resume on an app update or Sync now; never rebatch |
| 3 | 400 `unsupported_protocol` | Before | Not committed | Permanent until compatible | Keep the frozen batch; re-evaluate (D-172, retry policy above) |
| 4 | 401 `session_revoked` or `account_deleted`; 426 `client_upgrade_required` | Before | Not committed | As in the retry policy above | As in the retry policy above |
| 5 | 409 `resetRequired` from the data generation or the cursor | Before | Irrelevant: the batch is replayed by value | Reset | [§5](#5-local-change-capture) rule 9 releases the frozen batch; reset and replay by value |
| 6 | 409 `resetRequired`, record past retention | After | **Committed** (the batch wrote, unless its record has no revision) | Reset | Reset and replay by value (rule 9); never resend as new work |
| 7 | 409 `resetRequired`, record of another `dataGeneration` | After (before the expiry and hash checks) | Unknown generation; never replayed or reprocessed | Reset | As row 6 |
| 8 | 422 `idempotency_mismatch` | After | Another body was committed under this `batchId` | Permanent | Stop automatic sync; keep the outbox; `Error`; never rebatch |
| 9 | 413 `batch_too_large` with `maxChanges` (never for a batch of one top-level change) | After; no record | Not committed | Permanent | Rebatch under a new `batchId` with at most `maxChanges` changes, counting group members, cut at transaction boundaries; a transaction that is one group larger than `maxChanges` goes alone, as a one-change batch. Since `maxChanges` is never below 400 in protocol 1 and every non-group transaction has at most 400 entries, every transaction fits |
| 10 | 413 `batch_too_complex` with `processedChanges` | After, inside the transaction; rolled back | Not committed | Permanent | New `batchId` with the longest prefix cut at transaction boundaries that has at most `processedChanges` changes. `processedChanges` is at least 400 and every non-group transaction has at most 400 entries (a group is admitted as the first change), so the prefix always holds at least one whole transaction and the rebatch always makes progress. Cannot occur while `maxChanges` is 400 |
| 11 | 200 with a group `rejected` `invalid`, `errors` code `too_large` | After; stored with the batch | The rest of the batch committed | n/a | That transaction takes the unsyncable path |
| 12 | 503 `sync_busy`, `reason: "busy"`, `Retry-After: 5` | The 5 s wait for a connection, a lock or statement wait over 10 s, a transaction timeout before the batch was identified, or a failed follow-up lookup | Not committed, or undetermined | Transient | Resend the identical frozen batch after `Retry-After`; does not count towards row 13 |
| 13 | 503 `sync_busy`, `reason: "timeout"`, `Retry-After: 5` | The transaction timed out and the follow-up lookup under the account lock found no record | Not committed | Transient, counted | Resend the identical batch; after 3 consecutive answers for the same frozen batch, cut it to the longest prefix at transaction boundaries with at most half its changes, under a new `batchId`, and repeat while needed; a single-transaction batch takes the unsyncable path. Within the limits this should not occur: a single transaction is at most 400 entries or one group of at most 10,000 members, and every measured shape of either took at most 12.5 s (the workloads at 400 changes, the row-heavy edits and the groups of 10,000 members). Not measured: a transaction of many completions or reopens of tasks with very large checklists, which only the timeout bounds ([Large operations](#large-operations)). Any other answer resets the count |
| 14 | 500 `internal` or another 5xx | Unknown | Undetermined | Transient | Resend the identical batch with backoff (1 h cap); after 5 consecutive answers for the same batch show `Error` (still recoverable through Sync now, an app update and the 6-hour probe); never rebatch |
| 15 | Network error or client timeout (90 s) | Unknown | Undetermined | Transient | Resend the identical batch; the answer is a replay, row 6 or a fresh result |

A timeout whose follow-up lookup finds the record is not a row of its own: the push is answered as a replay (normally 200 with the stored bytes; 409 or 422 by rows 6 to 8).

**Unsyncable path (Android requirement, V3-15a and V3-16).** A transaction that can never be pushed (row 1 or 11, or a single-transaction batch under row 13) stays local with its data and intent and gets a conflict entry. It is re-evaluated on Sync now, an app update and the 6-hour probe by sending it in a new batch, since its non-commit is confirmed. It is never discarded automatically: the user may export or discard it. It is a defensive fallback, never a designed outcome: the device keeps transactions within the limits ([§5 rule 2](#coalescing-and-batches)), and P-97 and P-98 are pending proposals for large category deletes and checklists.

### Large operations

Measured with groups of 10,000 members (V3-07 F002 benchmark, slowest of 5 runs): a category delete with replacement that reassigns 10,000 rows (W7) took at most 7.7 s, a completion with 10,000 checklist items (W10a) 7.7 s, a list delete with 10,000 items (W10b) 4.9 s and a whole-series delete with 10,000 occurrences (W10c) 9.6 s, all within the 12.5 s rule. So in protocol 1:

- **Category deletion** is one delete group carrying every reassignment as a member. Up to 10,000 members it is sent alone as a one-change batch and fits. A category with more rows than that cannot be deleted in one synchronized transaction and takes the unsyncable path; P-97 (server-derived reassignments, pending) would remove the members.
- **Large checklists.** A completion, a content save or a task delete carries one member per checklist item and follows the same rule; P-98 (a per-task checklist cap, pending) would bound them.
- **Row-heavy edits (RH1, F002 decision 009).** A sync edit loads the child family of a task, series or list (checklist items, template items or list items) only when the domain rules need it: for a delete, or for an update whose values carry `content_mode` or, on a task, `completed_at`. Children named by ID, the list items linked to a named task, the parents of named children and the category catalog are always loaded. Title, category, schedule and goal edits therefore no longer read a checklist: 400 title edits on tasks with 1,000 items each took about 1.4 s (10.3 s before), and 10 chained edits on each of 40 tasks with 10,000 items about 1.3 s (a 503 timeout at 60 s before). Deletes and content-mode changes that affect items must name the items as group members, so the batch limit, counting members, bounds them, or, for a group sent as a one-change batch, the 10,000-member group limit measured above. **Residual:** a completion or reopen loads the whole family even when it leaves the items unchanged, and the family is loaded again for each such change (there is no per-batch cache). A batch of such updates on tasks with very large checklists is therefore bounded only by the transaction timeout (row 13) and is not measured. P-98 (a per-task checklist cap) stays pending.
- **Transaction size (Android requirement, V3-15a).** `maxChanges` is never below 400 in protocol 1, and every non-group local transaction has at most 400 counted entries; bulk user actions are cut into transactions of at most 400 entries, or are explicit groups. A transaction that still exceeds a limit takes the unsyncable path only as a defensive fallback.
- **Recurring series.** Generation is bounded by the 366-day window ([DATA_MODEL](DATA_MODEL.md)), but a daily series' full window with template checklist items exceeds 400 entries, so generation is chunked: it advances `generated_through` in steps whose transaction (the creates, their checklist items and the advance) stays within 400 entries, each later batch evaluated against the `generated_through` stored before it (worked example 3, "A batch cut at a transaction boundary", in [Recurring generation](#recurring-generation)). Stop and "This and following" are `series` groups of a few members, and a whole-series delete carries its occurrences, measured above.
- **Work budget.** Changes are charged by the rows they load and write, and the category catalog once per batch. The budget refuses a change only after at least 400 changes have been evaluated and 40,000 units spent (413 `batch_too_complex`; the device resends the prefix up to `processedChanges`), so it never makes a single transaction unsyncable and is inert while `maxChanges` is 400; it becomes active only if `MAX_CHANGES` is raised above the floor (D-182). Within the floor, a slow batch is bounded by the transaction timeout (row 13).

An interrupted run is never a special case: every step either committed locally or will be repeated with the same frozen batch, the same staging or the same upload session ([§17](#17-failure-modes), AC-SY4).

### Operation identity and replay

An `opId` identifies an operation only within its batch. The durable idempotency key is (account, device, `batchId`); the server keeps the exact response for it for the retention period. A device moves an operation into a new batch only after an answer that the server gives after its idempotency lookup and that confirms nothing was committed (413 `batch_too_large`, 413 `batch_too_complex`, three 503 `timeout` answers), after 413 `payload_too_large` (the body limit is never tightened within protocol 1), or after `resetRequired`. Every operation is safe to apply again by value: creates use M7 against their base, updates use M2 and become `noop` when the stored value equals `to`, deletes use M6 or `not_found`, and an atomic group whose every member is skipped or merges to `noop` is answered `applied` with no change. A partially satisfied group follows the ordinary group rules and can still be rejected. A record of another `dataGeneration` is never replayed and the batch is never reprocessed: the answer is `resetRequired`. Records are removed only when `pruned_through` is at least their `revision`; a record without a revision committed nothing. Residual risk: an update, including a group member, whose acknowledgment was lost and which is re-sent after a reset, or which belonged to a batch whose record had no revision, can re-apply if another device restored the field to exactly that update's `from` value in the meantime.

*Implemented on the server in V3-07 F002: the satisfied-group answer, 413 `batch_too_large` and `batch_too_complex`, the `busy` and `timeout` reasons of 503 `sync_busy` with the follow-up lookup, and the `dataGeneration` check of a stored record. Still to come: the device side (V3-15a), the physical removal of records under the pruning rule (V3-08) and the deletion of older-generation records by an account replace (V3-09).*

## 9. Deletion and tombstones

- **Propagation.** A local delete is captured per row: deleting a task also captures the deletes of its checklist items (the existing orphan sweep) and the unlink updates of its list items (D-46). The server writes a tombstone for each deleted row in the push's revision.
- **Delete groups.** A parent delete is pushed as one **delete group** together with the child deletes and unlink updates captured in its transaction: a task with its checklist items and its list-item unlinks; a series with its items; a list with its items. Every parent delete is a delete group, even when the device knows no children. The server rejects the whole group `changed` (M5) when the parent's revision is newer than `baseRevision`, or, for a parent sent with `baseRevision: null`, when its stored values differ from `base`, or when a live child exists that the group does not delete (a subtask or list item another device added); member deletes are checked as usual, so a child edited elsewhere also rejects the group. The response returns the parent and its live children, which the device writes. No child is lost and nothing is half-applied.
- **Whole-series delete** (D-178). A delete group that deletes a series must also cover every live occurrence of it: the group deletes the occurrence, or moves its `series_link` to no series (a completed occurrence kept as history) or to another series. An occurrence the group does not cover, for example one another device generated, edited or completed after this device last synced, rejects the whole group `changed` (M5) before anything is written; the unseen occurrence and its checklist items are kept. `current` holds at least: the series row and its template items; the uncovered live occurrences, including completed ones when they are uncovered, with their checklist items; the row of every failed member (a member whose base is stale or that could not apply); and the families of the group's other deleted parents and any orphaned children; never the chain. The family read behind it (the series' live occurrences and their items) is not charged to the work budget. A valid whole-series delete group always fits: the budget never refuses before 400 changes, counting group members, have been evaluated (the floor, see [Limits](#push-limits-and-recovery)), and a group of up to 10,000 members is exempt from the batch limit when it is the batch's only change. The device keeps its deletion intent in the conflict entry and can apply it again after reviewing the occurrences. A series is therefore never partially deleted and no occurrence is left with a dangling `series_id`; T7 stays the final check. No protocol-1 client action sends this group today (series rows are never deleted, "Delete, This and following" ends the series instead); the rule protects valid protocol input and future clients.
- **Deterministic deletes.** A delete of a [deterministic ID](#3-identifiers-and-ownership) is never cancelled. When its create is in the same coalescing unit, the pair becomes one delete with `baseRevision: null` and `base` = the create image; when the create is in another unit of the same batch (a generated occurrence and its delete group), the batch is cut before the delete, and the delete follows the create's result ([results for a row with a pending delete](#coalescing-and-batches)): with the returned revision after `applied`, otherwise with `baseRevision: null` and `base` = its `OLD` image. A delete without a revision writes a `deleted` tombstone even when the server has no row ([§6](#6-push)), so the same ID generated or seeded on another device meets step 3 below, and a create answered `noop` or merged is not written back on the deleting device, so the deleted row never reappears there.
- **Reasons.** `deleted`: a user or series operation removed the row. `replaced`: an account replace removed it because the restored backup does not contain it ([Account replace journal](#account-replace-journal)). Category tombstones also carry `replaced_by`.
- **Retention.** Retention is server configuration: 180 days by default and in production ([ARCHITECTURE](ARCHITECTURE.md#configuration-and-secrets)). Server tombstones and processed-op records are kept for the retention period (by server time), then pruned under the account lock; `pruned_through` records the highest pruned revision ([§4](#4-revisions-and-cursors)). The past-retention scenario (worked example 1 in [Recurring generation](#recurring-generation)) is tested on a production-like deployment with a shortened retention or aged fixtures. Devices keep the tombstones they push or pull in `sync_tombstones` and prune them after 180 days of local age; this is housekeeping only, and no merge decision reads it.
- **Processed-batch records** (D-174). A record past retention answers 409 `resetRequired` and is never replayed or reprocessed, because its batch may have committed. The V3-08 retention job removes a record only when the account's `pruned_through` is at least the record's `revision`; a record without a revision committed nothing. A committed batch's revision is above its cursor, because the cursor is at most `last_revision` when the batch is checked, so a retry of a removed committed batch always gets 409 from the cursor check, before the idempotency lookup. A record of another `dataGeneration` is never replayed and its batch never reprocessed; V3-09's account replace deletes the records of older generations while it holds the account lock.
- **Children of a deleted parent.** An operation on a child whose parent is tombstoned (a subtask added to a task deleted elsewhere, a series item of a deleted series) is rejected `deleted` and handled as an edit of the parent (M4): the conflict entry's snapshot includes the child. A child added elsewhere before the parent's delete reached the server is covered by the delete group rule above (M5).

**Create evaluation order (server, R-B1).** For a `create` operation:

1. A live row with the same ID exists → M7. The server `row` is returned in every case and the device writes it (the row may be older than the device's cursor, so a pull would not bring it), unless the row has a pending local delete: then nothing is written and the revision is not given to the delete ([results for a row with a pending delete](#coalescing-and-batches)):
   - **A create without `base`** (an untouched generated create): a `noop`.
   - **A create with `base`** (a touched generated create, a seed category create, or a create released by a reset or re-sent by the replay, whose first push may have been applied, [rule 9](#coalescing-and-batches)): the merge units whose values differ from `base` are merged as updates from `base` to the create's values ([Field merge](#field-merge)), and the merged row is returned. When no column differs (two fresh devices pushing the same unchanged seed categories), the create is a `noop`.
2. The create is `generated` and untouched, and its `occurrence_date` is on or before the series' `generated_through` **as stored before this batch** → rejected `already_generated`; the device deletes its local row silently (M25). By the account-wide invariant, such a row is absent because it was deleted.
3. A tombstone with reason `deleted` exists for the ID → rejected `deleted` (untouched generated, and a seed category create whose values equal `base`: dropped silently; otherwise M4).
4. The create is a series occurrence that is not completed, and its `occurrence_date` is after the stored series' end (`until_date`, or the last date its `end_count` allows) → rejected `series_ended`: an untouched row is deleted silently, a touched one becomes an Ended entry (M14). A completed occurrence passes this step and is kept as history.
5. Otherwise the row is created, and any tombstone with reason `replaced` for the ID is cleared. A (series, date) or other natural-key collision at this step is answered with `natural_key_conflict` (M28).

**Checklist items of a generated occurrence.** A `task_checklist_items` create whose task's generated create is in the same batch takes its parent's result: parent `already_generated` → dropped silently with the parent; parent `deleted` → included in the parent's conflict snapshot, or dropped silently when the parent is untouched; parent `noop` → `noop`; any other parent rejection → the item follows its parent's handling. When the parent was created or merged, the item goes through the steps above on its own.

Past the retention period a tombstone is gone, so step 3 cannot fire. An untouched row is still stopped by step 2. Only a touched row can come back, and that is the user's own change re-created (M32, documented; AC-SY10).

## 10. Conflict detection and resolution

P-76, P-95. Silent last-write-wins is never used (D-165).

### Field merge

For each [merge unit](#merge-units) of an `update` the server compares the operation's `from` and `to` (every column of the unit) with the stored values of the unit:

| Stored unit | Result |
| --- | --- |
| equals `from` in every column | Applied |
| equals `to` in every column | `noop` (same change made elsewhere, M2) |
| anything else | `conflict`: the server's unit is kept, and both unit values are returned |

Rules on top of the comparison:

- **`generated_through` merges by `max`** (the documented exception, M31). It never decreases on a device (`TaskRepository.kt:352-366`; only an account replace sets a lower value, and only through a reset), so concurrent advances never conflict (AC-SY29).
- **Set timestamps are the same intent.** For the completion unit (`completed_at`, `reopened_at`) and the `checked` unit: when `to` and the stored unit are both set (non-null) in the same columns and differ only in the instants, the change is a `noop` and the server's instants are kept (M18, M19).
- **Units are compared and applied whole.** A unit is never partly applied: either every column of the unit takes the operation's `to`, or none does. Different units of one operation merge independently (M1), so a save that changes the title on one device and the planned day on another applies both (AC-SY33).
- **A derived reminder shift goes with its `schedule` unit.** A `reminder_at` change carried as a dependent column of a `schedule` change ([derived reminder shift](#merge-units)) is merged only when its `schedule` unit is applied or is a `noop`, and then by the comparison above (a stored `reminder_at` that differs from both `from` and `to` is an M3 conflict on `reminder_at`). When the `schedule` unit conflicts or the operation is rejected, the shift is not applied: it is part of the same Field (or Invariant) entry, never applied alone.
- **An update whose only unit is `sort_key` on a deleted row** is dropped silently (M10): the position of a deleted row carries no user data.
- **Deletes** compare `baseRevision` with the row's revision as stored before the batch, or, for a delete sent with `baseRevision: null`, the row's captured values with `base` (M5, M6); a delete group also checks for live children it does not delete ([§9](#9-deletion-and-tombstones)). **Creates** follow the [create evaluation order](#9-deletion-and-tombstones).
- **Explicit groups** apply their members with these rules and are rejected as a whole when any member conflicts or their chain changed ([Series operations](#series-operations)).
- Server-side referential rules (category replacement, deleted goals, link uniqueness, the last-category guard) may adjust an applied value and return `adjusted` with the row.
- **Post-merge validation** follows every operation and group: the result must satisfy the [invariant catalog](#invariant-catalog), or the operation or group is rejected whole with `invariant_conflict` (M34).

### Merge units

P-95. A merge unit is a set of columns that form one semantic value: it is captured, sent and compared as one value, with `from` and `to` for every column ([Unit capture](#captured-columns)). The units below come from an audit of the v2 code (schema 14) and the decision log; the file references are to `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/` at commit af7c4ef. Every captured column not listed in a multi-column unit is its own unit and merges independently.

| Unit (wire name) | Table and columns | Why the columns move together (evidence) |
| --- | --- | --- |
| `schedule` | `tasks`: `week_start`, `due_date` (the planned day), `planned_time` | A planned time needs a planned day (`TaskRepository.kt:1816`; `TaskEntity.kt:28-30`); the planned day lies in the week (D-55, `DeadlineRule.kt:16`, `:46-51`); a move writes the three in one statement and "clearing the day passes a null planned time too" (`TaskDao.kt:263-281`); the editor writes them together (`TaskDao.kt:197-224`) |
| `series_link` | `tasks`: `series_id`, `occurrence_date` | The row's key in its series; set together on a move to a new series (`TaskDao.kt:230-257`), adoption keeps the date (`TaskDao.kt:349-351`); a series row needs its date (`BackupValidation.kt:125`; `TaskEntity.kt:18-21`) |
| `content` | `tasks`: `content_mode`, `notes` | "A task stores either notes or its own checklist, as its `content_mode` says; a checklist task's notes are null" (`TaskRepository.kt:156-158`; `TaskEntity.kt:26-27`); the items move in the same group ([atomic groups](#invariant-catalog)) |
| `completion` | `tasks`: `completed_at`, `reopened_at` | A reopen writes both in one statement (`TaskDao.kt:288-293`); completion is written only by `TaskCompletionWriter` (`TaskCompletionWriter.kt:9-20`, D-91) |
| `checked` | `task_checklist_items`: `checked_at`, `checked_by_completion` | Written together (`TaskChecklistDao.kt:39-45`); the flag says the completion ticked the item, so a reopen unticks exactly those (`TaskChecklistEntities.kt:13-15`, D-53 as revised by D-91) |
| `link` | `list_items`: `linked_task_id`, `checked_at` | While a link is set the check state comes from the task and `checked_at` is null (`ListEntities.kt:27-29`); link and unlink write both (`ListDao.kt:72`, `:75`, `:102`) |
| `recurrence` | `task_series`: `repeat_rule`, `weekdays`, `anchor_date`, `start_date`, `until_date`, `end_count`, `due_offset_days`, `planned_time` | Weekdays are set for, and only for, the weekdays rule (`Task.kt:57-63`; `TaskMapping.kt:172`); the anchor is on the grid and an "After N" count's Nth grid date is `until_date` (`Recurrence.kt:319`; `TaskSeriesEntity.kt:38-43`; `BackupValidation.kt:183-199`); the template time is used only on a dated series (`TaskSeriesEntity.kt:38-40`; `TaskRepository.kt:1789`). Today only `until_date` with `end_count` is updated in place, as one statement that clears the count (`TaskDao.kt:391-401`); every other change creates a new series piece |
| `reminder_template` | `task_series`: `reminder_offset_days`, `reminder_time` | Both set or both null, offset within ±6 days, a whole-minute time (`TaskSeriesEntity.kt:32-35`; `TaskRepository.kt:1793-1797`; `Reminder.kt:44-50`; `BackupValidation.kt:168`) |
| `series_content` | `task_series`: `content_mode`, `notes` | "A series stores its content as one unit: a content mode, notes and template items" (`TaskRepository.kt:158-160`; `TaskSeriesEntity.kt:36-37`) |
| `measure` | `goals`: `kind`, `target_hundredths`, `unit` | A linked-tasks goal's target is whole (`Goal.kt:225`; `BackupValidation.kt:229-231`); the unit belongs to a numeric target (`Goal.kt:228`); the edit writes them in one statement and a switch to linked tasks keeps the old unit (`GoalRepository.kt:96-105`) |
| `provenance` | `task_checklist_items` and `series_checklist_items`: `source_list_id`, `source_item_id` | The template list and item an item was attached from, or both null (`TaskChecklistEntities.kt:16-17`); no current statement updates them |

**Independent columns** (one unit each; checked by the catalog where a rule names them): `tasks.title`, `category_id`, `priority`, `reminder_at`, `goal_id`; `task_series.title`, `category_id`, `priority`, `generated_through` (`max`); item `title`, `sort_key`, `task_id`/`series_id`/`list_id`; `lists.name`; `list_items.title`; `categories.name`, `icon`, `color`, `sort_key` (one statement writes name, icon and color, `CategoryDao.kt:40-46`, but no rule couples them, so a rename on one device and a color change on another both apply); `goals.name` and `current_hundredths`.

**Corrections to the expected units of the plan.**

- `reminder_at` is not coupled to the planned day. It is an independent wall-clock value (`TaskEntity.kt:22-23`), and clearing the day leaves it unchanged (`DeadlineRule.kt:71-72`). A reminder the user sets independently merges as its own unit.
- **Derived reminder shift.** A move that sets a new day shifts the reminder by the same number of days at the same time of day (`DeadlineRule.kt:67-75`, C-4; written in the same statement as the move, `TaskRepository.kt:804-811`). That shift is a dependent column of the `schedule` change, not a unit of its own. The capture is unchanged (`reminder_at` gets its own entry); the batch builder classifies a `reminder_at` entry as derived when it is in the same transaction as a `schedule` change of the same row, both due dates and both reminder values are set, and its `to` equals `from` shifted by the due-date difference at the same time of day (the `shiftedReminder` result). A derived shift is sent inside the `schedule` change, `"schedule":{"from":{…},"to":{…},"dependent":{"reminder_at":{"from":…,"to":…}}}`, and merges only together with its unit ([Field merge](#field-merge)). The operation stays an ordinary update, not a group, and a conflict stays a Field entry on `schedule` (it shows the reminder shift with the planned day), never a whole-row conflict. A reminder the user sets to exactly the shifted value in the same save is treated the same way, which has the same meaning.
- `goals.current_hundredths` is its own unit, validated against `kind` by the catalog (G2), not part of `measure`: the edit keeps it for a linked-tasks goal (`GoalRepository.kt:103-104`), and progress logged on one device must not conflict with a target change on another.
- `task_series.planned_time` belongs to `recurrence`, because it applies only with `due_offset_days` (a dated series).
- `provenance` is added; no current statement updates it, so it is effectively create-only.

### Invariant catalog

P-95. The catalog is the one list of rules a merged result must satisfy. This section is its specification; `packages/contracts` mirrors it as conformance fixtures, and it is implemented in TypeScript on the server and in Kotlin on the device ([ARCHITECTURE](ARCHITECTURE.md#validation-and-errors), AC-BE10). Every rule cites the code it comes from; no rule exists that the app does not enforce today.

| ID | Rule | Evidence | Legacy values |
| --- | --- | --- | --- |
| T1 | A planned time needs a planned day: `planned_time` is null or `due_date` is set | `TaskRepository.kt:1816`; `TaskEntity.kt:28-30`; generation `TaskRepository.kt:1789` | Readers tolerate a stored time without a day (`TaskDetailScreen.kt:267`, `PlannerUiState.kt:483`, `TaskClone.kt:46`); a backup with one restores (`BackupValidation.kt:116-122` only parses) |
| T2 | A planned day lies in the task's week, when both are set | D-55; `DeadlineRule.kt:16`, `:46-51` | Grandfathered (C-1): a change that changes neither `week_start` nor `due_date` keeps a mismatch (`DeadlineRule.kt:27-28`, `:46`) |
| T3 | A task in a series has a week | `TaskRepository.kt:1814`, `:1831-1834`; `TaskEntity.kt:14-15`; D-37 | None known |
| T4 | A task in a series has an occurrence date | `BackupValidation.kt:125`; `TaskEntity.kt:18-21` | An occurrence date without a series is tolerated (`BackupValidation.kt:57-58`) |
| T5 | A checklist task's notes are null | `TaskRepository.kt:156-158`; `TaskEntity.kt:26-27` | Not checked by the backup validation; a stored violation reads as written |
| T6 | A `series_link` is unique per (series, date) | Unique index; `BackupValidation.kt:126-128` | Collision handling is M28 |
| T7 | A task's series exists: `series_id` is null or names a series the account holds | `BackupValidation.kt:123-124` (a dangling task → series link is refused); the export self-check runs that validation on every manual export (`BackupController.kt:110-114`) | None: a restore refuses a dangling series link, so none is stored. A dangling `series_id` is rejected with `invariant_conflict` (M34); a whole-series delete that leaves a live occurrence is answered `changed` before T7 is reached (D-178), and T7 stays the final check; the replay never inserts one ([orphaned occurrences](#outbox-replay)) |
| S1 | Weekdays are set for, and only for, the weekdays rule | `Task.kt:57-63`; `TaskMapping.kt:169-174`; `BackupValidation.kt:172` | None (the read fails loudly) |
| S2 | The reminder template has both parts or neither, an offset within ±6 days and a whole-minute time | `Reminder.kt:44-50`; `TaskRepository.kt:1793-1797`; `BackupValidation.kt:168-177` | None |
| S3 | An "After N" count is 1 to 999, its anchor is on the grid and `until_date` is its Nth date; a cut-back piece has no count | `TaskRepository.kt:608`; `Recurrence.kt:318-319`; `BackupValidation.kt:183-199`; `TaskDao.kt:391-401` | A count without an until is recovered on restore (`BackupValidation.kt:185`) |
| S4 | `until_date` of a series row never moves later in place | `TaskDao.kt:391-401` ("never later, so a stop is never undone") | — |
| S5 | No chain position past a piece's `generated_through` lies in two active pieces (I-1) | `TaskRepository.kt:124-128`; `TaskSeriesEntity.kt:24-28` | Enforced through series groups and `chain_changed` (M13) |
| C1 | A notes task has no checklist items | `TaskRepository.kt:156-158`; `TaskEntity.kt:26-27` | As T5 |
| C2 | A checklist item's task, a series item's series and a list item's list exist | `TaskChecklistEntities.kt:19-20`; `ListEntities.kt:31-32`; `BackupValidation.kt:137-151` | The orphan sweep (`TaskChecklistDao.deleteOrphans`); handled as M4 and delete groups ([§9](#9-deletion-and-tombstones)) |
| C3 | A linked list item has no own check-off (`checked_at` null); a link is unique; only `list`-kind lists link and check off | `ListEntities.kt:27-29`; `ListRepository.kt:230`, `:264`; `BackupValidation.kt:152-153` | A link to a missing task reads as unlinked (`ListEntities.kt:31-32`) |
| C4 | A task's and a series' category exists | `TaskRepository.kt:138-140`; `CategoryRepository.kt:162-170`; `BackupValidation.kt:104-105`, `:131-132` (dangling links refused), checked on every manual export (`BackupController.kt:110-114`) | The server never stores a dangling category reference: a reference to a missing category is rewritten to the end of its replacement chain or, when the chain ends at nothing, to the fallback category (the account's first category by (`sort_key`, `id`), which exists by C6), answered `adjusted` with `category_replaced` and a notice (M15), never rejected. The device does the same in the replay and the staged apply. D-103's "Unknown category" stays a read-time tolerance only |
| C5 | A task's goal exists or the link is null | `TaskRepository.kt:1067-1068`; D-111, D-112 | Cleared (`adjusted`, M16), never rejected |
| C6 | The account has at least one category, and category name keys are unique | `CategoryRepository.kt:157`; `BackupValidation.kt:203-210`; D-101 | Name collisions become "Name (n)" (M8, M29) |
| G1 | A goal's target is 1 to the maximum; a linked-tasks goal's target is whole | `Goal.kt:221-226`; `BackupValidation.kt:228-231` | None |
| G2 | A goal's current value is 0 to the maximum | `Goal.kt:232-235`; `BackupValidation.kt:232` | A linked-tasks goal keeps an unused current value (`Goal.kt:101-102`) |
| G3 | A goal's unit is null or non-blank | `Goal.kt:228`; `BackupValidation.kt:233` | Kept after a switch to linked tasks |

**Atomic multi-row groups.** Every operation that writes several rows under one rule is an explicit group ([Series operations](#series-operations)): the series operations (S3 to S5), completion transactions (the `completion` and `checked` units, D-91), category delete with replacement (C4), goal delete (C5) and parent [delete groups](#9-deletion-and-tombstones) (C2), plus three that the audit adds:

- **Content save that switches mode** (T5, C1): the task's `content` unit and the item deletes or creates of the same save, which "removes the other mode's content in the same transaction" (`TaskRepository.kt:156-158`).
- **Subtask conversion**: the new task's create and the source item's delete, one transaction (`TaskRepository.kt:466-499`, AC-TA23).
- **List-item scheduling** (C3): the new task's create and the item's `link` update, one transaction (`ListRepository.kt:258-289`).

**How the server validates (post-merge validation).**

1. The operation or group is merged inside its savepoint ([§6](#6-push)).
2. The server evaluates every rule whose columns or rows the operation changed (`from` ≠ `to` in at least one column of the rule, or a row the rule names was created or deleted), on the resulting rows and on the rows the rule relates (the parent task of an item, the items of a task, the linked item of a task, the account's categories).
3. **Legacy values.** A rule that already failed on the stored rows before the operation, and whose columns the operation did not change, is not evaluated: a grandfathered value never blocks an unrelated change (T2 under C-1, T1 and T5 on old rows). A rule the operation changes is evaluated on the result.
4. Any violation rolls the savepoint back; the operation or group is rejected with `invariant_conflict`, the rule's ID and the current server rows. Nothing partial is applied (AC-SY34).
5. The rules that the server resolves by adjustment (C4, C5, C6 names, the C3 link uniqueness) keep their `adjusted` answers.

Migration uploads and the account replace validate with the backup validation rules (`BackupValidation.kt:32-61`) instead, because they write whole data sets that may legitimately hold legacy values.

**Preserving the device's intent.** An `invariant_conflict` stores one Invariant entry holding the device's whole intended operation: every unit it sent, or the whole group's intent. **Keep mine** re-applies that intent to the current rows through the app's domain functions (for a task, the same validation as an editor save, `validateTaskDraft` in `DeadlineRule.kt:33-56`); if the result is valid it is saved and syncs as an ordinary change, and if it is not, the editor opens prefilled with the intent and the rule's message. **Keep other** closes the entry; the device already holds the server rows. The same applies to a Field entry (M3) on a multi-column unit: Keep mine re-applies the whole unit through the domain functions.

**Worked example: planned day and time in both orders.** Task T is planned for Monday 4 January at 10:00 (`schedule` = week 4 January, day 4 January, 10:00). Device A clears the planned day (the time goes with it); device B changes the time to 14:00.

| Order | Per-column merge (before P-95) | Merge unit `schedule` (P-95) |
| --- | --- | --- |
| A first, then B | A applies day null, time null. B sends only `planned_time` (10:00 → 14:00); the stored value is null, so B gets a conflict entry. Result: no day, no time (valid), one entry on B | A applies its unit. B's `from` (4 Jan, 10:00) no longer matches the stored unit (no day, no time), so B's whole unit is a conflict: the server keeps no day, no time, and B gets one Field entry "Planned day and time" with both values |
| B first, then A | B applies time 14:00. A sends `due_date` (4 Jan → null) and `planned_time` (10:00 → null): the day matches and is applied, the time does not (stored 14:00) and conflicts. Result: **no day, time 14:00**, which breaks T1, and A's intent is half applied | B applies its unit (4 Jan, 14:00). A's `from` (4 Jan, 10:00) no longer matches, so A's whole unit is a conflict: the server keeps 4 Jan, 14:00 (valid), and A gets one Field entry |

Both orders converge to a valid state on both devices, with one entry on the losing device (AC-SY34). Keep mine on that entry re-applies the losing device's whole intent through the domain functions: on A it clears the day and time again; on B it plans 14:00 on the current day if there is one, and otherwise the editor opens prefilled, because a time without a day is invalid. An invariant that spans units is caught by validation instead: if device A moves a one-off task to the Backlog (`schedule` without a week) while device B adds a repeat to it (a group that writes `series_link`), the units differ and both merge, but the second to arrive would leave a series task without a week (T3), so that operation or group is rejected with `invariant_conflict` (M34).

### Conflict matrix

Every row states how loss is prevented: by needing no resolution, by being the same intent, by concerning only derived data, or by a `sync_conflicts` entry or notice the user can act on.

| Row | Case | Resolution | How loss is prevented | What the user sees |
| --- | --- | --- | --- | --- |
| M1 | Edit/edit, different merge units | Both applied (then validated, M34) | Each merge unit merges on its own | Nothing |
| M2 | Edit/edit, same merge unit, same value | `noop` | Same intent | Nothing |
| M3 | Edit/edit, same merge unit, different values (text, enum, date, `current_hundredths`, `reminder_at`, `sort_key`, or any column of a multi-column unit such as `schedule`) | Server unit kept whole; the device writes the returned row | Conflict entry with both unit values | Keep mine (the whole unit re-applied through the domain functions and pushed with `from` = the server unit) or Keep other |
| M4 | Edit arrives after a `deleted` tombstone (also an edit of a child of a deleted parent, and an update of a row the account does not have, `not_found`) | Rejected `deleted` (or `not_found`). Untouched generated: dropped silently. Otherwise a conflict entry with the full-row and children snapshot, taken from the local tables before the next apply | Derived data, or the snapshot | Restore with my changes (`restore` op, same ID, row and children from the snapshot; M33) or Discard. A `replaced` tombstone is M22 |
| M5 | Delete arrives after an edit the deleting device had not seen (`baseRevision` older); a delete with `baseRevision: null` meets a live row whose values differ from `base`; a delete group meets a live child it does not delete, including a whole-series delete that does not cover a live occurrence (D-178) | The delete (or the whole delete group) is rejected `changed`; the row and its live children are returned and written locally (for a whole series, the `current` described in [§9](#9-deletion-and-tombstones): the series row and template items, the uncovered live occurrences with their items, and every failed member's row) | The other device's edit or child is kept | Notice "Changed on another device, not deleted"; the user can delete it again |
| M6 | Delete/delete | `noop` when a `deleted` tombstone exists. A random-ID create and delete in one coalescing unit cancel and are never sent; in different units of one batch the batch is cut before the delete ([Coalescing and batches](#coalescing-and-batches) rule 2). A delete with `baseRevision: null` of an ID the server does not hold writes the `deleted` tombstone (applied), so the same ID created elsewhere later meets step 3. A create result for a row with a pending local delete is not written back, and a rejected one stores no entry, because both sides removed the row | Same intent | Nothing |
| M7 | Create/create, same ID (deterministic generation, seed categories of two fresh devices, or a replayed create) | Without `base` (untouched generated): `noop`, and the device writes the returned server row (at pull: the pulled row overwrites the local one and the pending create is dropped). With `base` (touched generated, seed category, or a create released by a reset or re-sent by the replay): the merge units that differ from `base` (the create image as generated, the seed values, or the create image with the updates folded into it when it was last frozen) are merged as updates from `base`, so an edit folded in after a reset is applied; when none differ, `noop` | Field merge; an untouched row is derived data | As M3 per merge unit |
| M8 | Create/create, same natural key | (series, date): M28 detach. Category `name_key` at push: the server stores the next free "Name (n)" (`adjusted`, `name_taken`); at pull: M29 | No row dropped; no ID remapped | Notice, or an M28 entry |
| M9 | Reorder/reorder | Different rows: both applied, ties by ID. Same row: as M3 on `sort_key` | Keys converge; the same row keeps a conflict entry | Nothing, or an M3 entry for the same row |
| M10 | Reorder/delete | The delete applies; the move is dropped | Only the position of a deleted row is lost | Nothing |
| M11 | Insert/insert at the same slot | Both kept; equal keys order by ID | Inserts never conflict | Nothing |
| M12 | Series operation vs an edit of a row it deleted; vs an edit of a completed row | Unfinished row: as M4. Completed rows survive series operations, so their edits apply | Snapshot, or nothing deleted | M4 entry offering Restore as a one-off task or Discard |
| M13 | Series operation vs series operation on the same chain | The first committed wins; the second group is rejected `chain_changed` and the device adopts the server's chain | The intent is kept in the conflict entry | Apply again (reopens the editor prefilled from the intent) or Discard |
| M14 | Series end vs generated rows beyond the end (`series_ended`, create step 4) | Untouched unfinished: dropped. Completed: accepted as history (the R-6 stray class). Touched unfinished: Ended entry; the create waits for the user's choice | Derived data, history kept, or entry | Nothing, or Keep as a one-off task or Discard |
| M15 | Category delete vs use; rename vs delete | References rewritten to the end of the replacement chain: the group's own moves, every remaining `tasks.category_id` and `task_series.category_id` the server holds (same revision), and later writes (`adjusted`, `category_replaced`); a chain that ends at nothing (an account replace tombstones with reason `replaced` and no `replaced_by`) ends at the fallback category, the account's first category by (`sort_key`, `id`) (C4); the device rewrites the same way in the replay and the staged apply; a rename loses to the delete | The row is kept in a valid category | Notice "1 task moved to Random…" on every device whose rows moved; after a lost rename, Recreate |
| M16 | Goal delete vs link | The link is cleared (`adjusted`, `goal_deleted`); progress is derived | The task is kept | Notice |
| M17 | The same list item scheduled on two devices | The first link wins; the second task is kept, unlinked (`adjusted`, `link_taken`) | Nothing is deleted automatically | Notice with Delete duplicate |
| M18 | Complete/complete; complete/reopen; Complete all | Complete/complete: `noop`, server instant kept. Complete/reopen: the server state is kept and the device's completion group is rejected as a whole, so task and items stay consistent. Complete all: one group | Same intent, or a notice with the one-tap opposite action | Nothing, or a notice with Complete again or Reopen; a rejected Complete all as M13 |
| M19 | Tick/tick, tick/untick the same item | Tick/tick: `noop`. Tick/untick: as M3 on the `checked` unit | Same intent, or entry | Nothing, or an M3 entry |
| M20 | Reminder edits | As M3; a reminder shift derived from a move merges only together with its `schedule` unit and is part of that unit's entry when the unit conflicts ([derived reminder shift](#merge-units)); alarms are rescheduled locally after the apply | Entry | As M3 |
| M21 | Preferences (Show completed, collapsed categories) | Device-local; never sent | Nothing shared | Nothing |
| M22 | Account replace vs another device's pending changes | 409 `resetRequired` → bootstrap with replay. Creates apply (a `replaced` tombstone is cleared at step 5). Updates of present rows → M1–M3. Updates of `replaced` rows → conflict entries; deletes of them are dropped silently (M6; a deterministic delete is still pushed). A pending child create under a `replaced` parent is not inserted: the parent and its pending children become one Deleted entry; a pending occurrence create under a `replaced` series becomes, with the series, one Deleted entry restorable as one-off tasks ([Outbox replay](#outbox-replay)). A pending reference to a `replaced` category is rewritten to the fallback category, because a `replaced` tombstone has no replacement chain (C4). On the restoring device, entries up to the outbox cutoff are discarded after a warning and later ones are replayed (M35) | Replay, snapshot entries; the restoring user confirmed | "Removed by a restore on another device": Restore with my changes or Discard |
| M23 | Local editor save vs a pulled change of the same row | The editor asks before writing a column changed on both sides ([Preferences and drafts](#preferences-and-drafts)) | The user decides before anything is written | Editor prompt |
| M24 | Merge-upload | Every uploaded row goes through the create evaluation order. Same ID: server values kept, differences returned as conflicts. An ID with a `deleted` tombstone: not created, returned as a Deleted entry holding the uploaded row. Untouched generated rows on or before the stored `generated_through`: dropped; legacy rows count as touched. Different ID with a taken `name_key`: "Name (n)". (series, date) collision: detach. The device stores the conflicts, then bootstraps | Entries; nothing matched by name; deleted rows do not return silently | Conflict entries and notices |
| M25 | Untouched generated create at or before the server's `generated_through` | Rejected `already_generated`; the device deletes its row, and its checklist-item creates follow it. If `user` entries for the row are pending after the frozen create, the row becomes a Deleted entry instead (M4, AC-SY32). If a local delete of the row is pending, nothing is written and no entry is stored; the delete follows with `baseRevision: null` and `base`, so the account keeps a `deleted` tombstone (M6, [results for a row with a pending delete](#coalescing-and-batches)). A generated create followed by its delete in the same coalescing unit is not sent as a create: it is one delete with `baseRevision: null` | Derived data: the account says it was deleted | Nothing |
| M26 | Pending local delete vs a remote update | The update is not applied locally; the delete is pushed with its unchanged base and meets M5 | The other edit wins and is shown | "Changed on another device, not deleted" |
| M27 | Pulled `deleted` tombstone vs a row with pending local entries | Snapshot into `sync_conflicts`, then delete | Snapshot | M4 entry |
| M28 | (series, date) collision at pull or push | Untouched local row yields (deleted with `remote`, entries dropped). Touched row is detached: `series_id` and `occurrence_date` cleared as a captured change; it stays a one-off task with its ID, children and links | Derived data, or the detached copy | "Delete this copy" entry |
| M29 | Pulled category `name_key` vs a pending local category | The local one is renamed to the next free "Name (n)" (captured) | Both categories kept | Notice |
| M30 | Request with an old `dataGeneration` | 409 → reset with replay, then retry | Replay | Status "Updating from your account…", then any M22 entries |
| M31 | Concurrent `generated_through` advances | `max`; never a conflict | Monotonic value | Nothing |
| M32 | Touched generated create past retention with no tombstone | Applied (step 5): a documented re-creation of the user's own change | The user's change is kept | Nothing (the row is back) |
| M33 | `restore` op | Clears a `deleted` tombstone (or, after `not_found`, finds none) and re-creates the row and its children with the same IDs; a taken natural key → detach (M28) | Snapshot restored | The row reappears |
| M34 | A merged result breaks a rule of the [invariant catalog](#invariant-catalog) (units that differ but together are invalid, such as a series task moved to the Backlog on one device while another adds its repeat; an item added to a task switched to notes elsewhere) | The operation or whole group is rejected `invariant_conflict` with the rule's ID; nothing partial is applied; the device writes the returned rows and removes rows only the rejected change created | Invariant entry holding the device's whole intended operation | Keep mine (re-applied through the domain functions; if invalid, the editor opens prefilled) or Keep other |
| M35 | Changes made on the restoring device after a signed-in restore was confirmed (`tx_seq` above the outbox cutoff) | Replayed onto the restored data by the local phase; untouched generated entries and `generated_through` advances are dropped and generation runs again (skipping IDs with a pending delete); updates of rows the restore removed become Deleted entries; deletes of rows the restore removed are dropped silently (M6; a deterministic delete is still pushed); a child created under a parent the restore removed is not inserted, and the parent and its new children become one Deleted entry; an occurrence created or edited under a series the restore removed becomes, with the series, one Deleted entry restorable as one-off tasks; a reference to a category the restore removed is rewritten to the fallback category, because its chain ends at nothing (C4); a delete whose row is restored unchanged is rebased | Replay; entries for rows the restore removed | Nothing for replayed changes; Deleted entries or an M5 notice otherwise |

### What the user sees

Profile → Sync conflicts lists every open entry; the Profile account card shows their count, and logout warns while any remain ([V3_SPEC](V3_SPEC.md#5-offline-planning-and-synchronization) holds the screens and copy, designed in the prototype first, P-92). Entries live in `sync_conflicts`, survive restarts and are never pruned automatically; an entry disappears only when the user acts on it, or when logout deletes all local data after the warning.

| Entry kind | Rows | Shows | Actions and their effect |
| --- | --- | --- | --- |
| Field | M3, M7, M9, M19, M20, M24 | The item, the merge unit (for example "Planned day and time"), both values | **Keep mine**: the whole unit re-applied through the domain functions (the editor opens prefilled if the result is invalid), a captured `user` update with `from` = the server unit; **Keep other**: closes the entry (the device already holds the server value) |
| Deleted | M4, M12, M22, M24, M27 | The item as it was locally (or as uploaded), with its subtasks | **Restore with my changes** (or **Restore as a one-off task** for M12): a `restore` op from the snapshot (M33); for a series removed by a replace together with occurrences created or edited here ([orphaned occurrences](#outbox-replay)), **Restore as one-off tasks**: captured creates of the occurrences with the same IDs and the series link cleared; **Discard**: closes the entry |
| Series | M13, rejected Complete all | The operation that did not apply | **Apply again**: reopens the editor (or the completion choice) prefilled from the stored intent; **Discard** |
| Copy | M28 | The detached one-off task | **Delete this copy**: a captured delete; **Keep**: closes the entry |
| Ended | M14 | The task beyond the series end | **Keep as a one-off task**: a captured detach, after which the waiting create is pushed again as a one-off task; **Discard**: deletes the row locally and drops the waiting create |
| Invalid | Rejected `invalid` | The change the server refused | **Discard** |
| Invariant | M34 | The device's whole intended change, the current values and the rule it would break (for example "A planned time needs a planned day") | **Keep mine**: re-applies the whole intent through the domain functions; if that is invalid, the editor opens prefilled; **Keep other**: closes the entry |

Notices (M5, M15, M16, M17, M18, M26, M29, and the replace notices of the [account replace journal](#account-replace-journal)) are stored entries of kind notice with **Dismiss** and at most one action (Delete again, Recreate, Delete duplicate, Complete again, Reopen). They are not counted as conflicts. Every action is an ordinary local write through an epoch-checked write helper with origin `user`, so it syncs like any other change.

## 11. Dayflow-specific rules

### Recurring generation

P-77.

- **Currently** each device generates occurrences locally (`prepareOccurrences`, and the reminder check through today + 14 days for series with a reminder template) with random IDs, and `task_series.generated_through` is a high-water mark: dates up to it are never generated again, so a deleted occurrence does not return on that device ([DATA_MODEL](DATA_MODEL.md#task-series)). The value never decreases (`TaskRepository.kt:352-366`).
- **Account-wide invariant.** From schema 16, `generated_through` syncs and merges by `max`, and the local rule becomes the account's rule: an occurrence absent at or before its series' `generated_through` was deleted.
- **Deterministic IDs.** New generated rows and their checklist copies use the UUIDv5 names of [§3](#3-identifiers-and-ownership). Two devices generating the same date create the same row (M7), and the server's (series, date) unique key covers legacy random IDs and adopted rows (M28).
- **Origins.** Generation runs with origin `generated`; its inserts set `generated_untouched`, and the `generated_through` advance is captured in the same transaction.
- **Local tombstones and pending deletes.** Local generation skips an ID that has a local `deleted` tombstone, and an ID that has a pending delete entry in the outbox. A delete of a deterministic occurrence is therefore never followed by a create of the same ID in the outbox, and a replayed delete of an occurrence whose date a restore uncovered (the restored `generated_through` lies before it) does not recreate the occurrence locally ([Account replace journal](#account-replace-journal)).
- **Server.** The server never generates; it applies the [create evaluation order](#9-deletion-and-tombstones).

Worked examples (the review scenarios of plan revision 002):

1. **An occurrence deleted 8 months ago, past retention.** Device A deletes the untouched occurrence of series S on 3 March; the push stores a `deleted` tombstone, and the account's `generated_through` for S is already at or past 3 March, because A generated that date. Device B, offline since February with S generated through 28 February, returns in November. Its cursor is below `pruned_through`, so its first request gets `resetRequired` and it bootstraps with replay: the snapshot sets S's `generated_through` to the account's value, so B never generates 3 March. If B had generated 3 March offline and left it untouched, the replay skips that create ([Outbox replay](#outbox-replay)), and step 2 would reject it anyway (`already_generated`). If B's user had edited that occurrence offline, the create is touched: steps 2 and 3 cannot stop it (the tombstone is pruned), so it is re-created (M32). That is the user's own change, documented; within retention it is an M4 entry instead.
2. **An older backup restored, then regenerated.** A signed-in restore of a backup whose S is generated through 10 January replaces the account ([Account replace journal](#account-replace-journal)): rows absent from the backup get `replaced` tombstones, S's `generated_through` is set to 10 January (a replace sets it; it does not merge) and the data generation increments. Every device resets and adopts 10 January. When a device next generates 11 January onward, the UUIDv5 creates meet a `replaced` tombstone at step 3, which does not reject; they are within the series, so step 4 passes, and step 5 creates them and clears the tombstone. Occurrences after the restored `generated_through` therefore come back, with the same IDs on every device (AC-SY10).
3. **A batch cut at a transaction boundary.** A generation transaction inserts the occurrences of 11 to 24 January and advances S's `generated_through` from 10 to 24 January; all of its entries share one `tx_seq`. The batch builder never cuts inside a transaction, so the creates and the advance travel in one batch and one server revision, and the server evaluates the creates against 10 January (the value stored before the batch): they are created. If the advance could travel ahead of its creates, step 2 would answer `already_generated` to the device's own rows and they would be missing on every device; the batch rule makes that impossible. A longer horizon is generated in several such transactions of at most 400 entries each ([§5 rule 2](#coalescing-and-batches)): each later step's creates lie after the `generated_through` stored by the earlier step, so they are created whether the steps travel in one batch or in several.
4. **An occurrence generated and deleted before it was ever pushed.** Device B generates and pushes the 15 January occurrence O of series S. Device A, still behind, generates the same O (the same UUIDv5 ID) and its user deletes it before A pushes. A's create and delete are not cancelled ([Coalescing and batches](#coalescing-and-batches)). The create belongs to the generation transaction and the delete is a delete group, so the batch is cut before the delete: A sends O's create first. If A pulls B's O first, the pending delete keeps the pulled row from being written ([Staged apply](#staged-apply)). At the push, O is live on the server, so the create is a `noop`; because O has a pending delete, A does not write the returned row and does not give its revision to the delete. The delete then follows with `baseRevision: null` and `base` = its `OLD` image (the generation values of S on 15 January, since the user did not edit O). O still equals `base`, so the delete applies and stores a `deleted` tombstone; every device removes O at its next pull, and O never reappears on A. Had B's user edited O first, the delete would be rejected `changed` and O returned to A with a notice (M5). Had nobody pushed O yet, A's create would be applied and the delete would follow with the returned revision; either way the account ends with a `deleted` tombstone, and a later create of O from any device meets step 3.

### Series operations

P-80. Series operations are multi-row transactions that must apply together or not at all (invariant I-1 of [DATA_MODEL](DATA_MODEL.md#task-series)). They are pushed as explicit groups: the transaction's context carries a `group_id` and an `intent` (JSON with the type, the draft, the scope and the occurrence), and every entry of the transaction belongs to the group.

- **Grouped intents:** create with repeat; "This and following" split (with adoption and the same-date goal carry-over, D-114); stop; delete following; re-enable a repeat; category delete with replacement ([Categories](#categories)); goal delete ([Goals](#goals)); completion transactions that write a task and its items, Complete all included ([Completion](#completion)); the delete groups of a task, a series or a list with their children ([§9](#9-deletion-and-tombstones)); and, from P-95, a content save that switches the mode, a subtask conversion and a list-item scheduling ([Invariant catalog](#invariant-catalog)).
- A push batch is cut at local transaction boundaries and is applied as one server commit revision; only explicit groups are all-or-nothing.
- **Server.** A group is applied all-or-nothing in its own savepoint. It is rejected when any member conflicts (`group_conflict`; a delete group is rejected `changed` instead, M5) or, for series intents, when any series piece of the same `chain_id` has a revision newer than the group's `chainRevision` (the highest revision of the chain the device knew) (`chain_changed`). Intent-specific rules relax only members whose purpose is already met: a reassignment away from a deleted category or goal whose server value no longer points at it is a `noop`.
- **Losing device.** A rejected series group's response includes the server's current chain (every series piece of the chain and its task rows). The device writes it in one transaction (origin `remote`), removes the rows that only the rejected group created, moves later pending entries for those rows into the same conflict entry, and shows Apply again (M13). Because pulls are staged and applied at once, a partial group is never visible locally (AC-SY14).
- A device whose cursor is past the horizon resets before it may push, so replaying an expired group can never produce a false `chain_changed`.
- **Group kinds as implemented (V3-07).** `intent.kind` is closed and equals the planner's group kind: `edit`, `content`, `convert`, `schedule`, `completion`, `series` and `delete`; `intent.type` (for example `series_split`) is an open string of at most 64 characters that the server never reads. A `delete` group, including the delete of a whole series, is a delete group: a member that cannot apply, or a live child it does not delete, answers `changed` with `current`, never `chain_changed`; a whole-series delete also covers the series' live occurrences ([§9](#9-deletion-and-tombstones), D-178). A `series` group, including "delete following", checks `chainRevision` (missing or null counts as 0, approved as D-176) against the highest revision of each chain its members name as it was before the batch, so two series groups on one chain in one batch both apply; otherwise a member conflict answers `group_conflict`. `convert` needs `intent.sourceTaskId`. In a `schedule` group, a list item's link unit that conflicts because the stored link names another live task passes to the domain, which answers `adjusted`/`link_taken` (M17). `edit`, `content` and `completion` are plain all-or-nothing groups. These classifications are implementation choices open to owner review.

- **Stop and "This and following" after a remote generation** (M10, checked in V3-07 F002). These are `series` groups; D-178 does not change them. An occurrence that another device generates after the position is handled in both orders. **The other device pushes first:** its generation transaction carries the creates and the `generated_through` advance together; the `max` merge writes the series piece, so the chain's revision rises, this device's group fails the chain check with `chain_changed` and returns the chain, and the device adopts it (M13). Integration test "F002 B: a stop that was read before a remote generation is chain_changed and returns the chain" (plan fixture `series-stop-after-remote-generation`). **This device pushes first:** the series ends; the other device's occurrence creates after the end that are not completed are rejected `series_ended` by create step 4 ([§9](#9-deletion-and-tombstones)): untouched ones are deleted silently, touched ones become an Ended entry (M14), and completed ones are applied as history. Integration test "F002 B: after a stop, an untouched generated create past the end is series_ended and a completed one is applied" (`series-remote-generation-after-stop`). **Residual (M32):** a touched generated create dated on or before the stored `generated_through` can come back without a series revision change only when its `deleted` tombstone is past retention, the documented past-retention class ([Recurring generation](#recurring-generation)).

### Ordering

P-78. This changes how delivered v2 reorders are stored; the visible behavior is unchanged.

- **Currently** `categories`, `list_items`, `task_checklist_items` and `series_checklist_items` hold a contiguous `position` (0..n−1), and one move or delete renumbers every following row.
- **Schema 15 (V3-11)** replaces `position` with `sort_key` on those four tables and removes `position` by a table rebuild ([DATA_MODEL](DATA_MODEL.md#schema-15-ordering)). Reads order by (`sort_key`, `id`). Keys are therefore never stale and there is no dual write.
- **Keys** are fractional keys over the alphabet `0-9A-Za-z`, compared as plain ASCII strings. A move or an insert writes one key strictly between its neighbors' keys (or before the first, or after the last); a delete writes nothing else. Keys are not rebalanced in v3.
- **Concurrency.** Moves of different rows converge on both devices (M9); two inserts at the same slot may produce equal keys and order by ID (M11); the same row moved on two devices is a `sort_key` conflict (M3, AC-SY13).
- **Server (V3-06).** PostgreSQL compares both `sort_key` and its ID tie-breaker under `COLLATE "C"`. The TypeScript tests and PostgreSQL exercise the same [ordering vectors](../packages/contracts/conformance/ordering.json). Kotlin execution belongs to V3-11 (AC-BE9).
- **Encoding.** A persisted key is nonempty and cannot end in `0`, the minimum digit. Otherwise there could be no midpoint between `A` and `A0`. Treat a missing low digit as 0 and an open high bound as 62. Copy equal digits. For adjacent digits copy the lower one and open the high bound. At the first larger gap emit the floor of the mean and stop. A null neighbor is an open end. Equal neighbors have no strict interior, so concurrent ties retain ID order. The helper rejects equal or reversed bounds.
- **Backup.** Format 3 is unchanged: export writes ranks as `position`, and restore derives keys ([BACKUP_FORMAT](BACKUP_FORMAT.md#accounts-and-synchronization-v3-planned)).

### Categories

P-81.

- **Seeding is not a user change.** Currently the six defaults are seeded only with a new database (and by the 11 to 12 migration), never at ordinary start-up (`CategorySeed.kt`), so a deleted default stays deleted. Seeding writes with origin `seed` and is never captured. A new account gets its categories from the first device that writes to it: an `initial` upload includes that device's categories, seeds and all; a fresh device whose bootstrap finds the account empty keeps its six seed categories and pushes them ([§14](#14-existing-data-migration-protocol) step 2).
- **A fresh device never overwrites the account.** A bootstrap replaces the local categories with the account's, unless the account is empty (below) (AC-SY11). Fixed seed IDs are safe because the server key is (`account_id`, `id`).
- **Empty account.** When the snapshot shows an empty account, the fresh-device bootstrap keeps the local seed categories and enqueues their creates with `base` = the seed values, so the first push creates them. A second fresh device racing the first enqueues the same creates; create step 1 merges them, as a `noop` when the values are equal ([§9](#9-deletion-and-tombstones), M7).
- **Delete with replacement** is a group: the category's tombstone carries `replaced_by`, and the moved references travel in the same group (on the wire the delete carries `values: {"replaced_by": "<id>"}`, V3-07). In the same revision the server also rewrites every remaining `tasks.category_id` and `task_series.category_id` that points at the deleted category to the end of its replacement chain, as a goal delete clears links ([Goals](#goals)); devices whose rows moved get a notice at the apply ([Staged apply](#staged-apply)). A later write that references a deleted category is rewritten the same way and returned as `adjusted` (`category_replaced`) with a notice; a chain that ends at nothing (an account replace tombstones categories with reason `replaced` and no `replaced_by`) ends at the **fallback category**, the account's first category by (`sort_key`, `id`), which exists because the last-category guard keeps at least one (C6). The server therefore never stores a dangling category reference, and a device rewrites a pending one the same way in the [outbox replay](#outbox-replay) and the [staged apply](#staged-apply), because a manual export refuses a dangling category link (`BackupController.kt:110-114`, `BackupValidation.kt:104-105`, `:131-132`). "Unknown category" (D-103) stays a read-time tolerance only (M15, AC-SY15).
- **Adjustment notices** (D-180, a future Android requirement). Each adjustment names the column the server rewrote and its final value (`field` and `value`). The deleting device suppresses the individual notice of a `category_replaced` adjustment whose `value` equals the `replaced_by` its own delete named, because that is the reassignment the user asked for; it may show one aggregate summary instead. A `category_replaced` with any other `value` comes from a concurrent change (for example the replacement itself deleted elsewhere), stays distinguishable and gets its own notice, as do the other adjustment codes. No Android UI is built before V3-16.
- **Rename vs delete:** the delete wins; the notice offers Recreate.
- **Names.** The server tries suffixes from (2) upward, shortening the stem as needed to fit 40 Unicode code points. A create with a taken `name_key` is stored by the server as the next free "Name (n)" with a notice (M8). A pulled category whose `name_key` matches a pending local category renames the local one to the next free "Name (n)" as a captured change (M29). A merge-upload never matches by name: the same ID is the same row, and a different ID with the same `name_key` becomes "Name (n)" (M24).
- **Last-category guard.** The server refuses a delete that would leave the account without a category, as the app does.
- **Collapsed state** stays device-local, keyed by category ID (M21).

### Goals

- Progress is derived and never sent: a `linked_tasks` goal counts its linked completed tasks, which sync as task rows, and a numeric goal's `current_hundredths` is a plain column (M3) (AC-SY16).
- `kind`, `target_hundredths` and `unit` form the `measure` [merge unit](#merge-units) (a linked-tasks target must be whole, G1), so a kind change on one device and a target change on another conflict as one value (M3) instead of combining into an invalid goal; `current_hundredths` and `name` merge on their own.
- **Goal delete** is a group: the device's link clears and the goal's delete. The server also clears any remaining `tasks.goal_id` pointing at the goal (stamped with the same revision), and a device's clear of a link that already points elsewhere is a `noop`. A later link to the deleted goal is cleared (`adjusted`, `goal_deleted`) with a notice (M16).
- The same-date carry-over of a split (D-114) is part of the split's group and is written with origin `user`.

### List links

- `list_items.linked_task_id` is a soft reference, as today: a link to a task that no longer exists reads as unlinked ([DATA_MODEL](DATA_MODEL.md#lists-schema-v5)), so a task deleted on another device leaves a harmless dangling link.
- Scheduling an item is one group: the new task's create and the item's `link` update (P-95, `ListRepository.kt:258-289`), so neither applies without the other. Scheduling an item on two devices creates two tasks and two link updates. The server keeps the first link and answers the second with `adjusted` (`link_taken`): that device's task is kept, unlinked, with a notice offering Delete duplicate. Nothing is deleted automatically (M17, AC-SY17). The server's UNIQUE (`account_id`, `linked_task_id`) also stops two items from linking one task.
- Task deletion unlinks its items in the same transaction (D-46); the unlink updates (`linked_task_id`, `checked_at`) are captured like any other change.

### Completion

- `completed_at` is the completion history (there is no completion log), and `reopened_at` and the items' `checked_at` and `checked_by_completion` follow the rules of D-53 as revised by D-91.
- A transaction that writes a task's completion together with its items (Complete all, ticking the last item, a reopen that unticks flagged items, an untick that reopens) is pushed as a completion group, so the task and its items stay consistent (AC-SY18). A completion that writes only the task (Keep subtasks open) is an ordinary update.
- Complete/complete is the same intent: the server's instant is kept (M18). Complete/reopen keeps the server's state and rejects the device's group; the notice offers the opposite one-tap action. Tick/tick is a `noop`; tick/untick is an M3 entry (M19).

### Reminders and time zones

P-82.

- `tasks.reminder_at` (wall-clock `yyyy-MM-ddTHH:mm`) and the series template (`reminder_offset_days`, `reminder_time`) sync as task data; conflicting edits are M3 entries (M20).
- Each device schedules its own alarms in its own current time zone, as today. The scheduled and delivered records stay device-local.
- Pulled changes reach `ReminderReconciler` through its existing candidate observation (a committed apply invalidates Room's observers), so a reminder changed elsewhere is rescheduled and completing a task on one device cancels its notification on the others after they sync (AC-SY19). A bootstrap or replace is a data change like a restore: this device's delivered record is kept, so a value already delivered here does not fire again.
- The same reminder fires on every device of the account; cross-device de-duplication is excluded from v3 ([V3_SPEC](V3_SPEC.md#3-exclusions)). Devices in different zones fire at the same local time, which are different instants.

### Preferences and drafts

**Preferences.** Show completed and the collapsed categories are device-local presentation state and never conflict (M21).

**Editor drafts and baselines (P-79).** The recoverable editor draft stays device-local (D-66). Without a baseline, an editor opened before a pulled change would save every field and silently undo the other device's change: currently `TaskDao.updateDetails` rewrites all detail columns, and the checklist save deletes item IDs missing from the editor. P-79 changes how saves are written. It revises how D-20 writes (V3-13, owner approval required); the visible editor behavior is unchanged when nothing changed elsewhere.

- **Baseline.** Every multi-field editor (task editor, goal form, category Edit, list rename, list-item edit) keeps the stored values it opened with. The task editor's baseline is persisted in the device-local `editor_draft_baseline` (the field values and the checklist item set as JSON text built in Kotlin, outside the backup), so it survives process death with the draft. The other editors keep it in memory.
- **Field-only saves, per unit (P-95).** A save writes only the [merge units](#merge-units) the user changed from the baseline, still as one atomic write; a unit is written whole (changing the planned time writes the whole `schedule` unit). D-17 stands: a save that changes nothing writes nothing.
- **Checklist.** The item diff is computed against the baseline item set: only baseline items the user removed are deleted, so items added elsewhere survive the save.
- **Both sides changed.** If a merge unit changed in the editor and, since the baseline, in the stored row, and the two unit values differ, the editor asks per unit before writing ("Keep mine" or "Use the other device's"), showing the unit as one value (for example "Planned day and time"). Units changed only elsewhere keep the stored value. Before writing, the combined result is validated with the same domain rules as any save, so a choice that would produce an invalid combination (T1, T2) keeps the editor open with the rule's message (M23, AC-SY12).
- **Deleted target.** A draft whose target task was deleted on another device is kept, and the editor offers "Save as a new task" or Discard. Currently such a draft is dropped on restore; that rule changes.
- **Restored drafts.** A draft restored from a backup has no baseline; the current stored row is used as its baseline.

### Data epoch

The existing data epoch (D-147, `DataEpoch.kt`) keeps a write that carries pre-replace state from overwriting replaced data. Synchronization adds writes on both sides of it:

| Operation | Epoch |
| --- | --- |
| Applying push results; the staged pull apply; detach and rename inside an apply | Checked: the sync run tags its writes with the epoch read at run start. A replace during the run makes them throw `DataSupersededException`, nothing is applied, and the run starts again |
| Conflict resolution actions; binding writes; logout's confirmation path | Checked: launched by ViewModels through `launchWrite` with their view epoch, as today |
| Staging and journal writes (device-local tables) | Checked with the run's epoch |
| Occurrence generation | Untagged, as today; it still writes a `generated` context row |
| Bootstrap, full resynchronization, the local phase of an account replace, the logout wipe, a signed-out restore | **Advance** the epoch right after their commit while holding the writer connection, exactly like `replaceAll`. ViewModels reset their transient state as after a restore (AC-SY21) |
| The network phases of an account replace (`uploading`, `committing`) | No advance: planner writes, generation and reminders continue under the current epoch and are captured above the outbox cutoff ([Account replace journal](#account-replace-journal), AC-MG15) |
| A write that reaches the database after the local phase of an account replace advanced the epoch | Refused by `requireCurrent()` as today, but reported: the user sees a notice that a change made while the restore finished was not saved (AC-MG16). The local phase drains in-flight writes first, so only a write launched before `Restoring` that could not drain is refused |

`WriteHelperGateTest` covers the new write helpers, for both the epoch check and the context write.

### Backup and restore

P-85. The backup format stays 3, and export is unchanged: a local snapshot with no credentials and no sync metadata. A restore while signed out stays the v2 local replace (origin `replace`). A restore while signed in replaces the account's data on every device through the [account replace journal](#account-replace-journal) (P-93): changes the user makes after confirming it are kept and replayed onto the restored data. The file-level rules are in [BACKUP_FORMAT](BACKUP_FORMAT.md#accounts-and-synchronization-v3-planned).

## 12. Bootstrap and full resynchronization

P-83. A bootstrap (first sign-in on a fresh install, "Use account data", after a merge-upload) and a full resynchronization (409 `resetRequired`, an app update that raises the protocol version) run the same steps:

1. **Snapshot.** `GET /v1/sync/snapshot?after=task:9f…&limit=500` returns the current rows with their per-row revisions, keyset-paged by (`entity`, `id`), plus the tombstones within the horizon. The first page returns `startRevision` (the account's `last_revision` when it was read) and `dataGeneration`.

   ```json
   {"accountId":"…","dataGeneration":3,"startRevision":1410,"rows":[{"entity":"task","id":"…","revision":1250,"values":{…}}],
    "tombstones":[{"entity":"task","id":"…","revision":1251,"reason":"deleted"}],
    "next":"task:a7…","hasMore":true}
   ```

2. **Catch-up pull** from `startRevision` until `hasMore` is false or `upTo` is reached ([§7](#7-pull)). Rows that changed while the snapshot was paged arrive again at their newer revision; staging keeps the newest state.
3. **Staging.** Everything goes into `sync_stage_rows`. Local writes and generation continue meanwhile and are captured, because capture is already on: a full resynchronization runs while `bound`, and every first bootstrap starts with the transaction that sets `migrating` and turns capture on ([§14](#14-existing-data-migration-protocol)). The replay covers these writes. If the data generation changes during staging, staging restarts.
4. **One local transaction** (origin `replace`, epoch-checked) replaces the synced tables from staging and replays the outbox ([Outbox replay](#outbox-replay)), sets `sync_row_state`, the cursor and the data generation, clears staging and advances the epoch; for a first bootstrap it also sets `bound`. Device-local tables (drafts, preferences, collapsed categories, trip tables) are untouched. Exception: when the snapshot shows an empty account (no rows) on a fresh-device bootstrap, the local seed categories are kept instead of being replaced, and the same transaction enqueues their creates with `base` = the seed values, folding into them any update entries captured for those rows ([Categories](#categories)).

A crash before step 4 commits leaves the previous data and the outbox intact, and the run resumes from staging; a crash after it is a completed bootstrap.

### Outbox replay

Inside the step 4 transaction:

- **Before the synced tables are replaced:**
  - read the rows of pending creates and their children from the current tables (local state only: these values restore the local rows; the wire keeps using the [row images](#row-images) and entries);
  - snapshot every row with pending updates and no pending create that staging deletes or lacks into `sync_conflicts` (M22, M27), one entry per row and its children ([One entry per change](#6-push)), and drop those pending entries, so the push sends nothing for them and no `deleted` or `not_found` rejection adds a second entry. A row whose pending entries end in a local delete is not snapshotted; its delete is handled below;
  - **orphaned creates:** a pending create of a child row that still exists locally (a checklist item, a series item or a list item) whose parent (the task, series or list) staging lacks, and that this replay does not re-insert as a pending create itself, is not inserted. The parent and its pending children are snapshotted from the current tables into **one** Deleted entry for the parent (or into the parent's entry from the step above), and the children's entries are dropped with their images (one entry per change). This covers a subtask added after a restore's outbox cutoff to a task the backup lacks (M35), and a subtask added offline to a task another device's restore removed (M22).
  - **orphaned occurrences:** a pending task create whose `series_id` names a series that staging lacks, and that this replay does not re-insert as a pending create itself, is not inserted. The series row (from the current tables) and those occurrences, with their checklist items, are snapshotted into **one** Deleted entry for the series; a row of the first step whose series staging lacks joins that entry instead of opening its own. The entry's **Restore as one-off tasks** re-creates the occurrences as one-off tasks (same IDs, `series_id` and `occurrence_date` cleared), as M12 does; the series itself is not restored. The occurrences' entries are dropped with their images, and untouched generated ones are dropped silently as derived data. This covers an occurrence the user edited after a restore's outbox cutoff under a series the backup lacks (M35), and one generated and edited offline on another device (M22). Catalog rule T7 keeps such a row out of the account ([Invariant catalog](#invariant-catalog)).
- **After the staged rows are inserted:**
  - re-insert the pending creates, except untouched generated creates dated on or before the staged series' `generated_through` (derived data the account already treats as deleted, M25) and the orphaned creates above. A skipped create's entry is dropped together with its image (an image never outlives its entry, [Row images](#row-images));
  - apply the `to` of pending update columns where the row exists (`generated_through` by `max`);
  - **references that would dangle:** a task or series whose `category_id` names a category that does not exist after the replay is rewritten to the end of that category's replacement chain, or, when the chain ends at nothing (an account replace tombstones categories with reason `replaced` and no `replaced_by`), to the **fallback category**: the account's first category by (`sort_key`, `id`), which exists by C6. A task's goal link to a goal that does not exist is cleared (as M16), and a collapsed-category row of a missing category is removed. Such references come only from pending entries, because staged rows never dangle, so the rewrite is local: the entries keep their values, and the server's `adjusted` answer (`category_replaced` or `goal_deleted`, with its notice, M15, M16) returns the same rewrite. This keeps the database exportable: the export self-check (`BackupController.kt:110-114`) refuses dangling task → category, series → category, task → goal and collapsed row → category links (`BackupValidation.kt:90-91`, `:104-105`, `:107-108`, `:131-132`);
  - apply pending deletes. A pending delete stays in the outbox and is pushed with the base fixed at its capture ([delete base](#coalescing-and-batches)). A pending delete of a row that staging lacks and whose create is not pending is dropped silently, with its image: both sides removed the row (M6). A pending delete of a [deterministic ID](#3-identifiers-and-ownership) is kept instead, also silently, even when its create was skipped above or the account never had the row: it is pushed (with `baseRevision: null` and `base` = its `OLD` image when it has no base revision), so the account records the delete (M6) and generation skips the ID ([Recurring generation](#recurring-generation)).
- Outbox entries that are not dropped above, and their row images, are kept unchanged: entries keep their original `from` values and delete bases, so the next push detects conflicts as usual, and creates are still sent from their images, now with `base` ([rule 9](#coalescing-and-batches)): a create whose first push was applied before the reset is merged from `base` instead of answered `noop` (M7). `generated_untouched` is preserved for replayed creates.
- Frozen batches are released and rebuilt with new batch IDs ([Coalescing and batches](#coalescing-and-batches)); a released create keeps the values it was last frozen with as its `base`.
- The local phase of an account replace runs the same replay with the [outbox cutoff](#account-replace-journal): entries at or below `cutoff_tx_seq` are dropped instead of replayed, and the entries above it are replayed with the exceptions listed there (M35).

## 13. Scheduling and status

P-84. Synchronization runs only while `binding_state` is `bound` (and the upload and replace steps of [§14](#14-existing-data-migration-protocol) while `migrating` or journaled).

- **Engine.** The protocol, merge and replay logic is shared Kotlin in `commonMain`; the scheduler is an interface implemented in `androidApp` (the WorkManager worker lives in the `dev` source set until the gate, P-87, [ARCHITECTURE](ARCHITECTURE.md#android-sync-and-accounts)).
- **WorkManager 2.12:** a `CoroutineWorker` as unique work with a network constraint; a periodic run every hour; a one-time run 10 s after local writes (debounced); a run when the app starts or returns to the foreground; and **Sync now**.
- **Mutex.** One process-wide sync mutex: only one run at a time, and an account replace holds it for its whole journal.
- **A run:** resume a replace journal if one exists (no push or pull runs while one exists); push the pending batches one at a time, each built only after the previous one is acknowledged ([Coalescing and batches](#coalescing-and-batches)); pull to `upTo` and apply; push once more if the apply or the user produced new entries; start the next run at once when the final pull page reported `lastRevision > upTo` ([§7](#7-pull)).
- **Backoff** as in [§8](#8-idempotency-and-retries): exponential from 30 s to a 1 h cap, with jitter; `Retry-After` honored.

Status values, shown on the Profile account card with the number of open conflicts ([V3_SPEC](V3_SPEC.md#5-offline-planning-and-synchronization)):

| Status | Meaning |
| --- | --- |
| `NotSignedIn` | No binding |
| `Synced(at)` | Nothing pending; `at` is the device time of the last successful run, for display only |
| `Pending(n)` | `n` captured changes not yet acknowledged |
| `Syncing` | A run is in progress |
| `Offline(n)` | No connection or a retry is waiting; `n` changes pending |
| `AuthRequired` | Session revoked or expired; planning continues, sync paused |
| `UpgradeRequired` | The server no longer supports this app version |
| `Error` | An unexpected failure; retried with backoff |
| `ResetRequired` | A full resynchronization is running or waiting |

## 14. Existing data migration protocol

P-86. How a device that already holds v2 data (Room schema 14, backup format 3, upgraded in place to schemas 15 and 16) joins an account. The flows and copy are in [V3_SPEC](V3_SPEC.md#6-existing-data-migration).

**Binding states (O-1).**

| State | Meaning | Capture | Next |
| --- | --- | --- | --- |
| `none` | Not bound; the device may be signed in to a verified account but has not committed an upload or bootstrap | Off | `migrating` (the snapshot transaction, or the first transaction of a fresh-install bootstrap) |
| `migrating` | An upload or bootstrap is in progress (after the snapshot transaction, or after a fresh-install bootstrap's first transaction) | On | `bound` on commit; `none` on cancel |
| `bound` | Signed in and synchronized; the only state that counts as signed in | On | `none` on logout or OS-restore detection |

**Steps.**

1. **Verified account.** The account must be verified before anything is bound ([AUTHENTICATION](AUTHENTICATION.md#verification-before-binding)).
2. **Fresh-install predicate.** The device "has user data" when any synced table holds a row other than the unmodified seed categories (all six seed rows present with their seeded name, icon, color and order, and no other category). A device without user data bootstraps directly ([§12](#12-bootstrap-and-full-resynchronization)) with no ownership prompt and no choice. Its first transaction sets `migrating` and turns capture on, so every write made during the bootstrap is captured; the bootstrap transaction sets `bound` when it commits (AC-MG11). When the snapshot shows an empty account, the bootstrap keeps the local seed categories and enqueues their creates with `base` = the seed values, so the first push creates them; a second fresh device racing the first is merged by create step 1, as a `noop` when the values are equal ([Categories](#categories)).
3. **Ownership confirmation.** Otherwise the user confirms "Upload this device's data to <email>?" with the counts (AC-MG5). If the account already holds data, the user chooses **Use account data on this device** or **Add this device's data** (AC-MG3).
4. **Snapshot transaction** ([Upload snapshot](#upload-snapshot)) writes the automatic backup and the upload snapshot, sets `migrating` and turns capture on.
5. **Export before upload.** The upload starts only after the automatic backup is exported outside the app through the save picker, or after the user skips past the warning "You won't be able to roll back to the previous version" (AC-MG6).
6. **By choice:**
   - **Empty account:** upload the snapshot with mode `initial`. If the account is no longer empty when the commit arrives (for example, a fresh device pushed its seed categories while this device was exporting), the commit is refused with `account_not_empty` ([Upload snapshot](#upload-snapshot)). The device keeps its snapshot file and its outbox and returns to the step 3 choice: **Use account data on this device**, or **Add this device's data**, which reuses the same snapshot file for a `merge` upload.
   - **Add this device's data:** upload with mode `merge` (M24). Each uploaded row goes through the [create evaluation order](#9-deletion-and-tombstones), against the account as stored before the commit: the same ID is the same row (server values kept, differences returned as conflicts; the fixed seed IDs match this way); an ID with a `deleted` tombstone is not created and comes back as a Deleted conflict entry holding the uploaded row, with its children; untouched generated rows dated on or before the stored `generated_through` are dropped; legacy rows count as touched, so they are never dropped this way; a different ID with a taken `name_key` becomes "Name (n)"; a (series, date) collision detaches the uploaded row; and nothing is matched by name. The device stores the returned conflicts, then bootstraps with replay.
   - **Use account data:** no upload; the device bootstraps with replay. Local rows are replaced and kept only in the automatic and exported backups; rows the account lacks that were edited during the bootstrap are snapshotted into one conflict entry each by the replay, and their pending entries are dropped, so the push never meets `not_found` for them ([Outbox replay](#outbox-replay)).
7. **Commit.** The commit returns the commit revision. For an initial upload it seeds `sync_row_state.known_revision` for every uploaded row and becomes the cursor, in one local transaction that sets `bound` and deletes the snapshot file. Edits made during the upload are already in the outbox and are pushed after the commit (AC-MG13).
8. **Cancel** before the commit runs one local transaction: binding back to `none`, capture off, outbox cleared, files deleted. Local planner data is never touched.
9. **Rollback.** A v2 build cannot open a schema 15 or later database. The rollback route is: uninstall, install the v2 build, restore the exported format 3 file (v2 reads formats 1 to 3). It is rehearsed once before the gate (AC-MG12).

**Operating-system restore (P-90, synchronization part).** Android Auto Backup and device transfer are excluded for the database, the automatic backup, the snapshot file, the restore payload directory and credentials (dev from V3-14, everyday at V3-19; [V3_SPEC](V3_SPEC.md#8-development-safety-and-activation)). If a database is nevertheless found bound while the installation ID in `noBackupFilesDir` is missing or differs from the copy in `sync_state`, it was restored by the operating system onto another installation. Sync is disabled at once. One local transaction (origin `replace`) resets the device-local sync metadata (binding `none`, capture off, cursor, row state, outbox, tombstones, staging) without touching planner data, and the user goes through this migration again; a merge-upload then carries every local row, so changes the original device had not pushed are kept. Each of those rows goes through the create evaluation order (step 6): a row deleted in the account since the restored copy was made comes back only as a Deleted conflict entry, never silently, and untouched generated rows already covered by the account's `generated_through` are dropped.

### Upload snapshot

- **One write transaction** reads the synced tables and, from that same read, writes two app-private files: the automatic format 3 backup and the upload snapshot (the synced rows in wire format, with their real `sort_key` values, in dependency order). The same transaction sets `binding_state = migrating`, records the upload mode and turns capture on. Both files therefore describe exactly the state from which capture starts: every later edit is in the outbox, and nothing falls between the snapshot and the outbox (AC-MG2).
- **Upload session.** `POST /v1/migration/uploads {"mode":"initial"|"merge"|"replace","restoreId"?}` returns an upload ID (stored in `sync_state`); `PUT /v1/migration/uploads/{id}/chunks/{n}` sends the file in chunks (idempotent per index); `POST /v1/migration/uploads/{id}/commit` commits; `POST /v1/migration/uploads/{id}/abort` ends a session that has not committed. The abort is idempotent and answers `aborted` (the session can never commit afterwards, and a later commit is refused with `aborted`) or `already_committed` with the stored commit result (P-93, [Account replace journal](#account-replace-journal)). Opening a session for a restore ID supersedes any uncommitted session with that restore ID: the server discards the superseded session's parts, it can never commit, and a chunk or commit for it is refused with the existing `aborted` code (no new code is needed, because `aborted` already means "this session can never commit"). A restore ID whose commit succeeded keeps returning its stored commit result, and a new session never supersedes it. The upload reads only the snapshot file (or, for a replace, the `upload` file of the [restore payload](#restore-payload)), never the live tables. A `replace` upload accepts only the synced sections; device-local sections are never uploaded.
- **Commit** validates hard references like the backup validation, takes the account lock, writes every row in one server transaction and returns `{revision, rowRevisions | revision, conflicts[], dataGeneration}`. It is idempotent: a repeated commit returns the stored result (AC-MG4). An `initial` commit is refused with `account_not_empty`, and writes nothing, when the account holds any row that this upload session did not write ([§14](#14-existing-data-migration-protocol) step 6).
- **Interruption.** On restart in `migrating`, the device resumes the session from the snapshot file; staged chunks expire after 7 days, after which a new session uploads the same file.

### Account replace journal

P-85, P-93. A restore while signed in replaces all Dayflow data in the account on every device. It needs a connection to start, and it keeps every change the user makes after confirming it (F001 of the external review of the plan; AC-MG8, AC-MG14 to AC-MG16). It finishes from its own private [restore payload](#restore-payload), never from the original file (follow-up F002; AC-MG17, AC-MG18).

**Chosen design: an outbox cutoff, not a write barrier.** Two designs were evaluated.

- *A persistent write barrier* would block planner writes from confirmation until the local phase ends. It was rejected: while the commit outcome is unknown and the device is offline the barrier could last indefinitely, which breaks the offline-first rule (D-165) and can lock the app; releasing it locally while the outcome is unknown would either leak pre-restore changes into the restored account or need a second reconciliation.
- *A transactional outbox cutoff* (chosen) records, in the confirmation transaction, the last local transaction the restore discards. Everything after it is captured as usual and replayed onto the restored data by the same replay a reset uses ([Outbox replay](#outbox-replay)). Nothing is blocked during the network phases, so no network state can lock the planner.

**Pre-cutoff and post-cutoff entries.** Entries with `tx_seq` ≤ `cutoff_tx_seq` are the pre-restore changes the user explicitly discarded by confirming; they are dropped only when the local phase commits. Entries with `tx_seq` > `cutoff_tx_seq` are post-confirmation changes: manual planner writes, editor saves, conflict actions and generation. They are replayed (M35), with these exceptions:

- **Generated entries.** Untouched generated creates and `generated_through` advances above the cutoff are derived data from the pre-restore series: they are dropped, and generation runs again against the restored series after the local phase. A generated row the user touched after the cutoff is replayed like any user change.
- **Rows the restore removed.** Updates of rows the staged restored data lacks become Deleted conflict entries (M22 semantics, one per row, never silent). A delete captured after the cutoff, of a row absent from the restored data, is dropped silently, as in M6 (both sides removed it); a delete of a deterministic ID is pushed instead, equally without an entry, so the account records it and generation does not recreate the row ([Outbox replay](#outbox-replay)).
- **Children created under a removed parent.** A pending create of a checklist item, series item or list item whose parent (the task, series or list) is absent from the restored data is not inserted. The parent and its pending children are snapshotted, from the current tables before the replace, into one Deleted entry for the parent, and the children's entries are dropped (one entry per change). A subtask added after confirming to a task the backup lacks therefore appears in that entry, never as an orphan and never lost silently. Likewise, a pending occurrence create whose series the restored data lacks (an occurrence the user edited after confirming) is not inserted: the series row and those occurrences become one Deleted entry for the series, whose **Restore as one-off tasks** re-creates them with the series link cleared, as M12 does ([orphaned occurrences](#outbox-replay), T7).
- **Deletes based on pre-restore revisions.** A post-cutoff delete keeps the base fixed at its capture ([delete base](#coalescing-and-batches)); the local phase moves it only here. A post-cutoff delete of a row the restore keeps is rebased when the restored row's captured values equal the delete's `OLD` [image](#row-images) (the user deleted exactly this content): its `baseRevision` becomes the restored row's revision, so no false M5 notice appears. When they differ, the delete keeps its old base and the push meets M5: the restored row stays and the user is told it was not deleted. Neither case loses data silently.
- **Updates** keep their `from` values; they merge by unit against the restored values like any other update (M1 to M3, M34).

**Steps and phases.**

1. **Before confirmation.** The device creates the **[restore payload](#restore-payload)**: it copies the chosen backup file byte for byte into a private directory, validates the copy under the restore rules ([BACKUP_FORMAT](BACKUP_FORMAT.md#restore)), derives the synced sections in wire format from it, and verifies both files by reading them back. The confirmation button is enabled only after that succeeds, and from then on nothing reads the original file or its URI. The confirmation says that this device's changes not yet synced are replaced, that changes made from now on are kept, and offers Export first.
2. **Confirmation transaction.** The device first acquires the sync mutex (waiting for a running sync run to finish), then runs one epoch-checked transaction through a write helper (context `user`; it writes only device-local tables) that writes `sync_replace_journal`: the restore ID (which names the payload directory), phase `uploading`, `cutoff_tx_seq` = the current `sync_state.last_tx_seq`, the SHA-256 digest and size of `payload` and of `upload`, and a fingerprint (a SHA-256 digest through the [digest seam](#3-identifiers-and-ownership)) of each device-local section that a restore writes and the app can change: the editor draft (with its items and removed items), the collapsed categories and the Show completed preference. **The sync mutex is held until the journal ends**, so no push or pull runs meanwhile.
3. **`uploading`.** An upload session with mode `replace` and the restore ID sends the payload's `upload` file (the synced sections only) in chunks, after verifying `upload` and `payload` against the journal at session start and at every resume; its upload ID is stored in the journal. Device-local sections are never uploaded. The planner, editor, generation and reminders stay fully usable, and every write is captured above the cutoff (AC-MG15).
4. **`committing`.** Immediately before the journal's phase is set to `committing`, the device verifies `payload` again (size and digest); a damaged `payload` there is the definitive local cancel of `uploading`, and the commit is never sent. The journal's phase is set to `committing` before the commit request is sent. Under the account lock the server writes the backup's rows, clears the `deleted` tombstones of the IDs the backup restores, tombstones every absent row with reason `replaced`, sets each series' `generated_through` to the backup's value and increments `data_generation`. The commit is idempotent by restore ID: a repeated commit returns the stored result.
5. **`server-replaced`.** Written when the commit result is known. The device snapshots and pulls the replaced account into staging ([§12](#12-bootstrap-and-full-resynchronization) steps 1 to 3).
6. **Local phase.** The `RestoreCoordinator` enters `Restoring` as a v2 restore does (D-147), which blocks the UI for this phase only. The editor flushes its debounced draft, and in-flight epoch-tagged writes drain. The device verifies `payload` against the journal, then decodes and validates it again under the restore rules; a failure means the payload is damaged, and the local phase runs in [degraded mode](#restore-payload). The delivered reminder marks follow D-148 as in `BackupPlatform.replaceData`: under the reminder lock, before the transaction, the backup's marks (`reminderDelivery`, decoded from `payload`) are recorded in the device-local D-148 restore journal (`RestoreJournal`), because they are not stored in the database (`BackupStore.kt:10`). The D-148 restore journal and marker use their own numeric **local restore ID**, as in v2: `BackupPlatform.replaceData(restoreId: Long, …)` keys the journal by it, `RestoreCoordinator.begin()` issues it (`RestoreCoordinator.kt:70`), and the marker stores it as text and reads it back as a number (`RoomBackupStore.kt:149`, `:163`). It is distinct from the TEXT P-93 restore ID, which names the payload directory. The first time the local phase records the marks, the device issues a local restore ID as `RestoreCoordinator.begin()` does and stores it in `sync_replace_journal.local_restore_id` before recording them; a resume, or a rerun after a failed transaction, reuses the stored ID, so the marks are recorded again under the same ID. Then one transaction (origin `replace`, epoch-checked):
   - replaces the synced tables from staging and runs the [outbox replay](#outbox-replay) for the entries above the cutoff, with the exceptions above;
   - drops every entry at or below the cutoff, with its images;
   - writes each device-local section of the backup, decoded from `payload` (never from the original file), unless its fingerprint changed after confirmation: the trip tables (`legacyChecklistTrips`, `legacyChecklistTripItems`; never written by the app, so always applied), the editor draft (`editorDraft`: the draft, its items and its removed items), the collapsed categories (`collapsedCategories`) and the Show completed preference (`appPreferences`: the write changes only the backed-up keys, today only `show_completed` per `BACKED_UP_PREFERENCE_KEYS` (`RoomBackupStore.kt:41`), and the section's fingerprint covers only those keys, so the D-148 marker and every other device key in `app_preferences` are untouched). A section the user changed after confirmation keeps the user's version, and a notice names the backup section that was not applied (AC-MG16);
   - then removes every `collapsed_categories` row whose category does not exist, whether it came from the payload or was kept by the fingerprint rule, with no notice, because it is presentation state for a category that no longer exists. A category collapsed in the backup can be deleted after confirmation, locally during the upload or by another device after the commit, and the export self-check (`BackupController.kt:110-114`) refuses a collapsed row whose category is missing (`BackupValidation.kt:90-91`), so this keeps a manual export working (AC-MG16, AC-MG17);
   - writes the D-148 pending-restore marker (`backup.pending_restore`) holding the local restore ID, as `replaceAll` does; it merges no delivered marks;
   - sets the cursor, row state and data generation, and removes `sync_replace_journal` in the same transaction.

   The epoch then advances while the writer connection is held. After the commit, non-cancellably, the marks recorded in the restore journal are merged into the delivered record and reminders are reconciled, as after a v2 restore (D-148); a failure there is reported as pending and leaves the marker, so the next reminder check finishes it. `RestoreCoordinator` finishes, and the sync mutex is released. Then the payload directory is deleted. The marks were recorded before the transaction and the deletion follows its commit, so the directory is never deleted before the marks are safe (a crash before the deletion leaves an orphan, which the start-up sweep removes). The next sync run pushes the replayed entries.

**Restart and interruption in every phase** (AC-MG15, AC-MG17, AC-MG18):

| When the process dies or the network drops | On restart or reconnection |
| --- | --- |
| Before the confirmation transaction commits, including while the payload is created | Nothing happened: planner data and outbox are untouched. The start-up sweep deletes the `restore/<restoreId>.tmp/` directory and any payload directory no journal names |
| `uploading`, both files intact | Verify `upload` and `payload` against the journal and resume the upload; when the session expired (7 days), open a new session with the same restore ID, which supersedes the old one ([Upload snapshot](#upload-snapshot)). The payload is kept with no age limit |
| `uploading`, `upload` damaged or missing, `payload` intact | Derive `upload` again from the decoded `payload`, write and read it back as at creation, record its new digest and size in the journal, and open a new upload session with the same restore ID; it supersedes the old session, whose parts the server discards and which can never commit (a chunk or commit for it is refused with `aborted`) ([Upload snapshot](#upload-snapshot)) |
| `uploading`, a chunk or session request answered `aborted` | The session was superseded, not cancelled (for example, the response to a new session's open was lost and the process died, so the journal still names the old session): open a new session with the same restore ID, store its upload ID in the journal and restart the upload ([Upload snapshot](#upload-snapshot)). Only in `committing` does `aborted` end the restore as a cancel |
| `uploading`, `payload` damaged or missing (found at an upload start or resume, or immediately before the move to `committing`) | A definitive local cancel (the commit was never sent): the abort is sent when online, otherwise the session expires; the journal is removed in its own transaction, then the directory is deleted; every outbox entry is kept; notice "The restore could not be finished because its saved copy was damaged. Your data was not changed. Choose the backup again." |
| `committing` without a cancel request, `payload` intact (the commit was sent; the outcome is unknown) | Re-send the commit, which is idempotent by restore ID: the stored result moves the journal to `server-replaced`; an `aborted` answer ends it as a cancel |
| `committing` with `cancel_requested` set (the user cancelled while offline), or with `payload` damaged or missing | Send the abort, never the commit. `aborted`: the restore ends as a cancel and keeps every entry (after a damaged payload, with the damaged-copy notice). `already_committed`: continue to `server-replaced`, with the "too late" notice after a cancel, and in degraded mode when the payload is damaged. No answer, or an ambiguous one: keep the journal and retry the abort, assuming neither outcome; the planner stays usable and its writes are kept above the cutoff |
| `server-replaced`, `payload` intact | Resume snapshot, staging and the local phase before any push; every device-local section comes from the decoded `payload`, under the fingerprint rule |
| `server-replaced`, `payload` damaged or missing | [Degraded mode](#restore-payload): the local phase still runs, with the synced tables from the server and the cutoff and replay unchanged; every device-local section keeps the device's values, collapsed rows of missing categories are removed, no delivered marks are merged (the D-148 restore-journal entry carries none), and one notice names what was not applied. The server replace is never rolled back locally, and the planner is never blocked |
| During the local phase | Its transaction is atomic: either nothing changed (resume from `server-replaced`, which records the marks in the D-148 restore journal again under the stored `local_restore_id`) or the restore is complete. When the process dies after the commit but before the marks are merged, the D-148 marker stays and the next reminder check merges them from the restore journal, as after a v2 restore |

**Cancel, ambiguity and failure.** No journal state blocks the planner, so a failed or interrupted restore can never leave the app locked.

- **Cancel before the commit is sent** (`uploading`) is local: the journal is removed in its own transaction, then the payload directory is deleted; every outbox entry is kept, and the upload session is left to expire (an abort is sent when online).
- **Cancel after the commit was sent with an unknown outcome** (`committing`) calls `POST /v1/migration/uploads/{id}/abort`. The server answers `aborted` (the session can never commit; a later commit for it is refused with `aborted`) or `already_committed` with the stored commit result. On `aborted` the journal ends as a cancel (the journal first, then the payload directory) and every entry is kept; on `already_committed` the cancel is too late and the device continues to `server-replaced` with a notice. Offline, the cancel is recorded in the journal (`cancel_requested`) and waits for a connection; the planner stays usable meanwhile. Once `cancel_requested` is set, a restart or reconnection sends the abort, never the commit (restart table above), so a commit that never reached the server can no longer apply and discard the entries the user kept by cancelling.
- **Cancel after `server-replaced`** is not offered: the account is already replaced, and the local phase completes.
- **A commit refused by the server** (`invalid`, or an account state that refuses it) removes the journal in its own transaction, then deletes the payload directory, keeps every outbox entry (the restore did not happen) and shows a notice.
- **A damaged or missing payload** is handled by phase, as in the restart table and in [Restore payload](#restore-payload): a definitive local cancel in `uploading`, the abort and never the commit in `committing`, and degraded mode after `server-replaced`.
- **A 401** (session revoked or expired) keeps the journal and the payload; it resumes after the user signs in to the same account (the manifest's account ID must match the binding) ([AUTHENTICATION](AUTHENTICATION.md#9-offline-access-and-revocation)).
- **Logout while a journal exists** follows the rule in [AUTHENTICATION §10](AUTHENTICATION.md#10-sign-out-switching-and-isolation), which is its only specification.

**DataEpoch and the coordinator.** The epoch does not advance during the network phases, so planner writes, ViewModel writes and generation proceed normally and are captured. Only the local phase advances it, after draining in-flight writes; a write that still reaches the database after the advance with the old epoch (a stale ViewModel operation) is refused by `requireCurrent()` as today and reported with a notice instead of ending silently ([Data epoch](#data-epoch), AC-MG16).

**Generation and reminders.** During the network phases generation and the reminder check run as usual (their entries are post-cutoff). The local phase drops untouched generated entries and `generated_through` advances above the cutoff, so the restored series regenerate from the restored `generated_through`. Generation skips every occurrence ID that has a pending delete entry ([Recurring generation](#recurring-generation)), so an occurrence the user deleted after confirming stays deleted even when the restore moved `generated_through` back before its date; its replayed delete is pushed, and no create of that ID follows it in the outbox; the reminder reconciler then reschedules from the restored rows, and the delivered marks are merged after the local-phase commit (D-148) so a value already delivered here does not fire again ([Reminders and time zones](#reminders-and-time-zones)).

**What the user sees.** Confirmation stays disabled until the restore payload is created and verified; without enough free storage it stays disabled with "Not enough free storage to restore safely; free N MB". Profile shows the restore's status and progress (uploading the backup, waiting for a connection, replacing data on this device). During the network phases the planner shows a banner: changes made now are kept and applied after the restore. A second restore and Sync now are disabled while the journal exists. Cancel is available until `server-replaced`. The local phase shows the v2 restore progress. No pre-restore outbox entry (at or below the cutoff) reaches the restored account, and every entry above the cutoff is replayed or turned into an entry (AC-MG8, AC-MG14). Other devices get 409 `resetRequired` at their next push or pull and reset with replay (M22, M30). A damaged payload shows either the damaged-copy notice (the restore was cancelled and nothing changed) or, after the server replace, one persistent notice naming the backup sections that were not applied on this device (AC-MG18).

### Restore payload

P-93 as amended in follow-up F002, P-90. The signed-in restore keeps its own private copy of the backup, so that it can finish after process death even when the original file, its URI permission or its document provider is gone (AC-MG17, AC-MG18). It replaces the earlier *replace snapshot file*, which held only the synced sections: after the server replace, a restart without the original file had no source for the device-local sections, so the outcome was undefined.

**Location and contents.** One directory per restore, `restore/<restoreId>/` in Android's `Context.getNoBackupFilesDir()`, which Auto Backup and device-to-device transfer never cover; the P-90 exclusions and data extraction rules also list it, as defence in depth ([AUTHENTICATION](AUTHENTICATION.md#8-credential-storage-on-android)). It holds three files:

- **`payload`**: the exact bytes of the chosen backup file (format 1, 2 or 3), copied byte for byte from the opened stream, with the SHA-256 digest and size computed during the copy. Once confirmation is enabled it is the only source of every section, synced and device-local; nothing afterwards reads the original file, URI, document provider or temporary permission. The copy is validated, not the original, so what was validated is exactly what is kept.
- **`upload`**: the synced sections only, in wire format, derived from the decoded `payload`. It is the only file sent to the server; device-local sections are never uploaded, and the server's replace upload accepts only the synced sections ([Upload snapshot](#upload-snapshot)).
- **`manifest`**: small JSON with the restore ID, the bound account ID, the SHA-256 digest and size of `payload` and of `upload`, the backup format version, the app version and the creation time.

**Creation, before confirmation.** The start-up sweep (see Retention and cleanup) finishes before the restore screen can start creating a payload, so creation never races the deletion of an orphan or a `.tmp` directory.

1. Check free space: at least the payload size, plus the upload estimate (at most the payload size), plus a fixed margin of 5 MiB. Without it, confirmation stays disabled with "Not enough free storage to restore safely; free N MB", and nothing changes or is left behind. When the document provider does not report the file size, this check waits until after the copy (step 2), and the copy streams into the `.tmp` directory; running out of space during the copy is an I/O failure (below): the `.tmp` directory is deleted and nothing changes.
2. Copy the backup into `restore/<restoreId>.tmp/payload`, then decode and validate the copy under the restore rules ([BACKUP_FORMAT](BACKUP_FORMAT.md#restore)); when the size was unknown, check now, before `upload` is written, that the free space covers the upload estimate (at most the copied payload's size) plus the margin, and otherwise delete the `.tmp` directory and keep confirmation disabled with the same message; write `upload` and `manifest`; fsync each file and the directory; rename the directory to `restore/<restoreId>/`, which is atomic within one file system.
3. Read both files back and verify their digests and sizes.
4. Only then enable the confirmation button.

Any failure (an I/O error, a validation failure or a digest mismatch on read-back) deletes the temporary directory and shows an error; the local data and the outbox are untouched. The confirmation transaction records the digests and sizes in `sync_replace_journal` ([DATA_MODEL](DATA_MODEL.md#schema-16-sync-metadata)).

The 5 MiB margin covers the local phase's database growth only approximately; this is a residual risk. SQLite reports a full disk as a failed transaction, which is atomic, so the local phase changes nothing and the restore resumes from `server-replaced` once space is freed.

**Verification at every use.** Before every upload start or resume the device verifies `upload` and `payload` against the journal, and it verifies `payload` again immediately before the journal moves to `committing`, before the first commit request (size and digest; `payload` is not decoded at these points); before re-sending a commit it verifies `payload`; before the local-phase transaction it verifies `payload`, then decodes and validates it again under the restore rules. A missing file, a size or digest mismatch (which also catches truncation and partial writes), or a decode or validation failure makes the file **damaged**. What follows depends on the phase, as in the restart table: in `uploading` a damaged `upload` is derived again from an intact `payload`, and a damaged `payload` (at an upload start or resume, or before the move to `committing`) is a definitive local cancel; in `committing` a damaged `payload` counts as a cancel request (the abort, never the commit); after `server-replaced` it means degraded mode.

**Degraded mode** (after `server-replaced` with `payload` damaged or missing). The account is already replaced, so the device never rolls the server back locally and never blocks the planner. The local phase still runs: the synced tables come from the server through staging, and the cutoff and replay apply unchanged. Every device-local section keeps the device's current values, and the collapsed rows of missing categories are removed as in step 6 (the replay already removes them from the device's own rows, so this changes nothing but keeps one rule for both modes). The D-148 restore-journal entry is recorded before the transaction with no marks, under the local restore ID as in step 6, and the marker is written in it, so the reminder recovery still runs and merges nothing. One persistent notice names what was not applied: the draft, the collapsed categories, Show completed, the legacy trips and the reminder delivery marks. At worst a reminder that the source device had already delivered is shown again; no user data is lost. Degraded mode never writes a backup section through any other path, and it never reads the original file. Before F002 this case had no defined outcome.

**Changes after confirmation (unchanged).** In the normal local phase each device-local section follows the fingerprint rule of step 6: the draft, the collapsed categories and Show completed keep the user's version, with a notice, when their fingerprint changed since confirmation; the legacy trips are always applied, because the user cannot change them; the delivered marks are always recorded and merged after the commit (D-148); and collapsed rows of missing categories are removed whichever version was kept.

**Retention and cleanup.** The directory is kept as long as the journal names it, with no age limit; it also outlives an expired upload session. It is deleted:

- after the local-phase transaction, which removes the journal, commits (the delivered marks were recorded in the D-148 restore journal before it);
- on a definitive cancel (`aborted`, a local cancel, a damaged `payload` in `uploading`, a refused commit): the journal row is removed first, in its own transaction, and the directory afterwards;
- by the logout wipe ([AUTHENTICATION](AUTHENTICATION.md#10-sign-out-switching-and-isolation)).

At start-up a sweep deletes every entry in `restore/`, `.tmp` directories included, that the journal does not name, so a crash between removing the journal and deleting the directory leaves at most an orphan for the next sweep. Only one journal, and so one live payload, can exist.

**Account isolation.** The manifest records the bound account ID, and a resume requires the same binding. A 401 keeps the journal and the payload until the same account signs in again. Logout during a restore follows [AUTHENTICATION §10](AUTHENTICATION.md#10-sign-out-switching-and-isolation), and its wipe deletes `restore/`.

**Unchanged.** The public backup format and its compatibility guarantees: the payload is a private byte copy, never exported, shared or offered as a backup ([BACKUP_FORMAT](BACKUP_FORMAT.md#accounts-and-synchronization-v3-planned)). The signed-out v2 restore (D-147, D-148). The P-93 cutoff and replay, P-94 and P-95. D-148 is followed as in a v2 restore, in normal and degraded mode: the restore-journal entry is recorded before the local-phase transaction, the marker is written in it, and the marks are merged and reminders reconciled after its commit (step 6).

## 15. Sync protocol compatibility

Only the synchronization-specific rules are here; versioning of the API as a whole is in [ARCHITECTURE](ARCHITECTURE.md#api-versioning-and-compatibility) (P-59).

- **Protocol header.** Every sync and migration request carries `Dayflow-Sync-Protocol: <int>` (1 for v3). A version below the server's supported minimum gets the API-wide 426 answer, and the rules for when the protocol version is raised are there too ([ARCHITECTURE](ARCHITECTURE.md#api-versioning-and-compatibility)). As implemented (V3-07) the server supports exactly protocol 1 and advertises it in `Dayflow-Sync-Protocol-Min` and `Dayflow-Sync-Protocol-Max` on every `/v1/sync` response; a version above the maximum gets 400 `unsupported_protocol` (approved, D-172), and a missing or non-integer header 400 `invalid` (a choice open to owner review). On either compatibility answer the sync loop stops automatic retries and keeps its outbox (`UpgradeRequired`, [§8](#8-idempotency-and-retries)). After 400 `unsupported_protocol` the device stays usable offline and re-evaluates compatibility on an app update, a cold start or return to the foreground, Sync now and a probe every 6 hours, by resending its frozen batch; it resumes as soon as the server accepts its protocol, so synchronization is never permanently disabled (D-172).
- **Data generation.** `Dayflow-Data-Generation` on every request; a mismatch is 409 `resetRequired` ([§4](#4-revisions-and-cursors)).
- **Unknown fields.** The app decodes API responses with `ignoreUnknownKeys` (API DTOs only; backup decoding stays strict). An unknown column in pulled `values` is ignored, and because devices send only the columns they changed, an older app never overwrites a column it does not know. After an app update that raises the protocol version or adds a synced column, the next run is a full resynchronization, so the new values reach rows the device already holds.

## 16. Sequence diagrams

**1. First sign-in bootstrap with staged snapshot and pull.**

```mermaid
sequenceDiagram
    participant U as User
    participant D as Device
    participant S as Server
    U->>D: Sign in (fresh install)
    D->>S: Authenticate (AUTHENTICATION)
    S-->>D: Session, verified account
    D->>D: Fresh-install predicate holds
    D->>D: Transaction: migrating, capture on
    D->>S: GET snapshot, first page
    alt account holds data
        S-->>D: rows, tombstones, startRevision 1410, dataGeneration 3
        loop until hasMore is false
            D->>S: GET snapshot after last key
            S-->>D: next page
            D->>D: Stage rows
        end
        D->>S: GET changes cursor 1410
        S-->>D: changes, upTo 1415
        D->>D: Stage changes
        D->>D: One transaction: replace synced tables, replay outbox, cursor 1415, bound, advance epoch
        D-->>U: Planner shows account data
    else snapshot shows an empty account
        S-->>D: no rows, startRevision 0, dataGeneration 1
        D->>S: GET changes cursor 0
        S-->>D: no changes, upTo 0
        D->>D: One transaction: keep seed categories, enqueue their creates with base, cursor 0, bound, advance epoch
        D->>S: push six seed category creates
        S-->>D: applied (or noop when another fresh device created them first)
        D-->>U: Planner shows the default categories
    end
```

**2. Migration upload from the snapshot file, interrupted and resumed.**

```mermaid
sequenceDiagram
    participant U as User
    participant D as Device
    participant S as Server
    U->>D: Confirm upload to account
    D->>D: Snapshot transaction: automatic backup, snapshot file, migrating, capture on
    U->>D: Export backup (save picker)
    D->>S: POST uploads mode initial
    S-->>D: uploadId
    D->>S: PUT chunk 1
    D->>S: PUT chunk 2
    Note over D: Process dies
    U->>D: Edits a task (captured in the outbox)
    D->>D: Restart in migrating, resume session
    D->>S: PUT chunk 2 again (idempotent)
    D->>S: PUT chunk 3
    D->>S: POST commit
    S-->>D: revision 1, rowRevisions
    D->>D: Seed row state, cursor 1, bound, delete snapshot file
    D->>S: Push outbox (the edit)
    S-->>D: applied, revision 2
```

**3. Push and pull with a field conflict across two devices.**

```mermaid
sequenceDiagram
    participant A as Device A
    participant S as Server
    participant B as Device B
    Note over A,B: Both hold task t9 titled Gym at revision 1188
    A->>A: Rename to Gym 1h
    B->>B: Rename to Gym 45m
    A->>S: push update title from Gym to Gym 1h
    S-->>A: applied, revision 1300
    B->>S: push update title from Gym to Gym 45m
    S-->>B: conflict, server value Gym 1h, row
    B->>B: Write server row, store conflict entry with both values
    Note over B: User taps Keep mine
    B->>S: push update title from Gym 1h to Gym 45m
    S-->>B: applied, revision 1302
    A->>S: pull from 1300
    S-->>A: t9 Gym 45m at 1302
```

**4. A series split losing to a concurrent split.**

```mermaid
sequenceDiagram
    participant A as Device A
    participant S as Server
    participant B as Device B
    Note over A,B: Chain C known at revision 1200 on both
    A->>A: This and following split from 10 Jan
    B->>B: This and following split from 17 Jan
    A->>S: push group g1 series_split, chainRevision 1200
    S-->>A: applied, revision 1210
    B->>S: push group g2 series_split, chainRevision 1200
    S-->>B: rejected chain_changed, current chain rows
    B->>B: Adopt server chain, remove rows only g2 created
    B->>B: Store Series entry with the intent
    Note over B: User taps Apply again, editor reopens prefilled
```

**5. Journaled account replace, crash resume and another device's reset.**

```mermaid
sequenceDiagram
    participant R as Restoring device
    participant S as Server
    participant O as Other device
    R->>R: Confirm restore, journal uploading, hold sync mutex
    R->>S: Upload session mode replace with restoreId
    R->>S: POST commit
    S->>S: Write rows, clear deleted tombstones of restored IDs, tombstone absent rows as replaced, set generated_through, dataGeneration 4
    Note over R: Process dies before the response
    R->>R: Restart in committing, no cancel requested
    R->>S: POST commit again
    S-->>R: Same result (idempotent by restoreId)
    R->>R: Journal server-replaced
    R->>S: Snapshot and pull with dataGeneration 4
    R->>R: Replace locally, drop own entries up to the cutoff, replay later ones, advance epoch, remove journal
    O->>S: push with dataGeneration 3
    S-->>O: 409 resetRequired, dataGeneration 4
    O->>S: Snapshot and pull
    O->>O: Replace and replay outbox, entries Removed by a restore on another device for changes to replaced rows
    O->>S: push the remaining replayed changes
    S-->>O: creates applied, updates merged
```

**6. Natural-key detach.**

```mermaid
sequenceDiagram
    participant A as Device A
    participant S as Server
    participant B as Device B
    Note over A,B: B holds row x2 for series S on 5 Mar under another ID, a legacy or adopted row the server lacks
    A->>S: push create x1 for S on 5 Mar
    S-->>A: applied
    B->>B: User edits x2
    B->>S: push create x2, touched
    S-->>B: rejected natural_key_conflict, existingId x1
    B->>B: Detach x2: clear series and date as a user change
    B->>B: Store Copy entry offering Delete this copy
    B->>S: push x2 as a one-off task
    S-->>B: applied
    B->>S: pull
    S-->>B: x1 for S on 5 Mar
```

**7. Account replace with an overlapping local write, a lost commit response and recovery from the restore payload (P-93).**

```mermaid
sequenceDiagram
    participant U as User
    participant R as Restoring device
    participant S as Server
    U->>R: Choose backup
    R->>R: Copy the backup bytes into the restore payload, validate the copy, write upload and manifest, fsync, rename
    R->>R: Read back both files, verify digests, enable confirmation
    U->>R: Confirm restore
    R->>R: Acquire sync mutex
    R->>R: Confirmation transaction: journal uploading, cutoff_tx_seq 120, payload and upload digests, section fingerprints
    R->>R: Verify upload and payload against the journal
    R->>S: Upload session mode replace with restoreId, chunks of upload only
    U->>R: Creates task T (tx 121, captured above the cutoff)
    R->>R: Verify payload, journal committing
    R->>S: POST commit
    S->>S: Replace rows, clear deleted tombstones of restored IDs, tombstone absent rows as replaced, dataGeneration 4
    Note over R,S: Response lost, process dies
    U->>R: Reopens the app, edits task T (tx 122), planner fully usable
    R->>R: Restart in committing, no cancel requested, payload verified
    R->>S: POST commit again
    S-->>R: Same result (idempotent by restoreId)
    R->>R: Journal server-replaced
    Note over R: Process dies again, the user deletes the original backup file and its URI permission is revoked
    R->>R: Restart in server-replaced, the original file is never read
    R->>S: Snapshot and pull with dataGeneration 4
    R->>R: RestoreCoordinator Restoring, flush draft, drain writes
    R->>R: Verify the payload digest, decode and validate the payload
    R->>R: Record the backup's delivered marks in the D-148 restore journal
    R->>R: One transaction: replace synced tables, drop entries up to tx 120, replay tx 121 and 122, device-local sections from the payload, remove collapsed rows of missing categories, restore marker, remove journal
    R->>R: Advance epoch, merge delivered marks and reconcile reminders, release sync mutex, delete the payload directory
    R->>S: Push create T from its row image with the edit folded in
    S-->>R: applied
    R-->>U: Restored data plus task T
```

## 17. Failure modes

| Failure | What happens | Why nothing is lost |
| --- | --- | --- |
| Process dies after a local write, before any sync | The outbox entries committed with the write; the next run pushes them | Capture is in the write's transaction (AC-SY2) |
| Process dies while a batch is built | The freeze transaction rolls back; the next run builds it again | Entries stay unfrozen until the freeze commits |
| Process dies after the push was sent, before the response | The frozen batch is resent with the same `batchId`; the server returns the stored results | Idempotency (AC-SY3) |
| Process dies after the response, before results are applied | The entries are still frozen; the resend returns the stored results, which are then applied | Results are applied in one transaction, and only then are entries removed |
| A create's row was deleted before its batch was built, and the delete falls into a later batch | The create is sent from its row image; the delete follows with the base revision the create's `applied` result fixed | No outgoing operation reads the live tables (AC-SY30) |
| A row is created and deleted before any push, the delete in another coalescing unit (a task or occurrence delete group) | The batch is cut before the delete; the create goes first, and the delete follows its result: with the returned revision after `applied`, otherwise with `baseRevision: null` and `base`; a `noop` or merged result is not written back and a rejection stores no entry | The deleted row never reappears on this device and ends with a `deleted` tombstone in the account (M6, AC-SY32) |
| A lost acknowledgment while later entries wait | Nothing new is built; the frozen batch is resent byte-identical and returns the stored results; the next batch is built after they are applied | One unacknowledged batch at a time (AC-SY31) |
| A create was applied but its acknowledgment was lost, a reset followed, and the user edited the row before the rebuild | The reset releases the batch; the rebuilt create carries `base` = the values it was last frozen with and the edit folded in; create step 1 merges the edit as an update (M7 with `base`) | The edit reaches the account instead of being absorbed by a `noop` ([rule 9](#coalescing-and-batches)) |
| A merged result would break a domain rule (for example a planned time without a planned day) | The merge unit keeps the columns together; a rule that spans units rejects the operation or group with `invariant_conflict`; nothing partial is applied | Invariant or Field entry with the device's whole intent (M3, M34, AC-SY34) |
| Server fails inside a push | The server transaction rolls back; 5xx; retried with backoff | One server transaction per batch |
| Process dies while pull pages are staged | Staging and `sync_stage_meta` survive; paging resumes with the same `upTo` | The cursor moves only in the apply transaction |
| A group member changed again after `upTo` while a run was paging | The apply leaves that member at its previous local state; the final page reports `lastRevision > upTo`, so the next run starts at once and brings the member's newer state | Every row reaches its latest state; the gap lasts one run (AC-SY26) |
| Process dies during the staged apply | The apply transaction rolls back; staging is reapplied | One local transaction (AC-SY26) |
| Process dies during snapshot paging or before the bootstrap transaction | Staging resumes from the last `next` key; a changed data generation restarts it | The previous data and the outbox are untouched until step 4 |
| Process dies during a migration upload | Restart in `migrating` resumes the session from the snapshot file; chunks are idempotent; after 7 days a new session sends the same file | The snapshot file and the outbox are kept until the commit (AC-MG4) |
| Process dies after the upload commit, before the device learned it | The commit is resent and returns the stored result | Commit idempotency |
| An `initial` commit finds the account no longer empty (another device wrote to it during the upload) | The commit is refused with `account_not_empty` and writes nothing; the device returns to the step 3 choice (Use account data, or Add this device's data as a `merge` upload of the same snapshot file) | The snapshot file and the outbox are kept; nothing in the account is overwritten |
| Process dies during an account replace | The journal phase resumes: `uploading` verifies `upload` and `payload` and resumes the upload (a new session with the same restore ID after expiry, which supersedes the old one), `committing` verifies `payload` and re-sends the commit (or, when `cancel_requested` is set or the payload is damaged, sends the abort and never the commit), `server-replaced` resumes the bootstrap before any push; the local phase is one transaction | Journal, restore payload and idempotent commit; entries up to the cutoff are dropped only in the local-phase transaction (AC-MG8, AC-MG15) |
| The user plans, edits or completes tasks while a signed-in restore runs | Captured above the outbox cutoff and replayed onto the restored data; untouched generated entries are regenerated, skipping occurrences with a pending delete; updates of rows the restore removed become Deleted entries, and deletes of them are dropped silently | Only pre-cutoff entries are discarded (M35, AC-MG14) |
| The user adds a subtask (or a series or list item) after confirming a restore, and the restored data lacks its parent; the same for another device's offline child create after a replace | The replay does not insert the child; the parent and its new children become one Deleted entry, snapshotted from the local tables before the replace | No orphan row, and the child is in an entry the user can restore (M22, M35, AC-MG14) |
| An occurrence created or edited on this device (after confirming a restore, or offline before another device's replace) belongs to a series the restored data lacks | The replay does not insert it; the series and its occurrences become one Deleted entry, restorable as one-off tasks | No dangling `series_id` reaches the database or the account (T7), so manual export keeps working (M22, M35, AC-MG14) |
| A pending task or series references a category that the restore or a pull removed and whose replacement chain ends at nothing | The replay or staged apply rewrites it to the fallback category; the server answers the push `adjusted` with the same category and a notice | No dangling category reference, so manual export keeps working (C4, M15) |
| The commit outcome is unknown and the user cancels | Online: abort answers `aborted` (every entry kept) or `already_committed` (the restore completes, with a notice). Offline: the cancel waits in the journal (`cancel_requested`); the planner stays usable, and a restart or reconnection sends the abort, never the commit | The abort endpoint; no journal state blocks the planner (AC-MG15) |
| Not enough free storage for the restore payload | Confirmation stays disabled with "Not enough free storage to restore safely; free N MB" (checked before the copy, or after it when the provider does not report the file size) | Nothing was written or changed (AC-MG18) |
| Process dies or an I/O error (including running out of space during the copy) occurs while the restore payload is created | The temporary `restore/<restoreId>.tmp/` directory is deleted (at once, or by the start-up sweep); confirmation was never enabled | No journal exists, so planner data and the outbox are untouched (AC-MG18) |
| `upload` is damaged or missing in `uploading` | `upload` is derived again from the intact `payload`, verified, and sent in a new session with the same restore ID, which supersedes the old session (its chunks and commit are refused with `aborted`) | The payload is the source of every section (AC-MG18) |
| A session-open response is lost and the process dies in `uploading`; resuming the old session is answered `aborted` | Not a cancel: the old session was superseded, so the device opens a new session with the same restore ID, stores its upload ID in the journal and restarts the upload | `aborted` ends the restore as a cancel only in `committing` (AC-MG15) |
| `payload` is damaged or missing in `uploading` (at an upload start or resume, or immediately before the move to `committing`) | Definitive local cancel: abort when online, journal removed, then the directory; notice to choose the backup again | The commit was never sent; every outbox entry is kept (AC-MG18) |
| `payload` is damaged or missing in `committing` | Treated as a cancel request: the abort, never the commit; `aborted` cancels, `already_committed` continues in degraded mode, no answer keeps the journal and retries | The outcome is never assumed; the planner stays usable (AC-MG18) |
| `payload` is damaged or missing in `server-replaced` | Degraded mode: synced data from the server, cutoff and replay unchanged, device-local sections kept as on the device, collapsed rows of missing categories removed, no delivered marks merged, one notice naming what was not applied | No local rollback of the server, no blocked planner; at worst a reminder delivered elsewhere shows again (AC-MG18) |
| Process dies after `server-replaced`, and the original backup file is deleted and its URI permission revoked | The restart completes the local phase from the restore payload, including every device-local section under the fingerprint rule | Nothing after confirmation reads the original file (AC-MG17) |
| A restore directory remains after a crash (between removing the journal and deleting the directory, or a `.tmp` directory) | The start-up sweep deletes every `restore/` entry the journal does not name | At most one orphan, never a second live payload (AC-MG18) |
| The server refuses the replace commit | The journal is removed, then the payload directory, every outbox entry is kept and a notice explains it | The restore did not happen, so nothing was discarded (AC-MG15) |
| The user changed the editor draft, collapsed categories or Show completed after confirming a restore | The local phase keeps the user's version of that section and names the backup section it did not apply | Section fingerprints taken at confirmation (AC-MG16) |
| A category collapsed in the backup is deleted after confirmation (locally during the upload, or by another device after the commit) | After writing the device-local sections, the local phase removes every collapsed row whose category does not exist, with no notice; degraded mode does the same | No collapsed row of a missing category remains, so a manual export afterwards succeeds (`BackupValidation.kt:90-91`, AC-MG16, AC-MG17) |
| A write launched before the local phase reaches the database after the epoch advanced | Refused by the epoch check and reported with a notice | In-flight writes drain first; the refusal is never silent (AC-MG16) |
| A replace happens during another sync run | The run's epoch-checked apply throws `DataSupersededException`; nothing is applied; the run restarts | Data epoch (AC-SY21) |
| Cursor or unacknowledged batch past the retention horizon (180 days in production) | 409 `resetRequired`; full resynchronization with replay; frozen batches are released | Replay keeps every pending change (AC-SY5) |
| Old `dataGeneration` after a replace elsewhere | 409 → reset with replay | M22 entries for changes to replaced rows |
| Revoked session or deleted account (401) | The loop stops; the planner keeps working; `AuthRequired` | The outbox stays; signing in to the same account resumes it ([AUTHENTICATION](AUTHENTICATION.md#9-offline-access-and-revocation)); account deletion offers export first |
| Account mismatch (a response for another account) | Nothing from the response is applied; sync stops with `Error` until sign-out | The response is checked before any write |
| Database restored by the operating system (installation ID missing or different) | Sync disabled; sync metadata reset; the migration choice is offered | Planner data is untouched; a merge-upload carries every local row ([§14](#14-existing-data-migration-protocol)) |
| Logout with pending changes or conflicts | The warning shows the counts and offers Sync now, Export backup, "Log out and delete local data" and Cancel | Only the explicit choice wipes, after an export offer ([AUTHENTICATION](AUTHENTICATION.md#10-sign-out-switching-and-isolation)) |
| Editor draft whose target was deleted on another device | The draft is kept; the editor offers "Save as a new task" or Discard | P-79 replaces today's silent drop |
| Capture misconfiguration (a write helper without a context row) | `RAISE(ABORT)`; the write fails with a storage error, shown as today | Fail closed: no uncaptured change commits; `WriteHelperGateTest` and the trigger-set test catch it before release (AC-SY22, AC-SY24) |
| A future migration that changes synced values (origin `schema`) | The migration writes a `schema` context; nothing is captured; the matching backend task applies the same change on the server | Without the context the migration aborts and Room keeps the file at its old version |
| A change the server refuses as invalid | A conflict entry with Discard; later batches continue | The value stays visible to the user until discarded |
| A natural-key collision for a generated create | Untouched: the local row yields; touched: detached with an entry (M28) | No row is dropped while it holds user changes |
| Device clock wrong or time zone changed | No effect on merges; reminders fire at wall-clock time in the current zone | Revisions, not timestamps, order changes |
