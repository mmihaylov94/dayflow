Assignment: D049, dayflow-plan-critic, W-critic, resume, CRITIQUE of plan 004 (prompt 003). READ ONLY, one pass.
Goal and done condition: return prioritized findings (blocker, major, minor) on plan 004 (agents/048-planner-result.md) against prompts/003.md, with evidence. Keep it to the investigation and report budget in docs/WORKFLOW_EXECUTION.md.
Inputs:
- the diagnosis in agents/047-investigator-result.md;
- the measured probe in evidence/p003/014-locale-probe.md (API 32 and API 36);
- the code in apps/mobile/composeApp/src/androidMain/kotlin/app/dayflow/planner/CalendarLocale.android.kt, TaskEditorScreen.kt (DueDatePickerDialog) and apps/mobile/composeApp/src/androidDeviceTest/.
Focus:
- does the route meet every clause of prompt 003 (Monday first on API 26–32 in both pickers; language and date format kept; the US 12/11/2026 regression; en-GB 11/12/2026; reopen selects Dec 11 in both locales);
- side effects of `rg=gbzzzz`;
- whether the test locale hook is sound and isolated;
- whether the RED expectation is right;
- verification gaps;
- overengineering.
Return the findings, each with the evidence and a suggested correction.
