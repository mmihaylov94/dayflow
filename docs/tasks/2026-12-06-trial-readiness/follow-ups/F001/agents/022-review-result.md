**D022 review (F001, snapshot b020ce4e…, diff against d50d6bb)**

Both reminder fixes are in place and I found nothing blocking. The gate is approve, but it stays open until the coordinator's full host run reports, because no full run has passed on this snapshot yet.

**F1-1: fixed**

- **New rule.** A late reminder is now dropped only if the task is completed, more than a day late, or was reopened after the reminder time. A notes edit or a move no longer drops it. This is at `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\reminder\ReminderReconciler.kt:132-133`:
  ```kotlin
  !task.isCompleted && now - at <= MISSED_REMINDER_WINDOW && task.reopenedAt.let { it == null || it <= at }
  ```
- **Alarm route.** `deliverFromAlarm` (`ReminderReconciler.kt:77-78`) also requires the task to exist, its current reminder to equal the alarm's, and no earlier delivery. So deleted tasks, removed or changed reminders, and the same alarm firing twice are still suppressed.
- **Only a reopen sets the field.** The single writer is `markIncomplete` at `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskDao.kt:137` (`reopened_at = :updatedAt`, guarded by `completed_at IS NOT NULL`).
- **Each owner requirement has a test:**
  - Notes edit, the same alarm fired twice after an edit, and a move each deliver exactly once on the alarm route: `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\reminder\ReminderFollowUpF001Test.kt:63-169`.
  - Deleted, completed, reminder removed, and reminder changed to tomorrow are still suppressed (same file).
  - Reopen after the time on the alarm route: the existing `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\reminder\ReminderReconcilerTest.kt:206-229` still holds (completed and reopened at 09:20, late alarm at 09:40, nothing posted).
  - Boot/TimeChanged route: `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\reminder\ReminderRescheduleReceiverTest.kt:141-167` (an edit and a move give 2 posts, and none are repeated on TimeChanged) and `:169-183` (a reopen after the time suppresses the Boot delivery).

**F1-2: fixed**

- **Fix.** `ReminderReconciler.kt:113-122` reads the showing notifications and the delivered record only after the missed reminders are posted at `:107-111`, which is the CF-1 ordering. It then cancels a notification only when its task's current reminder differs from the delivered mark, and prunes marks after that.
- **Tests** (`ReminderFollowUpF001Test.kt:173-242`):
  - Changing a delivered reminder: A's old notification is gone, B's stays (only B is showing), and tomorrow's alarm is set. Firing that alarm gives exactly one new post; firing it again adds none.
  - CF-1, for both TimeChanged and Boot: A's missed reminder is posted and stays showing, B's stale notification is cancelled, and B's new alarm is kept.

**Migration and data: correct**

- **Version 4.** `DayflowDatabase.kt` declares version 4 with automatic migrations 1→2, 2→3 and 3→4, and still has no destructive fallback.
- **Schema file.** `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\schemas\app.dayflow.data.DayflowDatabase\4.json` uses identity hash `82eb8c4e2b3d60ec233996423e0866c7` in both the header and the setup query. The change is one nullable `reopened_at INTEGER` column. Indices are unchanged, and `3.json` is untouched.
- **Migration tests.** `TaskMigrationV4Test` builds a real v3 file and checks four things: every row and field survives, the new column is null after the upgrade, nothing is wiped, and only a reopen sets the column.
- **Every other write keeps the field.** `TaskReopenedAtRepositoryTest` (13 tests) shows that complete, edit, reminder change, moves, a "This and following" split and adoption all leave it alone, and that new rows start null.
- **Version expectations.** `TaskMigrationTest` and `TaskMigrationV3Test` now expect version 4. The "newer database version is not wiped" test now stamps version 5 (CF-3).

**Tests**

- **They hit the bugs.** The RED evidence (`evidence/001-red.md`) shows the notes-edit, same-alarm-twice, move and F1-2 tests failing on the old code with exactly the expected messages, so they exercise the real defects.
- **Nothing weakened beyond S-F1-3.** The changes are the version bumps and `TaskRepositoryTest.reopenClearsCompletedAt`, which now also expects `reopenedAt = clock.now`, a stricter check.
- **The S-F1-3 rewrite kept its coverage.** The Boot route still checks suppression through the new reopen case, and the TimeChanged run still checks for no repeats.

**New findings (all optional, none blocking)**

1. **Optional (low): a narrow window can lose a shown reminder.** `ReminderReconciler.kt:136-137` posts the notification, then writes the delivered mark. The F1-2 cancel treats a missing mark as stale. If the process dies between those two calls, the next check removes the notification, and the alarm has already fired, so it comes back only on a Boot or TimeChanged check.
   - Smallest fix: write the mark before posting. That turns the failure into "missed once" rather than "shown then removed".
   - Or accept it as is. Treating a missing mark as stale also clears notifications left behind under the old code after an upgrade.
2. **Optional (low): the test fake does not record reopens.** `FakeTaskOperations.reopenTask` at `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\testing\FakeTaskOperations.kt:319` does not set `reopenedAt`, unlike the documented repository contract (`TaskRepository.kt:298-299`). No current test reads the field, so nothing is wrong today. Fix: add `reopenedAt = clock.now()` to the copy.
3. **Information only: reopens made before the upgrade are not recorded.** They read back as null after v3→v4, so a task reopened after its time under v3 can still get one late delivery on a Boot inside the one-day window. The `TaskMigrationV4Test` KDoc documents this. No action.
4. **Information only: one route-specific case is not tested separately.** Reopen suppression on the TimeChanged route has no test of its own. It uses the same `isDeliverable` code as the tested Boot case. No action.

**Evidence gaps**

- **Full host run: pending.** The coordinator's `checkSharedSources build assembleAndroidDeviceTest --rerun-tasks` on b020ce4e… has not reported, and this approval does not cover it.
- **GREEN evidence used.** I read the D019 result (10/10, 13/13 and 4/4, plus `TaskRepositoryTest` 33/33 after its fix). D019 itself says its full scoped run was not repeated after that fix. For the later 64-test GREEN run I relied on the prompt's summary of D020/D021.
- **No device evidence yet.** Nobody has checked the v3→v4 upgrade over an existing emulator install, including the CF-4 identity check, or notification removal on a real device. Both are outside this source review.

Gate: approve (pending the coordinator's host-check result on b020ce4e…)
