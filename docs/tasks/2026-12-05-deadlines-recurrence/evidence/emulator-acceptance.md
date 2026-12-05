# Emulator acceptance

Device: emulator-5554 only (Android 16 userdebug, 1080×2400 at 420 dpi, en-US, Europe/Kiev). The attached physical device was not used. App data was never cleared and the app was never uninstalled. Run by the coordinator following the dayflow-ui-review steps. Screenshots: [screenshots/](screenshots/) (selected) and ignored scratch `.dayflow/deadlines-ui/` (all).

## Pass 1: snapshot 002 APK (2026-12-05 21:54–22:12 EET)

| # | Scenario | Result |
|---|---|---|
| 1 | Upgrade in place v1 → v2 (`install -r` over the v1 app) | Pass: every v1 task kept with no deadline; compact header; no overview |
| 2 | Editor with the keyboard open | Pass: Cancel and Save stay pinned above the keyboard |
| 3 | Task assigned to next week and due today: found in the overview, edited from it, completed from it | Pass: overview "Due today, 1 task"; this week's Work Tasks count stays 1/3; next week 0/1 → 1/1; the overview hides when empty; the browsed week is preserved after editing |
| 4 | Header return target and accessible names | Pass: "7 to 13 December 2026, Return to current week" and "30 November to 6 December 2026, current week"; tapping the range on the current week does nothing; clickable arrows are 125 px (48 dp) |
| 5 | Cold start with a task due today | Pass: overview visible at the top |
| 6 | Repeat chosen without a due date | Pass: "Choose the first due date" picker; rule text "Repeats every Saturday" before Save |
| 7 | Saturday weekly task completed on Sunday (clock set to Sun 6 Dec 10:00, automatic time off) | Pass: the app refreshed on the time change; "Overdue (1)" row with "Overdue · 5 Dec"; completed on Sunday; 12 Dec and 19 Dec each appear exactly once |
| 8 | Edit one occurrence ("This occurrence") | Pass: only 19 Dec renamed; 12 and 26 Dec unchanged |
| 9 | Stop repeats ("This and following" from 26 Dec) | Pass: 26 Dec kept as the last occurrence; 2 and 9 Jan gone; the completed 5 Dec and the 12 Dec occurrences kept |
| 10 | Header across New Year | Pass: "28 Dec 2026 – 3 Jan 2027" |
| 11 | Header at 200% text | Pass: the current-week range wraps between the dates; another week fits on one line with the return icon |
| 12 | Offline restart (airplane mode, force-stop, relaunch) | Pass: rows persist |
| 13 | Time-zone change in the foreground (local date moves to Mon 7 Dec) | Pass: the header becomes "7 to 13 December 2026, current week" without a restart |

Defect found: UI-1. When the overview appeared while the list was at the top (after a save or a date change), it was inserted above the anchored first row and scrolled out of view. Recorded as R-10 and fixed in repair round 2.

## Pass 2: snapshot 003 APK (2026-12-05 22:20–22:26 EET)

| # | Scenario | Result |
|---|---|---|
| 14 | Upgrade in place v1 → v2 on the final schema. The v1 database was rebuilt from the 23 rows that existed before pass 1 (`1.json` statements, v1 identity hash, user_version 1, byte-checked on the device) and the snapshot 003 APK was installed over it | Pass: user_version 2, identity hash 00082b74…7168, integrity ok; all 23 v1 rows field-for-field identical; no due dates or series |
| 15 | R-10: save a task due today with the list at the top | Pass: "Due today, 1 task" visible at the top after Save |
| 16 | Many due tasks: five due today | Pass: three shown, then "Show all 5", which expands all five inline; this week's Work Tasks count 1/8 |
| 17 | Many due tasks at 200% text | Pass: readable; the header wraps between the dates |
| 18 | `HeaderSemanticsAcceptanceTest` (`am instrument`, test APK installed with `-t` and uninstalled afterwards) | Pass: OK (3 tests) |

## Pass 3: snapshot 004 APK (2026-12-05 22:31–22:37 EET)

Installed with `install -r` over the pass-2 data (schema unchanged, identity hash 00082b74…7168).

| # | Scenario | Result |
|---|---|---|
| 19 | R-13: with the list at the top and no overview, edit an existing task to be due today and save | Pass: "Due today, 1 task" visible at the top when the editor closes |
| 21 | R-10 same-screen path: with the list at the top, complete the only due task from the overview (overview hides), then reopen it from its category row | Pass: "Due today, 1 task" reappears at the top without leaving the screen |
| 20 | Weekly task created with a first due date of tomorrow (Sun 6 Dec) | Pass: "Repeats every Sunday"; the current week shows "Due Sun 6 Dec"; next week shows exactly one occurrence, "Due Sun 13 Dec" |

## Screenshots
| File | Shows |
|---|---|
| 00-v1-before-upgrade.png | v1 app before the upgrade (pass 1) |
| 01-current-week.png | Current week with the due overview (snapshot 004) |
| 02-other-week.png | Another week with the return icon and a due label (snapshot 004) |
| 03-recurring-editor.png | Recurring-task editor with the rule text (snapshot 004) |
| 04-editor-keyboard.png | Editor with the keyboard open (pass 1) |
| 05–07 | Five due tasks: collapsed, expanded, at 200% text (pass 2) |
| 08-header-200pct-other-week.png | Header at 200% text on another week (pass 1) |
| 09-overdue-sunday.png, 10-next-saturday-once.png | Saturday task overdue on Sunday; next Saturday exactly once (pass 1) |
| 11-scope-dialog.png, 12-stop-repeat-dialog.png | Scope dialogs for an edit and for stopping a repeat (pass 1) |
| 13-new-year-header.png | Header across New Year (pass 1) |
| 14-after-upgrade-final-schema.png | After the upgrade in place on the final schema (pass 2) |
| 15-overview-visible-after-edit.png | R-13: overview visible after an edit (pass 3) |
| 16-overview-same-screen-reopen.png | R-10 same-screen path: overview visible after a reopen (pass 3) |

## Observations for the owner (not defects)
- The system date picker follows the device locale (en-US: Sunday-first, "Dec 5, 2026"), while the app uses Monday weeks and "Sat 5 Dec 2026".
- Once "Show all N" is expanded there is no visible control to collapse it again.

## Restored settings
Font scale 1.0, airplane mode off, automatic time and time zone on, time zone Europe/Kiev, adbd non-root. The clock returned to network time.

## Deferred
Spoken TalkBack (as instructed).
