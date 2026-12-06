I changed both KDoc comments as asked. Only comment text changed; no code. I rewrapped the edited lines so none is longer than 120 characters. Gradle was not run, as instructed.

**`C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`**, `DueDatePickerDialog` KDoc:
```kotlin
/**
 * Material's date picker in a dialog, opened on [initial], with [title] above the calendar, OK and Cancel. The calendar
 * starts on Monday in every locale on API 26 and later (verified on API 26, 32 and 36):
 * [rememberMondayFirstCalendarLocale] gives the picker alone the device locale with week-data keywords, so names, the
 * headline, digits and the date-entry pattern still follow the device locale. The picker works in UTC midnight
 * milliseconds, converted by [datePickerMillis] and [dateFromPickerMillis] so the local date never shifts. The
 * selection, displayed month and input mode survive rotation. Back and tapping outside cancel.
 */
```

**`C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\planner\CalendarLocale.android.kt`**, `mondayFirstLocale` KDoc:
```kotlin
/**
 * [base] with the Unicode keywords `fw=mon` (first day of week: Monday) and `rg=gbzzzz` (region override for week
 * data: Great Britain), replacing any existing values of those two keywords and keeping its language, script, region,
 * variant and other extensions. Used for the date picker's locale only.
 *
 * Material's calendar model takes the grid's first column from `WeekFields.of(locale)`. API 36 honours `fw`.
 * API 26–32 read the week data by region and ignore `fw`, but honour `rg`; measured on API 26 and API 32 (task
 * audit evidence/p003/014 and 016). `rg` is set on every API level, so API 33–35, where `fw` support was not
 * measured, do not depend on it. `rg` changes only the week data: date patterns, month and weekday names, the
 * headline, digits and the calendar system were measured unchanged across 8 locales on API 26, 32 and 36.
 *
 * Returns [base] unchanged if it cannot be rebuilt as a well-formed BCP 47 locale.
 */
```

**Still open from D051:** the host test `MondayFirstLocaleTest.dateEntryPatternsKeepTheirLocaleOrder` fails because of how the desktop JVM handles `rg`, as reported earlier. It needs a decision from the coordinator or the test writer.
