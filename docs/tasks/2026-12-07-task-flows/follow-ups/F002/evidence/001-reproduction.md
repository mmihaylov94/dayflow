# F002 reproduction: a split reminder checked against the unmoved deadline

Recorded 2026-12-08 (device clock Wed 9 Dec 2026).

## Scenario

Clock Wed 9 Dec 2026. An existing Daily "Stretch" occurrence is scheduled and due Fri 11 Dec. Edit it to Weekly,
Choose days, Tue and Thu, explicitly set the reminder to Fri 18 Dec 09:00, and save with "This and following". The
split moves the occurrence to Tue 15 Dec and its deadline to Fri 18 Dec, so a reminder on Fri 18 Dec is 0 days from
the row's deadline.

## Root cause

The 6-day window was checked twice, once against the draft deadline (Fri 11 Dec) and once against the placed row. The
first check was `draftReminderFitsTemplate`, run before the split placement in both
`WeeklyPlannerViewModel.startSave` and `TaskRepository.requireTemplateInWindow`. Fri 18 Dec is 7 days after Fri 11 Dec,
so the first check refused the reminder and the placement check never ran.

## Device (build 45cd28f, the app code at the published head 93600e8)

Pixel_8 emulator, API 36, clock set to Wed 9 Dec 2026 with automatic time off.

| Step | Expected | Actual | Evidence |
| --- | --- | --- | --- |
| Create Daily "Stretch" from Wed 9 Dec, due on each occurrence | Fri 11 Dec row, due Fri 11 Dec | As expected | [g00](device/g00-launch.png), [g01](device/g01-old-daily-created.png) |
| Edit the Fri 11 Dec row: Weekly → Choose days Tue, Thu | Tue and Thu selected | As expected | [g02](device/g02-old-tue-thu.png) |
| Reminder Fri 18 Dec 09:00, Save → This and following | Saved to Tue 15 Dec, due Fri 18 Dec, reminder Fri 18 Dec 09:00 | **Refused**: "For a repeating task, choose a reminder within 6 days of the due date." The editor stays open | [g03](device/g03-old-reminder-dec18.png), [g04](device/g04-old-refused.png) |

The same edit without a reminder saves. This is covered by the control tests below (`datedSplitNoReminder` and the
two `aDatedSplitWithoutAReminder…` tests), which pass on both the old and the fixed code.

## Host regressions before the fix (W-test, D042)

These are 16 new tests in three classes. 8 failed on the unfixed code, and all 28 existing tests in those classes
passed. The full table is in [042-test-writer-g1-result.md](../agents/042-test-writer-g1-result.md).

- **Editor through the real repository** (`WeeklyPlannerRepositoryIntegrationTest`):
  - Dec 18 and Dec 24 failed with `OUTSIDE_WINDOW`.
  - Dec 11 was refused with the wrong error kind, `OUTSIDE_OCCURRENCE_WINDOW`.
- **Real repository** (`TaskSplitReminderTest`): Dec 18 and Dec 24 failed with `IllegalArgumentException: A repeating
  task's reminder must be within 6 days of its due date`.
- **Editor with the fake** (`WeeklyPlannerEditorMoreTest`):
  - Dec 18 and Dec 24 left the editor open.
  - Dec 11 had the wrong error kind.

Dec 25 was already refused correctly, and refusals left no partial changes.
