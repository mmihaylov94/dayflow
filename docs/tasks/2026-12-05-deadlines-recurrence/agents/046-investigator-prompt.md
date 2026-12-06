Assignment: D046, dayflow-bug-investigator, W-investigator, new, DIAGNOSIS (prompt 003). Do not change any repository file.

Goal and done condition: reproduce the prompt 003 bug (prompts/003.md) on Android 12L and establish its root cause with device evidence. Then determine which fix routes are viable. Return a diagnosis, or a precise blocker.

**The bug.** On API 26–32, both date pickers must start the grid on Monday while keeping the phone's language and date format. This was recorded earlier as the K-6 limitation.
- The two pickers are the deadline picker and the "Choose the first due date" repeat picker.
- Both use `DueDatePickerDialog`, in `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/TaskEditorScreen.kt`.
- Its locale comes from `rememberMondayFirstCalendarLocale()`:
  - `CalendarLocale.kt` in commonMain;
  - `CalendarLocale.android.kt` in androidMain, which adds the Unicode extension `-u-fw-mon` through `mondayFirstLocale(base)`.
- This works on API 36.

**Known from the Material3 1.5.0 sources.** They are extracted under `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\m3src`.
- `CalendarModelImpl.android.kt:64` sets `firstDayOfWeek = WeekFields.of(locale).firstDayOfWeek.value`.
- That same `state.locale` (`calendarModel.locale`) also supplies:
  - the date-input pattern (`getDateInputFormat`, `DateTimeFormatterBuilder.getLocalizedDateTimePattern(SHORT)`);
  - the weekday names;
  - the month/year header;
  - the day numbers.
- Only the headline uses `defaultLocale()`.
- Swapping the region therefore changes the entry format, so it is not acceptable on its own.

**Devices.**
- `emulator-5556`: AVD Dayflow_API_32, Android 12L API 32, Google APIs, userdebug, en-US. The coordinator created it for this task; the system locale may be changed on it.
- `emulator-5554`: API 36, holding the owner's app data. Use it read-only, for comparison probes only. Do not change its settings, clear data or uninstall.
- Never use the physical device `[serial redacted]`.

**Steps.**
1. **Reproduce in the app on emulator-5556.**
   - Build or reuse the debug APK (`apps/mobile`, `./gradlew :androidApp:assembleDebug`; check `./gradlew --status` first).
   - Install it with `adb -s emulator-5556 install -r`.
   - Open both pickers under en-US and record whether the first column is Sunday or Monday. Use uiautomator dumps and screenshots saved under `.dayflow/p003-ui/`.
2. **Find the root cause at the platform level, without touching the repository.**
   - Probe `java.time.temporal.WeekFields.of(...)` directly on API 32 and API 36, for example with a tiny Java class compiled with `javac --release 8`, dexed with build-tools `d8` and run with `adb shell app_process`. Keep the probe sources and outputs in the scratchpad.
   - Remove anything you push to the devices afterwards.
3. **Evaluate candidate locales on both APIs, in an evidence table.**
   - Candidates:
     - `en-US`;
     - `en-US-u-fw-mon`;
     - `en-US-u-rg-gbzzzz` and any other `rg` region override you find relevant;
     - `en-GB`, and `en-GB` with the same extensions;
     - any other route you identify.
   - For each, report:
     - `WeekFields.of(l).firstDayOfWeek`;
     - `DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.SHORT, null, IsoChronology.INSTANCE, l)`;
     - weekday names (`DayOfWeek.getDisplayName` FULL_STANDALONE and NARROW_STANDALONE);
     - the month and year display used for the header (check which formatter `CalendarModelImpl` uses);
     - `LocalDate.of(2026,12,11)` formatted with that short pattern.
4. **State the viable fix routes, with risks.** For example:
   - a locale variant that changes only the week data;
   - other Material3 hooks;
   - a custom Monday-first grid.

   Say whether a host (Robolectric/JVM) test can reproduce the API 32 behaviour, or whether the regression needs an instrumented test on emulator-5556. Note what CI can run.

Return:
- the reproduction evidence, with paths;
- the root cause, with the probe evidence;
- the candidate table;
- the viable fix routes and the one you recommend, with reasons;
- anything you could not establish.
