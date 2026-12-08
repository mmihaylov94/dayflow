F001 repair round 1, tests. Read `follow-ups/F001/agents/020-reviewer-result.md` (Minor 2), `decisions/001-review-dispositions.md` and `agents/021-implementer-repair-result.md`.

The implementer changed how the sheets install the guard: the drag handle is wrapped in a guard, the bottom inset moved into the guarded content, and the detectors now pass an `onCancel` callback. Production code is frozen for you.

**Add device tests**, in `GestureGuardAcceptanceTest.kt` and `GestureSupport.kt` only:
1. **Date calendar:** a month swipe, with a second pointer on a day button after the claim and before the claim. The month and the selected date stay unchanged, no day is picked, the tint clears, and a one-finger swipe afterwards steps once. Use any entry point already used by `DateCalendarAcceptanceTest`.
2. **Second finger lifts first:** finger 2 taps briefly (down, then up) after the claim. Finger 1 then moves past the threshold and lifts. There is no step or toggle, and no tap from finger 2. Cover the header or panel and the subtask row.
3. **Re-landing:** while finger 2 is still held, finger 1 lifts, lands again on the surface and swipes past the threshold. Nothing happens until both lift; after that, a one-finger swipe works.
4. **Vertical edge drag on an arrow (G1):** down 10 dp from the edge inside the Previous week arrow, move 24 dp down, release inside the arrow. The week is unchanged.
5. **Two-finger use that starts off a surface:** finger 1 on the bottom bar, held. Finger 2 taps a task row, which still opens its details; or pick another clear case. The point is that the guard does not interfere outside shortcuts.
6. **Second finger on a sheet's drag handle:** during a month swipe in the week picker, and during a chooser week-row swipe. The step is cancelled, the tint clears, and the sheet is neither dragged nor dismissed.

**Run** on `emulator-5554` (gesture navigation now; keep it):
- `GestureGuardAcceptanceTest`;
- then every acceptance class, as before, including `EditorValidationAcceptanceTest` with the README preconditions, restored afterwards.

On `emulator-5556` (API 26), run `GestureGuardAcceptanceTest`, `PlannerShortcutsAcceptanceTest` and `DateCalendarAcceptanceTest`.

Also run the host tests once: `./gradlew.bat :composeApp:testAndroidHostTest`. You are the only check runner. Do not clear any non-test data.

**Report:** the tests added, with the sequences each injects; the per-class results on each device and the host total; and any product defect, with its evidence. If a test can't be written with Compose injection, explain why.
