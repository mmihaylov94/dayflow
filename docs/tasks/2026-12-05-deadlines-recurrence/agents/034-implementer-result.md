I've implemented D034 (slice B). Main sources compile with the change, but the focused planner tests did not run. The host-test compile fails in a test file I don't own (`RecurrenceReviewRegressionTest.kt`).

## Step 5a: confirmed, so I used the plan's approach rather than a custom calendar
Evidence comes from the sources jars in the Gradle cache. On Android, `org.jetbrains.compose.material3:material3-android:1.13.0` (version catalog `composeMultiplatform = "1.13.0"`) redirects to **`androidx.compose.material3:material3-android:1.5.0`**, so I inspected that.
- **First day of the grid:** taken from `state.locale`. `DatePicker` uses `remember(state.locale) { state.calendarModel }`. `DatePickerState(locale, …)` creates a `DatePickerStateImpl`, whose model comes from `createCalendarModel(locale)`, which is `CalendarModelImpl` on API 26 and up (our minSdk is 26). `CalendarModelImpl.firstDayOfWeek = WeekFields.of(locale).firstDayOfWeek.value`. Both the weekday header order and the month grid offset use that value.
- **Android 16 honours the `fw` keyword.** In the SDK sources (`android-36.1`), `java.time.temporal.WeekFields.of(Locale)` calls `CalendarDataUtility.retrieveFirstDayOfWeek(locale, icuDefault)`, which checks `locale.getUnicodeLocaleType("fw")` and returns MONDAY for `"mon"`. Only these SDK sources are installed, so API 26–33 is still unverified (the K-6 limit).
- **Partly holds, but in the safe direction:** the selected-date headline does not use `state.locale` at all. `DatePickerDefaults.DatePickerHeadline` formats with `defaultLocale()`, which is `LocalLocale.current.platformLocale`, so it always follows the device locale.
- **Date-entry pattern:** comes from `CalendarModelImpl.getDateInputFormat(calendarModel.locale)` via `DateTimeFormatterBuilder.getLocalizedDateTimePattern(SHORT, null, chrono, locale)`, which on Android reads the ICU `ExtendedCalendar` pattern. Nothing on that path reads `fw`, so en-US should stay month-first and en-GB day-first. That is a reading of the source, not a test; the emulator check has to confirm it.
- **Weekday names, month and year label, day numbers:** come from `DayOfWeek.getDisplayName`, the ICU skeleton formatter and `NumberFormat`. None of these read `fw`.

## Files changed
- `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerRows.kt`
- `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerText.kt`
- `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerUiState.kt` (KDoc only)
- `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt`
- `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt`
- `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`
- new `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\CalendarLocale.kt`
- new `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\planner\CalendarLocale.android.kt`

## Behaviour as implemented
- **Item 3, the toggle:**
  - `PlannerRow.DueTodayToggle(count, isExpanded)` has the key `"due-toggle"` and appears only when more than `DUE_TODAY_PREVIEW` (3) tasks are due today. It reads "Show all N" when collapsed and "Show fewer" (`PlannerText.SHOW_FEWER`) when expanded.
  - The ViewModel's `observeDue` resets `isDueTodayExpanded` to false whenever an applied list has 3 or fewer tasks due today. The date-change reset is unchanged.
  - K-5: tapping "Show fewer" waits a frame, finds the toggle in the latest rows and calls the existing `revealItem`. That leaves the list alone if the toggle is fully visible above the add button and snackbar; otherwise it scrolls the toggle to the top.
- **Item 4, no subtitle in Due today:** the new `fun PlannerRow.showsDueLabel(): Boolean` returns true for `TaskItem` and for `DueItem` in Overdue, and false for `DueItem` in Due today. `TaskRow(…, showDueLabel, …)` hides the label when it is false. The checkbox, tap target, notes indicator and 52 dp minimum height are unchanged.
- **Item 5, Monday-first picker:**
  - `@Composable internal expect fun rememberMondayFirstCalendarLocale(): CalendarLocale` in commonMain. The androidMain actual remembers `mondayFirstLocale(LocalConfiguration.current.locales[0])`, keyed on the base locale.
  - The host-testable pure function is **`internal fun mondayFirstLocale(base: java.util.Locale): java.util.Locale`**, in package `app.dayflow.planner`, file `CalendarLocale.android.kt`. It does `Locale.Builder().setLocale(base).setUnicodeLocaleKeyword("fw", "mon").build()` and returns `base` on `IllformedLocaleException` (K-7).
  - `DueDatePickerDialog`, used by both flows, now calls `rememberSaveable(locale, saver = datePickerStateSaver(locale)) { DatePickerState(locale = locale, initialSelectedDateMillis = datePickerMillis(initial)) }`. The saver keeps the selected date, the displayed month and whether input mode is on (K-6).
  - The UTC-millis conversion is unchanged.

## Deviations
- The screen parameter is still named `onShowAllDue`, even though it now toggles both ways. Renaming it would mean editing `App.kt`, which I don't own.
- The saver stores input mode as a boolean (`displayMode == DisplayMode.Input`) rather than Material's internal `DisplayMode.value`.

## Checks
- **Command** (run from `apps/mobile`, after `./gradlew --status` showed the only daemon IDLE): `./gradlew :composeApp:checkSharedSources :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*' --console=plain`
- **Exit code 1**, BUILD FAILED in 2m 16s. Log: `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d034-check1.log`
- `checkSharedSources`: UP-TO-DATE, so it passed with the new commonMain file.
- `compileAndroidMain`: UP-TO-DATE. An earlier build had already compiled the current sources; `CalendarLocale_androidKt.class` is newer than its source. No `e:` or `w:` lines point at my files.
- `compileAndroidHostTest`: FAILED with `RecurrenceReviewRegressionTest.kt:137:39 Suspension functions can only be called within coroutine body.` The non-suspend local `fun assertHistoryKept` calls the suspend `harness.seriesOf`. That file belongs to the test writer.
- **Planner tests: NOT RUN** (0 executed), blocked by that compile error. The results reflect whatever D033 and D035 had on disk at the time.

## Test changes needed (D035)
1. Fix `RecurrenceReviewRegressionTest.kt:137` (make `assertHistoryKept` suspend, or move the call), then rerun the focused command.
2. No test still refers to `ShowAllDue`. `PlannerRowsDueTest` and `WeeklyPlannerDueOverviewTest` already use `DueTodayToggle`, `SHOW_FEWER` and `showsDueLabel`, and nothing in androidDeviceTest uses "Show all".
3. New host test in androidHostTest for `mondayFirstLocale`:
   - en-US becomes `en-US-u-fw-mon`, and language, country, script and existing extensions are kept (for example `de-DE-u-ca-gregory` keeps `ca`).
   - K-7 fallback: an ill-formed variant such as `Locale("en", "US", "x")` comes back unchanged.
   - Optionally, `WeekFields.of(mondayFirstLocale(Locale.US)).firstDayOfWeek == MONDAY`. This only proves desktop-JDK behaviour, not Android.
4. Device harness: Due-today overview rows show no "Due today" subtitle, while category rows and Overdue rows keep their labels.

Device behaviour still has to be checked on the emulator:
- the K-5 scroll;
- the en-US and en-GB picker patterns;
- rotation with the picker open.

API 26–33 support for `-u-fw-mon` remains the known limit (K-6).
