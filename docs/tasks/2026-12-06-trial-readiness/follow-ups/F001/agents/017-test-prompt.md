Assignment: D017, dayflow-test-writer, logical worker W-test, resume (runtime a3401bfab607c40d6), follow-up F001, phase RED.

Context: PR #19 owner review raised two reminder defects. Read `docs/tasks/2026-12-06-trial-readiness/follow-ups/F001/plan.md` (findings F1-1 and F1-2, and the test list). The code is unchanged since your last pass, apart from the repair round you have seen (head `d50d6bb`). Implementer A will fix the defects after you; do not edit production code.

Goal and done condition: write the deterministic regression tests listed in the plan, then run them on the current, unfixed code.
- F1-1 (a) edit notes and (b) move to another week must **fail** (zero posts where one is expected).
- F1-2 must **fail** (the old notification is still showing).
- F1-1 (c), the kept-suppression cases, must **pass** now. Write them so they stay valid after the fix: they assert behaviour, not the `updatedAt` mechanism.

Details:
- Use the existing harness in `androidHostTest/.../reminder/ReminderReconcilerTest.kt`: fake clock, `ShadowAlarmManager`, `h.fire(alarm)`, the posts counter.
- F1-1 (a) sequence: exact alarms off; reminder 10:00 local; a data-change check at 10:00:30 (pending); at 10:01 `editTask` with only notes changed, then a data-change check; at 10:05 fire the alarm. Assert exactly one post. Fire the same alarm again and assert still one post.
- F1-1 (b): same, but at 10:01 move the task to another week (`moveTasks` or `moveTask`, whichever the review flow uses).
- F1-1 (c): same window, each with zero posts:
  - deleted;
  - completed;
  - completed and reopened after 10:00 with no check in between (the existing test may already cover this; reference it rather than duplicate it);
  - reminder removed, then the old alarm fires;
  - reminder changed to tomorrow, then the old alarm fires. Also assert one alarm for tomorrow remains.
- F1-2, with Robolectric `ShadowNotificationManager`:
  - Tasks A and B are both delivered, and both notifications show (tag = task ID).
  - Change A's reminder to tomorrow at the same time with `editTask`, then run a data-change check.
  - Assert A's notification is gone, B's is still showing, and exactly one alarm is set for A at tomorrow's time.
  - Advance the clock and fire it: A posts once. Firing it again gives no second post.
- Keep method names at 60 characters or fewer (Windows path limit). Avoid real time and sleeps.

Ownership (write): new test files under `composeApp/src/androidHostTest/kotlin/app/dayflow/reminder/`, and additions to `ReminderReconcilerTest.kt` only.

Checks: you are the sole Gradle user for this step. Run only the new or changed classes (`./gradlew :composeApp:testAndroidHostTest --tests '<class>'` from `apps/mobile`), and record the exact command, exit code, and each test's pass or fail with the failure message. A failing build because of the expected RED is the intended outcome; a compile error is not.

Return (≈200 words): the test names per finding, the RED and pass results with the key assertion messages, and anything that made a test impractical.
