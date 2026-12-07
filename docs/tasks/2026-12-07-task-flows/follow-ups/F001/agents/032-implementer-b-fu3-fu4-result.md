FU3 and FU4 are implemented and nothing is committed. Host tests run 1664 with 16 failures before my one test fix; the 15 that remain are all the expected FU1/FU2 regressions. The shared-source check, `assembleDebug` and the device-test build pass. I ran no device tests and took no screenshots.

## FU3: task dates follow the phone's locale
I added a `TaskDateFormat` interface with an Android implementation that takes the configuration's locale and uses ICU best patterns, always in GMT. It is provided as `LocalTaskDateFormat` in `App.kt`, next to `LocalWeekRangeFormat`, with no English fallback. Shared code still reads no locale or time zone. The app's own words ("Due", "Overdue", "Reminder", "Today", "Yesterday") stay English.

Example dates are Thu 31 Dec 2026, Fri 1 Jan 2027 (another year) and a reminder on Sun 3 Jan 2027 at 09:00, in ISO week 53. All strings come from the Robolectric (sdk 36) host tests.

| Label | Form | en-US | en-GB | bg-BG |
|---|---|---|---|---|
| Due labels: rows (date style), details, Inbox, overview, History, notification | weekday, day, short month; year only outside the current year | Due Thu, Dec 31 / Due Fri, Jan 1, 2027 | Due Thu 31 Dec / Due Fri, 1 Jan 2027 | Due чт, 31.12 / Due пт, 1.01.2027 г. |
| Overdue, and a deadline outside its row's week | day and short month | Overdue · Dec 29, 2026 | 29 Dec | 29.12 |
| Weekly and Review rows | short weekday from `WeekdayNames` (unchanged) | Thu | Thu | чт |
| Spoken due labels | long weekday and month, same locale | Due Thursday, December 31 | Due Thursday 31 December | Due четвъртък, 31 декември |
| Editor Due date | locale's full date | Thursday, December 31, 2026 | Thursday, 31 December 2026 | четвъртък, 31 декември 2026 г. |
| Reminder (editor and details) | numeric date with 4-digit year, then time, following the system 12/24-hour setting | 1/3/2027, 9:00 AM | 03/01/2027, 09:00 | 3.01.2027 г., 09:00 |
| History date heading | as due labels, without "Due" | Tue, Dec 29 | Tue 29 Dec | вт, 29.12 |
| History completion time | fixed 24-hour (unchanged) | 09:05 | 09:05 | 09:05 |
| Deadline-outside-week message | weekday, day, short month, no year | Deadline Thu, Dec 31 is outside Dec 7–13, 2026. | | |

Kept as they were: `WeekdayNames`, the week ranges, the Monday-first pickers and ISO week numbers.

**Differences from the prototype:**
- **No seconds in reminder times.** The prototype shows "9:00:00 AM" and "09:00:00 ч.".
- **24-hour times are padded to two digits** ("09:00" in every locale).
- **Bulgarian 24-hour reminders have no "ч." suffix.** Android's ICU best pattern doesn't add it; the prototype shows "09:00:00 ч.".
- **Year forms follow Android's ICU**, for example en-GB "Fri, 1 Jan 2027" with a comma.
- **ICU inserts narrow no-break spaces** before "AM"/"am" and before "г.".
- **History headings now drop the year within the current year, as the prototype does:** "Fri 4 Dec" instead of "Fri 4 Dec 2026".
- **The deadline-outside-week message keeps its weekday-day-month shape.** The prototype uses the medium date style there.

## FU4: recurrence controls
The new `RepeatPills.kt` replaces the FilterChips for Repeat, Weekly schedule and the weekdays:
- **Option rows:** one row of equal-width pills, fully rounded, 1 dp outline, 38 dp visible inside a 48 dp touch target, 5 dp gaps, 14 sp medium labels.
- **Selected pill:** filled with primary, onPrimary text, primary border, no check icon.
- **Unselected pill:** surface fill, outline border, onSurface text. All colours are theme roles; disabled pills are dimmed to 38%.
- **Weekday pills:** seven equal-width pills, 3 dp gaps, 12 sp labels, 40 dp visible inside 48 dp. The short labels come from `WeekdayNames`.
- **Wrapping:** if a label wouldn't fit its pill (measured at the current font scale), the weekdays wrap into rows of 4, then 3, 2 or 1, keeping equal widths. A long option label wraps inside its pill. No label is clipped.
- **Semantics:**
  - Each weekday is still toggleable (role Checkbox), named with its full weekday name, with its on/off state.
  - Repeat and schedule options are selectable inside a selectable group. The role changed from Checkbox (FilterChip) to RadioButton.
  - The existing device-test selectors (`isSelectable`, `isToggleable`, the group's children) still match.
- **New device test** `RepeatPillsAcceptanceTest`, written but not run: at the device width and default font, the seven pills share one row Mon–Sun with equal widths and whole labels, Mon/Wed/Fri are on, and each option row is a single row.

## Files changed (in `apps/mobile/composeApp/src/`)
**New:**
- `commonMain/.../planner/TaskDateFormat.kt`
- `androidMain/.../planner/TaskDateFormat.android.kt`
- `commonMain/.../planner/RepeatPills.kt`
- `commonTest/.../testing/EnglishTaskDateFormat.kt`: en-GB-shaped test instance
- `commonTest/.../testing/TaggingTaskDateFormat.kt`
- `commonTest/.../planner/WeekdayColumnsTest.kt`
- `androidHostTest/.../planner/AndroidTaskDateFormatTest.kt`: en-US, en-GB and bg-BG
- `androidDeviceTest/.../acceptance/RepeatPillsAcceptanceTest.kt`

**Modified, owned:**
- `WeekLabels.kt`, `CompactDueLabel.kt`, `PlannerText.kt` (date text only)
- `TaskDetailScreen.kt`: new `today` parameter, used for the year rule
- `TaskEditorScreen.kt`, `HistoryRows.kt`, `HistoryScreen.kt`, `ReviewScreen.kt`
- `WeeklyPlannerScreen.kt` (row label only)
- `App.kt`: provider, and passes `today` to details
- `ReminderNotifications.kt`

**Outside the list — please check before merging:**
- **`ChecklistEditorSection.kt`, one line.** `PlannerText.inputErrorMessage` now needs the date formatter, so this call passes `LocalTaskDateFormat.current`. C owns this file for FU2, so this line may conflict when merging.
- **`DeadlineConflictDialog.kt`, one line.** Its `deadlineOutsideWeek` call needed the formatter too.

**Tests outside the list:**
- `MondayFirstDatePickerAcceptanceTest` builds the expected editor date with `AndroidTaskDateFormat(flavour.locale)`.
- `CompactRowAcceptanceTest` provides the English instance.
- `WorkedExampleIntegrationTest` needed the new argument.

## Changed test expectations (old → new)
- **History heading** (`WeeklyPlannerHistoryTest`): "# Fri 4 Dec 2026" → "# Fri 4 Dec". The year now shows only outside the current year, as in the prototype.
- **Editor date** (`WeekHeaderLabelsTest`): "Fri 11 Dec 2026" → "Friday 11 December 2026"; "Sat 2 Jan 2027" → "Saturday 2 January 2027". Reason: the locale's full date.
- **Reminder value** (`WeeklyPlannerReminderTest`): "Fri 11 Dec 2026, 21:05" → "11/12/2026, 21:05". I added 12-hour cases ("9:05 pm") and renamed the test.
- **`ReminderAlarmReceiverTest`:** the existing test is now pinned to `@Config(qualifiers = "en-rGB")`, so its "Due Fri 11 Dec" stays. Without the pin, Robolectric's en-US would give "Due Fri, Dec 11". I added a bg-BG case: "Due пт, 11.12".
- **`DueLabelTest` and `CompactDueLabelTest`:** every behavioural case is unchanged and now runs through the test instance. Each gains a case using `TaggingTaskDateFormat` showing that every date and spoken form comes from the formatter.

## Test results
| Check | Result |
|---|---|
| `:composeApp:testAndroidHostTest` | 1664 tests, 16 failed. Fifteen are the expected FU1/FU2 regressions (`TaskSplitReminderTest` 5, `WeeklyPlannerDraftTest` 6, `WeeklyPlannerEditorMoreTest` 4). The sixteenth was my own wrong expectation in `AndroidTaskDateFormatTest` (an "other year" case); I fixed it and re-ran the affected classes: `AndroidTaskDateFormatTest` 10/10, `ReminderAlarmReceiverTest` 13/13, `DueLabelTest` 11/11, `CompactDueLabelTest` 11/11, `WeekdayColumnsTest` 3/3. |
| `:composeApp:checkSharedSources` | passed |
| `:androidApp:assembleDebug` | passed |
| `:composeApp:assembleAndroidDeviceTest` | passed; all device-test sources compile |

I didn't re-run the full host suite after that fix.

## Not done (left to the coordinator)
- **Device tests:** the new `RepeatPillsAcceptanceTest`, the edited `CompactRowAcceptanceTest` and `MondayFirstDatePickerAcceptanceTest`, and the existing weekday-chip and editor-focus tests that now hit the new pills.
- **Screenshots:** FU3 in the three locales, FU4 light/dark at 411 dp, and 360 dp at 200% text.
