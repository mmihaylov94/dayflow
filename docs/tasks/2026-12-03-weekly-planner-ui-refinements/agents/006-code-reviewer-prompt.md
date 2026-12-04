# Brief to dayflow-code-reviewer — 2026-12-03T19:45Z

Independently review the uncommitted changes for task docs/tasks/2026-12-03-weekly-planner-ui-refinements
against its finalized plan. Read-only; return prioritized findings with evidence.

## Read

- AGENTS.md (scope, architecture, verification rules).
- Task record: prompts/001.md (original request, verbatim), plans/002-final.md as amended by
  plans/003-revised.md, decisions.md (U-01..U-06 user decisions; A-01..A-14 agent choices; A-13
  supersedes A-04; PC-1..PC-13 critique dispositions), verification.md (V-00..V-03).
- Product docs for existing contracts: docs/V1_SPEC.md, docs/DECISIONS.md (notably D-15, D-24, D-25,
  D-26), docs/ARCHITECTURE.md. These are not updated yet; the docs stage follows your review.

## The change (base 4a2ddac, branch feat/weekly-planner-ui)

- Full tracked diff: .dayflow/review/001-tracked.diff (`git diff 4a2ddac -- apps`; 13 files).
- New files: .dayflow/review/001-new-files.txt, with contents in .dayflow/review/001-new-files-content.txt.
  Read the files themselves under apps/mobile/composeApp/src/ when you need line numbers.
- Product: planner/ CategoryChooserSheet.kt, PlannerIcons.kt, PlannerRows.kt (new); PlannerText.kt,
  PlannerUiState.kt, TaskEditorScreen.kt, TaskGrouping.kt, WeekLabels.kt, WeeklyPlannerScreen.kt,
  WeeklyPlannerViewModel.kt; App.kt (wiring).
- Tests: five new commonTest files; PlannerTextTest, WeekLabelsTest, WeeklyPlannerEditorTest,
  WeeklyPlannerWeekNavigationTest and androidHostTest WeeklyPlannerRepositoryIntegrationTest changed.
- Reports: agents/004-implementer-result.md and agents/005-test-writer-result.md (treat as claims; check
  the code).

## Verification so far (verification.md)

- V-03: checkSharedSources passes; full host tests 20 suites / 235 tests, 0 failures; `build` incl. lint
  passes (2 pre-existing lint warnings).
- V-02 emulator walkthrough (emulator-5554, API 36) on an APK built from the same product sources: all
  listed flows pass. Observed minor findings, for your assessment (fix now or document as a limitation):
  - F-1 the week-navigation arrow row shifts vertically between weeks with and without a relative label;
  - F-2 the category dropdown menu does not mark the selected category;
  - F-3 the "Next week" relative subtitle and the next-arrow content description are the same text;
  - F-4 landscape at 200% text: the pinned week header leaves about three list rows;
  - F-5 landscape at 200% with the keyboard open: the focused title's floating label is slightly clipped
    under the editor top bar.
  - Open risks named by the implementer/test writer: fixed 80 dp FAB clearance for the reveal; a pending
    reveal can fire late if its category is collapsed before the screen handles it; focus-then-scroll may
    race the keyboard animation; "Change" being replaced by arrows may lose screen-reader place.
- Not verified on device: TalkBack spoken output (adb taps bypass touch exploration); uiautomator does not
  expose state descriptions or error semantics; a CATEGORY focus request cannot be produced on a device
  (PC-5). U-05 rules out a Compose UI-test dependency.

## Please check in particular

1. Shared-code boundary: no java.*, android.*, dalvik.* or Android-only androidx imports in commonMain or
   commonTest (checkSharedSources only rejects android.*/dalvik.*). No new dependencies; no changes under
   data/, task/, schemas/, Gradle files.
2. Behaviour against the plan and user decisions: category-first creation (no category-less editor path);
   editor field order, dropdown, week row and U-03 arrows; expansion defaults live per U-06, per-week
   session choices in the ViewModel (A-01, D-25), A-13 save/Show clearing, counts only from emissions;
   reveal per U-04 (scroll only, fully visible above the FAB, no focus move); validation focus order and
   new id per failed save; week header layout per A-08/PC-11.
3. Preserved behaviour: validation limits, multiline fields, duplicate-save protection, failure/retry
   banner, unsaved-change confirmation, read-only while saving, rotation state, D-15 ordering.
4. Compose correctness: effects keyed correctly (reveal/focus acknowledgement, no repeated scrolling or
   focus stealing on recomposition), LazyColumn keys unique, insets/IME handling, deprecated or
   experimental Material3 APIs, state hoisting.
5. Accessibility semantics in code: heading() on headers and week range (PC-10), describeWeekRange,
   state description / click label on headers (A-10), error semantics on fields, content descriptions on
   icon buttons and the FAB, touch targets ≥ 48 dp, the F-3 duplicate label.
6. Tests: the implementer's adapted tests (WeeklyPlannerEditorTest, WeeklyPlannerWeekNavigationTest,
   PlannerTextTest, the integration test) still cover what they covered at 4a2ddac (compare in the diff);
   new tests assert behaviour, not implementation; obvious gaps.
7. Icons: path data from Material Icons (Apache-2.0) with source comment; no licensing gap.

## Report

Findings with IDs CR-1.., each with severity (blocker / should-fix / optional), file:line evidence, a
concrete failure scenario, and a suggested fix. For F-1..F-5 and the open risks, give a recommendation
(fix in this task, or document as a limitation) with a reason. State what you checked and found no
problem with. Do not edit files.
