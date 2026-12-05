Repair round 2, the last allowed. Same ownership: only `TaskEditorScreen.kt`. Device evidence is in `evidence/002-ui-review.md`, section "Re-check after repair round 1"; the decision is R1-D1 in `decisions.md`.

**Finding:** Pixel_8 landscape, 411 dp tall, docked keyboard, edit mode, short mode active. After Save with an empty title, Title is focused and outlined red, but "Enter a title." is cut in half by the pinned row (`.dayflow/redesign-evidence/ui/66-r1-edit-landscape-keyboard-validation-light.png`).
- The measured form viewport is about 70 dp: screen px 74–257 at 2.625 px/dp.
- The field plus its supporting text needs about 76 dp.
- The label is already out of view.

**Change, in short mode only:**
1. Set the action row's vertical padding to 0. Keep 48 dp minimum button heights and the 8 dp gap. This frees about 8 dp, so the viewport becomes about 78 dp.
2. Make bring-into-view target the field and its supporting or error text, not the label, because the label, field and error group (about 100 dp) cannot fit.
   - Outside short mode, keep the current behaviour: label, field and error all brought into view.
   - Keep D-29 focus semantics unchanged.

**Do not change:** anything outside short mode, the ViewModel, or the other files.

**Checks:** after the change, run `./gradlew :composeApp:checkSharedSources :androidApp:assembleDebug`. Do not run host tests or the full build. Install with `adb install -r` only, and do not change device settings.

**Report:** changed line ranges, the new budget arithmetic, and the checks with their results.
