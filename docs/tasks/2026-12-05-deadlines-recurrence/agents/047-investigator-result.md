I stopped probing as D047 asked. The bug is **CONFIRMED** as an application defect. The root cause is established from the in-app reproduction plus the API 32 and API 36 framework bytecode. The runtime locale probe never ran, so the candidate table is mostly not measured, and no fix route has been checked on a device yet.

## Environment and reproduction
- **Revision:** branch `feat/2026-12-05-deadlines-recurrence`, HEAD `fc26ce9`. `./gradlew :androidApp:assembleDebug` reported UP-TO-DATE (47 of 48 tasks), and no source file is newer than the APK. Log: `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d046-assemble.log`.
- **Device:** emulator-5556, API 32, release string "12", userdebug, en-US. I installed the APK with `adb -s emulator-5556 install -r` (installed 06:47:58).
- **Steps:**
  1. Launch the app and tap "Add task to Work Tasks".
  2. Tap "Pick date". The deadline picker header reads Sunday to Saturday, and Dec 1 (a Tuesday) sits in the 3rd column.
  3. Switch to text input. It shows "Date, MM/DD/YYYY" and "12/06/2026", so the US format is kept.
  4. Cancel, then tap Repeat "Weekly" with no due date. The "Choose the first due date" picker shows the same Sunday-first grid.
- **Expected:** Monday in the first column in both pickers. **Actual:** Sunday.
- **Evidence** (all in `c:\Users\mmiha\Programming\Dayflow\.dayflow\p003-ui\`):
  - `api32-enUS-deadline-picker.png` and `.xml`
  - `api32-enUS-deadline-input.xml` (the matching `.png` was taken while the dialog was still changing and I have not looked at it)
  - `api32-enUS-repeat-picker.png` and `.xml`

## Root cause
- **App side:** `TaskEditorScreen.kt:787-789` passes `rememberMondayFirstCalendarLocale()` into `DatePickerState`. `CalendarLocale.android.kt:23-24` builds that locale by adding only the Unicode keyword `fw=mon`.
- **Material3 side:** on API 26 and above, `createCalendarModel` picks `CalendarModelImpl` (`CalendarModel.android.kt:27-33`). Its `firstDayOfWeek` comes from `WeekFields.of(locale)` (`CalendarModelImpl.android.kt:64`). That value orders the weekday header (`DatePicker.kt:1892-1902`) and offsets the grid (`CalendarModelImpl.android.kt:201-207`).
- **Platform, API 32:** `WeekFields.of(Locale)` simply returns `android.icu.util.Calendar.getInstance(locale).getWeekData().firstDayOfWeek`. Nothing in API 32's libcore or ICU reads `fw`; a search of both disassembled jars finds no code using the string "fw". ICU picks the week data by region:
  - it uses `rg` only when the value is exactly 6 characters and ends in "ZZZZ", taking the first two letters;
  - otherwise it uses the locale's country. For en-US that is US, which is Sunday-first.
- **Platform, API 36:** `WeekFields.of` also calls `CalendarDataUtility.retrieveFirstDayOfWeek(locale, icuValue)`, which reads `fw` and returns Monday for "mon". API 36's ICU `Calendar.createInstance` and its constructor also read `fw`. That is why the current fix works on API 36 and does nothing on API 32.
- **Bytecode outputs** (pulled read-only and disassembled with dexdump), all in `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d046\`:
  - `fw32\WeekFields.of.txt`
  - `fw36\WeekFields.of.txt`
  - `fw36\CalendarDataUtility.retrieveFirstDayOfWeek.txt`
  - `icu-region-weekdata.txt`
- **Other explanations ruled out:**
  - A stale APK: the build was up to date and freshly installed.
  - The legacy model: it is only used below API 26.
  - The headline's `defaultLocale()`: it does not affect the grid.
- **Not checked at runtime:** I did not read back the locale tag the app actually passes; that it is `en-US-u-fw-mon` comes from the source.

## Candidate table
"Pred." means predicted from the bytecode, not measured.

| Locale | API 32 first day | API 36 first day | SHORT pattern / Dec 11 | Names / header |
|---|---|---|---|---|
| en-US-u-fw-mon (current app) | **Sunday, measured in app** | Monday (works per the brief) | **MM/DD/YYYY, measured in app** | English, "December 2026", measured in app |
| en-US | Pred. Sunday | not measured | not measured | not measured |
| en-US-u-rg-gbzzzz | Pred. Monday (6 characters ending ZZZZ) | Pred. Monday | not measured | not measured |
| en-US-u-fw-mon-rg-gbzzzz | Pred. Monday | Pred. Monday | not measured | not measured |
| en-US-u-rg-001zzzz | Pred. Sunday (7 characters, ignored) | not measured | not measured | not measured |
| en-GB, plus `fw` or `rg` variants | Pred. Monday | Pred. Monday | not measured | not measured |
| en-MP, en-001, en-150, en-IE, en-US-u-ca-iso8601 | not measured | not measured | not measured | not measured |

## Fix routes (none checked on a device)
1. **Keep `fw=mon` and add a Monday-first `rg` region** (for example `-u-fw-mon-rg-gbzzzz`).
   - This is the most likely locale-only route. The bytecode predicts Monday on both APIs.
   - Unverified: whether `rg` leaves the SHORT pattern, names, header and digits unchanged.
   - Risks:
     - `rg` also changes the week's minimum days (GB uses 4) and the region's preferred calendar. For example, a th-TH header might switch from Buddhist to Gregorian years.
     - It would override an `rg` the user already has.
2. **Swap the region** (for example en-US to en-MP). This only works language by language and is fragile. I do not recommend it.
3. **Use `ca-iso8601`.** This changes `Chronology.ofLocale`, and the patterns could change on newer ICU. Not measured.
4. **Build a custom Monday-first grid.** This is deterministic and does not depend on the platform, but it is more work and needs a DESIGN.md check, which I have not done.
5. **Other Material3 hooks:** there are none. `firstDayOfWeek` and the calendar model are internal, and `CalendarLocale` is the final `java.util.Locale`. Reflection is too fragile. Whether a newer Material3 adds such an option is not established.

**Recommendation:** measure route 1 first. If the table shows the pattern, names and header unchanged on both APIs, it is the smallest fix. If not, fall back to route 4.

## Host-test feasibility
- Robolectric and JVM tests use the host JDK's `java.time`, not Android libcore. The host `WeekFields` honours `fw`, so a host test passes either way and cannot reproduce the bug. That is probably why the earlier fix passed.
- A host test can only check how the locale tag is built.
- The behaviour regression has to be an instrumented test on emulator-5556 (API 32). The smallest case:
  1. Open the deadline picker under en-US.
  2. Assert the first weekday header is "Monday".
  3. Pick Dec 11, check it shows and saves as 12/11/2026, and that reopening selects Dec 11.
  4. Repeat under en-GB, expecting 11/12/2026.
- I did not read `docs/CI.md` in this session, so I don't know whether CI can run an API 32 emulator.

## Device clean-up
- **emulator-5556:** the only files were the uiautomator dumps, each removed straight after reading. I re-checked `/sdcard` and `/data/local/tmp` and found no leftovers. The debug APK is still installed, as the brief allowed. The system locale was not changed.
- **emulator-5554:** only read operations (getprop, settings get, and pulling the framework jars). Nothing was pushed, installed or changed.
- **Physical device:** not used.

## Still unestablished
- The runtime probe never ran. `...\scratchpad\d046\probe\src\WeekProbe.java` fails to compile because of a regex escape on lines 61 and 90, so the candidate table has no runtime data.
- Which API level first honours `fw` (33, 34 or 35 were not checked).
- What `rg` does to patterns, names, the calendar type and digits on API 32 and API 36.
- Whether CI can run an emulator.
- The DESIGN.md requirements for a custom grid.
- No regression test exists yet, so there is no RED run to check against this diagnosis.
