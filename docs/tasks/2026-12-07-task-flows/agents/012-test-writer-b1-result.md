All four checks pass, and no product defects turned up. Nothing is committed or pushed, and I touched no production code, `task/`, `data/` or `FakeTaskOperations.kt`.

## Check results
All commands ran from `C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile`.

| Command | Exit | Result |
|---|---|---|
| `./gradlew.bat :composeApp:testAndroidHostTest` | 0 | 1463 tests, 0 failures. `WeeklyPlannerWeekPickerTest` 26, `AndroidWeekRangeFormatTest` 15, `WeeklyPlannerNavigationTest` 16. |
| `./gradlew.bat :composeApp:checkSharedSources --rerun` | 0 | Passed. |
| `./gradlew.bat :composeApp:assembleAndroidDeviceTest` | 0 | Passed, run after the last edit. |
| `./gradlew.bat :composeApp:connectedAndroidDeviceTest "-Pandroid.testInstrumentationRunnerArguments.class=app.dayflow.acceptance.<Class>"` with `ANDROID_SERIAL=emulator-5554` | 0 for each of the four runs | See the per-class results below. |

Per-class results on the Pixel 8 emulator (the Gradle log reports it as Pixel_8(AVD) - 16):
- `WeekPickerSemanticsAcceptanceTest`: 9 of 9 passed.
- `ProfileSemanticsAcceptanceTest`: 6 of 6 passed.
- `HeaderSemanticsAcceptanceTest` (B1's): 4 of 4 passed.
- `NavigationSemanticsAcceptanceTest` (B1's): 5 of 5 passed.

A comma-separated class list ran only the first class, so I ran the four classes one at a time. The first attempt at the picker tests had two failures that were test-design problems, not product defects:
- **Arrow height:** the month arrows report a 40 dp node, so I now assert the touch target (at least 48 dp) with a new helper.
- **Fit test:** my first density override did not reach the bottom sheet, so I replaced it with a forced activity display (below).

## New and changed tests (under `apps/mobile/composeApp/src/`)
- **`commonTest/.../planner/WeeklyPlannerWeekPickerTest.kt`** (+14 tests, AC 1):
  - **Grid:** rows run Monday to Sunday and the edge rows reach into the neighbouring months. A month starting on a Monday (February 2027) has no leading row. ISO week numbers are checked against an independent calculation for 2015–2035.
  - **Opening:** the picker opens on a viewed week in a month other than the current one.
  - **Month arrows:** they go back across the year boundary (January 2027 to December 2025 and back).
  - **Show week:** it navigates to the selected week even when the grid shows a month that does not contain it. Next week from W53 then Show week lands on W1 and is observed in storage. This week returns from a far week. Reopening after Cancel or Show week starts from the viewed week.
  - **Guards:** picker actions with no picker open change nothing. A second open keeps the selection. A midnight date change holds the view while the picker is open, and the view follows once it is closed.
- **`commonTest/.../planner/WeeklyPlannerNavigationTest.kt`** (+5 tests, AC 2):
  - The picker-chosen week survives Inbox → Weekly → Profile → Lists → History → Review and every Back, with no other week observed on the way, and the picker still opens on it afterwards.
  - The picker closes on tab or page changes and does not reopen on return. Back with the picker open only closes it.
  - Opening Profile changes only the destination and the tab, and the set of destinations is closed, so the disabled rows have nothing to reach.
  - The "Dayflow user" fallback and the six Profile labels are checked, and each label is distinct.
- **`androidHostTest/.../planner/AndroidWeekRangeFormatTest.kt`** (+8 tests, AC 4):
  - **Same-month ranges:** a week starting on the 1st (Jun 1–7), and one ending on the last day (Jan 25–31).
  - **Cross-month ranges:** Monday the 31st (Aug 31 – Sep 6) and Sunday the 1st (Oct 26 – Nov 1); the leap-day week Feb 28 – Mar 5, 2028.
  - **Year boundary and spoken forms:** the spoken year-boundary forms in en-US and en-GB, and the 2025/26 boundary.
  - **`monthTitle`:** all 12 months in en-US and en-GB. The locale order is checked in hu (`2026. december`), de and ja (`2026年12月`). Two formatters in different locales stay independent, and the month title does not move with the default time zone.
- **`androidDeviceTest/.../acceptance/WeekPickerSemanticsAcceptanceTest.kt`** (new, 9 tests, AC 3):
  - Each row is one selectable button with no day children, named "Week n, spoken range". The row count equals the grid.
  - Only the viewed week is selected, and the selected-week line speaks it.
  - Tapping a row moves the selection but not the week. The month arrows browse and a next-month edge row is selectable. Show week from another month's grid navigates.
  - Arrows, This week, Next week, Cancel and Show week have labels, are enabled, and are at least 48 dp high. Cancel and system Back keep the week.
  - At 360 dp and 200% font scale, every target is whole and inside the window, and each row is one line high.
- **`androidDeviceTest/.../acceptance/ProfileSemanticsAcceptanceTest.kt`** (new, 6 tests, AC 3):
  - "Dayflow user" is shown. Lists, Completion history and Review are enabled buttons with a click action.
  - Categories, Profile settings and Log out are buttons that are disabled and have no click action. All rows are at least 48 dp high.
  - The rows are in order with Log out last. At 360 dp and 200% every row is reachable and whole.
- **Harness changes in `AcceptanceHostActivity.kt` and `AcceptanceSupport.kt`:**
  - The harness had no font-scale support, so I added a `@ForcedDisplay(widthDp, fontScale)` annotation with `ForcedDisplayRule`, mirroring `ForcedLocale`. The rule must be declared with `order = 0`.
  - It overrides the activity's configuration density and font scale, so dialogs and sheets inherit it. Overriding `LocalDensity` instead does not reach the bottom sheet.
  - I also added `assertTouchTargetIsAtLeast`.
  - I checked the emulator screenshot of the forced 360 dp, 200% display. The sheet fits; the grid is tight but not clipped.

## Observations (not product defects)
- At 360 dp and 200%, "Show week" wraps to two lines and the Cancel button beside it stays one line, so the two buttons differ in height. This looks like a cosmetic polish point for owner review, and no test asserts on it.
- The month arrows' drawn nodes are 40 dp, and only the Material touch target reaches 48 dp. The arrow test checks the touch target.

## Gaps left on purpose
- **Disabled rows "in state":** `ProfileScreen` has no state or callbacks for those rows. I covered them by the closed destination set, the no-change-on-open test and the device semantics, because a unit test cannot prove an absence of behaviour more directly.
- **Real en-GB or en-US device locale:** the device tests use the emulator's locale and the platform formatter. Forcing en-GB there would only repeat the Robolectric host cases. `ForcedLocale` exists if you want it.
- **Spoken TalkBack:** not tested. That is a manual acceptance item, as in the project notes.
- **Date-dependent device tests:** they use the device clock, because `App` reads `Clock.System`. I could not pin W49–W53 or the year rollover on the device, so those rollover cases stay in the host tests.
