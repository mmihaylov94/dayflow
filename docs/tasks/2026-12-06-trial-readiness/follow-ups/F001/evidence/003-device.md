# Device observations 003 (F001): emulator API 36

Device observations only; they complement, and do not replace, the host results in [002-host-check.md](002-host-check.md). Runner: coordinator, adb and uiautomator, 2026-12-06 (device clock EET). Device: `Pixel_8` API 36 (emulator-5556). The owner's phone was not used.

## v3 → v4 upgrade over an existing install (CF-4)

- Before: the installed database was `user_version` 3 with identity hash `c053cff8…` (= committed `3.json`), 7 tasks; the API 26 emulator held the same hash.
- Installed `dayflow-v4-b020ce4-debug.apk` (host check 002) with `install -r`, no data cleared, and launched it.
- After: `user_version` 4, identity hash `82eb8c4e2b3d60ec233996423e0866c7` (= `4.json`), 7 tasks, `reopened_at` null on all of them. The app opened on the weekly planner with its data.

## F1-1: a delayed reminder survives an unrelated edit

- Exact alarms denied for the app (`appops SCHEDULE_EXACT_ALARM: deny`, the platform default); the editor showed "Reminders may arrive up to an hour late."
- Created "F1 Task A" (Events) and "F1 Task B" (Shopping), both with a reminder today at 13:30. `dumpsys alarm`: two `app.dayflow.action.REMINDER` alarms, `origWhen=13:30:00`, inexact windows of about 4 minutes.
- Opened A's editor and typed notes before 13:30; Save was tapped at **13:30:03** (A's notification not showing at that moment). The database then held A's notes with `updated_at` 13:30:03.525, after the reminder time, and `reopened_at` null.
- **13:33:57:** both notifications showed (A "F1 Task A · Events" and B), `f1-02-both-delivered.png`. A's notification appeared once; the two alarms were gone from `dumpsys alarm`. The old build dropped this delivery (RED test `anEditOfNotesBeforeTheLateAlarmStillDeliversOnce`).
- Not observed on a device: the move-to-another-week variant and the kept-suppression cases (host tests only).

## F1-2: rescheduling dismisses the old notification

- With both notifications visible, opened Dayflow from the launcher's app drawer icon ("Dayflow has 2 notifications"), opened A and changed its reminder to Mon 7 Dec 13:30; Save at **13:35:40**.
- **13:35:42:** A's notification was gone and B's still showed (`f1-03-after-reschedule.png`). `dumpsys alarm` showed exactly one Dayflow reminder alarm, `origWhen=2026-12-07 13:30:00` (inexact window 1 h).
- Not observed on a device: the delivery of tomorrow's alarm and that it posts exactly once (host test `changingADeliveredReminderRemovesOnlyItsOldNotification` covers it with a fake clock).

## Device state left behind

The test tasks "F1 Task A" (reminder 7 Dec 13:30) and "F1 Task B" remain on the emulator; no settings were changed.
