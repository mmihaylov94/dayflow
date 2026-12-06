The D020 tests are written but not compiled or run. Per your instruction I have not run Gradle, and `Task.reopenedAt` doesn't exist until A finishes, so the new files won't compile until then. I'll run them when you say A is done, with `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.reminder.ReminderFollowUpF001Test' --tests 'app.dayflow.data.TaskReopenedAtRepositoryTest'`.

**CF-1** (`ReminderFollowUpF001Test.kt`, two additions, the 8 existing tests untouched):
- `aTimeChangeCheckPostsAMissedReminderAndCancelsAStaleOne`
- `aBootCheckPostsAMissedReminderAndCancelsAStaleOne`

Both use one 09:30 check. A's missed reminder must post and keep showing, B's stale notification must be cancelled, and B's alarm must be set for tomorrow. On the unfixed code they should fail on the B-cancel assertion.

**CF-2** (new `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/TaskReopenedAtRepositoryTest.kt`, 13 tests):
- **Set or start null:**
  - reopen sets the clock time;
  - a second reopen moves it to the latest;
  - reopening a never-completed task leaves it null;
  - new tasks and generated occurrences start null;
  - complete alone leaves it null.
- **Kept:**
  - complete after reopen;
  - notes edit;
  - reminder edit;
  - move to another week;
  - move to the Inbox;
  - "This and following" split of a reopened occurrence;
  - adoption of a reopened stray row.
- **Persistence:** it survives a database reopen.

The adoption case reuses the existing stray-row scenario from `TaskSeriesChainTest`. Assertions use `Task.reopenedAt` plus a raw `reopened_at` read.

No product defect found yet.
