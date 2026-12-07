## G1 review (D046)

The fix matches the G1 rule and I found no defect in it. I have two findings: a minor test-reliability issue and a wording nit for you to decide on. I had no shell, so I read the files as they are in the worktree (assumed to be 9f194d0), not `git diff 7a17448 9f194d0`, and every check result is as the agents reported it.

**The rule holds.**
- **One window check for a split.** `splitsRecurringSeries` (`Reminder.kt:75–76`) is used by all three:
  - The editor skips the deadline check for splits (`WeeklyPlannerViewModel.kt:1089–1091`) and measures only the placed reminder from `reminderBase` (`:1179–1190`).
  - The repository (`TaskRepository.kt:1310–1316`) and the fake (`FakeTaskOperations.kt:709–712`) exempt splits from the deadline check.
- **The explicit date and time are kept as entered** (`splitReminder` is unchanged).
- **Error kinds:** a dated split is refused with OUTSIDE_WINDOW and an undated one with OUTSIDE_OCCURRENCE_WINDOW (`WeeklyPlannerViewModel.kt:1093–1094`). Non-split saves still check the draft's deadline first, as before (`:1091`).
- **No path where `splitsRecurringSeries` is true but `split` doesn't run, whenever a template is taken:**
  - `isRecurring` means the row's series repeats after it (`Task.kt:135`), which is the same condition `editStored` uses to treat the row as recurring (`TaskRepository.kt:686`).
  - The "nothing series-wide changed" branch (`:719`) can't take it, because `changesSeries` includes the reminder (`:1063`) with the same minute-rounded comparison as `takesReminderTemplateFromDraft`.
  - With a repeat, the save goes to `split` (`:732–733`). Once per week and undated splits also go through `split`.
  - An inherited reminder takes no template, so it isn't checked, as before.
- **A refusal writes nothing.** Before the template check (`:787`), `split` only reads (`seriesOf`, `findChainEnd`) and runs pure placement code; the first write is `updateUntil` (`:788`). The whole edit runs in one immediate write transaction (`:1319–1320`), so a precondition failure rolls it back.
- **No regression on the other paths:** create, add-repeat and restart still check the draft's deadline, and `startReminder`, This occurrence and Once per week are unchanged. R2 / P-34 item 27 is unchanged.
- **The tests mean something.**
  - The accepted Dec 18 and Dec 24 cases reload from a reopened repository and check the occurrence, the week, the deadline and the exact reminder (`WeeklyPlannerRepositoryIntegrationTest.kt:305–329`).
  - The Dec 11 and Dec 25 refusals compare every task and series column before and after, plus three weeks of rows. They also check OUTSIDE_WINDOW, no storage failure, More open and Reminder focused (`:331–350`).

**Minor: the new integration tests can leave work running after the database closes, and that can fail a different class's test.**
- **Where:**
  - The ViewModel runs on a real thread pool, `Dispatchers.Default.limitedParallelism(1)` (`:59`), so `runTest` neither controls nor waits for it.
  - `assertSplitSaved` waits a fixed `delay(300.milliseconds)` (`:317`), then calls `scope.cancel()` without joining and closes the database at once (`:319–320`).
  - `assertSplitRefused` never cancels its scope (`:337`). `tearDown` cancels the scopes without joining and immediately calls `closeAndDeleteAll()` (`:64–65`).
- **Effect:** a Room query or post-save job still running hits the closed connection pool. Since kotlinx-coroutines-test 1.7, an uncaught exception from a stray coroutine is reported by whatever `runTest` runs next, in any class. It doesn't touch the other class's database, but it fails that class's test.
- This is consistent with the one-off "connection pool has been closed" failure in `TaskReminderRepositoryTest.aReminderSurvivesReopeningTheDatabase` (it passed 20/20 when rerun) and with the test writer's `SQLITE_BUSY`. I can't prove it is the cause.
- **Fix:** before closing a database, cancel the ViewModel scope and wait for it to finish (`scope.coroutineContext.job.cancelAndJoin()`), in the tests and in `tearDown`. Replace the fixed 300 ms with a definite completion signal.

**Nit, for your decision: the dated refusal names a due date the editor doesn't show.**
- The message says "choose a reminder within 6 days of the due date" (`PlannerText.kt:118`). The plan asks for this text, but the editor still shows the unmoved deadline.
- So the Dec 11 refusal reads as contradictory: the reminder sits on the displayed due date and is still refused. Likewise, Dec 18 is accepted although it is 7 days from the displayed date.
- **Fix:** name the moved deadline in the message (Fri 18 Dec), or show where the row and deadline will move before saving.

**Not verified**
- The diff itself.
- The new test bodies in `TaskSplitReminderTest` and `WeeklyPlannerEditorMoreTest`; I relied on 042's description of them.
- The KDoc edits in `Task.kt` and `TaskOperations.kt`, taken from 045.
- Any test run: the 136-test targeted run and the 1709-test full run with one failure are as reported.
