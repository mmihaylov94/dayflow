**Outcome: no blockers, one major finding, four minor.** The `rg=gbzzzz` route meets every clause of prompt 003 on API 32 and 36, and the probe backs it up. The open problems are a claim about API 26–31 that nothing has verified, and a few weak spots in the regression test.

## Findings

**1. Major: API 26–31 are claimed but not verified (Done criteria, Risks)**
- **Evidence:**
  - The probe ran only on API 32 and API 36 (evidence/p003/014).
  - The investigator's bytecode reading of the ICU path (week data uses `rg` only when it is 6 characters ending in `ZZZZ`) is from API 32 only (agent 047).
  - Only android-32 and android-36/36.1 system images are installed under `C:\Users\mmiha\AppData\Local\Android\Sdk\system-images`.
  - Even so, the done criteria have V1_SPEC AC-32 say "API 26 and later". The Risks section also asserts that API 26–31 "follow the same `java.time` behaviour".
- **Consequence:** Android 8–9 ship much older ICU. I couldn't confirm when ICU started honouring `rg` for week data. If those versions ignore both `fw` and `rg`, en-US stays Sunday-first there, while the docs and PR say it's fixed. Prompt 003 names API 26–32 explicitly.
- **Correction:** pick one.
  - With the owner's approval, install an API 26 image (ideally 28 as well, since installing one counts as an environment change). Run the existing probe dex and the four device tests on it.
  - Or narrow the claim everywhere (AC-32, P-21(c), the PR) to "verified on API 32 and 36; API 26–31 expected to work through ICU `rg`, not verified", and list it as an unresolved risk in the PR.

**2. Minor: the Monday check covers only the weekday header (deadline step 3, repeat step 2)**
- **Evidence:** agent 047 shows the header order (`DatePicker.kt:1892-1902`) and the grid offset (`CalendarModelImpl.android.kt:201-207`) are computed separately. Both come from `firstDayOfWeek`. The prompt asks to verify "Monday is the first column".
- **Correction:** also assert that the Monday 7 Dec 2026 cell lines up horizontally with the "Monday" header, or that Tue 1 Dec sits in the second column.

**3. Minor: tapping the day "11" may not find the cell (deadline steps 4 and 7, repeat step 5)**
- **Evidence:**
  - In the Material3 versions I know, the day-number `Text` has its semantics cleared, and the cell exposes the full localized date as its text. Material's own tests match `hasText("27", substring = true) and hasClickAction()`.
  - This is not verified against CMP 1.13.0, because the library sources were unreadable.
- **Consequence:** an exact "11" matcher finds nothing. The en-GB control would then fail during the red run because of the test itself, which breaks the stated red expectation.
- **Correction:**
  - Match the cell by its localized full date plus a click action: "Friday, December 11, 2026" for en-US, "Friday 11 December 2026" for en-GB. That also checks how the date displays in each locale, which the probe didn't measure for this format (`yMMMMEEEEd`).
  - Have the test writer confirm the node tree on the device before the red run.

**4. Minor: the en-GB control only means something if the device isn't already en-GB (expected red result, manual acceptance)**
- **Evidence:** the plan's guard only checks the forced activity locale. The en-GB tests prove the hook reaches Material only because emulator-5556's system locale is en-US (agent 047), and the plan never states that.
- **Correction:**
  - Log or assert `Resources.getSystem().configuration.locales[0]` at test start, and record it with the red result.
  - Manual acceptance switches the system locale to en-GB. Restore en-US afterwards and record that it was restored.

**5. Minor (optional): "saves as 12/11/2026" is only checked before saving (step 7)**
- **Correction:** on reopen, switch to text input and assert `12/11/2026` or `11/12/2026`. This closes the prompt's "displays and saves as" clause after persistence, at almost no cost.

## Checked and found sound
- **The route change:** forcing the locale on the activity, rather than on `LocalConfiguration`, is correct. Compose dialogs provide `LocalConfiguration` again from their own view, and the dialog's context derives from the activity, so a base-context override reaches Material inside the dialog.
  - Resources from `createConfigurationContext` don't follow configuration changes, so these tests must not rotate. As planned, they don't.
- **Hook isolation:** the hook lives only in the test source set. The `@Volatile` static is set by the rule at `order = 0`, outside the compose rule, and cleared in `finally`. The guard assertion catches a run where the hook didn't apply.
- **`rg` side effects:** the probe covered 8 locales on both APIs. Pattern, names, header, `yMMMd`, digits and chronology were all unchanged. `minimalDaysInFirstWeek` is never displayed, and replacing a user's own `rg` affects only the picker locale. Keeping `fw` is harmless.
- **Red expectation:** correct for the unfixed code on API 32, assuming finding 3 doesn't trip the en-GB tests.
- **Overengineering:** none material. Four device tests across two flows and two locales is reasonable, and typing digits in the repeat flow avoids depending on the current month.

## Gaps
- **Not readable:** Material3 / CMP 1.13.0 sources, so these are unverified: day-cell semantics, the `WeekDays` content descriptions, and whether the input field's `EditableText` includes the slashes.
- **Not read:** `FakeTaskOperations` due-date seeding, `WeeklyPlannerRecurrenceTest` lines 406 and 426, `docs/CI.md`, and the README's device-test list.
- **Not established:** which ICU version first honours `rg` for week data.

## Next action
The coordinator decides finding 1: get approval to install an API 26 image and verify there, or narrow the API claim in AC-32, P-21(c) and the PR. The test writer folds findings 2–4 into step 1 before the red run.

**Files:**
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-deadlines-recurrence\agents\048-planner-result.md
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-deadlines-recurrence\evidence\p003\014-locale-probe.md
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\planner\CalendarLocale.android.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\AcceptanceHostActivity.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\AcceptanceSupport.kt
