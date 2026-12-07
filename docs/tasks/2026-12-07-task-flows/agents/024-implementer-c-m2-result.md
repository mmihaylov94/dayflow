The editor's "This and following" reminder check (m2) now uses A's `splitPlacement`. The reviewer's case is refused with the reminder-window error instead of failing as a storage error. Host tests and `checkSharedSources` pass, and this completes repair round 1.

**Commit:** `13cc4f3` "Check a split's reminder against the row's split placement", on `feat/2026-12-07-task-flows` on top of `389abfa`. Not pushed, no attribution lines.

The full round on the branch is now:
- `1050c9a`: D1 and F2.
- `3bf2f64`: m1, m3, m4 and m5.
- `61a7a10`: screenshots.
- `13cc4f3`: m2.

**Changed files**

`apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt`:
- For a split of a recurring row, the check calls `splitPlacement` with the same arguments the repository passes. It moves the reminder forward by `weekShift` weeks and accepts the save if `reminderTemplateFor(placement.reminderBase, movedReminder) != null`.
- It still runs only when the reminder changed in this save, so a split that keeps the reminder also keeps the old template, as in the repository.
- Dated splits now go through the same check, which gives the same answer as the existing due-date check.
- Paths that are not splits (new series and restarts) are unchanged.
- The helper is renamed from `undatedReminderFits` to `reminderFitsStorageBase`, since it now covers dated splits too.
- The `isSlot` and `firstSlotOnOrAfter` imports were unused afterwards and are removed.

`apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerEditorMoreTest.kt` has three new tests:
- **The reviewer's case:** an undated Daily row for Mon 30 Nov, moved to the week of 7 Dec, where only the reminder changes to Fri 11 Dec 09:00 with "This and following". The editor refuses it with the reminder-window error, no storage failure, focus on Reminder, More open and nothing written. The old check measured from Mon 7 Dec, let it through, and storage then refused it.
- **The matching accepted case:** the same row with the clock set to 24 Nov and the reminder on Wed 25 Nov 09:00. It saves with "This and following" and the stored reminder is 25 Nov 09:00. The old check, measuring from 7 Dec, would have refused this one.
- **A split that moves the row a week (extra):** Fri 11 Dec's Daily row changed to Tue and Thu, so the row moves to Tue 15 Dec.
  - A reminder on Tue 15 Dec becomes Tue 22 Dec, 7 days after the row's new day, and is refused.
  - A reminder on Fri 11 Dec becomes Fri 18 Dec and is saved.

**Changed expectations:** none. No existing test was edited.

**Checks:** `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources` gave BUILD SUCCESSFUL: 1625 tests, 0 failures, 0 errors, 0 skipped, with the three new tests in the results. I did not rerun the device tests, because this change is ViewModel logic only.

Something for the owner to decide: in that week-moving case, a reminder the user picks for Tue 15 Dec is stored as Tue 22 Dec and so refused. The editor now matches the repository on this, but the "within 6 days" message may confuse someone who picked a day in the new week.
