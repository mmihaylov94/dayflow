# F001 before and after

**Setup**
- Before: the reviewed head, 74f6fea ([001-reproduction.md](001-reproduction.md)).
- After: the working tree with the fix from [agents/018](../agents/018-implementer-fix-result.md) and the tests from [agents/017](../agents/017-test-writer-red-result.md) and [agents/019](../agents/019-test-writer-green-result.md). A debug build of it was installed with `install -r`; no data was cleared.
- Device: `emulator-5554`, Pixel_8, Android 16 (API 36), with three-button navigation unless noted.
- Each sequence is the same `input swipe` or `sendevent` script as in the reproduction. The scripts are in [multitouch/](multitouch/); `p3d.txt` and `p4c.txt` move the first finger to this layout's headings.

## Manual sequences

| Step | Sequence | Before (74f6fea) | After (fix) |
|---|---|---|---|
| R1.1 | Edge drag inside Previous week, released inside it | Week moved to Nov 30 | **Unchanged** (Dec 7–13) |
| R1.2 | Edge drag inside Next week | Week moved to Dec 7, from Nov 30 | **Unchanged** |
| R1.3 | Drag inside Previous week, starting outside the edge zone | Unchanged | Unchanged |
| R1.4 | Stationary tap on Previous, then Next | One week each | One week each |
| R1.6 | Edge drag from x 44 inside the subtask row | "Test 1" toggled | **Unchanged** (1 of 2) |
| R2.A | Subtask swipe; second finger outside the row after the claim | Subtask and task completed | **Unchanged** (1 of 2) |
| R2.B | Subtask swipe; second finger inside the row after the claim | Completed | **Unchanged** |
| R2.C | Subtask swipe; second finger inside the row before the claim | Completed | **Unchanged** |
| R2 then | Next one-finger subtask swipe (`s1.txt`) | – | Toggled once: "Test 3 checked. Task completed". Reopened again afterwards. |
| R2.P1 | Header swipe; second finger on the date range button after the claim | Week moved to Dec 14 | **Unchanged**; no picker |
| R2.P2 | Header swipe; second finger on the Inbox tab after the claim | Week moved, and the tab switched to Inbox | **Unchanged**; still on Weekly |
| R2.P3 | Heading swipe; second finger on the date range button before the claim (`p3d.txt`) | The picker opened | **Unchanged**; no picker |
| R2.P4 | Heading swipe; second finger on another heading after the claim (`p4c.txt`) | Week moved | **Unchanged** |
| R2 then | Next one-finger heading swipe | – | Exactly one week (Dec 14); the Weekly tab returned to Dec 7 |
| R2.K1 | Week picker month swipe; second finger on a week row after the claim | Moved to January, and the second finger selected Jan 18–24 | **Unchanged**: December 2026, selected Dec 7–13 |
| K1 then | Next one-finger month swipe | – | January 2027, selection kept; Cancel kept the planner week |
| Back | Gesture navigation restored. Edge swipe from x 3 on the task details. | – | System Back returned to the planner |
| Back | Gesture navigation; edge swipe from x 3 across the Weekly header (the app's root) | (parent walk: system Back left the app) | System Back sent the app to the launcher, as before |

## Device suites on the fixed tree ([agents/019](../agents/019-test-writer-green-result.md))

**API 36, all 16 acceptance classes: 171 tests, 0 failures.** This includes the new `GestureGuardAcceptanceTest`, 22 of 22.

**API 26 (`emulator-5556`):**
- `GestureGuardAcceptanceTest`: 22 of 22.
- `PlannerShortcutsAcceptanceTest`: 51.
- `DateCalendarAcceptanceTest`: 31.

The red run on 74f6fea had 21 of 22 failing ([agents/017](../agents/017-test-writer-red-result.md)). Its "month is unchanged" check for the picker was faulty, because it searched content descriptions. That check was corrected in agents/019. The selected-week failure in the same tests was genuine.

## Not covered

- **A second finger on a sheet's scrim or drag handle, or on the date dialog's scrim.** These lie outside the guard's window root. A tap there may still dismiss the sheet during a swipe. Neither the tests nor this walk covered them.
- **Two-finger taps that start on the Weekly panel are now cancelled.** This follows from "cancel before the claim" and matches the prototype, where a non-primary pointer ends the swipe.
- Spoken TalkBack and a physical device.

Screenshots are in [device/](device/): `f001-a1-*` and `f001-a2-*`.
