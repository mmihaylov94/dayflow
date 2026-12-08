## Repair round 2 re-review: verdict

R1, R4 and R5 are closed and the docs match the code. The editor's reminder check still agrees with the repository after R1. I found no regression. What's still missing is a host-test run on the combined branch: A and C each tested only their own fix. I had no shell, so all check results are as the writers reported them.

## Each item

**R1: closed.**
- **Fix:** the new branch in `splitPlacement` (`Recurrence.kt` 227–230) applies when the save keeps the row's week and that week is not D's week. The row goes on D if D is still a day of the new schedule, otherwise on the first such day after it (F). It never moves to another week (k = 0), and it keeps the deadline as entered. Same-week splits, week-changing saves and the Friday → Tue/Thu move are untouched, and `SeriesStartTest.kt` 226–235 and 238–248 still assert them.
- **Generation:** it starts at F (`TaskRepository.kt` 781), and the row sits on F, or on D when D equals F. So D is never recreated, and no other date in the row's week is taken over.
- **Tests that would fail on the old code:**
  - `SeriesStartTest.aMovedRowWhoseDeadlineChangesStaysOnItsOccurrenceDate` (211–223): the old code put the row on Thu 10 in both cases.
  - `TaskSplitMovedRowTest`: `changingTheDeadlineOfADailyRowMovedByReviewKeepsItOnItsOccurrenceDate` (129) and `aDatedChooseDaysRowMovedByReviewWhoseDateIsASlotStaysOnIt`.
  - The fake (`FakeTaskOperations.kt` 641) uses the same function.
- **One changed expectation, and A's correction is right.** In the Choose days test, D (Mon 30 Nov) is not a Tue/Thu day, so by R1's own rule the row goes to Tue 1, not D. As a result two rows are now due Tue 8: the moved row and that week's own Tue 8. This matches R1's intent (no takeover). The case where the row stays on D is covered by the new Mon/Thu test.

**R4: closed.**
- The draft write is now scheduled only on the first load (`WeeklyPlannerViewModel.kt` 1979–1999). The flag is set inside the editor update, so nothing is scheduled if the editor has closed.
- A failed load leaves the checklist marked not loaded, so Try again's first successful load still schedules the write.
- Later updates only refresh ticks, which the draft doesn't store, so skipping them loses nothing.
- Writer C reports that both new tests (`aTickAfterTheChecklistLoadedDoesNotDelayThePendingDraftWrite`, `aTickDuringAStopFlushLetsTheFlushFinish`) failed when the old code was put back.

**R5: closed by reading the code.** The divider is now drawn inside the focus background (`ChecklistEditorSection.kt` 202–211), so the red line shows over the tint. Only regular rows can have an error, and the "Add subtask" row is unchanged. There is no automated test and nobody looked at it on a device.

**Docs: closed.** D-67 in `docs/DECISIONS.md` (line 75) and the Splits bullets in `docs/DATA_MODEL.md` (82–85) describe the code:
- one shared function;
- for a moved row: start from D, the row stays on D or F, keeps its deadline and isn't moved to another week;
- earlier-week start and week moves otherwise;
- an unchanged split keeps D.

"Generation runs from D + 1" is right in effect, since F is occupied by the row.

**Editor reminder check after R1: agrees.** The ViewModel (`WeeklyPlannerViewModel.kt` 1158) and the repository (`TaskRepository.kt` 811) call `splitPlacement` with the same arguments and use the same reminder base. For a moved row nothing shifts, so the base is the deadline as entered, or the row's date when it has no deadline. The base for moved rows is the same as before R1, so the round 1 results stand. The ViewModel still uses the values from when the editor opened, as before, and storage refuses safely if they differ.

## New issues (no regressions)

1. **Nit, redundant code:** in the moved-row branch, `if (isSlot(schedule, occurrenceDate)) occurrenceDate else floor` always equals `floor`, because F is the first schedule day on or after D. It's harmless and can stay for readability.
2. **Nit, doc wording:** D-67 and `DATA_MODEL.md` line 84 say "The earlier-week floor and the k-week relocation apply only when the save changes the week, or when no slot is left in the row's week". The earlier-week start applies only when the week changes. A move without a week change happens only when the row was never moved. The previous sentence covers moved rows, so this is not wrong, just loose.
3. **For the owner, not new:** a moved row with no deadline measures its reminder from D or F, which is in a past week. A reminder picked in the row's current week is therefore refused with "within 6 days". This has been the case since round 1 (024's first test) and R1 doesn't change it. It belongs with R3.

## What I could not verify

- **Combined test run (the gap):** A tested on `wip/task-flows-a1` (1628 tests) and C on its own tree (1627). Neither covers the branch with both fixes; expect 1630 tests. The gate needs one host-test and `checkSharedSources` run on the final HEAD.
- **Commit IDs:** A's report names `aa9937b` on `wip/task-flows-a1`, not the `00a46c5` you gave. I reviewed the files as they are in the worktree, not by commit.
- **Device checks:** none this round. R5 visuals, R7, the F1 view at 360 dp / 200% and `WeekPickerSemanticsAcceptanceTest` (N2) are still for the final device pass.
- **Test bodies:** I read the `SeriesStartTest` assertions in full. For the new `TaskSplitMovedRowTest` and draft tests I saw only the first lines, and otherwise relied on the writers' descriptions.

Files reviewed (code under `C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/`):
- `commonMain/kotlin/app/dayflow/task/Recurrence.kt`
- `commonMain/kotlin/app/dayflow/data/TaskRepository.kt`
- `commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt`
- `commonMain/kotlin/app/dayflow/planner/ChecklistEditorSection.kt`
- `commonTest/kotlin/app/dayflow/task/SeriesStartTest.kt`
- `androidHostTest/kotlin/app/dayflow/data/TaskSplitMovedRowTest.kt`
- `C:/Users/mmiha/Programming/dayflow-task-flows/docs/DECISIONS.md`
- `C:/Users/mmiha/Programming/dayflow-task-flows/docs/DATA_MODEL.md`
