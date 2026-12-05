**Outcome:** No blocking findings in the reviewed scope (fingerprint `4399466f…`, base `90fa682`). I found no correctness, data or requirement defect that needs a fix before merge. There are two minor issues: one small behaviour regression and one acceptance item that depends on the device pass. The rest are optional test and doc improvements. The full Gradle build (D008) is still running, so this source review does not cover it.

## Findings

**1. Minor, should fix (cheap; not blocking).** `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/WeeklyPlannerScreen.kt:145-146`
- **Problem:** the list area inside the panel is padded with `WindowInsets.safeDrawing`, and that inset includes the keyboard.
- **Failure scenario:** the user taps Save with the keyboard open. The editor closes and the keyboard starts its roughly 250 ms hide animation while the planner appears. The reveal then measures `viewportEndOffset` against a viewport the keyboard is still shrinking. A task that will be fully visible once the keyboard is gone counts as hidden, and `animateScrollToItem` scrolls it to the top anyway. D-28/U-04 says the reveal should only scroll when the task is not already fully visible.
- **Why it's a regression:** before this change the list used the Scaffold's padding, which follows the system bars and ignores the keyboard. The FAB and snackbar are still positioned that way, so the reveal clearance and the FAB now use different references. The list's bottom edge also visibly animates on every return from the editor with the keyboard open.
- **Impact:** AC-15 still passes, because the task ends up visible.
- **Fix:** `WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)`.

**2. Minor, depends on the device pass (optional unless screenshots show clipping).** `TaskEditorScreen.kt:289-301` and `321-332`
- **Requirement:** DESIGN.md "Adaptation" asks for decorative vertical space to shrink in short windows before the keyboard-focused field loses space.
- **Current state:** only the planner header adapts (`WeeklyPlannerScreen.kt:119,201`). The editor keeps the status bar plus a 48 dp top bar, a 72 dp action row and 16 dp form padding.
- **Risk:** in short landscape with the keyboard open, the Title label, field and error (about 100 dp) may not fit. D-29's bring-into-view then cannot show all of it.
- **Fix if the short-landscape keyboard screenshot shows this:** pass a short-window flag (height < 480 dp, as in the planner) and drop the action-row vertical padding to 4 dp.

**3. Minor, optional (test strength).** `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/theme/DayflowThemeTest.kt:164-171`
- **Problem:** three colour roles that are also used for text are only checked at 3:1. DESIGN.md requires 4.5:1 for normal text.
  - primary on surface: the outlined Cancel label, the Change, Retry, Discard and Keep editing text buttons, and the selected dropdown item.
  - error on surface: the 12 sp error messages.
  - inversePrimary on inverseSurface: the snackbar action text.
- **Current values pass anyway.** My calculations give about 9.2/9.9, 6.5/9.9 and 9.6/8.1 (light/dark), so this is not a product defect. The test just wouldn't catch a future value that drops below 4.5.
- **Fix:** add these three pairs to `assertNormalText`.

**4. Nit (stale doc comments).**
- `TaskEditorScreen.kt:88`: the `FieldTarget` comment still says the scroll target is "field plus supporting text". It now also covers the label (`LabeledField`, line 368).
- `TaskEditorScreen.kt:359-364`: the `LabeledField` comment has a broken line wrap.

**5. Nit (optional accessibility).** `TaskEditorScreen.kt:307-311`: the editor title is plain text. Adding `Modifier.semantics { heading() }` would let TalkBack's heading navigation reach "New task"/"Edit task". Neither DESIGN.md nor V1_SPEC requires it. From source alone I can't tell whether the old `TopAppBar` exposed the title as a heading.

**6. Nit (test).** `PlannerIconsTest.kt:32-47` does not check `PlannerIcons.ArrowBack.autoMirror`, although its comment promises right-to-left mirroring. A one-line assert would cover it.

## Checked in source with no issues

- **Exit protection (E4):**
  - Toolbar Back and bottom Cancel both call `onRequestClose` and are enabled only when `editable` (lines 152-157, 304, 339).
  - System Back is unchanged: `backHandler(true, …)`, and `WeeklyPlannerViewModel.kt:252-254` ignores it while busy.
  - The discard dialog is unchanged.
- **Duplicate-write guards:** Save is disabled while a save or delete runs, and the ViewModel's `isBusy` guards are unchanged. The ViewModel, data and schema are untouched.
- **Keyboard and insets:**
  - The bottom bar carries the bottom and keyboard insets, and the duplicate `imePadding` is gone.
  - With a bottom bar, the Scaffold's bottom padding equals the bar's height, so the form ends right above the row with no doubled gap.
  - `adjustResize` is set in the manifest.
- **Save-and-reveal math:**
  - The 80 dp FAB clearance plus the measured snackbar host height covers the snackbar, which sits directly on the FAB.
  - The bottom padding is 96 dp plus the snackbar height, which is at least the clearance.
  - `rememberUpdatedState` means a height change doesn't restart the reveal.
  - The 8 dp top padding is accounted for through `viewportStartOffset`.
- **Dividers and swipe:** each lazy item is one row plus a sibling divider, so `rowIndexOf` indices stay valid. The divider sits outside the sliding content and is left out after the last row. The swipe content is painted in the surface colour, and the reveal uses the neutral `surfaceVariant`.
- **D-29 focus:** the bring-into-view area is now the label, field and error column, and the focus targets are still on the fields.
- **Accessibility semantics:**
  - Back is labelled "Back".
  - The week header, category header and checkbox semantics are unchanged.
  - Visible field labels are hidden from TalkBack with `clearAndSetSemantics {}`, so each field is named once, by its hint text.
  - `error()` is still on each field.
  - All controls keep 48 dp or larger touch targets.
- **Theme roles:** applied to the planner, header, FAB, checkbox, sheet (16 dp gutter, 8 dp gap), editor bars, fields (8 dp corners) and buttons (pill shape, outlined Cancel border). Dialogs and the snackbar follow through the colour scheme.
- **Shared code:** `commonMain` has no `android.*`, `dalvik.*` or `java.*` imports, and the only build target is Android.
- **Icon sources (P-12):** each icon has a source and version comment, including the `eco` leaf from google/material-design-icons at `10ecc147`. The icon test builds every category icon, so path parsing is exercised.
- **Scope:** I saw no scope creep or debug leftovers.

## Gaps I could not verify

- **D008 full build:** pending (lint, `checkSharedSources`, host tests, release assemble). The new `hintText` semantics has so far only been through the narrower Gradle tasks the implementers ran, not the full build with lint.
- **Keyboard behaviour (AC-17):** no full soft keyboard has been tried on a device yet. The implementer's emulator showed only Gboard's floating toolbar. The row sitting above the keyboard, the form clearance and the absence of a gap are checked in code only.
- **Snackbar clearance (CR-1):** this still needs a device check. `snackbarHeightPx` starts again at 0 each time the planner reappears (line 116). My reading of the frame order says the first reveal sees the updated height, but this is subtle. The optional check in plan 002 ("save into the viewed week while a snackbar is visible") should be run, not skipped.
- **TalkBack:** announcement order for hint-named fields, especially the read-only Category dropdown, and the claim that labels aren't read twice.
- **Container tint:** `surfaceContainer*` equals `surface` while `surfaceTint` is primary. Any component with nonzero tonal elevation on a surface-coloured container will pick up a faint primary tint. This can only be judged visually.
- **Other device checks:** 3-button navigation, 200% font, 360 dp width, split screen, short landscape, right-to-left layout, and Retry on a device (CR-4).
- **Icon paths:** whether the path strings match the source files exactly can't be checked read-only. That rests on the implementer's script.
- **Docs:** the status lines in DESIGN.md, CLAUDE.md, `V1_SPEC.md:9`, IMPLEMENTATION_PLAN and DECISIONS P-12 are not in this diff. That is the docs stage, still pending.

## Gate

My gate can close once D008 reports a passing full build (no new lint errors, host tests green) with the before and after fingerprints both matching `4399466f…`. Findings 1 and 2 need a decision first, fix or accept. If finding 1 is fixed, I'd re-review only `WeeklyPlannerScreen.kt` and the build would need to run again. Visual and device acceptance stays with the dayflow-ui-review pass; this source review does not cover it.
