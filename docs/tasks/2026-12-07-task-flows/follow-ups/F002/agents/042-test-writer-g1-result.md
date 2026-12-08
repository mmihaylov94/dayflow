The G1 regressions are written, and 8 of the 16 new tests fail on the current code for G1. All 28 existing tests in those classes still pass. Nothing is committed and no production code changed. Checks ran from `apps/mobile` with `:composeApp:testAndroidHostTest --tests` on each of the three classes, 44 tests in all, exit 1.

## Files changed (under `apps/mobile/composeApp/src/`)
- `androidHostTest/kotlin/app/dayflow/planner/WeeklyPlannerRepositoryIntegrationTest.kt` (+5 tests, real Room repository)
- `androidHostTest/kotlin/app/dayflow/data/TaskSplitReminderTest.kt` (+6 tests, real repository directly)
- `commonTest/kotlin/app/dayflow/planner/WeeklyPlannerEditorMoreTest.kt` (+5 tests, `FakeTaskOperations`)

## New tests
Short names are used in the integration class because Robolectric's database path hit the Windows length limit with long names.

**Editor through the real repository**
| Test | Result | Failure |
|---|---|---|
| `datedSplitNoReminder` (control) | pass | |
| `datedSplitReminderDec18Saved` | FAIL | editor still open with `OUTSIDE_WINDOW`, no storage failure |
| `datedSplitReminderDec24Saved` | FAIL | same |
| `datedSplitReminderDec11Refused` | FAIL | expected `OUTSIDE_WINDOW`, was `OUTSIDE_OCCURRENCE_WINDOW` |
| `datedSplitReminderDec25Refused` | pass | |

**Real repository directly**
| Test | Result | Failure |
|---|---|---|
| `aDatedSplitWithoutAReminderSavesOnTuesdayWithTheMovedDeadline` (control) | pass | |
| `aDatedSplitReminderOnTheMovedDeadlineIsSavedAndSurvivesAReopen` (Dec 18) | FAIL | `IllegalArgumentException: A repeating task's reminder must be within 6 days of its due date` |
| `aDatedSplitReminderSixDaysAfterTheMovedDeadlineIsSavedAndSurvivesAReopen` (Dec 24) | FAIL | same |
| `aDatedSplitReminderSevenDaysBeforeTheMovedDeadlineIsRefusedChangingNothing` | pass | |
| `aDatedSplitReminderSevenDaysAfterTheMovedDeadlineIsRefusedChangingNothing` | pass | |
| `aRefusedDatedSplitLeavesADifferentStoredReminderAndItsSeriesAsTheyWere` | pass | |

**Editor with the fake**
| Test | Result | Failure |
|---|---|---|
| `aDatedSplitWithoutAReminderSavesOnTuesdayWithTheMovedDeadline` (control) | pass | |
| `aDatedSplitReminderOnTheMovedDeadlineIsSavedAsEntered` | FAIL | "saved" expected null, editor still open |
| `aDatedSplitReminderSixDaysAfterTheMovedDeadlineIsSavedAsEntered` | FAIL | same |
| `aDatedSplitReminderSevenDaysBeforeTheMovedDeadlineIsRefusedWithTheDueDateError` | FAIL | expected `OUTSIDE_WINDOW`, was `OUTSIDE_OCCURRENCE_WINDOW` |
| `aDatedSplitReminderSevenDaysAfterTheMovedDeadlineIsRefusedWithTheDueDateError` | pass | |

## What the tests assert
- **Fixture:** an existing dated Daily occurrence on Fri 11 Dec, due Fri 11 Dec, with the clock on Wed 9 Dec. It is changed to Weekly, Choose days, Tue and Thu, and saved with "This and following".
- **Accepted cases:** the row is on Tue 15 Dec, in the week of 14 Dec, with deadline Fri 18 Dec and the reminder exactly as entered. The repository and integration tests also reload from a reopened repository and check the same values. The integration test additionally reads the row from its new week.
- **Refusals in the real repository:** the existing `IllegalArgumentException`, with `rawSnapshot()` equal before and after (every row and series column). The test also compares the rows, `series()` and the stored reminder, and runs `assertChainInvariant`. One variant has a different stored reminder (Thu 10 Dec 18:00).
- **Refusals in the editor:** `OUTSIDE_WINDOW`, no storage failure, More open, Reminder focused, no write. The integration test checks the raw rows and the three weeks' rows are unchanged. The fake test checks the stored task is equal to before.

## Notes
- **Dec 11 refusal kind:** it currently surfaces as `OUTSIDE_OCCURRENCE_WINDOW` because the unmoved Dec 11 deadline passes the draft check and the placement check then refuses it. G1's fix will therefore change this refusal's error kind. The Dec 25 refusal already gives `OUTSIDE_WINDOW`.
- **Unreached assertions:** the Dec 18 and Dec 24 tests stop at the first failure. The persistence, reload and snapshot assertions after the save have not run on any code, so the coordinator can only confirm them after the fix.
- **Integration test timing:** the first run of `datedSplitNoReminder` hit `SQLITE_BUSY` on reopen. I made the test wait for the save message and settle before closing, and it passes. Treat a recurrence as a test-timing problem, not a product one.
- **Other defects:** no product defect besides G1.
