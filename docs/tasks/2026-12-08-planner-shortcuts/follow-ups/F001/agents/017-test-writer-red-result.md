<!-- Saved by the coordinator verbatim from the agent's completion notification. HTML entities decoded. -->
I wrote 22 red regression tests for G1 and G2, and 21 fail against the unchanged 74f6fea production code. The 22nd, a stationary tap on each Weekly arrow, passes as the control.

I edited only `GestureGuardAcceptanceTest.kt` (new, 22 tests) and `GestureSupport.kt` (new helpers `dragPointer` and `localOf`). I did not touch `PlannerShortcutsAcceptanceTest.kt`, `PlannerGesturesTest.kt` or any production code. `emulator-5554` is still on three-button navigation. I installed only the test APK and did not clear or uninstall the app.

## Commands, from `apps/mobile`
- `./gradlew.bat :composeApp:assembleAndroidDeviceTest`
- `adb -s emulator-5554 install -r -t composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk`
- `adb -s emulator-5554 shell am instrument -w -r -e class app.dayflow.acceptance.GestureGuardAcceptanceTest app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner`
- Result: 22 tests, 21 failures.

## Tests and the sequences they inject
Each test collects every violated expectation and fails once at the end, so one red run lists all symptoms.

**G1 (edge-zone drags)**
- Previous and Next week arrows: down 10 dp from the left or right window edge inside the arrow, move 24 dp inward, hold, then release. The test checks that no tint appears, the week is unchanged and no week is observed.
- Subtask row: down at 17.5 dp, which is inside both the row and the 18 dp zone, then 24 dp right and release. The test checks for no Check hint, no toggle and no stored tick.
- Control: a stationary tap on Previous, Next, Next steps one week each time.

**G2 (second pointer)**
Finger 0 goes down, optionally moves to claim the drag, finger 1 goes down, finger 0 moves on, finger 0 lifts, finger 1 lifts. A one-finger swipe afterwards must step or toggle exactly once.
- **Subtask row:** the last unfinished subtask, with the second finger inside the row or on another row, after or before the claim (4 tests). Asserted: the Check hint is gone when finger 1 arrives, nothing toggles, the parent stays open, and no tick is stored.
- **Weekly header:** the second finger on the date range button after the claim, on the range button before the claim, on the Previous arrow, and on the Inbox tab.
- **Weekly panel:** the first finger on the Work heading, with the second on the range button (before and after the claim), on another heading, and on a task row.
- **Week picker:** the first finger on the month area, with the second on a week row (before and after the claim) and on the "Next week" button outside the area.
- **Compact Inbox chooser:** the first finger on the week row, with the second on the Next arrow (before and after the claim) and on the "Next week" chip outside the row.

I did not add tests for the editor's week chooser sheet or the date calendar; the plan's minimum names only one chooser, and the compact one is covered.

## Red results mapped to reproduction steps
| Reproduction | Failing test | Assertion messages |
|---|---|---|
| R1.1 | `anEdgeDragStartingOnThePreviousWeekArrowDoesNotTapIt` | "the week is unchanged after releasing inside the Previous week arrow"; observed `[12-07, 11-30]` |
| R1.2 | `anEdgeDragStartingOnTheNextWeekArrowDoesNotTapIt` | the same for Next; observed `[12-07, 12-14]` |
| R1.6 | `anEdgeDragInsideASubtaskRowDoesNotToggleIt` | "Passport was toggled by the row's tap"; "a tick was stored: [(x1, true)]" |
| R2.A | `aSecondPointerElsewhereInTheWindowAfterTheClaimCancelsTheSubtaskSwipe` | "the offset returns to 0…" not met; "the last subtask was toggled"; "the other subtask was toggled by the second finger's tap"; ticks `[(x2, true), (x1, false)]` |
| R2.B | `aSecondPointerInsideTheRowAfterTheClaim…` | hint not cleared; last subtask toggled; parent completed |
| R2.C | `aSecondPointerInsideTheRowBeforeTheClaim…` | last subtask toggled; parent completed |
| R2.C variant | `aSecondPointerElsewhereInTheWindowBeforeTheClaim…` | toggled, plus the other row's tap |
| R2.P1 | `aSecondPointerOnTheRangeButtonAfterTheClaimCancelsTheHeaderSwipe` | tint not cleared; week changed; observed `[12-07, 12-14]` |
| R2.P1 variant | `…OnTheRangeButtonBeforeTheClaim…Header…` | week changed |
| R2.P1 variant | `aSecondPointerOnAWeekArrowAfterTheClaim…Header…` | tint not cleared; observed `[12-07, 12-14, 12-07]`, so the arrow tap also fired |
| R2.P2 | `aSecondPointerOnTheInboxTabAfterTheClaim…` | tint not cleared; week changed; "the Weekly tab is no longer selected (finger 2's tap switched screens)" |
| R2.P3 | `…OnTheRangeButtonBeforeTheClaim…Panel…` | "the week picker opened (finger 2's tap on the range button)"; week changed |
| R2.P3 variant | `…OnTheRangeButtonAfterTheClaim…Panel…` | the same, plus tint not cleared |
| R2.P4 | `aSecondPointerOnAnotherHeadingAfterTheClaim…Panel…` | tint not cleared; week changed `[12-07, 12-14]` |
| Panel variant | `aSecondPointerOnATaskRowAfterTheClaim…Panel…` | tint not cleared; week changed |
| R2.K1 | `aSecondPointerOnAWeekRowAfterTheClaim…Picker…` | tint not cleared; "the month is unchanged"; "the selected week is unchanged" |
| R2.K1 variants | `…OnAWeekRowBeforeTheClaim…`, `…OnTheNextWeekButtonOutsideTheMonthArea…` | the same; the before-claim one has no tint expectation |
| Chooser (no reproduction step) | `aSecondPointerOnTheWeekArrow…` (after and before the claim) and `…OnTheNextWeekChip…` | "the chosen week is unchanged"; tint not cleared where claimed |

The "one-finger swipe afterwards steps once" expectations fail in the picker, chooser and subtask tests, but only as a consequence of the earlier damage. They are meant to show whether the fixed code recovers.

## Unexpected results
- **Passes:** only the stationary-tap control (R1.4). Both edge-drag-on-arrow tests are red for the reproduced reason.
- **Differs from R2.P3:** in my panel run with the second finger on the range button before the claim, the week did change (`[12-07, 12-14]`) and the picker also opened. The reproduction saw no week change in that run. The reproduction doc left the cause of that run open. A plausible reading is that the injected first finger always lands on the heading, while the manual one may have touched a row first.
- **Header, second finger on the range button:** the picker did not open for the header cases (matches R2.P1) but did for the panel cases.

## Observability
- **Tint:** `SwipeHighlighted` is observable and was used for the arrow tint.
- **Subtask offset:** it has no semantics hook, so I read it through the unmerged "Check" hint text, which shows only while the offset is above 0. Nothing is missing.

## Limits of Compose injection
- A second pointer can only be injected inside the same window root. I could not test a pointer on a sheet's scrim or on the activity behind a dialog, which is the "root not reachable" gap the plan anticipates.
- To lift finger 1 I route `up(1)` through the first node, because the second node can disappear after a step (it relabels or closes).
- Three-button navigation means the system gesture inset is 0, so only the 18 dp zone is tested. Injected events also bypass the system's own Back-gesture handling, so "Back keeps working with gesture navigation" cannot be tested here; that stays the coordinator's manual step.
- Injected moves use a fixed 16 ms period, not real finger timing. The second finger's down and up are also close together, so they count as a quick tap.
