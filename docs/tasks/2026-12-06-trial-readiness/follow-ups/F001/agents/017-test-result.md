The RED regression tests are written and run on the unfixed code (head `d50d6bb`). The four tests that should fail do fail, and the four suppression tests pass. It compiled cleanly and no test was impractical.

**Command:** `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.reminder.ReminderFollowUpF001Test'`, from `apps/mobile`. Exit 1, "8 tests completed, 4 failed", which is the expected RED.

**File:** `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/reminder/ReminderFollowUpF001Test.kt`. It is a new file, so `ReminderReconcilerTest.kt` is untouched. It uses `ReminderHarness`, a fake clock and `ShadowAlarmManager`, with no sleeps.

**F1-1 (a) and (b), expected RED, all failed:**
- `anEditOfNotesBeforeTheLateAlarmStillDeliversOnce`: "the delayed reminder is delivered after a notes-only edit expected:<1> but was:<0>".
- `theSameAlarmObjectFiredTwiceAfterANotesEditPostsOnce`: the same alarm fired through `h.fire`, with expected:<1> but was:<0>.
- `aMoveToAnotherWeekBeforeTheLateAlarmStillDeliversOnce`: "…after the task moved to another week expected:<1> but was:<0>". It uses `moveTasks`, which is what the review flow calls.

**F1-1 (c), expected to pass now and after the fix, all passed:**
- `aDeletedTaskPostsNothingWhenTheLateAlarmArrives`.
- `aCompletedTaskPostsNothingWhenTheLateAlarmArrives`.
- `aRemovedReminderPostsNothingWhenTheOldAlarmArrives`.
- `aReminderChangedToTomorrowIgnoresTheOldAlarmAndKeepsTomorrows`: it also asserts one alarm remains, at 2026-12-08T10:00Z.
- The completed-then-reopened case is not duplicated. The existing `ReminderReconcilerTest.reopenedAfterItsTimeAPendingInexactAlarmDoesNotPost` covers it.

**F1-2, expected RED, failed:**
- `changingADeliveredReminderRemovesOnlyItsOldNotification`: "A's old notification is gone once its reminder changed expected null, but was: Notification(channel=reminders…)". The later assertions are not reached until the fix: B stays showing, one alarm for A at tomorrow 10:00, A posts once, and a second fire posts nothing.

For the suppression cases I send the old alarm's saved `Intent` through `handleAlarm`. Firing it with `h.fire` would cancel the same-keyed PendingIntent and wrongly remove tomorrow's alarm.
