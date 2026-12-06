Assignment: D051, dayflow-implementer, W-impl2, resume, FIX (prompt 003, plan 004 step 2)
Goal and done condition: make `mondayFirstLocale(base)` give a Monday-first picker grid on API 26–32 as well as API 36, keeping the device's language and date format. This is plan 004 (agents/048-planner-result.md, "Fix and interface").

The RED tests already exist and fail on the current code (agents/050-test-writer-result.md): `MondayFirstLocaleTest` (host) and `MondayFirstDatePickerAcceptanceTest` (device).

Change:
- In `apps/mobile/composeApp/src/androidMain/kotlin/app/dayflow/planner/CalendarLocale.android.kt`, set Unicode keywords `fw=mon` and `rg=gbzzzz` with `Locale.Builder().setLocale(base)`.
- Replace any existing `rg`, keep everything else, and still fall back to `base` on `IllformedLocaleException`. The signature is unchanged.
- Update the KDoc with the reason:
  - API 26–32 `WeekFields` reads the week data by region and ignores `fw`, but honours `rg`. Measured on API 26 and API 32: evidence/p003/014 and 016.
  - API 33 and later also honour `fw`.
  - `rg` changes only the week data. Measured unchanged across 8 locales on API 26, 32 and 36: date patterns, names, header, digits and chronology.
  - The picker locale only is affected.
- Update the KDoc near `TaskEditorScreen.kt:775` that describes the picker locale.

Ownership: those two files only. Do not touch tests or docs.

Check:
- From `apps/mobile`, after confirming the Gradle daemon is idle (`./gradlew --status`), run `./gradlew :composeApp:checkSharedSources :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.MondayFirstLocaleTest' --console=plain`.
- Report the exit code and the log path. Do not run device tests; the test writer runs the green device runs.

Return:
- the diff summary;
- the check result;
- anything that surprised you.
