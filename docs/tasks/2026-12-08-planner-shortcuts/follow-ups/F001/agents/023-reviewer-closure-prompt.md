F001 targeted closure review after repair round 1. The content fingerprint is 19b78765…, recorded in `follow-ups/F001/evidence/004-repair-manifest.json`.

My dispositions of your D020 findings are in `follow-ups/F001/decisions/001-review-dispositions.md`:
- Minor 1, 2 and 3: accepted.
- Nit 1 (edge drags do not register with the guard): rejected, with the reason given there.
- Nit 2 (KDoc): accepted.

**Changes since your review**
- **Implementer** (`agents/021-implementer-repair-result.md`).
  - Your suggested `ModalBottomSheet(modifier = …)` placement was tried and dropped: the guard keeps the sheet's unshifted bounds, and `GestureGuardAcceptanceTest` fell to 20/22.
  - What replaced it:
    - a guarded drag handle (`GuardedDragHandle`);
    - the bottom inset moved into the guarded content column, with only the top inset left on the sheet;
    - a new `onCancel` callback on `ShortcutGestureGuard.begin`, so the cue clears when a later-installed guard node sees the second finger;
    - KDoc updates.
  - Files: `PlannerGestures.kt`, `WeekPickerDialog.kt`, `WeekChooserSheet.kt`.
- **Test writer** (`agents/022-test-writer-repair-result.md`). 20 new tests, so `GestureGuardAcceptanceTest` now has 42. They cover:
  - the date calendar;
  - the second finger lifting first;
  - re-landing;
  - a vertical edge drag;
  - off-surface two-finger use;
  - the sheet drag handle, with one-finger controls;
  - plus "not dismissed / bounds unchanged" assertions on the existing sheet tests.
- **Results:**
  - host 1823/0;
  - API 36, all 16 classes OK, including GestureGuard 42;
  - API 26, GestureGuard 42, PlannerShortcuts 51, DateCalendar 31.
- **Coordinator manual checks on the repaired debug build** (gesture navigation):
  - a one-finger handle drag dismisses the week picker;
  - the sendevent P1 and K1 sequences leave the week, month and selection unchanged.

**Check, without repeating the full review**
- Minor 1: is the substitute placement correct and complete?
  - Bookkeeping when one guard object is installed on two nodes in one window: double counting of pointers, the order of `begin`/`end`, and `onCancel` being called more than once or after the gesture has ended.
  - Any regression in the sheet's own drag, its accessibility (drag-handle actions) or insets.
- Minor 2: are the new tests meaningful, and are any assertions weak?
- Nit 2: is the KDoc now accurate?
- Any new defect introduced by the `onCancel` change.

**Report:** a closure verdict per finding (closed or open), plus any new finding with file:line evidence. Read-only.
