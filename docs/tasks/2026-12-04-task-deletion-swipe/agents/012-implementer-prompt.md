Assignment: D012, dayflow-implementer, W-implementer, resume, phase repair round 1
Goal and done condition: Fix accepted code-review findings 1, 2, 4 and 6 (docs/tasks/2026-12-04-task-deletion-swipe/agents/010-reviewer-result.md; dispositions in decisions.md). Done when fixed and production compiles.
State: branch feat/2026-12-04-task-deletion-swipe; verified snapshot 543589ad… (build passed, 282 host tests; emulator checks passed for dialog, colours, swipe directions, offline restart: evidence/003-emulator-snapshot1.md). WRITING again: test writer edits tests concurrently.
Decisions / binding behavior:
- F1: An abandoned or cancelled drag must never trigger an action. Replace the `Modifier.draggable` handling in SwipeActionRow with a detector that distinguishes end from cancel (e.g. `pointerInput(enabled) { detectHorizontalDragGestures(onDragEnd = { decide by position >= 40% of width, then animate to 0 }, onDragCancel = { animate to 0 only }, onHorizontalDrag = { change, d -> change.consume(); apply d }) }`). Keep: velocity ignored, 40% threshold, always back to rest, reveal behavior, disabled when !enabled, taps on row/checkbox and vertical list scroll unaffected. Non-deprecated APIs only.
- F2: After a storage delete returns (TaskDeleted or TaskNotFound), keep that id in `pendingDeletion` until a list emission no longer contains it, so the row cannot be re-tapped/re-swiped/re-checked in the gap; if the current list already lacks it, remove immediately. Prune only ids whose delete has already returned (an in-flight delete must stay pending even if the week changes). Apply the same to a confirmed editor delete (id added to pendingDeletion on success until the emission lacks it). Failure paths unchanged (id removed, DeletionFailed / deleteFailed).
- F4: `requestDelete` also no-ops when `uiState.isTaskPending(task.id)`.
- F6: use `absoluteOffset` for the row content.
Read: your previous changes; the reviewer findings above.
Ownership: apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/{SwipeActionRow.kt, WeeklyPlannerViewModel.kt, PlannerUiState.kt}. Nothing else.
Dependencies: parallel peer = test writer adding tests for F2/F4 against the behavior above (owns test files). Join: both finished.
Checks: sole Gradle slot; production compile only: `.\gradlew.bat :composeApp:compileAndroidMain :composeApp:checkSharedSources` from apps/mobile.
Delta since your last assignment: review findings and dispositions above; finding 3 rejected, 5 and 7 go to the test writer.
Return: changed files, how F2 tracking works (state names), any deviation, commands and outcomes.
