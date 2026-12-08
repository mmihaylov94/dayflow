Repair round 1. The code review found a data-loss defect in your split placement. Dispositions are in `docs/tasks/2026-12-07-task-flows/decisions/004-review-dispositions.md` in the main worktree (read-only for you). Your items are M1 and m2. The reviewer's full text is in `agents/020-code-reviewer-result.md`, section M1 and item m2.

Work in your worktree `C:/Users/mmiha/Programming/dayflow-task-flows-a1`. Its branch `wip/task-flows-a1` has been fast-forwarded to c8db9f3, which includes B1, B2 and the tests. Your ownership is the same as D008: storage, `task/Recurrence.kt`, `data/TaskRepository.kt`, the DAOs and their tests.

**M1.** `planSplit` floors F at the draft week's Monday when the row's week is later than its occurrence date's week. Example: a Daily row for Wed 2 Dec was moved to the week of 7 Dec by Review, and it is renamed with "This and following" on Mon 7. The old piece ends Tue 1, Thu 3 to Sun 6 are deleted, and nothing regenerates them.
- **Fix:** when the save does not change the row's week (`week == stored.weekStart`), anchor as in v6. F is the first slot of the new schedule on or after D, generation starts at D + 1, and the row keeps its week with no shift.
- **Keep:** the decision 003 earlier-week rule and the k-week relocation still apply when the save changes the week, and when no slot of the new schedule is left in the row's current week (the Friday → Tue/Thu case).
- **Tests:** add tests with a gap of at least one day between D and the row's week, including a row moved by Review's move, for Daily and Choose days, dated and undated. Assert that no unfinished slot after D is lost and that `(series_id, occurrence_date)` is never duplicated.
- Keep every existing Friday-change, weekShift and same-week test green.

**m2.** Extract one pure function in `task/Recurrence.kt` that, from a split's inputs (stored row, new schedule, draft week, draft deadline), returns the edited row's slot S, the week shift k and the date the reminder offset is measured from. Make `planSplit` use it.
- Use plain `LocalDate`/`WeekStart`/`RepeatSchedule` inputs, not entities, so that the ViewModel (C) can call it next.
- Report its exact signature and KDoc.

**Then:**
1. Run `./gradlew.bat :composeApp:testAndroidHostTest` and `./gradlew.bat :composeApp:checkSharedSources` in your worktree.
2. Commit on `wip/task-flows-a1` with a plain message and no attribution lines.
3. Report:
   - the commit hash;
   - the changed files;
   - any changed test expectations (old → new);
   - the check results.
