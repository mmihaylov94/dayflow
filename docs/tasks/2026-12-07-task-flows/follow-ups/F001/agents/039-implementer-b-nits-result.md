R4 and R5 are fixed and committed as `b8121c5` on `wip/task-flows-a1`, not pushed. All three checks pass. I haven't run anything on a device or taken screenshots.

## R4
The `reminder` KDoc in `TaskDateFormat.kt` now gives the bg-BG example as "30.12.2026 г., 09:00", which is what the code produces.

## R5
`ChoicePillRow` now measures each option's longest word at the current font scale, the same way the weekday rows already do. If that word plus 8 dp padding on each side fits an equal-width pill, the options stay in one row. Otherwise they drop to fewer columns, down to one per row, still equal width. The selectable group, radio-style selectable pills and 48 dp touch targets are unchanged.

A label can still wrap between words inside its pill, so "Once per week" can take two lines in its pill without forcing a new row. A word is never broken. The one exception is a word wider than the full row, which nothing can prevent.

**Effect on the current one-row layouts:** the column decision uses the same limit at which a word would previously have wrapped inside its pill. So any option row that showed every word whole stays one row, which covers what the v22 screenshots show at 411 dp and at 360 dp / 200%. I confirmed this with host tests using estimated widths; it still needs checking on a device.

I didn't extend `RepeatPillsAcceptanceTest`, because it already checks that both option rows are single rows at the default font.

## Files
In `C:/Users/mmiha/Programming/dayflow-task-flows-a1/apps/mobile/composeApp/src/`:
- `commonMain/kotlin/app/dayflow/planner/TaskDateFormat.kt`: the KDoc fix.
- `commonMain/kotlin/app/dayflow/planner/RepeatPills.kt`: the measured `ChoicePillRow`, the new `choiceColumns(count, width, needed)` and an 8 dp padding constant.
- `commonTest/kotlin/app/dayflow/planner/ChoiceColumnsTest.kt` (new, 4 tests): one row at 411 and 360 dp, fewer columns down to one when a word doesn't fit, the schedule row decided by its longest word, and gaps counted only between pills.

## Checks (in `apps/mobile`)
| Check | Result |
|---|---|
| `./gradlew.bat :composeApp:testAndroidHostTest` | passed: 1688 tests, 0 failures, 0 skipped (`ChoiceColumnsTest` 4/4) |
| `./gradlew.bat :composeApp:checkSharedSources` | passed |
| `./gradlew.bat :composeApp:assembleAndroidDeviceTest` | passed |
