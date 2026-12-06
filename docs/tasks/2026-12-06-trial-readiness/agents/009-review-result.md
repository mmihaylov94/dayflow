**Outcome:** I found no blockers, but changes are requested. There is one major finding: background generation breaks the confirmed absence rule D-36/U-1. It needs a fix or an explicit owner decision. Everything else is minor or a nit. This is a source review of frozen snapshot `c494fc0c…`, read only. I ran nothing, and I have not seen the coordinator's `checkSharedSources build assembleAndroidDeviceTest` result, so it is still pending.

## Findings

**1. Major, must fix or get owner sign-off. Background reminder checks generate every series, so the 7-day limit after an absence (D-36/U-1) no longer holds.**
- **Where:** `composeApp/src/androidMain/kotlin/app/dayflow/reminder/ReminderReconciler.kt:88`; `data/TaskDao.kt:188-190`; `data/TaskRepository.kt:152-167`.
- **Evidence:** every check calls `prepareOccurrences(today, today+14)`, whatever the reason: DailyWake, AlarmFired, Boot, the time and time-zone changes, PackageReplaced. `findSeriesToGenerate` picks every series, not just those with a reminder template. While any template is active, the daily wake (`ReminderReconciler.kt:115-119`) runs once a day and pushes `generated_through` forward for all series. The `today − 7` floor never comes into play.
- **Consequence:** suppose the user stays away for 3 weeks and one series has a reminder. A daily series without a reminder still stores about 21 unfinished rows. They then show in "Overdue (N)" and in the review. D-36 promises "only missed occurrences from the last 7 days are created". Plan 003 only mentioned rows appearing two weeks ahead.
- **Smallest fix:**
  - Give the reconciler a repository call that generates only series with a template (the same query plus `reminder_offset_days IS NOT NULL`).
  - Record for owner review that AC-51 needs U-1 relaxed for template series only.
  - Add a host test: a daily series without a template and a weekly series with one, 10 days of DailyWake only. The series without a template should get no new rows.

**2. Minor, must fix (the planned repair; wording confirmed). The KDoc in `task/Reminder.kt` still says passed reminders are dropped, but the reconciler keeps them.**
- **Where:** `task/Reminder.kt:96-97`, `:117-118`, `:122-124`, `:145`.
- **Evidence:**
  - `:96-97`: "every other check drops reminders whose time has passed".
  - `:117-118`: "[schedule] … They become the scheduled record".
  - `:122-124`: "[forget]: remove these from the scheduled record but leave their alarm alone".
  - `:145`: "otherwise forgotten".
  - The code does the opposite: `ReminderReconciler.kt:97-100` writes the `forget` entries back into the record. `ScheduledReminderStore` and `ReminderReconciler` describe this correctly.
- **Consequence:** the shared contract misstates the rule the Boot-after-AppStart ordering depends on. The name `forget` now means "keep pending". Plan 003's 4.2/4.4 wording ("drops past entries") is wrong for the same reason.
- **Smallest fix:** reword these four places as "passed but may still fire: stays in the record, alarm untouched, until delivered, cancelled or more than `lateWindow` late". Optionally rename `forget` to `pending`. Fix the plan wording in the docs pass.

**3. Minor, owner decision. I'm challenging the planner's first C-14 extension: on restart, the new piece keeps the old series' template even when the row's own reminder is newer.**
- **Where:** `data/TaskRepository.kt:459` and `:548-549`; `task/Reminder.kt:78-80`.
- **Evidence:**
  1. Series S has a template of −1 day at 09:00, or no template. It is stopped at row X.
  2. X is now a one-off, so editing its reminder (say, due day at 18:00) goes through `updateDetails` (`:349`) and leaves S's template alone.
  3. Later, Repeat Weekly is turned back on without touching the reminder. `pieceTemplate` returns S's old template, or null.
- **Consequence:** X keeps 18:00, but every generated occurrence gets 09:00 the day before, or no reminder at all. The behaviour also differs from a task that never had a series: adding a repeat there always takes the draft's reminder and enforces the window (`Reminder.kt:77`).
- **Assessment:** C-2's rule is right for a split, where the series template is the current one. For restart it isn't, because the row may have been edited after the stop.
- **Smallest fix:** on restart, treat the change like the never-had-a-series case (take the draft's template and enforce the window), or at least do so when the stored row's reminder differs from what S's template would give. Add a host test for the edit-after-stop sequence.

**4. Minor, optional (document it). I'm confirming implementer A's C-5 rule (`updatedAt ≤ reminder time`), but its side effect is broader than stated.**
- **Where:** `ReminderReconciler.kt:123-124`.
- **Why the rule is needed:** a complete followed by a reopen inside the 300 ms debounce, with an inexact alarm still pending, can't be caught any other way without a schema change.
- **Side effects:**
  - Without exact access (the default on API 34+), any edit or move between the reminder time and a late inexact alarm silently drops the reminder. The review move in the worked example is one such action.
  - After an eastward time-zone change, an edit made before the reminder by the old zone's clock can land after the newly resolved instant, which suppresses the missed delivery.
- **Smallest fix:** list it as a user-visible rule for owner review in DATA_MODEL/DECISIONS. Tests already cover the edit and move cases (`ReminderRescheduleReceiverTest.kt:141`).

**5. Minor, optional. Reminders beyond the 50-alarm cap can be dropped silently.**
- **Where:** `task/Reminder.kt:167-174`.
- **Evidence:** a passed reminder is delivered only if it is `wasScheduled`. If more than 50 reminders fall on the same minute, or inside one inexact batch, the 51st is never set. When the first alarm fires, the AlarmFired check finds it already past and not in the record, so it never fires. Reminders spread over days, as with 14-day generation, are not affected.
- **Smallest fix:** don't split a group with the same instant at the cap (schedule every reminder whose time equals the last kept one), and add a `ReminderTest` with equal instants.

**6. Minor, optional. One storage error stops the candidates collector for the rest of the process.**
- **Where:** `androidApp/.../DayflowApplication.kt:66-73`.
- **Evidence:** `.catch { log }` ends the collection for good.
- **Consequence:** after that, a reminder saved while the user stays in the app is never scheduled until the next resume, alarm or boot.
- **Smallest fix:** use `retryWhen` with a delay.

**7. Nit, optional. The exported `dayflow://task` VIEW filter isn't needed.**
- **Where:** `AndroidManifest.xml:27-33`.
- **Evidence:** the notification uses an explicit intent (`DayflowApplication.kt:83-87`).
- **Abuse check:**
  - It can only open an editor or show "This task no longer exists."
  - A dirty editor asks "Discard changes?" first (`WeeklyPlannerViewModel.kt:280-283`), and a busy editor ignores the request.
  - No extras are read, and a regex limits the ID (`OpenTaskIntent.kt:11`).
- **What it still allows:** any app or web link can bring Dayflow to the front and replace a clean open editor. A caller that launches without NEW_TASK gets a second MainActivity in its own task.
- **Fix:** drop the filter unless deep links are wanted.

**8. Nit. "Moved N tasks" counts tasks that didn't move.**
- **Where:** `WeeklyPlannerViewModel.kt:1172`, with `TaskRepository.kt:269-271`.
- **Evidence:** `moved` includes tasks already in the target week, so picking a task's own week shows "Moved 1 task to …" when nothing changed.
- **Fix:** count only the rows whose week changed.

**9. Nit. The bell reads the system clock directly.**
- **Where:** `planner/ListScreen.kt:87-88`, used at `InboxScreen.kt:91`.
- **Evidence:** it reads `Clock.System` and the system zone during composition, bypassing the ViewModel's injected clock. That makes it untestable and inconsistent with `isReminderPassed`.

## Missing or weak tests
- No test checks that the reconciler leaves series without a template alone (finding 1), that the cap handles equal instants (finding 5), or the restart-after-stop-edit case (finding 3).
- The MainActivity wiring for C-6 has no test: restoring the saved request key, `onNewIntent`, and the notification-permission flag. Only the pure `openTaskIdFrom` is tested.
- `DayflowApplication`'s AppStart-then-DataChanged debounce is untested.
- AC-52 (no INTERNET) rests on A's manual check of the merged manifest; nothing automates it.
- Compose rendering is untested: no completion control in History, the review checkbox semantics, the notices and the bell. These are left to UI and device review.
- AC-47, AC-48 and AC-53/54 are device-only.

## Checked and correct
- **Migration (AC-55):**
  - `AutoMigration(2, 3)` is declared, and `3.json` matches the entities: nullable `week_start`, `reminder_at`, both new indexes and both series columns; hash `c053cff8…`.
  - There is no destructive fallback.
  - `TaskMigrationV3Test` builds a real v2 file from `2.json` and compares every v2 column of every row.
- **`moveTasks`:** one immediate transaction; every row is read first. The Inbox precondition throws before any write. The D-17 no-op works through both the filter and the SQL `IS NOT` guard. Missing IDs are reported, and only `week_start`/`updated_at` change.
- **Repository rules:** C-2 split, C-7, C-8 (only the series link changes) and the window precondition before any write, in the repository and in `startSave`.
- **Reminder runtime:**
  - **Locking and duplicates:** one mutex covers reconcile and alarm delivery (C-4). The delivered record and the task-ID tag stop repeats.
  - **When a reminder posts:** the stale checks and the 24 h window hold. Missed reminders are delivered only on Boot, time-zone change or time change.
  - **Timing:** DST resolves through `toInstant` (forward over a gap, earlier offset in an overlap), with both London tests. The daily wake is inexact at 00:05 and set only while a template is active. The 50 cap holds.
  - **PendingIntents:** immutable, explicit component, identified by data URI; cancel uses `FLAG_NO_CREATE`. If exact access is revoked mid-call, setting falls back to inexact.
  - **Receivers:** the alarm receiver is not exported. The reschedule receiver is exported only for protected system broadcasts and ignores anything else. `goAsync` is finished in `finally`.
  - **Manifest permissions:** POST_NOTIFICATIONS, SCHEDULE_EXACT_ALARM and RECEIVE_BOOT_COMPLETED, no INTERNET.
- **Implementer A's deviation:** keeping `forget` entries in the record is correct and necessary, because AppStart can run before Boot. It is tested.
- **The planner's second C-14 extension is confirmed:** missed reminders are delivered only after a boot, time-zone change or time change.
- **C-6 and the MainActivity/App boundary** match plan 003 4.8. Notification permission is asked at most once (stored flag plus ViewModel flag).
- **UI:**
  - The weekly planner stays home, and the AC-15 Add path and inline due-today are unchanged.
  - History rows are tap-only, with no checkbox or swipe.
  - The review checkbox reads "Select “title”" and only selects.
  - Navigation is blocked while an editor or dialog is open, and opening or leaving the review writes nothing.
  - All new copy is in PlannerText.
- **Splash and icon:**
  - `installSplashScreen()` runs before `super.onCreate`, with no keep-on-screen condition and no Compose splash. `Theme.SplashScreen` has the brand background, the splash mark and `postSplashScreenTheme`, and the night theme still applies after the splash.
  - The adaptive icon includes a monochrome layer.
  - The two branding copies in `res/` read identical to `docs/branding/`.

## Not checked
- **Not read in full:** `TaskSeriesReminderTest`, the Inbox/Move/History repository tests, the commonTest planner tests and `FakeTaskOperations`; the whole of `TaskEditorScreen`, the row files, `WeekChooserSheet`, `ReminderTimePickerDialog`, `ListScreen` and the icon path data.
- **Not verifiable with my tools:** byte identity and line endings of the branding copies, the merged manifest, and the core-splashscreen version value (A reports 1.2.0).
- **No visual or device verification:** icon masks, splash clipping (U-8), the themed icon, and how the new screens match DESIGN.md. These belong to dayflow-ui-review and the device route.
- Spoken TalkBack.
