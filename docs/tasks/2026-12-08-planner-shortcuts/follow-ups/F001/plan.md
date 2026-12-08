# F001 plan

The requested delta is the two gesture findings on PR #25 at 74f6fea. Both are reproduced on the device; see [evidence/001-reproduction.md](evidence/001-reproduction.md). Scope stays within the parent's gesture rules (D-70 to D-72, AC-TF45 to AC-TF61), and the approved prototype remains the reference. No new planning or critique cycle is needed: this is bounded review feedback with no change to architecture or scope.

## Findings

### G1: an edge drag can activate a control

`periodSwipe` and `subtaskSwipe` return from the gesture when the down lands in the edge zone. A child clickable then receives the release of a drag that stayed inside it as a tap. This affects:
- the Weekly header arrows (R1.1, R1.2);
- the 5 px of a subtask row that lies inside the zone (R1.6).

### G2: a second pointer does not cancel a shortcut

- The detectors follow only the original pointer.
- They never see pointers that land outside their bounds.
- Nobody consumes the second finger, so its tap fires (R2.A to R2.K1).

The prototype ends any swipe on a document-level `pointerdown` and never starts one from a non-primary pointer.

## Acceptance

### G1

- A drag that starts in the edge zone never changes a period or toggles a subtask.
- Once that drag crosses touch slop, it cancels the tap of the control it started on, in both directions on the header (`consumeAnyDirection`) and horizontally elsewhere. It does this without drawing a cue or stepping.
- A stationary tap on each Weekly arrow still changes the week by one.
- System Back keeps working: no gesture-exclusion rects, and the app does not try to take the drag from the system. With gesture navigation the system still cancels the app's pointer.

### G2

On every period surface (Weekly header and panel, week picker, editor week chooser sheet, compact chooser, date calendar) and on the details subtask row, a second pointer that goes down anywhere in the same window, before or after the claim:
- cancels the shortcut: no step and no toggle;
- clears the direction cue or subtask offset at once;
- makes the rest of that gesture inert until every pointer has lifted: neither finger's release triggers a tap, scrolling or a new shortcut.

The next one-finger swipe or tap after all fingers lift works normally. Two-finger use that does not start on a shortcut surface is not changed.

### Shared

- The existing behaviour is unchanged: thresholds, the axis rule, child-owned drags, `blocksPeriodSwipe`, task-row swipes, cancel and arrow tint, and the edge zone being off for the date dialog.
- `checkSharedSources` passes; there is no `android.*` in commonMain.

## Design direction

The implementer may refine this, but must record any deviation.

### G1

On an edge-zone down, do not return. Run the same slop wait as a normal claim (`awaitHorizontalClaim`, with `consumeVertical = consumeAnyDirection`). Then consume every change until release (as `blocksPeriodSwipe` does), and never call `onTurn`, `onOffset`, `onStep` or `onToggle`.

### G2

**Guard state and placement**
- Add a small multi-touch guard to `PlannerGestures.kt`. It holds the state "a shortcut gesture is in progress" and "this gesture is cancelled".
- Install it with a modifier in `PointerEventPass.Initial` at the root of each window that hosts a shortcut surface, and provide it through a CompositionLocal:
  - the App content root;
  - the week picker sheet (`WeekPickerDialog`);
  - the `WeekChooserSheet`;
  - the date calendar dialog (`DueDatePickerDialog`).

**Detector behaviour**
- Each detector marks the gesture as in progress on an accepted down, including the edge-zone inert path, and clears the mark at its end.
- When the root sees an additional pressed pointer while a shortcut gesture is in progress, it marks the gesture cancelled. From then until all pointers are up, it consumes every change in the Initial pass.
- Detectors check the cancelled state, and also check locally for any other pressed pointer in their own events, on every event, before the claim and after it. On cancellation they return without stepping, so the `finally` blocks clear the cue.
- Do not change how detectors treat moves that children consume after the claim; that would change existing flows.

**Fallback.** A window without a guard (none is expected) must still cancel on a second pointer that the detector itself sees.

**Limits.** If a window's root cannot be reached, for example a sheet's scrim, record the gap and what happens there. The scrim of a `ModalBottomSheet` may not be reachable.

## Ownership

- **Implementer (W-impl, resumed):**
  - `commonMain/.../planner/PlannerGestures.kt`;
  - the guard installation points in `App.kt`, `WeekPickerDialog.kt`, `WeekChooserSheet.kt` and `DateCalendar.kt`;
  - `TaskDetailScreen.kt` and `WeeklyPlannerScreen.kt` only if wiring needs them.
- **Test writer (W-tests, resumed):**
  - `androidDeviceTest/.../acceptance/PlannerShortcutsAcceptanceTest.kt` (or a new `GestureGuardAcceptanceTest.kt`) and `GestureSupport.kt`;
  - `commonTest/.../PlannerGesturesTest.kt` if pure logic is added.
- **Reviewer (W-review, resumed, read-only):** the independent review of the diff, tests and evidence.

## Order and checks

1. **Test writer, red.** Write the device regression tests listed below and run them on `emulator-5554` against the unchanged 74f6fea code. Record which ones fail, and confirm the failures match the reproduction. Compose `performTouchInput` multi-pointer injection is acceptable.
2. **Implementer.** Make the fix and run focused checks: host `testAndroidHostTest` for `PlannerGesturesTest` and `checkSharedSources`. Do not run device tests while the test writer is running them.
3. **Test writer, green.** Run the new tests and the whole acceptance suite on API 36. Run `PlannerShortcutsAcceptanceTest` and `DateCalendarAcceptanceTest` on API 26 if the device starts.
4. **Coordinator.**
   - Repeat the manual repro sequences (R1.1, R1.2, R1.6, R2.A to R2.K1) on the fixed build with three-button navigation.
   - Check one gesture-navigation edge drag (system Back still works).
   - Record the before and after results.
5. **Reviewer.** Independent review.
6. **Coordinator.** Configured verification, docs and delivery.
   - Docs: the DESIGN and V1_SPEC gesture rows gain the second-pointer and edge-zone tap rule as AC-TF62 and AC-TF63, or as additions to AC-TF45, AC-TF55 and AC-TF61.
   - Commit, push, current-head CI, then ready.

## Device regression tests (minimum)

**G1**
- Previous and Next week: down 10 dp from the window edge inside the arrow, move 24 dp inward (beyond slop), release inside the arrow. The week does not change, and no arrow tint appears.
- A stationary tap on each arrow changes the week by one.
- Subtask row: down inside both the row and the edge zone, 24 dp right, release. The checked state does not change.

**G2: subtask**
- On the last unfinished subtask: claim, add a second pointer (inside the row, and elsewhere in the window), move the first beyond 72 dp, lift the first, then the second.
  - The subtask and the parent stay unchanged.
  - The offset returns to 0 when the second pointer arrives.
- The same with the second pointer before the claim.
- After all lift, a one-finger swipe toggles normally.

**G2: period**
- Weekly header and panel: claim, add a second pointer on the date range button or an arrow, move beyond 64 dp, lift both. The week is unchanged, the picker does not open, and the tint clears at once.
- Week picker: the same over the week rows, with the second pointer on a week row. The month and the selected week are unchanged.
- One chooser (compact or editor sheet): claim, second pointer, the week is unchanged.
- After all lift, a one-finger swipe steps exactly once.
