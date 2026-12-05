The adapted and new tests are in, and the combined check is green, but the new device test has only been compiled and packaged, not run.

**Check:** `./gradlew :composeApp:checkSharedSources :composeApp:testAndroidHostTest :composeApp:assembleAndroidDeviceTest --console=plain --continue`, from `apps/mobile`. Exit 0, BUILD SUCCESSFUL in 55 s.
- **Host results:** 548 tests, 0 failed, 0 errors, 0 skipped. The previous run had 471.
- **Device test APK:** `assembleAndroidDeviceTest` ran and built the test APK (compile, then assemble).
- **Log:** `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d010-d.log`.
- **Earlier runs:**
  - `d010-a.log`: Kotlin's incremental compile threw an internal error.
  - `d010-b.log`: the retry compiled and passed.
  - `d010-c.log`: one compile error in my test (`zone` was inferred as `FixedOffsetTimeZone`).

## Test-side fixes
- I added `observedDueDates` and `failObserveDue` to `FakeTaskOperations`, so the ViewModel tests can see due-query subscriptions and make the due query fail.
- I fixed the `zone` type in `WeeklyPlannerGenerationTest`.

## Existing tests adapted
None broke. The new ViewModel API only adds defaulted parameters, and the retained old symbols still compile. The only changes were the obsolete-test deletions below, and `PlannerIcons.Today` joined the 24 dp icon check in `PlannerIconsTest`.

## Files added or changed (`composeApp/src/`)
**`commonTest/.../planner/`**

| File | Tests |
| --- | --- |
| `WeeklyPlannerGenerationTest.kt` (new) | 17 |
| `WeeklyPlannerDueOverviewTest.kt` (new) | 14 |
| `WeeklyPlannerRecurrenceTest.kt` (new) | 30 |
| `PlannerRowsDueTest.kt` (new) | 9 |
| `WeekHeaderLabelsTest.kt` (new) | 10 |
| `PlannerIconsTest.kt` | edited |
| `WeekLabelsTest.kt` | trimmed, now 7 |

**`commonTest/.../testing/FakeTaskOperations.kt`:** edited.

**`commonTest/.../theme/DayflowThemeTest.kt`:** trimmed, now 15.

**`androidDeviceTest/.../acceptance/HeaderSemanticsAcceptanceTest.kt`** (new, 3 tests): compiled and packaged only, not run.
- The current-week range has no click action, is a heading, and has no role, and tapping it changes nothing.
- Away from the current week, the range is a heading named "{range}, Return to current week". It has a click action, the Button role and the "Return to current week" click label. It is at least 48 dp high, and tapping it returns to the current week.
- The existing device tests needed no string changes, since they use `PlannerText` constants.

## What the ViewModel tests cover (from my design list)
- **F-3 and F-4**
  - Prepare runs after a recurring create or split, but not after a plain save, a stop or a failed save.
  - A failing or gated prepare still loads the week and the due list, and the next trigger prepares again.
  - Re-selecting the current week prepares again, and the horizon cap applies.
- **F-6 (midnight timer)**
  - It does not fire before 00:00 and fires at it with `backgroundScope` and virtual time.
  - It updates `today` and the overview, restarts for the following midnight, and records one extra prepare call.
  - Sunday midnight moves a view on the current week, and a browsed other week stays put.
  - The view follows only when no editor, delete dialog or category sheet is open.
  - A date check with an unchanged date only prepares. A time-zone change restarts the due query.
- **Overview:**
  - It shows at most 3 tasks plus "Show all N", and starts with Overdue collapsed.
  - Empty sections are hidden, and other weeks show no overview.
  - A task assigned to next week and due today is in the overview and in next week's category, but not in this week's counts.
  - Completing from the overview makes one storage call and updates both places.
  - It covers a failed due query and retry, a new day resetting the expansion flags, and the swipe toggle on an overview task.
- **Scope prompts and recorded scopes**
  - A stopped occurrence opens with Repeat None and saves with no question.
  - Content changes offer both scopes, and a repeat change offers only "This and following".
  - A week-only or whitespace-only edit asks nothing.
  - Dismissing the question keeps every edit, and a new task never asks.
  - Scoped deletes pass the chosen scope, a non-recurring task always records `THIS_OCCURRENCE`, and a delete retry keeps its scope.
- **Editor due date and repeat:**
  - Today and Tomorrow, due and week staying independent, and the picker cancel and confirm paths.
  - Repeat with no due date opens the picker, and cancelling leaves None.
  - Clear is ignored while a repeat is set, and due and repeat actions are ignored while saving.
- **"Saved to…" (F-8):**
  - An overview edit with no week change closes quietly and keeps the browsed week.
  - A move to another week offers "Saved to…".
  - A move into the browsed week reveals the task with no message.
  - A new task saved to another week offers "Saved to…".

## Pure tests
`dueOverviewRows` has its own file. `describeWeekHeader`, `describeRepeatRule`, `formatEditorDate` and the date-picker round trip are in `WeekHeaderLabelsTest`. The picker round trip covers 800 consecutive days plus leap day, year boundary and clock-change dates, and a pinned value of 1_796_947_200_000 for 2026-12-11.

## Obsolete tests and symbols
- **Tests deleted:**
  - `WeekLabelsTest` — `relativeLabelForCurrentAdjacentAndDistantWeeks` and `weekHeadingSpeaksTheRangeAndTheRelativeLabelWhenThereIsOne`.
  - `DayflowThemeTest` — `weekActionIs24Over32SemiBold`.
- **Symbols the implementer can now remove:** `describeWeekHeading`, `relativeWeekLabel`, `PlannerText.CURRENT_WEEK`, `NEXT_WEEK` and `LAST_WEEK` (no test references them), and `DayflowTextStyles.weekAction`.
- **Still referenced by tests:** `headerSecondary` is asserted in three places in `DayflowThemeTest`: the light palette value, the dark palette value and the contrast check against the header. I left them because removing the colour is a docs decision. If the implementer removes it, these three assertions must go with it.

## Product defects
None found. No test failed against the frozen product code, and I did not weaken any assertion.

## Limits and next action
- **Not run:** the device harness on a device, `build` with lint, and the AC-17 keyboard check.
- **Test-only difference:** the fake does not generate occurrences, so the "next trigger generates" claim is covered by the repository tests, not the ViewModel tests.
- **Next action:** the implementer removes the obsolete symbols, and the coordinator then runs the final verification wave with a manifest. J3 emulator acceptance runs `HeaderSemanticsAcceptanceTest` on emulator-5554, filtered by class (README warns against `connectedAndroidDeviceTest`).
