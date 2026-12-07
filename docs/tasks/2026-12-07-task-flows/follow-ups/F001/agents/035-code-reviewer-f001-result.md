## F001 review: verdict

No blockers. I found one major issue: the in-place change to schema v7 will crash any install of the PR head you reviewed. All four findings are fixed against your wording and plan.md, with two minor points on FU1 that need your decision. I had no shell, so I reviewed the files as they are in the worktree (assumed to be 62112c5), not the git diff, and every check result is as the agents reported it.

## Findings

**Major: the v7 schema changed under the same version number, so installs of 0496a0d crash on startup.**
- FU2 added `checklist_pending` to `editor_draft` and regenerated `7.json`. Its identity hash is now `91c3c18e…` (`7.json:5`); it was `cb7f832b…` according to 033. The database is still `version = 7` (`DayflowDatabase.kt:61`), and destructive fallback is not allowed (`DayflowDatabase.kt:17`).
- A device that ran the published PR head 0496a0d already has a v7 database with the old hash. Room will refuse to open it after the update, so the app will crash at launch until its data is cleared. Your review device is likely in this state, and so is the emulator used in earlier rounds.
- The device check only covered v6 → v7 (`m00` to `m02`). This path was never exercised.
- **Fix:** either move to v8 with an AutoMigration 7→8 that adds the column with default 0 (this needs the old `7.json` back from 0496a0d), or tell you clearly to uninstall before installing and record that. The plan's "unreleased, no new version" assumption leaves this case out.

**Minor: on create, add-repeat and restart, a dated reminder picked in this save still moves k weeks.**
- `startReminder` (`Recurrence.kt:183–199`) moves every dated reminder with its deadline, but "This and following" keeps an explicit dated reminder as entered (`splitReminder`, `Recurrence.kt:291–292`).
- **Example:** on Sat 12 Dec, create Mon/Wed/Fri for the week of 7 Dec with deadline Fri 11 and reminder Mon 14 07:00. The row lands on Fri 18 and the reminder is stored as Mon 21 07:00, silently. That is the same symptom you reported, just accepted instead of refused. It is rare, since it needs a reminder picked in the following week.
- A's reason holds: keeping it would break the agreed test `onSaturdayADatedRowMovesAWeekWithItsDeadlineAndReminder` (Thu 10 kept would be 8 days before the deadline). So this matches decision 003 / Q4, but it does not apply "honor an explicit pick" everywhere. It needs your decision. Editor and storage agree either way.

**Minor (needs your decision): changing only the time counts as an explicit pick and keeps the old date.**
- "Explicit" means the reminder differs from the stored one (plan.md). Say a user changes Daily to Tue/Thu on the Fri 11 occurrence and only moves the reminder time from 09:00 to 10:00.
- The reminder stays Fri 11 10:00 while the row moves to Tue 15. The series then reminds 4 days early, Thu 17 → Sun 13, and the save is accepted silently. `TaskSplitReminderTest.anExplicitReminderOnTheOldDayIsKeptAndMeasuredFromTheNewDay` asserts this.
- It follows the plan, but you may not expect it. **Option:** if the date matches the stored reminder's date, move the date from D to S and keep the new time.

**Nit:** the KDoc at `TaskDateFormat.kt:44` says bg-BG shows "09:00 ч.". The implementation gives "09:00" (`TaskDateFormat.android.kt:33`, 032's report).

**Nit:** `ChoicePillRow` (`RepeatPills.kt:68–103`) has no measured wrap like the weekday rows; it relies on wrapping inside the pill. At 360 dp and 200% text, "Weekly" fills its selected pill with almost no margin (`v22-fu4-360dp-200pct-a.png`). On a narrower screen a single word would break mid-word.

**Docs still to do (W-docs):** D-67 says the edited row "moves forward by whole weeks with its deadline and reminder". That is no longer true for undated reminders picked in this save on create, add-repeat or restart. D-68, the reminder-template row in `DATA_MODEL.md` and the P-34 items also need updating.

## Dispositions

**FU1: resolved for the case you reported and the inherited case.** The create decision above is still open.
- `splitReminder` and `startReminder` are pure functions. The repository (`TaskRepository.kt:266, 701–705, 780–785, 867–869`), the editor check (`WeeklyPlannerViewModel.kt:1169–1189`) and the fake (`FakeTaskOperations.kt:646, 656, 691`) all call them.
- **Minute rounding is consistent:**
  - Both functions round the draft reminder (`reminderMinute`) before comparing.
  - `Details.reminderAt` is rounded (`TaskRepository.kt:658`), so `pieceTemplate` (`:1036`) and `takesReminderTemplateFromDraft` (`Reminder.kt:83`) use the same comparison.
- **Inherited undated:** the reminder moves by the days from D to S, including when k = 0 but S ≠ D (a same-week change, or a Review-moved row where S = F). It keeps its offset and the old series template, so generated rows match. Adopted rows keep their own reminder, as before.
- **Explicit:** kept as entered and measured from the moved deadline, or from S when undated. Editor and storage check the same value.
- **Your reproduction:** Tue 15 09:00 with offset 0, so Thu 17 gets 09:00. This matches the device evidence.

**FU2: resolved.**
- **Never empty:**
  - `isChecklistUnknown` is defined in `PlannerUiState.kt:501–502`.
  - A pending draft is written with no items (`WeeklyPlannerViewModel.kt:2275, 2303–2304`).
  - The `init` guard (`EditorDraftStore.kt:112`) rejects a pending draft that has items or is not an edit. A row breaking it loads as no draft (`RoomEditorDraftStore.kt:91–119`).
- **Pending to loaded:** the first load takes the stored item IDs, order and ticks, unless a restored draft had its own rows (`:2008`). It then schedules one complete write; R4's first-load gating is kept (`:2015`).
- **Failed load and retry:** the checklist stays unknown and pending, and Save is held (`:764`, `:1017`).
- **Restore:** a pending draft and a draft with items are told apart at `:2425–2426`.
- **Notes/Subtasks choice:** the UI disables it (`TaskEditorScreen.kt:368`) and the ViewModel ignores it (`:752`) on the same flag.
- **Writing a pending draft as soon as an existing task opens:** acceptable. It happens only when the load takes longer than the 400 ms debounce, fails, or the app stops, and unchanged content is not rewritten.

**FU3: resolved.**
- **No fixed-English dates left in task labels:** the only fixed format remaining is History's 24-hour completion time (`WeekLabels.kt:137`). Rows, details, editor, Review, History, Inbox, the deadline errors and notifications all go through `TaskDateFormat`. Lists' scheduled labels already used the week-range formatter.
- **Locale:** comes only from the configuration (`TaskDateFormat.android.kt:21`, `ReminderNotifications.kt:73`).
- **Time zone:** dates are formatted in GMT from UTC midnight, so no date can shift.
- **Year rule:** the year is shown only when it differs from today's.
- **12/24-hour:** follows the system setting in the editor and details. History stays 24-hour.
- **Spoken labels:** dates use the same locale; the app's own words ("Due") stay English by design.

**FU4: resolved.**
- **Shape and size:** fully rounded pills with a 1 dp outline, 38 or 40 dp visible inside a 48 dp touch target, 5 or 3 dp gaps, 14 or 12 sp medium labels, equal widths (with spacers on a short last row).
- **Colours:** selected is primary with on-primary text and no icon; unselected is surface with an outline; all are theme roles.
- **Wrapping:** measured at the current font scale, so it never clips. The device shows 4 + 3 at 360 dp / 200%.
- **Semantics:**
  - Weekdays are toggleable (Checkbox role) with full names and their on/off state.
  - Options are selectable with the RadioButton role inside a selectable group.

**Changed test expectations (032, 033, 030): none weakened.** Each change follows from the agreed behaviour:
- History headings drop the current year.
- The editor shows the locale's full date.
- Reminders use the locale's numeric date, with 12-hour cases added.
- `ReminderAlarmReceiverTest` is pinned to en-GB, with a bg-BG case added.
- The label tests run through the test formatter, with tagging cases added; the real formats are covered by `AndroidTaskDateFormatTest`.
- The FU1 refusal test and the m1 tests were replaced as the plan says.

## Not verified

- No device tests have run: `RepeatPillsAcceptanceTest`, `EditorFocus`, `SubtaskIme`, `MondayFirstDatePicker` and `CompactRow`. CI has not run on the final head.
- The upgrade from the old v7 database, which is the major issue above.
- Live switching of the 12/24-hour setting.
- Most bodies of the new tests; I relied on the agents' descriptions.
- The host-test count (1679) and the device observations are as the agents reported them.
