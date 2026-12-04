# Evidence 003: emulator acceptance on snapshot 543589ad (pre-repair)

Coordinator, dayflow-ui-review skill, 2026-12-04 (local time ~20:26-20:34). Device: emulator-5554, AVD Pixel_8, 1080x2400, gesture navigation (navigation_mode=2). APK: apps/mobile/androidApp/build/outputs/apk/debug/androidApp-debug.apk from D009 build of fingerprint 543589adef02a5f7f98fc6312ad7a87feae0bb2f714c982e5b30b69558ff200a, installed with `adb install -r` (no data cleared). Pre-existing tasks on the emulator were left untouched; only disposable "ZZ ..." tasks in Random were created, edited and deleted. Screenshots: .dayflow/ui-deletion/ (ignored, not committed). Driven with adb input/motionevent and uiautomator dumps.

| Step | Result | Evidence |
| --- | --- | --- |
| New-task editor has no delete control | Pass: dump has no "Delete task" | 02-new-editor |
| Existing-task editor: red trash directly below Week field, label "Delete task" | Pass: node content-desc "Delete task" at [74,1467][137,1530], below Week row [42,1299][459,1362]; red | 04-editor-existing |
| Dialog content | Pass: only "Are you sure you want to delete?", "Cancel" text button, filled primary "Delete" | 05-editor-dialog-light |
| Cancel / Back / tap outside keep editor and unsaved edits (blank title "0 / 200", notes "unsaved note") | Pass for all three | dumps |
| Confirm with blank title deletes original task, returns to current week, counts update (Random 0/5 -> 0/4) | Pass | 06-after-editor-delete |
| Right-to-left held drag reveals red trash at right edge on neutral background | Pass | 07-swipe-left-reveal |
| Release past threshold: row back at rest, task listed, same dialog | Pass | 09-swipe-left-dialog |
| Cancel: row stays at rest, task kept; second swipe + Delete removes it (Random 0/3) | Pass | 10-swipe-cancel, dumps |
| Left-to-right drag reveals primary checkmark at left edge; release completes with no dialog (1 of 3), task reorders as completed | Pass | 11-swipe-right-reveal, 12-swipe-right-done |
| Repeat left-to-right swipe on completed task: stays completed, no message | Pass | dump |
| Checkbox reopens it (0 of 3) | Pass | dump |
| Dark theme: Delete filled primary; trash pale theme-error red | Pass | 13-editor-dark, 14-dialog-dark |
| Offline restart: airplane mode on, force-stop, cold start: deleted tasks still absent | Pass | 15-after-offline-restart |

Not yet run on this snapshot (deferred to the post-repair build because repair changes SwipeActionRow): short/abandoned drags, fast short flick, vertical scroll over rows, row tap to edit, checkbox tap without swipe, screen-edge drags, rotation with dialog open. Failure/Retry paths are host-tested only (cannot be triggered on device).
