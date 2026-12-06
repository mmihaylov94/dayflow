Note (coordinator): the first run stopped at the 80-turn limit with the partial text "Full command green. Final check of my changed paths." The coordinator resumed the same agent once to delete scratch files and return this report.

## J2 API

The ViewModel and state API are stable. Everything is in `commonMain/.../planner/`.

**Destinations:** `enum class PlannerDestination { Week, Inbox, Review, History }`, held in `uiState.destination`. It survives rotation, and a fresh process opens on Week. The editor is drawn over whichever destination it was opened from, so closing it returns there.

**`WeeklyPlannerViewModel`: new public functions**
- **Navigation:** `openInbox()`, `openReview()`, `openHistory()`, `returnToWeek()`. Opening the review clears the selection and writes and generates nothing. The history is observed only while it is shown.
- **Retry and Inbox:** `retryInbox()`, `retryReview()`, `retryHistory()`, `toggleInboxCompletedExpanded()`.
- **Review selection:** `toggleReviewSelection(task)`, `selectAllReview()`, `clearReviewSelection()`.
- **Week chooser:** `openScheduleChooser(task)` (from Inbox), `openMoveChooser()` (from Review), `moveChooserToPreviousWeek()`, `moveChooserToNextWeek()`, `selectChooserWeek(week)`, `dismissWeekChooser()`, `confirmMove()` (exactly one `moveTasks` call, guarded against double taps).
- **Editor week and reminder:** `scheduleEditorWeek()`, `moveEditorToInbox()`, `openReminderPicker()`, `pickReminderTime(LocalTime)`, `dismissReminderTimePicker()`, `removeReminder()`. The reminder date goes through the existing `pickDate` with the new `DatePickerPurpose.Reminder`.
- **Notifications:** `onNotificationAccessChanged(NotificationAccess)`, `acknowledgeNotificationRequest(id)`.
- **Reminder tap:** `openTaskFromReminder(id)`.
- **Changed behaviour:**
  - `startNewTask` uses no week when called from Inbox.
  - `startEditing` carries `weekStart` (it can be null) and `reminderAt`.
  - `confirmDiscard` and `dismissDiscardPrompt` handle a reminder tap that arrived while the editor was dirty.

**New state on `WeeklyPlannerUiState`** (all have defaults): `destination`, `inbox: TaskListState`, `isInboxCompletedExpanded`, `review: TaskListState`, `reviewSelection: Set<TaskId>`, `history: HistoryState`, `weekChooser: WeekChooserState?`, `notificationRequest: NotificationRequest?`.

**New types**
- `TaskListState`: Loading, Loaded(tasks) or Failed, plus a `loadedTasks` helper.
- `HistoryState`: Loading, Loaded(entries) or Failed. `HistoryEntry(task, completedAt: LocalDateTime)`.
- `WeekChooserState(taskIds, week, isMoving)` and `NotificationRequest(id)`.
- `ReminderError { PAST, OUTSIDE_WINDOW }`.
- `ReminderNotice { NOTIFICATIONS_OFF, MAY_ARRIVE_LATE }`, with `reminderNotices(reminderAt, access, exactTiming)`.

**Editor state changes**
- `EditorFields.week` is now `WeekStart?`, and `reminderAt: LocalDateTime? = null` is appended.
- `TaskEditorState` gains `task` (the stored task), `reminderTimeDate`, `reminderError` and `initialReminderPassed`, plus `canMoveToInbox` and `isReminderPassed`.

**New messages:** `SavedToInbox`, `MovedTasks(count, week)`, `MoveFailed(ids, week)` with Retry, `OpenedTaskMissing`, `OpenTaskFailed` with Retry.

**Pure helpers the test writer can call**
- Rows: `plannerShortcuts(inbox, review)`, `WeeklyPlannerUiState.shortcuts()`, `Task.hasUpcomingReminder(now)`, `inboxRows(...)`, `reviewRows(...)`, `Task.reviewRepeatLabel()`.
- History: `historyRows(entries)`, `HistoryEntry.detailText()`, `HistoryEntry.dueLabel(today)`.
- Formatting: `formatClockTime`, `formatReminder`, `formatHistoryDate`.
- `saveScopeChoice` now counts a reminder change towards BOTH.

## Outcome
Done. Inbox, Review, History, the week chooser, the editor's week and reminder rows, the shortcut row, the bell and the `App` wiring are all in, and the full check is green. The phase-1 gaps are closed: saving an existing task keeps its `reminderAt`, an Inbox task opens with "No week · Inbox", and saving to Inbox is handled correctly. All my scratch tests are deleted.

## Changed paths
All under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\`:
- **Modified:** `commonMain/kotlin/app/dayflow/App.kt`, and in `planner/`: `EditorScope.kt`, `PlannerIcons.kt`, `PlannerRows.kt`, `PlannerText.kt`, `PlannerUiState.kt`, `TaskEditorScreen.kt`, `WeekLabels.kt`, `WeeklyPlannerScreen.kt`, `WeeklyPlannerViewModel.kt`.
- **New in `planner/`:** `InboxScreen.kt`, `InboxRows.kt`, `ReviewScreen.kt`, `ReviewRows.kt`, `HistoryScreen.kt`, `HistoryRows.kt`, `WeekChooserSheet.kt`, `ReminderTimePickerDialog.kt`, `ListScreen.kt` (the Damson bar and Iris panel shared by the three list screens), `TimeFormat.kt`.
- **New:** `androidMain/kotlin/app/dayflow/planner/TimeFormat.android.kt`.

## Screens and copy (all in PlannerText.kt)
- **Shortcut row:** "Inbox N", "Review N" (hidden at 0) and "History". Read aloud as, for example, "Inbox, 3 tasks".
- **Inbox:** title "Inbox".
  - Each row has a checkbox, category icon and name, and a "Schedule" button.
  - "Completed (N)" is a collapsed section.
  - The plus button is labelled "Add to Inbox".
  - Empty: "Nothing in your Inbox. Tasks without a week appear here."
- **Review:** title "Unfinished from earlier weeks", grouped by week, oldest first.
  - Each row has a checkbox read as "Select “{title}”", plus "Repeats daily" or "Repeats weekly" on occurrences.
  - "Select all" and "Clear" at the top.
  - A pinned "Move N to…" button, which reads "Move to…" and is disabled when nothing is selected.
  - Empty: "No unfinished tasks in earlier weeks."
- **Week chooser:** "Move to week", with "This week" and "Next week" chips, arrows around the range, and a "Move" button that reads "Moving…" while busy.
  - Success: "Moved N tasks to {range}" with Show.
  - Failure: "Couldn't move the tasks." with Retry.
- **History:** title "Completed", grouped under "Today", "Yesterday" or "Fri 4 Dec 2026".
  - Rows show the title, "Work Tasks · 14:32" and the plain due label for occurrences.
  - Tapping opens the task. There is no checkbox or swipe.
  - Empty: "No completed tasks yet."
- **Editor, Week row:** "No week · Inbox" with "Schedule". "Change" also offers "Move to Inbox", except on repeating or series-linked tasks.
- **Editor, Reminder row:**
  - Value: "None" or "Fri 11 Dec 2026, 09:00", with " (passed)" for an unchanged reminder that has passed.
  - Buttons: "Set reminder", or "Change" and "Remove".
  - Errors: "Choose a time in the future." and "For a repeating task, choose a reminder within 6 days of the due date."
  - Notices: "Notifications are off for Dayflow, so reminders won't appear." with Settings, and "Reminders may arrive up to an hour late." with "Allow exact timing".
- **Other messages:** "Saved to Inbox." with Show, "This task no longer exists.", "Couldn't open the task." with Retry.

## Existing tests changed
None. All 349 existing planner tests pass unmodified.

## Checks (from apps/mobile)
1. `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'`
   - First try: exit 1. The compile errors were in W-impl-A's in-progress `androidHostTest/.../reminder/ReminderReconcilerTest.kt:82` and `ReminderRescheduleReceiverTest.kt:50`.
   - Retry: exit 1 with a `NoSuchFileException` in the test-results folder, apparently from a concurrent run.
   - Next run: exit 0, 22 suites, 349 tests, 0 failures.
2. A throwaway `ZzImplBScratchTest` exercised:
   - Inbox capture and "Saved to Inbox"
   - reminder kept on save, and repeat setting the week
   - a review move
   - the past-time error, the 6-day window error and asking for notifications once
   - opening a task from a reminder (missing task and Inbox task) and History grouping

   It ran with exit 0, 5 tests passed, and the file is deleted.
3. `./gradlew :composeApp:checkSharedSources :composeApp:testAndroidHostTest`: exit 0, 53 suites, 821 tests, 0 failures, 0 skipped. That count includes the other agents' tests present at that moment.

**Not run:** `assembleAndroidDeviceTest`, the `androidApp` compile, lint, and any device or visual check. The acceptance harness still calls `App(tasks, backHandler)`, which still compiles against the defaults, but I didn't build it.

## Deviations and interpretations
- **Shortcut row placement:** it is the first item in the week list, kept out of `plannerRows()` so existing row-index tests don't change. Reveal and "Show fewer" scrolling account for it. It also shows above the loading and failed states. The Review chip has no icon, because only inbox, history and notifications icons were requested.
- **"Add to Inbox":** the button is the round plus-only button from DESIGN.md, with "Add to Inbox" as its accessible name, not an extended button with text.
- **24-hour times:** History and the reminder value always use 24-hour `HH:mm`, as the plan's copy shows. Only the time picker follows the device's 12/24-hour setting.
- **Icon sources:** I wrote the path data for inbox, history and notifications from Material's baseline icons. I did not check them against the Android Studio icon bundle, and the source comments say so.
- **Bell refresh:** "now" is read whenever the list redraws. A reminder that passes while the list sits unchanged keeps its bell until the next redraw.
- **Review row tap:** tapping a review row toggles its selection rather than opening the editor; the plan didn't specify.

## Open items
- `openTaskFromReminder` ignores a tap while the editor is saving or deleting.
- A reminder error doesn't move focus to the Reminder row; it shows inline only.
- The notifications-off wording and the error texts for Inbox, Review and History are new copy. Like the rest of the screen copy, they need owner review.
- Device and visual acceptance of the new screens on API 26 and 36 is still owed.
