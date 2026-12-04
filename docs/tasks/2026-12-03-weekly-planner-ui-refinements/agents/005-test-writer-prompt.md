# Brief to dayflow-test-writer — 2026-12-03T16:57Z

Write the regression tests for task docs/tasks/2026-12-03-weekly-planner-ui-refinements.

Read: AGENTS.md; plans/002-final.md and plans/003-revised.md (003 amends 002); decisions.md (U-01..U-06
user decisions; A-13 supersedes A-04: save/Show clears the destination's recorded choice); and
agents/004-implementer-result.md, which lists the implemented API (ViewModel methods, UI/editor state,
PlannerRow model, PlannerText functions, formatWeekRangeForDisplay). Read the product code itself under
apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/ rather than trusting the report.

## Your files

New, in apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/:
- WeeklyPlannerCreationTest.kt — 002 criteria 1.2–1.5 (chooser open/choose/dismiss, viewed week incl. next
  week, nothing created on dismiss, opening ignored while an editor is open, header plus does not change
  expansion or recorded choice).
- WeeklyPlannerExpansionTest.kt — 3.2–3.6 and 3.8–3.10, plus 003 item 1 (PC-1): save into an untouched
  empty category then move its only task to another week → collapses with no recorded choice; a manually
  collapsed populated category expands after a save into it; manual choices survive emissions
  (complete/reopen/create/edit/seed), editor open/close and week round-trips; per-week isolation; a new
  ViewModel starts with defaults; counts come only from emissions (use the fake's gating to show a stalled
  completion leaves the count unchanged); cross-week SavedToWeek carries task id/category and Show selects
  the week, clears the recorded choice there and sets the reveal; reveal acknowledgement/stale id/week
  change/replacement.
- WeeklyPlannerValidationFocusTest.kt — 4.1–4.3 (blank title with long notes → TITLE focus request, no
  repository call, content kept; notes-only over limit → NOTES; title+notes → TITLE; scripted repository
  rejection → first rejected field; CategoryUnknown rejection → CATEGORY and visible category error; new id
  per failed save; acknowledgement; no request on success, STORAGE_ERROR, TASK_MISSING).
- WeeklyPlannerEditorWeekControlsTest.kt — 2.3 (closed in every new editor, Change opens, arrows move one
  week, not an unsaved change, ignored while saving).
- PlannerRowsTest.kt — 3.1, 3.11 and rowIndexOf (six headers in catalog order incl. empty week; empty-week
  row; collapsed contributes only its header; no per-category empty rows; D-15 order inside a group;
  rowIndexOf null for collapsed/absent tasks).

Extend: PlannerTextTest.kt (3.7 strings: count text, header labels incl. "no tasks", expansion
state/action) and WeekLabelsTest.kt (5.2: formatWeekRangeForDisplay keeps each date intact with
non-breaking spaces, single break opportunity after the dash, month and year boundary; formatWeekRange
unchanged).

Extend (PC-9): apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/planner/
WeeklyPlannerRepositoryIntegrationTest.kt — after a real save, pendingReveal holds the stored task's id and
the row index becomes non-null once the content loads; after Show, the same plus expansion.

You may change apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/testing/FakeTaskOperations.kt only
if needed. Do not modify product code; report product defects separately with a reproducing test.
Do not weaken the implementer's adapted tests (WeeklyPlannerEditorTest, WeeklyPlannerWeekNavigationTest)
except to fix an error in them. Tests must assert behaviour, not restate implementation.

## Checks (from apps/mobile) — host tests only

- `.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'`
- then the full `.\gradlew.bat :composeApp:testAndroidHostTest` (baseline was 168 before this task)
Do not run assemble, build or installDebug, and do not touch any device: the coordinator is using the
emulator with an already-built APK during your stage. Do not edit docs/ or audit records; do not stage,
commit, push or spawn agents.

## Report

Files and test names mapped to criteria; commands, exit status and counts (suite and full); any product
defects found (with the failing test and observed vs expected); criteria you could not test at host level
and why.
