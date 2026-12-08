F001 repair round 1, after the independent review: `follow-ups/F001/agents/020-reviewer-result.md` and `decisions/001-review-dispositions.md`.

1. **Minor 1: the sheet guards miss the drag handle and inset strip.**
   - In `WeekPickerDialog.kt` and `WeekChooserSheet.kt`, move the guard installation from the content column to `ModalBottomSheet(modifier = Modifier.shortcutGestureGuard(gestureGuard), …)`. The guard must come first in the modifier chain, if the sheet already takes a `modifier`.
   - It then wraps the Surface, including the drag handle and the inset padding. Check that the CompositionLocal still reaches the content, and that no double guard is left in the window.
   - Confirm in Material3's `ModalBottomSheet` source, or by reasoning, that the `modifier` is on the sheet Surface, not the scrim, and that the sheet's own drag still works with one finger.
2. **Nit: the KDoc.** Make the KDoc at `PlannerGestures.kt` around lines 116–117 and 263–265 accurate. It should name what each guard covers and that the scrims are not covered.

**Ownership:** `PlannerGestures.kt` (KDoc only, unless the fix needs more), `WeekPickerDialog.kt` and `WeekChooserSheet.kt`. Do not edit tests.

**Checks.** You are the only runner until you report. From `apps/mobile`, run `./gradlew.bat :composeApp:checkSharedSources :composeApp:assembleAndroidDeviceTest`. Also run `GestureGuardAcceptanceTest`, `PlannerShortcutsAcceptanceTest` and `WeekPickerSemanticsAcceptanceTest` on `emulator-5554` with the rebuilt test APK. The emulator is now on gesture navigation; that is fine for these tests. Do not clear data.

**Report:** the change, the commands and results, and anything you could not confirm.
