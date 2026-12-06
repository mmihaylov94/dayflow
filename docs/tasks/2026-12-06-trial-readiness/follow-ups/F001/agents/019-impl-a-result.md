D019 is not complete. The scoped check fails on one existing test, `ReminderRescheduleReceiverTest.anEditOrMoveAfterTheReminderTimeMeansItWasSeenAndNothingIsDeliveredLate` (line 141), and I need a decision on it. It asserts the old rule that F1-1 reverses: no late delivery after an edit or move, `posts == 0`. The failure is expected from the fix. That file isn't in my D019 ownership, and changing what it asserts is more than a mechanical update, so I did not edit it.

**Proposed fix** (the test owner's call or yours): flip it to `anEditOrMoveAfterTheReminderTimeStillDeliversLateOnce`. After the Boot check and then the TimeChanged check it would assert `posts == 2` (one post per task, none repeated) and both tasks marked delivered. That keeps the Boot/TimeChanged route covered; `ReminderFollowUpF001Test` only covers the alarm route.

**F1-1**
- Added a nullable `reopened_at` column (schema v4, `AutoMigration(3, 4)`, destructive fallback still off) and `Task.reopenedAt: Instant? = null`, mapped both ways.
- Only the reopen statement (`markIncomplete`) sets it, to the same time as `updated_at`. Every other UPDATE leaves it alone; new rows start null.
- A late reminder is now dropped only if the task was reopened after the reminder time (`reopenedAt == null || reopenedAt <= at`). KDoc updated in `DayflowDatabase`, `ReminderReconciler`, `Task` and `TaskRepository`. `Reminder.kt` had no wording about the old rule.
- The exported `4.json` has identity hash `82eb8c4e2b3d60ec233996423e0866c7`.

**F1-2**: in `reconcileLocked`, after the missed reminders are posted, a fresh read of the delivered record is taken (CF-1). Any showing notification whose reminder differs from its delivered mark is cancelled, a missing mark counting as different. This runs before pruning.

**Test changes**
- New `TaskMigrationV4Test` (4 tests). The v2→v4 and v1→v4 paths stay covered by the existing v3 and v1 migration tests.
- CF-3: the "newer version" stamp is now 5.
- Expected version changed from 3 to 4 in `TaskMigrationTest` and `TaskMigrationV3Test`; the V3 test is renamed `upgradeLeavesTheCurrentUserVersionAndWipesNothing`.
- In `TaskRepositoryTest.reopenClearsCompletedAt`, the expected task now includes `reopenedAt = clock.now`. That file wasn't on my list, but the new field forces the change and it makes the assertion stricter. `FakeTaskOperations` didn't need changing.

**Checks** (from `apps/mobile`)
1. `./gradlew :composeApp:checkSharedSources :androidApp:assembleDebug :composeApp:testAndroidHostTest --tests 'app.dayflow.reminder.*' --tests 'app.dayflow.data.*'` exited 1.
   - `checkSharedSources` and `assembleDebug` ran without error (the failure was in the test task).
   - 350 tests in 23 classes, 2 failures:
     - `TaskRepositoryTest.reopenClearsCompletedAt`, fixed afterwards;
     - the escalated `ReminderRescheduleReceiverTest` case above.
   - All 10 of 10 pass in `ReminderFollowUpF001Test` (the 4 that were RED now pass), all 13 in `TaskReopenedAtRepositoryTest` and all 4 in `TaskMigrationV4Test`.
2. `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.data.TaskRepositoryTest'` exited 0: 33 tests, 0 failures.

The full scoped run has not been repeated since that fix.

**Deviations from plan 002**: none.

Logs and result XMLs are in `C:\Users\mmiha\AppData\Local\Temp\claude\s\844127967963\scratchpad`: `d019-run1.log`, `d019-run2.log`, and the folders `d019-run1` and `d019-run2`.

Files changed:
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\task\Task.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskEntity.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskMapping.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskDao.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\DayflowDatabase.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\reminder\ReminderReconciler.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\schemas\app.dayflow.data.DayflowDatabase\4.json` (new)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\TaskMigrationV4Test.kt` (new)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\TaskMigrationV3Test.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\TaskMigrationTest.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\TaskRepositoryTest.kt`
