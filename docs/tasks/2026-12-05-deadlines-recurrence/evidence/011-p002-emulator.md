# Prompt 002 emulator evidence

**Device:** emulator-5554 only (Android 16 userdebug, 1080×2400 at 420 dpi, time zone Europe/Kiev). The attached physical device was not used. App data was never cleared and the app was never uninstalled.

**APK:** snapshot 010 (`a5d6fb32…a2cd`), `androidApp-debug.apk`, 13912495 B, built 2026-12-06 00:43 EET. It was installed with `install -r` over the existing data at 00:46:09 (`lastUpdateTime`).

The coordinator ran these checks following the dayflow-ui-review steps. Selected screenshots are in [screenshots/](screenshots/) as files 17–29. The full set is in the ignored scratch folder `.dayflow/p002-ui/`.

## Overview: collapse and expand (en-US, 00:46–00:48 EET)

| # | Scenario | Result |
|---|---|---|
| P1 | 11 tasks due today, collapsed | Pass: the "Due today" heading shows 11, then 3 rows, then "Show all 11" |
| P2 | Tap "Show all 11" | Pass: all 11 rows show inline, and the toggle at the end reads "Show fewer" |
| P3 | Tap "Show fewer" after scrolling down to the toggle (V-2) | Pass: the list comes back with the heading, 3 rows and "Show all 11" all on screen |
| P4 | Complete tasks from the expanded list | Pass: with 4 left, the list stays expanded with "Show fewer". At 3 left the toggle disappears and all 3 rows show. Each completion updated the category row once |
| P5 | Row labels (V-4) | Pass, as listed below |

The three V-4 labels were confirmed on the device as follows:
- **Overview rows:** Due-today rows in the overview have no "Due today" subtitle. The uiautomator dump shows only the title text for "Weekly review", "P2 due 1" and "P2 due 2".
- **Category rows:** These still show "Due today", for example "P2 due 1" and "P2 due 2" under Work Tasks.
- **Overdue rows:** These keep the dated label "Overdue · 5 Dec", both in the expanded "Overdue (1)" section and in the category.

For V-2, the case where the section does not fit after collapsing was not exercised on the device. That case is the second scroll, used at 200% text in a short window. The source reviewer accepted "200% text or 10+ due today", and P3 used 11 due today.

## Pickers

### en-US (device locale en-US, 00:49–00:53 EET)

| # | Scenario | Result |
|---|---|---|
| P6 | Deadline picker ("Choose a due date") | Pass: Monday is the first column (M T W T F S S), and the headline reads "Dec 6, 2026" |
| P7 | Text input mode | Pass: the field is labelled "Date, MM/DD/YYYY" and shows `12/06/2026` (month first) |
| P8 | Select Fri 11 Dec, rotate to landscape and back | Pass: the selection is still 11 Dec |
| P9 | Save, then reopen | Pass: the row shows "Due Fri 11 Dec", and reopening the picker selects Friday 11 December 2026 |
| P10 | Repeat → Weekly on a new task with no due date ("Choose the first due date") | Pass: Monday is first. Picking Fri 11 Dec gives "Repeats every Friday" before Save, and the row shows "Due Fri 11 Dec" (task "P2 weekly US") |

### en-GB (system locale switched to en-GB, 01:03–01:10 EET)

| # | Scenario | Result |
|---|---|---|
| P11 | Deadline picker on "Plan next week" (saved as 11 Dec in en-US) | Pass: Monday is first, the headline reads "11 Dec 2026", and the picker opens on the saved 11 Dec |
| P12 | Text input mode | Pass: the field is labelled "Date, DD/MM/YYYY" and shows `11/12/2026` (day first) |
| P13 | Type `16/12/2026` | Pass: it reads as "Entered date: Wednesday, 16 December 2026" |
| P14 | OK, Save, reopen | Pass: the editor shows "Wed 16 Dec 2026", the row shows "Due Wed 16 Dec" sorted after "Due Fri 11 Dec", and reopening the picker selects Wednesday 16 December 2026 with Monday first |
| P15 | Repeat → Weekly on a new task with no due date | Pass: Monday is first, the headline reads "6 Dec 2026", and input mode reads "DD/MM/YYYY" `06/12/2026`. Picking Thu 17 Dec gives "Repeats every Thursday" |
| P16 | Save, reopen | Pass: the row shows "Due Thu 17 Dec" (task "P2 weekly GB"), and the picker reopens on Thursday 17 December 2026 |
| P17 | Force-stop and relaunch | Pass: "Due Fri 11 Dec" (P2 weekly US), "Due Wed 16 Dec" (Plan next week) and "Due Thu 17 Dec" (P2 weekly GB) are unchanged |

In both locales, picking, saving and reopening kept the same calendar date, and US entry stays month first while UK entry stays day first.

## Not run on the device
- **The two bug sequences and the re-enable prompt:** these are covered only by the host tests, including a database reopen and repeated generation (`RecurrenceReviewRegressionTest` 2/2 and `TaskSeriesChainTest` 50/50 on snapshot 010).
- **`-u-fw-mon` on API 26–33 (K-6):** only API 36 was checked. On older releases the calendar may still start on the locale's own first day.
- **Spoken TalkBack:** deferred, as instructed.

## Observations (not product defects)
- **Landscape picker:** the stock Material date picker scrolls its month grid under the weekday header row. The selection is unaffected.
- **System UI ANR after the locale switch:** after switching the system locale to en-GB (zygote restart, then `adb reboot`), System UI raised an ANR dialog. Tapping "Wait" and about 45 s recovered it. This is an emulator issue; Dayflow was unaffected.
- **Scripted taps:** some coordinate taps landed while the keyboard had moved the dialog. Two of them closed a dialog without a change (cancel). One opened the editor's category menu, which is visible behind the dialog in screenshot 27; the category was reselected unchanged. Another left the app and opened Google Lens. Its camera permission prompt was answered "Don't allow", and Lens was force-stopped.
- **Test data left on the device:** the test tasks "P2 due 1…" (most now completed), "P2 weekly US" and "P2 weekly GB" remain. "Plan next week" now has a due date of 16 Dec.

## Screenshots
| File | Shows |
|---|---|
| 17-p002-overview-collapsed.png | P1: collapsed, 3 rows and "Show all 11" |
| 18-p002-overview-expanded.png | P2: expanded, ending in "Show fewer" |
| 19-p002-after-show-fewer.png | P3: heading, 3 rows and toggle after "Show fewer" |
| 20-p002-expanded-four-left.png | P4: 4 left, still expanded |
| 21-p002-three-left-no-toggle.png | P4: 3 left, no toggle |
| 22-p002-row-labels.png | P5: overview rows without subtitle, category "Due today", "Overdue · 5 Dec" |
| 23-p002-picker-reopen-enUS.png, 24-p002-picker-input-enUS.png, 25-p002-picker-repeat-enUS.png | P6 and P9 (deadline picker reopened on Dec 11, Monday first), P7, P10 |
| 26-p002-picker-due-enGB.png, 27-p002-picker-input-enGB.png | P11, P13 |
| 28-p002-picker-repeat-enGB.png, 29-p002-picker-repeat-input-enGB.png | P15 |

**Correction (before commit, following the reviewer nit in D044):** the file first listed as `23-p002-picker-due-enUS.png` showed the editor before the picker opened. It was replaced with the scratch capture `13-picker-reopen-enUS.png`, taken at 00:51 EET in the P9 reopen. It shows the en-US deadline picker with Monday first and the headline "Dec 11, 2026". No result changed.

## Restored settings
These were checked after a reboot at about 01:13 EET:
- **Locale:** `persist.sys.locale` was cleared to its original empty value and `system_locales` is en-US, as recorded before the change. `am get-config` reports `en-rUS`, and Dayflow has no per-app locale.
- **Other settings:** auto-rotate is on (`accelerometer_rotation` 1), the font scale is 1.0 and adbd is non-root.
