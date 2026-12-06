**Outcome:** Plan 003 is ready as a delta against the draft in `agents/001-planner-result.md`. It applies the owner's answers U-5 to U-9, decision S-05, and the accepted critique findings C-1 to C-12. C-13 was rejected, so core-splashscreen stays. Ownership and the expected host test classes are now fixed per phase. No owner questions remain. I wrote no files and ran no commands.

# Plan 003: changes from the draft

**Unchanged:** sections 1, 2, 4.3 (except one constraint, listed under 4.3 below) and 4.10.

## 3. Requirements, choices and open decisions
- **Owner answers:**
  - U-5: reminders on recurring tasks are relative to each occurrence's due date and use the existing scope choice.
  - U-6: history is read from the current `completedAt`, with no new table.
  - U-7/U-9: keep `SCHEDULE_EXACT_ALARM`. Without the grant, a reminder may arrive up to about an hour late.
  - U-8: scale the splash mark to about 0.92 only if the device shows clipping.
- **S-05:** the shortcut row (draft option a) is a design default for owner review.
- **Proposed defaults still awaiting owner review:** the screen copy, the 24-hour missed-delivery window, the 50-alarm cap and the reminder window of −6 to +6 days.
- **Open product decisions:** none.

## 4.1 Journeys (J5 and J6 replaced)

| # | Journey |
| --- | --- |
| J5 | Week → History → tasks grouped by local completion date, newest first → tap a row to open its editor. History has no completion control; reopening is done from the week view or Inbox (C-12). |
| J6 | Editor → Reminder → Set (date picker, then time picker) → Save. On API 33+, if notifications have never been asked for, the system asks once here. Without exact-alarm access the notice reads "Reminders may arrive up to an hour late." with an **Allow exact timing** button, which opens the system setting. Returning to the app rechecks reminders. The notification fires → tap → the task's week or Inbox opens with its editor. |

## 4.2 How the features interact (these rows replace the draft's rows)

| Combination | Rule |
| --- | --- |
| Review and recurrence | Moving changes only `week_start` and `updated_at` on the selected rows. The series, `occurrence_date` and `due_date` are kept, and the (series, occurrence date) key plus the high-water mark rule out duplicates. **C-7:** a moved occurrence counts as individually changed (U-2). A later "This and following" edit from an earlier occurrence replaces it with a new row, which has a new ID and sits in its original week. |
| History, reopen, complete again | History is read from `completed_at` (U-6). Reopening, which happens only in the week view or Inbox, removes the entry. Completing again shows one entry at the new time. Deleting removes it. History rows open the task and nothing else (C-12). |
| Reminder and completion | Completing cancels the alarm, any notification showing, and the task's entry in the scheduled record (C-5). Reopening re-arms the reminder only if its time is still ahead. A reopened task whose reminder has passed never fires. |
| Reminder and recurrence | **Template.** The series stores `reminder_offset_days`, limited to −6..+6, and `reminder_time`. Each generated row gets reminder = due date + offset, at that time. **Scope.** A changed reminder counts as a change to the whole series, so the scope question is asked. "This occurrence" changes only that row, with any date allowed. **When the template is taken from the draft:** "This and following", creating a repeating task, or turning a one-off task into one. The draft's offset from its due date must then fall within −6..+6; otherwise the editor shows an error and the repository rejects the save before writing. **Split and restart (C-2).** The new series piece keeps the old series' offset and time unless the reminder itself was edited in that save (`draft.reminderAt != stored.reminderAt`). The edited row keeps its stored `reminder_at`. **Adopted rows (C-8).** Rows that move to the new piece keep their own `reminder_at`. **Other cases.** Stop and delete-following remove the later rows and their reminders. Catch-up rows whose reminder is already past never fire. |
| Stale or duplicate notifications | The receiver's check, post and "mark delivered" steps run inside the reconciler's mutex (C-4). It posts only if the task exists, is unfinished, its `reminderAt` still equals the value the alarm carries, and that value isn't recorded as delivered. The notification tag is the task ID. A record of delivered values stops a second firing after a westward time-zone change. |
| Missed reminders | Delivered once, at most 24 hours late, **only** on a boot, time-zone change or time change, and only for entries still in the scheduled record. A check after a data change, an app start or a resume never delivers late; it drops past entries from the record. |

## 4.3 Schema v3
**Added:** the offset range −6..+6 is enforced by the repository, with no SQL CHECK. Everything else is unchanged.

## 4.4 Reminder architecture (changes)
- **Reconciler.** `ReminderReconciler.reconcile(reason: ReconcileReason)`. The reasons are `DataChanged`, `AppStart`, `Resume`, `Boot`, `TimeZoneChanged`, `TimeChanged`, `PackageReplaced`, `ExactPermissionChanged`, `AlarmFired` and `DailyWake`. Each run:
  1. Calls `prepareOccurrences(today, today + 14 days)`, which is still capped by `MAX_HORIZON` (C-1).
  2. Plans the alarms.
  3. Compares with the record of scheduled reminders, then cancels and sets alarms.
  4. Delivers missed reminders, for the boot and time reasons only.
  5. Cancels notifications showing for tasks that are finished or gone.
  6. Sets or cancels the daily wake alarm.
- **Daily wake alarm (C-1).** It exists while any active series has a reminder template (repository `hasActiveReminderTemplate(today)`). It is one inexact `setAndAllowWhileIdle(RTC_WAKEUP)` alarm at the next local 00:05, with data `dayflow-reminder://daily` and action `app.dayflow.action.DAILY_RECONCILE`, handled by the non-exported `ReminderAlarmReceiver`. Each run sets the next one. Offsets of at least −6 days plus generation through today + 14 mean every reminder due in the next week already exists before it falls due.
- **Alarm delivery.** `ReminderReconciler.deliverFromAlarm(taskId, reminderAt)` holds the same mutex while it checks, posts, marks the value delivered, removes the scheduled entry and then reconciles (C-4).
- **Scheduled record (C-5).** Completed and deleted tasks are not candidates, so the next data-change check removes their entries. Past entries are dropped for every reason except the missed-delivery ones.
- **When reminders are rechecked.** Add a check when `MainActivity` resumes (C-9), which handles exact-alarm access being revoked or granted, since revoking sends no broadcast. The daily wake is also a trigger.
- **Exactness notice (C-3).** "Reminders may arrive up to an hour late." with **Allow exact timing**, which opens `ACTION_REQUEST_SCHEDULE_EXACT_ALARM`.
- **Notification tap (C-6).** `MainActivity` handles the open-task intent:
  - in `onCreate` only when `savedInstanceState == null` and `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY` is not set
  - always in `onNewIntent`, after calling `setIntent`

  The rule lives in a pure function, `openTaskIdFrom(...)` in `composeApp/androidMain/.../reminder/OpenTaskIntent.kt`, so a host test covers it.
- **Access controller (C-11).** `ReminderAccessController` loses `is24Hour`. The `TimeFormat` expect/actual, owned by B, is the only source of the 24-hour setting.

## 4.5 Launcher icon and splash
- **Splash scale.** Ship `dayflow_splash_mark.xml` as supplied. If the API 31+ device screenshot shows clipping, wrap the content in one group scaled to 0.92 around (160,160) in the res copy only (U-8). That puts the "D" corner at about 92.4 dp, inside the 96 dp mask radius. Record before and after screenshots.
- **Library.** Keep core-splashscreen (C-13 rejected).
- **Branding files (C-10).** The four `docs/branding/*` files are committed unchanged. They are coordinator-owned and never edited.

## 4.6 UI (changes)
- **History:** rows show the title, "Category · HH:mm" and the plain due label for occurrences. Tapping opens the editor. No checkbox or swipe.
- **Reminder row:**
  - Exactness notice as in 4.4.
  - When the reminder is outside the window for a repeating series: "For a repeating task, choose a reminder within 6 days of the due date."
  - The scope question includes a reminder change.
  - The time picker reads the 24-hour setting from `TimeFormat`.

## 4.7 Acceptance criteria (replaced or new rows only)

| ID | Testable result |
| --- | --- |
| AC-42 | Moving a missed occurrence moves only that row. Its series, `occurrenceDate` and `dueDate` are unchanged, and later browsing, relaunch, date changes and a database reopen create no second row for that series and date. A later "This and following" edit from an earlier occurrence replaces the moved row in its original week with a new ID, consistent with U-2 (C-7). |
| AC-43 | History lists every completed task (any week, Inbox, occurrences) newest first, grouped by local completion date, with local time and category. Tapping a row opens its editor. History has no completion control (C-12). |
| AC-44 | Reopening from the week view or Inbox removes the entry. Completing again shows exactly one entry at the new time. Deleting removes it. Every time shown equals the stored `completedAt`. |
| AC-46 | The Reminder row can set, change and remove a reminder, stored as local date and time to the minute. Changing the week or deadline keeps the reminder, and the reverse holds. A new or changed reminder in the past is rejected inline and everything entered is kept. For a repeating series, saving a template reminder outside −6..+6 days of the due date is rejected inline. The repository throws before writing. |
| AC-47 | With notification permission granted, the notification is delivered. With exact access (API 26–30 always; API 36 after **Allow exact timing**) it arrives within ±1 min of the local time. A tap opens the task's editor in its week or Inbox. A deleted task gives "This task no longer exists." Recreating the process or relaunching from Recents doesn't open it again (C-6). |
| AC-48 | On API 33+ with permission refused, the reminder still saves, the Settings notice shows, nothing crashes and nothing asks again in a loop. Without exact access the notice reads "Reminders may arrive up to an hour late." and the reminder is still delivered. The observed delay is recorded. Revoking exact access and then returning to the app reschedules the alarms as inexact (resume check). |
| AC-49 | After an edit, complete, reopen, delete, move, reboot, time-zone change, time change, app update, app start or resume, exactly the eligible reminders are scheduled. A reminder that was completed, deleted or changed never fires. A reopened task whose reminder has passed never fires (C-5). A given task and reminder value fire at most once, even when the alarm fires during a check started by a time change (C-4). |
| AC-50 | A reminder fires at its wall-clock time in the current zone. London 28 Mar 2027 01:30 fires at 02:30 BST. On 25 Oct 2026, 01:30 fires at 00:30Z, the earlier of the two. A zone change before firing reschedules it. A westward change after firing doesn't fire it again. Missed reminders are delivered once, at most 24 hours late, only after a boot, time-zone change or time change. |
| AC-51 | "This and following" with an edited reminder gives later occurrences that offset and time. "This occurrence" changes only that row. A deadline-only "This and following" split keeps the old offset and time, and the edited row keeps its `reminder_at` (C-2). Restart follows the same rule. Adopted rows keep their own `reminder_at` (C-8). Stop and delete-following remove later reminders. Catch-up rows with past reminders never fire. One date never has two alarms. With the app not opened for 10 days, a weekly series with a −1-day offset still delivers each reminder: the daily wake plus generation through today + 14 (C-1). |
| AC-56 | The worked example passes on API 26 and API 36. On API 36, exact timing is first granted through the in-app **Allow exact timing** button. The steps: capture in Inbox (notes and a deadline) → schedule into last week → reminder about 3 min ahead → move to this week in the review (same ID, notes and deadline) → notification delivered within ±1 min → tap opens the task → complete → History shows it under Today with its completion time. |

## 4.8 Phases, ownership and expected host tests (replaces the draft's 4.8)

| Phase | Owner | Files (only this owner writes them during the phase) |
| --- | --- | --- |
| 1 | **A** | `task/Task.kt`, `task/TaskResults.kt`, new `task/Reminder.kt` (resolve, plan, template helpers, window check); `data/*` (entities, `DayflowDatabase` v3, DAO, mapping, repository with candidates, `hasActiveReminderTemplate`, `moveTasks`, the series template and C-2); `TaskOperations.kt`; `schemas/.../3.json`; new commonMain `reminder/ReminderAccess.kt` (contract types); `App.kt` (adds the new parameters with defaults and passes them through; no UI); **`commonTest/testing/FakeTaskOperations.kt`** (new operations plus failure controls for move); the mechanical nullable-week compile fixes in `planner/*` and in existing tests. |
| J1 | | Host build green, `3.json` generated. From here **the test writer owns `FakeTaskOperations.kt`**. |
| 2 | **A** | `composeApp/src/androidMain/kotlin/app/dayflow/reminder/*` (reconciler, store, receivers, notifications, `ReminderHost`, `OpenTaskIntent`); `androidApp`: `AndroidManifest.xml`, `DayflowApplication.kt`, `MainActivity.kt`, all of `res/` including `values/strings.xml` (app name, channel name and description); `gradle/libs.versions.toml`; `androidApp/build.gradle.kts`. |
| 2 | **B** | `App.kt` (from J1 on); `planner/*` (existing and new screens, rows, `EditorScope.kt`, `PlannerText.kt` for **all shared UI copy**, `PlannerIcons.kt`, `WeekLabels.kt`, `TimeFormat.kt` expect); `androidMain/.../planner/TimeFormat.android.kt`. |
| 2 | **Test writer** | Test files only (below), plus `FakeTaskOperations.kt`. |
| J2 | | B's ViewModel and state API are in. ViewModel tests start. |
| J3 | | Everything green, then review, then the device route. |

**Boundary between `MainActivity` (A) and `App` (B).**
- `MainActivity` owns: splash install; parsing the intent and consuming it under C-6; the permission launcher; the settings intents; reading the exact-alarm state into `ReminderAccessController`; the reconcile on resume.
- `App` and the ViewModel own: `openTaskFromReminder`, when to call `requestNotifications`, and the notices and copy.
- A may call existing pure labelling functions read-only to build the notification text (the due label, otherwise the category name). A never edits planner files in Phase 2.

**Expected host test classes:**
- **Phase 1 data** (test writer, after J1):
  - `androidHostTest/data/`: `TaskMigrationV3Test` (v2 fixture with a split weekly chain → v3, continuation without duplicates, reopen); `TaskMigrationTest` (updated so v1 goes through 2 to 3); `TaskInboxRepositoryTest`; `TaskMoveReviewRepositoryTest` (including C-7); `TaskHistoryRepositoryTest`; `TaskReminderRepositoryTest`; `TaskSeriesReminderTest` (template, C-2, restart, C-8, the window, catch-up).
  - `commonTest/task/ReminderTest`: DST gap and overlap, the cap, missed delivery by reason, the delivered record, the template helpers.
- **Phase 2 A:** `androidHostTest/reminder/`: `ReminderReconcilerTest` (exact vs inexact, cap, daily wake present only while a template is active, the 10-day no-app run with a −1 offset, zone reschedule, C-5); `ReminderAlarmReceiverTest` (stale cases, one delivery, C-4 race, tag, permission off); `ReminderRescheduleReceiverTest` (boot, time and zone; up to 24 hours late delivered once, later dropped); `OpenTaskIntentTest` (C-6).
- **Phase 2 B** (after J2):
  - `commonTest/planner/`: `PlannerRowsShortcutsTest`, `WeeklyPlannerInboxTest`, `WeeklyPlannerReviewTest`, `WeeklyPlannerHistoryTest` (grouping, tap-only), `WeeklyPlannerReminderTest` (notices, the window, the permission request), `WeeklyPlannerOpenTaskTest`, and `EditorScopeTest` extended for reminders.
  - `androidHostTest/planner/WorkedExampleIntegrationTest`: ViewModel, real repository and reconciler.

## 4.9 Settled interfaces (changes)

```kotlin
// commonMain app/dayflow/reminder/ReminderAccess.kt (Phase 1, A)
enum class NotificationAccess { Allowed, Denied, NotRequested }
class ReminderAccessController(
    val notifications: NotificationAccess, val exactTiming: Boolean,
    val requestNotifications: () -> Unit, val openNotificationSettings: () -> Unit,
    val openExactAlarmSettings: () -> Unit,
)
typealias PlatformReminderAccess = @Composable () -> ReminderAccessController
// task/Reminder.kt
data class ReminderTemplate(val offsetDays: Int, val time: LocalTime)   // offsetDays in -6..6
fun reminderTemplateFor(dueDate: LocalDate, reminderAt: LocalDateTime): ReminderTemplate? // null outside window
// planner/TimeFormat.kt (B):  @Composable expect fun rememberIs24HourFormat(): Boolean
// TaskRepository (Android use): reminderCandidates(), observeReminderCandidates(), hasActiveReminderTemplate(today)
// androidMain: ReminderReconciler.reconcile(reason), deliverFromAlarm(taskId, reminderAt); openTaskIdFrom(data, savedStateIsNull, launchedFromHistory)
```

The `App` signature and the `TaskOperations` additions are unchanged from the draft.

## 5. Questions
All resolved (U-5 to U-9, S-05). None remain.

## 6. Verification, risks and rollback (device route revised)
- **API 36 reminders:**
  - Fresh install. The first reminder shows the exactness notice. Grant exact timing through **Allow exact timing**, return, and confirm the notice is gone. Then run the worked example.
  - **Denied case, recorded separately:** turn the toggle off (or use the appops command) → return to the app, which triggers the resume check → set a reminder about 10 min ahead → record the notice and when it actually arrived.
- **API 26:** exact timing is always available and there is no `POST_NOTIFICATIONS`.
- **Icon masks:**
  - API 26 has no shape overlays: record the default launcher shape and rely on the geometry (31.2 dp against 33 dp).
  - API 36: run `cmd overlay list` to find icon-shape overlays. If there are none, use the launcher's own shape setting. If that is missing too, record the absence and rely on the geometry, the default-shape screenshot and the themed-icon screenshot.
- **Cold launch:** tap the launcher icon while running `screenrecord`, on both API levels, plus `am start -W` for timing.
- **Daily wake:** `dumpsys alarm` shows the daily alarm only while a series with a reminder template is active. The 10-day absence is proven by host tests, not on the device.
- **Risks (additions):**
  - Background generation now runs to today + 14, so rows can exist two weeks ahead before the user browses there. DATA_MODEL and P-18 need updating.
  - The daily wake is inexact, but up to about an hour late is harmless with a lead of at least a day.
  - Battery restrictions from phone makers are still not tested.

**Remaining risks:**
1. Applying C-2's keep-the-old-template rule to restart (re-enabling a repeat) as well as split is my extension, made for consistency. A reviewer should confirm it.
2. Delivering missed reminders only after a boot, time-zone change or time change is a default awaiting owner review.

Neither one blocks implementation.
