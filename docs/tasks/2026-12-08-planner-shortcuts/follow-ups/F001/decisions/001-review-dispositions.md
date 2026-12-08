# F001 review dispositions, round 1 (coordinator, after D020)

Source: [agents/020-reviewer-result.md](../agents/020-reviewer-result.md). Verdicts: G1 closed; G2 closed inside the guarded areas. No blockers or major findings.

At the reviewed snapshot (4f59aad9…) the configured full `build` passed (BUILD SUCCESSFUL, 5m 13s). It will be re-run after the repair.

| Finding | Disposition | Owner and action |
|---|---|---|
| Minor 1: the sheet guards miss the drag handle and inset strip | Accept | **Implementer.** Install the guard on the `ModalBottomSheet` `modifier` in `WeekPickerDialog` and `WeekChooserSheet`, so it is first in the sheet Surface's chain. Only the scrim then stays unguarded. |
| Minor 2: test gaps | Accept | **Test writer.** Add device tests for: a second pointer on the date calendar; the second finger lifting first; a re-landing while a finger is held; a vertical edge drag on a header arrow; two-finger use that starts off a surface. Also add a second finger on a sheet's drag handle (the guard path from Minor 1). |
| Minor 3: the stated limitations understate the effect | Accept | **Coordinator.** Correct the wording in the new evidence, the outcome and the AC/DESIGN docs. Earlier evidence files stay unchanged, as the audit requires. This record corrects them. |
| Nit: edge drags don't register with the guard | Reject | An edge drag is not a shortcut and cannot change a period. With gesture navigation the system takes it anyway. Adding it widens G2 beyond the request. The deviation is recorded, and its effect is now stated in the limitations. |
| Nit: the KDoc overclaims | Accept | **Implementer.** Make the KDoc match the install points after the Minor 1 fix. |

## Corrected limitation wording (replaces the "Not covered" bullets of evidence/002)

**Unguarded scrims.** The guard does not see the scrim of the week picker or week chooser sheets, or the date dialog's scrim. These belong to the sheet or dialog window but sit outside the content the guard wraps. A second finger there does not cancel the swipe:
- If the first finger lifts first, the step happens.
- The second finger's tap may then dismiss the sheet or dialog.

**Multi-finger gestures become inert.** Any multi-finger gesture whose first finger rests on a shortcut surface is inert until every finger lifts, including two-finger taps and scrolls. The shortcut surfaces are:
- the Weekly header, with its arrows and range button;
- the Weekly panel, including task rows;
- details subtask rows;
- the picker month area;
- the chooser week row;
- the whole date calendar, including day buttons.

For example, quick alternating-finger taps on the week arrows lose both taps whenever the touches overlap.

**This goes beyond the prototype.** The prototype only ends tracking on a second contact, and before slop it lets the second finger's click through. The cancel-before-claim behaviour follows the user's request instead.

Repair round count for these findings: 1 of 2.

# Round 2 (coordinator, after D023 closure review)

Source: [agents/023-reviewer-closure-result.md](../agents/023-reviewer-closure-result.md). G1 and G2 are fixed. Minor 2 is closed. Minor 1, Nit 2 and Minor 3 stay open only for one omission: the full-width strip beside the sheet drag handle.

| Finding | Disposition | Owner and action |
|---|---|---|
| Minor 1 remainder: the strip beside the drag handle (about 380 × 48 dp) is unguarded, so a second finger there does not cancel a month or week swipe | Accept: document | **Implementer** for the KDoc and sheet comments, **docs** for ARCHITECTURE, DECISIONS (D-74, limitation 35), V1_SPEC (AC-TF63) and DESIGN, which also gains the top inset strip. A full-width guarded slot would widen Material3's tap, tooltip and focus bounds, so it needs the owner's approval. It is recorded as a pending-review limitation instead. |
| Minor 2 weak spot: the handle tests' "not dismissed" and "bounds unchanged" checks cannot fail with an 80 dp second-finger drag | Accept | **Test writer.** Add a stationary second-finger tap on the drag handle for both sheets, asserting no dismissal, no step and a cleared tint. |
| Nit 2 remainder: "consumed before anything else sees it" overclaims for the handle tooltip (an ancestor in the Initial pass) | Accept | **Implementer.** Reword the KDoc. The tooltip is cosmetic. |
| Optional: `end(pointer)` removes the first owner with that pointer, not its own entry | Reject | No swipe surfaces are nested on one pointer today, and repeating the callbacks is harmless. Changing the API widens the repair. |

Repair round count for these findings: 2 of 2 (final). Anything still open after this round goes to the outcome as a limitation, not another repair.
