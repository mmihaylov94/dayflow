# F002 device verification: split reminder measured from the moved deadline

Recorded 2026-12-08.

- **Device:** Pixel_8 emulator, API 36, 1080×2400 at 420 dpi, EET time zone, US English. The clock was set to Wed 9 Dec
  2026 with automatic time and time zone off; both were restored afterwards. Exact alarms were allowed.
- **Fix build:** 9f194d0 (`scratchpad/f002-9f194d0.apk`), installed over the 45cd28f build with `install -r` after the
  refusal in [001-reproduction.md](001-reproduction.md).
- **Later commits:** c10f4b0 changes only a host test and cfad920 only documentation, so the app code here is the same
  as the published head's.

## The saved edit

| Step | Expected | Actual | Evidence |
| --- | --- | --- | --- |
| Upgrade 45cd28f → 9f194d0 with the refused edit still open | The editor draft survives | The editor is restored with Weekly Tue/Thu and the reminder 12/18/2026 9:00 AM | [g05](device/g05-fix-restored.png) |
| Save → This and following | Saved | Snackbar "Saved to Dec 14–20, 2026." | [g06](device/g06-fix-saved.png) |
| Saved occurrence (details) | Tue 15 Dec in the week of 14 Dec | "Dec 14–20, 2026", "Weekly · Tue, Thu · This occurrence: Tue" | [g06](device/g06-fix-saved.png), [g08](device/g08-fix-next-week.png) |
| Deadline | Fri 18 Dec | "Due Fri, Dec 18" | same |
| Reminder | Fri 18 Dec 09:00, as entered | "Reminder · 12/18/2026, 9:00 AM" | same |
| Scheduled notification | An exact alarm at Fri 18 Dec 09:00 | `dumpsys alarm`: `app.dayflow.action.REMINDER`, `origWhen=2026-12-18 09:00:00.000`, `exactAllowReason=permission`. There are two such alarms, one for Tue 15 Dec and one for Thu 17 Dec, both due Fri 18 Dec | this file |
| Force-stop and relaunch | The edit persists. Wed 9 and Thu 10 Dec are kept; Fri 11 to Sun 13 Dec are removed | Week of 7 Dec: Fitness "0 of 2". Week of 14 Dec: two Stretch rows, "Due Friday, December 18" | [g07](device/g07-fix-current-week-after-restart.png), [g08](device/g08-fix-next-week.png) |

## Stored rows after the restart

The rows were read from the app's database with `sqlite3`. Series IDs are shortened.

| title | week_start | occurrence_date | due_date | reminder_at | series |
| --- | --- | --- | --- | --- | --- |
| Stretch | 2026-12-07 | 2026-12-09 | 2026-12-09 | | 4475500d (Daily, until 2026-12-10) |
| Stretch | 2026-12-07 | 2026-12-10 | 2026-12-10 | | 4475500d |
| Stretch | 2026-12-14 | **2026-12-15** | **2026-12-18** | **2026-12-18T09:00** | 0c54beeb (Tue/Thu, start 2026-12-11) |
| Stretch | 2026-12-14 | 2026-12-17 | 2026-12-18 | 2026-12-18T09:00 | 0c54beeb |
| Stretch | 2026-12-21 | 2026-12-22 | 2026-12-23 | 2026-12-23T09:00 | 0c54beeb |

The new series stores `due_offset_days = 1`, `reminder_offset_days = 0` and `reminder_time = 09:00`. Its weekdays are
2 and 4, and its chain is the Daily series.

- **Generated rows:** the Tue 22 Dec row is due Wed 23 Dec. The existing `dueOffsetDays` rule stores a Friday deadline
  on a Tue/Thu schedule as one day after the latest earlier slot, Thursday. Its reminder follows the stored offset (0
  days, 09:00) and has an exact alarm at 2026-12-23 09:00. F002 does not change this behaviour.
- **What F002 does change:** the edited row keeps the explicitly chosen reminder, Fri 18 Dec 09:00, measured against
  the deadline it gets after the split.

## Not walked on the device

The boundary cases are covered by host tests through the editor and the real repository: Dec 24 accepted, and Dec 11
and Dec 25 refused with no partial change. The undated split and inherited-reminder rules are covered by the existing
and new host tests. These were not walked on the device.
