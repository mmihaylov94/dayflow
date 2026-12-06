Assignment: D050, dayflow-test-writer, W-test, resume, REGRESSION TESTS AND RED RUN (prompt 003). You are the sole Gradle runner.
Goal and done condition: write the plan 004 regression (agents/048-planner-result.md, "Regression design" and step 1), including critique corrections Q-2 to Q-5 (decisions.md, "Prompt 003: plan 004 critique dispositions"). Then run it RED on emulator-5556 against the current, unfixed code and report the exact results.

Ownership (test files only):
- apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/AcceptanceHostActivity.kt (locale hook);
- AcceptanceSupport.kt (ForcedLocaleRule and @ForcedLocale);
- the new MondayFirstDatePickerAcceptanceTest.kt;
- apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/planner/MondayFirstLocaleTest.kt.

Do not change production code.

What to write:
1. **Four device tests:** deadline × {en-US, en-GB} and first repeat date × {en-US, en-GB}. Each test:
   - Starts with the guard: the activity's configuration locale equals the forced tag. Also log `Resources.getSystem().configuration.locales[0]`, and assert it differs from the forced tag where the en-GB control depends on that (Q-4).
   - Checks Monday first two ways: the "Monday" weekday header is leftmost; and the grid offset is right, with Tue 1 Dec 2026 in the second column under "Tuesday" (Q-2).
   - Matches day cells by their localized full-date text plus a click action (Q-3). Inspect the real node tree on emulator-5556 first, for example with `printToLog`, and use what it shows.
   - In input mode, checks the field shows `12/11/2026` (en-US) or `11/12/2026` (en-GB).
   - Checks OK and Save store 2026-12-11 (and WEEKLY in the repeat flow).
   - On reopen, checks Dec 11 is selected and input mode shows the same text (Q-5).
2. **Host test `MondayFirstLocaleTest`:**
   - the expected tag is `en-US-u-fw-mon-rg-gbzzzz`;
   - an existing `rg` is replaced with `gbzzzz`;
   - other extensions and the script are kept;
   - an ill-formed base falls back to `base`.

RED run (commands are in the plan):
- `checkSharedSources testAndroidHostTest` and `assembleAndroidDeviceTest`.
- Install the test APK on emulator-5556 with `-r -t` and run `am instrument` for the new class.
- Expected: both en-US device tests fail on the Monday checks, both en-GB pass, and the `MondayFirstLocaleTest` tag cases fail. Report any deviation exactly; do not adjust tests to force the expected outcome.
- Save the instrument output and the host XML for the new and changed tests in the scratchpad, and report their paths.

Devices:
- emulator-5556 only (API 32; system locale en-US).
- Do not use emulator-5554 or the physical device in this step.

Return:
- the files changed;
- the test design notes, including the node tree findings;
- the exact RED results per test, with log paths;
- the system locale recorded;
- anything that blocked you.
