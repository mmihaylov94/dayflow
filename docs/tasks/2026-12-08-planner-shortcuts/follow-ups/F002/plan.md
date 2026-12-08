# F002 plan

## Finding

**B1.** In the week picker, the compact week chooser and the date calendar dialog, a second finger outside the guarded nodes does not cancel a month or week swipe. That covers the blank strip beside the sheet drag handle, a sheet's top inset and the dimmed backdrop (scrim). When the first finger lifts, the period can step. The second finger's release on the backdrop can also dismiss the picker. This is F001 limitation P-34 (35).

## Acceptance

- A second finger anywhere in the picker window, before or after the swipe is claimed, cancels the pending or active shortcut at once and clears the swipe tint. That includes the strip, the top inset, the backdrop, the handle and the content.
- Both fingers are then ignored until all have lifted.
- In either release order, the picker stays open, with the same displayed period and the same selection.
- The next one-finger swipe steps exactly once.
- Preserved behaviour:
  - a one-finger backdrop tap still dismisses;
  - the handle still drags the sheet, and its tap still collapses or dismisses as before;
  - Android Back still closes the picker;
  - the main-window guard and the F001 behaviour are unchanged.
- The approved prototype is the interaction reference. A second contact ends tracking. The prototype lets a pre-slop click through; the owner's F001 instruction to cancel before the claim stays in force.

## Approach (implementer to confirm against the code)

Guard the whole picker window, not only nodes inside it.
- The sheets and the date dialog are separate Android windows. The scrim is a sibling of the sheet Surface, and Compose offers no modifier slot at the window root.
- **Preferred:** an Android-only hook (expect/actual; `commonMain` stays free of Android SDK imports for `checkSharedSources`) that observes the picker window's touch stream at its root. For example, wrap the dialog window's `Window.Callback.dispatchTouchEvent`, found through `LocalView`/`DialogWindowProvider`, and report a second pointer down to the window's `ShortcutGestureGuard`.
- When the guard cancels, the hook swallows the rest of the gesture for that window: it sends `ACTION_CANCEL` once to the original dispatch, then drops events until `ACTION_UP`. Neither the backdrop nor the handle sees a release.
- With one finger, every event passes through untouched.
- The existing Compose guard keeps working inside the window; nested installs must not double-count.
- An equally robust pure-Compose alternative is acceptable if the implementer finds one.

## Ownership

- **Implementer (W-impl):** `planner/PlannerGestures.kt`, `WeekPickerDialog.kt`, `WeekChooserSheet.kt`, `DateCalendar.kt`, and new `commonMain`/`androidMain` files for the window hook.
- **Test writer (W-tests):** `androidDeviceTest/.../GestureGuardAcceptanceTest.kt`, `GestureSupport.kt`, and a new test file if needed.
- **Docs (W-docs):** `V1_SPEC.md` (AC-TF63), `DECISIONS.md` (D-74, P-34 35), `DESIGN.md`, `ARCHITECTURE.md`.
- **Coordinator:** reproduction, F002 audit, verification evidence and delivery.

## Steps and checks

1. **Coordinator.** Reproduce on 855b689 on the Pixel_8 emulator (API 36) with real multitouch injection (`sendevent`): the week picker strip and backdrop, the chooser strip and backdrop, and the date dialog backdrop.
2. **Test writer, red.** Device tests that inject real window-level multi-pointer input (for example `UiAutomation.injectInputEvent`) on the actual strip and backdrop, for the week picker, chooser and date dialog. They cover contact before and after the claim, both release orders and recovery on the next swipe. Run them on 855b689 and record which fail.
3. **Implementer.** The window guard, as above.
4. **Test writer, green.** Run `GestureGuardAcceptanceTest` and the new tests on API 36 and API 26, plus `PlannerShortcutsAcceptanceTest`, `DateCalendarAcceptanceTest` and `WeekPickerSemanticsAcceptanceTest` on API 36. Host tests follow.
5. **Reviewer (W-review).** Independent review of the fix and tests, with up to 2 repair rounds.
6. **Docs (W-docs).** Resolve P-34 (35) in the docs against the new evidence.
7. **Coordinator.** Final host tests, `checkSharedSources`, `assembleDebug` and full `build`, then the outcome. Return PR #25 to draft before the push, commit with the F001 post-push audit, update the PR body, wait for current-head CI and mark the PR ready.
