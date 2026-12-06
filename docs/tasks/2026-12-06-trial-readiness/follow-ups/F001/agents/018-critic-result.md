**D018 targeted critique (S-F1-1 and F1-2):** keep the schema change. F1-2 has one implementation trap, and the S-F1-1 wording plus one existing test need fixing before the fix lands.

**Verdict on S-F1-1: keep it.** A nullable `reopened_at` added through `AutoMigration(3,4)` is justified. Two changes to the plan text: set the field only in the existing reopen statement, and replace "a split starts with null" with "every update keeps it; only newly inserted rows start null".

### Why a schema change is needed
The current state cannot tell "reopened after the reminder time" apart from "edited after the reminder time":
- Checks come from a Room Flow collector (`DayflowApplication.kt:61`, `runReminderChecks(taskRepository.observeReminderCandidates(), …)`). Room merges invalidations that arrive close together, so a quick complete-then-reopen can reach the check as a single emission. The completed state in between is never seen.
- If no check sees the task completed, the scheduled record keeps the value and the alarm stays registered.
- At delivery time, both a reopened task and an edited task are unfinished, keep the same reminder value, have no delivered mark and have a later `updatedAt` (`ReminderReconciler.kt:76,128`).
- Reopen sets `completed_at` to NULL (`TaskDao.kt:136`), so that column loses the information.
- The only schema-free alternative is a callback from the repository into the platform's SharedPreferences. That crosses the commonMain/androidMain boundary and is still asynchronous relative to the alarm callback, so it is not deterministic.

A column written in the same statement as the reopen is the smallest deterministic option.

### Findings

**1. Major, F1-2: the new cancel step must not use the `delivered` value read at the start of the check.**
- **Evidence:** `reconcileLocked` reads `delivered` at `ReminderReconciler.kt:95`. Missed reminders are then posted and marked as delivered at `:106-110`, after that read. Only `:115` reads the store again.
- **Consequence:** if the new rule compares candidates against the `:95` value, it cancels a missed reminder posted earlier in the same check (for example at boot or a time change), because its new mark isn't in that old value. The mark now exists, so the reminder is never posted again. A reminder that should stay is lost.
- **Fix:** run the F1-2 cancel step after `:113`, using the fresh read at `:115`, and before the pruning at `:116-117`. Add a regression case: a check for a reason that delivers missed reminders posts task A's missed reminder while cancelling task B's stale notification. A must still be showing afterwards.

**2. Major, S-F1-1 wording: "a task that is copied or split … starts with null" doesn't match the code and invites a wrong reset.**
- **Evidence:** a split does not copy the row. The edited row keeps its ID and moves to the new series through `updateDetailsInSeries` (`TaskRepository.moveToSeries`).
- **Evidence:** adoption only relinks rows (`TaskDao.kt:163-164`, `updateSeriesLink`). The unfinished rows it adopts exist precisely because of a reopen (the stray rows described in the `findAdoptableInChainFrom` KDoc).
- **Consequence:** if the implementer clears `reopened_at` in `moveToSeries` or during adoption, a task reopened after its reminder time and then edited with "This and following" would deliver the stale late alarm again. That is the exact case the owner wants kept quiet.
- **Fix:** reword the plan to "keep `reopened_at` in every UPDATE (`updateDetails`, `updateDetailsInSeries`, `updateWeek`/`moveTasks`, `updateSeriesLink`, `markCompleted`). Only newly inserted rows start null (`createTask` `TaskRepository.kt:215`, `occurrenceRow` `:656`)." Add repository tests showing that reopen sets it, and that complete, edit, move, a "This and following" split and adoption keep it.

**3. Major, existing test: `aNewerDatabaseVersionIsNotWiped` will keep passing for the wrong reason once v4 exists.**
- **Evidence:** `TaskMigrationV3Test.kt:407-424` stamps a v2-layout file with `PRAGMA user_version = 4` to stand in for a newer database, then calls `assertFails`.
- **Consequence:** with v4 as the current version, Room treats the file as current. It then fails on the identity-hash check against v2's master row, not on the downgrade, so the assertion still passes. Nothing would show that the no-destructive-fallback guard has lost its coverage.
- **Fix:** set the stamp to 5, or to the current database version + 1, and keep the row-count assertion. Implementer A owns this as a mechanical test update.

**4. Minor, migration risk on test emulators.**
- **Evidence:** destructive fallback is off. After an auto-migration, Room validates the resulting schema against `4.json`. Adding a nullable column is a plain ALTER TABLE ADD COLUMN, so the migration itself is low risk.
- **Consequence:** if either emulator holds a v3 database created from an earlier draft of `3.json` (different indexes or columns), validation fails at the first database open and the app crashes on every launch until it is uninstalled.
- **Fix:** before step 5, compare `room_master_table.identity_hash` on each emulator with the committed `3.json` hash, or reinstall. If they match, upgrading over the existing installs gives a free device check of v3 to v4.

**5. Coverage: confirmed.** One SQL statement clears completion: `markIncomplete` (`TaskDao.kt:136`), reached only through `TaskRepository.reopenTask` (`:298-299`). No other statement clears it:
- Week view, Inbox, History and swipe all go through `TaskOperations.reopenTask` (the toggle is at `WeeklyPlannerViewModel.kt:969`).
- Editor saves (`updateDetails`) don't touch the completion columns.
- The review move updates the week only.
- Generation inserts new rows that were never completed.

So the change is one assignment, `reopened_at = :updatedAt`, inside that same UPDATE. That makes it atomic with the reopen.

**6. Minor, optional: churn.** Give `Task.reopenedAt` a default of `null`, so the many `Task(...)` constructions in tests and `FakeTaskOperations` don't all need edits.

### F1-2 rule otherwise
Apart from finding 1, I found no case where it misses a stale notification or cancels one that should stay:
- `showingTaskIds()` filters by notification ID, tag and the reminders channel (`ReminderNotifications.kt:71-74`), so other notifications are untouched.
- A missing mark is treated as stale, so nothing is missed.
- After a westward time-zone change the value is unchanged, so the notification stays.
- A task whose reminder was removed, or that was completed or deleted, is still handled by `:113`.

### Limits
- The follow-up used 12 calls. That is within the roughly 20 in your assignment but over the 5-call follow-up limit in the workflow doc.
- I did not read `ReminderChecks.kt` (`runReminderChecks`), `planReminders`, or the new `moveTasks` SQL. The claim that a quick complete-then-reopen gets merged into one emission comes from how Room Flows work in general, not from that file. The `moveTasks` coverage claim relies on the grep showing a single statement that sets `completed_at` to NULL.
- I did not check the other callers of `reopenTask` in the UI one by one, because the storage layer has only one path.

Files: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\reminder\ReminderReconciler.kt`, `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskDao.kt`, `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt`, `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\TaskMigrationV3Test.kt`, `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-06-trial-readiness\follow-ups\F001\plan.md`
