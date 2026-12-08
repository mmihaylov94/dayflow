# F002 reproduction on 855b689

## Setup

- **Build:** the debug app built from 855b689 (the product files equal HEAD), installed with `install -r` on `emulator-5554`. No data was cleared.
- **Device:** Pixel_8, Android 16 (API 36), gesture navigation, 1080 × 2400 at 420 dpi.
- **Input:** real two-finger input injected through the kernel multitouch device with `sendevent` (`adb root`), using `multitouch/mt.py`. The scripts are in [multitouch/](multitouch/).
- **Sequence:**
  1. Finger 1 presses on the swipe area and moves about 120 px, which claims the swipe.
  2. Finger 2 presses at the given point.
  3. Finger 1 continues to about 500 px of travel, which is past the step threshold.
  4. The fingers release in the order shown.
  - Layout positions come from `uiautomator dump` immediately before each run.

## Results

| ID | Picker | Finger 2 position | Contact | Release order | Observed on 855b689 |
|---|---|---|---|---|---|
| A1 | Week picker (planner) | Blank strip beside the drag handle (150, 866); the handle pill is at x 498–582 | After claim | Finger 1 first | **Month advanced**, December 2026 → January 2027. Selection kept (Dec 7–13); picker open. |
| A2 | Week picker | Dimmed backdrop (540, 400) | After claim | Finger 1 first | **Picker dismissed**; planner still Dec 7–13. |
| A3 | Week picker | Dimmed backdrop | After claim | Finger 2 first | **Picker dismissed**. |
| A4 | Week picker | Blank strip | Before claim (finger 2 down 40 ms after finger 1, before any move) | Finger 1 first | **Month advanced** to January 2027. |
| D1 | Date calendar dialog (editor, task moved to Dec 28 – Jan 3) | Dimmed backdrop (540, 300) | After claim | Finger 1 first | **Month advanced**, December 2026 → January 2027. The dialog stayed open. |
| D2 | Date calendar dialog | Dimmed backdrop | After claim | Finger 2 first | **Month advanced** to January 2027; dialog open. |
| C1 | Compact week chooser (list item, Schedule as task) | Blank strip beside the handle (150, 1685) | After claim | Finger 1 first | **Week advanced**, Dec 7–13 → Dec 14–20. |
| C2 | Compact week chooser | Dimmed backdrop (540, 800) | After claim | Finger 1 first | **Chooser dismissed**; back on the list. |
| C3 | Compact week chooser | Dimmed backdrop | After claim | Finger 2 first | **Chooser dismissed**. |

## What this shows

Every case reproduces as the owner described. The guard installed by F001 sees only the drag handle and the content of a sheet, or the box of the date dialog. A second finger elsewhere in the picker window is never reported to it, so two things happen:
- the swipe keeps tracking finger 1 and steps on release;
- the backdrop treats finger 2's touch as a dismissing tap.

For the sheets, dismissal happened in both release orders. The date dialog's backdrop did not dismiss in these runs. Its month still stepped.

## Screenshots

In [device/](device/):
- `f002-r1-*`: week picker
- `f002-r2-*`: date dialog
- `f002-r3-*`: chooser
