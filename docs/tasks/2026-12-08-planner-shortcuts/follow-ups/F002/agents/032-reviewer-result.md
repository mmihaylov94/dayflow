**F002 review: window gesture guard (fingerprint e1887a76…)**

I found no Blocker or Major issues. There are four Minor findings and four Nits. All 21 cells of the test matrix failed on 855b689, so they really test the fix; the green results on API 36 and 26 are still pending, so my verdicts are conditional on them. I ran nothing. I checked platform behaviour against the extracted sources in the scratchpad: Material3 1.5 in `m3all`, Compose UI in `uisrc`.

**What I confirmed**

- **Finding the window.**
  - The sheet's composition view sits directly inside `ModalBottomSheetDialogLayout`, which is a `DialogWindowProvider` (`m3all\androidMain\...\ModalBottomSheet.android.kt:280-281`).
  - The date dialog's view sits inside `DialogLayout`, also a `DialogWindowProvider` (`uisrc\...\AndroidDialog.android.kt:403-404`).
  - This is the documented Compose idiom, uses only the view hierarchy, and works the same on API 26 and 36.
  - The effect is keyed on `view` and `guard`, so recomposition never re-wraps. If `view` or density changes, Material3 builds a new dialog and window, so a new hook goes on the new window and the old one is restored.
- **Dispose and restore.**
  - Material3 dismisses the dialog before disposing its composition (`ModalBottomSheet.android.kt:262-265`), so the hook's restore runs on a dismissed window, which is harmless.
  - Neither `ComponentDialog`, Compose's dialog nor the activity wraps the dialog's callback. The activity's callback belongs to a different window.
  - If another wrapper sits on top at dispose time, the hook switches to pass-through and the chain stays intact.
- **Outside touches on the date dialog reach the hook.**
  - The dialog window is full width and only as tall as its content, and it is touch-modal (`AndroidDialog.android.kt:445-451`).
  - Compose's dialog detects outside taps in `onTouchEvent` (`AndroidDialog.android.kt:859-873`). That method only runs after the window callback has passed the event on, so the hook sees every outside touch first.
  - The red run, plus the control showing a one-finger tap on the backdrop point dismisses the dialog, back this up.
- **Synthesised `ACTION_CANCEL`.**
  - Compose cancels every node in the window without reading the pointers in the event, so the extra second-finger pointer in the copied event does no harm.
  - Each swipe detector receives a consumed up, which counts as cancelled, and its `finally` blocks clear the tint and end tracking.
  - The guard's per-node pressed sets empty out, which also resets `cancelled` and `refusedStart`.
  - `ModalBottomSheetDialogWrapper.onTouchEvent` and `DialogWrapper.onTouchEvent` do not dismiss on a cancel.
  - Recycling the copy is safe because Compose stores its own copy.
- **Event state machine.**
  - Swallowing ends on `ACTION_UP` or `ACTION_CANCEL`. A new `ACTION_DOWN` resets it and is delivered normally.
  - A finger landing again, or a third finger, while swallowing is dropped.
  - Both release orders are swallowed.
  - `refusedStart` lives for one delivered event: it is read right after delivery and also cleared once no finger is pressed.
- **Hover, TalkBack, mouse and stylus.**
  - Hover and other non-touch events arrive through `dispatchGenericMotionEvent`, which is passed straight through, so touch exploration is unaffected.
  - TalkBack's double-tap is either a click action or a single injected pointer. Its two-finger drag reaches the app as one pointer.
  - Mouse and stylus input is a single pointer, so it passes through.
- **Thread safety.** The window callback and Compose's pointer handling run on the main thread in one synchronous call stack, so no locking is needed.
- **`checkSharedSources`.** The common file and its KDoc contain no text matching the `android.`/`dalvik.` pattern (`build.gradle.kts:98`).

**Findings**

1. **Minor: the recovery swipe skips the window hook, and some acceptance points are untested on the real input path** (`PickerWindowGuardAcceptanceTest.kt:302-307` and `:436-440`).
   - **Evidence:** the "next one-finger swipe works" step uses Compose injection, which bypasses the window callback, as design 029 notes.
     - If `swallowing` got stuck on, real swipes would be dropped and these tests would still pass.
     - No test sends a one-finger swipe, handle drag or handle tap through the real window path. The handle controls in `GestureGuardAcceptanceTest` also use Compose injection.
     - Nothing checks that the tint stays clear while finger 0 keeps moving after the cancel.
   - **Fix:**
     - Do the recovery swipe with `WindowTouch` (down, move 150 dp, up).
     - Add `expect(noTint(picker))` after the 150 dp move at line 285 and line 418.
     - Add real-path controls: a one-finger handle drag moves the sheet, and a one-finger handle tap dismisses it.
2. **Minor: picker windows now cancel more than the stated rule and differ from the main window, with nothing documenting or testing it** (`WindowGestureGuard.android.kt:71-77`; `PlannerGestures.kt:349-351`, `:497-498`).
   - **Evidence:** if another finger is down anywhere in the window, any touch that starts on a swipe area cancels the whole window gesture. Two cases:
     - With a finger resting on the backdrop, the strip or the content, a tap on a week row, the month area or the chooser's arrows is swallowed. A real one-finger tap there counts as a pending swipe, so the check after delivery fires.
     - A refused start also cancels the resting finger's own tap, for example on the "Next week" chip.
   - In the main window the same taps still work (`GestureGuardAcceptanceTest.kt:845-878`).
   - This conflicts with the KDoc at `PlannerGestures.kt:124-125` ("does not start a swipe") and `:291` ("Other two-finger use is unaffected").
   - It is consistent with the owner's "ignore both fingers", but it should be a deliberate decision.
   - **Fix:** record the decision, update the KDoc and docs, and add one test that pins the behaviour.
3. **Minor: on the date dialog, a finger resting on the backdrop dismisses the dialog if it lifts last.**
   - **Evidence:** a first finger outside the box gives Android's view system no touch target. It then keeps every later pointer away from Compose, so the swipe finger is never seen: there is no tracking and no refused start, and the hook lets everything through. Nothing steps.
   - But the outside press is recorded as a pending outside tap. If the backdrop finger lifts last, its up dismisses the dialog (`AndroidDialog.android.kt:863-870`).
   - The sheets keep the picker open in the same sequence. The resting-finger tests (`PickerWindowGuardAcceptanceTest.kt:444-466`) cover only the sheets.
   - **Fix:** in picker windows, cancel and swallow on any `ACTION_POINTER_DOWN` (at least for the date dialog), or document the gap. Either way, add a date-dialog resting test.
4. **Minor: gesture Back is not checked through the real path.** The Back control uses `sendKeyDownUpSync` (line 491). By code reading, the system's gesture-Back cancel is passed through, but it remains manual only, as the test writer disclosed.
5. **Nit: the "top inset" test actually lands on the backdrop** (`PickerWindowGuardAcceptanceTest.kt:69`, `:261`, `:346`). The sheet does not reach the status bar, and the bar's own band is taken by System UI (028 limits, line 71). Rename the test or say so in the matrix KDoc.
6. **Nit: a vacuous check in the before-claim cells.** "Tint is still shown after finger 1 landed" (line 284) cannot fail before the claim. Finding 1's mid-move check would cover what matters.
7. **Nit: stale KDoc.**
   - `PlannerGestures.kt:289-290`: the tooltip note now only applies to Compose injection. With real input the second finger is never delivered.
   - `PlannerGestures.kt:291`: see finding 2.
   - `WindowGestureGuard.android.kt:15`: "only as tall as its box" should add that the window is full width.
8. **Nit: `swallowing` is not tracked per input device** (`WindowGestureGuard.android.kt:60-66`). On newer Android, touch and stylus streams can interleave, and the other device's `ACTION_DOWN` would end swallowing early. Compose already cancels on a device change, so the risk is low; document it.

**Verdict per acceptance point**

| Acceptance point | Verdict |
|---|---|
| Cancel at once and clear the cue (strip, top-inset area, backdrop, handle, content; before and after the claim) | Met by the code, pending green results. |
| Both fingers ignored until they lift | Met. |
| Either release order: picker stays open, same period and selection | Met for the matrix. Open for the date-dialog resting case (finding 3). |
| Next one-finger swipe works | Only shown through Compose injection (finding 1). |
| One-finger backdrop dismissal preserved | Met; the real-path controls pass. |
| Handle behaviour preserved | Met by code reading (one-finger events pass through untouched). No real-path test (finding 1). |
| Android Back preserved | Met for the key event; gesture Back is manual (finding 4). |
| Main window and F001 behaviour unchanged | Met by code: no hook, App is untouched, and `noteRefusedStart` has no reader there. Confirm with the pending `GestureGuardAcceptanceTest` re-run. |

Files reviewed:
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\planner\WindowGestureGuard.android.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WindowGestureGuard.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerGestures.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekPickerDialog.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekChooserSheet.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\DateCalendar.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\PickerWindowGuardAcceptanceTest.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\GestureSupport.kt`

I have not continued the earlier F001 closure task, because that report was already delivered above.
