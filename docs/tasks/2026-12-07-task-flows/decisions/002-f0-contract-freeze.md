# F0: slice 0 contract freeze (coordinator review)

Reviewed the slice 0 diff (`agents/007-implementer-a-result.md`): `task/Task.kt` (RepeatRule.WEEKDAYS, RepeatSchedule invariant, Occurrence.weekdays/schedule, TaskDraft.repeat), `task/Category.kt` (display order; IDs unchanged; ordinal not persisted per the implementer's search), `data/EditorDraftStore.kt` (interface, EditorReturn/EditorDraftTab stable ids, EditorDraft fields per plan revision 003 section C), `data/TaskOperations.kt` (createTask(draft, today, id), editTask(id, draft, scope, today)), `planner/WeekRangeFormat.kt`, `task/WeekStart.kt` isoWeekNumber.

Accepted deviations: temporary WEEKDAYS write precondition (removed by A1); `editTask` keeps the `scope` default before `today`; the draft keeps `repeatRule` and `weekdays` separately; `syncToday()` before save deferred to B2; `seriesStart` helper deferred to A1; `CompactRowAcceptanceTest` unchanged (no order assertion).

The contracts are frozen from this point. Changes go through the coordinator. Implementer-reported checks: host tests 1414/0 failures, shared check, device-test compilation (no device run).

Parallel work arrangement: A1 runs in a separate local worktree on branch `wip/task-flows-a1` (never pushed) created from the slice 0 commit, so A1 and B1 can each run Gradle without sharing a build directory. The coordinator merges it back into the task branch at the join; ownership is disjoint.
