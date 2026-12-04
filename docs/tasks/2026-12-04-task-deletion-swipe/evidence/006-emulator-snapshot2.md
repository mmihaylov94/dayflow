# Evidence 006: emulator acceptance on repaired snapshot b7341966

Coordinator, dayflow-ui-review skill, 2026-12-04 (local ~20:42-20:49). Device: emulator-5554, AVD Pixel_8, Android 16, 1080x2400, gesture navigation. APK from D015 build of fingerprint b734196691519eabb5cb773dd22788e54261fa193cb0b9374ae55f8200b3a060 (written 20:40:48), installed with `adb install -r`. Airplane mode remained on from evidence 003 throughout. Only disposable "ZZ ..." tasks were used; pre-existing tasks were unchanged at the end (Work Tasks 1/3, Personal Development 0/1, Events 0/1, as at start). Screenshots in .dayflow/ui-deletion/ (ignored).

Evidence 003 remains valid for the editor trash button, dialog content and colours (light/dark), Cancel/Back/outside retaining edits, and editor delete with an invalid draft: the repair delta did not touch TaskEditorScreen, DeleteConfirmationDialog, App or the repository (reviewer D016 concurs).

| Check | Result |
| --- | --- |
| Vertical swipe over rows scrolls the list (row moved 2209 -> 1895), no action | Pass |
| Mostly-vertical diagonal drag starting on a row scrolls (1768 -> 2082), no action | Pass |
| Short drag 300 px (~28%) left and right: no dialog, no completion, rows back at rest (text x=158) | Pass |
| Fast short flick 200 px in 40 ms, both directions: nothing | Pass |
| Abandoned drag past 40% then back under threshold before release, both directions: nothing | Pass |
| Row tap opens "Edit task"; Cancel returns | Pass |
| Checkbox completes (1 of 3) and reopens (0 of 3) | Pass |
| Left-to-right swipe completes with no dialog; repeat on completed task leaves it completed | Pass |
| Right-to-left swipe opens "Are you sure you want to delete?" | Pass |
| Dialog survives rotation to landscape and back; Cancel leaves row at rest | Pass (rotation settings restored: accelerometer_rotation=1, user_rotation=0) |
| Drag starting at the left edge (x=2) or right edge (x=1078): system Back gesture took it and Dayflow left the foreground; no swipe action fired (task unchanged after relaunch) | Known limit (P-15), as documented |
| Swipe-delete confirm, editor delete, swipe-delete: tasks removed, counts update (1/2, 0/1, "Random, no tasks") | Pass |
| Offline cold restart (airplane on, force-stop, COLD launch): all deleted tasks absent, other tasks intact | Pass |
| Post-delete checkbox flicker (review finding 2) | Not observable at adb/screenshot granularity (row already gone 150 ms after confirm, 19-just-after-confirm); state covered by host tests |

Device state restored: airplane mode disabled, night mode off, auto-rotate restored. An unrelated system prompt ("Allow Android Accessibility Suite to send you notifications?") appeared in its own task during the session; it was left unanswered (not Dayflow's, not touched).

Not run on device: failure/Retry paths (cannot be induced; host-tested), TalkBack pass, large text.
