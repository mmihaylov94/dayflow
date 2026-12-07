# Implementer A brief (D006): slice 0, shared contracts

Task `docs/tasks/2026-12-07-task-flows`, branch `feat/2026-12-07-task-flows`, worktree `C:/Users/mmiha/Programming/dayflow-task-flows` (app `apps/mobile`; paths below relative to `apps/mobile/composeApp/src/` unless stated). Do not commit, push or switch branches.

## Plan

Plan revision 003 (`plan/003.md`): read revision 001 sections 4 and 6 (`agents/002-planner-result.md`), then the deltas `agents/003-planner-result.md` and `agents/005-planner-result.md` (sections A, C, D and G). Later deltas win. You own **slice 0 only** (row "0: contracts" of section G in `005-planner-result.md`).

## Scope of slice 0

Contracts, with no behaviour change visible to users:
- `task/Task.kt`: `RepeatRule.WEEKDAYS("weekdays")`, `RepeatSchedule(rule, weekdays: Set<DayOfWeek>)` with its invariant (weekdays non-empty if and only if WEEKDAYS), `TaskDraft.repeat: RepeatSchedule?`, `Occurrence.weekdays`. Keep the TaskDraft "repeat needs dueDate" precondition **for now** (A1 removes it with the storage change), unless keeping it blocks compilation.
- `task/TaskInputValidation.kt`: `TaskInputField.WEEK`, `WEEKDAYS`, `REMINDER`, plus the new `TaskInputError` cases (`RepeatNeedsWeek`, `NoWeekdays`). Add them to the enum and sealed types; wiring them into validation order may wait for A1/B2 if it would change behaviour now.
- `TaskOperations.createTask(draft, today: LocalDate, id: TaskId)` and `editTask(id, draft, scope, today: LocalDate)`. Implementations accept the parameters; the repository may ignore `today` until A1, but must use the supplied `id` for the new task.
- `data/EditorDraftStore.kt`: interface (`load`, `save`, `clear`, suspend) and the `EditorDraft` model with the fields in section C of `005-planner-result.md` (return context, `newTaskId`, `targetTaskId`, fields, items). Model only; no Room implementation yet (A1).
- `planner/WeekRangeFormat.kt`: the interface from revision 001 section 5 (`format`, `formatForDisplay`, `describe`, `monthTitle`). Interface only; no CompositionLocal or Android actual yet (B1 owns those).
- `task/Category.kt`: display order Work Tasks, Personal Development, Fitness, Events, Shopping, Random. Stored IDs unchanged. Confirm that no ordinal is persisted.
- `task/WeekStart.kt`: pure `isoWeekNumber(week: WeekStart): Int` (ISO 8601: week containing the Thursday), plus a commonTest test covering 2020-W53, 2021-W52, 28 Dec 2026 = W53 and 4 Jan 2027 = W1.

Compile-only call-site updates (no behaviour change): `planner/WeeklyPlannerViewModel.kt` and `PlannerUiState.toDraft` (wrap `RepeatRule` in `RepeatSchedule`, pass `uiState.today`, pre-generate a `TaskId` for a new task), `commonTest/.../testing/FakeTaskOperations.kt`, `androidMain/.../data/AndroidTaskStorage.kt`, `data/TaskRepository.kt`/`TaskMapping.kt` only as needed to compile, and every test call site of the changed signatures.

Directly affected test expectations: category order (`CategoryTest`, `TaskGroupingTest`, `PlannerRowsTest`, androidDeviceTest `CompactRowAcceptanceTest`, and any other test that asserts enum order).

## Ownership

You may edit only the files listed above plus test files whose compilation or category-order expectation breaks because of these contracts. Do not touch Compose screens, `App.kt`, `androidApp`, Room entities, DAOs, migrations or schema JSON in this slice. Report any file outside this list that you had to change, and why.

## Checks (you are the only agent running Gradle now)

From `apps/mobile`: `./gradlew.bat :composeApp:testAndroidHostTest` (configured `android-host-tests`), then `./gradlew.bat :composeApp:checkSharedSources` (`android-shared-check`). Also compile the device-test sources (`./gradlew.bat :composeApp:assembleAndroidDeviceTest` or the equivalent task the build defines) because `CompactRowAcceptanceTest` changes. Report exact commands, exit status and failures. Everything must pass before you return.

## Return

Changed files with a one-line reason each, the final contract signatures (paste them), check results, any deviation from the plan, and anything A1/B1 must know. This slice ends with a coordinator review that freezes the contracts (F0).
