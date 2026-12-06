Task directory: docs/tasks/2026-12-05-deadlines-recurrence (relative paths below are inside it unless repo-rooted).

Assignment: D034, dayflow-implementer, W-impl2, new, IMPLEMENT slice B (UX, prompt 002 items 3-5)
Goal and done condition: Implement plan 003 items 3, 4 and 5 (agents/030-planner-result.md "Item 3", "Item 4", "Item 5", steps 3-5) with amendments K-5, K-6 and K-7 (decisions.md "Prompt 002: plan 003 critique dispositions"). The binding request is prompts/002.md items 3-5. Read docs/DESIGN.md for the overview and editor, and AGENTS.md.
Settled interface:
- `PlannerRow.ShowAllDue(count)` becomes `DueTodayToggle(count, isExpanded)` with one stable key "due-toggle". It appears only when more than DUE_TODAY_PREVIEW (3) tasks are due today. Labels: "Show all N" when collapsed and `PlannerText.SHOW_FEWER` = "Show fewer" when expanded.
- The expanded flag stays in ViewModel state (`toggleDueTodayExpanded`). It resets to collapsed when an applied due list has 3 or fewer tasks due today, and on a date change (P-20). After collapsing, if the toggle is not visible, scroll so that it is (K-5).
- `PlannerRow.showsDueLabel(): Boolean`: TaskItem true; DueItem in Overdue true; DueItem in Due today false. TaskRow takes `showDueLabel`. Rows keep their checkbox and tap target and use the freed space.
- Monday-first picker:
  - commonMain `planner/CalendarLocale.kt` with `@Composable internal expect fun rememberMondayFirstCalendarLocale(): CalendarLocale`, plus the androidMain actual.
  - The actual adds the `fw=mon` Unicode keyword to `LocalConfiguration.current.locales[0]` and falls back to the base locale on `IllformedLocaleException` (K-7).
  - Put the pure `Locale -> Locale` function in androidMain as an `internal fun` so host tests can call it, and report its name.
  - `DueDatePickerDialog` (used by both the deadline and the first-repeat-date flows) uses `DatePickerState(locale = …, initialSelectedDateMillis = …)`, with `rememberSaveable` keyed on the computed locale (K-6) so rotation still works.
  - The UTC-millis date conversion is unchanged.
- Step 5a FIRST: confirm in the pinned Compose Material3 (version catalog; look in the Gradle cache jars with javap or the sources jar if present) that DatePicker builds its calendar grid's first day from `state.locale` (`WeekFields.of(locale)`), and that the headline and date-input pattern come from the same locale. Two outcomes:
  - It doesn't hold: stop and report, and don't build a custom calendar.
  - It holds only partly (for example, the input pattern also changes with the keyword): report the exact behaviour.
Ownership: commonMain/.../planner/PlannerRows.kt, WeeklyPlannerScreen.kt, WeeklyPlannerViewModel.kt, PlannerText.kt, PlannerUiState.kt, TaskEditorScreen.kt, new planner/CalendarLocale.kt, and new apps/mobile/composeApp/src/androidMain/kotlin/app/dayflow/planner/CalendarLocale.android.kt. Do not edit data/**, task/** or planner/EditorScope.kt: implementer D033 owns those and is adding `Occurrence.chainActiveAfter` and a `saveScopeChoice` change at the same time. Do not edit tests either. The test writer (D035) owns tests; report the test changes you need.
Rules: commonMain must stay free of android/java imports (`:composeApp:checkSharedSources`). Keep the Damson/Iris styling and the 48 dp targets. If a compile error comes from a file you don't own, report it rather than fixing it, since Gradle shares the checkout.
Checks: focused only, from apps/mobile: `./gradlew :composeApp:checkSharedSources :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*' --console=plain`. Existing planner tests that reference ShowAllDue may need the test writer, so report them.
Return:
- the step 5a findings, with evidence (class and method names, version);
- the files changed;
- the behaviour as implemented;
- any deviations, with reasons;
- the focused command, exit code, counts and failures;
- the test changes needed.
