Follow-up F001 on task docs/tasks/2026-12-07-task-flows (PR #23). You are W-impl-B, resumed (you built
WeekRangeFormat). Read follow-ups/F001/prompt.md (findings 3 and 4) and plan.md sections FU3 and FU4.

Worktree: C:/Users/mmiha/Programming/dayflow-task-flows, branch feat/2026-12-07-task-flows at 928cbbd (it contains
failing FU1/FU2 regressions that other workers are fixing; ignore those failures). You are the only Gradle runner in
this worktree. Do not commit; the coordinator commits. W-impl-A works in another worktree on Recurrence.kt,
TaskRepository.kt and one ViewModel function. Do not touch those files or WeeklyPlannerViewModel.kt.

FU3: task dates follow the phone's locale.
- Reproduction (device, current build): under en-US the editor shows "Mon 7 Dec 2026" and the reminder "Tue 8 Dec 2026,
  09:00". Details show "Dec 7–13, 2026 · Due Mon 7 Dec" and "Reminder · Tue 8 Dec 2026, 09:00". Under bg-BG the week
  range is localised ("7.12–13.12.2026 г.") but "Due Mon 7 Dec" and the reminder stay English. The row's spoken label
  is "Due понеделник 7 December" (a mixed locale). Screenshots: follow-ups/F001/evidence/device/r02–r06.
- Prototype target (headless Edge per locale; logs in follow-ups/F001/evidence/prototype/<lang>-412/log.txt), for a
  deadline Thu 31 Dec 2026 and reminder Wed 30 Dec 2026 09:00:
  - en-US: details "Due Thu, Dec 31"; editor Due date "Thursday, December 31, 2026"; reminder "12/30/2026, 9:00:00 AM"
  - en-GB: "Due Thu 31 Dec"; "Thursday, 31 December 2026"; "30/12/2026, 09:00:00"
  - bg-BG: "Due чт, 31.12"; "четвъртък, 31 декември 2026 г."; "30.12.2026 г., 09:00:00 ч."
- Implement a locale-aware task-date formatter beside WeekRangeFormat: an interface in commonMain, an Android
  implementation from the configuration's locale (ICU/DateTimePatternGenerator best patterns, or
  android.text.format.DateFormat.getBestDateTimePattern), provided through a CompositionLocal in App.kt next to
  LocalWeekRangeFormat. Shared code still reads no locale or time zone. Suggested forms, matching the prototype:
  - editor Due date: the locale's full date (as the prototype's dateStyle full)
  - details, rows, Inbox, Review, overview and History due labels: weekday + day + abbreviated month, plus the year when
    the date is outside the current year, as today's rule
  - reminder: the locale's numeric date with a 4-digit year plus time, without seconds. The time follows the system
    12/24-hour setting (rememberIs24HourFormat, as the picker does); History times stay 24-hour (prototype hour12:false)
  - spoken labels use the same locale (long forms), so a row no longer says "Due понеделник 7 December"
  The app's own strings stay English ("Due", "Reminder", "Today"). Only dates and times change with the locale.
- Replace the fixed English formats in WeekLabels.kt (DAY_MONTH, WEEKDAY_DAY_MONTH(_YEAR), HOUR_MINUTE where it shows
  reminder times), CompactDueLabel.kt, PlannerText.deadlineOutsideWeek, TaskDetailScreen, TaskEditorScreen (due and
  reminder values), HistoryRows/HistoryScreen, ReviewScreen, WeeklyPlannerScreen rows and overview, InboxRows, and
  ReminderNotifications (use the configuration locale there). Keep WeekdayNames, the week ranges, the Monday-first
  pickers and ISO week numbers as they are.
- Host tests (androidHostTest, like the existing WeekRangeFormat and MondayFirstLocale tests) under en-US, en-GB and
  bg-BG for the same dates: Tue 29 Dec 2026, Thu 31 Dec 2026, Fri 1 Jan 2027 (year shown when outside the current
  year), and a Sun 3 Jan 2027 09:00 reminder in ISO week 53. Show that formatting the same LocalDate in another locale
  changes only the text. Update the commonTest label tests (DueLabelTest, CompactDueLabelTest) to use the formatter
  through a test instance instead of fixed English, keeping their behavioural cases.

FU4: recurrence controls match the prototype (task-flow-prototype.html `.choice` and `.days`; target screenshot
follow-ups/F001/evidence/prototype/en-US-412/repeat-1-weekly-mwf.png; current Android
follow-ups/F001/evidence/device/r01-fu4-repeat-mwf-411dp-light.png).
- Repeat options (None/Daily/Weekly) and Weekly schedule options (Once per week/Choose days): one row of equal-width
  pills (weight 1f each), fully rounded, 1 dp outline, at least 38 dp visible height inside a 48 dp touch target,
  5 dp gaps, 14 sp medium labels. Selected: solid primary container fill = primary with onPrimary text and no check
  icon. Unselected: surface with an outline border and onSurface text.
- Weekday pills: seven equal-width pills in one row with 3 dp gaps, 12 sp labels, at least 40 dp height (48 dp touch
  target), the same selected fill. The labels are the locale's short names from WeekdayNames. At 411 dp and the default
  font the seven fit in one row, Mon–Sun, labels whole (no ellipsis).
- At 360 dp and 200 % text they may wrap (for example to two rows); never clip a label. Keep the semantics: each pill
  is a toggleable or selectable item with its full weekday name as the label, its selected state announced, and a
  48 dp target.
- Light and dark from theme roles (primary, onPrimary, outline, surface, onSurface); no hard-coded colours.
- Add a Compose device test (androidDeviceTest, like the existing acceptance tests) that, at the test device's width
  with the default font, shows all seven weekday pills share one row in Monday-to-Sunday order and Mon/Wed/Fri report
  selected. Do not run device tests; the coordinator will.

Ownership: the date and time formatting files in commonMain/androidMain planner (WeekLabels.kt, CompactDueLabel.kt,
TimeFormat*, a new TaskDateFormat*), PlannerText.kt (date text only), TaskDetailScreen.kt, TaskEditorScreen.kt, HistoryRows.kt,
HistoryScreen.kt, ReviewScreen.kt, ReviewRows.kt, InboxRows.kt, WeeklyPlannerScreen.kt (row and overview labels only),
App.kt (the provider), ReminderNotifications.kt, and their tests (DueLabelTest, CompactDueLabelTest, new locale host
tests, the new device test). If another file must change, report it.

Run `./gradlew.bat :composeApp:testAndroidHostTest`, `:composeApp:checkSharedSources` and `:androidApp:assembleDebug`
from apps/mobile when done. FU1/FU2 regressions failing is expected. Report the formats chosen per label with
en-US/en-GB/bg-BG examples, any deviation from the prototype (for example no seconds in reminder times), files changed
and test results.
