**Outcome:** I found no must-fix issue in the prompt 003 change (snapshot 018, `25cd3017…e517`). The source gate is closed, provided the API 32 manual acceptance you're running passes. I have three nits (two misleading or stale comments, one optional test-robustness fix) and some evidence gaps.

## What I checked

**The fix itself** (`c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\planner\CalendarLocale.android.kt:29-37`)
- It adds `rg=gbzzzz` next to `fw=mon` on every API level. Both keywords replace any existing value, the other locale parts are kept, and the ill-formed fallback is unchanged.
- It only affects the picker's `DatePickerState` locale. The headline and the app's own labels don't read it.
- The probe data (evidence/p003/014 and 016) supports it. On API 26, `fw` alone stays SUNDAY while `rg` gives MONDAY.
- The probe also shows nothing else changes across 8 locales: short pattern, Dec 11 rendering, names, header, `yMMMd`, digits and chronology are identical. That covers ar-EG Arabic-Indic digits, fa-IR, th-TH and an existing `rg=dezzzz`.
- `rg` also changes the minimal days in the first week, but the picker never shows week numbers.

**Do the tests prove prompt 003, and do they fail without the fix?** Yes.
- `MondayFirstDatePickerAcceptanceTest` covers both pickers in both locales. Each test checks:
  - Monday first, by the left-to-right order of the weekday headers plus a grid-offset check (Q-2);
  - day 11 selected, and the text entry showing `12/11/2026` (US) or `11/12/2026` (UK);
  - saved due date 2026-12-11 (and WEEKLY in the repeat flow);
  - on reopen, December 11 selected and the same entry text (Q-5).
- RED on API 32 (evidence/p003/015) failed both en-US tests on exactly the header order (`[Sunday, …, Saturday]`). The en-GB controls passed, as planned.
- The en-US entry assertion also catches the Q-6 risk: if a future Android applied `rg` to date patterns, the US entry would turn day-first and the test would fail.

**Isolation of the test hook**
- The hook lives only in the device-test source set.
- `ForcedLocaleRule` (order 0) sets the static tag before the compose rule launches the activity, and clears it in `finally`, even when a test fails.
- Each test asserts that the activity really runs in the forced locale.
- Forcing the activity's base context also reaches Material's dialog window, which is why the plan chose it over a `LocalConfiguration` override.
- D052's full harness run showed no side effects. Its 2 failures were the validation tests' own precondition (they need font scale 2.0).

**Q-6 (host test)**
- It removes no valid proof. The old host assertion checked the host JDK, which applies `rg` to date patterns where Android doesn't. It never proved anything about Android.
- What's lost is CI coverage: the format proof now exists only in device tests, which CI doesn't run. That risk is already recorded in Q-6.
- The replacement test still checks language and country retention, the keywords, the fallback and `WeekFields`.

## Findings

**1. Nit: two comments claim more API coverage than was measured.**
- **Where:**
  - `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt:775` says "on every supported API level".
  - `CalendarLocale.android.kt:22` says "API 33 and later honour `fw`".
- **Conflict:** Q-1 says "No claim beyond what was run", and Q-6 says `fw` was never measured on API 33–35. Only API 26, 32 and 36 were measured.
- **Smallest fix:**
  - TaskEditorScreen: "on API 26 and later (verified on API 26, 32 and 36)".
  - CalendarLocale: "API 36 honours `fw`; `rg` is kept on every level, so 33–35 do not depend on an unmeasured `fw`".

**2. Nit: the class comment in `MondayFirstLocaleTest` is stale.**
- **Where:** `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\planner\MondayFirstLocaleTest.kt:20-26`.
- **Problem:** it still describes only `fw`. It says "every date format stay the phone's" and that the "pattern checks" show this on the host, which is now the opposite of what the host JDK does with `rg`. It also points to K-6, which is resolved.
- **Smallest fix:** mention `rg`, and say the date-entry format is proven by `MondayFirstDatePickerAcceptanceTest` on the device, not on the host.

**3. Optional (test robustness): the API 26 first-run timeout doesn't need a product fix, but it left nothing to diagnose it with.**
- **What happened:** the failure (evidence/p003/017-green-emulator-5558.txt) was `awaitText(CHOOSE_DUE_DATE)` timing out at line 127. That is a navigation step on reopen, after "Pick date" is tapped.
- **Why it isn't a product defect:**
  - the same steps passed in the en-US deadline test in that same run;
  - two full reruns passed;
  - API 32 and 36 passed first time;
  - the assertions it skipped (reopened selection and entry text in en-GB) are proven by the reruns.
- **The gap:** no screenshot was kept and the API 26 logcat file is empty, so the cause is unproven.
- **Smallest fix:** in `openEditorAndPickDate`, call `waitForIdle()` and then `performScrollTo()` on "Pick date" before the click, and capture a screen when the dialog wait times out. If it recurs, give API 26 a longer timeout. Since CI doesn't run device tests, this only affects manual runs.

## Gate verdict (source)
There are no blocking findings in the reviewed scope. I'm closing the source gate for snapshot 018, provided the API 32 manual acceptance in the real system locales passes. Nits 1 and 2 are comment-only fixes; if they're applied they need no re-run of behaviour checks beyond a compile.

## Remaining evidence gaps
1. **Manual acceptance on API 32:** pending, with the real system locale set to en-US and then en-GB, plus screenshots. This also covers the gap between the test hook (activity locale) and a real system locale.
2. **Screenshots from the green device-test runs:** not kept (D052 uninstalled the test APKs without pulling them). The RED screenshots exist in `d050-shots`.
3. **API coverage:** API 27–31 and 33–35, and non-emulator ICU data, are not device-verified. Report them as limits; verified levels are 26, 32 and 36.
4. **CI:** the three required checks haven't run on the final PR head.
5. **Spoken TalkBack:** still deferred.
