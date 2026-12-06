Assignment: D019, dayflow-implementer, logical worker W-impl-A, resume (runtime aabf95af7db9f33ef), follow-up F001, phase fix (repair round 1 of at most 2 for these findings).

Context: there are two owner review findings on PR #19. Read `docs/tasks/2026-12-06-trial-readiness/follow-ups/F001/plan.md`, then `plan-002.md`, which takes precedence. Also read the critique dispositions CF-1..CF-6 in `follow-ups/F001/decisions.md`, and the RED evidence `follow-ups/F001/evidence/001-red.md`. Head is `d50d6bb` plus the new test file `ReminderFollowUpF001Test.kt` (W-test's). Do not edit that file.

Goal and done condition:
- **F1-1.** Replace the `task.updatedAt <= at` rule with "not reopened after the reminder time" (`task.reopenedAt == null || task.reopenedAt <= at`). This needs:
  - a nullable `reopened_at` column through schema v4 with `AutoMigration(3, 4)` and an exported `4.json`;
  - `Task.reopenedAt: Instant? = null`, mapped both ways;
  - `markIncomplete` setting `reopened_at = :updatedAt` in its existing UPDATE, with every other UPDATE leaving the column unchanged.
  - Keep destructive fallback off. Update the `DayflowDatabase` KDoc for v4. Update the class KDoc in `ReminderReconciler` and the `Reminder.kt` KDoc that describe the old rule.
- **F1-2.** In `reconcileLocked`, after missed reminders are posted and after the existing non-candidate cancel, cancel the showing reminder notification of every candidate whose current `reminderAt` differs from a **fresh** read of the delivered record (a missing mark counts as different). Do this before the delivered pruning (CF-1).
- **Tests (yours):**
  - New `androidHostTest/.../data/TaskMigrationV4Test.kt`: v3 to v4 keeps every row, ID and series field, leaves `reopened_at` null, and upgrades a v1 or v2 database to v4 as well, if the existing helpers make that cheap.
  - CF-3: in `TaskMigrationV3Test.aNewerDatabaseVersionIsNotWiped`, stamp the current version + 1 instead of 4.
  - Make any minimal mechanical updates the new field or version forces in existing tests (`TaskMigrationTest` expected version, and similar). Do not weaken an assertion.
- **Done:**
  - `./gradlew :composeApp:checkSharedSources :androidApp:assembleDebug :composeApp:testAndroidHostTest --tests 'app.dayflow.reminder.*' --tests 'app.dayflow.data.*'` passes from `apps/mobile`.
  - All 8 tests in `ReminderFollowUpF001Test` pass, including the 4 that were RED.

Ownership (write): `task/Task.kt`, `task/Reminder.kt` (KDoc), `data/*`, `schemas/app.dayflow.data.DayflowDatabase/4.json`, androidMain `reminder/ReminderReconciler.kt` (and `ReminderNotifications.kt` only if needed), `TaskMigrationV4Test.kt`, `TaskMigrationV3Test.kt` (the CF-3 line), `TaskMigrationTest.kt` (mechanical only), and `commonTest/.../testing/FakeTaskOperations.kt` only if the reopen in the fake must record `reopenedAt` for parity.

Not yours:
- `ReminderFollowUpF001Test.kt`.
- `ReminderReconcilerTest.kt`.
- New repository tests for `reopened_at`. W-test writes those in parallel, against the settled interface `Task.reopenedAt: Instant?` and the `reopened_at` column. Tell me if you must deviate from that interface.
- `planner/*`, `docs/`.

Checks: you are the only Gradle user until you report; W-test is not running Gradle meanwhile. Report the exact commands, exit codes and test counts.

Return (≈200 words): the changes per finding, the migration and identity hash, the tests and results, and any deviation from plan 002.
