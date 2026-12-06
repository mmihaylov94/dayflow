# Plan 004: Monday-first date picker on Android 8–12L (API 26–32)

The coordinator's route holds, with one change: force the locale for the whole test activity, not with a `LocalConfiguration` override. The fix is one production function. The proof is an instrumented test that is red on emulator-5556 (API 32) before the fix and green on both emulators after it. No material question.

## The change to the route

**Force the locale on the activity, not on `LocalConfiguration`.** `DueDatePickerDialog` reads our locale before it opens the dialog (`TaskEditorScreen.kt:787`), so an override would reach our code. Material's `DatePickerDialog`, though, composes its content in a separate window whose root provides `LocalConfiguration` again from that window's context. Any of Material's own locale reads inside the dialog would then see the real device locale, not the forced one, so the en-GB check could pass for the wrong reason.

Overriding the activity's base context changes the configuration that both our code and Material read, the same as a phone set to that locale. Everything else in the coordinator's route is confirmed.

## Fix and interface

**`CalendarLocale.android.kt`, `mondayFirstLocale(base: Locale): Locale`.** The signature is unchanged.
- It calls `Locale.Builder().setLocale(base).setUnicodeLocaleKeyword("fw", "mon").setUnicodeLocaleKeyword("rg", "gbzzzz").build()` on every API level.
  - Setting `rg` replaces any existing `rg`.
  - Language, script, region, variant and other extensions are kept.
  - This applies to the picker locale only.
- It still falls back to `base` on `IllformedLocaleException`.
- **Why `rg`:** API 26–32 read the first day of the week from the region and ignore `fw`. `rg` changes that region for the picker only.
- **Why keep `fw`:** API 36 honours it, and in CLDR it takes precedence over `rg`.
- **Probe evidence:** with both keywords, the date pattern, names, headers, digits and calendar system stayed the same as the base locale for all 8 locales tested, on API 32 and API 36 (evidence/p003/014).
- The KDoc gets this reasoning. `rememberMondayFirstCalendarLocale()` is unchanged, and `TaskEditorScreen.kt` changes only in its KDoc at line 775.

## Regression design

**Locale hook**
- `AcceptanceHostActivity` gets `companion object { @Volatile internal var forcedLocaleTag: String? = null }`.
- `attachBaseContext(newBase)` wraps the base with `createConfigurationContext(Configuration(newBase.resources.configuration).apply { setLocales(LocaleList.forLanguageTags(tag)) })` when a tag is set.
- `attachBaseContext` runs before the activity has its intent, so a static is the simplest hook.

**Rule** (in `AcceptanceSupport.kt`)
- `ForcedLocaleRule` reads a `@ForcedLocale("en-US")` annotation on the test method.
- It sets the tag before the compose rule launches the activity, and clears it in `finally`, so the other harness tests are unaffected.
- Declared as `@get:Rule(order = 0)`, with the existing `createAndroidComposeRule&lt;AcceptanceHostActivity&gt;()` at `order = 1`.

**Guard.** Each test first asserts that `activity.resources.configuration.locales[0].toLanguageTag()` equals the forced tag. A run that didn't force the locale therefore can't pass by accident.

**New class `MondayFirstDatePickerAcceptanceTest`.** Four tests run the real `App` with `FakeTaskOperations`, so no production visibility changes: deadline × {en-US, en-GB} and first repeat date × {en-US, en-GB}.

*Deadline flow*
1. Seed an undated-week task in `currentWeek()` with due date 2026-12-01, so the picker opens on December 2026.
2. Open it and tap Pick date. Check the dialog title "Choose a due date".
3. **Monday first:** the weekday header node described as "Monday" is the leftmost of the seven, and left of "Sunday". The Material header nodes carry the full day names as their content description.
4. Tap the day "11" (clickable). It becomes selected.
5. Switch to text input mode. The field shows `12/11/2026` (US) or `11/12/2026` (GB).
6. Tap OK. The editor shows "Fri 11 Dec 2026". Save. The fake's stored due date equals 2026-12-11.
7. **Reopen:** open the task again and tap Pick date. December 2026 is displayed and "11" is selected.

*First-repeat-date flow*
1. Seed an undated task. Choose Weekly. Check the dialog title "Choose the first due date".
2. Same Monday-first check. The displayed month is today's month, which is fine for that check.
3. Switch to text input and type the digits `12112026` (US) or `11122026` (GB). The field shows the formatted value. Tap OK.
4. The rule text reads "Repeats every Friday" and the due date is Dec 11. Save. Stored due date is 2026-12-11 and repeat is WEEKLY.
5. Reopen and tap Pick date. "11" in December 2026 is selected.

Each test saves screenshots through `captureScreen` for the evidence.

**Where the two flows differ.** Only the ViewModel purpose and the title differ; the dialog is shared. The existing host tests (`WeeklyPlannerRecurrenceTest` around lines 406 and 426) cover the purposes. The device tests cover both entry points.

**Host test (`MondayFirstLocaleTest`)**
- en-US becomes `en-US-u-fw-mon-rg-gbzzzz`.
- `en-US-u-rg-dezzzz` gets `rg=gbzzzz`.
- Other extensions and the script are kept.
- An ill-formed base returns `base`.
- These only check the tag. The host's `java.time` already honours `fw`, so the host cannot show the bug.

## Ownership and steps

| Step | Owner | Files |
| --- | --- | --- |
| 1. Write the regression tests and run them red | Test writer | `androidDeviceTest/.../AcceptanceHostActivity.kt`, `AcceptanceSupport.kt` (rule and annotation), new `MondayFirstDatePickerAcceptanceTest.kt`, `androidHostTest/.../MondayFirstLocaleTest.kt` |
| 2. Fix | Implementer, after step 1's red result is recorded | `androidMain/.../CalendarLocale.android.kt`, plus the KDoc at `TaskEditorScreen.kt:775` |
| 3. Green runs, emulator acceptance, docs, CI | Test writer and coordinator; docs writer | – |

This is sequential, not parallel: the red run must be against the unfixed code. One implementer and one test writer.

**Expected red result on the unfixed code (emulator-5556):**
- both en-US tests fail on the Monday assertion;
- both en-GB tests pass, as the control;
- `MondayFirstLocaleTest` fails on the tag.

## Verification commands (from the README)

```
.\gradlew.bat :composeApp:checkSharedSources :composeApp:testAndroidHostTest
.\gradlew.bat :composeApp:assembleAndroidDeviceTest
adb -s emulator-5556 install -r -t composeApp\build\outputs\apk\androidTest\composeApp-androidTest.apk
adb -s emulator-5556 shell am instrument -w -r -e class app.dayflow.acceptance.MondayFirstDatePickerAcceptanceTest app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner
```

- **Red:** run the four commands above on the unfixed code.
- **Green:** run them again after the fix, on emulator-5556 (API 32). Then run the same install and instrument on emulator-5554 (API 36) and finish with `adb -s emulator-5554 uninstall app.dayflow.composeapp.test`. The test APK instruments itself, so the app's data is untouched.
- Also rerun the full harness once on emulator-5556 to show the hook has no side effects.
- **Last:** `.\gradlew.bat build` and the three required CI checks on the final PR head.

**Manual emulator acceptance.** On emulator-5556 with the system locale set to en-US, then en-GB: both pickers start on Monday, the input reads `12/11/2026` and `11/12/2026` respectively, and select, Save and reopen keep Dec 11. Capture screenshots.

## Done criteria

- The red result is recorded as described above.
- The four device tests pass on API 32 and API 36.
- The host tests and `build` pass.
- Manual acceptance on API 32 passes in both locales.
- Docs updated:
  - K-6 marked resolved in the task record;
  - DECISIONS P-21 (c): implementation note and reason;
  - DESIGN;
  - V1_SPEC AC-32 says "API 26 and later";
  - ARCHITECTURE's picker bullet;
  - README, only if its device-test list names classes.
- The PR reports the verified APIs (32 and 36) and stays open for re-review with all three checks green.

## Risks

- **Other effects of `rg`.** It also changes `minimalDaysInFirstWeek` (GB uses 4, US uses 1) and things like region-based currency and units. The picker shows none of these, and formats were measured unchanged. A future Material version that reads more region data from the locale could show a difference; the device tests would catch a format change.
- **Other phones.** The fix was verified only on emulator API 32 and 36. Other manufacturers' ICU data, and API 26–31, follow the same `java.time` behaviour, but none were tested. Record this as a limit.
- **Test hook versus a real phone.** Forcing the locale on the activity is close to, but not the same as, changing the system locale. The guard assertion and the manual acceptance with a real system locale cover the gap.
- **Repeat-flow input.** It depends on typing into Material's input mode, and the displayed month follows the real clock. Typed digits avoid needing a particular month.
- **Coverage.** CI does not run device tests, so this regression is manual evidence only. That is the existing harness policy.

Material questions: none.
