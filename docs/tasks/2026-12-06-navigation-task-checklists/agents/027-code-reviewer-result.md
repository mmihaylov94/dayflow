**Verdict: code gate is pass, pending the D026 full-build result on snapshot 47dc4929…115a.** All five fixes are confirmed and the code delta has no new blocker or should-fix. One should-fix is in the docs (README device harness section). I can't close the gate until the D026 result arrives.

The D019 check results you sent close the evidence gap from my first pass. Build exit 0, 1373 host tests with 0 failures, lint and the Room schema check all passed, and the manifest was unchanged.

## Fixes

| # | Status | What I checked |
|---|---|---|
| F1 | Fixed | `TaskRepository.kt:317-325`: a missing row now returns `TaskNotFound` inside the transaction, before the week rule runs. Invalid input is still rejected first (`:311-316`). The fake matches (`FakeTaskOperations.kt:479`). The repository tests `savingADeletedGrandfatheredRowIsNotFoundAndWritesNothing`, `…InEveryScope` and `…WithInvalidInputIsStillRejected` cover it, and `WeeklyPlannerDeadlineConflictTest:147` checks the editor message. |
| F2 | Fixed | The fake's `moveTasks` (`:287-315`) now mirrors the repository: a choice applies to every moving row, and an out-of-week `SetTo` is a conflict even for a row that already fits. Its `setChecklistItemChecked` (`:340-347`) now unflags the item on an already-completed task, as the repository does. `TaskDeadlineWeekRepositoryTest:192-213` adds repository-side cases. |
| F3 | Fixed | `TaskRepository.kt:169-182`: reminder candidates drop `checklistProgress` before `distinctUntilChanged`, so a tick alone emits nothing. Three new cases in `TaskReminderRepositoryTest:296-341` cover a tick that doesn't emit, a completing tick and a reopening untick. |
| F4 | Fixed | `ChecklistLoadFailedRow` is now shown in both modes (`TaskEditorScreen.kt:359-366`). `attemptSave` (`WeeklyPlannerViewModel.kt:895-907`) still blocks Save, now says why and focuses Try again. `ChecklistEditorSection` returns early on failure (`:138`), so the focus targets aren't attached twice. Tests are at `WeeklyPlannerChecklistEditorTest:468` and `:486`. |
| F5 | Fixed | Every editor close now goes through `withEditorClosed()` (`:1831-1832`), and only line 1112, in the initial state, still sets `editor = null` directly. A failure that arrives after the editor closed or switched tasks posts no message (`:707-711`). Seven new view-model tests cover this (`:556-674`). |

## New findings in the code delta
None at blocker or should-fix level. Two optional nits:
- **`TaskEditorScreen.kt:361`:** `saveBlocked = editor.showValidation`. If an earlier Save failed validation (for example a blank title) and the checklist load fails afterwards, "Try again before saving." appears before any Save was blocked by the load. A flag set only by the blocked-save branch would be more precise.
- **`WeeklyPlannerDeadlineConflictTest:401` (`aChoiceFromRoundOneIsAppliedInRoundTwoToATaskThatNowFits`):** this now pins the behaviour where a stale round-one `SetTo` overwrites the due date of a task that fits by round two. That matches the accepted semantics. I didn't check whether DATA_MODEL states it.

## Docs accuracy
1. **Should-fix (`README.md:181` and `:184`).**
   - The class list for the device harness leaves out the two new device tests, `NavigationSemanticsAcceptanceTest` and `CompactRowAcceptanceTest`. Plan section 16 names them as the automated device route.
   - The "Verified" line still says `HeaderSemanticsAcceptanceTest` passed 3 of 3 on 2026-12-05 and `MondayFirstDatePickerAcceptanceTest` passed on 2026-12-06. Both classes were modified in this task and haven't been run on a device since, so a reader would assume the current versions pass.
   - Smallest fix: add the two classes, and mark the re-run of the modified header and picker tests as pending in the task audit.
2. **Nit (`docs/DECISIONS.md:63`, D-55).** It says "Clear deadlines (only when no conflicting task repeats)". The code hides Clear for any task that belongs to a series, including a stopped one (`MoveConflict.canClear`: `occurrence != null`). Plan 003 says "belongs to a series"; the doc should use the same wording.

**Confirmed accurate in the docs:**
- D-55 marks C-1 and C-4 **pending owner review**.
- P-33 is marked "pending owner review; none is an approved design", and C-2 is noted as open to review in D-51 and P-32.
- P-32 matches the code: the AutoMigration and its spec, the trip tables kept, no `@DeleteTable`, and identity hash `e3c346fb…`.
- D-53 matches I1–I5.
- README line 5, CLAUDE.md line 5 and the DECISIONS rows claim no device verification and point to the task audit.

I didn't read ARCHITECTURE, DATA_MODEL, DESIGN, PRODUCT_SPEC, ROADMAP, V1_SPEC or AGENTS.md line by line in this budget. They aren't certified.

## Paths read this pass
- `docs/tasks/2026-12-06-navigation-task-checklists/evidence/003-repair1-delta.json`
- `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/TaskRepository.kt` (164-182, 288-326)
- `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt` (690-725, 885-914, 990-1017, `withEditorClosed` grep)
- `.../planner/ChecklistEditorSection.kt` (70-140), `.../planner/TaskEditorScreen.kt` (356-385), `.../planner/PlannerText.kt` (grep)
- `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/testing/FakeTaskOperations.kt` (274-353, 462-486)
- Names of the new tests in the six test classes (grep)
- `docs/DECISIONS.md` (57-65, 95-96), `README.md` (5, 170-184), `CLAUDE.md` (5)
