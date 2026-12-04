# Brief to dayflow-implementer (repair round 1) — 2026-12-03T20:14Z

Apply the accepted code-review fixes for task docs/tasks/2026-12-03-weekly-planner-ui-refinements.

## Read

- AGENTS.md.
- reviews/002-code-review.md (findings CR-1..CR-9, with file:line evidence).
- decisions.md, section "Code review dispositions" and A-15, A-16. Only the accepted items below are in
  scope; CR-6, F-4, F-5 and the open risks are documented, not fixed.
- plans/003-revised.md item 2 (reveal clearing conditions) and plans/002-final.md criteria 5.1–5.3.
- The current code under apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/.

## Fixes

1. CR-1 (TaskEditorScreen.kt, focus-request effect): if `bringIntoView()` is cancelled by an
   interrupting scroll or another field's request, still acknowledge the focus request, so a later
   recomposition cannot steal focus back. Follow the RevealEffect pattern in WeeklyPlannerScreen.kt
   (catch `CancellationException`, `ensureActive()` so a real effect cancellation still propagates, then
   acknowledge). Acknowledging must not cancel a scroll that is still running.
2. CR-2 / A-15 (WeeklyPlannerScreen.kt week header): order becomes arrow row (previous arrow,
   "This week" button, next arrow) first, then the full-width week range heading (keeps `heading()`,
   `describeWeekRange`, `formatWeekRangeForDisplay`), then the relative label when there is one. Keep the
   current insets handling and 48 dp targets. Do not add a reserved blank line.
3. CR-3 (week header semantics): keep the arrow labels from plan 5.1. When a relative label exists, the
   heading's content description becomes `"${describeWeekRange(week)}, $label"` (or an equivalent
   PlannerText helper with a host test), and the visible relative-label Text is removed from semantics
   (`clearAndSetSemantics {}`), so "Next week" is spoken once, on the heading, not twice.
4. CR-4 (TaskEditorScreen.kt category menu): mark the currently selected category in the menu with
   `selected` semantics and a visible text emphasis (for example bold or primary colour); no extra icon.
5. CR-5 (WeeklyPlannerViewModel.kt): `toggleCategory` clears `pendingReveal`. Add a host test in
   WeeklyPlannerExpansionTest.kt: save into the viewed week (reveal set), toggle any category, reveal is
   null; and that toggling with no pending reveal changes nothing else.
6. CR-7 (tests only): in androidHostTest WeeklyPlannerRepositoryIntegrationTest.kt, start the new task in
   a different category (e.g. `Category.WORK_TASKS`) so `selectCategory(Personal Development)` really
   changes it, and keep asserting the stored category. In commonTest, add one test (WeeklyPlannerEditorTest.kt
   or WeeklyPlannerCreationTest.kt) for a new task whose category is changed in the editor: it becomes an
   unsaved change, Cancel shows the discard prompt, and a save stores the changed category.
7. CR-8: write the no-break spaces as ` ` escapes in WeekLabels.kt and WeekLabelsTest.kt (no
   behaviour change; tests must still compare the same strings).

## File ownership

Product: planner/TaskEditorScreen.kt, planner/WeeklyPlannerScreen.kt, planner/WeeklyPlannerViewModel.kt,
planner/WeekLabels.kt, planner/PlannerText.kt (only if a helper is needed for item 3).
Tests: commonTest planner/WeeklyPlannerExpansionTest.kt, WeeklyPlannerEditorTest.kt or
WeeklyPlannerCreationTest.kt, WeekLabelsTest.kt, PlannerTextTest.kt (only for an item-3 helper);
androidHostTest planner/WeeklyPlannerRepositoryIntegrationTest.kt.
Do not change other files, data/, task/, schemas/, Gradle files, FakeTaskOperations, docs/ or audit
records. Do not weaken existing assertions. No new dependencies; shared code stays free of java.*,
android.*, dalvik.* and Android-only androidx imports.

## Checks (from apps/mobile; one Gradle invocation at a time)

- `.\gradlew.bat :composeApp:checkSharedSources`
- `.\gradlew.bat :composeApp:testAndroidHostTest` (full suite; 235 before this round)
- `.\gradlew.bat :androidApp:assembleDebug`
Do not install, run adb or touch any device; the coordinator re-runs the affected walkthrough steps on
emulator-5554 afterwards. Do not stage, commit, push or spawn agents.

## Report

Per item: what changed (file:line), tests added/changed, commands with exit status and counts, the APK
path and build time, and anything you could not do or that needs a device check.
