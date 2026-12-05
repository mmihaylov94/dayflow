# UI review 002: device walkthrough (coordinator, adb only)

- **Snapshot:** fingerprint `4399466ff89381ed198a7ecf73ddefe31e84c30b5379d719f439b898194f2835` (manifest [001-content.json](001-content.json)). The implementer installed the debug build from identical product content.
- **Device:**
  - Emulator Pixel_8 (`emulator-5554`), 1080×2400 at 420 dpi.
  - Android 16, build `google/sdk_gphone64_x86_64/emu64xa:16/BE2A.250530.026.F3/13894323:userdebug/dev-keys`.
  - Gboard as the keyboard.
- **Method:**
  - Screenshots via `adb exec-out screencap`, with uiautomator dumps for the bounds and semantics of each step.
  - Gboard showed only a floating toolbar while the emulator had a hardware keyboard. For the keyboard checks the AVD ran with `hw.keyboard=no`, so Gboard docked a full keyboard.
  - Temporary device settings were restored afterwards: font scale, density, night mode, rotation, navigation mode, `show_ime_with_hard_keyboard`, TalkBack. Restoring the AVD keyboard setting needs an emulator restart; it is a coordinator follow-up.
- **Evidence:** screenshots are in ignored `.dayflow/redesign-evidence/ui/` and are not committed. Before-change references are in `.dayflow/redesign-evidence/before/`.
- **Data:** no app data was cleared and the app was never uninstalled.
  - A throwaway task created by a stray key event in the August week was deleted.
  - "Buy milk" was toggled by an injected TalkBack swipe, then restored to incomplete.

## Results

| Area | Screens | Result |
| --- | --- | --- |
| Planner, light: populated, next week, cross-year (28 Dec 2026 – 3 Jan 2027), empty week | 01–04 | Pass. Pinned plum header with "This week" centred between the arrows and the range and relative label below. Rounded panel corners show against the plum. Iris category rows and square-checkbox task rows. Inset dividers. |
| Category sheet | 05, 31 | Pass. Outline icons, 16 dp gutter. |
| New and edit editors, keyboard closed | 06, 14 | Pass. Compact Back and title bar. Equal-width outlined Cancel and filled Save. Labels above the fields. Trash below Week on edit only. |
| AC-17 with docked keyboard, portrait | 07, 09, 10, 15, 16 | Pass. Cancel and Save sit flush above the keyboard with no gap. The form scrolls to Week and, on edit, to the trash with the keyboard open. Save with an empty title focuses Title, scrolls it into view and shows "Enter a title.". |
| AC-17 exit protection | 11–13, 17 | Pass. With a dirty form, toolbar Back, system Back (the first press closes the keyboard, the second asks) and Cancel each show "Discard changes?". Keep editing preserves the edits and Discard closes. A clean form closes immediately on all three. |
| Save-and-reveal and long titles | 19 | Pass. A long title wraps and the task is revealed fully above the FAB. |
| Swipe actions | 20, 21 | Pass. Swipe right toggles completion and swipe left opens the delete dialog. The divider stays put during the swipe. Delete works. |
| Snackbar clearance (CR-1) | 22–24 | Pass. With "Saved to {week}" visible, the last task scrolls fully above the snackbar and the FAB. Show reveals the task in the other week. |
| Editor trash delete | 18, 25 | Pass. |
| Dark theme | 30–33 | Pass. |
| 200% font | 40–43 | Pass. The editor scrolls with the keyboard open and the actions stay visible. |
| Compact width, 360 dp (density 480) | 50–53 | Pass, including at 200% font. |
| Split screen | 70–72 | Pass, including the editor with the keyboard open. |
| 3-button navigation | 90, 91 | Pass. The panel extends behind the bar, the list ends above it, the FAB is clear and the editor footer sits above the bar. |
| Focus indicator | 08 | Pass. Visible focus ring on a planner control. |
| **Short landscape, keyboard closed** | 60, 61 | Pass. The 640 dp content cap is centred and the header and top-bar backgrounds span the full width. |
| **Short landscape, keyboard open (411 dp tall)** | 62, 63 | **Fail.** The form viewport between the top bar and the pinned row collapses to about 4 px, so the focused Title field and its validation error are not visible. Cancel and Save remain visible and tappable. Budget: status bar about 29 dp, top bar about 48 dp, action row about 69 dp, keyboard about 263 dp. Confirms reviewer D009 finding 2. |
| TalkBack | 80–82 | **Not completed.** TalkBack ran, but adb-injected swipes bypass touch exploration, and TalkBack's keyboard shortcuts did not respond. A spoken walkthrough needs a person on a device. Outstanding manual check. |
| Retry on a device (CR-4) | — | Not exercised: there is no fault-injection hook. Outstanding. |
| Right-to-left layout | — | Not run. |

## Findings for repair

1. **Short landscape with keyboard: form hidden** (major for AC-17 in DESIGN.md "Adaptation"). Repair round 1.
2. Reviewer D009 finding 1 (list inset includes the IME) was not visible as a defect on the device. It is still accepted as a cheap correctness fix.

## Re-check after repair round 1 (snapshot `9b9de11f…`, 2026-12-05 ~14:46 local)

The implementer installed the debug build from this content (`lastUpdateTime` 14:43:33). Pixel_8 in landscape (`user_rotation 1`, restored to 0 with auto-rotate on afterwards). Editing "Review the budget"; the edit was discarded, so the task is unchanged.

| Check | Screens | Result |
| --- | --- | --- |
| Short mode with keyboard: focused Title visible | 64, 65 | Pass. The top bar scrolls away, a plum status-bar strip remains, and the field is fully visible above the pinned Cancel and Save. The "17 / 200" counter is clipped. |
| Validation in short mode | 66 | **Partial.** Title is focused with a red outline, but the "Enter a title." error is cut in half by the pinned row. The form viewport is about 70 dp (px 74–257) and the field plus error needs about 76 dp. The label is scrolled out of view. |
| Back reachable by scrolling up | 67 | Pass. Back and "Edit task" appear at the top of the form, and the keyboard stays open. |
| Dirty toolbar Back in short mode | 68 | Pass. "Discard changes?" appears and Discard closes. |

## Re-check after repair round 2 (snapshot `be8c7fc5…`, 2026-12-05 ~14:54 local)

The debug APK was built at 14:51:43, after the last source edit at 14:51:30, and installed by the implementer. Landscape used `user_rotation 1` and was restored to 0 with auto-rotate on. "Review the budget" was edited and every edit was discarded, so the task is unchanged.

| Check | Screens | Result |
| --- | --- | --- |
| Short mode with keyboard, Title focused | 69 | Pass. |
| Validation in short mode | 6A | **Pass.** Title is focused and outlined red, "Enter a title." is fully visible above the pinned Cancel and Save (error text px 232–268, row from 268), and the label is scrolled out of view (R1-D1). |
| Last field and trash reachable with keyboard | 6B | Pass. "Delete task" scrolls into view above the pinned row. |
| Dirty system Back in short mode (first press closes the keyboard) | 6C | Pass. "Discard changes?" appears and Keep editing returns to the form. |
| Dirty Cancel in short mode | 6D | Pass. "Discard changes?" appears and Discard closes. |
| Portrait with keyboard (non-short) | 6E | Pass, unchanged from the first walkthrough. Pinned top bar, labels above the fields, Cancel and Save flush above the keyboard. |
| Clean form, system Back | — | Pass. The first press closes the keyboard and the second returns to the planner without a prompt. |

Not re-run on this snapshot: dark theme, 200% text, 360 dp, split screen and 3-button navigation. Those passed on `4399466f`, and the only changes since are short-mode branches. For non-short windows the round-1 and round-2 code paths are the same as before, as D014 found from source; portrait was re-checked above. Short landscape at 200% text is a recorded known limit (D015 report).

### Additional paths on `be8c7fc5` (from reviewer D017, ~15:00 local)

| Check | Screens | Result |
| --- | --- | --- |
| Split screen, Dayflow in the top pane, keyboard open | 73 | Pass. The keyboard covers the other pane, so the editor stays pinned: Back and title at the top, Title focused, Cancel and Save visible. |
| Split screen, Dayflow in the lower pane (Settings on top), keyboard open, validation | 74–76 | Pass. Android moves the lower pane up above the keyboard, so the editor stays in pinned mode. Back and title are pinned, the Title label, field and "Enter a title." are visible, and Cancel and Save sit above the keyboard. The edits were discarded. |
| Landscape, keyboard closed, empty Title, then Save | 6F, 6G | Pass. Focusing Title opens the keyboard and short mode switches on during the animation. The final layout matches 6A: the field and "Enter a title." are fully visible (px 232–268) above the pinned row. |
| Landscape at 200% text, keyboard open, validation | 6H | **Known limit confirmed.** The focused Title field (px 74–254) is visible above the pinned row, but "Enter a title." is not visible; the larger buttons take the space. TalkBack still gets the error through the field's error semantics; not exercised by voice. |

Restored afterwards: `font_scale` 1.0, `user_rotation` 0, auto-rotate on, Dayflow fullscreen (split screen exited). "Plan next week" is unchanged; its edit was discarded.

The uiautomator helper now runs Python with `-X utf8`, because `-I` ignores `PYTHONIOENCODING`.
