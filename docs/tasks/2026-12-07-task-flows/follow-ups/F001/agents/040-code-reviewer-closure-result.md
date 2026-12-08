## F001 repair closure: R1, R3, R4 and R5

All four are closed in the code. No regression in the touched code. One caution for the device pass, below. I had no shell, so I read the files as they are in the worktree, and every check result is as the agents reported it.

**R1 (major): closed.**
- `7.json` is back to the published hash `cb7f832b…` (`7.json:4–5`) and has no `checklist_pending`. The database is now version 8 (`DayflowDatabase.kt:65`) with an AutoMigration 7→8 (`:74`); the 6→7 migration is unchanged (`:73`).
- `8.json` has hash `91c3c18e…` (`8.json:5`) and defines the column as `INTEGER NOT NULL DEFAULT 0` (`:655`, `:775`).
- **The migration tests really start from the published v7 file:**
  - `TaskMigrationV8Test.createDatabase` (`:55–76`) builds the file from the committed `7.json`: every table and index, plus the setup queries, which write the `cb7f832b…` identity hash. It then sets `user_version 7`.
  - Opening it runs the 7→8 migration, and Room checks the result against v8.
  - A v7 draft with two items survives with `checklistPending` false and the column at 0 (`:128–145`); a pending draft then saves and loads (`:148–160`).
  - 6→8 is covered (`:163–188`), and `7.json` is checked to still carry the published hash (`:199–202`).
- **Expectation changes are mechanical:** every "current version" assertion goes from 7 to 8, and every simulated newer file from 8 to 9.
- I can't confirm with git that `7.json` is byte-identical to 0496a0d's. The hash matches the one 033 reported.

**R3 (minor): closed.** The new helper is `hasExplicitDate` (`Recurrence.kt:211–212`): the date counts as explicit only if there is no stored reminder or its date differs. The time is always taken as entered.
- **Dated, inherited date on a split:** moves k weeks with the deadline at the entered time (`:309`). Tested in `SeriesStartTest:311–312`.
- **Dated on the start paths (create, add-repeat, restart):** always moves with the deadline at the entered time (`:200–204`; `SeriesStartTest:322`). This is R2, kept pending your decision (P-34 item 27).
- **Explicit with no stored reminder:** kept as entered on both paths (`SeriesStartTest:324`). `anExplicitReminderOnTheOldDayIsKeptAndMeasuredFromTheNewDay` still holds unchanged, because its stored row has no reminder.
- **Template when only the time changed:** the series still takes its template from the draft, because the reminder changed. It is measured on the moved reminder, in both the repository (`pieceTemplate`) and the editor check, since both call `splitReminder` with the same arguments.
  - The repository test `TaskSplitReminderTest:162–173` gives Tue 15 10:00 on the row, Thu 17 10:00 on the next occurrence, the alarm at Tue 15 and not Fri 11, and a valid chain.
  - The editor test `WeeklyPlannerEditorMoreTest:303+` saves without a refusal.
- **A different date is still explicit:** `TaskSplitReminderTest:176–188` checks it.
- **Accepted trade-off:** a user can no longer keep the old date while changing only the time. The rule can't tell that apart from an untouched date.

**R4 (nit): closed.** The bg-BG example now reads "30.12.2026 г., 09:00" (`TaskDateFormat.kt:44`).

**R5 (nit): closed.**
- `ChoicePillRow` measures each option label's longest word at the current font scale with the same text style, adds 8 dp each side, and picks the column count with `choiceColumns` (`RepeatPills.kt:82–89, 130–131`). A shorter last row keeps equal widths with spacers (`:119`).
- The selectable group, RadioButton role, selected state and 48 dp targets are unchanged. Labels wrap only between words.
- Whether the Repeat row stays on one row at 360 dp / 200% is not yet confirmed on a device. "Weekly" had almost no margin in the v22 screenshot.

## New issue (caution for the device pass)

The intermediate F001 builds, f1813a5 to 62112c5, already put `checklist_pending` in a version 7 database. On any device that ran one of them, the 7→8 migration will fail with a duplicate-column error and the app will crash. The Pixel_8 emulator used for the F001 device evidence is one of these.
- The required "0496a0d → new build" check must start from a clean install of 0496a0d. Uninstall from that emulator first.
- Please also confirm those intermediate builds were never pushed to PR #23 or installed by you. If they were, a guarded 7→8 migration would be needed.

## Not verified

- No device checks this round: 0496a0d → new build, the R5 layouts at 411 dp and 360 dp / 200%, and the device test suites.
- Host-test counts (1684 and 1688): as the agents reported them. Only C ran `checkSharedSources`; A did not this round.
- That A's edits to `TaskRepository.kt` and `WeeklyPlannerViewModel.kt` are comment-only, as reported. I couldn't diff them.
