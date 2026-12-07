# Device acceptance (coordinator, 2026-12-07)

These are **device observations only**. The host-test evidence is separate: `agents/018-test-writer-result.md` covers 1373 tests on snapshot 232adb8a, and `evidence/006-d026-full-report.md` covers 1402 tests on snapshot 47dc4929.

## Setup

- **Build.** APK `.dayflow/apk/nct-47dc492-v6-debug.apk` (sha256 `c1afc301…c196`), built by D026 from snapshot `47dc4929…115a`. The device-test APK `.dayflow/apk/nct-47dc492-androidTest.apk` comes from the same build.
- **Emulators.** `emulator-5554` runs Android 8.0 (API 26) and `emulator-5556` runs Android 16 (API 36), both at the system time zone (EET).
- **Device clock.** Mon 7 Dec 2026, so the current week is 7 to 13 Dec 2026.
- **The connected physical phone was never targeted.** Every command used an explicit emulator serial.
- **Baseline.** Each emulator already ran the v5 APK from main `5292be1` (`.dayflow/apk/main-5292be1-v5-debug.apk`) with seeded data.
- **Backups.** Before the upgrade I force-stopped the app and copied its v5 database files to `.dayflow/nct-device/v6/<serial>-pre/`. The post-upgrade copies are in `<serial>-post/`.

## 1. In-place upgrade v5 to v6 (AC-86, AC-101)

I ran `adb install -r` with the v6 APK over the v5 app, with no uninstall and no data clearing, then launched the app. `.dayflow/nct-dbcmp.py` compared every v5 column of the six v5 tables before and after the upgrade (`evidence/008-upgrade-compare.txt`).

| | API 26 | API 36 |
| --- | --- | --- |
| `user_version` | 5 → 6 | 5 → 6 |
| Rows in tasks / series / lists / items / trips / trip items | 2 / 0 / 1 / 3 / 0 / 0, all identical | 10 / 2 / 3 / 9 / 1 / 3, all identical |
| List kinds | `shopping` → `checklist` | `shopping` → `checklist`; `list` and `checklist` unchanged |
| `content_mode` | `notes` on all rows | `notes` on all task and series rows |
| New checklist tables | empty | empty |
| Deadline outside its week (grandfathered, C-1) | 1 row kept (Read trial chapter: week 30 Nov, due 7 Dec) | 2 rows kept |

- The legacy trip on API 36 (1 trip with 3 items) is byte-identical after the upgrade and is not shown anywhere in the UI (C-2).
- Grandfathered rows display "7 Dec" in the Weekly and Review views, with the spoken label "Due Monday 7 December, outside this week". Screenshots: `screens/36-header-previous.png`, `screens/26-header-previous-grandfathered.png`.

## 2. Automated device tests on the final APK

`evidence/009-device-instrument.txt` (via `am instrument -e class …`; the test package was uninstalled afterwards):

| Class | API 36 | API 26 |
| --- | --- | --- |
| NavigationSemanticsAcceptanceTest | OK (6) | OK (6) |
| HeaderSemanticsAcceptanceTest | OK (3) | OK (3) |
| CompactRowAcceptanceTest | OK (4) | OK (4) |
| MondayFirstDatePickerAcceptanceTest | OK (5) | OK (5) |

## 3. Manual walkthrough, API 36

I drove these flows with `adb input` and checked them in `uiautomator` dumps, screenshots and `run-as … sqlite3` queries.

**Navigation and header**
- **Weekly.** It is the default screen. The bar shows Inbox, Weekly (selected) and a disabled right slot ("Unavailable"); tapping that slot changed nothing.
- **Header (AC-83).** The label under the range reads "Current week", "Next week" or "Previous week", and a distant week shows the range only. Tapping the range returned to the current week. Screenshots: `36-weekly-current`, `36-header-next`, `36-header-previous`, `36-header-distant`.
- **Profile menu (AC-80).** It lists Lists, Completion history, Review unfinished tasks, Categories and Profile settings. Categories and Profile settings are greyed out, and tapping Categories did nothing. Back closed the menu without navigating. Screenshot: `36-profile-menu`.
- **Back and week (AC-79, AC-81).**
  - Starting from next week (14 to 20 Dec), the path Profile → Lists → Usual groceries, then Back, Back, returned to Weekly on 14 to 20 Dec.
  - Switching to the Inbox tab and back to Weekly kept 14 to 20 Dec, and so did Back from Inbox.
  - An editor opened from Inbox closed back to Inbox.
- **Show guard (AC-104).** While "Moved 1 task … Show" was visible, opening an editor dismissed the snackbar, and the week did not change.

**Inbox and deadlines**
- **Inbox create (AC-79).** "Add to Inbox" saved a task with no week, and the Inbox picker was unbounded. The row shows "Fri 18 Dec". Screenshot: `36-inbox-row`.
- **Inbox schedule conflict (AC-98).**
  - Scheduling into 7 to 13 Dec showed "Deadline Fri 18 Dec is outside 7 – 13 Dec 2026." with Choose date, Clear deadline and Cancel.
  - Cancel returned to the chooser and wrote nothing.
  - Choose date offered only 7 to 13 Dec, preselected Fri 11 Dec (the same weekday), and saved Thu 10 Dec. In the database: week 2026-12-07, due 2026-12-10. Screenshots: `36-inbox-conflict-dialog`, `36-inbox-choose-bounded`.
- **Deadline regression (AC-95, AC-96).**
  - In the week 30 Nov to 6 Dec, the due-date picker disables Mon 7 Dec and 8 Dec, while 1 to 6 Dec are selectable (`36-regression-week30nov-picker-dec`).
  - In 7 to 13 Dec, Mon 7 Dec is selectable and 14 Dec onward is disabled (`36-task-picker-bounded`).
- **Editor week change (AC-97).** Moving "Pay invoice" (due Thu 10 Dec) to 14 to 20 Dec showed "Deadline Thu 10 Dec is outside 14 – 20 Dec 2026." on the Due date row, and Save was blocked. After Discard, the database still had week 2026-12-07, due 2026-12-10. Screenshot: `36-editor-week-conflict`.
- **Bulk move with a reminder (AC-99, AC-109, C-4).**
  - In Review I selected "Quarterly report" (due 7 Dec, reminder 6 Dec 11:55, grandfathered) and "F1 Task B" (no deadline), then chose Move 2 → 14 to 20 Dec.
  - One dialog appeared: "1 task has a deadline outside 14 – 20 Dec 2026.", "Reminders move with their deadlines.", "Use the same weekday in 14 – 20 Dec 2026", "Clear deadlines" and Cancel.
  - Cancel left both rows byte-identical, including `updated_at`.
  - "Use the same weekday" then stored Quarterly report as week 14 Dec, due 14 Dec, reminder 13 Dec 11:55. F1 Task B moved with its reminder unchanged. Screenshot: `36-bulk-conflict-dialog`.

**Walkthrough (AC-94)**
- **First task.** I created "Thursday shop" (Shopping) in Checklist mode with the "Usual groceries" template. All three items were preselected; I unticked yogurt and added the one-off "coffee". The preview read "Will attach (3): bread, eggs, coffee". With due Thu 10 Dec, the row shows "Thu" and "Checklist · 0/3". Screenshots: `36-checklist-editor-preview`, `36-weekly-checklist-row`.
- **Progress and completion.**
  - Ticking bread stored it immediately.
  - Closing the editor, force-stopping and relaunching kept "Checklist · 1/3".
  - After reopening, ticking eggs and coffee completed the task: `completed_at` was set once, every item was checked, and only the last-ticked item was flagged as ticked by completion (I1). Screenshot: `36-checklist-task-bread`.
- **History.** Completion history lists "Thursday shop" once, under Today.
- **Second task.** "Weekend shop" from the same template offered bread, eggs and yogurt, all preselected and unchecked, with no coffee. The database shows six distinct item ids across the two tasks, and Thursday's ticks are untouched.

**Lists**
- **Linked List (AC-84).** In "Dayflow features", "Schedule as task" put "Dark mode toggle" into 7 to 13 Dec as a linked task.
  - Checking the item completed the task, and unchecking it reopened the task (`reopened_at` set).
  - The item menu now offers "Open task".
- **Reminder cancelled through the link (AC-108).**
  - I set a reminder on the linked task for Tue 8 Dec 09:00, and `dumpsys alarm` showed it.
  - Checking the List item completed the task. The 09:00 alarm disappeared from `dumpsys alarm`, and its entry left `app.dayflow.reminders.scheduled.xml`. No notification was posted.
- **Non-shopping checklist (Packing).** I made "Weekend trip" (Events) from the "Packing" template with a subset (Test 1 and Test 3). It was stored as 2 unchecked items.
- **Mode switch (U-2, AC-93).**
  - On "Weekend trip", I ticked one item, switched to Notes, typed a note and pressed Save. The app asked "Remove the checklist? 1 of 2 items are checked." with Keep editing and Remove and save.
  - Keep editing wrote nothing, and switching modes kept both the checklist (with its tick) and the note.
  - Discard left the stored checklist intact. Screenshot: `36-u2-remove-checklist`.

**Layout (AC-102, AC-106)**
- **360 dp and 200% text** (`wm density 480`, `font_scale 2.0`):
  - The 50-character title wraps to three lines with "Fri" fully visible at the trailing edge (`36-360dp-200pct-weekly`). `adb input text` cut the typed title to 50 characters; the app accepts 200.
  - The header range breaks after the dash.
  - The Profile menu, Lists, a Checklist template and the Inbox are all usable.
  - In the editor in Checklist mode with the one-off field focused and the keyboard shown, the field and Save stay visible after scrolling.
- **Dark mode:** Weekly, the editor and the Profile menu are legible (`36-dark-360dp-200pct-weekly`).
- **Landscape at 200%, with the keyboard shown** (`mInputShown=true`): the focused one-off field, Cancel and Save stay visible (`36-landscape-200pct-editor-keyboard`).
- **Settings restored:** density 420, font scale 1.0, night mode off and auto-rotate on, all checked afterwards.

## 4. Manual walkthrough, API 26 (Android 8.0)

- **Navigation.** Weekly, the bar, and the Profile menu with its two disabled entries (`screens/26-profile-menu.png`).
- **Walkthrough.**
  - "Thursday shop" was created from "Usual groceries" (bread and eggs plus a one-off coffee), due Thu. The row shows "Thu" and "Checklist · 0/3" (`26-weekly-checklist-row`).
  - Ticking bread, closing, force-stopping and relaunching showed "1/3".
  - Ticking eggs and coffee completed the task once (database), and it appears in History.
- **Grandfathered row and regression.** The grandfathered row shows "7 Dec", spoken "outside this week". In the week 30 Nov to 6 Dec the picker disables 7 and 8 Dec.

## Observations and limits (not defects of this change unless stated)

- **uiautomator enabled state.** Its dumps report `enabled=true` on the text nodes of disabled Compose items (the bar slot, Categories, Profile settings, and the Today/Tomorrow chips outside the week), because the merged clickable node isn't exposed. The disabled semantics are established by `NavigationSemanticsAcceptanceTest` (`assertIsNotEnabled`) and the bounded-picker device test, not by these dumps.
- **Keyboard mode.** On both orientations the emulator keyboard appeared as a compact floating toolbar, not a full-height keyboard, so the full-height case was not exercised.
- **FAB overlap.** At 200% text and 360 dp, the floating Add button partly covers a category header's add button until the list scrolls. This is a pre-existing layout pattern and was not compared against the v5 build.
- **Landscape editor header.** In landscape, the editor's app bar begins about 132 px from the left edge, beside the status bar inset. This was not compared against the v5 build.
- **Unreproduced back press.** Once, a Back press while no text field was focused (after `adb input text` with nothing focused) left the app on Weekly instead of Inbox. I could not reproduce it: a later Back from the Inbox editor returned to Inbox. Recorded as unexplained harness input, not as a defect.
- **Not done:** spoken TalkBack (deferred by the owner); the stale-state cases (AC-105) on a device, which are covered by host tests only; and the time-zone, DST and notification-denial behaviour, which remain host-tested only.

## Data left on the emulators

The test tasks, the linked "Dark mode toggle", and the moved Quarterly report and F1 Task B remain in the emulators' app data. The pre-upgrade v5 databases are kept under `.dayflow/nct-device/v6/`.
