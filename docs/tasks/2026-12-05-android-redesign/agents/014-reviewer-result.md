**Outcome:** No blocking findings in the reviewed scope (snapshot `9b9de11f…`, manifest `evidence/003-content.json`). All six repairs (R-1 to R-6) are correctly in place. Short mode leaves every behaviour you listed intact, and I agree with T-10 as a known limit. I have three nits about the edges of short mode and one optional test.

## Repairs checked

- **R-1** (`WeeklyPlannerScreen.kt:148-153`): the list area is now padded by the system bars and display cutout only, not the keyboard. That matches the FAB and snackbar, which use the same reference. The week header keeps `safeDrawing` for the top and sides only, which never includes the keyboard. Fixed.
- **R-2 / T-09** (`TaskEditorScreen.kt:92-97, 162-229, 401`): fixed, as follows.
  - **Trigger:** short mode starts when the window height minus the top and bottom insets drops below 220 dp. It is read through `derivedStateOf`, so the keyboard animation only recomposes the screen when the result flips. Nothing in the layout feeds back into the check, so it cannot oscillate.
  - **Top bar:** in short mode the top bar moves into the scrolling form, and a plum strip of status-bar height (`windowInsetsTopHeight(safeDrawing)`) stays pinned.
  - **Action row:** its vertical padding drops to 4 dp (line 401).
  - **Continuity at 220 dp:** just below the threshold, short mode leaves about 163 dp of form; just above it, the pinned layout leaves at least 100 dp. Either way the Title group fits at default text size.
- **R-4** (lines 102, 428-433): both comments are fixed. **R-5** (line 373): the title is a heading, and both modes use the same top bar.
- **R-3** (`DayflowThemeTest.kt:162-165, 170`): primary/surface, error/surface and inversePrimary/inverseSurface are now checked at 4.5:1 in both themes. Removing the redundant 3:1 checks loses nothing.
- **R-6** (`PlannerIconsTest.kt:32-35`): the `autoMirror` assertion is fine.

## What short mode preserves

- **Focus and bring-into-view (D-29):** unchanged. The effect, the `FocusRequester`s and the bring-into-view targets are the same. The nearest scroll container is still the outer `verticalScroll`.
- **State across a flip:** toggling the conditional top bar does not recreate the form below it. Compose keeps each later sibling as the same group, so focus, text field state, scroll position and the dropdown's `rememberSaveable` all survive.
- **Validation:** unchanged. The field code was only re-indented: error state, error semantics, hint text, supporting text and read-only handling are all still there.
- **Back, Cancel and system Back:** unchanged. Toolbar Back (both positions) and Cancel call `onRequestClose` with `enabled = editable`, and `backHandler(true, onRequestClose)` is untouched.
- **Single top bar:** there is exactly one in the semantics tree. In short mode the top-bar slot holds only the strip, which has no semantics.
- **Non-short windows:** inset handling is the same as `4399466f`:
  - same top-bar insets;
  - 12 dp action-row padding;
  - the content column is split in two but lays out the same (centred, at most 640 dp, 16 dp padding).
- **Short-mode horizontal insets:** `consumeWindowInsets(innerPadding)` prevents the side insets from being applied twice to the scrolling top bar.

## Findings

**1. Minor, optional: the threshold ignores font size** (`TaskEditorScreen.kt:92-97, 170-174`)
- **Problem:** 220 dp is the budget at default text size. At 200% the pinned layout needs roughly 270 dp (larger title, buttons, label and supporting text).
- **Failure scenario:** a window with 220–270 dp left between the status bar and the keyboard keeps the pinned bar. The Title group then doesn't fit, a milder form of the original R-2 problem.
  - Phones in landscape are below 220 dp anyway, so they are unaffected.
  - The cases are mainly split screen, foldables and tablets with large text.
- **Also:** at 200%, short landscape with the keyboard leaves only about 55 dp of form instead of 63 dp.
- **Fix:** scale the threshold, e.g. `ShortEditorHeight * density.fontScale.coerceAtLeast(1f)`, or add the 200% case to the T-10 known limit.

**2. Nit: T-09 wording vs behaviour.** T-09 says short mode applies only with the keyboard open and "every other window state stays pinned". The code also switches to short mode in a very small window without a keyboard, when the system bars alone leave less than 220 dp. That behaviour is sensible, but the T-09 and docs wording should say "when less than 220 dp remains between the status bar and the keyboard or navigation bar".

**3. Nit, cosmetic, device only: short mode with 3-button navigation in landscape.** The scrolling top bar sits inside the Scaffold's side padding, so its plum background stops at the side navigation bar. The surface colour shows beside it there, unlike the full-width pinned bar. Acceptable; the device re-check can confirm.

**4. Optional test.** No test covers the short-mode decision. If it were pulled out into a pure function, e.g. `isShortEditor(windowHeight, topInset, bottomInset)`, a boundary test at 219/220 dp would guard the arithmetic. Low value; not required.

## T-10

I agree with recording it as a known limit. Fitting the whole group in about 63 dp would mean giving up the pinned Cancel/Save, which the user explicitly asked for, or the status-bar strip, which keeps content from drawing under the status bar. The defect that blocked use (a 4 px form) is fixed, and the error is still reported to TalkBack through the field's error semantics.

I'd make the recorded wording precise. By my reading of Compose's default bring-into-view rule, a group taller than the visible form gets one edge aligned:
- **Coming from below** (the usual case: Save tapped while editing Notes or Week): the error and the line being typed show, and the label is cut off.
- **Starting near the top:** the label and the top of the field show, and the error needs a scroll.

The record should also say the 200% case is tighter (finding 1). The device re-check should confirm which of these actually shows.

## Gate

My gate closes when both of these are in:
- **D013:** a passing full build on `9b9de11f`, with matching fingerprints before and after, no new lint errors, and host tests green. I expect 326 tests: 325 plus the new `backArrowMirrorsInRightToLeftLayouts`.
- **Device re-check on `9b9de11f`:**
  - short landscape with the keyboard: the focused Title is visible, Cancel and Save are pinned flush above the keyboard, the plum strip is present and Back is reachable by scrolling up;
  - portrait and other non-short windows: unchanged from the passing walkthrough.

Findings 1–3 are not blocking; they need a decision (fix, or record as a limit or wording change). Still open as manual checks, which keep the PR in draft unless waived: the spoken TalkBack walkthrough, Retry on a device (CR-4), and right-to-left layout. This source review does not certify any visual result.
