Read-only draft for D054. I edited nothing. The old strings are the current text of each file. Each file below gets exact old/new blocks.

**Wording choices to confirm**
- There is one `PENDING: evidence/019` placeholder, in IMPLEMENTATION_PLAN.
- No CI result is claimed.
- No date is given for the prompt 003 device runs, because the brief gives none.

## docs/DECISIONS.md (P-21 row)

1. Item (4).
old: `implemented by giving the picker the device locale with the Unicode keyword `fw=mon`; names, headline and entry format stay the device locale's`
new: `implemented by giving the picker the device locale with the Unicode keywords `fw=mon` and `rg=gbzzzz` on every API level, for the picker locale only (API 33 and later honour `fw`; API 26–32 ignore `fw` and read week data by region, but honour `rg`); names, headline, digits, calendar system and entry format stay the device locale's`

2. Reason column.
old: `**Known limit (K-6):** Monday-first is verified only on Android 16 (emulator-5554, API 36); `fw=mon` on API 26–33 is not device-verified, and there is no custom calendar fallback. The second scroll`
new: `**K-6 resolved (prompt 003):** the first version used only `fw=mon`, which API 26–32 ignore; the picker locale now also carries `rg=gbzzzz`, and Monday-first was measured on API 26, 32 and 36, with date patterns, names, header, digits and chronology unchanged across 8 locales. The device test `MondayFirstDatePickerAcceptanceTest` (deadline and repeat-start under en-US and en-GB) was red on API 32 before the fix and green on API 26, 32 and 36 after it. API 27–31 are expected to behave the same and were not run. There is no custom calendar. The second scroll`

## docs/DESIGN.md

1. Status (line 7).
old: `Monday-first is verified only on Android 16 (emulator-5554, API 36); API 26–33 is not device-verified.`
new: `Monday-first was later made to work on API 26–32 as well (prompt 003) and was measured on API 26, 32 and 36; API 27–31 are expected to behave the same and were not run.`

2. Check 5 (line 87).
old: `Not run on the device: the second "Show fewer" scroll when the section does not fit (200% text) and API 26–33.`
new: `For prompt 003, the Monday-first calendar was also verified on API 26, 32 and 36 by the device test `MondayFirstDatePickerAcceptanceTest`. Not run on the device: the second "Show fewer" scroll when the section does not fit (200% text) and API 27–31.`

## docs/V1_SPEC.md

1. Status (line 82).
old: `Monday-first is verified only on Android 16 (emulator-5554); API 26–33 is not device-verified.`
new: `The Monday-first calendar works on Android 8.0 (API 26) and later: it was measured on API 26, 32 and 36, and the device test `MondayFirstDatePickerAcceptanceTest` passes on those three (API 27–31 not run).`

2. AC-32.
old: `| AC-32 | The date picker of the Due date row and the picker for a repeat's first date both start the calendar week on Monday.`
new: `| AC-32 | On Android 8.0 (API 26) and later, the date picker of the Due date row and the picker for a repeat's first date both start the calendar week on Monday.`

## docs/ARCHITECTURE.md

1. Status (line 3).
old: `with 635 host tests passing`
new: `with 636 host tests passing`

2. Picker-locale bullet (line 62).
old: `which adds the Unicode keyword `fw=mon` and returns `base` unchanged if the locale cannot be rebuilt.`
new: `which adds the Unicode keywords `fw=mon` and `rg=gbzzzz` (replacing any existing values) on every API level and returns `base` unchanged if the locale cannot be rebuilt. API 33 and later honour `fw`; API 26–32 `WeekFields` ignore `fw` and read week data by region but honour `rg`. `rg` changes only the week data. The host JDK also applies `rg` to date patterns and Android does not, so the format proof is the device test, not the host test.`
old: `Verified on Android 16 only; API 26–33 is not device-verified.`
new: `Measured on API 26, 32 and 36 and covered by the device test `MondayFirstDatePickerAcceptanceTest`; API 27–31 are expected to behave the same and were not run.`

## docs/IMPLEMENTATION_PLAN.md

1. After the "Verified (prompt 002, emulator, 2026-12-06)" bullet, add:
`- **Prompt 003 round (implemented and verified on devices).** The Monday-first picker locale now carries `fw=mon` and `rg=gbzzzz` on every API level, which fixes API 26–32 (they ignore `fw`). Measured on API 26, 32 and 36 (task audit `evidence/p003/014` and `016`): Monday first, with patterns, names, header, digits and chronology unchanged across 8 locales. The device regression `MondayFirstDatePickerAcceptanceTest` (4 tests: deadline and repeat-start under en-US and en-GB) was red on API 32 before the fix and green on API 26 (after one first-run timeout and two clean reruns), API 32 and API 36. Host: 636 tests across 41 suites. The host JDK applies `rg` to date patterns where Android does not (Q-6), so the date-format proof is the device test. The test is run manually and is not run by CI. Manual emulator acceptance on API 32: PENDING: evidence/019.`

2. "Not verified" bullet.
old: `and Monday-first on API 26–33.`
new: `and Monday-first on API 27–31 (expected to match API 26 and 32, not run).`

## README.md

1. Host-test count (line 91).
old: `(635 host tests across 41 suites, 0 failures, 0 skipped; lint 0 errors with the two expected warnings, OldTargetApi and MissingApplicationIcon; verified on the prompt 002 snapshot of milestone v1.1, together with `assembleAndroidDeviceTest`).`
new: `(636 host tests across 41 suites, 0 failures, 0 skipped; lint 0 errors with the two expected warnings, OldTargetApi and MissingApplicationIcon; verified on the prompt 003 snapshot of milestone v1.1, together with `assembleAndroidDeviceTest`).`

2. Device-test list (line 177).
old: ``HeaderSemanticsAcceptanceTest` (the compact header's semantics) and `HarnessSmokeTest`.`
new: `` `HeaderSemanticsAcceptanceTest` (the compact header's semantics), `MondayFirstDatePickerAcceptanceTest` (the date picker's calendar starts on Monday in both flows under en-US and en-GB) and `HarnessSmokeTest`.``

3. Verified line (180).
old: `` `HeaderSemanticsAcceptanceTest` also passed (3 of 3) on the same emulator on 2026-12-05.``
new: `` `HeaderSemanticsAcceptanceTest` also passed (3 of 3) on the same emulator on 2026-12-05. `MondayFirstDatePickerAcceptanceTest` (4 tests) passed on API 26, 32 and 36 in the prompt 003 round; CI does not run it.``

**Not changed:** PRODUCT_SPEC and ROADMAP do not mention the picker locale or API levels.

## What I could not confirm
- **0 failures, 0 skipped and lint:** your facts give 636 tests across 41 suites only. I kept "0 failures, 0 skipped" and the lint line in the README from the previous count. Please confirm both for the prompt 003 snapshot, or remove them.
- **Snapshot name:** I called it "the prompt 003 snapshot". Replace it if the snapshots use other names.
- **Dates:** I gave none for the prompt 003 runs.
- **Evidence files:** I did not open `evidence/p003/014`, `016` or `019`. The measurements and test results come from your brief and the code comments in `CalendarLocale.android.kt`.
- **"One first-run timeout, then two clean reruns":** I kept this as stated for API 26.
- **README test list:** `MondayFirstDatePickerAcceptanceTest.kt` exists in the tree, but I did not read it to confirm its four tests and flows. The description comes from your brief.
