# Device route 002: emulators API 36 and API 26

- **Runner and devices.** The coordinator ran this with adb and uiautomator automation on 2026-12-06 (device clock EET). Devices:
  - `Pixel_8`, emulator-5556, API 36.
  - `Dayflow_API_26`, emulator-5554, Android 8.0, the minimum supported version.

  The owner's physical phone was connected but not used.
- **Builds.**
  - Main flows: the debug APK of the frozen snapshot `73511121…f5d05f`, built by D010.
  - Repair round 1 and API 26: the debug APK of host check D017 (repair round 1, 1218 host tests), `.dayflow/apk/lists-repair1-debug.apk`. It was installed with `install -r` over the existing data each time.
- **Baselines.**
  - Before the upgrade, the API 36 emulator held the v4 trial-readiness data built from `main` `2885467` (`.dayflow/apk/main-2885467-v4-debug.apk`): 9 tasks and 2 series rows, including a split weekly chain, deadlines, notes, reminders and completed rows.
  - The API 26 emulator held schema v3 data with 2 tasks.
- **Where the files are.**
  - Database checks used `run-as app.dayflow sqlite3` after a force-stop.
  - The text dumps are in the ignored `.dayflow/device/`.
  - Downscaled screenshots are in [device/](device/). The full set is in `.dayflow/device/shots/`.
- **No device data was cleared.** Restored afterwards: font scale 1.0, light theme, auto-rotate.

## Results

| Check | Result | Evidence |
| --- | --- | --- |
| **Upgrade v4 → v5, API 36** (AC-73) | **Pass.** `install -r` over the v4 data, then a cold launch. `user_version` is 5, and a full `select *` of `tasks` and `task_series` is byte-identical to the baseline. The four Lists tables and four indexes exist and are empty. | `.dayflow/device/v4-baseline.txt`, `v5-after-upgrade.txt`, `v5-schema.txt` |
| **Upgrade v3 → v5, API 26** (AC-73) | **Pass.** Both tasks keep every column value. The only change is the new empty `reopened_at` from v4, and `user_version` is 5. | `.dayflow/device/a26-before.txt`, `a26-after.txt` |
| **Entry** (AC-57) | **Pass.** The fourth "Lists" chip appears after History. Lists opens, Back returns to the same week, and a cold launch opens the planner. | `device/01-week-lists-chip.png` |
| **AC-76, groceries example, API 36** | **Pass.** Steps:<br>1. Created "Usual groceries" as a Shopping list. Quick-add with Enter added bread, eggs and yogurt and kept focus.<br>2. Start shopping trip opened preparation with all three selected. Tapped yogurt ("yogurt, skipped for this trip") and added the extra coffee ("Just this trip"). Start shopping showed only bread, eggs and coffee. Bread went to "Bought (1)".<br>3. Closed Dayflow from Recents and force-stopped it (no process). The database held `in_progress` with bread bought, yogurt skipped and coffee as an extra.<br>4. On reopen, the planner came first. The overview showed "Shopping list · 3 items · Trip in progress", and opening the list landed on the same trip.<br>5. **Also rebooted the emulator**; the same trip resumed.<br>6. Finish trip asked "2 items not bought." After confirming, `checklist_trips` and `checklist_trip_items` were empty, and the list kept bread, eggs and yogurt with unchanged IDs and no checks.<br>7. A second trip preselects bread, eggs and yogurt, none bought, with no coffee. `tasks` count stayed 9, with 0 grocery titles. | `device/03`–`15-*.png`, `.dayflow/device/ac76-before-reopen.txt`, `ac76-second-trip.txt` |
| **AC-76, API 26** | See the section below. | `device/a26-*.png` |
| **AC-77, roadmap example, API 36** | **Pass.** Steps:<br>1. Created "Dayflow features" (List, preselected) and added "Dark mode toggle" and "Export to CSV".<br>2. Row menu, Schedule as task, Work Tasks, then the week chooser "Schedule in week". Chose Next week (7 – 13 Dec 2026) and tapped Schedule.<br>3. The snackbar read "Scheduled in 7 – 13 Dec 2026" with Show, and the item showed "Scheduled · 7 – 13 Dec 2026".<br>4. Tasks went from 9 to 10. The one new row has the item's title, `work_tasks`, week `2026-12-07` and no notes, deadline, series or reminder, and the item links to it. "Export to CSV" stayed unlinked and is not in the planner.<br>5. Completing the task in the planner (Work Tasks "1 of 1 completed") moved the item, checked, into "Done (1)". Reopening it in the planner brought it back unchecked with `reopened_at` set.<br>6. From the list side, checking the item completed the task and unchecking reopened it. | `device/16`–`28-*.png`, `.dayflow/device/ac77-*.txt` |
| **Duplicate scheduling** (AC-63) | **Pass.** A linked item's menu offers "Open task" instead of "Schedule as task". It opened the existing task's editor over Lists, and Back returned to the list. The task count stayed at 10. | `device/23-open-task-editor.png` |
| **Linked deletion** (AC-65) | **Pass, both directions.**<br>- Deleting the linked task from its editor (D-30 dialog, unchanged) kept "Dark mode toggle" on the list, unlinked with no week label. Tasks went from 10 to 9.<br>- Scheduling "Export to CSV" and then deleting the item showed "Are you sure you want to delete? The scheduled task stays in your planner." Afterwards the task remained, unchanged. | `device/33`, `34-*.png`, `.dayflow/device/linked-delete.txt` |
| **Import** (AC-71) | **Pass.** "Add from tasks" grouped tasks by week, newest first. The row already on the list read "Select “Dark mode toggle”, already on the list". Selected two identical "Weekly stretch plus", "Dark mode toggle" and "Quarterly report", then tapped "Add 4 to list". Result: "Added 2 items, 1 already on the list"; the two identical titles became one item. A full `select *` of `tasks` and `task_series` before and after is identical. | `device/30`, `31-*.png`, `.dayflow/device/before-import.txt`, `after-import.txt` |
| **200% text and dark theme** (AC-75) | **Pass with a cosmetic note.** The overview, trip preparation and shopping are readable and every control is reachable. "Change items" wraps to two lines next to "Finish trip". | `device/36`, `37-*.png` |
| **Landscape with keyboard, before the fix** (E1) | **Fail** on the frozen snapshot. At 100% and 200% text, the pinned "Add extra" plus two buttons filled the height and hid the header and list; at 200% the buttons were clipped. This became repair finding E1 (`reviews/002-code.md`). | `device/38`, `39-*.png` |
| **Landscape with keyboard, after the fix** (E1) | **Pass**, on the repair round 1 build. While the keyboard is open, only the field shows under the header. In portrait the buttons are hidden while the keyboard is open and return when Back closes it. **Limitation:** in landscape with the keyboard open, no list rows fit under the header and field. | `device/40-landscape-keyboard-fixed.png`, `device/42`, `43-*.png` |
| **Offline** (AC-74) | **Pass.** The merged debug and release manifests request only `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `SCHEDULE_EXACT_ALARM` and the AndroidX `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. There is no `INTERNET`. | `androidApp/build/intermediates/merged_manifest/*/…/AndroidManifest.xml` |

## AC-76 on API 26

**Pass**, on the repair round 1 build, after the v3 → v5 upgrade.
- I created "Usual groceries" as a Shopping list with bread, eggs and yogurt.
- On this slow emulator, `adb input text` dropped the last keystrokes of the name ("Usual grocer"). I corrected it with the row menu's Rename, and the rename was saved.
- Start shopping trip: I skipped yogurt ("yogurt, skipped for this trip"), added coffee ("coffee, selected for this trip, just this trip"), tapped Start shopping and checked off bread ("Bought, 1 item").
- Force-stop left no process. The database held `in_progress` with bread bought, yogurt skipped and coffee as an extra.
- On reopen, Lists and then the list landed on the same trip. Finish trip and confirm deleted it.
- A second trip has bread, eggs and yogurt selected, unbought and with no coffee. The `tasks` count is still 2, with 0 grocery titles.
- That second trip was finished afterwards, so no trip is left open.

Evidence: `device/a26-01`–`05-*.png` and `.dayflow/device/a26-ac76.txt`. The API 26 run did not include a reboot; the reboot resume was shown on API 36.

## Observations

- Right after the reboot, the API 36 emulator showed "System UI isn't responding" (emulator start-up load, not Dayflow). Tapping Wait cleared it.
- During automation, two Back presses from the trip went past the overview to the week, as designed. Text typed next then went to the planner and changed the shown week to October. A database check showed no write. This was an automation slip, not an app defect.
- One uiautomator tap on an import row did not register during recomposition, and it was repeated.

## Not done on a device

- A spoken TalkBack walkthrough (deferred by the owner, as for v1.1). The spoken names were read from the accessibility tree only.
- Reminder cancellation when a linked item with a reminder is checked from a list. This is covered by host tests (the complete path is the planner's own), not exercised on a device.
- A 360 dp-wide device. The emulators are 411 dp (API 36) and the API 26 default.
- A Checklist (packing) run on a device. Its wording is host-tested (`ListsRowsTest`), and the reviewer read the code.
