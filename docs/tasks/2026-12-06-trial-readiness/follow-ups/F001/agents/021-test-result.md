All D021 and D020 tests pass on A's fix, and I found no product defect.

**Changes (`ReminderRescheduleReceiverTest.kt` only)**
- I replaced `anEditOrMoveAfterTheReminderTimeMeansItWasSeenAndNothingIsDeliveredLate` with `anEditOrMoveAfterItsTimeStillDeliversLateOnce`.
  - An edited task and a moved task both had a missed 09:00 reminder.
  - After the Boot check there are 2 posts.
  - After the TimeChanged check there are still 2 posts: one per task, none repeated.
  - Both notifications show.
  - `store.delivered()` holds both tasks' 09:00 value.
- I added `aReopenAfterItsTimeSuppressesTheBootDelivery`.
  - A missed reminder's task is completed at 09:30 and reopened at 09:40, with no check in between.
  - Boot posts nothing, shows no notification and marks nothing delivered.
- The other tests in that file are unchanged.

**Run**
- Command, from `apps/mobile`: `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.reminder.*' --tests 'app.dayflow.data.TaskReopenedAtRepositoryTest'`.
- Exit 0, BUILD SUCCESSFUL in 41 s. It compiled with no errors.
- Counts, with 0 failures, errors or skips in every class:

| Class | Tests |
| --- | --- |
| `OpenTaskIntentTest` | 3 |
| `ReminderAlarmReceiverTest` | 12 |
| `ReminderFollowUpF001Test` | 10 |
| `ReminderReconcilerTest` | 15 |
| `ReminderRescheduleReceiverTest` | 11 |
| `TaskReopenedAtRepositoryTest` | 13 |
| **Total** | **64** |

- `ReminderFollowUpF001Test` includes the earlier RED cases, the F1-1 (a) and (b) tests and the F1-2 test, now passing, plus the two CF-1 tests (TimeChanged and Boot).
