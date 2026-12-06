The prompt 003 regression tests are written, and the RED run on emulator-5556 gave the expected results. No production code was changed.

## Files changed (test files only)
All paths are under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\`.
- `androidDeviceTest\kotlin\app\dayflow\acceptance\AcceptanceHostActivity.kt` has the locale hook: `attachBaseContext` wraps the base context in the forced locale from `internal var forcedLocaleTag`.
- `androidDeviceTest\...\AcceptanceSupport.kt` gains `@ForcedLocale(tag)` and `ForcedLocaleRule`. The rule sets the tag before the activity launches and clears it afterwards.
- `androidDeviceTest\...\MondayFirstDatePickerAcceptanceTest.kt` is new, with four tests: deadline and first repeat date, each in en-US and en-GB.
- `androidHostTest\kotlin\app\dayflow\planner\MondayFirstLocaleTest.kt`:
  - the tag cases now expect `en-US-u-fw-mon-rg-gbzzzz`;
  - `ar-EG-u-fw-mon-nu-latn-rg-gbzzzz` keeps the `nu` extension;
  - a new test replaces an existing `rg` with `gbzzzz` (`anExistingRegionOverrideIsReplacedByGreatBritain`);
  - the idempotence test also checks `rg`;
  - the script, variant and ill-formed fallback cases are unchanged.

## Design notes
- **Rule order:** `ForcedLocaleRule` is `@get:Rule(order = 0)` and the compose rule is `order = 1`.
- **Guard:** each test asserts the activity's locale equals the forced tag, and logs the system locale. For the en-GB control it also asserts the system locale is not en-GB.
- **Node tree on API 32** (I probed it with `printToLog` on the dialog, then deleted the probe):
  - **Weekday headers:** nodes with the full day name as content description ("Monday"…"Sunday"). Their left edges give the column order.
  - **Day cells:** clickable buttons whose text is the full date, with a `Today, ` prefix for today and `Selected = true` for the chosen day.
    - en-US reads "Friday, December 11, 2026".
    - en-GB reads "Friday, 11 December 2026".
  - **Text-input field:** the value is in `EditableText` (`12/11/2026`), described "Date, MM/DD/YYYY" (or `DD/MM/YYYY` in en-GB).
  - **Mode switch:** the button is described "Switch to text input mode" / "Switch to calendar input mode".
  - **After OK:** the dialog window disappears.
- **Day-cell matching (Q-3):** matched by localized full-date text, with substring match, plus a click action inside the dialog. The expected text comes from `java.time` with a per-locale pattern.
- **Monday-first checks (Q-2):**
  - The headers must run Monday to Sunday from the left, which also covers Monday being leftmost.
  - The first of the displayed month must sit directly under its own weekday header. That is Tue 1 Dec 2026 in the deadline flow, and the first of today's month in the repeat flow.
- **Flows:**
  - Both flows select or type 11 Dec, check the entry text, press OK, press Save and check the stored values (due date 2026-12-11; WEEKLY in the repeat flow).
  - Both then reopen: Dec 11 is selected and the text entry shows the same value.
  - The repeat flow types the digits `12112026` or `11122026` into the input field.
- **Reopen text-entry check (Q-5):** done as specified.
- **Screenshots:** captured per step. They are in the scratchpad `d050-shots` folder; calendar shots are `picker-{deadline,repeat}-{en-US,en-GB}-calendar.png`.

## RED results
- **Device**, emulator-5556 (API 32), 4 tests run, 2 failures:
  - `deadlinePickerStartsOnMondayInEnUs` fails at the Monday-first assertion: `weekday headers run Monday to Sunday from the left in en-US; left to right they are [Sunday, Monday, Tuesday, Wednesday, Thursday, Friday, Saturday]`.
  - `repeatPickerStartsOnMondayInEnUs` fails with the same message at the same assertion. The steps after it (text input, Save, reopen) did not run for en-US.
  - `deadlinePickerStartsOnMondayInEnGb` and `repeatPickerStartsOnMondayInEnGb` pass in full, as the control. Their headers read Monday to Sunday.
  - The log shows activity locale = forced tag, and system locale `en-US` in all four.
  - The files are `d050-red-instrument.txt`, `d050-red-logcat.txt` and `d050-red-device-build.log` in the scratchpad.
- **Host** (`checkSharedSources testAndroidHostTest`): 636 tests, 4 failed, all in `MondayFirstLocaleTest`. Nothing else failed (log `d050-red-host.log`, XML `d050-red-host-MondayFirstLocaleTest.xml`).
  - `theKeywordIsAddedAndLanguageAndCountryAreKept`, `scriptVariantAndOtherExtensionsAreKept` and `aDifferentFirstDayKeywordIsReplacedAndTheFunctionIsIdempotent` fail with `expected:&lt;gbzzzz&gt; but was:&lt;null&gt;`.
  - `anExistingRegionOverrideIsReplacedByGreatBritain` fails with `expected:&lt;[gb]zzzz&gt; but was:&lt;[de]zzzz&gt;`.
- **Device build:** `assembleAndroidDeviceTest` succeeded (22 s). The scratchpad path is `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\`.

## System locale
`ro.product.locale` is `en-US`, `persist.sys.locale` is empty, and `settings get system system_locales` is null. The emulator date is Sun 6 Dec 2026.

## Blockers and notes
- None blocked the run.
- **Test APK:** it is still installed on emulator-5556. I did not uninstall it, since the green runs follow.
- **Unverified for en-US:** because the en-US tests stop at the Monday check, their input-text, Save and reopen steps are untested in RED. They are exercised only by the en-GB passes, so a green run is needed to confirm them for en-US.
- **Host assumption:** the host `WeekFields` and pattern tests still pass with `rg=gbzzzz` on the host JDK, so I left them as they are.
