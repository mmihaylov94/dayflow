I couldn't confirm the coordinator's observation directly. The screenshots aren't in the repo, so I checked it only against the text of evidence row 81 and the source. Both agree with it: the Title field runs from px 74 to 254 in a viewport of about the same height, roughly 69 dp at the Pixel 8's 2.625 px/dp. At 200% text, the field plus "Enter a title." is about 30 dp taller than the space between the status-bar strip and the pinned row.

## Outcome
A small fix in one file. Yes, the validation scroll should target the error text, but **as a second step after the existing field scroll, not instead of it**.

- **Why the error is hidden now:** `bringIntoView()` on the field area (`TaskEditorScreen.kt:152`, area set in `LabeledField` at 457-458) uses Compose's default rule. When an item is taller than the viewport, it lines up the item's top edge, so the error falls behind the pinned row.
- **Why the error alone is not enough:** if the user has scrolled down to Notes or Week and then taps Save, the Title field is above the viewport. Scrolling only to the error would leave the focused field completely off screen.
- **How two steps work:** first scroll to the field area (unchanged), then scroll to the error text.
  - When the group fits (default size, portrait), the second scroll does nothing.
  - When it doesn't fit, the second scroll moves down just enough to show the whole error at the bottom of the viewport.
  - No measuring, no threshold changes, and the pinned row is unchanged.

**Confirmed requirements** (prompts/002.md, DESIGN.md:33, 57, 72, 79; AC-17 as cited in the task records):
- The complete error is visible right after Save, without scrolling or closing the keyboard.
- Focus stays on the invalid field.
- Cancel and Save stay pinned, visible and tappable (T-09, the owner's request).
- Exclusions: no unpinning, no threshold change, no new dependencies, no UI-test dependency.

## Plan (one implementer)
File: `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/TaskEditorScreen.kt`
1. Add a second requester to `FieldTarget` (line 104): `private class FieldTarget(val focus: FocusRequester, val view: BringIntoViewRequester, val error: BringIntoViewRequester)`. Update the three `remember` calls (137-139).
2. Attach `Modifier.bringIntoViewRequester(target.error)` to the supporting `Text` of Title (256), Category (523) and Notes (294 and the counter at 298).
3. In the effect (151-153), call `target.view.bringIntoView()` and then `target.error.bringIntoView()` inside the same `try`. If the user cancels the first scroll, the second is skipped and the existing cancellation handling still applies.
4. Update the KDoc and comments to say: if the area doesn't fit, the error is shown and the top of the field may scroll out of view. This covers `FieldTarget` (103), `LabeledField` (442-448) and the effect comment.

**My implementation choice:** I'd cover all three fields rather than Title only. It is one modifier each, and the shared effect needs the requester on every target anyway. Focus requests come only from validation (`WeeklyPlannerViewModel.kt:209, 581`), so New-task opening is unaffected. Only the Title path will be checked on the device.

**Docs (after the device results, P-16):**
- `docs/DECISIONS.md:52` P-16: replace "Limit: at 200% text the error does not fit…" with what was verified. When the field and its error are taller than the space left (seen at 200% text), Save shows the complete error above the pinned row and the top of the field scrolls out of view. Keep the taller-keyboard point only as "not checked". It would fail only if the viewport were shorter than the error line.
- `docs/IMPLEMENTATION_PLAN.md:56`: the same change to the P-16 clause.
- `evidence/002-ui-review.md`: a new section with the snapshot, screens, pixel bounds and restored settings.
- Task `decisions.md`: a new entry for this choice (two-step scroll, field top may scroll out of view).
- `status.md`.
- README build record only if the host-test count changes. No tests are added, so it should stay at 326.

## Acceptance criteria
Setup: Pixel 8 emulator, `font_scale` 2.0, landscape, Gboard docked and open, Title cleared, Save tapped, no manual scrolling. Check with a uiautomator dump and a screenshot.
1. **AC-17 / DESIGN 33, 57:** the "Enter a title." text bounds sit fully inside the form viewport, between the bottom of the status-bar strip and the top of the action row. This must hold in both Edit task and New task.
2. Title has `focused=true` and the keyboard stays shown. Part of the red-outlined field stays visible directly above the error.
3. **DESIGN 79:** Cancel and Save are fully above the keyboard, enabled and at least 48 dp tall. A tap on Cancel in a dirty Edit task shows "Discard changes?"; tap Keep editing.
4. Default text size, landscape, keyboard open: the result matches 6A (error at about px 232–268, row from 268, label scrolled out of view). There is no visible second scroll.
5. Portrait, keyboard open: the top bar is pinned, and the Title label, field and error are all visible (matches 6E).
6. An after screenshot of the same state as 6H (Edit "Plan next week", 200%, landscape, keyboard open).

## Verification
- The README build commands: `build` (includes lint) plus `testAndroidHostTest`. The host-test count should not change.
- The device checks for criteria 1–6.
- Secondary: rerun 6F/6G at 200% (keyboard closed, then Save). Record the result. If it fails, report it as a remaining limit rather than widening scope (see risks).
- Restore afterwards: `font_scale` 1.0, `user_rotation` 0, auto-rotate on, all edits discarded.
- Reported separately as manual items still open: a spoken TalkBack walkthrough, a taller keyboard, and right-to-left layout.

## Risks and rollback
- **Keyboard-closed path:** the effect waits only one frame (150). While the keyboard animates, Compose's keep-the-focused-field-visible behaviour could leave the error behind the rising keyboard at 200%. Fallback, only if the owner wants it: wait for the keyboard animation to finish before the second scroll.
- **Text field cursor scroll:** a later scroll that keeps the cursor in view could pull the field back up. At 200% the cursor line and the error cannot both fit fully. I don't expect it because Title is already focused, but only the device check can rule it out.
- **Two scroll animations in a row:** a short double motion, only when the group doesn't fit.
- **Rollback:** a single code file. Revert the commit, and the docs go back to the current P-16 text.

## Material questions
None that block. The one visible UX consequence comes with the requirement: at 200%, the field's top edge (about 30 dp) scrolls out of view, because the field and its error cannot both fit with the actions pinned. That goes into P-16 for the owner's PR review, as P-16 is already listed there.

## Next action
Pass steps 1–4 to the implementer. Then the coordinator runs the device check and the implementer updates the docs from the measured results.
