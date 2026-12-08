# F002 before and after, real two-finger input

## Setup

- **Device and input:** the same as [001-reproduction.md](001-reproduction.md): Pixel_8 emulator, Android 16 (API 36), gesture navigation, kernel multitouch through `sendevent` with [multitouch/mt.py](multitouch/mt.py). The scenario files are the same, in [multitouch/](multitouch/).
- **Build:** the debug app with the repair-round code (content fingerprint 897da6e9…, [003-closure-manifest.json](003-closure-manifest.json)), installed with `install -r`. No data was cleared.
- **Method:**
  - After each two-finger scenario, the state was read with `uiautomator dump`.
  - A one-finger recovery swipe (`input swipe`, 500 px left) followed, then a swipe back.
  - Positions were checked against a fresh dump. They match the reproduction: handle pill x 498–582; strip point (150, handle y); backdrop as listed.

## Two-finger cases

| ID | Picker | Finger 2 | Contact | Release | Before (855b689) | After (fix) | Recovery swipe |
|---|---|---|---|---|---|---|---|
| A1 | Week picker | Strip beside the handle | After claim | Finger 1 first | Month advanced | Open, December 2026, Dec 7–13 selected | Stepped once to January 2027, selection kept |
| A2 | Week picker | Backdrop | After claim | Finger 1 first | Picker dismissed | Open, December 2026, Dec 7–13 | Stepped once |
| A3 | Week picker | Backdrop | After claim | Finger 2 first | Picker dismissed | Open, December 2026, Dec 7–13 | Stepped once |
| A4 | Week picker | Strip | Before claim | Finger 1 first | Month advanced | Open, December 2026, Dec 7–13 | Stepped once |
| D1 | Date calendar (editor, week Dec 28 – Jan 3) | Backdrop | After claim | Finger 1 first | Month advanced | Open, December 2026, Thursday Dec 31 selected | Stepped once to January 2027, selection kept |
| D2 | Date calendar | Backdrop | After claim | Finger 2 first | Month advanced | Open, December 2026, Dec 31 | Stepped once |
| D3 | Date calendar | Backdrop, resting before the swipe | Before the swipe starts | Finger 2 (backdrop) last | Not run (review Minor 3) | Open, December 2026 | n/a |
| C1 | Compact chooser (Schedule as task) | Strip beside the handle | After claim | Finger 1 first | Week advanced | Open, Dec 7–13 | Stepped once to Dec 14–20 |
| C2 | Compact chooser | Backdrop | After claim | Finger 1 first | Chooser dismissed | Open, Dec 7–13 | Stepped once |
| C3 | Compact chooser | Backdrop | After claim | Finger 2 first | Chooser dismissed | Open, Dec 7–13 | Stepped once |

## One-finger behaviour kept

| Check | Week picker | Date calendar | Compact chooser |
|---|---|---|---|
| Gesture Back (real edge swipe from x 3, `back-gesture.txt`) | Closed; planner still Dec 7–13 | Closed; editor open | Closed; back on the list |
| One-finger backdrop tap | Closed | Closed; due date unchanged | Device test controls (API 36 and 26) |
| One-finger handle drag | Sheet followed the finger (handle y 861 → 974) and settled back on release | n/a | Device test controls |

## Second finger during a sheet drag (review closure, new Minor)

Compact chooser, handle dragged with one finger and held:

| Drag | Then | Result |
|---|---|---|
| About 254 px | Second finger on the backdrop, then both lift | Open (`f002-after-drag-second-finger.png`) |
| About 254 px | Slow one-finger release, no second finger | Open |
| About 514 px | Second finger on the backdrop, then both lift | Closed (`f002-after-drag-second-finger-long.png`) |
| About 514 px | Slow one-finger release, no second finger | Closed |

A second finger ends a sheet drag exactly as if the dragging finger had lifted there. It never steps a period or selects anything. This is documented in AC-TF63, D-74 and DESIGN.md; see [decisions/002-closure-dispositions.md](../decisions/002-closure-dispositions.md).

## Clean-up

- The editor change made to reach the week (Dec 28 – Jan 3) was discarded with Cancel, then Discard. The task still reads "Dec 7–13, 2026 · Due Thu, Dec 10".
- The chooser was never confirmed, so nothing was scheduled.

Screenshots: [device/](device/) `f002-after-*`.
