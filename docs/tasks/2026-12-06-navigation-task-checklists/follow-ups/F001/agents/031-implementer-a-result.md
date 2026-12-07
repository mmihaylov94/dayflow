F1-1 is fixed in `TaskRepository.kt`: a "This and following" split now treats mode, notes and checklist items as one unit. All 6 RED tests now pass, along with every focused recurrence and split test (139 tests, 0 failures).

**Change** (`C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt` only):
- **`editStored`, around line 580:** "content changed in this save" now also counts different notes, compared with the stored row. A checklist-mode draft has null notes, as `Details` already gives it.
- **`split`, around line 670:** the new piece's notes now follow the same rule as its mode and items:
  - if the content changed, it takes the draft's notes, mode and items;
  - otherwise it takes the old series' notes, mode and items together.
- **`newSeries`:** new parameter `notes: String? = details.notes`, which goes into the series row. Only `split` overrides it, so creating a task, adding a repeat and `restart` still take the draft's content.
- **Unchanged:**
  - the edited occurrence (it keeps the draft's content), title, category, anchor, `pieceTemplate`, generation, stopping and the "This occurrence" path;
  - generated occurrences already copy the series' notes, so they now always agree with the piece's mode and items;
  - `changesSeries`: it already compared notes, so adding notes to the content check gives the same result for every input. No new path is taken.
- **KDoc:** updated the class header's content paragraph (a series stores mode, notes and items as one unit), split step 3, and the `newSeries` parameters.

**Command** (run from `apps/mobile`):
`./gradlew :composeApp:testAndroidHostTest --console=plain --tests 'app.dayflow.data.TaskSplitContentUnitTest' --tests 'app.dayflow.data.TaskChecklistRecurrenceTest' --tests 'app.dayflow.data.RecurrenceReviewRegressionTest' --tests 'app.dayflow.data.TaskSeriesChainTest' --tests 'app.dayflow.data.TaskSeriesOperationsTest' --tests 'app.dayflow.data.TaskSeriesReminderTest'`

Result: `BUILD SUCCESSFUL in 1m 9s`, exit 0. Per class (tests, failures, errors, skipped), from the result XML files:

| Class | Tests | Failures | Errors | Skipped |
| --- | --- | --- | --- | --- |
| TaskSplitContentUnitTest | 6 | 0 | 0 | 0 |
| TaskChecklistRecurrenceTest | 17 | 0 | 0 | 0 |
| RecurrenceReviewRegressionTest | 2 | 0 | 0 | 0 |
| TaskSeriesChainTest | 50 | 0 | 0 | 0 |
| TaskSeriesOperationsTest | 29 | 0 | 0 | 0 |
| TaskSeriesReminderTest | 35 | 0 | 0 | 0 |

`TaskSplitContentUnitTest` covers R1, R2, R4 and R3d, which were RED, plus R3a and R3b. No test that asserted the old behaviour (later occurrences taking the draft's notes) failed, so I have none to route under S-F1-2. I did not run the full build.

**Behaviour changed beyond S-F1-1/S-F1-2:** none. Counting notes is also what turns R3d green. There, a Notes occurrence of a Checklist series changes its notes and title, so the new piece now takes the draft's Notes content instead of the old series' checklist with the draft's notes. That is the same S-F1-1 rule, as the test writer predicted.
