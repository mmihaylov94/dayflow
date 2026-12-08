F001 independent review: two gesture findings on PR #25 (74f6fea), now fixed in the uncommitted working tree. Content fingerprint: 4f59aad9…, in `follow-ups/F001/evidence/003-review-manifest.json`. This is a new set of findings; your earlier review of the parent is closed.

**Read these first**, in `docs/tasks/2026-12-08-planner-shortcuts/follow-ups/F001/`:
- `prompt.md`: the user's request;
- `plan.md`: acceptance and design direction;
- `evidence/001-reproduction.md` and `evidence/002-before-after.md`;
- `agents/017` to `019`: the test writer's red and green results and the implementer's report.

The prototype reference is `docs/task-flow-prototype.html`, lines 858–920.

**The diff** (`git diff -- apps` plus the new file):
- `commonMain/.../planner/PlannerGestures.kt`: the G1 edge-zone inert drag, plus the G2 `ShortcutGestureGuard`, `LocalShortcutGestureGuard`, `Modifier.shortcutGestureGuard` and the detector cancellation;
- `App.kt`, `WeekPickerDialog.kt`, `WeekChooserSheet.kt`, `DateCalendar.kt`: where the guard is installed;
- `androidDeviceTest/.../acceptance/GestureGuardAcceptanceTest.kt` (new) and `GestureSupport.kt`.

**Check**
1. **Each finding's acceptance in `plan.md`.**
   - G1: an edge-zone drag cancels the child tap, with no cue, step or toggle; stationary taps still work; system Back is unaffected.
   - G2: a second pointer before or after the claim, anywhere in the window, cancels the shortcut and clears the cue at once. The rest of the gesture is inert until all fingers lift, so neither finger taps. The next one-finger gesture works.
2. **Regressions in single-finger behaviour:**
   - thresholds, the axis rule, child-owned drags, `blocksPeriodSwipe`;
   - task-row swipes and list scrolling;
   - the tint, and cancel handling;
   - the date dialog's disabled edge zone;
   - whether the guard can get stuck (state left armed or cancelled), for example after a cancelled pointer, recomposition, a dialog closing mid-gesture, or a detector disposed mid-gesture;
   - whether two-finger use away from shortcut surfaces is unaffected;
   - accessibility semantics.
3. **Correctness of the guard's pointer bookkeeping**, in the Initial pass versus detectors in the Main pass, and with the guard in every window that hosts a surface. Check the implementer's claim that `MoveChooser` and the Lists schedule sheet go through `WeekChooserSheet`.
4. **Test quality.** Do the tests pin the reproduced sequences, and are any assertions weak? Check the `exists` → `textExists` correction in agents/019.
5. **Whether the stated limitations are accurate:** the scrims, and two-finger taps starting on the Weekly panel being cancelled.

**Checks already run** (do not re-run): host tests 1823/0 and `checkSharedSources` (agents/018); API 36, all 16 classes, 171 tests, 0 failures; API 26, GestureGuard 22, PlannerShortcuts 51, DateCalendar 31 (agents/019). The manual before and after sequences are in `evidence/002-before-after.md`. The configured full build has not yet run on this snapshot; the coordinator runs it after review.

**Report** prioritized findings (blocker, major, minor or nit) with file:line evidence and a concrete failure scenario for each, and a verdict on G1 and on G2. This is read-only.
