I made the change and 7 of the 8 `MondayFirstLocaleTest` tests now pass. The focused check still exits 1 because `dateEntryPatternsKeepTheirLocaleOrder` fails. That test checks how the host JVM's own date library handles `rg`, which is not how Android handles it, so a product-code fix can't make it pass.

**Diff summary** (only the two files the brief names):
- `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\planner\CalendarLocale.android.kt`:
  - `mondayFirstLocale(base)` now builds the locale with `Locale.Builder().setLocale(base).setUnicodeLocaleKeyword("fw", "mon").setUnicodeLocaleKeyword("rg", "gbzzzz").build()`. Any existing `fw` or `rg` value is replaced, and everything else on the locale is kept.
  - The signature and the fallback to `base` on `IllformedLocaleException` are unchanged.
  - The KDoc now gives the reason: API 26–32 read week data by region and ignore `fw` but honour `rg` (evidence/p003/014 and 016), and API 33 and later honour `fw`. It also records that `rg` changes only week data, with formats measured unchanged across 8 locales on API 26, 32 and 36, and that only the picker locale uses this.
- `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`: `DueDatePickerDialog`'s KDoc (around line 773) now says the calendar starts on Monday on every supported API level. It explains that only the picker gets the device locale plus the week-data keywords, so names, headline, digits and the date-entry pattern still follow the device locale. There is no code change in this file.

**Check:** the only Gradle daemon was idle (`./gradlew --status`). From `apps/mobile` I ran `./gradlew :composeApp:checkSharedSources :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.MondayFirstLocaleTest' --console=plain`.
- **Exit code 1**, BUILD FAILED in 1m 13s. `checkSharedSources` and `compileAndroidMain` passed.
- 8 tests ran: 7 passed and 1 failed. Every tag and keyword test passes, along with the K-7 fallback, the `WeekFields` Monday checks and the French names test.
- The failure is `dateEntryPatternsKeepTheirLocaleOrder`: `expected:&lt;[M/d/y]y&gt; but was:&lt;[dd/MM/]y&gt;`. The US short pattern built from `mondayFirstLocale(Locale.US)` came out in UK day-first order.
- Log: `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d051-check.log`. Report: `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\build\test-results\testAndroidHostTest\TEST-app.dayflow.planner.MondayFirstLocaleTest.xml`.

**Surprise (decision needed):** the host JVM and Android disagree about `rg`.
- **Host JVM:** the Robolectric host tests use the desktop JDK's date library. There, `DateTimeFormatterBuilder.getLocalizedDateTimePattern` applies the `rg` region override to date patterns too (upstream code goes through `CalendarDataUtility.findRegionOverride`). So `en-US-u-…-rg-gbzzzz` gives `dd/MM/y` on the host.
- **Android:** `getLocalizedDateTimePattern` is replaced with an ICU `ExtendedCalendar` lookup (I read this in the `android-36.1` sources for D034). The plan's device probes measured the patterns unchanged on API 26, 32 and 36.
- **Effect:** the US-month-first requirement on Android can only be shown by the device test. The host test asserts JDK behaviour that doesn't match Android, so it can't pass with the planned `rg=gbzzzz` change.
- **Options:** the test writer (D050's owner) could drop or relax that host assertion and rely on `MondayFirstDatePickerAcceptanceTest` for the date-entry order on devices. Alternatively, the host test could check only that `fw` leaves the pattern alone, plus the keyword assertions. I haven't touched the test, since it isn't mine.
- **Device runs:** I didn't run them (the test writer owns those). The en-US date-entry order with `rg=gbzzzz` on Android still depends on those runs and the existing probe evidence.

The other two items from earlier assignments are unchanged:
- The D034 host-test compile error at `RecurrenceReviewRegressionTest.kt:137` was not visible in this run: `compileAndroidHostTest` was UP-TO-DATE and compiled.
- D040's emulator check is still open: how the "Show fewer" scroll looks at 200% text or with 10 or more tasks due today.
