**Outcome:** I read AGENTS.md, README, CLAUDE.md, the product docs, plan 001 with delta 003, the task decisions and clarifications, results 004–008, and the code under `apps/mobile`. I wrote no files and ran nothing. Below is one patch per document. Three markers are used:
- `[device: pending]`: needs an emulator run on API 26 or 36.
- `[host check: pending]`: waits for the coordinator's full `checkSharedSources build assembleAndroidDeviceTest` and lint. Nobody has run lint, `build` or `assembleAndroidDeviceTest` on the final content. The only count available is the test writer's 922 tests across 60 suites, 0 failures, on frozen fingerprint `c494fc0c…`.
- `[owner review]`: a default the owner has not approved.

Task-local IDs collide with existing ones. DECISIONS already uses C-4..C-13 and R-n for an earlier task, so the patch cites this task's critique as "trial-readiness critique C-n". It continues U-5..U-9 and S-05 as they are.

---

## 1. `docs/ROADMAP.md`

Replace the v1.1 table row:

```
| v1.1: Trial readiness | Implemented in code (D-32, D-37 to D-41): compact one-row week header; optional deadlines with due labels and ordering; inline due overview on the current week; daily/weekly recurrence; Inbox for tasks without a week; unfinished-task review and rescheduling; completion history; one local reminder per task; adaptive and themed launcher icon with the native splash (schema v3). Host-tested [host check: pending]; device evidence on API 26 and 36 [device: pending]. Remaining: spoken TalkBack walkthrough (deferred), owner review of the default copy and limits, remote deletion of the two merged branches (denied by the session permissions, still open) | None committed |
```

Replace the sentence "v1.1 is delivered in parts: … remain." in the paragraph under the table with:

```
v1.1 is delivered in one milestone: the header, deadlines, due overview and recurrence (schema v2) first, then Inbox, review, history, reminders and the icon and splash (schema v3). The owner's one-week trial follows the milestone and is not part of it.
```

## 2. `docs/PRODUCT_SPEC.md`

- Line 3: change "Updated 2026-12-05 for milestone v1.1" to "Updated 2026-12-06 for milestone v1.1".
- Heading: `## Milestone v1.1: Trial readiness`. Drop "(first part)". No file links to the old anchor.
- Replace the status sentence (line 30):

```
v1.1 follows v1 (D-32). The owner will start using Dayflow after the whole milestone, so the one-week trial comes after it. Status: implemented in code. FR-09 to FR-12 have host tests and emulator acceptance in `docs/tasks/2026-12-05-deadlines-recurrence/`. FR-13 to FR-17 have host tests only [host check: pending]; device evidence is in `docs/tasks/2026-12-06-trial-readiness/` [device: pending]. Spoken TalkBack is not checked. Acceptance criteria are AC-18 to AC-56 in the [V1 specification](V1_SPEC.md#milestone-11-trial-readiness).
```

- Add rows after FR-12:

```
| FR-13 | Inbox: a task can be saved without a week, found from a shortcut on the weekly planner and scheduled into a week with the same identity. A due Inbox task appears in the inline overview but in no category count (D-37). |
| FR-14 | Review: an explicit list of unfinished tasks from earlier weeks. The user selects some and moves them to a chosen week. Opening or dismissing it changes nothing (D-38). |
| FR-15 | History: every completed task newest first, grouped by local completion date, read from the task's current completion time (D-39). |
| FR-16 | One optional local reminder per task, separate from the deadline. A tap on its notification opens the task (D-40). |
| FR-17 | Adaptive and themed launcher icon and a native splash screen on the brand colour (D-41). |
```

- Delete the line "Follow-ups, recorded and not started: …".
- Scope boundary, replace the "Not in v1 (…)" paragraph's list:

```
Not in v1 (v1.1 adds deadlines, recurring tasks, Inbox, review, history and reminders; see above): daily view, date-specific scheduling beyond deadlines, priorities, projects, user-managed categories, search, automatic rollover, backup/restore, accounts, backend, synchronization, web, MCP, agent execution or iPhone delivery.
```

- Replace the closing v1.1 paragraph (line 48):

```
v1.1 keeps the weekly planner as the home screen. It still has no daily planning or Today screen, no networking or accounts, no notification actions or snooze, no more than one reminder per task and no reminder rules other than a time relative to a repeating task's due date.
```

## 3. `docs/V1_SPEC.md`

- In the status paragraph (line 82), append: "Trial-readiness part (Inbox, review, history, reminders, icon and splash): see [Trial-readiness part](#trial-readiness-part-ac-34-to-ac-56)."
- Replace line 111 ("Not part of this part of the milestone…") with:

```
Not in v1.1: notification actions or snooze, more than one reminder per task, recurrence rules other than daily and weekly, trash or undo, history search or export, bulk complete or delete in the review, and Inbox capture without a category (D-02 and D-27 still apply).
```

- Replace the last two sentences of "Release boundary" ("Milestone 1.1 is complete only after … remain.") with:

```
Milestone 1.1 is complete when its acceptance criteria pass; the owner's one-week trial follows it. Recorded so far: emulator acceptance for AC-18 to AC-33; host tests for AC-34 to AC-56 [host check: pending]. Not yet done: device acceptance of AC-34 to AC-56 on API 26 and 36 [device: pending], spoken TalkBack, and owner review of the P-21 and P-26 defaults.
```

- Add this new subsection after the AC-33 row and before "Not in v1.1", and add `AC-01 and AC-03 to AC-17 stay valid` to it:

````
### Trial-readiness part (AC-34 to AC-56)

Status: **implemented in code** (D-37 to D-41, P-23 to P-28). Host-test coverage is in the task audit `docs/tasks/2026-12-06-trial-readiness/` [host check: pending]. Device checks are marked below. Screen copy, the 24-hour missed-delivery window, the 50-alarm cap, the −6..+6 reminder window and the shortcut row (S-05) are defaults pending owner review.

**Inbox (D-37).** An Inbox task has no week (`week_start` NULL). "Add to Inbox" on the Inbox screen opens the editor with "No week · Inbox". The week-view Add path is unchanged. The editor offers "Move to Inbox" and "Schedule" only for tasks that repeat never and were never in a series. A repeat on an Inbox task sets the week containing the first due date. Week queries and category counts exclude Inbox tasks. An Inbox task due today or earlier appears in "Due today" or "Overdue (N)" on the current week, because deadlines are read across all weeks, and stays in Inbox. The Inbox lists unfinished tasks with a deadline first (earliest first), then undated ones, then a collapsed "Completed (N)".

**Review and rescheduling (D-38).** The review lists unfinished tasks whose week is before the current week, grouped by week, oldest first, with nothing preselected. Rows show "Repeats daily/weekly" for occurrences. Tapping a row toggles its selection. "Move N to…" opens a week chooser (This week, Next week, arrows) and moves the rows in one transaction. Only `week_start` and `updated_at` change; ID, notes, deadline, reminder, series link and occurrence date stay. A moved occurrence never regenerates. It counts as individually changed, so a later "This and following" edit from an earlier occurrence replaces it with a new row in its original week (trial-readiness critique C-7, consistent with U-2).

**History (D-39, U-6).** History is read from each task's current `completedAt`. Reopening removes the entry, completing again shows one entry at the new time and deleting removes it. Earlier completions of reopened or deleted tasks are not recorded, and nothing was backfilled. Rows show the title, "Category · HH:mm" (always 24-hour) and the plain due label for occurrences. Tapping a row opens the task; there is no completion control (trial-readiness critique C-12).

**Reminders (D-40).**

| Topic | Behaviour |
| --- | --- |
| What it is | One optional reminder per task, set in the editor's Reminder row (date picker, then time picker that follows the device's 12/24-hour setting). Stored as a local wall-clock date and time to the minute. It is independent of week and deadline. |
| Past times | A new or changed reminder in the past is rejected inline ("Choose a time in the future."). An unchanged reminder that has passed shows "(passed)". |
| Recurring tasks (U-5) | The series stores an offset of −6..+6 days from the due date plus a time. Each generated occurrence gets its own reminder. A reminder change asks the usual scope: "This occurrence" changes one row, any date allowed. "This and following", a new repeat or adding a repeat takes the template from the draft. A draft more than 6 days from its due date is rejected inline ("For a repeating task, choose a reminder within 6 days of the due date.") and by the repository before any write. A deadline-only split, or re-enabling a repeat, keeps the old offset and time unless the reminder was edited in that save (critique C-2 and C-14). Adopted rows keep their own reminder. Stop and delete-following remove later reminders. Catch-up rows whose reminder has passed never fire. |
| Notification permission | On Android 13 and later the system is asked once, when a reminder time is confirmed in the editor. Refusal still saves the reminder and shows "Notifications are off for Dayflow, so reminders won't appear." with a Settings button. The app never asks in a loop. |
| Exact or inexact (U-7, U-9) | `SCHEDULE_EXACT_ALARM`. Below Android 12 exact timing is always available. Where it is off (default on Android 14 and later), reminders use inexact alarms and may arrive up to an hour late. The editor shows "Reminders may arrive up to an hour late." with **Allow exact timing**, which opens the system page. Access is read again on every resume, so revoking it is handled on return. |
| Time zone and DST | A reminder fires at its wall-clock time in the zone the device is in when it is scheduled. A time skipped by clocks going forward fires the gap's length later (London 28 Mar 2027 01:30 fires at 02:30 BST). A repeated time uses the earlier one (25 Oct 2026 01:30 fires at 00:30Z). A zone change before firing reschedules it. A westward change after firing does not fire it again, because delivered values are recorded. |
| Missed reminders (C-14) | A reminder that was scheduled but missed is delivered once, at most 24 hours late, only after a boot, time-zone change or time change. Data changes, app start and resume never deliver late. An alarm that fires late follows the same 24-hour limit. A reminder that was never scheduled and has already passed is never delivered. |
| Completion, reopen, edit | Completing cancels the alarm and any showing notification. A past reminder fires only if the task is unfinished, still has that reminder value, has not been delivered and has not changed since the reminder time (A's rule for critique C-5). Side effect: editing, moving or completing and reopening a task after its reminder time, but before a late alarm arrives, counts as having seen it. A reopened task whose reminder has passed never fires. |
| Daily wake and generation | While any active series has a reminder template, one inexact alarm near 00:05 local time runs the check. Each check generates occurrences through today + 14 days, so a −6-day reminder exists before it is due even if the app is not opened. |
| Cap, offline, rechecks | At most the 50 earliest reminders are scheduled; each firing schedules the next. There is no `INTERNET` permission. Checks run after any data change, app start, resume, boot, app update, time-zone or time change, exact-permission change, alarm and the daily wake. |
| Notification | Channel "Reminders" (high importance), title the task title, text the due label or else the category name, one notification per task (tag = task ID). |

**Notification tap (trial-readiness critique C-6).** Tapping opens the task's editor in its week or Inbox. A deleted task shows "This task no longer exists." A tap while the editor has unsaved changes goes through "Discard changes?". The tap is handled only on a fresh launch or `onNewIntent`. Recreating the process or relaunching from Recents does not open it again.

**Launcher icon and splash (D-41).** The adaptive icon uses background #553249, the supplied foreground and the same drawable as the themed (monochrome) icon. The splash is #553249 with the emblem above centre and "Dayflow" beneath it, shown by the native splash with no delay or second splash.

| ID | Scenario and expected result | Status |
| --- | --- | --- |
| AC-34 | Every week shows an Inbox shortcut with the count of unfinished Inbox tasks (and Review N when above 0, and History). Inbox opens the Inbox and Back returns to the same week. AC-15's Add path is unchanged. | Host; screen [device: pending] |
| AC-35 | Inbox Add, category, editor "No week · Inbox", Save stores a NULL week. The task is in no week list or count and survives restart. Saving to No week from the weekly screen shows "Saved to Inbox." with Show. | Host; [device: pending] |
| AC-36 | Scheduling from Inbox (Schedule or the editor) assigns the week. ID, `createdAt`, title, category, notes, deadline, reminder and completion are unchanged, the row count is unchanged and the task has left Inbox. | Host |
| AC-37 | An Inbox task due today shows in "Due today", one due earlier in "Overdue (N)", on the current week. No category count includes it. Completing it from the overview takes one storage call. Editing it there returns to the browsed week. | Host |
| AC-38 | "No week" is unavailable while Repeat is not None and for any task linked to a series. The repository rejects a week-less repeating draft before writing. Choosing a repeat on an Inbox task shows and saves the week of the first due date. | Host |
| AC-39 | The Review shortcut counts unfinished tasks in earlier weeks (not Inbox, not completed) and is hidden at 0. The list is grouped by week, oldest first, with "Repeats …" on occurrences. Nothing is preselected. | Host |
| AC-40 | Opening the review, selecting, clearing and Back change no row, including `updatedAt`, and run no generation. | Host |
| AC-41 | Moving N selected tasks happens in one transaction. Exactly those rows change `week_start` and `updatedAt`. Rows deleted meanwhile are skipped. The snackbar reads "Moved N tasks to {range}" with Show. | Host |
| AC-42 | Moving a missed occurrence moves only that row, and later browsing, relaunch, date changes and a database reopen create no second row for that series and date. A later "This and following" edit from an earlier occurrence replaces it with a new ID in its original week. | Host |
| AC-43 | History lists every completed task (any week, Inbox, occurrences) newest first, grouped by local completion date, with local time and category. Tapping a row opens its editor; there is no completion control. | Host; screen [device: pending] |
| AC-44 | Reopening from the week view or Inbox removes the entry. Completing again shows one entry at the new time. Deleting removes it. Every time shown equals the stored `completedAt`. | Host |
| AC-45 | After the v2 to v3 upgrade, every previously completed task appears with its original `completedAt` and no other entries exist. | Host; in-place device upgrade [device: pending] |
| AC-46 | The Reminder row sets, changes and removes a reminder, stored to the minute. Changing the week or deadline keeps it, and the reverse. A new or changed past reminder is rejected inline with everything entered kept. For a repeating series a template reminder outside −6..+6 days is rejected inline and by the repository before writing. | Host |
| AC-47 | With permission, the notification is delivered. With exact access (API 26–30 always, API 36 after **Allow exact timing**) it arrives within ±1 min. A tap opens the task's editor. A deleted task gives "This task no longer exists." Recreation or relaunch from Recents does not reopen it. | Rules host-tested; delivery and tap [device: pending] |
| AC-48 | On API 33+ with permission refused, the reminder still saves, the Settings notice shows and nothing loops. Without exact access the notice reads "Reminders may arrive up to an hour late." and the reminder is still delivered. Revoking exact access and returning reschedules the alarms as inexact. | Notices host-tested; observed lateness [device: pending] |
| AC-49 | After edit, complete, reopen, delete, move, reboot, zone change, time change, update, start or resume, exactly the eligible reminders are scheduled. A completed, deleted or changed reminder never fires. A reopened task whose reminder has passed never fires. A task and reminder value fire at most once, including when an alarm races a check. | Host (Robolectric); reboot [device: pending] |
| AC-50 | A reminder fires at its wall-clock time in the current zone, with the London DST cases above. A westward change after firing does not fire again. Missed reminders are delivered once, at most 24 hours late, only after boot, zone or time change. | Host; [device: pending] |
| AC-51 | "This and following" with an edited reminder gives later occurrences that offset and time. "This occurrence" changes only that row. A deadline-only split and a restart keep the old offset and time; the edited row keeps its own reminder. Adopted rows keep theirs. Stop and delete-following remove later reminders. One date never has two alarms. With the app unopened for 10 days, a weekly series with a −1-day offset still delivers each reminder. | Host |
| AC-52 | The merged manifest has no `INTERNET` permission and every new flow works offline and survives a restart. | Debug merged manifest checked by implementer A; release manifest and offline restart [device: pending] |
| AC-53 | The adaptive icon shows on API 26 and 36, the themed icon on API 36 with themed icons on, and circle, squircle, rounded-square and teardrop masks do not clip it. The `MissingApplicationIcon` lint warning is gone. | [device: pending] [host check: pending] |
| AC-54 | A cold launch on API 26 and 36 shows #553249, the emblem above centre and "Dayflow" beneath, unclipped, then goes straight to the weekly planner. No keep-on-screen condition and no second splash. | [device: pending] |
| AC-55 | v2 to v3 and v1 to v3 upgrades keep every row, series field and ID. A pre-upgrade recurring series continues with no duplicates, also after a database reopen. `3.json` is committed and destructive fallback stays off. | Host; in-place device upgrade [device: pending] |
| AC-56 | The worked example passes on API 26 and 36: capture in Inbox (notes and deadline), schedule into last week, set a reminder about 3 min ahead, move to this week in the review (same ID, notes, deadline), notification delivered within ±1 min, tap opens the task, complete, History shows it under Today with its time. On API 36, exact timing is granted first through **Allow exact timing**. | Whole flow host-tested against the real repository and reconciler (`WorkedExampleIntegrationTest`); [device: pending] |
````

## 4. `docs/DATA_MODEL.md`

- Replace the status line:

```
Status: implemented local schema v3 (Room), updated 2026-12-06; v3 completes milestone v1.1 (D-37 to D-41; v2 is D-34 to D-36). It lives in `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/`. It is the on-device storage format, not a future API contract.
```

- In the Task table, replace the `weekStart` row and add a `reminderAt` row:

```
| weekStart | `week_start` | TEXT NULL | ISO-8601 date (`yyyy-MM-dd`) of the Monday of the assigned week (D-13), or NULL for an Inbox task (D-37, relaxes D-14 for Inbox only). The repository never stores NULL for a row linked to a series, and rejects a repeating draft with no week before any write |
| reminderAt | `reminder_at` | TEXT NULL | Local wall-clock reminder, `yyyy-MM-ddTHH:mm` (minute precision, so text order is time order). It is resolved to an instant only when scheduled, in the zone the device is in then; the repository never reads a time zone |
```

- Replace the "Indexes:" line start with: "Indexes: `index_tasks_week_start`; `index_tasks_due_date`; the UNIQUE `index_tasks_series_id_occurrence_date`; `index_tasks_completed_at`; `index_tasks_reminder_at`." and keep the NULL sentence.
- After the `completedAt` paragraph, replace its last sentence ("A dedicated completion event log is not part of v1.") with: "There is no completion log (U-6): history is read from the current `completed_at`, so reopening removes an entry, completing again shows the new time and deleting removes it. Existing completions keep their real times; nothing was backfilled."
- In the `task_series` table, add two rows before `created_at`:

```
| `reminder_offset_days` | INTEGER NULL | Reminder template: each generated occurrence's reminder is its due date plus this many days, −6..+6. Enforced by the repository, with no SQL CHECK |
| `reminder_time` | TEXT NULL | Template time of day, `HH:mm`. Both template columns are set or both are NULL |
```

- Append to the Series operations paragraph: "A split or restart keeps the old piece's reminder template unless the saved reminder itself changed (critique C-2, C-14). Moved or adopted rows keep their own `reminder_at`."
- Generation (P-18): append "Since v3 the Android reminder check also calls `prepareOccurrences(today, today + 14 days)` in the background (P-24), so reminders for recurring tasks keep coming without the app being opened. Rows can therefore exist two weeks ahead before the user browses there; the high-water mark and the unique index still prevent duplicates."
- Replace the "Week and due reads" first sentence's tail and add bullets under Storage and behavior:

```
- **Inbox, review and history reads.** `observeInbox` (`week_start IS NULL`, finished or not), `observeUnfinishedBefore(week)` (unfinished, `week_start` before the week, never Inbox, never generates) and `observeCompleted` (`completed_at IS NOT NULL`, newest first). The due overview already reads across all weeks, so a due Inbox task appears in it without changing any category count.
- **Move.** `moveTasks(ids, week?)` runs in one immediate write transaction. Only `week_start` and `updated_at` change, and only for rows not already there (D-17). Missing IDs are skipped. A null week for a series-linked row throws before any write.
- **Reminder reads.** `reminderCandidates` returns unfinished tasks with a reminder. `hasActiveReminderTemplate(today)` says whether any series with a template can still generate on or after today. The scheduled and delivered reminder records live in app-private SharedPreferences, not in the database.
```

- Migration policy: replace the first bullet with "The current schema is version 3. The exported JSON of each version is committed (`1.json`, `2.json`, `3.json`); identity hashes: v2 `00082b7445d88d81d02f0982c07b7168`, v3 `c053cff890f22db3d3b8bee53b2a56af`." After the "1 to 2" bullet add:

```
- **2 to 3 (implemented).** Room's generated `AutoMigration(2, 3)` (P-23). SQLite cannot drop NOT NULL, so Room rebuilds `tasks` in one transaction, copying every v2 column, with a nullable `week_start`, the new nullable `reminder_at` and the two new indexes, and adds `task_series.reminder_offset_days` and `reminder_time`. Existing rows keep every field and ID and get no reminder or template. Destructive fallback stays off. `TaskMigrationV3Test` builds a v2 file from `2.json` (split weekly chain, stopped daily series, completed rows, notes, deadlines), opens it with v3 and checks every field, history, generation without duplicates (also after a reopen) and that a split, reopen and complete still work; `TaskMigrationTest` takes v1 through 2 to 3. Host-tested [host check: pending]; an in-place upgrade on a device or emulator is not yet done [device: pending]. Once a device is on v3, an older APK cannot open its database.
```

- Replace "Future migrations" intro sentence: "Day assignment (v2) needs a defined relationship between optional planned days and weeks. v3 introduces managed category records. …" and delete the last paragraph ("No priority, project, day, reminder … not designed yet.") replacing it with: "No priority, project, day, account, agent assignment or remote version fields exist yet."

## 5. `docs/DECISIONS.md`

- Header date: "Updated 2026-12-06."
- D-14: append " **Superseded for the Inbox by D-37:** a task that is not part of a series may have no week."
- D-32: append " Delivered in the trial-readiness task (D-37 to D-41)."
- Add to the Confirmed table:

```
| D-37 | Inbox. A task may be saved with no week (`week_start` NULL) and scheduled later into a week with the same row and ID. This replaces "every task has a week" of D-14 for Inbox only: a task that repeats or belongs to a series always has a week. The weekly planner stays home, the Add fast path of D-27 is unchanged, and week and deadline stay independent. An Inbox task due today or earlier appears in the current week's "Due today" or "Overdue (N)" and in no category count. | Requested in the owner's trial-readiness prompt (2026-12-06). Implemented; host-tested [host check: pending]; device [device: pending]. |
| D-38 | Unfinished-task review. An explicit screen lists unfinished tasks from earlier weeks; the user selects some and moves them to a chosen week. Opening or dismissing it writes nothing. A move keeps ID, notes, deadline, reminder and series link. A moved occurrence is never regenerated and counts as individually changed (U-2), so "This and following" from an earlier occurrence replaces it. No automatic rollover and no bulk complete or delete. | Owner prompt (2026-12-06); the recurrence rule is the agent's reading of U-2 (trial-readiness critique C-7). Implemented; host-tested. |
| D-39 | Completion history (U-6). History is read from each task's current `completedAt`; there is no completion log. Reopening removes the entry, completing again shows one entry at the new time, deleting removes it. Known completions are kept and no time is invented. | Owner answer U-6, 2026-12-06 (clarifications.md). Implemented; host-tested. |
| D-40 | One local reminder per task, offline. Stored as a local wall-clock date and time; recurring tasks use a series-relative reminder (U-5): an offset within −6..+6 days of the due date plus a time, with the existing "This occurrence / This and following" scope. Exact timing uses `SCHEDULE_EXACT_ALARM` (U-7), re-confirmed after the delay was corrected to "up to about an hour late" without the grant (U-9, which supersedes the basis of U-7). | Owner answers U-5, U-7 and U-9, 2026-12-06. Implemented; rules host-tested; delivery on a device [device: pending]. |
| D-41 | Launcher icon and splash. The supplied vector geometry, an adaptive and a themed launcher icon on #553249, and the native splash with the emblem above centre and "Dayflow" beneath, with no delay or second splash. If the device shows the splash "D" clipped by the system mask, the whole mark is scaled uniformly to about 92% inside the resource (U-8); otherwise it ships as supplied. | Owner prompt and answer U-8, 2026-12-06. The shipped splash resource is unscaled and the clipping check is [device: pending]. |
```

- P-18: append the sentence from the DATA_MODEL generation patch ("Since trial readiness, the Android reminder check also calls …, see P-24.").
- Add to the Proposed defaults table (agent choices; the mapping to the task's S/C IDs is in each row):

```
| P-23 | Schema v3 and migration. `tasks.week_start` becomes nullable, `tasks.reminder_at` is added, indexes `index_tasks_completed_at` and `index_tasks_reminder_at` are added, and `task_series` gains `reminder_offset_days` and `reminder_time` (all nullable). The upgrade is Room's generated `AutoMigration(2, 3)`. Destructive fallback stays off. The offset range is enforced by the repository, with no SQL CHECK. Identity hash of `3.json`: `c053cff890f22db3d3b8bee53b2a56af`. | Follows P-17. SQLite cannot drop NOT NULL, so a hand-written migration would repeat Room's table rebuild. Host-tested [host check: pending]; in-place device upgrade [device: pending]. An older APK cannot open a v3 database. |
| P-24 | Reminder runtime. Reminder checks run in one `ReminderReconciler` under a mutex, for the reasons DataChanged (300 ms debounce), AppStart, Resume, Boot, PackageReplaced, TimeZoneChanged, TimeChanged, ExactPermissionChanged, AlarmFired and DailyWake. Each check generates occurrences through today + 14 days, plans alarms (one per task, at most 50, exact when allowed, otherwise `setAndAllowWhileIdle`), cancels stale alarms and notifications, and sets or cancels one inexact daily wake near 00:05 while an active series has a reminder template (trial-readiness critique C-1). The scheduled and delivered records are in SharedPreferences. The alarm receiver's check, post and "mark delivered" run in the same mutex (critique C-4). **Missed reminders (C-14):** delivered once, at most 24 hours late, only for Boot, TimeZoneChanged and TimeChanged; other checks never deliver late. A reminder whose time just passed is "forgotten" by the plan, which keeps it in the scheduled record (up to 24 hours) so a later boot can still deliver it, and leaves its pending alarm alone. **Passed reminders (critique C-5 as built):** a reminder posts, from its alarm or as a missed one, only when the task is unfinished, its reminder still equals the alarm's value, that value is not recorded as delivered, it is at most 24 hours late and the task's `updatedAt` is not after the reminder time. Side effect: editing or moving a task after its reminder time counts as having seen it. A time that does not exist in a DST gap fires the gap's length later; an ambiguous time uses the earlier instant. | Keeps stale and duplicate notifications from firing. Proposed defaults [owner review]: the 24-hour window, the 50 cap, the daily wake time. Host-tested (31 reminder tests by implementer A plus 5 by the test writer; 922 host tests reported by the test writer) [host check: pending]. Delivery, Doze and phone-maker battery limits [device: pending] (not tested on an emulator). |
| P-25 | Reminders on repeating tasks. A series template of offset −6..+6 days plus time; a changed reminder counts as a series change and asks the scope; a draft beyond the window is rejected inline and by the repository. A deadline-only split and a restart keep the old template unless the saved reminder changed (critique C-2, extended to restart by C-14); adopted rows keep their own `reminder_at` (critique C-8). | Keeps a weekly task reminding after splits. C-14's restart extension and the window are defaults for owner review. |
| P-26 | Entry points and screens. **S-05:** a row of three assist chips at the top of the weekly list (above the due overview): "Inbox N", "Review N" (hidden at 0) and "History". The editor's Week row shows "No week · Inbox" with Schedule, and Change also offers "Move to Inbox" (not for repeating or series tasks). Review rows toggle selection on tap. History has no completion control (critique C-12) and shows times as 24-hour `HH:mm`. The Add button on the Inbox is the round plus button named "Add to Inbox". A bell marks rows with a future reminder. All new screen copy is an implementation default. | The shortcut row changes no confirmed layout (D-33). Not owner-approved [owner review]. Host-tested for state and rows; rendering [device: pending]. |
| P-27 | Branding and launch. `androidx.core:core-splashscreen` 1.2.0 (critique C-13: keep it) gives one splash configuration from API 26 to 36 and the post-splash theme switch, with no custom splash code. The launcher foreground is 94 by 54 viewport units, at most 31.2 dp from centre against the 33 dp safe radius; the supplied splash mark's "D" corner lies about 4.5 dp outside the 96 dp splash mask by geometry. The notification small icon is a 24 dp white emblem. | Geometry only. Clipping, masks and cold launch are [device: pending]; lint's `MissingApplicationIcon` should be gone [host check: pending]. |
| P-28 | Notification tap (critique C-6). The notification carries an explicit `MainActivity` intent with `dayflow://task/{id}`. `MainActivity` handles it in `onCreate` only for a fresh launch that did not come from Recents, and always in `onNewIntent`; a handled request is cleared and not saved. The manifest also declares an exported `dayflow://task` VIEW filter that the notification does not need; any app can use it, and it only opens that task in the editor. | Prevents the tap opening again after recreation. The VIEW filter was requested in the implementation brief; remove it if not wanted [owner review]. |
```

## 6. `docs/DESIGN.md`

- After the "Milestone v1.1 UI status" paragraph, insert:

```
**Trial-readiness UI status.** Implemented in `commonMain` and the Android app, with host tests of the state and row logic only: the shortcut row, the bell, the Inbox, Review and History screens, the week chooser, the editor's Week and Reminder rows with their notices, and the launcher icon and splash. Their layout is an implementation default pending owner review (S-05, P-26, P-27), not an approved target. The icon and splash geometry comes from the owner's assets in `docs/branding/`. **Not done:** device and visual acceptance on API 26 and 36 (screens, notices, icon masks, themed icon, cold launch, splash clipping) [device: pending]; spoken TalkBack (deferred).
```

- In the weekly planner table, insert a row before "Due overview" and extend the task-row row:

```
| Shortcut row (S-05, P-26) | The first item of the scrolling list on every week, above the due overview and also above the loading and failed states. Three assist chips: "Inbox N" with an inbox icon, "Review N" with no icon (hidden at 0) and "History" with a history icon. Spoken as "Inbox, 3 tasks". |
```

Task row: append "A small bell icon after the title marks a task with a future reminder; it refreshes when the list redraws."

- Add this section before "Color, type and dimensions":

```
## Inbox, Review, History and week chooser (P-26)

The three screens share one frame: the Damson bar with Back and the screen title over the Iris panel, as in the editor. System Back returns to the week. An open editor is drawn over the screen it was opened from and closes back to it.

| Screen | Content |
| --- | --- |
| Inbox | Title "Inbox". A flat list: unfinished tasks with a deadline first (earliest first), then undated ones. Each row has a checkbox, category icon and name and a "Schedule" text button. A collapsed "Completed (N)" section follows. A round plus-only button named "Add to Inbox". Empty: "Nothing in your Inbox. Tasks without a week appear here." |
| Review | Title "Unfinished from earlier weeks"; groups by week range, oldest first. Each row has a selection checkbox named "Select “{title}”" (never a completion control) and "Repeats daily/weekly" on occurrences; tapping the row toggles it. "Select all" and "Clear" at the top and a pinned "Move N to…" button (reads "Move to…" and is disabled at 0). Empty: "No unfinished tasks in earlier weeks." |
| History | Title "Completed"; groups "Today", "Yesterday", "Fri 4 Dec 2026". Rows show the title, "Work Tasks · 14:32" and the plain due label for occurrences. A tap opens the task; no checkbox or swipe. Empty: "No completed tasks yet." |
| Week chooser | Sheet "Move to week" with "This week" and "Next week" chips, previous and next arrows around the range, and a "Move" button that reads "Moving…" while busy. Success: "Moved N tasks to {range}" with Show. Failure: "Couldn't move the tasks." with Retry. |

Editor additions: the Week row reads "No week · Inbox" with **Schedule** for an Inbox task; **Change** also offers **Move to Inbox**, except for tasks that repeat or belong to a series. A **Reminder** row follows Repeat and precedes Delete: the value is "None" or "Fri 11 Dec 2026, 09:00" (plus " (passed)" for an unchanged passed reminder) with **Set reminder**, or **Change** and **Remove**. The date picker is Monday-first and reused; the time picker follows the device's 12/24-hour setting. Inline errors: "Choose a time in the future." and "For a repeating task, choose a reminder within 6 days of the due date." Notices: "Notifications are off for Dayflow, so reminders won't appear." with **Settings**, and "Reminders may arrive up to an hour late." with **Allow exact timing**. Messages: "Saved to Inbox." with Show, "This task no longer exists." and "Couldn't open the task." with Retry.

## Launcher icon and splash (D-41, P-27)

- **Launcher icon.** Adaptive: background #553249, the supplied foreground (three descending lines and one checkmark beside the lower two) and the same drawable as the monochrome layer for themed icons on Android 13 and later. The art stays inside the 33 dp safe radius, so no mask should clip it [device: pending: circle, squircle, rounded square and teardrop; API 26 has no shape overlays, so rely on geometry there].
- **Splash.** Native, on #553249 in light and dark, with the supplied mark (emblem slightly above centre, "Dayflow" in large white lettering beneath) and no icon background. It runs from the platform on API 31 and later and through core-splashscreen on API 26–30, then switches to the app theme with no keep-on-screen condition. The supplied mark is unscaled; whether the "D" is clipped on API 31 and later, and so whether the 0.92 scale of U-8 is applied, is [device: pending].
```

- In "Before approving an implementation", add item 6: "Trial readiness: check the shortcut row, Inbox, Review (select, move, snackbar), History, the editor's Week and Reminder rows with both notices, and a reminder notification and its tap, on API 26 and 36; the launcher icon under several masks and as a themed icon; and a cold launch with a screen recording [device: pending]."

## 7. `docs/ARCHITECTURE.md`

- Status paragraph: append "Milestone v1.1 is now complete in code: Inbox, review, history, one local reminder per task (schema v3, `AutoMigration(2, 3)`), the launcher icon and the native splash. Host tests pass [host check: pending]; device evidence is [device: pending]."
- Repository table, add rows: `observeInbox()`, `observeUnfinishedBefore(week)`, `observeCompleted()` (flows, shown in D-37..D-39 orders); `moveTasks(ids, week?)` → `MoveTasksResult(moved, missing)`; and the repository-only reads `reminderCandidates()`, `observeReminderCandidates()`, `hasActiveReminderTemplate(today)`. Change `editTask`'s description to include "reminder". Add to `TaskOperations` mention in Screen state: "observe week, due, inbox, unfinished-before and completed, get, move, prepare occurrences, create, edit, complete, reopen, delete".
- In "Android construction", replace the last sentences: "The database declares `AutoMigration(1, 2)` and `AutoMigration(2, 3)`, so the builder registers no migration and still has no destructive fallback."
- Add to Screen state:

```
- **Destinations.** `PlannerDestination` (Week, Inbox, Review, History) is part of `WeeklyPlannerUiState`, so it survives rotation; a fresh process opens on Week. The editor is drawn over the current destination. The ViewModel adds Inbox and review observations, a history observation that runs only while History is shown, review selection, a week chooser (`WeekChooserState`, one guarded `moveTasks` call per confirm), reminder editing (`DatePickerPurpose.Reminder`, `ReminderError`, `ReminderNotice`) and `openTaskFromReminder(id)`. The pure helpers `plannerShortcuts`, `inboxRows`, `reviewRows`, `historyRows` and `formatReminder` carry the logic that host tests cover. `saveScopeChoice` counts a reminder change as affecting both scopes.
- **Platform slots.** `App(tasks, backHandler, dateChangeEffect, reminderAccess, openTaskRequest, onOpenTaskRequestHandled)`. `reminderAccess` supplies a `ReminderAccessController` (notification access Allowed, Denied or NotRequested; whether exact timing is allowed; actions to request notifications and open the two settings pages). `rememberIs24HourFormat()` is an `expect` composable (`TimeFormat.kt`) that only the time picker uses.
```

- Add a new section after "Screen state":

```
### Reminder runtime (Android)

Pure rules live in shared code (`task/Reminder.kt`): wall-clock resolution with DST rules, the series template and its window, `ReconcileReason` and `planReminders`, which returns schedule, deliver-now, cancel and forget sets. Everything that touches the platform is in `composeApp/src/androidMain/.../reminder` and `androidApp`, so Robolectric can test it.

| Piece | Role |
| --- | --- |
| `ReminderReconciler` | One mutex. `reconcile(reason)` generates occurrences through today + 14 days, plans, cancels and sets alarms, replaces the scheduled record (a just-passed reminder that may still fire is kept for up to 24 hours), delivers missed reminders for Boot, TimeZoneChanged and TimeChanged only, cancels notifications of finished or deleted tasks, and sets or cancels the daily wake. `deliverFromAlarm(id, value)` checks, posts, marks delivered and reconciles under the same mutex. |
| `ScheduledReminderStore` | SharedPreferences maps of scheduled and delivered values, written with `commit()`. |
| `ReminderAlarms` | One immutable `PendingIntent` per task (`dayflow-reminder://task/{id}`) and one for the daily wake (`dayflow-reminder://daily`); `setExactAndAllowWhileIdle` when allowed, otherwise `setAndAllowWhileIdle` (also the fallback on `SecurityException`). |
| `ReminderAlarmReceiver` | Not exported. Alarm and daily-wake actions run in `goAsync`. |
| `ReminderRescheduleReceiver` | Exported only for system broadcasts: boot, package replaced, time zone, time, exact-alarm permission change. It only starts a check. |
| `ReminderNotifications` | "Reminders" channel (high importance), post and cancel by task tag, and the list of showing notifications. |
| `ReminderHost` | Interface implemented by `DayflowApplication`; gives the receivers the process-wide reconciler. |
| `DayflowApplication` | Observes the reminder candidates in a background scope, debounced 300 ms: the first emission runs AppStart, later ones DataChanged. Also builds the notification intent. |
| `MainActivity` | Owns the splash install, the permission launcher, the settings intents, reading notification and exact-alarm state into the access controller (refreshed on every resume, with a Resume check) and the open-task request. It parses the intent only for a fresh launch not from Recents and in `onNewIntent` (`openTaskIdFrom`), keeps the request in saved state until `App` reports it handled. `App` and the ViewModel own what the request does (week or Inbox, discard prompt, "no longer exists") and when to ask for notifications (once, when a reminder time is confirmed). |

Dependencies: `androidx.core:core-splashscreen` 1.2.0 in `androidApp` only (`installSplashScreen()` before `super.onCreate`, `Theme.Dayflow.Starting`, `postSplashScreenTheme` `Theme.Dayflow`). Permissions: `POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED`; no `INTERNET`. Reminder delivery on a device, Doze and phone-maker battery limits are [device: pending].
```

- Source layout: under `androidMain/` add "reminder runtime, `TimeFormat.android`"; under `androidHostTest/` add "reminder receivers, reconciler and the worked-example integration test".
- "Android wiring" paragraph: replace "it also sets light status-bar icons … `Theme.Dayflow` gives a dark launch window in dark mode." with "it installs the native splash, sets light status-bar icons for the plum header, and passes the reminder access controller and open-task request to `App`. The manifest sets `adjustResize`; `Theme.Dayflow.Starting` is the launch theme and `Theme.Dayflow` (with a dark variant) follows it."

## 8. `docs/IMPLEMENTATION_PLAN.md`

Replace the one-line description under "3b" and add a status block:

```
## 3b. Milestone v1.1: Trial readiness

Adds the compact week header, deadlines, due overview and recurrence (schema v2, D-32 to D-36, AC-18 to AC-33) and Inbox, review, history, one local reminder per task and the launcher icon and splash (schema v3, D-37 to D-41, AC-34 to AC-56). The one-week trial follows the milestone.
```

After the existing "Not verified" bullet add:

```
- **Trial-readiness part (implemented, task audit `docs/tasks/2026-12-06-trial-readiness/`).** Schema v3 with `AutoMigration(2, 3)`; Inbox, move/review, history, reminders (reconciler, store, receivers, daily wake) and the icon and splash. **Verified:** 922 host tests across 60 suites, 0 failures, reported by the test writer on the frozen snapshot [host check: pending: coordinator's full `build`, lint and `assembleAndroidDeviceTest`]. **Not verified:** device evidence on API 26 and 36 (in-place upgrade, worked example, reminder delivery and tap, exact and inexact timing, launcher masks, themed icon, splash clipping, cold launch) [device: pending]; spoken TalkBack (deferred); Compose rendering of the new screens (host tests cover state and rows only); owner review of the P-26 defaults. **Rollback:** once a device database is v3, an older APK cannot open it.
```

## 9. `README.md`

- Status paragraph: after "…swipe actions)." add: "Milestone v1.1 is implemented in code: compact header, deadlines, due overview, recurrence, Inbox, review and rescheduling, completion history, one local reminder per task, an adaptive and themed launcher icon and a native splash (schema v3). Host tests pass [host check: pending]; device evidence for the new flows is not yet recorded [device: pending]."
- Documentation table, Data model row: "Implemented local schema v3 and storage rules".
- Pinned versions table, add a row: `| androidx.core:core-splashscreen | 1.2.0 | Native splash from API 26 to 36 (androidApp only); latest stable 1.x |`
- Project layout: add to `composeApp`: "`src/androidMain` holds the reminder runtime (`app.dayflow.reminder`)"; to `androidApp`: "`MainActivity` installs the splash and handles reminder permissions and open-task intents; resources include the launcher icon and splash drawables."
- Using the planner: append:

```
Above the category list, the shortcut row opens **Inbox** (tasks without a week; "Add to Inbox", "Schedule" and a collapsed Completed section), **Review** (unfinished tasks from earlier weeks; select some and "Move N to…" a chosen week) and **History** (completed tasks, newest first; tap to open). In the editor, **Reminder** sets one notification per task (date, then time). On Android 13 and later Dayflow asks for notification permission once. Without exact-alarm access (default on Android 14 and later) a notice says reminders may arrive up to an hour late, with **Allow exact timing**. The app needs no network.
```

- Local database: change "Room database" paragraph to say "schema version 3" and add: "The reminder scheduling record is in app-private SharedPreferences. Upgrading to v3 is non-destructive; an older APK cannot open a v3 database."
- Expected build output, replace the Lint bullet: "`OldTargetApi` reflects the intentional targetSdk 36. `MissingApplicationIcon` should no longer appear now that the app has an icon [host check: pending: confirm on the final lint run]."
- Leave the line-91 "last verified" sentence unchanged until the coordinator's full build; replace its numbers then.

## 10. `AGENTS.md`

Replace the first Scope sentence's v1.1 clause and the follow-up sentence:

```
Build only the active release: v1, an offline Android weekly planner with fixed categories, plus milestone v1.1 ([roadmap](docs/ROADMAP.md), D-32, D-37 to D-41), which adds a compact week header, optional deadlines, an inline due overview, daily/weekly recurrence, an Inbox for tasks without a week, unfinished-task review with rescheduling, completion history, one local reminder per task, and the launcher icon and native splash. Do not add a daily planning or Today screen, account screens, networking, MCP, web, category management or agent execution. Worca is development tooling, not an app runtime dependency.
```

(This removes "Its follow-ups … are not started.") Add one Architecture bullet: "Keep reminder scheduling, alarms, notifications and permissions in Android code (`composeApp/src/androidMain/.../reminder` and `androidApp`); shared code holds only the pure planning rules and the access contract."

## 11. `CLAUDE.md`

Replace the sentence that begins "The first weekly planner UI … TalkBack is outstanding." with:

```
The weekly planner UI (week navigation, grouped list, task editor, completion, deletion and swipe actions) is implemented. So is milestone v1.1: compact header, deadlines, due overview and recurrence (schema v2; host and emulator checks in the task audit) and, in the trial-readiness task, Inbox, review and rescheduling, completion history, one local reminder per task, and the launcher icon and native splash (schema v3). The trial-readiness part has host tests [host check: pending]; its device evidence on API 26 and 36 is [device: pending]. Spoken TalkBack is outstanding. There is still no daily planning or Today screen, networking or accounts. Development orchestration is repository-local; the app has no dependency on Claude or Worca.
```

---

## Code versus result disagreements (the code wins)

1. **`ReminderPlan.forget` KDoc** in `task/Reminder.kt` (line 122) says forgotten entries are removed from the scheduled record. `ReminderReconciler.reconcileLocked` writes `plan.forget` back into the record, as implementer A said. Plan 003 section 4.4 ("Past entries are dropped for every reason except the missed-delivery ones") is outdated for the same reason. The patch follows the code. The KDoc repair is already an open item.
2. **Plan 003 on completing:** it says completing removes the entry from the scheduled record. The code removes it at the next data-change check, when the task stops being a candidate. The `updatedAt <= reminder time` rule closes the gap between those two points.
3. **C-5 side effect:** plan 003 does not mention it. In code, any change after the reminder time (edit, move, complete and reopen) suppresses a late or missed delivery. Documented in V1_SPEC and P-24.
4. **History time format:** the plan says "local time". The code always uses 24-hour `HH:mm`, and only the time picker follows the device setting (B's deviation).
5. **Review row tap:** the plan is silent. The code toggles selection.
6. **"Add to Inbox":** the code uses a round plus button with that accessible name, not an extended button with text.
7. **Exported `dayflow://task` VIEW intent filter:** it is in the manifest, but the notification uses an explicit intent, so it is not needed (A said so). `onCreate` and `onNewIntent` honour it for any caller. I recorded it in P-28 for owner review.
8. **Splash resource:** `dayflow_splash_mark.xml` has only translate groups, so it is unscaled. U-8's 0.92 scale is not applied, and whether it is needed depends on a device screenshot.
9. **`ReminderAccessController`:** plan 001 listed `is24Hour`. Plan 003 and the code dropped it, and `TimeFormat` is the only source.
10. **Test counts:** result 005 reports 821 tests, result 008 reports 922. The README's 636 is stale. None of these is a coordinator-run build.
11. **Test writer's claim:** result 007 says `TaskMigrationTest` was not edited. Implementer A changed it mechanically (expected user version 3). This does not affect the docs.
12. **Not run by anyone:** lint, full `build` and `assembleAndroidDeviceTest`. Result 006 also notes the acceptance harness still calls `App(tasks, backHandler)` and is uncompiled. Lint's `MissingApplicationIcon` disappearing is therefore unverified.

## Claims marked `[device: pending]`

- Cold launch to the planner with no second splash, on API 26 and 36, including a launcher-icon tap (AC-54).
- Launcher icon masks and the themed icon on API 36, and the API 26 default shape (AC-53).
- Splash "D" clipping on API 31 and later, and whether the 0.92 scale of U-8 is applied (D-41, P-27).
- In-place v2 to v3 upgrade of a real install with a split recurring series (AC-45, AC-55, P-23).
- Reminder delivery within ±1 min with exact timing, notification tap and relaunch behaviour, the inexact case with its observed lateness, permission denial, and revoke-then-resume (AC-47, AC-48).
- Reboot delivery, time-zone and time changes, and `dumpsys alarm` showing one alarm per task plus the daily wake (AC-49, AC-50, P-24).
- The worked example on API 26 and 36 (AC-56).
- Rendering and layout of the shortcut row, bell, Inbox, Review, History, week chooser, Reminder row and notices (AC-34, AC-35, AC-43, DESIGN).
- AC-52 for the release manifest and an offline restart. The debug merged manifest was checked by implementer A.
- Doze and phone-maker battery restrictions are not testable on an emulator.

## Claims marked `[host check: pending]`

The final `checkSharedSources build assembleAndroidDeviceTest` result, the test counts, lint including `MissingApplicationIcon`, and the final-content verification of the host-tested ACs.

## Remaining ambiguity

- **Numbering:** D-37..D-41 and P-23..P-28 are my split of the plan's "P-23..P-26" (the draft's implementation defaults). Renumber if you prefer fewer entries.
- **Ownership of D-37 and D-38:** I treated them as confirmed by the owner's prompt, with the details as agent defaults. If you want only U-5..U-9 as owner-confirmed, move those two rows into the Proposed table.
- **S-05, copy, the 24-hour window, the 50 cap, the ±6 window and C-14 (restart rule, missed-delivery reasons):** still defaults for owner review. They are marked that way.
- **Remote branch deletion:** shown in ROADMAP as an open item. It is a task housekeeping matter, so you can drop it from there and keep it only in the task audit.
- **Shortcut chip look:** I described the visible look from the code (`AssistChip`). The design target is the same S-05 default.
