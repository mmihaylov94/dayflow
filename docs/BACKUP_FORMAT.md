# Dayflow backup format

> **Provisional.** This is format version 1 of the manual backup in [V2_SPEC](V2_SPEC.md) section 5. It is not
> final: it may change before v2 sections 3 (managed categories and visibility preferences) and 4 (goals) are
> integrated. Files written by this build are intended to stay restorable after the format is finalized, but that is
> not guaranteed until then. The committed fixture (`provisional-v1-populated.json`) is a test aid, not a
> compatibility promise.

The code is in `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/backup/` (`BackupFormat`, `BackupSnapshot`,
`BackupCodec`, `BackupValidation`) with the Room side in `data/RoomBackupStore.kt` and `data/BackupDao.kt`.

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
  "formatVersion": 1,
  "provisional": true,
  "createdAt": "2026-12-13T10:15:00Z",
  "app": { "versionName": "1.0", "versionCode": 1 },
  "roomSchemaVersion": 11,
  "counts": { "tasks": 0, "taskSeries": 0, "taskChecklistItems": 0, "seriesChecklistItems": 0, "lists": 0,
    "listItems": 0, "legacyChecklistTrips": 0, "legacyChecklistTripItems": 0, "editorDraft": 0,
    "editorDraftItems": 0, "editorDraftRemovedItems": 0, "reminderDelivery": 0 },
  "payloadSha256": "<64 lowercase hex digits>",
  "payload": "<the payload JSON text, embedded as a string>"
}
```

- `format` identifies a Dayflow backup. `formatVersion` is the version rule's number (below). `provisional` is
  written `true` by this build; the reader accepts either value.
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

Rows are column-faithful copies of the Room schema v11 rows, with camelCase names and the stored primitive values:
strings as stored (dates `yyyy-MM-dd`, reminders `yyyy-MM-ddTHH:mm`, times `HH:mm`, stable catalog ids), instants as
epoch milliseconds, booleans as stored. Copying rows rather than domain objects keeps legacy values lossless.

### Not included

- The scheduled-alarm record and the alarms themselves: they are device state. After a restore the reminder check
  cancels this device's alarms for tasks that are gone or changed and schedules the restored ones.
- Notification and exact-alarm permissions, the permission-request bookkeeping, notification channel settings and
  showing notifications.
- In-memory screen state (expansion choices, the collapsed overview, the selected week).
- Derived state: checklist progress counts, display order, occurrences beyond `generatedThrough`, the reminder plan.
- Categories (a fixed catalog in code until section 3), visibility preferences and goals (not persisted yet). The
  "settings" part of the V2 acceptance criteria is not applicable until section 3.

## Strictness

- Decoding is strict: every key of the envelope, of `app`, of `counts`, of every row and of `editorDraft` must be
  present with the right JSON type (a string, a whole number, `true`/`false`, a list, an object; nullable values as
  an explicit `null`). An unknown key, an unknown section, a missing section or a quoted number is rejected. Data is
  never dropped silently.
- **Absent-section rule.** Every version 1 section is a core section: a file without it is rejected. A section added
  by a later version is optional for files of earlier versions and gets a documented default when missing (for
  example, a missing `categories` section would mean the seeded catalog with the existing ids, a missing
  `visibilityPreferences` section the defaults, and a missing `goals` section no goals). None exists yet; the
  registry is `BackupSection`.
- **Validation rejects exactly what the app's read paths would fail on, and nothing more**, so any database the app
  can read restores and nothing restores that it cannot read. It reuses the app's own mapping functions. Checked:
  ids non-blank and unique per section; the database's own uniqueness rules ((series, occurrence date), one item per
  linked task, one trip per list, draft id 1); hard links (task to series with an occurrence date, subtask to task,
  series subtask to series, list item to list); task values the task read parses (category, content mode and
  priority ids, the week, planned day and, in a series, occurrence dates, the reminder `yyyy-MM-ddTHH:mm` and the
  planned time `HH:mm`); series values the task read and occurrence generation parse (the repeat rule with its
  weekdays, which must be ascending day numbers 1 to 7 and present exactly for the `weekdays` rule, the anchor,
  start, until and generated-through dates, the reminder template with both parts or neither, an offset of −6 to +6
  days and a whole-minute time, the planned time, and the category, content mode and priority ids that generation
  copies into tasks); and a list's kind. Not checked, restored unchanged: values the app tolerates or normalizes (a
  non-Monday week, an occurrence date on a task without a series, an unreadable draft, which loads as no draft),
  dangling soft links (`linkedTaskId`, template provenance, the draft's task and conversion ids, orphan trip rows),
  delivery marks for tasks not in the file or with unreadable values (the device record skips them and the next
  reminder check prunes the rest) and text lengths.

## Version rule

- Any change to sections or fields bumps `formatVersion`. A reader accepts `MIN_READ_VERSION..VERSION` (both 1 now).
- A newer file is refused as "made by a newer version of Dayflow"; an older one as "no longer supported".
- The rule for future versions: once `MIN_READ_VERSION` is below `VERSION`, an older supported file will be upgraded
  on the decoded model by explicit step functions before validation. None exists while both are 1.
- Intended at finalization (after sections 3 and 4, not decided yet): bump to version 2 with `MIN_READ_VERSION = 1`
  and an upgrade step that fills the new sections' absent defaults, set `provisional` to false, freeze a renamed final
  fixture and add the permanent compatibility test.

## Integrity and its limits

- The SHA-256 and the counts detect corruption and accidental edits (a file cut short, a changed byte, a hand edit
  that forgot the digest). They do not detect deliberate tampering: there is no key, so anyone can recompute them.
- A file cut short is reported as incomplete; malformed JSON that looks complete as damaged.

## Restore

- The whole file is read, decoded and validated before anything is written; the preview shows its counts and the
  restore needs explicit confirmation.
- The replacement is one database transaction: every table is emptied, the backup's rows are inserted and every
  table's count is checked. Any failure inside the transaction rolls everything back, and after process death the
  next start recovers the previous data. Once confirmed, a restore is not cancelled part-way: it ends fully replaced
  or unchanged. There is no merge.
- The delivered-mark record becomes, per task, the value equal to the restored task's reminder, otherwise this
  device's value, otherwise the backup's. The reminder check then runs without delivering missed reminders: restored
  future reminders are scheduled once and restored passed reminders this device never scheduled are not posted.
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
- The format is provisional (see the top of this page).

## Recovering your data

1. Profile → Backup and restore → Export backup, and save the file somewhere private (a folder you control, a USB
   drive or a private cloud folder). Make a new backup after important changes.
2. To restore, open Profile → Backup and restore → Restore from backup and choose the file. Check the counts in the
   preview, tap "Replace data…", then confirm "Replace data". Everything currently in Dayflow on this device is
   replaced, including any unsaved task draft.
3. Notification and alarm permissions are not in the backup. If "Data restored" asks you to allow notifications, or
   says "Notifications are off for Dayflow, so reminders won't appear.", allow them so reminders appear.
4. If the file is reported damaged or incomplete, copy it again from where you kept it, or use an older backup.
