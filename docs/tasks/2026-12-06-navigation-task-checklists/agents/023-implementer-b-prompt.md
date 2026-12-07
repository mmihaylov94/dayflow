Assignment: D023, dayflow-implementer, W-impl-b, resume, repair round 1.

Goal and done condition: Fix code-review findings 4 and 5 (agents/019-code-reviewer-result.md; dispositions in reviews/002-verify-wave.md) within your view-model and UI ownership:
4. If `observeTaskChecklist` fails for a checklist task and the user switches to Notes, Save currently returns silently (`WeeklyPlannerViewModel.kt` around 888, `attemptSave` with `!isChecklistLoaded`), and "Try again" is only visible inside `ChecklistEditorSection` (`TaskEditorScreen.kt` 361-379). Make the load failure and its Retry visible in both modes, for example as a row in the Notes slot, and/or give Save explicit feedback. Keep blocking the save for data safety. Use one short new string in PlannerText.
5. A `ChecklistTickFailed` message whose Retry routes to `setChecklistItemChecked` (around 1073) becomes a silent no-op once the editor closes (the early return at 691-693). Clear that message when the editor closes, on every close path: save, discard, back and delete.

State: branch feat/2026-12-06-navigation-task-checklists, uncommitted. WRITING: you, Implementer A (data layer only) and the docs updater (docs only) run in parallel on disjoint files.

Ownership: commonMain `app/dayflow/planner/**`, `App.kt` and `lists/ui/**` only. No tests (the test writer adds them afterwards).

Checks: NO COMMANDS. No Gradle, because the test writer runs the build after both repairs join.

Return: the changed files with line ranges, the new strings, the behaviour per close path, and the cases the test writer should cover.
