# F001 plan 001 (coordinator)

## Requested change

Two reminder fixes on PR #19, each with a deterministic regression test written first that fails on the current code (RED) and passes after the fix (GREEN). Then an independent review, the audit, and delivery on the same branch and PR.

## Findings

### F1-1: a delayed reminder is lost after an unrelated edit or move

- **Cause** (`ReminderReconciler.isDeliverable`): a passed reminder posts only if `task.updatedAt <= reminder instant`. Editing notes or moving the task after the reminder time, but before the late inexact alarm arrives, bumps `updatedAt`, so the alarm is dropped. This is the C-5 side effect that review 001 accepted as R1-4 for owner review; the owner has now rejected it.
- **Why `updatedAt` cannot simply be dropped:** the rule also covers "completed and reopened after the reminder time with no check in between" (`ReminderReconcilerTest.reopenedAfterItsTimeAPendingInexactAlarmDoesNotPost`). The stored data has nothing else that tells a reopen apart from an edit.
- **Fix (scope decision S-F1-1):** a nullable `reopened_at` (epoch ms) column on `tasks`.
  - Every path that clears a completion sets it to now, inside the same write.
  - Nothing else touches it: edits, moves, reminder changes, completion and generation leave it unchanged. A task that is copied or split, such as a series piece, starts with null.
  - Schema v4 is added through `AutoMigration(3, 4)` with an exported `4.json` and a migration test from v3 that keeps every row and leaves `reopened_at` null. Destructive fallback stays off.
  - v3 is not edited in place: emulator installs already hold v3, so changing its identity would break them.
- **New rule for a passed reminder** (from its alarm or as a missed one): the task exists and is unfinished, its reminder equals the value the alarm carried, that value isn't recorded as delivered, it's at most 24 hours late, and the task was not reopened after the reminder time (`reopenedAt == null || reopenedAt <= instant`).
- **Unchanged rules:**
  - Deleted: the task is null.
  - Completed: `isCompleted`.
  - Reminder removed: null.
  - Reminder changed: value mismatch, the obsolete callback.
  - Delivered once: the delivered mark.
- **Regression tests** (`androidHostTest/.../reminder/`; the test writer chooses the class names):
  - (a) Exact alarms off, reminder 10:00 local, a data-change check at 10:00:30 keeps it pending. At 10:01 edit only the notes, and the check runs. At about 10:05 the alarm fires: exactly one post, and the same alarm firing again does not post a second time.
  - (b) The same with a move to another week at 10:01.
  - (c) Kept suppression in the same pending-alarm window, each with zero posts:
    - deleted;
    - completed;
    - completed and reopened after 10:00 with no check in between (the existing test);
    - reminder removed, then the old callback fires;
    - reminder changed to tomorrow, then the old callback fires, and tomorrow's alarm stays set.
  - (a) and (b) must fail on the current code; (c) must pass before and after.

### F1-2: changing a reminder leaves the old notification showing

- **Cause** (`reconcileLocked`): a showing notification is cancelled only when its task stops being a reminder candidate (finished, deleted, reminder removed). A candidate whose reminder changed keeps the old notification.
- **Fix:** in every check, cancel the showing reminder notification of any candidate whose current reminder value isn't the one recorded as delivered. This runs before the delivered record is pruned. A showing notification without a matching delivered mark counts as stale. Notifications of other tasks stay. The existing pruning then drops the old delivered mark, so the new value schedules and later delivers once.
- **Regression test** (`androidHostTest/.../reminder/`, Robolectric `ShadowNotificationManager`):
  - Tasks A and B both fire and are delivered, and both notifications show.
  - A's reminder changes to tomorrow, then a data-change check runs (this is what the app's own check does after the edit).
  - A's notification is gone and B's still shows. Exactly one alarm is set for A, at tomorrow's time.
  - Firing it posts A once, and firing it again does not repost.
  - Must fail on the current code.

## Ownership and sequence

1. **RED** (W-test, resume): the regression tests above, run on the unfixed code. Owns new test files under `androidHostTest/.../reminder/` and additions to `ReminderReconcilerTest.kt` only. In parallel, **targeted critique** (W-critic, resume, read-only) of S-F1-1 only, because it adds a migration.
2. **Fix** (W-impl-A, resume, after RED and the critique dispositions):
   - Files: `task/Task.kt`, `data/*` (entity, DAO, mapping, repository, database v4), `schemas/.../4.json`, androidMain `reminder/ReminderReconciler.kt` (plus `ReminderNotifications.kt` only if needed), and `task/Reminder.kt` KDoc.
   - Tests: a new `TaskMigrationV4Test.kt` (or an addition to the v3 test) and the minimal mechanical test updates the new field forces.
   - Not A's: the RED tests, which must not be weakened.
3. **GREEN and host check** (coordinator, sole Gradle runner): the regression tests by name, then `checkSharedSources build assembleAndroidDeviceTest --rerun-tasks`.
4. **Independent review** (W-review, resume, read-only) of the delta and both dispositions, using the actual RED and GREEN evidence. **Docs** (W-docs, resume): DATA_MODEL v4, the V1_SPEC AC-49 and AC-50 wording, P-24 and the C-5 rule, and removal of the side effect from the owner-review lists. These two run in parallel.
5. **Device observations** (coordinator, emulator API 36, debug build of the final content): the F1-2 sequence (a delivered notification stays visible, open from the launcher, change the reminder to tomorrow) and, if timing allows, F1-1 with exact alarms off. Recorded separately from the host results.
6. **Delivery:** outcome report, commit, push to the same branch (the PR is already draft), the three required checks on the final head, then ready. No merge.

## Repair budget

At most two repair rounds for F1-1 and F1-2; none spent yet.
