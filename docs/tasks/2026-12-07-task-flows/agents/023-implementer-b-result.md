F1, N1 and N2 are fixed and committed as `f8d2a57` on `feat/2026-12-07-task-flows`, not pushed. Host tests, the shared-source check and `HeaderSemanticsAcceptanceTest` on emulator-5554 all pass. I did not do the visual check at 360 dp with 200% text.

## What changed
- **F1 (range breaking inside the year):** in the display form only, a zero-width space (U+200B) now goes straight after the dash when no breakable space follows it. In practice that means same-month ranges. Cross-month ranges already break at the space after the dash and are unchanged. `format()`, the spoken form and the text helpers never get the character. Snackbars and messages use `format()`, so they don't either.
- **N1 (header said "choose week" twice):** the accessible name stays "{spoken range}[, caption], choose week". The click action no longer has a label, so "choose week" is spoken once.
  - The cause of the double click: the semantics block came after `clickable`, so `clickable`'s own labelled click was merged in as well.
  - Compose applies semantics from the innermost modifier outwards, and a clearing block discards anything inside it. I checked this in the Compose UI 1.13.0 sources.
  - So I moved the semantics block before `clickable`. Its click replaces `clickable`'s, and `clickable` still handles touch.
- **N2 (picker rows declared the click twice):** same fix. The semantics block now comes before `selectable`, leaving one click declaration. The role (Button), selected state and row name are unchanged (AC-TF7).

## Changed files
In `C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/`:
- `commonMain/kotlin/app/dayflow/planner/WeekRangeText.kt`: the zero-width break in the display form (F1).
- `commonMain/kotlin/app/dayflow/planner/WeeklyPlannerScreen.kt`: the header range only (N1).
- `commonMain/kotlin/app/dayflow/planner/WeekPickerDialog.kt`: the week row only (N2).
- `commonTest/kotlin/app/dayflow/planner/WeekLabelsTest.kt`: display-form expectations, plus a new test that only the display form carries the zero-width space.
- `androidHostTest/kotlin/app/dayflow/planner/AndroidWeekRangeFormatTest.kt`, with two new tests:
  - `theDisplayFormsOnlyLineBreakOpportunityIsAfterTheDash`: the platform's own line breaker finds exactly one break, straight after the dash (and any space after it). It covers en-US and en-GB for a same-month, cross-month and cross-year week.
  - `onlyTheDisplayFormCarriesTheZeroWidthBreak`: the plain and spoken forms never contain it.
- `androidDeviceTest/kotlin/app/dayflow/acceptance/HeaderSemanticsAcceptanceTest.kt`: checks for one click action with no label, and that each header name says "choose week" exactly once.

I committed only these six files. The other uncommitted changes in the worktree (C's and others') are untouched and unstaged.

## Changed test expectations (old → new)
- **`WeekLabelsTest.theDisplayFormBreaksOnlyAfterTheDash`**, because same-month display text now has a break after the dash (F1). "^" stands for the zero-width space:
  - `"Dec_7–13,_2026"` → `"Dec_7–^13,_2026"`
  - `"7–13_Dec_2026"` → `"7–^13_Dec_2026"`
- **`WeekLabelsTest.theDisplayFormMatchesThePlainRange...`:** the display text equals the plain text once no-break spaces become regular spaces and zero-width spaces are removed (before, only the first step). It also now requires exactly one zero-width space, right after the dash, for same-month weeks, none for cross-month weeks, and none in the plain text.
- **`AndroidWeekRangeFormatTest.theDisplayFormWrapsOnlyAroundTheDash`:** same-month en-GB `7–13 Dec 2026` (no-break spaces) → the same with U+200B after the dash. I also added the en-US case, `Dec 7–` + U+200B + `13, 2026`.
- **`HeaderSemanticsAcceptanceTest`:** click label "Choose week" → no click label, because of N1. The accessible names are unchanged.

## Check results
| Check | Result |
|---|---|
| `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources` | Passed: 1612 tests, 0 failures, 0 skipped (`AndroidWeekRangeFormatTest` 17, `WeekLabelsTest` 10) |
| `HeaderSemanticsAcceptanceTest` on emulator-5554 (Pixel 8 AVD, Android 16), via `connectedAndroidDeviceTest` with `ANDROID_SERIAL` set | Passed: 4 of 4 |

- **Gradle runs:** before each run I checked for other Gradle runs in this worktree. Before the device run I waited for C's `compileAndroidMain` to finish.
- **What the results cover:** both runs used the working tree, which included C's uncommitted changes at the time. They describe the tree as it was then, not my commit alone.
- **Not run:** `WeekPickerSemanticsAcceptanceTest` was not run on a device after the row change. Its sources compile as part of the device-test build.

## Not done
- **The visual check at 360 dp with 200% text (disposition F1).** It needs the emulator's display size and font scale changed, and the current app installed, on a device others may be using. The host test only shows that the platform line breaker finds a single break after the dash; the next device walk should confirm it on screen.
