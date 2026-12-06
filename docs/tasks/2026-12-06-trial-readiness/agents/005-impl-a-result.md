Phase 2 slice A is mostly done: the reminder runtime, the manifest, Application and MainActivity changes, the branding resources and core-splashscreen are in, and all 31 tests in my four new reminder test classes pass. The full assigned command is not green yet: it fails on 10 tests in the test writer's in-progress data and task tests (details under Checks). None of the failures are in files I own.

**Checks** (from `apps/mobile`)
- `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.reminder.*'` exited 0: 31 tests (`ReminderReconcilerTest` 11, `ReminderAlarmReceiverTest` 10, `ReminderRescheduleReceiverTest` 7, `OpenTaskIntentTest` 3), 0 failures.
- `./gradlew :composeApp:checkSharedSources :androidApp:assembleDebug` exited 0. The merged manifest asks for POST_NOTIFICATIONS, SCHEDULE_EXACT_ALARM and RECEIVE_BOOT_COMPLETED, plus androidx.core's own not-exported-receiver permission. There is no INTERNET.
- The full `checkSharedSources assembleDebug testAndroidHostTest` exited 1: 53 suites, 821 tests, 10 failures.
  - **Six fail because the database path is too long on Windows** (`SQLiteCantOpen`). Robolectric builds the path from the class and method name; my own tests hit this too, and I shortened three names to fix it.
  - **The other four are assertion failures** that look like expectation problems in the tests:
    - `ReminderTest.timesOutsideTheChangeKeepTheirWallClockOnBothSides` expects 01:00Z. In London on 25 Oct 2026, 02:00 local only exists after the clocks go back, so it is 02:00Z.
    - `TaskInboxRepositoryTest.anInboxTaskIsInNoWeekListAndNoReview`: the review lists a normal task assigned to week 2026-12-07, not an Inbox task.
    - `TaskOperationsParityTest` (step 9): the moved list is ordered by task ID, and the fake's IDs and the repository's differ.
    - `TaskSeriesReminderTest.movingAnOccurrenceKeepsItsReminderAndTheTemplate`: the test expects five generated dates; the repository generates seven.

  They belong to the test writer. I didn't change any frozen files.
- **NOT RUN:** lint and the full `build`.

**C-5 and the 24-hour rule** (in `ReminderReconciler`)
- A reminder whose time has passed is posted, from its alarm or as a missed reminder, only when all of these hold:
  - the task exists and is unfinished;
  - its reminder still equals the value the alarm carried;
  - that value hasn't been recorded as delivered;
  - it is at most 24 hours late;
  - the task hasn't changed since the reminder time (`updatedAt` at or before it).
- The last rule handles complete-then-reopen even when no check ever saw the task completed. The side effect: editing or moving a task after its reminder time also counts as the reminder having been seen.
- Tests cover a reopened task with an inexact alarm still pending, plus the matching case that still posts for an untouched task.

**Deviation that needs a doc fix in frozen `task/Reminder.kt`:** a reminder whose time has passed but may still fire (the `forget` list) now stays in the scheduled record instead of being removed. It leaves only when it is delivered, cancelled, or more than 24 hours late. Without this, the start-up check runs before the boot check and removes the entry, so the boot check finds nothing to deliver late. The KDoc on `ReminderPlan.forget` and the plan wording ("drops past entries") should be updated to match.

**Public API**
- `ReminderReconciler(repository, store, alarms, notifications, clock = Clock.System, timeZone = TimeZone::currentSystemDefault)` with `suspend reconcile(reason)` and `suspend deliverFromAlarm(taskId, reminderAt)`.
- Helpers: `ReminderReconciler.reconcileSafely(reason)`, `interface ReminderHost { val reminderReconciler }`.
- `ScheduledReminderStore(context)`: `scheduled()`, `delivered()`, `replaceScheduled`, `replaceDelivered`, `markDelivered`, `removeScheduled`.
- `ReminderAlarms(context)`: `canScheduleExact`, `set`, `cancel`, `setDailyWake`, `cancelDailyWake`, `reminderUri(id)`.
- `ReminderNotifications(context, smallIcon, channelName, channelDescription, openTaskIntent)`.
- `openTaskIdFrom(data: String?, savedStateIsNull, launchedFromHistory)` and `openTaskUri(id)`.
- **MainActivity** keeps the open-task request in Compose state, saved across recreation, and clears it when `App` reports it handled. It reads the request in `onCreate` only for a fresh launch that didn't come from Recents, and always in `onNewIntent`. It builds the access controller with these rules:
  - **Notifications:** Allowed when granted and turned on. On Android 13+, NotRequested until the app has asked once (a stored flag), then Denied.
  - **Exact timing:** always true below Android 12, otherwise read from the system.
  - It is refreshed on every resume and after the permission result. On resume it also runs `requestReminderCheck(Resume)`.
- **DayflowApplication** watches the reminder candidates (300 ms debounce): the first update runs the start-up check, later ones run data-change checks.

**Other deviations**
- core-splashscreen is pinned to 1.2.0, the latest stable version.
- The exported `dayflow://task` VIEW intent filter is in, as you asked, but the notification uses an explicit intent and doesn't need it.

**Device route**
- On API 31+, check whether the splash "D" clips (U-8).
- Check icon masks and the themed icon on API 36, and the splash on API 26 (emulated by the library).
- Run the exact and inexact timing cases, `dumpsys alarm` (one alarm per task plus the daily wake), boot within 24 hours, and the C-6 relaunch from Recents.

Changed files, under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\`:
- `composeApp\src\androidMain\kotlin\app\dayflow\reminder\` (8 files)
- `composeApp\src\androidHostTest\kotlin\app\dayflow\reminder\` (4 test files)
- `androidApp\src\main\AndroidManifest.xml`, `DayflowApplication.kt`, `MainActivity.kt`
- `androidApp\src\main\res\`: the two `drawable` copies (identical to the supplied files), `ic_stat_dayflow.xml`, both `mipmap-anydpi` icons, `colors.xml`, `strings.xml`, `values*/themes.xml`
- `gradle\libs.versions.toml`, `androidApp\build.gradle.kts`
