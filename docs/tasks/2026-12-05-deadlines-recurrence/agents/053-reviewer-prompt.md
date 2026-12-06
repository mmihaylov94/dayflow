Assignment: D053, dayflow-code-reviewer, W-reviewer, resume, REVIEW 007 (prompt 003). READ ONLY.
Goal and done condition: independently review the prompt 003 change against prompts/003.md and plan 004 (agents/048-planner-result.md, with the critique dispositions in decisions.md, "Prompt 003" sections). Close your gate for snapshot 018 (`25cd3017…e517`), or name what blocks it.
Change (evidence/018-delta-from-012.json):
- production: `CalendarLocale.android.kt` (`mondayFirstLocale` adds `rg=gbzzzz` next to `fw=mon`) and the `DueDatePickerDialog` KDoc in `TaskEditorScreen.kt`;
- tests: `AcceptanceHostActivity.kt` (locale hook), `AcceptanceSupport.kt` (`ForcedLocaleRule`), the new `MondayFirstDatePickerAcceptanceTest.kt`, and `MondayFirstLocaleTest.kt`.
Evidence:
- diagnosis: agents/047;
- probes: evidence/p003/014 (API 32 and 36) and 016 (API 26);
- RED on API 32: evidence/p003/015;
- GREEN: evidence/p003/017 and agents/052. API 26 failed once on its first run (a timeout waiting for the dialog after reopen) and passed on two reruns. API 32 and 36 passed first time.
- host divergence decision: Q-6.
Actual check results (D052, on this snapshot): `checkSharedSources build assembleAndroidDeviceTest` exit 0, with 636 host tests across 41 suites, 0 failed, 0 skipped; lint 0 errors, 2 known warnings; schemas unchanged.
Emulator: the coordinator is running the manual acceptance on API 32 now and will send it.
Focus:
- correctness and side effects of the locale change;
- whether the tests prove each clause of prompt 003 and would fail without the fix;
- isolation of the test hook;
- the API 26 flake (does it need a fix?);
- whether Q-6 weakened anything.
Return:
- prioritized findings with evidence;
- your gate verdict for the source;
- remaining evidence gaps.
