# Test writer resume (D014, W-tests, repair round 1)

Review [agents/012-reviewer-result.md](012-reviewer-result.md), dispositions
[decisions/003-review-dispositions.md](../decisions/003-review-dispositions.md), implementer repair
[agents/013-implementer-repair-result.md](013-implementer-repair-result.md). You are now the sole Gradle/device runner;
test source sets only.

1. Add tests for the repairs:
   - Host: `swipeTurn(dx)`.
   - Device: remove a row, focus the trailing "Add subtask" field, press IME Next, assert focus is on neither Undo nor a
     trash button (AC-TF60); after a removal focus still reaches the next trash button (AC-TF57).
   - Device: during a held horizontal drag the arrow in the drag direction has `SwipeHighlighted = true` (Weekly header
     from header and from panel; week picker; date calendar only when that arrow is enabled; chooser), and it clears on
     release and on cancel.
   - Device: a second removal and a repeated Undo of the same title each update `PlannerTestTags.ANNOUNCEMENT`
     (assert the clear-then-set sequence or the final content as far as the test framework can observe it).
2. Run host tests (`:composeApp:testAndroidHostTest`), build the device-test APK, and then run the WHOLE androidDeviceTest
   suite (all classes, not only the new ones) on `emulator-5554` (Pixel_8, API 36) with the README's instrument
   method. Do not clear data of any non-test install.

Fix test-side mistakes only; report product defects separately with evidence. Report exact commands, per-suite counts
(pass/fail/skip), changes, and defects.
