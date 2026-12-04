# Brief to dayflow-implementer — 2026-12-03T15:33Z

Implement steps 1–6 of the finalized plan for task docs/tasks/2026-12-03-weekly-planner-ui-refinements.

Read first: AGENTS.md; in the task record plans/002-final.md and plans/003-revised.md (003 amends 002 and
wins on conflict); decisions.md (U-01..U-06 are the user's decisions; A-01..A-13 are accepted agent choices;
A-04 is superseded by A-13); prompts/001.md for the original requirements.

Working directory for Gradle: apps/mobile. You are the only process running Gradle during this stage.

## Owned files (you may edit only these)

commonMain, under apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/:
- planner/PlannerUiState.kt, planner/WeeklyPlannerViewModel.kt, planner/TaskGrouping.kt,
  planner/PlannerText.kt, planner/WeekLabels.kt, planner/WeeklyPlannerScreen.kt, planner/TaskEditorScreen.kt
- new: planner/PlannerRows.kt, planner/PlannerIcons.kt, optional planner/CategoryChooserSheet.kt
- App.kt (wiring only)

Existing tests, minimal adaptation only as listed in 002 §3 step 6 and 003 (PC-8):
- composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerEditorTest.kt
- composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerWeekNavigationTest.kt (line ~263)
- composeApp/src/commonTest/kotlin/app/dayflow/planner/PlannerTextTest.kt (SavedToWeek arguments only)
- composeApp/src/androidHostTest/kotlin/app/dayflow/planner/WeeklyPlannerRepositoryIntegrationTest.kt (line ~83)
If any other existing test fails, fix the product code, not the test. Do not write the new test files the
plan assigns to the test writer.

## Constraints

- Shared code only in commonMain; no android.*/dalvik.* and no java.* or Android-only androidx APIs there.
- No changes under data/, task/ (domain), schemas/, Gradle files or version catalog. No new dependencies
  (no icons library, no ui-test). Reuse TaskOperations as is; results already carry the Task.
- Material3 experimental APIs (ModalBottomSheet, ExposedDropdownMenuBox) are fine with a local opt-in.
- Icons: build ImageVectors from verbatim SVG path strings via the common addPathNodes/PathParser API, with a
  source/licence comment (003, PC-12). Needed: add/plus, chevron left/right, expand/collapse indicator, six
  category icons (Work Tasks, Personal Development, Events, Shopping, Random, Fitness). Choose reasonable
  Material icons; do not ask about routine visuals.
- Follow the rules in 002 §2 as amended by 003: live default expansion (U-06); expand-on-save/Show clears the
  recorded choice (A-13); reveal is scroll-only to fully visible above the floating button (U-04); focus
  request targets the first invalid field in order title, category, notes, new id per failed save; week
  controls are inline previous/next arrows behind "Change" (U-03), not an unsaved change; collapsed spacing
  rule (003 item 3); heading()/describeWeekRange preserved (003 item 4); week range full width (003 item 5);
  sheet list scrolls (003 item 6).
- Preserve existing behaviour: validation limits, multiline title/notes, duplicate-save guard, failure/retry
  banner, unsaved-change confirmation, read-only while saving, rotation via the shared ViewModel.
- Do not install on or touch any device or emulator; the coordinator runs device checks. Do not edit
  docs/ or task audit records. Do not stage, commit, push or spawn agents.

## Checks to run (from apps/mobile)

- `.\gradlew.bat :composeApp:checkSharedSources`
- `.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'`
- `.\gradlew.bat :androidApp:assembleDebug` (compile check of the app module)

## Report

Changed/new files; how each acceptance-criterion group (R1–R5) is realized, with file references; the
public ViewModel/UI-state API the test writer should target (method names, state fields, acknowledgement
callbacks, row-model function signatures, PlannerText string functions); exact commands and results with
test counts; any deviation from the plan with reason; open risks and anything you could not finish.
If you approach your turn limit, stop at a compiling state and report precisely what remains.
