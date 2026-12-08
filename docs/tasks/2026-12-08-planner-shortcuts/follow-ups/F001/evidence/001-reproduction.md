# F001 reproduction on the reviewed head (74f6fea)

**Setup**
- Device: Pixel_8 emulator, Android 16 (API 36), `emulator-5554`, density 420 (1 dp = 2.625 px).
- App: debug build of 74f6fea. Installed with `install -r`; no data was cleared.
- Navigation was switched to three-button with `cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton`.
- Today was Tuesday, Dec 8, 2026.
- The state of each step was read from a uiautomator dump.

## Finding 1: an edge drag can activate an arrow

Weekly header geometry:
- The Previous week button spans about x 11–137 px.
- The Next week button spans about x 943–1069 px.
- The edge zone is 18 dp = 47 px; with three-button navigation the system gesture inset is 0.

| Step | Gesture (`input swipe`, px) | Before | After |
|---|---|---|---|
| R1.1 | Previous week: 26,218 → 89,220 (10 dp from the edge, 24 dp right, released inside the button) | Dec 7–13 | **Nov 30 – Dec 6.** The button took the release as a tap. |
| R1.2 | Next week: 1054,218 → 991,220 (mirror) | Nov 30 – Dec 6 | **Dec 7–13.** Tap again. |
| R1.3 | Control: Previous week 60,218 → 123,220 (starts outside the edge zone) | Dec 7–13 | Dec 7–13. The header claimed the drag and cancelled the tap. |
| R1.4 | Control: stationary taps on Previous, then Next | Dec 7–13 | Nov 30, then Dec 7. The taps work. |
| R1.5 | Details, subtask row "Test 1" (clickable row x 42–1038): 26,837 → 89,840 | 1 of 2 | 1 of 2. The down at x 26 is outside the row's clickable area. |
| R1.6 | The same row: 44,837 → 107,840 (inside both the edge zone and the row) | 1 of 2 | **0 of 2, "Test 1 unchecked".** The row's tap toggled the subtask. |

**Cause:** `periodSwipe` and `subtaskSwipe` return from the gesture on a down in the edge zone. The child's clickable then sees an unconsumed drag that stays inside its bounds and fires on release. The header arrows and the subtask row's 5 px overlap with the edge zone are both affected.

## Finding 2: a second finger does not cancel the shortcut

`adb shell input` has no multi-touch, so the steps use protocol-B `sendevent` on the emulator's touchscreen `/dev/input/event2`, after `adb root`. The injector and scenarios are in [multitouch/](multitouch/). A one-finger sanity swipe (`s1.txt`) on "Test 3" checked it and completed the task, then a second swipe reopened it.

| Step | Scenario | Before | After |
|---|---|---|---|
| R2.A | Details, last unfinished subtask "Test 3": finger 1 drags right; after the claim (80 px), finger 2 goes down below the rows (800,1500); finger 1 moves to +320 px and lifts; finger 2 lifts 300 ms later (`s2a.txt`) | 1 of 2 | **2 of 2, "Test 3 checked. Task completed".** |
| R2.B | The same, with finger 2 inside the row (800,963) (`s2b.txt`) | 1 of 2 | **2 of 2, task completed.** |
| R2.C | Finger 2 inside the row before the claim (`s2c.txt`) | 1 of 2 | **2 of 2, task completed.** |
| R2.P1 | Weekly header: finger 1 drags left 350 px; after the claim, finger 2 goes down on the date range button (`p1.txt`) | Dec 7–13 | **Dec 14–20.** The picker did not open. |
| R2.P2 | The same, with finger 2 at 300,2080, which was on the Inbox tab (`p2.txt`) | Dec 7–13 | **Dec 14–20, and finger 2's tap switched to Inbox.** |
| R2.P3 | Panel heading: finger 1 drags left 350 px; before the claim, finger 2 goes down on the date range button (`p3c.txt`) | Dec 7–13 | The week did not change, but **finger 2's tap opened the week picker.** An earlier run with a 150 px drag also opened the picker. |
| R2.P4 | Heading "Events" (Dec 14 week): finger 1 drags left 350 px; after the claim, finger 2 goes down on the "Personal Development" heading (`p4b.txt`) | Dec 14–20 | **Dec 21–27.** |
| R2.K1 | Week picker dialog: finger 1 drags left 350 px over the week rows; after the claim, finger 2 goes down on another week row (`k1.txt`) | December 2026, selected Dec 21–27 | **January 2027, and finger 2's tap selected Jan 18–24.** |

R2.P3 is a different symptom from R2.P1. With the first finger on a panel heading, the week did not change in that run. I did not establish why. Its first finger may have touched a task row first, or the list relaid out after finger 2's down. Either way, finger 2's tap fired. Planned regression tests will pin the exact sequences.

**Cause:**
- `awaitHorizontalClaim` and `trackClaimedDrag` follow only the original pointer id and ignore others.
- A detector only receives pointers that went down inside its own bounds, so a second finger elsewhere in the window is invisible to it.
- Nothing consumes the second finger's events, so its tap reaches whatever control lies under it.

The prototype (`docs/task-flow-prototype.html`, lines 879–888) differs: a document-level `pointerdown` ends any swipe in progress, and a non-primary pointer never starts one.

## State after the steps

- The subtasks were put back ("Test 3" reopened; 1 of 2).
- The planner was returned to the current week.
- Three-button navigation stays on for the device tests; it will be restored to gestural at the end.

Screenshots are in [device/](device/): `f001-r1-*` and `f001-r2-*`.
