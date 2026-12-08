F001 documentation, APPLY mode. Follow-up on PR #25: two gesture findings are fixed, and their review closure is in progress.

**Read**, in `docs/tasks/2026-12-08-planner-shortcuts/follow-ups/F001/`:
- `prompt.md`: the user's request;
- `plan.md`;
- `decisions/001-review-dispositions.md`, including its "Corrected limitation wording" section;
- `evidence/002-before-after.md`;
- `agents/018-implementer-fix-result.md` and `agents/021-implementer-repair-result.md`: the final design.

Also read the code: `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/PlannerGestures.kt` (KDoc), `WeekPickerDialog.kt`, `WeekChooserSheet.kt` and `DateCalendar.kt`. Describe only the delivered behaviour.

**Behaviour to document (verify it against the code)**
- **G1, edge-zone drag.** A drag whose down lands in the edge zone, max(18 dp, system gesture inset), never changes a period or toggles a subtask. Once it crosses touch slop, horizontally or in any direction on the header, it cancels the tap of the control it started on: arrow, range button or subtask row. A stationary tap still works. System Back is untouched.
- **G2, second pointer.** During a period swipe or a subtask swipe, a second finger anywhere in the guarded area, before or after the drag is claimed:
  - cancels the shortcut: no step or toggle, and the cue or offset clears at once;
  - makes the rest of the gesture inert until every finger lifts, so no finger's release taps anything;
  - leaves the next one-finger gesture working normally.
  The guarded areas are:
  - the App content;
  - each sheet's drag handle, content and bottom inset;
  - the date dialog box.
  Not covered:
  - the sheet and dialog scrims;
  - a sheet's top inset strip.
- **Consequence.** Any multi-finger gesture whose first finger rests on a shortcut surface is inert, including two-finger taps and scrolls. A second finger cannot start a swipe while another finger is down. Two-finger use that starts off a shortcut surface is unchanged.
- **Prototype difference.** The prototype only ends tracking on a second contact, and before slop it lets the second finger's click through. Cancelling before the claim follows the owner's F001 instruction.

**Apply** concise edits, matching each file's existing style:
- **`docs/V1_SPEC.md`:**
  - add AC-TF62 (edge-zone drag cancels the child tap) and AC-TF63 (second pointer), each tagged (D) with the D-numbers it cites;
  - update the "AC-TF1 to AC-TF61" headings, ranges and status lines to AC-TF63;
  - adjust AC-TF46 or AC-TF55 only if their edge-zone wording now conflicts.
- **`docs/DECISIONS.md`:**
  - add D-74, "Gesture guard (F001)", stating the rules above and the prototype difference as an owner instruction;
  - add a P-34 item only if a default needs owner review. Two candidates: the uncovered scrims, and the inertness of two-finger taps on shortcut surfaces. Record them as P-34 (35) and (36), pending owner review, if you judge them defaults rather than requirements.
- **`docs/DESIGN.md`:** extend the "Week, month and subtask swipes" row (around line 173) with the edge and second-finger rules, and the device checklist item (around line 203) with the new checks.
- **`docs/ARCHITECTURE.md`:** in the "Gestures and subtask removal" bullet (around line 94), add `ShortcutGestureGuard`, `LocalShortcutGestureGuard` and `Modifier.shortcutGestureGuard`, the installation points, the Initial-pass role and the `onCancel` callback.
- **`README.md`, `AGENTS.md`, `CLAUDE.md`:** only if a sentence about the planner shortcuts' verification now needs to mention the F001 gesture guard; keep it to one clause. `CLAUDE.md` already points to the task audit.

**Ownership:** these docs only; no code. Don't claim spoken TalkBack, a physical device, or scrim coverage.

**Report:** each file you changed, with the exact sentences added or replaced, and anything you chose not to change and why.
