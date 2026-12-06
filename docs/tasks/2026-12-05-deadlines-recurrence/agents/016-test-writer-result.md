**D016 outcome: the regression tests for findings 1–4 are written. I ran nothing: no Gradle, no compile. Every expected value comes from my reading of the contract and from hand-tracing the current `split`, `endLaterPieces`, `deleteTask` and conversion code, so none of it has been executed.**

## Files

- `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/TaskSeriesChainTest.kt` (new, Robolectric, 24 tests):
  - **Finding 1, split after split or stop (6):**
    - A series-wide edit from 5 Dec after a 19 Dec split leaves one row per date.
    - The same case does not grow over three more prepares.
    - An edit from the middle occurrence (12 Dec) leaves one row per date.
    - A completed occurrence in a later piece survives an earlier edit exactly once, keeping its id, completion time and title.
    - Renaming from 5 Dec after a stop at 19 Dec keeps the stop.
    - A split from 12 Dec after a stop at 19 Dec keeps the stop, including after a reopen.
  - **Boundary and chain reach (7):**
    - The occurrence before a split boundary has `chainContinues` true, `isRecurring` true, an initial repeat of Weekly, and still does after a reopen.
    - A "This occurrence" edit before the boundary adds no series.
    - Stop and delete "This and following" from 12 Dec reach the later piece; a completed 2 Jan row is kept and nothing regrows.
    - Delete from 5 Dec across a three-piece chain empties everything.
    - Re-enabling Weekly after a stop at 19 Dec yields the six Saturdays exactly once and no growth.
  - **Finding 3, moving the due date back (3):**
    - Daily 10 Dec moved to 8 Dec: nothing is generated before the original date, there is one row on 9 Dec and each date from 10 to 20 Dec has one row. The only intentional duplicate is 8 Dec, where the moved row sits next to the old series' own 8 Dec row. That matches R-6, and the test asserts the full due-date list including it.
    - A far-past pick (2 Jan 2026) creates exactly one row before 5 Dec, which is the moved row.
    - Weekly Saturday 19 Dec moved to Wed 2 Dec gives 2 Dec, 5, 12, 23, 30 Dec and 6 Jan.
  - **Finding 4, rename-only after an individual due-date move (2):**
    - Weekly: Sat 12 Dec moved to Mon 14 Dec, then renamed with "This and following". The Saturday grid is kept, the 14 Dec row keeps its due date, its occurrence date and the new series anchor are 12 Dec, and a later prepare adds only Saturdays.
    - Daily: 13 Dec moved to 15 Dec, then renamed. The occurrence dates 5 to 20 Dec each exist once, before and after a prepare.
  - **`chain_id` (4):**
    - A new series has `chain_id` equal to its own id, and two independent tasks have different chains.
    - Two splits give three series sharing the first series' chain, and the series rows are identical after a reopen.
    - A split piece starts at 19 Dec with no end, and the old series ends 18 Dec.
    - Resuming after a stop joins the stopped chain.
    - A one-off task converted to recurring starts its own chain.
- `commonTest/kotlin/app/dayflow/task/OccurrenceTest.kt`: `occurrence()` gains a `chainContinues` parameter, plus 4 new tests:
  - A later active piece keeps an ended series repeating.
  - `chainContinues` changes nothing for a series that already repeats.
  - A stopped chain does not repeat.
  - The default is false.
- `commonTest/kotlin/app/dayflow/planner/EditorScopeTest.kt` (R-4, rule text at the pure level), 5 new tests against the implementer's `repeatRuleDate(occurrence, initial, edited)` in `EditorScope.kt`:
  - The occurrence date is used while the due date is unchanged, giving "Repeats every Saturday" for a Saturday occurrence moved to Monday.
  - The edited due date is used once the user changes it, and changing it back to the original counts as unchanged.
  - The result is null without a due date.
  - A task that no longer repeats uses the edited due date.
  - An occurrence before a boundary (`chainContinues`) offers the BOTH and FOLLOWING_ONLY scopes and its initial repeat, and uses its occurrence date for the rule text.
- `androidHostTest/.../data/RecurrenceTestSupport.kt`: `SeriesRow` gains `chainId`, and the raw SELECT reads `chain_id`. No other code constructs `SeriesRow`.

I changed no product files.

## Assumptions about the implementation

I checked these against the in-progress code on disk, but it is still moving.
- `task_series.chain_id` is a non-null text column, and `Occurrence.chainContinues` is a defaulted 5th constructor parameter.
- A new series uses its own id as chain id. Splits and conversion of a task that already has a series inherit the chain.
- A split anchors at the occurrence date when the due date is unchanged, and the edited row keeps its own due date and week. Otherwise the series anchors at the new due date.
- Split generation covers (max(A, D−1), min(max(A, G*), E)], and later pieces end at anchor−1 with their unfinished rows deleted.
- `seriesUntil` on a stopped row equals the stop date.
- The id factory runs inside the write transaction, so the existing rollback test is still valid.
- Test names stay near 81 characters at most, to avoid the Windows temp-path limit. The longest in the new class is about 81 combined.

## Possible conflicts at the join

- `TaskSeriesOperationsTest` is not touched. Its existing split tests (Saturday to Sunday, three weeks overdue, rename-only, the R-6 test) should still hold under C-13 and R-4 by my reading, but this is unverified.
- `EditorScopeTest` still has an older comment saying an earlier occurrence of a split series "ended before the next weekly date". That is now true only while `chainContinues` is false.
- The stricter edge assertions are the most likely to need a join-time correction if the implementer reads a bound differently: the 8 Dec double row, the exact one-row-before-5-Dec count, and `seriesUntil` equal to the stop date.

## Next action

I'm waiting for the join and the implementer's (D015) report. Then I will reconcile the tests with the real signatures, run `:composeApp:checkSharedSources :composeApp:testAndroidHostTest`, and report any product defect with the test, assertion, expected and actual. Whether `TaskMigrationTest` and the v2 schema need adapting depends on how the regenerated `2.json` handles `chain_id`.
