**Outcome: the gate is closed until the build result arrives.** I found no blocking problems in the product code (`TaskEditorScreen.kt`, +21/−9, matching `product.diff`). There is one must-fix, and it is in the evidence and docs wording, not the code. The `./gradlew build` result from D025 is still pending, and so is the test writer's view on whether a test is warranted. I did not assume either passed.

## How the code holds up

- **Cancelling and acknowledging the focus request:**
  - The request is acknowledged only after both scrolls finish (line 170), so clearing it cannot cancel its own effect.
  - If the user scrolls or another scroll request interrupts, the coroutine is still active. `ensureActive()` passes and the request is acknowledged. If the first scroll was cancelled, the error scroll is skipped, as plan step 3 says.
  - If the user leaves the editor (for example on rotation), the effect itself is cancelled. `ensureActive()` rethrows, so the request is kept and both scrolls run again when the editor comes back.
  - A second Save replaces the request id, and the old acknowledgement is ignored (`WeeklyPlannerViewModel.kt:189`).
- **Where the error requester is attached:**
  - Title's supporting `Text` is always on screen, showing either the error or the counter, and it is the same node in both cases (line 266).
  - Category and Notes attach it only to their error `Text` (lines 304, 535).
  - The field that gets focus is always one that is showing an error. Both come from the same error list: `save()` turns validation on and requests focus from the same errors. A rejected save keeps the fields unchanged (edits are ignored while saving), so the rejected errors are the ones displayed.
- **When the error Text is absent:** the view model's paths never reach this case. If it did happen, an unattached requester should do nothing, but I could not confirm that from the Compose Multiplatform 1.13 source.
- **Other states:** portrait, split screen and large windows are unaffected, because the second scroll has nothing to do there. No new imports, and nothing Android-specific in shared code.

## Findings

**1. Must-fix (wording only, no code change). The evidence and the docs brief say the default-size landscape case is "fully visible (unchanged)", but the capture shows otherwise.**
- **Where:** `evidence/002-ui-review.md:103`, and the D027 docs brief at `agents/027-docs-prompt.md:2`.
- **Evidence:** in `final-6A-edit-default-landscape-keyboard-validation.xml` the form viewport is `[132,74][2400,268]`, the Title field is `[468,68][2064,268]` and the error is `[510,226][690,268]`.
  - The field's top edge is 6 px (about 2 dp) above the viewport. These dumps do not crop at the top: in `final-6H` the field's top is reported at px 11.
  - Before this change, 6A recorded the error at px 232–268 (row 65). Then the bottom 6 px of the error line were behind the action row. Now the 6 px are lost from the field's red top outline under the status-bar strip.
  - The screenshots agree: `final-6G-new-default` shows rounded top corners, while `final-6A` shows the outline running straight into the strip.
  - This is the intended P2-3 trade (field plus error is 76 dp in a 74 dp viewport), but "whole field visible" and "unchanged" are not what was measured.
- **Row 104 has the same issue:** the error's reported bounds there are 36 of its 42 px, so 6 px of the line are still behind the row. That matches the state before the change, and the letters are intact in the screenshot. The second scroll does nothing on this path because the keyboard opens after it.
- **Fix:** reword row 103 to say the error is fully visible and about 2 dp of the field's top sits under the strip. Change row 104's "above the row" to "as before". In the D027 patch, drop "unchanged" for landscape; the portrait claim is fine (6E: field 364–564 inside 258–1327).

**2. Optional. Row 98 describes the wrong end of the cursor.**
- **Where:** `evidence/002-ui-review.md:98`, "the top of the cursor".
- **Evidence:** the field's bottom border is at about px 158, and 16 dp of padding puts the cursor's bottom at about 116. So the visible part, px 74–115 (about 16 dp), is the lower part of the text line and cursor. The upper part is under the strip.
- **Fix:** say "the lower ~16 dp of the text line and cursor". P2-2 asked for exactly this detail.

**3. Optional. Some KDoc and comments claim more than the code guarantees.**
- `TaskEditorScreen.kt:104-105` says the complete error is visible "even when the area does not fit". That is not true for the P2-8 known limit (the keyboard opens after the scroll) or for an error taller than the viewport.
- `:457-459` says the `LabeledField` error "is shown afterwards through [FieldTarget.error]". `LabeledField` does not attach it; callers must, so a new caller would silently miss it.
- `:169` still says "the scroll" (singular), and `:166-167` does not mention that the error scroll is skipped.
- **Fix:** add "unless the viewport changes afterwards (P-16)", say that callers attach the requester, and change line 169 to "both scrolls". These are edits to product source, so they would need a new build. Make them only if another code change happens.

**4. Optional. Some evidence claims have no capture behind them.**
- Row 102's "This path also failed before the change", which the Q4 question also told the user, has no capture from the 3fb5061 build. The `before-*` files cover only 6H with the keyboard open. It is likely true from how the scroll works, but it was not observed.
- Row 100's "Keep editing returns to the same state, error at px 170–254": only the dialog was captured.
- Row 101 comes from the discarded D023 build.
- **Fix:** label these as inferred or observed but not captured, or capture them.

## Remaining gaps

- **Pending:** the D025 build (exit status, lint, host-test count against 326, and fingerprints before and after that both equal `10e14afe…`) and its test assessment. The P-16 docs patch (D027) is not reviewed.
- **Fingerprint:** I could not hash files. I matched the file contents against `product.diff` and recounted +21/−9.
- **Compose internals not confirmed from source:** that an unattached requester does nothing, and that the scroll request passes through the text field's own internal scrolling. The device run covers Title only. Category and Notes are checked in code only (P2-6), including the new behaviour where Notes over 10,000 characters scroll to the error.
- **Not tested:** the Title-too-long error at 200% (it may wrap to two lines) and a Title long enough to scroll inside its field.
- **Device evidence:** I inspected the captured screenshots and dumps only; I did not interact with the device. TalkBack, right-to-left, a taller keyboard, dark theme, 360 dp, split screen and 3-button navigation were not rerun on this snapshot.
- **Screenshots:** they are only in the git-ignored `.dayflow/p002-evidence/`, so the PR reviewer can compare against 6H only with local access or if they are attached to the PR.

Files:
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-android-redesign\evidence\002-ui-review.md
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-android-redesign\agents\027-docs-prompt.md
- c:\Users\mmiha\Programming\Dayflow\.dayflow\p002-evidence\final-6A-edit-default-landscape-keyboard-validation.xml
- c:\Users\mmiha\Programming\Dayflow\.dayflow\p002-evidence\final-6H-edit-font200-landscape-keyboard-validation.xml
- c:\Users\mmiha\Programming\Dayflow\.dayflow\p002-evidence\final-6G-new-default-landscape-save-from-closed-keyboard.xml
