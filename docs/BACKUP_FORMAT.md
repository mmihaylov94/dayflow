# Dayflow backup format

> **Final, format version 2** of the manual backup in [V2_SPEC](V2_SPEC.md) section 5, covering v2 sections 3
> (managed categories and preferences) and 4 (goals). This build writes version 2 and reads versions 1 and 2. The
> committed fixtures are compatibility promises: `backup-v2-populated.json` (SHA-256 pinned) and the legacy
> `provisional-v1-populated.json`, which must keep restoring.

The code is in `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/backup/` (`BackupFormat`, `BackupSnapshot`,
`BackupCodec`, `BackupUpgrade`, `BackupValidation`, the frozen version 1 classes in `v1/`) with the Room side in `data/RoomBackupStore.kt` and `data/BackupDao.kt`.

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
  "formatVersion": 2,
  "provisional": false,
  "createdAt": "2026-12-13T10:15:00Z",
  "app": { "versionName": "1.0", "versionCode": 1 },
  "roomSchemaVersion": 13,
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
| `categories` | The managed catalog (`categories`): id, name, icon key, position, timestamps; at least one |
| `collapsedCategories` | `[{"categoryId"}]`: the planner's collapsed categories |
| `appPreferences` | `[{"key", "value"}]`: only the backed-up keys (`show_completed`, `true`/`false`); device state such as the pending-restore marker is never exported |
| `goals` | Every goal: id, name, kind (`numeric` or `linked_tasks`), `targetHundredths`, `currentHundredths` (amounts as whole hundredths), unit, timestamps |

Task and draft rows also carry `goalId` (null when unlinked).

Rows are column-faithful copies of the Room schema v13 rows, with camelCase names and the stored primitive values:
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

## Strictness

- Decoding is strict: every key of the envelope, of `app`, of `counts`, of every row and of `editorDraft` must be
  present with the right JSON type (a string, a whole number, `true`/`false`, a list, an object; nullable values as
  an explicit `null`). An unknown key, an unknown section, a missing section or a quoted number is rejected. Data is
  never dropped silently.
- **Per-version decoding.** A file is decoded strictly with the classes of its own `formatVersion`: a version 1 file
  with a version 2 key (for example `goalId`) is rejected, and every version 2 section and field is mandatory in a
  version 2 file. A version 1 file is then upgraded (`upgradeV1`): the six default categories (seeded ids, names,
  icons and order, timestamped with the file's `createdAt`), no collapsed categories, no preferences, no goals and
  no goal links. The registry is `BackupSection` (`requiredSince`).
- **Validation rejects exactly what the app's read paths would fail on, and nothing more**, so any database the app
  can read restores and nothing restores that it cannot read. It reuses the app's own mapping functions. Checked:
  ids non-blank and unique per section; the database's own uniqueness rules ((series, occurrence date), one item per
  linked task, one trip per list, draft id 1); hard links (task to series with an occurrence date, subtask to task,
  series subtask to series, list item to list, task and series to category, task to goal, collapsed category to
  category, draft items to a draft row); the catalog (at least one category, non-blank names, names unique by the
  app's name key, so a Cyrillic case variant is a duplicate); preferences (only backed-up keys, `true`/`false`);
  goals (known kind, non-blank name, target 0.01 to 999,999,999.99, a whole-number target for `linked_tasks`, current
  0 to the maximum, unit null or non-blank); task values the task read parses (category, content mode and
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

## Version rule

- Any change to sections or fields bumps `formatVersion`. A reader accepts `MIN_READ_VERSION..VERSION` (1 to 2).
- A newer file (3 or later) is refused as "made by a newer version of Dayflow"; an older one (0) as "no longer
  supported".
- An older supported file is decoded with its frozen classes and upgraded on the decoded model by explicit step
  functions (`upgradeV1`) before validation.
- An export is decoded and validated again before it is written; a database that would not restore is refused
  ("unrestorable") and nothing is written.

## Integrity and its limits

- The SHA-256 and the counts detect corruption and accidental edits (a file cut short, a changed byte, a hand edit
  that forgot the digest). They do not detect deliberate tampering: there is no key, so anyone can recompute them.
- A file cut short is reported as incomplete; malformed JSON that looks complete as damaged.

## Restore

- The whole file is read, decoded and validated before anything is written; the preview shows its counts and the
  restore needs explicit confirmation.
- The replacement is one database transaction: every table is emptied, the backup's rows are inserted, a
  pending-restore marker is written and every table's count is checked. Repository writes that started before the
  restore are rejected after it (the data epoch advances when the restore commits). Any failure inside the transaction rolls everything back, and after process death the
  next start recovers the previous data. Once confirmed, a restore is not cancelled part-way: it ends fully replaced
  or unchanged. There is no merge.
- The delivered-mark record becomes, per task, the value equal to the restored task's reminder, otherwise this
  device's value, otherwise the backup's. The reminder check then runs without delivering missed reminders: restored
  future reminders are scheduled once and restored passed reminders this device never scheduled are not posted.
- The reminder work after the commit is journaled. If it does not finish (the process dies, or it fails), the next
  reminder check, alarm or boot finishes it and the planner shows a one-time "Backup restored" notice; a failure is
  retried on the next check.
- If notifications are off while the restored data has an unfinished task with a future reminder or an active series
  reminder template, the result says "restored, notifications unavailable"; that is never a failed import.

## Known limitations

- Unencrypted (owner decision for this version).
- Integrity is not authenticity (see above).
- If the app process dies while the save picker is open, the result is ignored and the empty file the system created
  may remain; Dayflow never deletes a document the user chose.
- If a write fails part-way, the chosen file may hold partial content. The export reads the file back and reports a
  failure unless it holds exactly the written bytes.
- An export whose file would exceed the 20 MiB restore limit is refused before anything is written; the empty file the save picker already created stays where the user chose to save it.
- If the activity is destroyed (not a configuration change, for example with "Don't keep activities") while Restoring,
  a newly created planner may reload the pre-restore task draft and write it back after the restore.

## Recovering your data

1. Profile → Backup and restore → Export backup, and save the file somewhere private (a folder you control, a USB
   drive or a private cloud folder). Make a new backup after important changes.
2. To restore, open Profile → Backup and restore → Restore from backup and choose the file. Check the counts in the
   preview, tap "Replace data…", then confirm "Replace data". Everything currently in Dayflow on this device is
   replaced, including any unsaved task draft.
3. Notification and alarm permissions are not in the backup. If "Data restored" asks you to allow notifications, or
   says "Notifications are off for Dayflow, so reminders won't appear.", allow them so reminders appear.
4. If the file is reported damaged or incomplete, copy it again from where you kept it, or use an older backup.
