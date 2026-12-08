The stationary drag-handle tests are in, and `GestureGuardAcceptanceTest` passes on both devices with 46 of 46. They are meaningful: with the handle guard removed locally, all 6 handle tests fail. I found no product defect.

**New tests** in `GestureGuardAcceptanceTest.kt`. `GestureSupport.kt` is unchanged. The four stationary tests reuse the existing `pickerWithSecondPointer` and `chooserWithSecondPointer` helpers with `secondMovesDownDp = 0f`:
- `aStationarySecondPointerOnThePickerDragHandleAfterTheClaimCancelsTheMonthSwipe`
- `aStationarySecondPointerOnThePickerDragHandleBeforeTheClaimCancelsTheMonthSwipe`
- `aStationarySecondPointerOnTheChooserDragHandleAfterTheClaimCancelsTheWeekRowSwipe`
- `aStationarySecondPointerOnTheChooserDragHandleBeforeTheClaimCancelsTheWeekRowSwipe`

**Sequence** (the "before" variants put finger 2 down before the claim):
1. Finger 1 goes down on the month area or week row, and a 30 dp move claims the swipe.
2. Finger 2 goes down on the drag handle centre and does not move.
3. Finger 1 moves on to its end point and lifts, then finger 2 lifts.

**Assertions:**
- The tint is cleared when finger 2 arrives, and again after release.
- The sheet is still shown, and its bounds are unchanged.
- The month, selected week or chosen week is unchanged, and nothing was moved.
- The next one-finger swipe steps exactly once.

I also made one small change to the existing picker and chooser helpers: they now check that the sheet is still shown before reading its bounds. A dismissed sheet therefore reports "dismissed" instead of a missing-node error. No assertion was weakened. I did not re-run the failure path after that change.

**Results.** Commands as in the earlier rounds: `./gradlew.bat :composeApp:assembleAndroidDeviceTest`, `adb -s <serial> install -r -t …/composeApp-androidTest.apk`, then `am instrument -w -r -e class app.dayflow.acceptance.GestureGuardAcceptanceTest …`. I only installed the test APK and cleared nothing.

| Device | `GestureGuardAcceptanceTest` |
|---|---|
| `emulator-5554` (API 36) | 46 of 46 pass |
| `emulator-5556` (API 26) | 46 of 46 pass |

**Mutation check.**
- **What I did:** I backed up `WeekPickerDialog.kt` and `WeekChooserSheet.kt`. In both I replaced `dragHandle = { GuardedDragHandle(gestureGuard) }` with the plain `BottomSheetDefaults.DragHandle()`, rebuilt, and ran the four stationary tests plus the two 80 dp handle tests on `emulator-5554`.
- **Result:** all 6 failed.
  - The two 80 dp tests failed with: tint not cleared, month or chosen week changed, and the follow-up swipe did not step.
  - The four stationary tests failed because the sheet was dismissed by the handle's own click. The error was a missing-node exception on `pickerMonthArea` or `chooserWeekArea`, thrown while reading the sheet bounds.
- **Restore:** I copied the backups back byte for byte. MD5 of `WeekPickerDialog.kt`, `WeekChooserSheet.kt` and `PlannerGestures.kt` after the restore matched the values taken just before the mutation. The final build and both device runs used the restored files.
- **Limit:** `git diff` could not be used. These files already carry uncommitted changes, including the implementer's comment edits, so the hash comparison is the confirmation. The files were not edited by anyone else during the mutation window, as far as the hashes show.

Changed file: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\GestureGuardAcceptanceTest.kt`.

(Follow-up note from the same agent: "Those three notifications were the leftover wait commands finishing. They add nothing new. My report above stands: `GestureGuardAcceptanceTest` passes 46 of 46 on `emulator-5554` (API 36) and `emulator-5556` (API 26), and I found no product defect. I have made no edits since that report.")
