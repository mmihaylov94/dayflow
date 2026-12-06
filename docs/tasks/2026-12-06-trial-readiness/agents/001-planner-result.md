**Outcome:** I've drafted the full plan below. It needs the owner's answers to five product questions (Q1–Q5) before it can be finalized. I wrote no files and ran no commands. The plan has three phases: one implementer first, then two implementers with separate files and a test writer.

## 1. Goal and exclusions

**Goal.** Finish milestone v1.1 (D-32) in one PR to `main`. That covers five deliverables:
1. Inbox.
2. Review of unfinished tasks from earlier weeks, with rescheduling.
3. Completion history.
4. One optional local reminder per task.
5. The approved adaptive and themed launcher icon plus the native splash screen.

It also needs schema v3 with a migration that loses nothing, tests, device evidence on API 26 and API 36, and documentation of what actually shipped. The weekly planner stays the home screen. Tasks due today stay inline (D-35), and the category-first add button keeps its fast path (D-27).

**Excluded:**
- A Today or daily screen, networking, accounts or sync.
- Notification actions (Complete, Snooze), snooze itself, more than one reminder per task, and reminders set relative to the deadline.
- Recurrence rules other than daily and weekly.
- Trash or undo. Deletion stays physical (D-16).
- History search, filters or export.
- Bulk complete or delete in the review, and any automatic rollover.
- Widgets, category management, iOS, and Inbox capture without a category (D-02 and D-27 still apply).
- The spoken TalkBack walkthrough (deferred by the owner).

## 2. Current behavior

- **Every task must have a week.** `Task.weekStart` and `TaskDraft.weekStart` cannot be null (`task/Task.kt:81,108`), and `week_start` is `TEXT NOT NULL` (`data/TaskEntity.kt:33`). D-14 says "unscheduled tasks are outside v1".
- **Database version 2** uses `AutoMigration(1, 2)` (`data/DayflowDatabase.kt:23-28`), identity hash `00082b74…7168` (`schemas/.../2.json`).
- **Completion data.** Only `completed_at` exists. Reopening sets it to NULL (`TaskDao.kt:113-116`) and deletion removes the row (`TaskDao.kt:118`).
- **The due overview already reads across all weeks:** `completed_at IS NULL AND due_date <= :date` (`TaskDao.kt:60`). Inbox tasks will appear in it once the week can be empty.
- **`TaskOperations` is missing some calls.** It has no move or get (`data/TaskOperations.kt:30-52`), although `TaskRepository` already has `getTask` and `moveTask` (`TaskRepository.kt:110,191`).
- **UI shape.** There is a single ViewModel. The editor is a full-screen state, and there is no navigation library (`App.kt:61-118`).
- **Manifest.** It has no icon, no permissions and no receivers. The theme is plain `android:Theme.Material…` (`AndroidManifest.xml`, `res/values*/themes.xml`). Lint reports `MissingApplicationIcon` (README:197).
- **`MainActivity`** listens for time, date and time-zone changes only while it is started (`MainActivity.kt:51-70`). `DayflowApplication` creates the repository lazily.
- **Dependencies.** `composeApp` androidMain has only sqlite-framework (`composeApp/build.gradle.kts:52-54`). There is no androidx.core or activity dependency there.

**What existing v2 data can establish for history:** for each task that is completed right now, exactly one instant, which is its latest completion. It cannot establish earlier completions of tasks that were reopened, completions of deleted tasks, or anything about reopened tasks. Nothing will be backfilled or made up.

## 3. Requirements, choices and open decisions

**Confirmed (from prompt 001 and decisions D-01..D-36, P-21 a–c):**
- Inbox capture without a week, findable from the planner, and scheduled later without recreating the task.
- The add-button fast path is unchanged. Week and deadline stay independent. How a due Inbox task appears in the overview is defined and tested.
- The review is explicit. Opening or dismissing it changes nothing, and moving a task keeps its ID, notes and deadline. Moving one occurrence never moves the series and never creates a duplicate.
- A chronological history that includes recurring occurrences. Known completions are kept and no times are invented.
- One reminder per task that can be set, changed or removed, and is separate from the deadline. A notification tap opens the right task. Refusing notification permission is handled without errors. Reminders are rechecked after edit, complete, reopen, delete and restart. Recurrence and time-zone behavior are defined so no stale or duplicate notification fires. The app stays offline.
- The supplied icon and splash geometry, adaptive and themed icons, the native splash with no delay and no second splash, and checks for mask clipping.
- Migrations that keep all data, the worked example, a recurring task tested across the upgrade, and device evidence on API 26 and API 36.

**Implementation choices I made (recorded as proposed defaults P-23..P-26 for review):**
- Schema v3 through AutoMigration.
- Reminders stored as a local wall-clock date and time.
- Reminder checking done by a single Android component.
- Exact alarms with an inexact fallback (subject to Q4).
- core-splashscreen.
- A small, platform-specific record of which reminders are scheduled and which have been delivered.

**Open product decisions:** Q1–Q5 in section 5.

## 4. Draft plan

### 4.1 User journeys

| # | Journey |
| --- | --- |
| J1 | Week view → Add → category → editor with the viewed week → Save. Unchanged (AC-15). |
| J2 | Week view → Inbox entry → Inbox → "Add to Inbox" → category → editor with Week "No week · Inbox" → Save. The task is listed in Inbox and in no week. |
| J3 | Inbox → a task's "Schedule" (or editor Week → Schedule) → week chooser → the task moves to that week with the same row and ID. |
| J4 | Week view → Review entry (count) → tasks grouped by earlier week → select some → "Move N to…" → choose a week (current week by default) → confirm → snackbar "Moved N tasks to {range}" with Show. Back makes no changes. |
| J5 | Week view → History → tasks grouped by local completion date, newest first → tap to edit, or untick the checkbox to reopen. |
| J6 | Editor → Reminder → Set (date picker, then time picker) → Save. If notifications haven't been asked for yet on API 33+, the system asks once at this point. The notification fires → tap → the task's week (or Inbox) opens with its editor. |
| J7 | Cold launch → native splash → weekly planner, with nothing in between. |

### 4.2 How the features interact

| Combination | Rule |
| --- | --- |
| Inbox and week | Inbox means `week_start` is NULL. Week queries exclude it, so no category count includes it. The editor's "No week" option appears only when Repeat is None **and** the task was never part of a series (`occurrence == null`). The repository rejects anything else before writing. |
| Inbox and deadline | Independent. An Inbox task due today or earlier appears in "Due today" or "Overdue (N)" on the current week, adds to no category count, and stays in Inbox. Completing it from the overview takes one storage call. Editing it from the overview returns to the week being browsed. |
| Inbox and recurrence | An occurrence can never go to Inbox. Choosing a repeat on an Inbox task sets the week to the one containing the first due date, shown in the editor before Save. |
| Inbox and reminder | Allowed. The reminder is unaffected by scheduling the task. |
| Inbox and history | Completed Inbox tasks appear in History and in a collapsed "Completed (N)" section of Inbox. The Inbox count shows unfinished tasks only. |
| Review: what is included | Unfinished tasks with `week_start` before the current Monday. Inbox and completed tasks are excluded. Each occurrence of a recurring task is its own row, labelled "Repeats weekly/daily". Nothing is preselected. |
| Review and recurrence | Moving changes only `week_start` and `updated_at` on the selected rows. The series, `occurrence_date` and `due_date` stay the same. Generation is keyed by (series, occurrence date) plus a high-water mark that is never lowered, so a moved occurrence is never generated again and nothing is duplicated. The target week may then hold this missed occurrence and that week's own occurrence. They are two different rows with different due dates. |
| Review and reminder or deadline | Both are kept unchanged. |
| Review: no writes | Opening, selecting and Back write nothing. They don't call `prepareOccurrences` either. |
| History, reopen, complete again | History is read from `completed_at` (Q3a). Reopening removes the entry. Completing again shows exactly one entry with the new time. Deleting removes it. |
| History and recurrence | Each completed occurrence is its own entry, with its plain due label (C-4). |
| Reminder and completion | Completing cancels the alarm and any notification already showing. Reopening re-arms the reminder only if its time is still ahead (or within the missed-delivery rule below). |
| Reminder and delete or move | Deleting cancels it. Moving to another week, to Inbox or through the review leaves it unchanged. Changing the deadline leaves it unchanged, and the reverse also holds. |
| Reminder and recurrence (Q2a) | The series template stores the offset in days from the due date plus a time of day. Each generated row gets reminder = its due date + offset at that time. Changing the reminder on an occurrence asks for the scope like the other series fields. "This occurrence" changes only that row. "This and following" splits the series as it does today (U-2), regenerating later rows, which get new IDs. Old alarms are cancelled because the record of scheduled reminders no longer matches. Catch-up rows with reminders already in the past never fire. |
| Time zone and DST | A reminder fires at its stored wall-clock time in the zone the device is in at that moment, matching how D-14 treats dates. A time that doesn't exist because clocks went forward fires the same length of time later (London, 28 Mar 2027, 01:30 fires at 02:30 BST). A time that occurs twice because clocks went back uses the earlier one. |
| Stale or duplicate notifications | At fire time, the receiver reloads the task. It posts only if the task exists, is unfinished, its `reminderAt` still equals the value carried by the alarm, and that value hasn't already been delivered. The notification tag is the task ID, so posting again replaces rather than adds. A record of delivered values stops a second firing after a westward time-zone change. |
| Missed reminders (default, owner review) | A reminder that was scheduled but missed (device off, a jump forward in time zone or clock) is delivered once at the next chance (boot, zone change or app start) if it is at most 24 hours late. Older ones are dropped. A reminder that was never scheduled and is already past is never delivered. |

### 4.3 Schema v3 and migration

- **`tasks` table:**
  - `week_start` can be NULL (index kept).
  - New column `reminder_at TEXT NULL`, stored as local `yyyy-MM-ddTHH:mm` (minute precision, sorts correctly as text).
  - New indexes `index_tasks_completed_at` and `index_tasks_reminder_at`.
- **`task_series` table (only with Q2a):** new columns `reminder_offset_days INTEGER NULL` and `reminder_time TEXT NULL` (`HH:mm`). Either both are set or neither; the repository enforces that.
- **No history table** with Q3a.
- **Migration.** Room's generated `AutoMigration(2, 3)`, following the P-17 precedent. A change from NOT NULL to nullable makes Room rebuild `tasks` inside one transaction and copy every column. A hand-written migration would have to do the same rebuild itself (SQLite can't drop NOT NULL), so it adds nothing. Destructive fallback stays off. `3.json` is committed and its identity hash recorded in DATA_MODEL and the P-23 entry after the build.
- **Migration tests (Robolectric):**
  - A v2 database built from the `2.json` SQL, containing: a weekly series split into two linked pieces, with a completed occurrence, a stopped piece and real `generated_through` values; a one-off task with a deadline; a completed one-off; notes absent and multi-line. Opened with v3, every field must match, IDs are unchanged, `reminderAt` and the template reminder are null, and `user_version` is 3.
  - After that, `prepareOccurrences` continues the series with exactly one row per grid date, a "This and following" edit still works, and reopening the database creates no duplicates.
  - The existing v1 test now upgrades through 2 to 3.

### 4.4 Reminder architecture

- **Storage.** Local wall-clock date and time on the task row. An instant is worked out only at scheduling time, using the current zone. The repository still never reads a time zone.
- **Shared code (commonMain, pure), `task/Reminder.kt`:**
  - `LocalDateTime.resolveReminderInstant(zone)`: forward shift for missing times, earlier offset for repeated times.
  - `planReminders(candidates, now, zone, previouslyScheduled, delivered, limit = 50, lateWindow = 24.h): ReminderPlan(schedule, deliverNow, cancel)`.
  - Template helpers that compute the offset and time from a draft and apply them to a date.
- **Repository additions (not part of `TaskOperations`):** `reminderCandidates()` and `observeReminderCandidates()`, which return unfinished tasks that have a reminder.
- **Android code (composeApp androidMain, package `app.dayflow.reminder`), so Robolectric can test it.** It uses platform APIs only (AlarmManager, NotificationManager, PendingIntent), with no new dependency:
  - `ReminderReconciler`: guarded by a mutex. It first calls `prepareOccurrences(today, end of next week)` so recurring reminders keep coming even when the app isn't opened. Then it plans, compares with what was scheduled before, cancels and sets alarms, posts reminders due under the missed rule, and cancels notifications showing for tasks that are finished or gone.
  - `ScheduledReminderStore`: SharedPreferences maps of task ID to scheduled value and to delivered value.
  - `ReminderAlarmReceiver`: not exported. Uses `goAsync`.
  - `ReminderRescheduleReceiver`: exported only for system broadcasts the OS protects (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `TIMEZONE_CHANGED`, `TIME_SET`, `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`). All it does is start a check, which is safe to repeat.
  - `ReminderNotifications`: a "Reminders" channel (high importance, a default) and the post and cancel calls.
  - `ReminderHost`: an interface implemented by `DayflowApplication`. It provides the repository, the reconciler and the open-task intent.
- **Alarms.**
  - One PendingIntent per task, identified by data URI `dayflow-reminder://task/{id}` and created with `FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT`.
  - When exact alarms are allowed (always on API 26–30), use `setExactAndAllowWhileIdle(RTC_WAKEUP)`. Otherwise use `setAndAllowWhileIdle`.
  - At most 50 alarms are scheduled at once, far under the platform's 500 per-app cap. Each firing triggers a check, which schedules the next ones.
- **Permissions.**
  - `POST_NOTIFICATIONS` is requested at runtime on API 33+, only when a reminder's time is confirmed. A refusal still saves the reminder. The editor then shows a notice with a Settings button. The app never asks repeatedly; it leaves that limit to the system.
  - Exact alarms per Q4: `SCHEDULE_EXACT_ALARM`, which is denied by default on new installs of apps targeting API 33+ on Android 14+ (API 34+). In that case, show the notice "Reminders may arrive a few minutes late" with an "Allow exact timing" button.
  - `RECEIVE_BOOT_COMPLETED`. No `INTERNET`.
- **When reminders are rechecked:**
  - Every time the candidate query re-emits, through a collector in the Application's own scope. This covers edit, complete, reopen, delete, move, split and generation.
  - App start, which also covers updates and recovery after a force-stop.
  - Boot, package replaced, time-zone change, time change, and a change to the exact-alarm permission.
  - After each alarm fires.
- **Opening the task from a notification.**
  - The content intent opens `MainActivity` with `dayflow://task/{id}` (`singleTop`, handled in `onCreate` and `onNewIntent`). The intent is consumed so rotation doesn't handle it again.
  - `MainActivity` holds the request and passes it to `App`. `App` calls `viewModel.openTaskFromReminder(id)`, which goes through `getTask`:
    - The task exists: select its week, or Inbox, and open its editor. A dirty editor goes through the existing "Discard changes?" prompt first.
    - The task is gone: snackbar "This task no longer exists."

### 4.5 Launcher icon and splash screen

**Launcher icon.**
- `res/mipmap-anydpi/ic_launcher.xml` and `ic_launcher_round.xml` contain an `<adaptive-icon>` with:
  - background `@color/dayflow_brand` (#553249)
  - foreground `@drawable/dayflow_launcher_foreground` (the supplied XML, unchanged)
  - `<monochrome>` using the same drawable, for themed icons on API 33+; older versions ignore it.
- minSdk 26 supports adaptive icons, so no PNG fallback and no `-v26` qualifier are needed.
- **Fit inside the mask.** The canvas is 108 dp over a 180-unit viewport (0.6 dp per unit). The artwork is 94 × 54 units with strokes and caps, which is 56.4 × 32.4 dp. Its farthest point from the center is 51.96 units, or 31.2 dp, against the 33 dp radius of the safe zone. That leaves a 1.8 dp margin, so no mask shape clips it.

**Splash screen.**
- Dependency `androidx.core:core-splashscreen` (latest stable 1.x, pinned).
- `Theme.Dayflow.Starting` (parent `Theme.SplashScreen`) sets:
  - `windowSplashScreenBackground` to #553249 in both light and dark
  - `windowSplashScreenAnimatedIcon` to `@drawable/dayflow_splash_mark`
  - no icon background
  - `postSplashScreenTheme` to `Theme.Dayflow`
- `installSplashScreen()` runs before `super.onCreate`. There is no keep-on-screen condition, no splash activity and no splash drawn in Compose.
- On API 31+ the platform draws it. On API 26–30 the library emulates it through the window background.

**Fit inside the splash mask.** The canvas is 288 dp over a 320-unit viewport (0.9 dp per unit). An icon with no background is masked to a 192 dp circle (radius 96 dp, about 106.7 units).

| Element | Distance from center | Result |
| --- | --- | --- |
| Emblem | at most 71 units, 64 dp | fits |
| Lower right of the "w" | 104.1 units, 93.7 dp | fits, 2.3 dp to spare |
| Top corners of the letters | about 89–91 dp | fit |
| Lower-left corner of the "D" | (−97.8, +53.9) units = 111.6 units = **100.5 dp** | **about 4.5 dp outside**: the bottom ~10 dp of the D's left edge would be clipped on API 31+ |

To fit, the art needs a uniform scale of at most 0.955. Device screenshots decide (Q5). How the library draws this on API 26–30 must be checked on the API 26 device.

**Notification icon.** A 24 dp white status-bar icon drawn from the same emblem path (a design default).

### 4.6 UI (design defaults for owner review unless noted)

**Planner.**
- A row of shortcuts at the top of the scrolling list on every week, above the due overview: "Inbox N", "Review N" (shown only when N > 0) and "History". Placement depends on Q1.
- Rows with a future reminder show a small bell.
- Saving into Inbox shows "Saved to Inbox." with Show.

**Editor.**
- Week row:
  - No week: shows "No week · Inbox" with a Schedule button, which sets the current week and opens the arrows.
  - With a week, Change opens the arrows plus "Move to Inbox", unless the task repeats or is linked to a series.
- New Reminder row after Repeat and before Delete:
  - Value "None" or "Fri 11 Dec 2026, 09:00", with "Set reminder"/"Change" and "Remove".
  - The date picker (Monday-first, reused) defaults to the due date or today. The Material 3 time picker defaults to 09:00 and follows the device's 24-hour setting through an expect/actual.
  - A new or changed reminder in the past shows "Choose a time in the future." A reminder that passed and wasn't changed is shown with "(passed)".
  - Notices as in section 4.4.

**Inbox screen.**
- Damson header with Back and "Inbox".
- A flat list: unfinished tasks with a deadline first (earliest first), then undated tasks (oldest first). Each row shows its category icon and name, and has a "Schedule" text button.
- A collapsed "Completed (N)" section.
- Add button "Add to Inbox".
- Empty state: "Nothing in your Inbox. Tasks without a week appear here."

**Review screen.**
- Title "Unfinished from earlier weeks". Rows grouped by date range, oldest first.
- Each row has a selection checkbox with accessible name "Select {title}". It is never a completion checkbox.
- "Select all"/"Clear", and a pinned button "Move N to…" that opens the week chooser.
- Empty state: "No unfinished tasks in earlier weeks."

**Week chooser sheet.** Title "Move to week", "This week" and "Next week" chips, arrows with the date range, and a Move button.

**History screen.**
- Title "Completed". Groups "Today", "Yesterday", "Fri 4 Dec 2026".
- Rows show the title, category and local time ("Work Tasks · 14:32"), plus the due label for occurrences. A checked checkbox reopens the task, and tapping opens the editor.
- Empty state: "No completed tasks yet."

**Notification.** Title is the task title. Text is the due label if there is one, otherwise the category.

**Navigation.**
- A `destination` value (Week, Inbox, Review, History) is kept in the ViewModel, so it survives rotation; a fresh process opens on Week.
- System Back from Inbox, Review or History returns to Week.
- The editor returns to wherever it was opened from.
- New icons (inbox, history, notifications) are copied from Material path data with source comments, as in P-12.

### 4.7 New acceptance criteria (continuing from AC-34)

| ID | Testable result |
| --- | --- |
| AC-34 | On every week the planner shows an Inbox entry with the count of unfinished Inbox tasks. It opens Inbox, and Back returns to the same week. AC-15's Add path is unchanged, with the same taps and the viewed week. |
| AC-35 | Inbox Add → category → editor showing "No week · Inbox" → Save stores `week_start` NULL. The task is in Inbox, in no week list or count, and survives a restart. Saving to No week from the weekly screen shows "Saved to Inbox." with Show. |
| AC-36 | Scheduling from Inbox (Schedule or the editor) assigns the chosen week. ID, `createdAt`, title, category, notes, deadline, reminder and completion are unchanged. The row count is unchanged and the task has left Inbox. |
| AC-37 | An Inbox task due today shows in "Due today", and one due in the past shows in "Overdue (N)", on the current week. No category count includes it. Completing it from the overview updates the overview and Inbox after one storage call. Editing it there returns to the week being browsed. |
| AC-38 | "No week" is unavailable while Repeat is not None and for any task linked to a series. The repository rejects a week-less repeating draft before writing. Choosing a repeat on an Inbox task shows and saves the week containing the first due date. |
| AC-39 | The Review entry counts unfinished tasks in weeks before the current one (not Inbox, not completed) and is hidden at 0. The list is grouped by week, oldest first. Occurrences are labelled "Repeats …". Nothing is preselected. |
| AC-40 | Opening the review, selecting, clearing and Back change no row, including `updatedAt`. No generation runs. |
| AC-41 | Moving N selected tasks to the chosen week (current by default, any week allowed) happens in one transaction. Exactly those rows change `week_start`/`updatedAt`, keeping ID, notes, deadline, reminder and category. Rows deleted in the meantime are skipped. The snackbar reads "Moved N tasks to {range}" with Show. |
| AC-42 | Moving a missed occurrence moves only that row. Its series, `occurrenceDate` and `dueDate` are unchanged. Later browsing, relaunch, a date change and a database reopen create no second row for that series and date. |
| AC-43 | History lists every completed task (any week, Inbox, occurrences) newest first, grouped by local completion date, showing the local time and category. |
| AC-44 | Reopening removes the entry. Completing again shows exactly one entry at the new time. Deleting removes it. Every time shown equals the stored `completedAt`. |
| AC-45 | After the v2 to v3 upgrade, every task that was already completed appears with its original `completedAt`. No other entries exist. |
| AC-46 | The editor's Reminder row can set, change and remove a reminder, stored as local date and time to the minute. Changing the week or deadline keeps the reminder, and the reverse also holds. A new or changed reminder in the past is rejected with an inline error and everything entered is kept. |
| AC-47 | With permission, the notification shows at the stored local time on API 26 and API 36 (within ±1 min when exact alarms are allowed). A tap opens that task's editor in its week or Inbox. A deleted task gives "This task no longer exists." |
| AC-48 | On API 33+ with permission refused, the reminder still saves, the notice offers Settings, nothing crashes and nothing asks again in a loop. Without exact-alarm access, the notice shows and the reminder is still delivered, possibly late. |
| AC-49 | After editing the time, completing, reopening, deleting, moving, rebooting, changing the time zone, changing the time, updating the app and starting the app, exactly the eligible reminders are scheduled. A reminder that was completed, deleted or changed never fires. A given task and reminder value fire at most once. |
| AC-50 | A reminder fires at its wall-clock time in the current zone. London 28 Mar 2027 01:30 fires at 02:30 BST. On 25 Oct 2026, 01:30 fires at 00:30Z (the earlier of the two). A zone change before firing reschedules it. A westward change after firing doesn't fire it again. Missed-delivery rule: at most once, at most 24 hours late. |
| AC-51 | (Q2a) Setting a reminder with "This and following" gives later generated occurrences the same offset and time. "This occurrence" changes only that row. Stop or delete-following removes the later reminders. Catch-up rows with past reminders never fire. A split never leaves two alarms for one occurrence date. |
| AC-52 | The merged manifest has no `INTERNET` permission, and every new flow works offline and survives a restart (extends AC-10 and AC-31). |
| AC-53 | The adaptive icon (#553249 background, the supplied foreground, the same drawable as monochrome) shows on API 26 and API 36. The themed icon shows on API 36 when themed icons are on. Circle, squircle, rounded-square and teardrop masks don't clip it. The `MissingApplicationIcon` lint warning is gone. |
| AC-54 | A cold launch on API 26 and API 36 shows #553249, the emblem above center and "Dayflow" beneath, unclipped, then goes straight to the weekly planner. There is no keep-on-screen condition and no second splash. |
| AC-55 | v2 to v3 and v1 to v3 upgrades keep every row and series field and every ID. A recurring series that existed before the upgrade continues with no duplicates. `3.json` is committed and destructive fallback stays off. |
| AC-56 | The worked example passes on API 26 and API 36: capture in Inbox (with notes and a deadline), schedule it into last week, set a reminder about 3 minutes ahead, move it to this week in the review (same ID, notes and deadline), the notification is delivered, the tap opens the task, complete it, and History shows it under Today with the completion time. |

AC-01 and AC-03 to AC-33 stay valid. D-14's "every task has a week" is replaced only for Inbox (a new decision once the owner answers).

### 4.8 Code map and file ownership

**Phase 1: implementer A works alone (domain, schema and interfaces).**
- `task/Task.kt`: `weekStart: WeekStart?` and `reminderAt: LocalDateTime?` on `Task` and `TaskDraft`.
- `task/Reminder.kt` (new) and `task/TaskResults.kt`: `MoveTasksResult(moved, missing)`.
- `data/TaskEntity.kt`, `TaskSeriesEntity.kt`, `DayflowDatabase.kt` (v3), `TaskDao.kt`, `TaskMapping.kt`, `TaskRepository.kt`, `TaskOperations.kt`.
- `schemas/.../3.json` and `commonTest/testing/FakeTaskOperations.kt`.
- Only the mechanical compile fixes needed in `planner/*` for a nullable week.
- The settled `App` parameters in section 4.9.

**Join J1:** host build green with `3.json` generated.

**Phase 2: in parallel, with no shared files.**
- **Implementer A (Android runtime and branding):**
  - `composeApp/src/androidMain/kotlin/app/dayflow/reminder/*`
  - `androidApp`: `AndroidManifest.xml`, `DayflowApplication.kt`, `MainActivity.kt`, and `res/` (`mipmap-anydpi/*`, `drawable/dayflow_launcher_foreground.xml`, `drawable/dayflow_splash_mark.xml`, `drawable/ic_stat_dayflow.xml`, `values/colors.xml`, `values*/themes.xml`, `values/strings.xml`)
  - `gradle/libs.versions.toml` and `androidApp/build.gradle.kts`
- **Implementer B (shared UI):**
  - `App.kt`
  - `planner/`: `PlannerUiState.kt`, `WeeklyPlannerViewModel.kt`, `PlannerRows.kt`, `WeeklyPlannerScreen.kt`, `TaskEditorScreen.kt`, `EditorScope.kt` (reminder counts toward the scope question), `PlannerText.kt`, `PlannerIcons.kt`, `WeekLabels.kt`
  - New files: `InboxScreen.kt`, `ReviewScreen.kt`, `HistoryScreen.kt`, `WeekChooserSheet.kt`, `ReminderTimePickerDialog.kt`, `InboxRows.kt`, `ReviewRows.kt`, `HistoryRows.kt`, `TimeFormat.kt` (expect) and `androidMain/.../planner/TimeFormat.android.kt`
- **Test writer** (test files only; starts at J1):
  - `androidHostTest`: v2-to-v3 migration with a recurring chain, Inbox, move and review, history, repository reminders and series templates, `ReminderReconciler` and receivers (Robolectric shadow AlarmManager and NotificationManager), and a worked-example integration test.
  - `commonTest`: `ReminderTest` (DST cases), pure tests for the rows, and ViewModel tests for Inbox, review, history and reminder after **J2**, when B's state API is in.

**Join J3:** everything green, then independent review, then the device route.

### 4.9 Settled interfaces

```kotlin
// TaskOperations additions
fun observeInbox(): Flow<List<Task>>
fun observeUnfinishedBefore(week: WeekStart): Flow<List<Task>>
fun observeCompleted(): Flow<List<Task>>          // completedAt desc, then id
suspend fun getTask(id: TaskId): Task?
suspend fun moveTasks(ids: Set<TaskId>, week: WeekStart?): MoveTasksResult
// Precondition (IllegalArgumentException, before any write): week == null for a series-linked row;
// a draft with weekStart == null and a repeat; a series-linked row edited to weekStart == null.

// App
fun App(
    tasks: TaskOperations,
    backHandler: PlatformBackHandler,
    dateChangeEffect: PlatformDateChangeEffect = {},
    reminderAccess: PlatformReminderAccess = { NoReminderAccess },
    openTaskRequest: TaskId? = null,
    onOpenTaskRequestHandled: () -> Unit = {},
)
typealias PlatformReminderAccess = @Composable () -> ReminderAccessController
// ReminderAccessController(notifications: Allowed|Denied|NotRequested, exactTiming: Boolean, is24Hour: Boolean,
//   requestNotifications, openNotificationSettings, openExactAlarmSettings)
```

### 4.10 Dependencies

- Add `androidx.core:core-splashscreen` (stable 1.x, pinned) to `androidApp`. It is the documented way to get one splash setup from minSdk 26 up to 36 and to switch to the main theme afterwards.
- Nothing else. Reminders use platform APIs. The time picker comes from Compose Material 3, which the app already has.

## 5. Questions for the owner

1. **Q1. Where are Inbox, Review and History entered from?**
   - (a) A row of shortcuts at the top of the list on every week. Leaves the confirmed D-33 header alone. **Recommended.**
   - (b) A menu button in the header. Changes the confirmed one-row header.
   - (c) A bottom navigation bar. Changes the home layout and takes vertical space.
2. **Q2. Reminders on recurring tasks.**
   - (a) Stored on the series, relative to each occurrence's due date, using the existing "This occurrence / This and following" choice. **Recommended.** A weekly task keeps reminding. It touches the series logic.
   - (b) Per occurrence only. Simpler, but generated occurrences get no reminder, and reminders set on future occurrences are lost when a "This and following" edit replaces them (U-2).
3. **Q3. Completion history model.**
   - (a) Read from current completion times: reopening removes an entry, completing again shows the new time, deleting removes it. **Recommended.** No new table, nothing invented.
   - (b) A completion log that keeps every completion and survives deletion. Needs a new table, filled from today's `completedAt` values, and rules for what a reopen does to an entry.
4. **Q4. Exact reminder timing.**
   - (a) `SCHEDULE_EXACT_ALARM`. Exact where it's allowed. On API 34+ it's off by default, so delivery can be minutes late until the owner allows it from an in-editor prompt. **Recommended.**
   - (b) `USE_EXACT_ALARM`. Granted automatically, but Play policy limits it to alarm and calendar apps.
   - (c) Inexact only. No prompt, possibly late.
5. **Q5. Splash lettering fit.** By the geometry, the "D" corner falls about 4.5 dp outside the API 31+ mask.
   - (a) Confirm on the device. If it clips, scale the whole artwork uniformly to 0.92 around the canvas center inside the resource (shapes and proportions unchanged; corner at 92.5 dp). **Recommended.**
   - (b) The owner supplies a revised asset.
   - (c) Accept clipping. This conflicts with the request.

## 6. Verification, risks and rollback

**Host checks.**
- During development: targeted test classes.
- Once on the final snapshot: `.\gradlew.bat :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest` from `apps/mobile`.
- Record the number of tests and the lint result, check `3.json` and its identity hash, and inspect the merged manifest permissions: `POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED`, and no `INTERNET`.

**Emulator checks (API 26 and API 36):**
1. Upgrade in place from a v2 install (an APK built at `0185fac`) seeded with a split weekly series, a completed occurrence and a task with a deadline. Afterwards check `user_version` 3 and that every field and the series continuation are intact.
2. The worked example.
3. A due Inbox task in the overview, with category counts unchanged.
4. The review: open and dismiss change nothing; move an occurrence, then browse and relaunch with no duplicate.
5. History: reopen, complete again, delete.
6. Reminders:
   - delivery and tap, with the app in the foreground and with its process killed (not force-stopped)
   - `adb reboot` with a reminder due after boot
   - time-zone and time changes before a reminder fires
   - complete, delete and edit before it fires
   - a recurring reminder, with `dumpsys alarm` showing one alarm per task
   - on API 36: notification permission revoked (`pm revoke`) and exact alarms denied (`appops set … SCHEDULE_EXACT_ALARM deny`)
7. Icon: masks via `cmd overlay` icon-shape overlays, and the themed icon on API 36.
8. Cold launch: `am force-stop` then `am start -W` with `screenrecord` on both API levels, for splash frames and no second screen.

TalkBack stays deferred.

**Risks.**
- Allowing a task with no week reaches many places (grouping, messages, reveal, "Saved to…").
- The AutoMigration rebuild of `tasks` has to be proven on a real device upgrade.
- On API 34+, exact alarms are off by default.
- Timing in Doze and battery restrictions from phone makers (not covered on an emulator).
- Splash clipping (Q5), and differences in how the library renders the splash on API 26–30.
- The reminder collector opens the database early in every process start, so measure cold-launch time.
- More moving parts in split regeneration (Q2a).
- A large single PR.

**Rollback.** Once a device is on v3, an older APK can't open its database, so the only way back is a fix forward or uninstalling and losing data. Leftover alarms and the notification channel do no harm.

**Gaps.**
- Behaviour on API 27–35 is inferred from API 26 and API 36.
- The 24-hour missed-delivery window, the alarm cap and every screen's copy are defaults waiting for owner review.
- P-21 items (1)–(7) are still pending owner review.
- AGENTS.md, CLAUDE.md, README, ROADMAP, PRODUCT_SPEC, V1_SPEC, DATA_MODEL, DECISIONS, DESIGN, ARCHITECTURE and IMPLEMENTATION_PLAN all need updating at delivery.

Main files referenced:
- `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-06-trial-readiness\prompts\001.md`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\task\Task.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskDao.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\DayflowDatabase.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\androidApp\src\main\AndroidManifest.xml`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\androidApp\src\main\kotlin\app\dayflow\MainActivity.kt`
- `c:\Users\mmiha\Programming\Dayflow\docs\branding\dayflow_splash_mark.xml`
