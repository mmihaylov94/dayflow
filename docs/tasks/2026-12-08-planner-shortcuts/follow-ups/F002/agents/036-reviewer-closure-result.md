**F002 closure check after repair round 1 (fingerprint 897da6e9…)**

All eight findings are closed except Minor 4, which waits on your gesture-Back walk. I found one new Minor and two doc Nits. I ran nothing. I relied on the reported results (44/44 on API 36 and API 26, the other gesture classes green, host 1823/0, and the mutation run failing 30 of 44) and read the code and tests directly.

**Closure per finding**

| # | Finding | Verdict | Evidence |
|---|---|---|---|
| 1 | Recovery swipe and handle controls used Compose injection | Closed | Every recovery swipe now uses real input through `oneFingerSwipe` (`PickerWindowGuardAcceptanceTest.kt:280-287`, called at 330 and 464). The tint is checked during finger 0's continued move (309-314, 442-447). Real-input handle drag and tap controls are at 588-633. |
| 2 | Picker windows cancelled more than the stated rule | Closed | `dispatchTouchEvent` now cancels on any `ACTION_POINTER_DOWN` (`WindowGestureGuard.android.kt:58-73`). `isTracking`, the refused-start flag and the after-delivery check are gone. `begin` and `beginShortcut` are back to F001's code (`PlannerGestures.kt:332-336`, `470-477`), so the main window behaves as before. The rule is pinned by the two `rule_` tests (528-532) and the row-tap control (636-644). |
| 3 | Date dialog closed when a resting backdrop finger lifted last | Closed | The synthesised cancel reaches Compose's dialog `onTouchEvent`, which clears its pending outside press (`uisrc\...\AndroidDialog.android.kt:873` and `:879`). The final up is swallowed, so nothing dismisses. `finger0LiftsFirst` fails with the hook disabled. `finger1LiftsFirst` cannot fail either way, because the platform dialog never dismisses on that release order; that limit is inherent and was disclosed. |
| 4 | Gesture Back only tested through the key event | Open | Your manual check in the after walk. |
| 5 | "Top inset" test landed on the backdrop | Closed | Renamed to `TOP_EDGE`, and the matrix KDoc (lines 87-90) says it is a backdrop case. |
| 6 | Vacuous before-claim tint check | Closed | It now runs only after a claim (line 307). |
| 7 | Stale KDoc | Closed | `PlannerGestures.kt:121-125` and `279-294`, and `WindowGestureGuard.android.kt:15-16`, match the code. |
| 8 | Swallowing not tracked per device | Closed | Commented at `WindowGestureGuard.android.kt:54-55`. |

**New Minor: a second finger during a one-finger sheet drag can now close the picker**
- **What happens:** with one finger dragging the sheet down more than 56 dp, by its handle or by dragging the content downwards, a second finger triggers the synthesised `ACTION_CANCEL`. The sheet's drag then ends with zero velocity and settles by distance alone, so the sheet hides and the picker closes.
- **Evidence, in order:**
  - Foundation turns a cancelled drag into a stop with zero velocity (`processDragCancel` calls `onDragStopped(DragStopped(Velocity.Zero, …))`). I read this in another session's foundation copy (`C:\Users\mmiha\AppData\Local\Temp\claude\s\576541041611\scratchpad\src\f\commonMain\androidx\compose\foundation\gestures\Draggable.kt:642-647`), which may not be the exact version this build uses.
  - The settle threshold is `PositionalThreshold = 56.dp` (`m3all\...\SheetDefaults.kt:557`).
  - Material3's sheet fling calls `onDismissRequest()` when the sheet is no longer visible afterwards (`m3all\...\BottomSheet.kt:250-256`).
- **Before F002:** the sheet's drag ignored the second pointer, so the user stayed in control.
- **Why it matters:** this contradicts "the picker stays open … and nothing steps, taps or dismisses" in `docs\V1_SPEC.md:332` (AC-TF63) and `docs\DECISIONS.md:82` (D-74). No test covers it.
- **Fix:** document the exception in AC-TF63 and D-74: a second finger ends a sheet drag in progress, which settles to the nearest state and closes if dragged past the threshold. Confirm it once on a device. Changing the code would bring back state the round just removed, so I don't recommend it.

**Docs against the code**
- `docs\ARCHITECTURE.md:94`, D-74 (`DECISIONS.md:82`), P-34 (35) and (36) (`DECISIONS.md:113`), and the F002 note in `CLAUDE.md` are accurate, apart from the "dismisses" exception above.
- **Nit:** `docs\V1_SPEC.md:332` lists the picker month area, the chooser week row and the whole date calendar under "Consequence in the main window". Those surfaces live in picker windows, where the stricter rule applies, so they belong with the picker sentence.
- **Nit:** `docs\DESIGN.md:173` says a second finger in a picker "cancels the whole gesture the same way", right after a sentence about swipes. Adding "with or without a swipe" would match AC-TF63 and D-74.

**Accessibility, for the outstanding spoken TalkBack check (not a finding):** TalkBack sends its normal two-finger scroll to the app as a single pointer, so it still works. Two-finger gestures that TalkBack passes through with both pointers are now cancelled in pickers, which matches the documented rule. Please include a two-finger scroll of the picker content in that check.

Relevant files:
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\planner\WindowGestureGuard.android.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WindowGestureGuard.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerGestures.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\PickerWindowGuardAcceptanceTest.kt`
- `c:\Users\mmiha\Programming\Dayflow\docs\V1_SPEC.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\DECISIONS.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\DESIGN.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\ARCHITECTURE.md`
