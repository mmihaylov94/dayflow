Assignment: D048, dayflow-planner, W-planner, resume, PLAN 004 (prompt 003, bug fix on PR #18). READ ONLY.
Goal and done condition: return a short, testable fix plan for prompts/003.md, with exact file ownership, a RED-then-GREEN regression route and verification. Ask a question only if it is material.

The coordinator saves your plan as plans/004-revision.md.

**Diagnosis (agents/047-investigator-result.md, evidence/p003/014-locale-probe.md):**
- **Reproduced on emulator-5556** (API 32, en-US). Both pickers are Sunday-first, while the input still reads MM/DD/YYYY.
- **Root cause:**
  - Material3 1.5.0 `CalendarModelImpl` takes `firstDayOfWeek` from `WeekFields.of(state.locale)`.
  - On API 32, `WeekFields.of` reads the ICU week data by region. It ignores `-u-fw-` and honours `-u-rg-<region>zzzz`.
  - API 36 honours both.
  - Our `mondayFirstLocale(base)` (`apps/mobile/composeApp/src/androidMain/kotlin/app/dayflow/planner/CalendarLocale.android.kt`) adds only `fw=mon`.
- **Measured on API 32 and API 36:** adding `rg=gbzzzz` (with `fw=mon`) gives MONDAY. For every locale tested, it leaves these identical to the base locale:
  - the SHORT pattern (Material's input format) and the formatted 11 Dec;
  - the names, the `yMMMM` header and `yMMMd`;
  - the digits and the chronology.

  The locales tested were en-US, en-GB, de-DE, ja-JP, pt-BR, ar-EG, th-TH and fa-IR. For example, en-US keeps `M/d/yy` (12/11/26) and en-GB keeps `dd/MM/y` (11/12/2026).
- **Host tests cannot reproduce the bug.** Robolectric uses the host JDK `java.time`, which honours `fw`. The behaviour regression must be an instrumented `androidDeviceTest` run on emulator-5556.
- **CI does not run device tests** (README, docs/CI.md). Host tests can only check how the locale tag is built.

**Coordinator's proposed route, for you to confirm or correct:**
- `mondayFirstLocale` sets the Unicode keywords `fw=mon` and `rg=gbzzzz` on all API levels, replacing any existing `rg` in the picker locale only. Keep the current fallback to `base` on failure.
- Update `MondayFirstLocaleTest` (host): the tag contents, replacement of an existing `rg`, and the fallback.
- Add an instrumented regression in `composeApp/src/androidDeviceTest` that renders the shared picker (`DueDatePickerDialog`, or the smallest real entry point) under forced en-US and en-GB configurations. Check whether the test host `AcceptanceHostActivity` or a `LocalConfiguration` override can force the locale. It asserts:
  - the first weekday column is Monday;
  - December 11 is selectable, and the input field shows `12/11/2026` (en-US) or `11/12/2026` (en-GB);
  - confirming returns 2026-12-11;
  - reopening with 2026-12-11 selects December 11.
- Cover both flows (deadline and first repeat date) at the level where they differ.
- **RED:** run the new test on emulator-5556 against the current code; it must fail on the Monday assertion. **GREEN:** after the fix, on emulator-5556 (API 32) and on emulator-5554 (API 36, test APK installed with `-t` and uninstalled afterwards, app data untouched).
- **Docs:** K-6 resolved. Update DECISIONS P-21 (c)'s implementation note and reason column, DESIGN, V1_SPEC AC-32 ("API 26 and later"), ARCHITECTURE's picker bullet, and README if the device-test list names tests.
- **Emulator acceptance:** both pickers on API 32 under en-US and en-GB (select, save, reopen keeps Dec 11).

Return:
- the plan: steps, ownership and interfaces, the regression design including how the locale is forced, verification commands and done criteria;
- risks;
- any material question.
