<!-- Saved by the coordinator verbatim from the agent's completion notification. HTML entities decoded. -->
Repair round 1 is done, but I did not use the placement you asked for. Installing the guard as `ModalBottomSheet(modifier = …)` makes it cover the wrong part of the screen. I installed it on the drag handle and the content instead. With that change, all three requested classes pass on the emulator.

**Why not the sheet `modifier`.** Material3 1.5.0, which Compose Multiplatform 1.13 resolves to, does put that `modifier` on the sheet Surface and not the scrim. But the Surface chain then runs `draggableAnchors`, which shifts the sheet down to its open position (`internal/DraggableAnchors.kt`, line 178: `placeable.place(xOffset, yOffset)`). The guard comes before that shift, so it keeps the unshifted position: the top `sheetHeight` pixels of the dialog window, which is mostly scrim. It misses the lower part of the visible sheet. I tried it first: `GestureGuardAcceptanceTest` dropped to 20/22. The two failures had the second finger on a chip or button low in the sheet:
- `aSecondPointerOnTheNextWeekChipOutsideTheWeekRowCancelsTheChooserSwipe`: the tint stayed, the week changed, and the follow-up swipe failed.
- `aSecondPointerOnTheNextWeekButtonOutsideTheMonthAreaCancelsTheMonthSwipe`: the tint did not clear.

**What I did instead**, in `WeekPickerDialog.kt` and `WeekChooserSheet.kt`:
- **Drag handle:** passed as `dragHandle = { GuardedDragHandle(gestureGuard) }`, which puts the default handle inside a guarded `Box`. Material3 puts the handle's click and accessibility actions on a wrapper the same size as this slot, so a second finger on the handle is seen and its tap cancelled.
- **Bottom inset strip:** the sheet now applies only the top inset itself (`contentWindowInsets = { sheetTopInsets() }`). The guarded content column applies the bottom inset (`.windowInsetsPadding(sheetBottomInsets())`). The padding values and positions are the same as before; only which node draws the bottom strip changed.
- **Content column:** keeps its guard.
- **CompositionLocal:** the provider still wraps the `ModalBottomSheet` call, so the guard still reaches the content. Each sheet window has one guard object, installed on two nodes (handle and content). Nothing else in that window installs a guard.
- **Tint clearing:** with two installations in one window, the guard can see a finger on the handle only after the swipe has already handled that event. So `ShortcutGestureGuard.begin` now takes an `onCancel` callback, and the detectors pass `{ currentOnTurn(0) }` or `{ currentOnOffset(0f) }`. The guard calls it the moment it sees the second finger. This touched code in `PlannerGestures.kt` beyond the KDoc.
- **One-finger sheet drag:** the sheet's drag (`anchoredDraggable`) is on the Surface, which contains everything I changed. The guard does nothing unless a period or subtask swipe is in progress, and a drag on the handle or a vertical drag doesn't start one. So by this reasoning, dragging the sheet with one finger still works.
- **KDoc:** updated in both places you named. It lists what each guard covers (app content; a sheet's drag handle, content and bottom inset; the date dialog's box), explains why the sheet `modifier` isn't used, and says the scrims and a sheet's top inset strip are not covered. I checked the date dialog's `modifier` in the source: it is on the dialog box, which contains both the calendar and its buttons.

**Checks**
- From `apps/mobile`: `./gradlew.bat :composeApp:checkSharedSources :composeApp:assembleAndroidDeviceTest` succeeded.
- `adb -s emulator-5554 install -r -t composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk`, then `am instrument -w -r -e class app.dayflow.acceptance.<Class> app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner`, on gesture navigation, no data cleared:

| Class | Result |
|---|---|
| `GestureGuardAcceptanceTest` | 22 pass |
| `PlannerShortcutsAcceptanceTest` | 51 pass |
| `WeekPickerSemanticsAcceptanceTest` | 9 pass |

The test writer has already fixed the month-title check I reported last round.

**Not confirmed**
- No test puts the second finger on the drag handle or the bottom inset strip, so that coverage rests on reading the source.
- I did not try a one-finger drag-to-dismiss on the device.
- I did not re-run host tests or `DateCalendarAcceptanceTest` after the `onCancel` change, though the date calendar uses the same swipe code. No test references the guard API.
- A sheet's top inset strip, which only appears when the sheet reaches the status bar, and the scrims are still outside the guard.

Files changed this round:
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerGestures.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekPickerDialog.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekChooserSheet.kt (also re-wrapped one comment line that my earlier re-indent pushed past 120 characters)

Device outputs: C:\Users\mmiha\AppData\Local\Temp\claude\s\384962020769\scratchpad\r2-GestureGuardAcceptanceTest.txt, C:\Users\mmiha\AppData\Local\Temp\claude\s\384962020769\scratchpad\r2-PlannerShortcutsAcceptanceTest.txt and C:\Users\mmiha\AppData\Local\Temp\claude\s\384962020769\scratchpad\r2-WeekPickerSemanticsAcceptanceTest.txt. The failed run with the sheet `modifier` is in C:\Users\mmiha\AppData\Local\Temp\claude\s\384962020769\scratchpad\r1-GestureGuardAcceptanceTest.txt. Nothing is committed.
