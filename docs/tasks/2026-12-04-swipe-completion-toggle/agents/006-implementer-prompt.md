Assignment: D006, dayflow-implementer, W-implementer, new, phase implement (group G5, parallel with test writer D007)
Goal and done condition: Implement the product slice of the final plan. D002 is in docs/tasks/2026-12-04-swipe-completion-toggle/agents/002-planner-result.md, §4–§6. The addendum is in agents/005-planner-result.md; apply its §5 source-2 change. Main sources must compile.
State: branch feat/2026-12-04-task-deletion-swipe, base 9680bec. The tree is WRITING.
Binding decisions:
- prompts/001.md
- decisions.md K2 and K5
- `toggleCompletionBySwipe(task: Task)` replaces `completeBySwipe`. It decides from `shownTask(task.id)` and delegates to `changeCompletion` with the opposite of the shown state. Add no new write path.
- `deferredDeletionRetries: Map<TaskId, String>`.
- `onMessageAction(DeletionFailed)` routing:
  - editor open → ignore
  - the task is pending deletion → ignore
  - the task is pending completion → defer
  - otherwise → `deleteFromList`
- When `changeCompletion` finishes, it re-offers `DeletionFailed(nextMessageId(), id, title)` for a deferred id, unless the outcome was `TaskNotFound`. In that case it drops the deferral and the TaskMissing message stays. The re-offer replaces a `CompletionFailed` (C4).
- `SwipeActionRow` gains `swipeRightIcon: ImageVector`. The screen passes `PlannerIcons.Reopen` when `task.isCompleted` and `PlannerIcons.Check` otherwise. Rename `onCompleteBySwipe` to `onToggleCompletionBySwipe` throughout the screen and `App.kt`.
- Leave the threshold, gesture detector and strings unchanged. The reveal icons stay decorative.
- `PlannerIcons.Reopen`: copy the path verbatim from the `undo` asset `baseline_undo_24.xml` in `C:\Program Files\Android\Android Studio\plugins\android\lib\android.jar`. Find the entry by listing the jar. Extract it only into the scratchpad `C:\Users\mmiha\AppData\Local\Temp\claude\s\188271643588\scratchpad`, never into the repo. Keep its autoMirrored flag and version comment, as P-12 requires.
  - Fallback: `C:\Users\mmiha\AppData\Local\Android\Sdk\platforms\android-37.1\data\res\drawable\ic_menu_undo_material.xml`. If you use it, also reword the `PlannerIcons.kt` header (lines 10–17).
  - If neither source is readable, stop and report. Never type path data from memory.
Read: the plan sections above; `WeeklyPlannerViewModel.kt`, `SwipeActionRow.kt`, `WeeklyPlannerScreen.kt`, `PlannerIcons.kt`, `App.kt` under `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/`.
Ownership: exactly those five files. Do not touch test files, docs, `docs/DESIGN.md` or the `docs/tasks` records.
Dependencies: The test writer (D007) is editing the three planner test files in parallel against this interface. Test sources may not compile until both of you finish.
Checks: you hold the Gradle slot during G5. Run only a main-source compile from `apps/mobile`, for example `.\gradlew.bat :composeApp:compileAndroidMain` or the closest existing main compile task, plus `:composeApp:checkSharedSources`. Do NOT run the host tests.
Return: the changed files; which icon source you used and its version; the exact commands you ran with their outcomes; any deviation from the plan or an interface question.
