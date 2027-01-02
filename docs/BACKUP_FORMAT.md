# Dayflow backup format

> **Format version 4, since 3.1.0**, of the manual backup in [V2_SPEC](V2_SPEC.md) section 5. Version 2 was the format
> when section 5 was delivered, version 3 added `categories[].color` (D-152, D-157), and version 4 adds the five outcome
> goal fields and custom category colors (D-220, D-222). 3.1.0 writes version 4 and reads versions 1 to 4. The committed
> fixtures are compatibility promises: `backup-v4-populated.json`, `backup-v3-populated.json`,
> `backup-v2-populated.json` and the legacy `provisional-v1-populated.json` (each SHA-256 pinned), which must keep
> restoring.

The code is in `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/backup/` (`BackupFormat`, `BackupSnapshot`,
`BackupCodec`, `BackupUpgrade`, `BackupValidation`, and the frozen classes of versions 1, 2 and 3 in `v1/`, `v2/` and
`v3/`) with the Room side in `data/RoomBackupStore.kt` and `data/BackupDao.kt`.

## File

- One UTF-8 JSON document without a byte order mark (a leading one is tolerated on read). MIME type
  `application/json`; suggested name `dayflow-backup-YYYY-MM-DD.json` (the local date).
- Largest accepted file: 20 MiB (`BackupFormat.MAX_FILE_BYTES`). A larger file is refused before it is parsed.
- **Not encrypted.** Anyone who can open the file can read every task title, note, list, subtask and reminder in it.
  Keep it somewhere private.

## Envelope

```json
{
  "format": "app.dayflow.backup",
  "formatVersion": 4,
  "provisional": false,
  "createdAt": "2027-01-01T10:15:00Z",
  "app": { "versionName": "3.1.0", "versionCode": 3 },
  "roomSchemaVersion": 17,
  "counts": { "tasks": 0, "taskSeries": 0, "taskChecklistItems": 0, "seriesChecklistItems": 0, "lists": 0,
    "listItems": 0, "legacyChecklistTrips": 0, "legacyChecklistTripItems": 0, "editorDraft": 0,
    "editorDraftItems": 0, "editorDraftRemovedItems": 0, "reminderDelivery": 0, "categories": 6,
    "collapsedCategories": 0, "appPreferences": 0, "goals": 0 },
  "payloadSha256": "<64 lowercase hex digits>",
  "payload": "<the payload JSON text, embedded as a string>"
}
```

- `format` identifies a Dayflow backup. `formatVersion` is the version rule's number (below). `provisional` is
  written `false` by this build (the provisional version 1 build wrote `true`); the reader accepts either value.
- `createdAt` is an ISO-8601 instant (UTC). `app` and `roomSchemaVersion` are informational only.
- `counts` holds the row count of every section; a mismatch with the payload rejects the file.
- `payloadSha256` is the SHA-256 of the UTF-8 bytes of `payload`. Embedding the payload as a string means the digest
  covers exact bytes without canonicalization, and the file stays valid JSON.

## Payload

`{"sections": {...}}` with exactly these sections, in this order:

| Section | Contents |
| --- | --- |
| `tasks` | Every `tasks` row: completion history (`completedAt`), planned day (`dueDate`), week (`weekStart`, null for Backlog), series link and `occurrenceDate`, reminder, `reopenedAt`, content mode, priority, planned time |
| `taskSeries` | Every `task_series` row, including `generatedThrough` (deleted occurrences stay deleted only through it plus the missing rows) and `endCount` |
| `taskChecklistItems` | Every subtask (`task_checklist_items`), with positions, ticks, `checkedByCompletion` and template provenance |
| `seriesChecklistItems` | Every series subtask template (`series_checklist_items`) |
| `lists` | Every list and Checklist template (`lists`); a legacy `shopping` kind is kept as stored |
| `listItems` | Every list item, with positions, checks and `linkedTaskId` |
| `legacyChecklistTrips`, `legacyChecklistTripItems` | The retained, unused trip rows (C-2), so the replacement is total |
| `editorDraft` | `{"draft": <row or null>, "items": [...], "removedItems": [...]}`: the recoverable task-editor draft |
| `reminderDelivery` | `[{"taskId", "reminderAt"}]`: reminder values already posted, so the same value never fires twice |
| `categories` | The managed catalog (`categories`): id, name, icon key, `color` (since version 3; a key, or since version 4 a custom `#RRGGBB`), position, timestamps; at least one |
| `collapsedCategories` | `[{"categoryId"}]`: the planner's collapsed categories |
| `appPreferences` | `[{"key", "value"}]`: only the backed-up keys (`show_completed`, `true`/`false`); device state such as the pending-restore marker is never exported |
| `goals` | Every goal: id, name, kind (`numeric`, `linked_tasks` or, since version 4, `outcome`), `targetHundredths`, `currentHundredths` (amounts as whole hundredths), unit, timestamps, and since version 4 `status` (`active`, `paused` or `achieved`), `description`, `plan`, `startDate` and `targetDate` (`yyyy-MM-dd`) |

Task and draft rows also carry `goalId` (null when unlinked).

Rows are column-faithful copies of the Room rows, with camelCase names and the stored primitive values, except that the four ordered tables write `position`, the rank of each row within its parent, instead of `sort_key`:
strings as stored (dates `yyyy-MM-dd`, reminders `yyyy-MM-ddTHH:mm`, times `HH:mm`, stable catalog ids), instants as
epoch milliseconds, booleans as stored. Copying rows rather than domain objects keeps legacy values lossless.
Derived columns (the search keys `titleKey`, `notesKey` and the category `nameKey`) are not written; a restore
rebuilds them with the app's own key function.

### Not included

- The scheduled-alarm record and the alarms themselves: they are device state. After a restore the reminder check
  cancels this device's alarms for tasks that are gone or changed and schedules the restored ones.
- Notification and exact-alarm permissions, the permission-request bookkeeping, notification channel settings and
  showing notifications.
- In-memory screen state (expansion choices, the collapsed overview, the selected week).
- Derived state: checklist progress counts, display order, occurrences beyond `generatedThrough`, the reminder plan.
- Preferences other than the backed-up keys, and the pending-restore marker and journal (device state).
- Since 3.1.0, the keys that tie this device to a person (`account.data_owner` and `account.setup`) and the unsaved goal
  form (`goal_form_draft`) ([DATA_MODEL](DATA_MODEL.md#schema-17-outcome-goals-and-the-310-keys)). A local restore
  keeps the two account keys and deletes the goal form.
- The account and synchronization state (v3). Schema 15 adds no table; the eleven device-local tables of
  schema 16 (`sync_state`, `sync_row_state`, `sync_outbox`, `sync_row_images`, `sync_tx_context`,
  `sync_tombstones`, `sync_conflicts`, `sync_stage_rows`, `sync_stage_meta`, `sync_replace_journal` and
  `editor_draft_baseline`) are never written and are listed in the backup inventory exclusions, and neither are the
  session token, the installation ID, the upload snapshot file or the restore payload. See
  [Accounts and synchronization](#accounts-and-synchronization-v3-planned).

## Strictness

- Decoding is strict: every key of the envelope, of `app`, of `counts`, of every row and of `editorDraft` must be
  present with the right JSON type (a string, a whole number, `true`/`false`, a list, an object; nullable values as
  an explicit `null`). An unknown key, an unknown section, a missing section or a quoted number is rejected. Data is
  never dropped silently.
- **Per-version decoding.** A file is decoded strictly with the classes of its own `formatVersion`, and each older
  version has its own frozen classes that later format changes never touch: version 1 in `backup/v1`, version 2 in
  `backup/v2` and version 3 in `backup/v3`. Counts classes of the old versions are their own, and the payload digest
  and the envelope counts are checked against the file's own sections before any upgrade. A key of a later version
  rejects an older file (for example `goalId` in version 1, `color` in version 2 or `status` in version 3), and a
  missing key of its own version rejects a file. A version 1 file is upgraded (`upgradeV1`): the six default
  categories (seeded ids, names, icons and order, timestamped with the file's `createdAt`, all Plum), no collapsed
  categories, no preferences, no goals and no goal links. A version 2 file is upgraded (`upgradeV2`): every category
  gets Plum, the color the 13 → 14 migration gives existing rows. A version 3 file is upgraded (`upgradeV3`): every
  goal is Active, without description, plan or dates. The registry is `BackupSection` (`requiredSince`; versions 3 and
  4 added no section). The search keys are rebuilt on restore for every file (see "Derived columns" above), so an
  upgraded file needs no key. **A malformed file is never defaulted:** a missing section or key, a quoted number or an
  unknown key rejects it; only a genuine older file is upgraded.
- **Outcome goals (version 4, D-218).** `status`, `description`, `plan`, `startDate` and `targetDate` are present on
  every goal; all but `status` may be `null`. An outcome has a target of 0, no unit, a known status and a start that is
  not after the target. The other kinds must have the defaults (`active` and four `null`s). Blank or over-long
  description and plan texts are accepted.
- **Category colors (D-152, D-188, D-220).** `color` is one of the 32 keys listed in [D-188](DECISIONS.md) (exact,
  case-sensitive) or, in version 4, a custom color `#RRGGBB` in capitals. A `color` that is missing, `null` or not a
  string is rejected as invalid content in `categories`, and so is any other text that starts with `#` in a version 4
  file. Any other unknown string is accepted and stored unchanged; the app shows that category in Plum and keeps the
  stored value unless a color is chosen. A stored value that starts with `#` without being a valid custom color is
  exported as `plum`, so that a backup can still be made. `icon` is likewise an open string: the app has 96 icon keys
  (D-189), and an unknown key is accepted, shown as Label and kept.
- **Validation rejects what the app's read paths would fail on, and otherwise only what the outcome goal and custom
  color rules above name**, so a database the app wrote restores and nothing restores that it cannot read. It reuses the app's own mapping functions. Checked:
  ids non-blank and unique per section; the database's own uniqueness rules ((series, occurrence date), one item per
  linked task, one trip per list, draft id 1); hard links (task to series with an occurrence date, subtask to task,
  series subtask to series, list item to list, task and series to category, task to goal, collapsed category to
  category, draft items to a draft row); the catalog (at least one category, non-blank names, names unique by the
  app's name key, so a Cyrillic case variant is a duplicate); preferences (only backed-up keys, `true`/`false`; the internal `backup.pending_restore` key inside a file is rejected);
  goals (known kind, non-blank name, target 0.01 to 999,999,999.99 except for an outcome, a whole-number target for
  `linked_tasks`, current 0 to the maximum, unit null or non-blank); task values the task read parses (category, content mode and
  priority ids, the week, planned day and, in a series, occurrence dates, the reminder `yyyy-MM-ddTHH:mm` and the
  planned time `HH:mm`); series values the task read and occurrence generation parse (the repeat rule with its
  weekdays, which must be ascending day numbers 1 to 7 and present exactly for the `weekdays` rule, the anchor,
  start, until and generated-through dates, the reminder template with both parts or neither, an offset of −6 to +6
  days and a whole-minute time, the planned time, and the category, content mode and priority ids that generation
  copies into tasks); and a list's kind. Not checked, restored unchanged: values the app tolerates or normalizes (a
  non-Monday week, an occurrence date on a task without a series, an unreadable draft, which loads as no draft),
  dangling soft links (`linkedTaskId`, template provenance, the draft's task, category, goal and conversion ids,
  orphan trip rows),
  delivery marks for tasks not in the file or with unreadable values (the device record skips them and the next
  reminder check prunes the rest) and text lengths.
- **Hard and soft references** (owner answer (this task, questions/001): hard references → Reject; D-149). A hard
  reference is one the app itself guarantees with an existence check plus a cascade or reassignment on delete. Hard: a
  task's or series' category and a task's goal (checked against the file's own catalog and goals, never this
  installation), a collapsed category, a task to its series, a subtask to its task, a series subtask to its series, and
  a list item to its list. A broken hard reference rejects the file as "dangling reference" and nothing is written.
  Soft references are restored unchanged: the draft's category, initial category, goal, target task, new task,
  conversion ids and list, `listItems.linkedTaskId`, template provenance, orphan trip rows and delivered marks for
  tasks not in the file. The export checks itself the same way (see Version rule), so Dayflow never writes a file it
  would refuse.
- **Counted repeat ends** (`endCount`, "end after N times"). The app stores a counted series with both `endCount` and
  `untilDate`, the until date being the Nth date on the series' schedule from its `anchorDate` (the 1st is the
  anchor). Compatibility rule, for every version: a series with an `endCount` and a null `untilDate` is accepted, and
  decoding fills in the until date from the anchor by that rule before validation, preview and restore, so the
  restored series stops after N occurrences. The file's bytes are not changed. Rejected before the preview, as invalid
  content in `taskSeries`: an `endCount` outside 1 to 999; an `endCount` whose anchor is not on the series' schedule
  (for example a `weekdays` rule without the anchor's day), so there is no Nth date; and an `untilDate` that differs
  from the computed Nth date. A series without an `endCount` (an end date, no end, or the earlier part of a split
  series) is not affected.

## Version rule

- Any change to sections or fields bumps `formatVersion`. A reader accepts `MIN_READ_VERSION..VERSION` (1 to 4).
- A newer file (5 or later) is refused as "made by a newer version of Dayflow"; an older one (0) as "no longer
  supported".
- An older supported file is decoded with its frozen classes and upgraded on the decoded model by explicit step
  functions (`upgradeV1`, `upgradeV2`, `upgradeV3`) before validation.
- An export is decoded and validated again before it is written; a database that would not restore is refused
  ("unrestorable") and nothing is written.
- **Compatibility policy (D-146, amended by D-157 and D-222).** Version 4 is the current format. Version 3 files,
  version 2 files (the format when section 5 was delivered) and version 1 files made by the provisional build stay
  restorable through the explicit upgrades. A 3.0.0 app can't read version 4. The four committed fixtures are the
  promise: a change that stops
  any of them from restoring is a defect, or needs a new format version and an explicit owner decision.
  `provisional` is informational on read.

## Fixtures

All four live in `apps/mobile/composeApp/src/androidHostTest/resources/backup/` and are marked `-text` in
`.gitattributes` so checkouts are byte-exact. The version 1 to 3 files are unchanged by format 4.

- `provisional-v1-populated.json` (SHA-256 `bef9a544cf6b1f6d96539db8baace1eb71aa255f5bfb882486195dc96df18f62`): the
  legacy version 1 file. `LegacyV1FixtureCompatibilityTest` checks the hash and that it upgrades to the six default
  categories (Plum) and no goals, validates and restores.
- `backup-v2-populated.json` (SHA-256 `7e2208a470c6254514de24876172221a7f18166ab0fb345755619fad0e868ce0` over its raw
  bytes): populated tasks, three repeat kinds, subtasks, reminders, lists with a legacy trip, categories, goals of
  every kind and a draft, as written by format 2. `BackupV2FixtureTest` pins the hash, decodes it through the frozen
  version 2 classes (every category Plum), validates it, restores it row for row and reads it back through search and
  goal progress, and checks that its payload fails the version 3 shape. It has no generator and no encoder-equality
  check: the current encoder no longer writes version 2.
- `backup-v3-populated.json` (SHA-256 `fbf528952d2755bbe3f4b7875d5662bf869cc723b40d47237f2b843ef35f76fc` over its raw
  bytes): the same kinds of data with categories of several colors, as written by format 3. `BackupV3FixtureTest` pins
  the hash and checks that it still restores through the frozen version 3 classes.
- `backup-v4-populated.json` (SHA-256 `16633e726dedd62dfbfff83e0ae8c25045f64fdb53da4e9c1affb99ae26bb7c2` over its raw
  bytes): adds outcome goals of every status and combination of dates, and one custom color. `BackupV4FixtureTest` pins
  the hash, checks that the encoder reproduces the committed bytes, decodes, validates and restores it, and round-trips
  export, restore and export. It owns the only generator; regenerate only on purpose with
  `DAYFLOW_WRITE_BACKUP_FIXTURE=1` (it writes only the version 4 file).

## Integrity and its limits

- The SHA-256 and the counts detect corruption and accidental edits (a file cut short, a changed byte, a hand edit
  that forgot the digest). They do not detect deliberate tampering: there is no key, so anyone can recompute them.
- A file cut short is reported as incomplete; malformed JSON that looks complete as damaged.

## Restore

- The whole file is read, decoded and validated before anything is written; the preview shows its counts beside this
  device's current counts, and the restore needs explicit confirmation. There is no merge. Once confirmed, a restore is
  not cancelled part-way: it ends fully replaced or unchanged.
- **One restore at a time.** A `RestoreCoordinator` moves `Idle → Restoring → Finished → Idle`. The Backup screen stays
  in front until the user acknowledges the result, so a recreated activity comes back on Restoring or on the result.
- **Commit sequence**, under the reminder reconciler's mutex:
  1. Finish any earlier pending restore, then write the journal `{restoreId, delivered marks}`
     (SharedPreferences `app.dayflow.backup.restore_journal`, written with `commit()`).
  2. `RoomBackupStore.replaceAll` runs one immediate write transaction: empty every table, insert the backup's rows
     (rebuilding the derived keys), write the **pending-restore marker** (`backup.pending_restore` in
     `app_preferences`, inside the same transaction), and check every table's count. Any failure rolls everything back,
     clears the journal and leaves the data and the epoch unchanged. After process death before the commit, the next
     start has the previous data.
  3. Still holding the writer connection, the **data epoch** advances.
  4. The reminder work runs (below), then the marker and the journal are cleared. The result carries
     `ReminderSync.Done` or `ReminderSync.Pending`.
- **How an old write is kept from overwriting restored data.** A write that may carry pre-restore state (the planner's
  debounced draft, edits, preference writes, and the Lists, Goals and Categories writes) is launched with the epoch it
  started under. Every repository write helper compares it inside its own write transaction and throws
  `DataSupersededException` (a `CancellationException`, so the view model ends the launch silently) without writing.
  SQLite has one writer: a write already in flight commits before the restore and is then replaced, and a write that
  starts later sees the new epoch. Writes with no epoch (the reminder reconciler, receivers, occurrence generation, the
  restore itself) are never rejected. This is why a recreated planner, including after the activity is destroyed during
  a restore, cannot write the pre-restore draft back.
- **Reminders (`ReminderSync`).** The delivered-mark record becomes, per task, the value equal to the restored task's
  reminder, otherwise this device's value, otherwise the backup's. A `DataChanged` reminder check then runs without
  delivering missed reminders: the old alarms are cancelled using the kept scheduled record, notifications of tasks
  that no longer exist are cancelled, restored future reminders are scheduled once, and restored passed reminders this
  device never scheduled are not posted.
- **Recovery after process death.** If the process ends after the commit, the marker is still in the database. The
  next reminder check (app start, resume, boot, data change or alarm delivery) first reads the journal for that id,
  merges the delivered marks, runs the reminder check, clears the marker and the journal, and raises a one-time
  "Backup restored" notice that the planner shows once. If the journal is missing, the merge is skipped. A journal
  without a marker never committed and is discarded. If the reminder work fails, the marker stays and the next check
  retries. While recovery is unfinished, an alarm never posts a value recorded in the pending restore's journal
  entry; only when the marker itself cannot be read does every entry count, and then a due value recorded only in
  another restore's leftover entry is not posted; an unjournaled due value posts once; if the journal is unreadable the value is held in memory and posted once after recovery succeeds
  (it is lost if the process dies first and no boot check follows). The journal keeps one entry per restore id, so a
  rolled-back later restore never removes an earlier pending restore's entry, and a finished recovery clears every
  entry. The screen shows "Data restored. Reminders will update the next time Dayflow opens."
  (`ReminderSync.Pending`, never "failed"). The notice is not raised for a restore that finished in the same process.
- **Export checks.** An export over the 20 MiB restore limit is refused first; otherwise the encoded export is decoded
  and validated again in memory before anything is written. A database that would not restore is refused as
  "unrestorable" and nothing is written.
- **Result of a restore.** `BackupController.restore` finishes the coordinator in a `finally`: the result is
  `Restored` once the commit happened (with `ReminderSync.Pending` if anything after it threw), and `Failed` only when
  nothing was committed. A notification-access read that throws counts as access off. The reminder work and the
  delivered-mark read run off the main thread.
- If notifications are off while the restored data has an unfinished task with a future reminder or an active series
  reminder template, the result says "restored, notifications unavailable"; that is never a failed import. A separate line says
  reminders may arrive up to an hour late while exact alarms are off.

## Known limitations

- Unencrypted (owner decision for this version).
- Integrity is not authenticity (see above).
- If the app process dies while the save picker is open, the result is ignored and the empty file the system created
  may remain; Dayflow never deletes a document the user chose. If a restore into the account begins while the picker is
  open, that file stays empty too, and the app says that the backup couldn't be saved.
- If a write fails part-way, the chosen file may hold partial content. The export reads the file back and reports a
  failure unless it holds exactly the written bytes.
- An export whose file would exceed the 20 MiB restore limit is refused before anything is written; the empty file the save picker already created stays where the user chose to save it.
- A database left with a dangling hard reference by something other than Dayflow (an adb edit, an OS restore) cannot
  be exported: it is refused as "unrestorable" with the validator's detail, and never fails silently (P-54).
- If the restore journal is lost (SharedPreferences unwritable, or an OS restore brings back a journal without its
  marker), the delivered-mark merge is skipped, and a restored reminder already delivered on the source device within
  the last 24 hours could be posted again after a boot (the window is `ReminderReconciler`'s 24-hour rule) (P-54).
- Delivered marks for tasks not in the file are pruned by the next reminder check.
- The app declares data-extraction and full-backup rules that keep account data out of Android's cloud backup and
  device transfer (P-90, [V3_SPEC](V3_SPEC.md#8-development-safety-and-activation)). A restore journal that comes back
  without its marker is discarded on the first check (P-54).
- A process that ends while the result waits for Done loses only the in-memory result. The restored draft is in the
  database and opens through the normal start.
- Device verification passed for what ran (emulator walkthrough on a dedicated API 36 emulator; `BackupRestoreAcceptanceTest` 4 of 4). Not performed: spoken TalkBack, cloud document providers, Bulgarian typing on a device and a provider I/O failure (host-tested); also not performed: any device run on API 26 (all device runs were on API 36) and a large generated backup under "Don't keep activities".

## Recovering your data

1. Profile → Backup and restore → Export backup, and save the file somewhere private (a folder you control, a USB
   drive or a private cloud folder). Make a new backup after important changes.
2. To restore, open Profile → Backup and restore → Restore from backup and choose the file. Check the counts in the
   preview, tap "Replace data…", then confirm "Replace data". Everything currently in Dayflow on this device is
   replaced, including any unsaved task draft.
3. Notification and alarm permissions are not in the backup. If "Data restored" asks you to allow notifications, or
   says "Notifications are off for Dayflow, so reminders won't appear.", allow them so reminders appear.
   If "Data restored. Reminders will update the next time Dayflow opens." shows, open Dayflow again; the update is
   finished then and "Backup restored" shows once.
4. If the file is reported damaged or incomplete, copy it again from where you kept it, or use an older backup.

<a id="accounts-and-synchronization-v3-planned"></a>

## Backup and restore with an account

P-85 and P-93 (with its F002 amendment) are D-184 and D-186 in the [decision log](DECISIONS.md). The server side is the
`replace` upload and commit, which accepts only the synced sections
([as implemented](SYNC_PROTOCOL.md#migration-upload-and-replace-as-implemented-v3-09)); the Android side is described
[as built](SYNC_PROTOCOL.md#migration-and-restore-on-android-as-built-v3-17). An installation that is bound to an
account never uses the local restore: `replaceAll` still refuses as its first statement while change capture is on.
Export works for a bound installation whether or not a session is open. The protocol is in
[SYNC_PROTOCOL](SYNC_PROTOCOL.md#backup-and-restore); the behavior in
[V3_SPEC](V3_SPEC.md#7-backup-and-restore-with-an-account).

In 3.1.0 the planner, and with it Backup and restore, opens only for a signed-in person. A page in front of a closed
planner can still export a backup where D-224 offers it. Progress, result and failure of a restore are on the Backup
and restore page, and what D-227 removes is not shown ([V3.1 design](DESIGN.md#v31-outcome-goals-one-account-experience-and-category-pickers)).

- **An account adds nothing to the format.** A restore also clears `editor_draft_baseline`, which belongs to the draft
  it replaces. A restore into the account that 3.0.0 left unfinished reads its file as version 3.
- **Positions from sort keys.** From schema 15 the four ordered tables store `sort_key` instead of `position`
  ([DATA_MODEL](DATA_MODEL.md#schema-15-ordering)). Export still writes `position`: the rank 0..n-1 of each row in
  (`sort_key`, `id`) order within its parent (the catalog, a list, a task, a series). Restore derives the keys from the
  file's positions, ordered by (`position`, `id`), with the same rule as the 14 → 15 backfill, so `sort_key` is a
  rebuilt value like `name_key`. Positions are not validated today, and they stay unvalidated.
- **No account data in the file.** A backup made while signed in has exactly the same content and shape as one made
  while signed out: no credentials, token, installation ID, account ID, binding, revisions, outbox, tombstones,
  conflicts, staging or journal (AC-MG9). See [Not included](#not-included).
- **Restore on an installation without an account binding** stays the local whole-data replace described in
  [Restore](#restore), with capture inactive.
- **Restore while signed in** is the journaled account replace with an outbox cutoff
  ([SYNC_PROTOCOL](SYNC_PROTOCOL.md#account-replace-journal), P-93). The file is validated as in [Restore](#restore)
  before anything else. It needs a connection to start, and the confirmation says that all Dayflow data in the account
  is replaced on every device, that this device's changes not yet synced are replaced, and that changes made from now
  on are kept; it offers Export first. Before confirmation is enabled, the exact bytes of the chosen file are copied to
  a private restore payload in `noBackupFilesDir`, and the copy (not the original) is validated, so the restore can
  finish after process death even when the original file or its permission is gone (AC-MG17, AC-MG18,
  [Restore payload](SYNC_PROTOCOL.md#restore-payload)). The payload is a private byte copy: it is never exported, shared
  or offered as a backup, and this format is unchanged. Only the synced sections, derived from the payload, are uploaded;
  they replace the account on the server before this device replaces its local data. The planner stays usable while
  the backup uploads: changes made after the confirmation are replayed onto the restored data, and only the changes
  made before it are discarded (AC-MG8, AC-MG14, AC-MG15). Every device-local section of the file, decoded from the
  payload, is applied on this device only, as a local restore does: `legacyChecklistTrips` and `legacyChecklistTripItems` (the trip tables),
  `editorDraft` (the editor draft with its items and removed items), `collapsedCategories`, `appPreferences` (the Show
  completed preference) and `reminderDelivery` (the delivered reminder marks, merged through the restore journal).
  The exception: a draft, the collapsed categories or Show completed that the user changed after confirming keeps the
  user's version, and a notice names the section of the file that was not applied (AC-MG16). If the payload is damaged
  after the server replace, the device-local sections keep this device's values and one notice names them (degraded
  mode, AC-MG18). Each restored series'
  `generatedThrough` becomes the account's value, so occurrences after it are generated again on every device, and
  rows that are not in the file are removed on every device. Cancel is possible until the server has replaced the
  account; a cancel, a refused commit or an interrupted upload keeps every local change.
- **Changes after the confirmation.** A change made after confirming wins where the backup has the value that this device
  had at the confirmation. Where they differ, the backup's value is shown and the later change waits in Conflicting
  changes, so the user decides (M35).
- **The automatic pre-migration backup** written before an existing installation's data is uploaded to an account is
  an ordinary backup file in app-private storage (version 4 when 3.1.0 makes it), from the same read as the upload
  ([SYNC_PROTOCOL](SYNC_PROTOCOL.md#upload-snapshot)). It is excluded from Android Auto Backup and deleted at logout;
  the copy the user exports is the user's own file. After the migration the Backup page offers the same file again under
  the copy of the tasks from before the device joined the account, until the logout. If it is found damaged before the
  device's data is replaced, a new one of the present data takes its place.
