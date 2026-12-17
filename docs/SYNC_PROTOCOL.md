# Dayflow synchronization protocol

Status: planned (V3-01). Not implemented.

This document specifies how the Android app and the backend keep one account's planner data consistent across devices, how existing local data moves into an account, and what happens when something fails. It is the single home for the protocol and for proposals P-74 to P-86 and the synchronization part of P-90 (all pending owner review in the [decision log](DECISIONS.md)). User-visible behavior is in [V3_SPEC](V3_SPEC.md#5-offline-planning-and-synchronization), sessions and sign-in in [AUTHENTICATION](AUTHENTICATION.md), API versioning and errors in [ARCHITECTURE](ARCHITECTURE.md#connected-architecture-v3-planned), and the local tables of schemas 15 and 16 in [DATA_MODEL](DATA_MODEL.md#planned-v3-changes-schemas-15-and-16). Acceptance criteria are cited by ID from [V3_SPEC](V3_SPEC.md#ac-sy-synchronization) (AC-SY, AC-MG).

Everything below describes planned behavior. Statements about the current app say "currently" and refer to the v2 code (Room schema 14, backup format 3).

## 1. Status and principles

Status: specified by V3-01. The server side is built by V3-06 to V3-09, the Android side by V3-11 to V3-17, and nothing is active in the everyday installation before the gate V3-19 ([V3_TASKS](V3_TASKS.md), D-166).

Principles:

1. **Room stays the source of the UI (D-165).** Every planner read and write goes to the local Room database exactly as today. Synchronization is a background exchange that never blocks a save and never makes a screen wait for the network (AC-SY1).
2. **The server orders changes; device clocks never decide.** The server assigns revisions. No merge or conflict decision compares device timestamps. `updated_at` is kept for display and is stamped by whichever side writes the row.
3. **No silent loss.** Every local change ends in exactly one of four ways: applied; a no-op because the other side already has the same value (same intent); dropped silently only when it is derived data (an untouched generated occurrence, which the series regenerates or the account deliberately removed); or kept as a conflict entry or notice that the user can act on (AC-SY8).
4. **Field-level merge.** Updates merge per column by value. Only explicit groups (series operations and the other intents in [Series operations](#series-operations)) are all-or-nothing.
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
| `sync_tx_context` (16) | Device-local; one row, only inside a write transaction | Single row | None | [Origins and transaction context](#origins-and-transaction-context) |
| `sync_tombstones` (16) | Device-local copy of tombstones (`reason`, `replaced_by`, revision); pruned after 180 days | Entity and row ID | None | [§9](#9-deletion-and-tombstones); M4, M25 |
| `sync_conflicts` (16) | Device-local conflict entries and notices, including full-row snapshots; never pruned automatically | Random UUID | None | [What the user sees](#what-the-user-sees) |
| `sync_stage_rows`, `sync_stage_meta` (16) | Device-local staging for pull and snapshot; cleared after apply | Entity and row ID | None | [Staged apply](#staged-apply), [§12](#12-bootstrap-and-full-resynchronization) |
| `sync_replace_journal` (16) | Device-local: restore ID and phase | Restore ID | None | [Account replace journal](#account-replace-journal) |
| `editor_draft_baseline` (16) | Device-local; outside the backup | Single row | None | [Preferences and drafts](#preferences-and-drafts) |
| Session token ciphertext and installation ID (`noBackupFilesDir`) | Device-local secret | Random | `sessions` and `devices` | [AUTHENTICATION](AUTHENTICATION.md#8-credential-storage-on-android) |
| Upload snapshot file (`files/sync/`) | Device-local, wire format; deleted after commit, on cancel and on logout; excluded from Auto Backup | Upload ID | None | [Upload snapshot](#upload-snapshot) |
| Automatic pre-migration backup (app-private, format 3) | Device-local; deleted on logout; excluded from Auto Backup; an exported copy is the user's own file | n/a | None | [§14](#14-existing-data-migration-protocol) |
| Server `account_sync` | `last_revision`, `data_generation`, `pruned_through`; the lock every server writer takes | Account | Server only | [§4](#4-revisions-and-cursors) |
| Server `tombstones` | `entity`, `id`, `revision`, `reason` (`deleted` or `replaced`), `replaced_by`; kept for the configured retention (180 days) | (`account_id`, `entity`, `id`) | Server only | [§9](#9-deletion-and-tombstones) |
| Server `sync_processed_ops` | Per (account, device, batch): stored results, kept for the configured retention (180 days) | Batch ID | Server only | [§8](#8-idempotency-and-retries) |
| Server `migration_uploads`, `migration_upload_rows` | Upload sessions (mode `initial`, `merge` or `replace`, restore ID) and staged chunks; expire after 7 days | Upload ID | Server only | [§14](#14-existing-data-migration-protocol) |
| Server authentication tables | Library-defined (names **verify** in V3-04), `devices` | — | Server only | [AUTHENTICATION](AUTHENTICATION.md#3-architecture-and-library-containment) |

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
- `checked_at` and `checked_by_completion` are captured together whenever either changes, and are pushed as one unit field `checked`.
- A create entry and a delete entry carry identity only; the values of a create are read from the table when the batch is built. An update entry carries one column with its `from` and `to` values, stored as text (`CAST(… AS TEXT)`, NULL as NULL) and converted back to the column's JSON type by Kotlin.

**Trigger creation.** One definition list in shared code creates the triggers, both in the schema 16 migration and in the database-creation callback (before seeding). A schema test compares the trigger set with the synced-table list on fresh and migrated databases. A later migration that rebuilds a synced table recreates its triggers ([DATA_MODEL](DATA_MODEL.md#migration-policy)).

**Statement rules.** Synced tables are written only with INSERT (abort or ignore), UPDATE and DELETE. REPLACE and UPSERT are forbidden on them, and a test scans the DAO SQL to enforce it (AC-SY23): REPLACE's implicit delete fires no delete trigger unless recursive triggers are on, so it would hide a change. Currently only device-local tables use REPLACE (`app_preferences`, `editor_draft`), and occurrence generation uses `INSERT OR IGNORE`, which fires no trigger when the row exists.

**SQLite feature floor.** minSdk 26 ships SQLite 3.18, and Dayflow opens Room through `AndroidSQLiteDriver` (`AndroidTaskStorage.kt:26`), the platform SQLite. Triggers and the planned migrations therefore use only 3.18 features: `WHEN`, `IS NOT`, `RAISE` and `INSERT … SELECT`. They use no UPSERT (3.24), no window functions (3.25), no `RENAME COLUMN` (3.25) or `DROP COLUMN` (3.35), and no JSON1 functions. JSON values (intents, staged rows, snapshots) are built and parsed in Kotlin and stored as plain text.

### Coalescing and batches

A push batch is built in Kotlin, in one local transaction that freezes it:

1. **Cut.** A batch is a prefix of the outbox (by `seq`) cut only at local transaction boundaries (`tx_seq`). A transaction is never split across batches, so an explicit group is always intact. The proposed size limit is 500 coalesced operations; a single transaction larger than the limit forms its own batch.
2. **Coalesce within the batch only**, per (entity, id):
   - create followed by updates → one create, its values read from the table now;
   - create followed by delete, random ID → both cancelled (no other device can know the ID);
   - create followed by delete, [deterministic ID](#3-identifiers-and-ownership) → never cancelled: the pair becomes one `delete` with `baseRevision: null` and `base` (the generation or seed values, recomputed when the batch is built). A delete of a deterministic ID that has no known revision (for example one replayed after a reset whose create was skipped) is sent the same way;
   - updates → per column the first `from` and the last `to`; a column whose `from` equals its `to` is dropped;
   - update(s) followed by delete → one delete with the known revision;
   - `generated_through` → the maximum.
3. **Freeze.** Each resulting operation gets an `op_id`, the batch gets a `batch_id`, and the coalesced form (including a create's values as JSON text) is written back to the batch's outbox rows in the same transaction. The request is rebuilt from these frozen rows, so a retry resends byte-identical content until it is acknowledged. Entries captured later never join a frozen batch.
4. **Create flags.** A create entry carries `origin` and, for `generated`, `untouched` from `sync_row_state`. A touched generated create also carries `base`: the values the pure generation function produces for that series and date, recomputed at batch build, so the server can merge it as updates if the row already exists (M7). A seed category create (only the fresh-device bootstrap of an empty account enqueues one, [§14](#14-existing-data-migration-protocol)) carries origin `seed` and `base` = the seed values; it counts as untouched while its values equal `base`. A delete of a deterministic ID sent with `baseRevision: null` carries `base` the same way.
5. A create answered with `natural_key_conflict` is released from its batch after the detach ([M28](#conflict-matrix)) and rebuilt with re-read values in a later batch. A touched create answered with `series_ended` is released the same way but held until the user chooses in its Ended entry (M14).
6. A reset ([§12](#12-bootstrap-and-full-resynchronization)) releases every frozen batch: processed-op records of an older data generation or past the horizon are not valid, and the replayed operations resolve by value instead (M2, M6, M7).

**Batch rule (O-3, as narrowed by C-003).** A push batch is cut at local transaction boundaries and is applied as one server commit revision; only explicit groups are all-or-nothing. The server evaluates generated creates against each series' `generated_through` as stored before the batch, so a generation transaction's creates and its `generated_through` advance, which share one `tx_seq` and therefore one batch, never reject each other (worked example in [Recurring generation](#recurring-generation)). An ordinary multi-field save is not a group: each column merges on its own (M1, M3).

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
  {"opId":"o4","entity":"task","id":"t4","kind":"update","baseRevision":1240,"fields":{…}},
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

Reset response (any sync request):

```json
HTTP/1.1 409
{"type":"https://dayflow.app/problems/reset-required","title":"Reset required","status":409,
 "code":"resetRequired","dataGeneration":4,"requestId":"…"}
```

**Server processing.** One database transaction per batch under the account lock, with a savepoint per operation or group, so one failing operation never undoes the others; the whole batch shares revision `last_revision + 1` (when nothing changes, no revision is used). Before anything else the server checks the protocol header ([§15](#15-sync-protocol-compatibility)), the data generation and the cursor against `pruned_through` (409 `resetRequired`), then the idempotency key ([§8](#8-idempotency-and-retries)). Kinds:

- `create`: the create evaluation order of [§9](#9-deletion-and-tombstones).
- `update`: the [field merge](#field-merge), column by column.
- `delete` with a known revision: applied when the row's revision is not newer than `baseRevision`; otherwise rejected `changed` (M5). A delete of an ID with a `deleted` tombstone is a `noop` (M6).
- `delete` of a deterministic ID with `baseRevision: null` and `base` ([Coalescing and batches](#coalescing-and-batches)):
  - ID not live (missing, or only a `replaced` tombstone): applied by writing a `deleted` tombstone, so a later create with the same ID meets step 3 of the [create evaluation order](#9-deletion-and-tombstones);
  - ID with a `deleted` tombstone: `noop` (M6);
  - ID live and its captured values equal `base`: the delete is applied;
  - otherwise: rejected `changed`, and the row is returned (M5).
- `update` or `delete` of an ID that is neither live nor tombstoned (the account never had the row, for example one edited while "Use account data" ran): rejected `not_found`.
- `restore`: re-creates a row deleted with reason `deleted`, or a row the account does not have after a `not_found` (M33).
- A group, including a [delete group](#9-deletion-and-tombstones): applied all-or-nothing ([Series operations](#series-operations)).

Per-operation statuses: `applied`, `noop`, `conflict`, `rejected` and `adjusted`. Codes: `field_conflict`, `deleted` (row or parent tombstoned), `changed` (M5), `not_found` (no live row and no tombstone), `already_generated` (M25), `natural_key_conflict` (M28), `series_ended` (M14), `chain_changed` and `group_conflict` (M13), `category_replaced`, `goal_deleted`, `link_taken` and `name_taken` (adjusted, M15–M17, M8), `invalid` (a value the schema rejects; field errors as in [ARCHITECTURE](ARCHITECTURE.md#validation-and-errors)).

**Applying the response on the device** (one local transaction, origin `remote`, epoch-checked, after checking `accountId`):

- `applied` and `noop`: the frozen entries are removed and `sync_row_state.known_revision` set from the result (or from the returned row).
- `conflict`: the returned server row is written locally, and a conflict entry holds both values.
- `adjusted`: the returned row is written locally, and a notice is stored.
- `rejected`: handled per code, as in the [conflict matrix](#conflict-matrix): `already_generated` deletes the local untouched row; `deleted` stores the tombstone and, unless the row is untouched generated, snapshots the row and its children into a conflict entry before deleting it locally; `changed` writes the returned row (and, for a delete group, its returned children) and stores the M5 notice; `not_found` for an update is handled like `deleted` without a tombstone (snapshot into a Deleted entry, then the row is deleted locally, M4), and for a delete the entry is dropped, because the row is absent everywhere; `series_ended` stores an Ended entry or deletes an untouched row (M14); `natural_key_conflict` detaches or yields; `chain_changed` adopts the returned chain.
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
   - Columns with pending local entries keep their local value; their entries keep their `from`, so the next push resolves them by value.
   - **Pending create with the same ID** (both devices generated the same occurrence, or two fresh devices pushed the same seed category): an untouched local row is overwritten by the pulled row and its create entry dropped; a touched one keeps its values and its create, which the push merges from `base` (M7).
   - **Pending local delete:** the pulled update is not applied and the delete's base revision stays unchanged, so the push meets M5 (M26). This includes a pending delete of a deterministic ID whose row the device has never pulled (it generated the row and the user deleted it): the pulled row is not written, the delete takes precedence over the same-ID create rule above, and the pair is pushed as one delete with `baseRevision: null` and `base` (worked example 4 in [Recurring generation](#recurring-generation)).
   - **Pulled `deleted` tombstone on a row with pending entries** (on the row or its children): the row and its children are snapshotted into `sync_conflicts`, then the tombstone is applied and the pending entries dropped (M27). A touched row has pending entries until they are acknowledged; after that the deleting device's `baseRevision` check (M5) guarantees it had seen them, so the tombstone applies silently. A row whose pending entries end in a local delete is not snapshotted: both sides deleted it, so the tombstone is stored and the pending entries are dropped (M6).
   - **(series, date) collision** with a local row of another ID: an untouched local row is deleted and its entries dropped; a touched one is detached as a captured `user` change, with a conflict entry (M28).
   - **`name_key` collision** with a pending local category: the local one is renamed to the next free "Name (n)" as a captured `user` change, with a notice (M29).
   - **Category moves.** When the apply moves local tasks or series out of a category that the same apply tombstones with `replaced_by`, the device stores one notice with the count ("2 tasks moved to Random", M15).
   - `generated_through` takes the maximum of the local and pulled values (M31).
   - Pulled tombstones are stored in `sync_tombstones`.
   - The cursor becomes the last staged revision; staging is cleared.
3. A crash before the apply commits leaves staging in place; the next run resumes paging from `sync_stage_meta` with the same `upTo`, or applies what is complete.

## 8. Idempotency and retries

- **Push.** `Idempotency-Key` equals `batchId`. `sync_processed_ops` stores, per (account, device, batch), a hash of the request and every operation's result, for the retention period ([§9](#9-deletion-and-tombstones)). A replay with the same key and body returns the stored results without writing (AC-SY3); the same key with a different body is rejected (422 `idempotency_mismatch`, a client bug). A device past the horizon resets before it may push, and operations replayed after a reset resolve by value (M2, M6, M7).
- **Pull and snapshot** are reads; repeating one is harmless.
- **Migration and replace commits** are idempotent by upload ID, and a replace also by restore ID ([§14](#14-existing-data-migration-protocol)). Chunk uploads are idempotent by chunk index.

Retry policy (P-84, 001 DD-31):

| Outcome | Device behavior | Status |
| --- | --- | --- |
| Network error, timeout, 5xx | Retry the same frozen batch with exponential backoff from 30 s to a 1 h cap, with jitter | `Offline(n)` or `Error` |
| 429 | Wait at least `Retry-After`, then as above | `Offline(n)` |
| 409 `resetRequired` | Full resynchronization with outbox replay ([§12](#12-bootstrap-and-full-resynchronization)), then continue | `ResetRequired`, then `Syncing` |
| 401 `session_revoked` or `account_deleted` | Stop the loop; keep the outbox ([AUTHENTICATION](AUTHENTICATION.md#9-offline-access-and-revocation)) | `AuthRequired` |
| 426 `client_upgrade_required` | Stop the loop; keep the outbox | `UpgradeRequired` |
| Per-operation `invalid` | Store a conflict entry with Discard; the queue continues | Conflict count |
| A malformed request (400 for the whole batch) | Keep the batch, report, retry with backoff | `Error` |

An interrupted run is never a special case: every step either committed locally or will be repeated with the same frozen batch, the same staging or the same upload session ([§17](#17-failure-modes), AC-SY4).

## 9. Deletion and tombstones

- **Propagation.** A local delete is captured per row: deleting a task also captures the deletes of its checklist items (the existing orphan sweep) and the unlink updates of its list items (D-46). The server writes a tombstone for each deleted row in the push's revision.
- **Delete groups.** A parent delete is pushed as one **delete group** together with the child deletes and unlink updates captured in its transaction: a task with its checklist items and its list-item unlinks; a series with its items; a list with its items. Every parent delete is a delete group, even when the device knows no children. The server rejects the whole group `changed` (M5) when the parent's revision is newer than `baseRevision`, or, for a deterministic parent sent with `baseRevision: null`, when its stored values differ from `base`, or when a live child exists that the group does not delete (a subtask or list item another device added); member deletes are checked as usual, so a child edited elsewhere also rejects the group. The response returns the parent and its live children, which the device writes. No child is lost and nothing is half-applied.
- **Deterministic deletes.** A delete of a [deterministic ID](#3-identifiers-and-ownership) whose create never reached the server is not cancelled: it is sent with `baseRevision: null` and `base` and writes a `deleted` tombstone even when the server has no row ([§6](#6-push)), so the same ID generated or seeded on another device meets step 3 below.
- **Reasons.** `deleted`: a user or series operation removed the row. `replaced`: an account replace removed it because the restored backup does not contain it ([Account replace journal](#account-replace-journal)). Category tombstones also carry `replaced_by`.
- **Retention.** Retention is server configuration: 180 days by default and in production ([ARCHITECTURE](ARCHITECTURE.md#configuration-and-secrets)). Server tombstones and processed-op records are kept for the retention period (by server time), then pruned under the account lock; `pruned_through` records the highest pruned revision ([§4](#4-revisions-and-cursors)). The past-retention scenario (worked example 1 in [Recurring generation](#recurring-generation)) is tested on a production-like deployment with a shortened retention or aged fixtures. Devices keep the tombstones they push or pull in `sync_tombstones` and prune them after 180 days of local age; this is housekeeping only, and no merge decision reads it.
- **Children of a deleted parent.** An operation on a child whose parent is tombstoned (a subtask added to a task deleted elsewhere, a series item of a deleted series) is rejected `deleted` and handled as an edit of the parent (M4): the conflict entry's snapshot includes the child. A child added elsewhere before the parent's delete reached the server is covered by the delete group rule above (M5).

**Create evaluation order (server, R-B1).** For a `create` operation:

1. A live row with the same ID exists → M7. The server `row` is returned in every case and the device writes it (the row may be older than the device's cursor, so a pull would not bring it):
   - **A create without `base`** (an untouched generated create, or a replayed create whose first push was applied): a `noop`.
   - **A create with `base`** (a touched generated create, or a seed category create): the columns whose values differ from `base` are merged as updates from `base` to the create's values ([Field merge](#field-merge)), and the merged row is returned. When no column differs (two fresh devices pushing the same unchanged seed categories), the create is a `noop`.
2. The create is `generated` and untouched, and its `occurrence_date` is on or before the series' `generated_through` **as stored before this batch** → rejected `already_generated`; the device deletes its local row silently (M25). By the account-wide invariant, such a row is absent because it was deleted.
3. A tombstone with reason `deleted` exists for the ID → rejected `deleted` (untouched generated, and a seed category create whose values equal `base`: dropped silently; otherwise M4).
4. The create is a series occurrence that is not completed, and its `occurrence_date` is after the stored series' end (`until_date`, or the last date its `end_count` allows) → rejected `series_ended`: an untouched row is deleted silently, a touched one becomes an Ended entry (M14). A completed occurrence passes this step and is kept as history.
5. Otherwise the row is created, and any tombstone with reason `replaced` for the ID is cleared. A (series, date) or other natural-key collision at this step is answered with `natural_key_conflict` (M28).

**Checklist items of a generated occurrence.** A `task_checklist_items` create whose task's generated create is in the same batch takes its parent's result: parent `already_generated` → dropped silently with the parent; parent `deleted` → included in the parent's conflict snapshot, or dropped silently when the parent is untouched; parent `noop` → `noop`; any other parent rejection → the item follows its parent's handling. When the parent was created or merged, the item goes through the steps above on its own.

Past the retention period a tombstone is gone, so step 3 cannot fire. An untouched row is still stopped by step 2. Only a touched row can come back, and that is the user's own change re-created (M32, documented; AC-SY10).

## 10. Conflict detection and resolution

P-76. Silent last-write-wins is never used (D-165).

### Field merge

For each column of an `update` the server compares the operation's `from` and `to` with the stored value:

| Stored value | Result |
| --- | --- |
| equals `from` | Applied |
| equals `to` | `noop` (same change made elsewhere, M2) |
| anything else | `conflict`: the server value is kept, and both values are returned |

Rules on top of the comparison:

- **`generated_through` merges by `max`** (the documented exception, M31). It never decreases on a device (`TaskRepository.kt:352-366`; only an account replace sets a lower value, and only through a reset), so concurrent advances never conflict (AC-SY29).
- **Set timestamps are the same intent.** For `completed_at`, `reopened_at` and the `checked` unit: when `to` and the stored value are both set (non-null) and differ only in the instant, the change is a `noop` and the server's instant is kept (M18, M19).
- **The `checked` unit** (`checked_at`, `checked_by_completion`) is compared and applied as one value.
- **An update whose only column is `sort_key` on a deleted row** is dropped silently (M10): the position of a deleted row carries no user data.
- **Deletes** compare `baseRevision` with the row's revision, or, for a deterministic delete sent with `baseRevision: null`, the row's captured values with `base` (M5, M6); a delete group also checks for live children it does not delete ([§9](#9-deletion-and-tombstones)). **Creates** follow the [create evaluation order](#9-deletion-and-tombstones).
- **Explicit groups** apply their members with these rules and are rejected as a whole when any member conflicts or their chain changed ([Series operations](#series-operations)).
- Server-side referential rules (category replacement, deleted goals, link uniqueness, the last-category guard) may adjust an applied value and return `adjusted` with the row.

### Conflict matrix

Every row states how loss is prevented: by needing no resolution, by being the same intent, by concerning only derived data, or by a `sync_conflicts` entry or notice the user can act on.

| Row | Case | Resolution | How loss is prevented | What the user sees |
| --- | --- | --- | --- | --- |
| M1 | Edit/edit, different columns | Both applied | Each column merges on its own | Nothing |
| M2 | Edit/edit, same column, same value | `noop` | Same intent | Nothing |
| M3 | Edit/edit, same column, different values (text, enum, date, `current_hundredths`, `reminder_at`, `sort_key`) | Server value kept; the device writes the returned row | Conflict entry with both values | Keep mine (re-pushed with `from` = the server value) or Keep other |
| M4 | Edit arrives after a `deleted` tombstone (also an edit of a child of a deleted parent, and an update of a row the account does not have, `not_found`) | Rejected `deleted` (or `not_found`). Untouched generated: dropped silently. Otherwise a conflict entry with the full-row and children snapshot, taken from the local tables before the next apply | Derived data, or the snapshot | Restore with my changes (`restore` op, same ID, row and children from the snapshot; M33) or Discard. A `replaced` tombstone is M22 |
| M5 | Delete arrives after an edit the deleting device had not seen (`baseRevision` older); a deterministic delete with `baseRevision: null` meets a live row whose values differ from `base`; a delete group meets a live child it does not delete | The delete (or the whole delete group) is rejected `changed`; the row and its live children are returned and written locally | The other device's edit or child is kept | Notice "Changed on another device, not deleted"; the user can delete it again |
| M6 | Delete/delete | `noop` when a `deleted` tombstone exists. A random-ID create and delete in one batch cancel and are never sent. A deterministic delete of an ID the server does not hold writes the `deleted` tombstone (applied), so the same ID created elsewhere later meets step 3 | Same intent | Nothing |
| M7 | Create/create, same ID (deterministic generation, seed categories of two fresh devices, or a replayed create) | Without `base` (untouched generated, replayed create): `noop`, and the device writes the returned server row (at pull: the pulled row overwrites the local one and the pending create is dropped). With `base` (touched generated, seed category): the columns that differ from `base` (the recomputed generation or seed values) are merged as updates from `base`; when none differ, `noop` | Field merge; an untouched row is derived data | As M3 per column |
| M8 | Create/create, same natural key | (series, date): M28 detach. Category `name_key` at push: the server stores the next free "Name (n)" (`adjusted`, `name_taken`); at pull: M29 | No row dropped; no ID remapped | Notice, or an M28 entry |
| M9 | Reorder/reorder | Different rows: both applied, ties by ID. Same row: as M3 on `sort_key` | Keys converge; the same row keeps a conflict entry | Nothing, or an M3 entry for the same row |
| M10 | Reorder/delete | The delete applies; the move is dropped | Only the position of a deleted row is lost | Nothing |
| M11 | Insert/insert at the same slot | Both kept; equal keys order by ID | Inserts never conflict | Nothing |
| M12 | Series operation vs an edit of a row it deleted; vs an edit of a completed row | Unfinished row: as M4. Completed rows survive series operations, so their edits apply | Snapshot, or nothing deleted | M4 entry offering Restore as a one-off task or Discard |
| M13 | Series operation vs series operation on the same chain | The first committed wins; the second group is rejected `chain_changed` and the device adopts the server's chain | The intent is kept in the conflict entry | Apply again (reopens the editor prefilled from the intent) or Discard |
| M14 | Series end vs generated rows beyond the end (`series_ended`, create step 4) | Untouched unfinished: dropped. Completed: accepted as history (the R-6 stray class). Touched unfinished: Ended entry; the create waits for the user's choice | Derived data, history kept, or entry | Nothing, or Keep as a one-off task or Discard |
| M15 | Category delete vs use; rename vs delete | References rewritten to the end of the replacement chain: the group's own moves, every remaining `tasks.category_id` and `task_series.category_id` the server holds (same revision), and later writes (`adjusted`, `category_replaced`); a chain that ends at nothing keeps the ID as "Unknown category" (D-103); a rename loses to the delete | The row is kept in a valid category | Notice "1 task moved to Random…" on every device whose rows moved; after a lost rename, Recreate |
| M16 | Goal delete vs link | The link is cleared (`adjusted`, `goal_deleted`); progress is derived | The task is kept | Notice |
| M17 | The same list item scheduled on two devices | The first link wins; the second task is kept, unlinked (`adjusted`, `link_taken`) | Nothing is deleted automatically | Notice with Delete duplicate |
| M18 | Complete/complete; complete/reopen; Complete all | Complete/complete: `noop`, server instant kept. Complete/reopen: the server state is kept and the device's completion group is rejected as a whole, so task and items stay consistent. Complete all: one group | Same intent, or a notice with the one-tap opposite action | Nothing, or a notice with Complete again or Reopen; a rejected Complete all as M13 |
| M19 | Tick/tick, tick/untick the same item | Tick/tick: `noop`. Tick/untick: as M3 on the `checked` unit | Same intent, or entry | Nothing, or an M3 entry |
| M20 | Reminder edits | As M3; alarms are rescheduled locally after the apply | Entry | As M3 |
| M21 | Preferences (Show completed, collapsed categories) | Device-local; never sent | Nothing shared | Nothing |
| M22 | Account replace vs another device's pending changes | 409 `resetRequired` → bootstrap with replay. Creates apply (a `replaced` tombstone is cleared at step 5). Updates of present rows → M1–M3. Updates or deletes of `replaced` rows → conflict entries. The restoring device's own outbox is discarded after a warning | Replay, snapshot entries; the restoring user confirmed | "Removed by a restore on another device": Restore with my changes or Discard |
| M23 | Local editor save vs a pulled change of the same row | The editor asks before writing a column changed on both sides ([Preferences and drafts](#preferences-and-drafts)) | The user decides before anything is written | Editor prompt |
| M24 | Merge-upload | Every uploaded row goes through the create evaluation order. Same ID: server values kept, differences returned as conflicts. An ID with a `deleted` tombstone: not created, returned as a Deleted entry holding the uploaded row. Untouched generated rows on or before the stored `generated_through`: dropped; legacy rows count as touched. Different ID with a taken `name_key`: "Name (n)". (series, date) collision: detach. The device stores the conflicts, then bootstraps | Entries; nothing matched by name; deleted rows do not return silently | Conflict entries and notices |
| M25 | Untouched generated create at or before the server's `generated_through` | Rejected `already_generated`; the device deletes its row, and its checklist-item creates follow it. A generated create already followed by a local delete is not sent as a create: it is a deterministic delete (M6) | Derived data: the account says it was deleted | Nothing |
| M26 | Pending local delete vs a remote update | The update is not applied locally; the delete is pushed with its unchanged base and meets M5 | The other edit wins and is shown | "Changed on another device, not deleted" |
| M27 | Pulled `deleted` tombstone vs a row with pending local entries | Snapshot into `sync_conflicts`, then delete | Snapshot | M4 entry |
| M28 | (series, date) collision at pull or push | Untouched local row yields (deleted with `remote`, entries dropped). Touched row is detached: `series_id` and `occurrence_date` cleared as a captured change; it stays a one-off task with its ID, children and links | Derived data, or the detached copy | "Delete this copy" entry |
| M29 | Pulled category `name_key` vs a pending local category | The local one is renamed to the next free "Name (n)" (captured) | Both categories kept | Notice |
| M30 | Request with an old `dataGeneration` | 409 → reset with replay, then retry | Replay | Status "Updating from your account…", then any M22 entries |
| M31 | Concurrent `generated_through` advances | `max`; never a conflict | Monotonic value | Nothing |
| M32 | Touched generated create past retention with no tombstone | Applied (step 5): a documented re-creation of the user's own change | The user's change is kept | Nothing (the row is back) |
| M33 | `restore` op | Clears a `deleted` tombstone (or, after `not_found`, finds none) and re-creates the row and its children with the same IDs; a taken natural key → detach (M28) | Snapshot restored | The row reappears |

### What the user sees

Profile → Sync conflicts lists every open entry; the Profile account card shows their count, and logout warns while any remain ([V3_SPEC](V3_SPEC.md#5-offline-planning-and-synchronization) holds the screens and copy, designed in the prototype first, P-92). Entries live in `sync_conflicts`, survive restarts and are never pruned automatically; an entry disappears only when the user acts on it, or when logout deletes all local data after the warning.

| Entry kind | Rows | Shows | Actions and their effect |
| --- | --- | --- | --- |
| Field | M3, M7, M9, M19, M20, M24 | The item, the column, both values | **Keep mine**: a captured `user` update with `from` = the server value; **Keep other**: closes the entry (the device already holds the server value) |
| Deleted | M4, M12, M22, M24, M27 | The item as it was locally (or as uploaded), with its subtasks | **Restore with my changes** (or **Restore as a one-off task** for M12): a `restore` op from the snapshot (M33); **Discard**: closes the entry |
| Series | M13, rejected Complete all | The operation that did not apply | **Apply again**: reopens the editor (or the completion choice) prefilled from the stored intent; **Discard** |
| Copy | M28 | The detached one-off task | **Delete this copy**: a captured delete; **Keep**: closes the entry |
| Ended | M14 | The task beyond the series end | **Keep as a one-off task**: a captured detach, after which the waiting create is pushed again as a one-off task; **Discard**: deletes the row locally and drops the waiting create |
| Invalid | Rejected `invalid` | The change the server refused | **Discard** |

Notices (M5, M15, M16, M17, M18, M26, M29) are stored entries of kind notice with **Dismiss** and at most one action (Delete again, Recreate, Delete duplicate, Complete again, Reopen). They are not counted as conflicts. Every action is an ordinary local write through an epoch-checked write helper with origin `user`, so it syncs like any other change.

## 11. Dayflow-specific rules

### Recurring generation

P-77.

- **Currently** each device generates occurrences locally (`prepareOccurrences`, and the reminder check through today + 14 days for series with a reminder template) with random IDs, and `task_series.generated_through` is a high-water mark: dates up to it are never generated again, so a deleted occurrence does not return on that device ([DATA_MODEL](DATA_MODEL.md#task-series)). The value never decreases (`TaskRepository.kt:352-366`).
- **Account-wide invariant.** From schema 16, `generated_through` syncs and merges by `max`, and the local rule becomes the account's rule: an occurrence absent at or before its series' `generated_through` was deleted.
- **Deterministic IDs.** New generated rows and their checklist copies use the UUIDv5 names of [§3](#3-identifiers-and-ownership). Two devices generating the same date create the same row (M7), and the server's (series, date) unique key covers legacy random IDs and adopted rows (M28).
- **Origins.** Generation runs with origin `generated`; its inserts set `generated_untouched`, and the `generated_through` advance is captured in the same transaction.
- **Local tombstones.** Local generation skips an ID that has a local `deleted` tombstone.
- **Server.** The server never generates; it applies the [create evaluation order](#9-deletion-and-tombstones).

Worked examples (the review scenarios of plan revision 002):

1. **An occurrence deleted 8 months ago, past retention.** Device A deletes the untouched occurrence of series S on 3 March; the push stores a `deleted` tombstone, and the account's `generated_through` for S is already at or past 3 March, because A generated that date. Device B, offline since February with S generated through 28 February, returns in November. Its cursor is below `pruned_through`, so its first request gets `resetRequired` and it bootstraps with replay: the snapshot sets S's `generated_through` to the account's value, so B never generates 3 March. If B had generated 3 March offline and left it untouched, the replay skips that create ([Outbox replay](#outbox-replay)), and step 2 would reject it anyway (`already_generated`). If B's user had edited that occurrence offline, the create is touched: steps 2 and 3 cannot stop it (the tombstone is pruned), so it is re-created (M32). That is the user's own change, documented; within retention it is an M4 entry instead.
2. **An older backup restored, then regenerated.** A signed-in restore of a backup whose S is generated through 10 January replaces the account ([Account replace journal](#account-replace-journal)): rows absent from the backup get `replaced` tombstones, S's `generated_through` is set to 10 January (a replace sets it; it does not merge) and the data generation increments. Every device resets and adopts 10 January. When a device next generates 11 January onward, the UUIDv5 creates meet a `replaced` tombstone at step 3, which does not reject; they are within the series, so step 4 passes, and step 5 creates them and clears the tombstone. Occurrences after the restored `generated_through` therefore come back, with the same IDs on every device (AC-SY10).
3. **A batch cut at a transaction boundary.** A generation transaction inserts the occurrences of 11 to 24 January and advances S's `generated_through` from 10 to 24 January; all of its entries share one `tx_seq`. The batch builder never cuts inside a transaction, so the creates and the advance travel in one batch and one server revision, and the server evaluates the creates against 10 January (the value stored before the batch): they are created. If the advance could travel ahead of its creates, step 2 would answer `already_generated` to the device's own rows and they would be missing on every device; the batch rule makes that impossible.
4. **An occurrence generated and deleted before it was ever pushed.** Device B generates and pushes the 15 January occurrence O of series S. Device A, still behind, generates the same O (the same UUIDv5 ID) and its user deletes it before A pushes. A's create and delete are not cancelled ([Coalescing and batches](#coalescing-and-batches)): they become one delete with `baseRevision: null` and `base` (the generation values of S on 15 January). If A pulls B's O first, the pending delete keeps the pulled row from being written ([Staged apply](#staged-apply)). At the push, O is live on the server and still equals `base`, so the delete applies and stores a `deleted` tombstone; every device removes O at its next pull. Had B's user edited O first, the delete would be rejected `changed` and O returned to A with a notice (M5). Had nobody pushed O yet, the delete would write the tombstone alone, and a later create of O from any device would meet step 3.

### Series operations

P-80. Series operations are multi-row transactions that must apply together or not at all (invariant I-1 of [DATA_MODEL](DATA_MODEL.md#task-series)). They are pushed as explicit groups: the transaction's context carries a `group_id` and an `intent` (JSON with the type, the draft, the scope and the occurrence), and every entry of the transaction belongs to the group.

- **Grouped intents:** create with repeat; "This and following" split (with adoption and the same-date goal carry-over, D-114); stop; delete following; re-enable a repeat; category delete with replacement ([Categories](#categories)); goal delete ([Goals](#goals)); completion transactions that write a task and its items, Complete all included ([Completion](#completion)); and the delete groups of a task, a series or a list with their children ([§9](#9-deletion-and-tombstones)).
- A push batch is cut at local transaction boundaries and is applied as one server commit revision; only explicit groups are all-or-nothing.
- **Server.** A group is applied all-or-nothing in its own savepoint. It is rejected when any member conflicts (`group_conflict`; a delete group is rejected `changed` instead, M5) or, for series intents, when any series piece of the same `chain_id` has a revision newer than the group's `chainRevision` (the highest revision of the chain the device knew) (`chain_changed`). Intent-specific rules relax only members whose purpose is already met: a reassignment away from a deleted category or goal whose server value no longer points at it is a `noop`.
- **Losing device.** A rejected series group's response includes the server's current chain (every series piece of the chain and its task rows). The device writes it in one transaction (origin `remote`), removes the rows that only the rejected group created, moves later pending entries for those rows into the same conflict entry, and shows Apply again (M13). Because pulls are staged and applied at once, a partial group is never visible locally (AC-SY14).
- A device whose cursor is past the horizon resets before it may push, so replaying an expired group can never produce a false `chain_changed`.

### Ordering

P-78. This changes how delivered v2 reorders are stored; the visible behavior is unchanged.

- **Currently** `categories`, `list_items`, `task_checklist_items` and `series_checklist_items` hold a contiguous `position` (0..n−1), and one move or delete renumbers every following row.
- **Schema 15 (V3-11)** replaces `position` with `sort_key` on those four tables and removes `position` by a table rebuild ([DATA_MODEL](DATA_MODEL.md#schema-15-ordering)). Reads order by (`sort_key`, `id`). Keys are therefore never stale and there is no dual write.
- **Keys** are fractional keys over the alphabet `0-9A-Za-z`, compared as plain ASCII strings. A move or an insert writes one key strictly between its neighbors' keys (or before the first, or after the last); a delete writes nothing else. Keys are not rebalanced in v3.
- **Concurrency.** Moves of different rows converge on both devices (M9); two inserts at the same slot may produce equal keys and order by ID (M11); the same row moved on two devices is a `sort_key` conflict (M3, AC-SY13).
- **Server.** `sort_key` is stored with `COLLATE "C"` (byte order), which orders exactly like the Kotlin comparator; a conformance fixture proves it (AC-BE9).
- **Backup.** Format 3 is unchanged: export writes ranks as `position`, and restore derives keys ([BACKUP_FORMAT](BACKUP_FORMAT.md#accounts-and-synchronization-v3-planned)).

### Categories

P-81.

- **Seeding is not a user change.** Currently the six defaults are seeded only with a new database (and by the 11 to 12 migration), never at ordinary start-up (`CategorySeed.kt`), so a deleted default stays deleted. Seeding writes with origin `seed` and is never captured. A new account gets its categories from the first device that writes to it: an `initial` upload includes that device's categories, seeds and all; a fresh device whose bootstrap finds the account empty keeps its six seed categories and pushes them ([§14](#14-existing-data-migration-protocol) step 2).
- **A fresh device never overwrites the account.** A bootstrap replaces the local categories with the account's, unless the account is empty (below) (AC-SY11). Fixed seed IDs are safe because the server key is (`account_id`, `id`).
- **Empty account.** When the snapshot shows an empty account, the fresh-device bootstrap keeps the local seed categories and enqueues their creates with `base` = the seed values, so the first push creates them. A second fresh device racing the first enqueues the same creates; create step 1 merges them, as a `noop` when the values are equal ([§9](#9-deletion-and-tombstones), M7).
- **Delete with replacement** is a group: the category's tombstone carries `replaced_by`, and the moved references travel in the same group. In the same revision the server also rewrites every remaining `tasks.category_id` and `task_series.category_id` that points at the deleted category to the end of its replacement chain, as a goal delete clears links ([Goals](#goals)); devices whose rows moved get a notice at the apply ([Staged apply](#staged-apply)). A later write that references a deleted category is rewritten the same way and returned as `adjusted` (`category_replaced`) with a notice; a chain that ends at nothing keeps the ID, shown as "Unknown category" (D-103) (M15, AC-SY15).
- **Rename vs delete:** the delete wins; the notice offers Recreate.
- **Names.** A create with a taken `name_key` is stored by the server as the next free "Name (n)" with a notice (M8). A pulled category whose `name_key` matches a pending local category renames the local one to the next free "Name (n)" as a captured change (M29). A merge-upload never matches by name: the same ID is the same row, and a different ID with the same `name_key` becomes "Name (n)" (M24).
- **Last-category guard.** The server refuses a delete that would leave the account without a category, as the app does.
- **Collapsed state** stays device-local, keyed by category ID (M21).

### Goals

- Progress is derived and never sent: a `linked_tasks` goal counts its linked completed tasks, which sync as task rows, and a numeric goal's `current_hundredths` is a plain column (M3) (AC-SY16).
- `kind`, `target_hundredths` and `unit` are ordinary columns; a kind change on one device and a value change on another merge per column.
- **Goal delete** is a group: the device's link clears and the goal's delete. The server also clears any remaining `tasks.goal_id` pointing at the goal (stamped with the same revision), and a device's clear of a link that already points elsewhere is a `noop`. A later link to the deleted goal is cleared (`adjusted`, `goal_deleted`) with a notice (M16).
- The same-date carry-over of a split (D-114) is part of the split's group and is written with origin `user`.

### List links

- `list_items.linked_task_id` is a soft reference, as today: a link to a task that no longer exists reads as unlinked ([DATA_MODEL](DATA_MODEL.md#lists-schema-v5)), so a task deleted on another device leaves a harmless dangling link.
- Scheduling an item on two devices creates two tasks and two link updates. The server keeps the first link and answers the second with `adjusted` (`link_taken`): that device's task is kept, unlinked, with a notice offering Delete duplicate. Nothing is deleted automatically (M17, AC-SY17). The server's UNIQUE (`account_id`, `linked_task_id`) also stops two items from linking one task.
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
- **Field-only saves.** A save writes only the fields the user changed from the baseline, still as one atomic write. D-17 stands: a save that changes nothing writes nothing.
- **Checklist.** The item diff is computed against the baseline item set: only baseline items the user removed are deleted, so items added elsewhere survive the save.
- **Both sides changed.** If a field changed in the editor and, since the baseline, in the stored row, and the two values differ, the editor asks per field before writing ("Keep mine" or "Use the other device's"). Fields changed only elsewhere keep the stored value (M23, AC-SY12).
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

`WriteHelperGateTest` covers the new write helpers, for both the epoch check and the context write.

### Backup and restore

P-85. The backup format stays 3, and export is unchanged: a local snapshot with no credentials and no sync metadata. A restore while signed out stays the v2 local replace (origin `replace`). A restore while signed in replaces the account's data on every device through the [account replace journal](#account-replace-journal). The file-level rules are in [BACKUP_FORMAT](BACKUP_FORMAT.md#accounts-and-synchronization-v3-planned).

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
  - read the rows of pending creates and their children from the current tables;
  - snapshot every row with pending updates and no pending create that staging deletes or lacks into `sync_conflicts` (M22, M27), one entry per row and its children ([One entry per change](#6-push)), and drop those pending entries, so the push sends nothing for them and no `deleted` or `not_found` rejection adds a second entry.
- **After the staged rows are inserted:**
  - re-insert the pending creates, except untouched generated creates dated on or before the staged series' `generated_through` (derived data the account already treats as deleted, M25);
  - apply the `to` of pending update columns where the row exists (`generated_through` by `max`);
  - apply pending deletes. A pending delete stays in the outbox and is pushed. A pending delete of a [deterministic ID](#3-identifiers-and-ownership) is kept even when its create was skipped above or the account never had the row: it is pushed with `baseRevision: null` and `base`, so the account records the delete (M6).
- Outbox entries keep their original `from` values and their base revisions, so the next push detects conflicts as usual. `generated_untouched` is preserved for replayed creates.
- Frozen batches are released and rebuilt with new batch IDs ([Coalescing and batches](#coalescing-and-batches)).
- Exception: the local phase of an account replace discards the restoring device's own outbox instead of replaying it ([Account replace journal](#account-replace-journal)).

## 13. Scheduling and status

P-84. Synchronization runs only while `binding_state` is `bound` (and the upload and replace steps of [§14](#14-existing-data-migration-protocol) while `migrating` or journaled).

- **Engine.** The protocol, merge and replay logic is shared Kotlin in `commonMain`; the scheduler is an interface implemented in `androidApp` (the WorkManager worker lives in the `dev` source set until the gate, P-87, [ARCHITECTURE](ARCHITECTURE.md#android-sync-and-accounts)).
- **WorkManager 2.12:** a `CoroutineWorker` as unique work with a network constraint; a periodic run every hour; a one-time run 10 s after local writes (debounced); a run when the app starts or returns to the foreground; and **Sync now**.
- **Mutex.** One process-wide sync mutex: only one run at a time, and an account replace holds it for its whole journal.
- **A run:** resume a replace journal if one exists; push every pending batch; pull to `upTo` and apply; push once more if the apply or the user produced new entries; start the next run at once when the final pull page reported `lastRevision > upTo` ([§7](#7-pull)).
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

**Operating-system restore (P-90, synchronization part).** Android Auto Backup and device transfer are excluded for the database, the automatic backup, the snapshot file and credentials (dev from V3-14, everyday at V3-19; [V3_SPEC](V3_SPEC.md#8-development-safety-and-activation)). If a database is nevertheless found bound while the installation ID in `noBackupFilesDir` is missing or differs from the copy in `sync_state`, it was restored by the operating system onto another installation. Sync is disabled at once. One local transaction (origin `replace`) resets the device-local sync metadata (binding `none`, capture off, cursor, row state, outbox, tombstones, staging) without touching planner data, and the user goes through this migration again; a merge-upload then carries every local row, so changes the original device had not pushed are kept. Each of those rows goes through the create evaluation order (step 6): a row deleted in the account since the restored copy was made comes back only as a Deleted conflict entry, never silently, and untouched generated rows already covered by the account's `generated_through` are dropped.

### Upload snapshot

- **One write transaction** reads the synced tables and, from that same read, writes two app-private files: the automatic format 3 backup and the upload snapshot (the synced rows in wire format, with their real `sort_key` values, in dependency order). The same transaction sets `binding_state = migrating`, records the upload mode and turns capture on. Both files therefore describe exactly the state from which capture starts: every later edit is in the outbox, and nothing falls between the snapshot and the outbox (AC-MG2).
- **Upload session.** `POST /v1/migration/uploads {"mode":"initial"|"merge"|"replace","restoreId"?}` returns an upload ID (stored in `sync_state`); `PUT /v1/migration/uploads/{id}/chunks/{n}` sends the file in chunks (idempotent per index); `POST /v1/migration/uploads/{id}/commit` commits. The upload reads only the snapshot file, never the live tables.
- **Commit** validates hard references like the backup validation, takes the account lock, writes every row in one server transaction and returns `{revision, rowRevisions | revision, conflicts[], dataGeneration}`. It is idempotent: a repeated commit returns the stored result (AC-MG4). An `initial` commit is refused with `account_not_empty`, and writes nothing, when the account holds any row that this upload session did not write ([§14](#14-existing-data-migration-protocol) step 6).
- **Interruption.** On restart in `migrating`, the device resumes the session from the snapshot file; staged chunks expire after 7 days, after which a new session uploads the same file.

### Account replace journal

P-85. A restore while signed in replaces all Dayflow data in the account on every device (online only).

1. **Confirmation** says that this device's unsynced changes are replaced and offers Export first.
2. The device writes `sync_replace_journal` (restore ID; phase `uploading`) and **holds the sync mutex for the whole journal**.
3. **Upload** of the backup's synced sections through an upload session with mode `replace` and the restore ID. The commit is idempotent by restore ID. Under the account lock the server writes the backup's rows, clears the `deleted` tombstones of the IDs the backup restores, tombstones every absent row with reason `replaced`, sets each series' `generated_through` to the backup's value and increments `data_generation`.
4. Phase `server-replaced`.
5. **Local bootstrap** ([§12](#12-bootstrap-and-full-resynchronization)) that **discards the outbox** instead of replaying it, and writes every device-local section of the backup as a local restore does today: the trip tables (`legacyChecklistTrips`, `legacyChecklistTripItems`), the editor draft (`editorDraft`: the draft, its items and its removed items), the collapsed categories (`collapsedCategories`), the Show completed preference (`appPreferences`) and the delivered reminder marks (`reminderDelivery`, through the existing restore journal). The epoch advances.
6. Phase `done`; the journal row is removed.

Restart in `uploading` → re-send the commit (idempotent). Restart in `server-replaced` → resume the bootstrap before any push. A failed commit leaves the outbox intact and the journal is cleared. No pre-restore outbox entry reaches the restored account (AC-MG8). Other devices get 409 `resetRequired` at their next push or pull and reset with replay (M22, M30).

## 15. Sync protocol compatibility

Only the synchronization-specific rules are here; versioning of the API as a whole is in [ARCHITECTURE](ARCHITECTURE.md#api-versioning-and-compatibility) (P-59).

- **Protocol header.** Every sync and migration request carries `Dayflow-Sync-Protocol: <int>` (1 for v3). A version below the server's supported minimum gets the API-wide 426 answer, and the rules for when the protocol version is raised are there too ([ARCHITECTURE](ARCHITECTURE.md#api-versioning-and-compatibility)). On that answer the sync loop stops and keeps its outbox (`UpgradeRequired`, [§8](#8-idempotency-and-retries)).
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
    R->>R: Restart in uploading
    R->>S: POST commit again
    S-->>R: Same result (idempotent by restoreId)
    R->>R: Journal server-replaced
    R->>S: Snapshot and pull with dataGeneration 4
    R->>R: Replace locally, discard own outbox, advance epoch, journal done
    O->>S: push with dataGeneration 3
    S-->>O: 409 resetRequired, dataGeneration 4
    O->>S: Snapshot and pull
    O->>O: Replace and replay outbox
    O->>S: push replayed changes
    S-->>O: creates applied, changes to replaced rows rejected deleted
    O->>O: Entries Removed by a restore on another device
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

## 17. Failure modes

| Failure | What happens | Why nothing is lost |
| --- | --- | --- |
| Process dies after a local write, before any sync | The outbox entries committed with the write; the next run pushes them | Capture is in the write's transaction (AC-SY2) |
| Process dies while a batch is built | The freeze transaction rolls back; the next run builds it again | Entries stay unfrozen until the freeze commits |
| Process dies after the push was sent, before the response | The frozen batch is resent with the same `batchId`; the server returns the stored results | Idempotency (AC-SY3) |
| Process dies after the response, before results are applied | The entries are still frozen; the resend returns the stored results, which are then applied | Results are applied in one transaction, and only then are entries removed |
| Server fails inside a push | The server transaction rolls back; 5xx; retried with backoff | One server transaction per batch |
| Process dies while pull pages are staged | Staging and `sync_stage_meta` survive; paging resumes with the same `upTo` | The cursor moves only in the apply transaction |
| A group member changed again after `upTo` while a run was paging | The apply leaves that member at its previous local state; the final page reports `lastRevision > upTo`, so the next run starts at once and brings the member's newer state | Every row reaches its latest state; the gap lasts one run (AC-SY26) |
| Process dies during the staged apply | The apply transaction rolls back; staging is reapplied | One local transaction (AC-SY26) |
| Process dies during snapshot paging or before the bootstrap transaction | Staging resumes from the last `next` key; a changed data generation restarts it | The previous data and the outbox are untouched until step 4 |
| Process dies during a migration upload | Restart in `migrating` resumes the session from the snapshot file; chunks are idempotent; after 7 days a new session sends the same file | The snapshot file and the outbox are kept until the commit (AC-MG4) |
| Process dies after the upload commit, before the device learned it | The commit is resent and returns the stored result | Commit idempotency |
| An `initial` commit finds the account no longer empty (another device wrote to it during the upload) | The commit is refused with `account_not_empty` and writes nothing; the device returns to the step 3 choice (Use account data, or Add this device's data as a `merge` upload of the same snapshot file) | The snapshot file and the outbox are kept; nothing in the account is overwritten |
| Process dies during an account replace | The journal phase resumes: `uploading` re-sends the commit, `server-replaced` resumes the bootstrap before any push | Journal plus idempotent commit; the outbox is discarded only in the bootstrap transaction (AC-MG8) |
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
