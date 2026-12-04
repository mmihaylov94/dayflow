# Brief to dayflow-planner (draft) — 2026-12-03T14:50Z

Draft a plan for task record docs/tasks/2026-12-03-weekly-planner-ui-refinements.

The original prompt is verbatim in docs/tasks/2026-12-03-weekly-planner-ui-refinements/prompts/001.md.
Read it in full; it is the source of the confirmed requirements. Key boundaries it sets: reuse branch
feat/weekly-planner-ui and existing draft PR #3 (explicitly authorized); shared UI/business logic stays in
commonMain; reuse TaskOperations and existing persistence; no schema changes, deletion, backend,
networking, accounts, daily planning or category management; routine Material spacing/colour/icon choices
are not to be asked about.

Repository state: branch feat/weekly-planner-ui at 4a2ddac (clean). The existing planner UI lives in
apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/ (WeeklyPlannerScreen.kt,
TaskEditorScreen.kt, WeeklyPlannerViewModel.kt, PlannerUiState.kt, PlannerText.kt, WeekLabels.kt,
TaskGrouping.kt) plus App.kt. Shared tests live in composeApp/src/commonTest/kotlin/app/dayflow/planner/
with FakeTaskOperations in commonTest/.../testing/. Relevant decisions: docs/DECISIONS.md D-15, D-23, D-24
(general Add requires explicit category; the prompt asks to supersede the general-Add-with-no-category
behaviour), D-25 (shared ViewModel survives configuration changes, not process death), D-26, P-02.
Dependencies currently in commonMain: compose runtime/foundation/ui/material3 1.13.0 (Compose
Multiplatform), Room, coroutines, datetime, lifecycle-viewmodel-compose. There is no explicit
material-icons dependency; establish which icons are actually available before proposing any.

Verification environment: emulator-5554 (sdk_gphone64_x86_64) is running; AVDs Medium_Phone_API_36.1 and
Pixel_8 exist. A personal phone is also connected and is NOT authorized for testing. No Compose UI test
framework is currently configured (host tests run commonTest on the JVM via testAndroidHostTest).

Return the sections required by your role definition. In particular:
- Map each prompt requirement (1–5 and verification/delivery) to testable acceptance criteria.
- Identify where the requirements leave a material product/UX decision open (for example how session-scoped
  expansion state should be held so it survives editor navigation and rotation but not a fresh launch;
  the shape of the editor's week-selection controls; how "reveal the task" should behave; whether adding a
  UI-test dependency is warranted for focus/scroll behaviour). Give a recommendation and consequence for
  each. Do not ask about routine spacing, colours or icons.
- Propose ordered steps with file ownership, preferring one implementer.
- Name the smallest meaningful automated checks and the emulator walkthrough, including what state-only
  tests cannot prove.
Do not write files, run commands or spawn agents.
