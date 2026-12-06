All seven findings (R1-1, R1-2, R1-3, R1-5, R1-6, R1-7, R1-10) are fixed. The full check passes with 930 tests and no failures.

**Changes per finding**
- **R1-1:** the reminder check now only generates series that have a reminder template. The new repository call is `prepareReminderOccurrences(today, through)`, backed by a new query `findReminderSeriesToGenerate` (the existing query plus `reminder_offset_days IS NOT NULL`). It uses the same catch-up floor and single transaction. Series without a template still follow D-36.
- **R1-2:** `forget` is renamed to `pending`. The `Reminder.kt` KDoc now says passed reminders that may still fire stay in the record with their alarm untouched, until they are delivered, cancelled or more than `lateWindow` late. The old names in `ReminderTest` and `TaskSeriesReminderTest` were renamed mechanically.
- **R1-3:** on restart, the new piece takes the draft's reminder as its template, and the −6..+6 window is enforced. `takesReminderTemplateFromDraft` now returns true for any task that isn't recurring. Splits still follow C-2. One existing `ReminderTest` assertion was changed to the new rule ("unchanged" now takes the template).
- **R1-5:** at the cap, every reminder at the same instant as the last one kept is also kept, so a group is never split.
- **R1-6:** the collector moved into a new androidMain file, `reminder/ReminderChecks.kt`, as `runReminderChecks`. It uses `retryWhen`, logs each error and waits 5 s before observing again. The start-up check still runs only once. `DayflowApplication` calls it.
- **R1-7:** the exported VIEW filter is gone. `openTaskIdFrom` and the explicit notification intent are unchanged.
- **R1-10:** `toUri()` and `SharedPreferences.edit {}` replace the four flagged calls.

**New tests**
- `ReminderReconcilerTest`: `backgroundChecksGenerateOnlySeriesWithAReminderTemplate` (R1-1, 10 days of alarms only) and `theChecksSurviveAStorageErrorAndRunTheStartUpCheckOnce` (R1-6).
- `TaskSeriesReminderTest`: `restartingAfterAReminderEditMadeWhileStoppedTakesTheEditedReminder` and `restartingAfterAnEditOutsideTheWindowIsRejectedNothingChanges` (R1-3).
- `ReminderTest`: `aGroupOfRemindersAtOneInstantIsNeverCutAtTheCap` (R1-5).

**Checks** (from `apps/mobile`)
- Scoped `testAndroidHostTest --tests 'app.dayflow.reminder.*' --tests 'app.dayflow.task.ReminderTest' --tests 'app.dayflow.data.TaskSeriesReminderTest'` exited 0, with 119 tests and 0 failures.
- `./gradlew :composeApp:checkSharedSources :androidApp:assembleDebug :composeApp:testAndroidHostTest` exited 0: 60 suites, 930 tests, 0 failures.
- `:androidApp:lintDebug` exited 0. `UseKtx` is gone. What remains is `OldTargetApi`, which was already there, and `VectorPath`/`VectorRaster` on the splash mark, which stay because that asset must not be edited. The merged manifest has no VIEW filter.

**Deviations**
- R1-6's test lives in composeApp because androidApp has no test source set, which is why I moved the collector there.
- R1-7 and R1-10 have no automated test; they are covered by the lint and merged-manifest checks above.
