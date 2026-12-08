# Device acceptance: planner shortcuts

Date: 2026-12-08. Debug build of the final code on branch `feat/2026-12-08-planner-shortcuts`.

## Instrumented suites

| Device | Classes | Result | Source |
|---|---|---|---|
| Pixel_8 emulator, Android 16 (API 36), `emulator-5554` | all 15 acceptance classes | 149 tests, 0 failed, 0 skipped | [014 test writer](../agents/014-test-writer-repair-result.md) |
| Dayflow_API_26 emulator, Android 8.0 (API 26), `emulator-5556` | `DateCalendarAcceptanceTest` | 31 tests OK | coordinator run |
| Dayflow_API_26 emulator, Android 8.0 (API 26), `emulator-5556` | `PlannerShortcutsAcceptanceTest` | 51 tests OK | coordinator run |

- `DateCalendarAcceptanceTest` uses en-US by default and forces en-GB in its locale cases, so both locales ran on both API levels.
- `EditorValidationAcceptanceTest` ran with the README preconditions (font scale 2.0, landscape). The settings were restored afterwards.
- No data of a non-test install was cleared.

## Manual walk through normal entry points

The walk ran on `emulator-5554` (Pixel_8, API 36, density 420, so 64 dp = 168 px and 72 dp = 189 px). Gestures were sent with `adb shell input swipe`. Each state was confirmed from a uiautomator dump: text, content description, and the enabled/clickable state where it mattered. Today was Tuesday, Dec 8, 2026.

| # | Step | Result | Shot |
|---|---|---|---|
| 1 | Weekly header, left swipe of 400 px | Moved to the next week | w01 |
| 2 | Header drags: short (100 px), vertical, diagonal | No change | – |
| 3 | Header drag starting 20 px from the left edge | System Back took it, as specified for the gesture inset. The week did not change. | – |
| 4 | Right swipe on a category heading | Moved to the previous week | – |
| 5 | Three left swipes | Reached Dec 28, 2026 – Jan 3, 2027, a week spanning two years | w02 |
| 6 | Open space below the list: right swipe, left swipe, vertical drag | Previous week, then next week; the vertical drag did nothing | – |
| 7 | Cancelled header drag (MotionEvent CANCEL), and an out-and-back drag | No change | – |
| 8 | Task row "Pay invoice": a 37% drag | No action; the row threshold is 40% | – |
| 9 | Task row: right swipe, then right swipe again | Completed, then reopened. The week did not change. | – |
| 10 | Task row: left swipe | Delete prompt opened; Cancel kept the task | w03 |
| 11 | Weekly tab while viewing another week | Labelled "Weekly, return to current week"; returned to the current week. On the current week, the tap did nothing. | – |
| 12 | Tap the date range | Week picker opened | w04 |
| 13 | Picker: month swipes left and right, including one started near the week-number column | One month per swipe; the selected week did not change | w05 |
| 14 | Picker: short swipe, then Cancel | No change; the planner kept its week | – |
| 15 | Picker: choose Jan 11–17, then Show week | Applied | – |
| 16 | Inbox, then Profile, then Weekly | The viewed week (Jan 11–17) was kept | w06 |
| 17 | New Inbox task "Book flights" with three subtasks | Trash buttons named "Remove subtask …"; Enter moves to the next row and the trailing Add subtask field | w07 |
| 18 | Inbox Schedule chooser: swipe, swipe, swipe back, short swipe | Dec 14, Dec 21, Dec 14, no change; nothing applied until Move | w08 |
| 19 | Move | "Moved 1 task to Dec 14–20, 2026"; the planner behind stayed on Jan 11–17 | w09 |
| 20 | Details: swipe "Compare fares" right, then right again | Checked ("1 of 3"), then unchecked | w10, w11 |
| 21 | Details: 130 px drag (below 72 dp), and a vertical drag | No toggle | – |
| 22 | Details: check "Pick seats", then "Pay" (the last unfinished) | Announced "Pay checked. Task completed"; the parent completed | w12 |
| 23 | Details: swipe "Pick seats" right | Announced "Pick seats unchecked. Task reopened"; the parent reopened | w13 |
| 24 | Editor: remove checked stored "Compare fares" | Row removed; "Subtask removed" with Undo | w14 |
| 25 | Editor: add "Pack bags" (Enter goes to the trailing field), then remove it | Removed; the Undo bar stays | – |
| 26 | Undo, Undo | "Pack bags" back at row 4, then "Compare fares" back at row 1 and checked. The trash target is 126 px (48 dp). | w15 |
| 27 | Remove "Pack bags" and "Compare fares" again, `am force-stop app.dayflow`, relaunch | The editor draft was recovered without both rows, with the Undo bar | w16 |
| 28 | Undo after recovery | "Compare fares" back at row 1 and checked | w17 |
| 29 | Remove stored checked "Pay", then Save | Details show "1 of 2": Compare fares (checked) and Pick seats. Pay and the unsaved Pack bags are gone. | w18 |
| 30 | Editor: remove "Pick seats", Cancel, Discard | Prompt "Discard changes?"; after Discard the saved checklist is unchanged (1 of 2). Reopening the editor shows both rows and no Undo bar. | w19, w20 |
| 31 | Due date "Pick date" in the Dec 14–20 week | December only. Arrows are disabled: the 48 dp button node has enabled=false, and taps do nothing. Swipes do not move. Days outside the week are disabled. | w21 |
| 32 | Editor week chooser: week 53 (Dec 28 – Jan 3) | Applied | w22 |
| 33 | Due date in the year-spanning week | December ↔ January by arrow and by swipe, no further. The selected date is kept while browsing. Jan 2, 2027, then Use date, is applied. | w23 |
| 34 | Reminder date | Opens on the due date; swipes go one month each (the reminder date is not week-bounded) | w24 |
| 35 | Next, then time, then OK | Reminder "1/2/2027, 9:00 AM" | w25, w26 |
| 36 | Week back to Dec 14–20 with due Jan 2 | Inline deadline error; Save blocked | w27, w28 |
| 37 | Pick date with an out-of-week due date | Opens on the same weekday in the week (Sat Dec 19); Dec 18 applied; reminder removed; saved | w29 |
| 38 | Move the task to Inbox (due Dec 18), then Inbox Schedule to Dec 7–13 | Conflict dialog: "Deadline Fri, Dec 18 is outside Dec 7–13, 2026." | w30 |
| 39 | Choose date | Calendar bounded to Dec 7–13, opening on Fri Dec 11; swipes stay in December | w31 |
| 40 | Use date | "Moved 1 task to Dec 7–13, 2026"; the planner behind kept Dec 14–20 | w32 |
| 41 | Per-app locale bg-BG (`cmd locale set-app-locales`) | Header and picker in Bulgarian ("14 to 20 декември 2026 г."). Weeks Monday-first; a swipe goes to "януари 2027 г.". The locale was reset afterwards. | w33, w34 |

Screenshots are in [device/](device/).

## Not run

- Spoken TalkBack. The live-region content and semantics are tested; spoken output is not.
- Real-activity rotation of the date calendar. The test uses a saved-state registry.
- A physical device.
