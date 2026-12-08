F002, D048: repair review finding S1 in your own test file. See follow-ups/F002/decisions/001-review-dispositions.md
and the reviewer's result agents/046-code-reviewer-g1-result.md ("Minor").

In `androidHostTest/.../planner/WeeklyPlannerRepositoryIntegrationTest.kt`, for the G1 cases you added and in
`tearDown`: cancel the ViewModel scope and join it before closing or reopening the database
(`scope.coroutineContext.job.cancelAndJoin()` or the equivalent), and replace the fixed `delay(300.milliseconds)`
with a definite completion signal (for example await the saved state or the storage write). Keep every assertion;
do not weaken any. You own only that file (and fixtures, if needed). The fix is committed at 9f194d0. Do not commit.

Run, as the only check runner, from apps/mobile: that class three times in a row, then TaskReminderRepositoryTest and
the full `:composeApp:testAndroidHostTest` once. Report the change and the counts.
