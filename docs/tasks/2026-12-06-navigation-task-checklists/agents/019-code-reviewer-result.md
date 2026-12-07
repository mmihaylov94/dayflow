**Verdict: pass with optional fixes.** No blocking findings in the reviewed scope. I reviewed manifest fingerprint `232adb8a…dd6df2`. The full Gradle build is still pending, so the gate stays open until I've assessed it.

## Findings (by severity)

**1. Should-fix (low; a narrow gap in AC-105). A deleted task that has a grandfathered deadline reports the wrong error.**
- Where: `TaskRepository.kt:309-317` together with `DeadlineRule.kt:40`. Grandfathering only applies when `stored != null`.
- Scenario: an editor is open on a C-1 row (week 30 Nov, due Mon 7 Dec) and the task is deleted elsewhere. The user adds a one-off item and taps Save. `validateDraft(draft, stored = null)` can't grandfather, so the call returns `TaskInputRejected(DueOutsideWeek)` instead of `TaskNotFound`.
- Effect in the editor: the local check uses `editor.task`, so it passes. `errors` then falls back to `rejectedErrors`. The Due date row shows "outside the week" and takes focus, and Save keeps failing. The user never sees "This task no longer exists."
- Smallest fix: inside the transaction, return `TaskNotFound(id)` when `stored == null`, before applying `validateTaskDraft`. The input-only rejection path above it stays as it is.

**2. Optional (test parity). The fake and the repository handle move choices differently.**
- `FakeTaskOperations.kt:283-301` ignores a choice for a task that doesn't need one (`takeIf { task in needsChoice }`). The repository (`TaskRepository.kt:369, 373-390, 400-404`) applies any `SetTo`/`Clear` to every moving row, which changes the due date and shifts the reminder. It also returns `DeadlineConflicts` when a non-conflicting row has an out-of-week `SetTo`.
- Why it matters: `resolveConflicts` (`WeeklyPlannerViewModel.kt:1693`) merges choices from earlier rounds. A view-model test where a previously resolved task fits by round 2 would pass on the fake, while the repository would overwrite that task's due date.
- A similar gap: when the task is already completed, the fake's `setChecklistItemChecked` keeps the completing flag (`:322-329`), but the repository clears it (`TaskRepository.kt:511-512`). In practice this case is unreachable.
- Fix: make the fake mirror the repository.

**3. Optional. Every tick re-runs a full reminder reconcile pass.**
- `findReminderCandidates`/`observeReminderCandidates` (`TaskDao.kt:86-91`) now include the checklist-count subqueries.
- `Task` equality includes `checklistProgress`, so the `distinctUntilChanged` at `TaskRepository.kt:171-174` lets every tick through.
- This isn't wrong as long as reconciling is idempotent, but it's unnecessary alarm work.
- Fix: map progress away before `distinctUntilChanged`, or use a projection without the subqueries for the reminder queries.

**4. Optional (UX). A checklist load failure is hidden in Notes mode.**
- Scenario: a checklist task's `observeTaskChecklist` fails and the user switches to Notes. "Try again" only exists inside `ChecklistEditorSection` (`TaskEditorScreen.kt:361-379`), and `attemptSave` returns silently (`WeeklyPlannerViewModel.kt:888`). Save does nothing and gives no feedback.
- Blocking the save is correct for data safety. Fix: show the load failure, or a message on Save, in either mode.

**5. Optional; I haven't confirmed which snackbar host shows this. A failed tick's Retry can become a silent no-op.**
- `ChecklistTickFailed` Retry (`:1073`) goes to `setChecklistItemChecked`, which returns early when no editor is open (`:691-693`).
- Opening an editor clears messages, but closing one doesn't. If the message is still current after the editor closes, Retry does nothing.
- Fix: clear this message when the editor closes.

## Confirmed by source reading (not by running anything)
- **Migration:** 5→6 is an AutoMigration whose spec relabels `shopping` to `checklist` in `onPostMigrate`. The trip entities are kept. `6.json` matches the entity defaults (`'notes'`, `0`). The `(task_id, position)` index is not unique, so the position rewrites in `saveChecklist` can't collide partway through.
- **Atomic create:** `createTask` runs in one transaction, and inserts use ABORT.
- **Orphan sweep:** runs after every transaction that deletes tasks: delete in both scopes (`:442`, `:454`), restart (`:590`), stop (`:604`) and split (`:609`).
- **Completion writer:** `TaskCompletionWriter` only touches items when `markCompleted`/`markIncomplete` actually changed the row, so retries are idempotent. U-1 is implemented through `planCompletion`/`planReopen`, and the List path uses the writer (`ListRepository.kt:206-208`).
- **I1–I5:** I2 clears every flag and reopens, as the plan says. I3: `saveChecklist` never completes a task, and an empty checklist can't complete. I5: a save that inserts items reopens the task (`:898`).
- **Week rule:** create, edit and the view model all apply the rule with grandfathering. Every row a move changes is checked, and a move to the Inbox never conflicts. `SetTo` shifts the reminder in the same statement. `Clear` uses the same predicate as `canClear` (`occurrence != null`). `moveTask` has been removed.
- **Recurrence:** generation copies items only for rows it actually inserted. All four series-creation points write the template items before generating.
- **Navigation:** `selectedWeek` is never reset. The Show guards are in place and opening an editor clears the snackbar. The U-2 question comes before the scope question, and a tick is not an unsaved change.
- **Disabled states and pickers:** the bar slot and the two menu entries use `enabled = false`. The pickers are bounded with `SelectableDates`, and Today/Tomorrow are disabled outside the week.

## ACs I couldn't verify statically (pending or device-only)
- **Pending the full build:** the AC-86 migration run (host tests, lint, Room schema check).
- **Device runs:** AC-78 and AC-80 (`NavigationSemanticsAcceptanceTest`), AC-90 force-stop, AC-94 walkthrough, AC-96 picker input mode, AC-108 alarm and notification cancellation.
- **Layout checks:** AC-83, AC-102 and AC-106 at 200% text and 360 dp.
- **AC-107:** I didn't re-read the manifest for the `INTERNET` permission.
- **Manual:** the in-place upgrade from a PR #20 install. TalkBack is deferred.

The test names cover every case in plan section 13, but I didn't read most assertion bodies within this budget. No test covers findings 1, 3 or 4, or fake-versus-repository parity for choices on rows that don't conflict.

## Paths read
- `docs/tasks/2026-12-06-navigation-task-checklists/{decisions.md, plans/003-final.md, evidence/001-verify-files.txt, evidence/001-verify-manifest.json}`
- `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/{TaskCompletionWriter, TaskChecklistDao, TaskChecklistEntities, DayflowDatabase, TaskRepository, ListRepository, TaskDao (partial), TaskMapping (partial), TaskEntity (partial)}.kt`
- `.../task/{TaskChecklist, DeadlineRule}.kt`, `.../lists/ListModels.kt` (partial), `.../lists/ui/ListsText.kt` (partial)
- `.../planner/{WeeklyPlannerViewModel (partial), PlannerUiState (partial), EditorScope, BottomBar, ProfileMenu (grep), CompactDueLabel, DeadlineConflictDialog (partial), TaskEditorScreen (partial), ChecklistEditorSection (grep)}.kt`, `App.kt` (grep)
- `schemas/app.dayflow.data.DayflowDatabase/6.json` (grep)
- `commonTest/.../testing/FakeTaskOperations.kt` (partial); test names in `TaskChecklistRepositoryTest`, `TaskChecklistRecurrenceTest`, `TaskMigrationV6Test`, `TaskDeadlineWeekRepositoryTest`, `ListLinkedTaskTest`
