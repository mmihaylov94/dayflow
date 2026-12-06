The class KDoc in `MondayFirstLocaleTest.kt` is rewritten, and the scoped check passed with exit code 0. Only that file changed, and the task names were as you gave them.

## New KDoc (lines 20–28)
```
/**
 * The Monday-first calendar locale (prompt 002 item 5, K-7; prompt 003): the picker locale gets the `fw=mon` and
 * `rg=gbzzzz` Unicode keywords, which move only the first column of the picker's calendar.
 *
 * These tests check the keywords, that language, country, script, variant and other extensions are retained, the
 * fallback for an ill-formed locale, and `WeekFields` on the host JVM.
 *
 * The host JDK applies `rg` to date patterns and Android does not (decision Q-6), so the date-entry format is not
 * asserted here. It is proven on the device by `MondayFirstDatePickerAcceptanceTest`.
 */
```
The K-6 pointer is gone.

## Check
- **Command:** `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.MondayFirstLocaleTest' --console=plain`. The daemon (pid 11496) was idle beforehand.
- **Result:** BUILD SUCCESSFUL in 1m 2s, exit code 0.
- **Test count:** `MondayFirstLocaleTest` ran 8 tests with 0 failures, 0 errors and 0 skipped.
- **Log:** `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d057-check.log`
- **Limitations:** I ran no device tests, as instructed, since the change is comment-only.
