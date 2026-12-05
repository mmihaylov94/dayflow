**D031 outcome: both regressions fail on the unchanged product code at c66badd, and both failures are real defects, not harness problems.** I changed no production code.

**File:** `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\RecurrenceReviewRegressionTest.kt` (new, using `RepositoryHarness`). The owner's steps are kept as written.

**Command:** `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.data.RecurrenceReviewRegressionTest' --console=plain`, run from `apps/mobile`.
- **Exit code:** 1, with 2 tests run and 2 failed.
- **Logs:** `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d031-red.log` is the first run. `d031-red2.log` is the final run, with the same failures plus a before-state print line. Per-test output is in `apps/mobile/composeApp/build/test-results/testAndroidHostTest/TEST-app.dayflow.data.RecurrenceReviewRegressionTest.xml`.
- The first compile and run had no setup or compile errors; the only edit after it was the print line.

## `restartingAPreservedOccurrenceKeepsOneTaskPerDate` (item 1)
- **Steps:** daily series from 5 Dec, prepared through 20 Dec. Complete 8 Dec. Change 6 Dec and following to weekly. Set the preserved 8 Dec row to daily with "This occurrence". Then prepare, reopen and prepare again.
- **Assertions:**
  - The owner's check is that 13 Dec has one task.
  - I strengthened it to exactly one task per date from 7 to 20 Dec, plus 13 Dec, 20 Dec and 8 Dec each exactly once.
  - The check runs after the edit and one prepare, after repeated prepares, after reopen, and after reopen plus a further prepare.
- **Failure at the first check ("after the edit and one prepare"):**
  `dates in 7 to 20 Dec with other than exactly one task; all counts {2026-12-08=1, 09=1, 10=1, 11=1, 12=1, 2026-12-13=2, 14=1, 15=1, 16=1, 17=1, 18=1, 19=1, 2026-12-20=2} expected:<{}> but was:<{2026-12-13=2, 2026-12-20=2}>`
- **Observed duplicates:** 13 Dec and 20 Dec each have two tasks, matching prompt item 1.
- **Not reached:** the repeated-prepare, reopen and post-reopen stages, because the first check already fails. They will run once the fix is in.
- **Side output:** the 8 Dec row's editor repeat before the daily edit printed as `null`. That is the "preserved occurrence is no longer recurring" state the scenario relies on.

## `restartingAStoppedSeriesKeepsCompletedHistory` (item 2, R-14)
- **Steps:** daily series from 5 Dec. Edit 8 Dec individually with "This occurrence" (title "Vitamins with breakfast", notes "Only the 8th"), then complete it. Stop the series on 10 Dec. Restart from the 10 Dec occurrence as weekly with 1 Dec as its due date.
- **Checks:**
  - Before the restart, 8 Dec has repeat Daily and is completed.
  - After the restart, after a prepare and after reopen, 8 Dec must keep its editor repeat, series id, occurrence, task id, completion timestamp, title, notes and due date.
- **Failure at the first check ("after the restart: 8 Dec editor repeat"):**
  `expected:<DAILY> but was:<WEEKLY>`
- **Observed on 8 Dec:**

  | | Repeat | Series | `completedAt` |
  |---|---|---|---|
  | Before the restart | DAILY | `e4701dc5-019a-4104-ae5a-689ba3df01a6` | `2026-12-05T09:02:00Z` |
  | After the restart | WEEKLY | `ec4067c0-80f3-4a19-b42b-c68ec9f29eb4` | `2026-12-05T09:02:00Z` |

  - Because the first assertion stops the test, the title and notes comparisons were not reached.
  - The task id and completion timestamp are unchanged at this point. The reported symptom is that the completed row is relinked into the new weekly series, so its rule and series id change.

## Harness limits
The harness could express both scenarios, and nothing was left out. I only drive the repository, not the editor screen, so "changes in the editor" is checked through `initialRepeat(task)`, the same function the editor uses for its Repeat field.
