Assignment: D052, dayflow-test-writer, W-test, resume, HOST TEST CORRECTION AND GREEN RUNS (prompt 003). You are the sole Gradle runner.
Goal and done condition: the fix is in (agents/051-implementer-result.md). Correct the one host assertion that tests JDK-only behaviour, then run every green check below and report the exact results.

1. **Correct the host test.** In `MondayFirstLocaleTest`, replace `dateEntryPatternsKeepTheirLocaleOrder` as decided in decisions.md "Prompt 003: host and Android divergence on `rg`" (Q-6).
   - The host JDK applies `rg` to date patterns; Android does not.
   - Do not assert the host pattern for the `rg` locale. Keep the keyword, fallback and `WeekFields` checks.
   - Add a one-line comment pointing to the device test as the format proof.
   - Do not weaken the device tests.
2. **Host checks.** From `apps/mobile`, after confirming the daemon is idle: `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --console=plain`. Report the host test count, suites, failures and skipped; lint errors and warnings; and that the schemas are unchanged.
3. **Device GREEN runs** of `app.dayflow.acceptance.MondayFirstDatePickerAcceptanceTest` (install the test APK with `-r -t`, then `am instrument`):
   - emulator-5556 (API 32, en-US);
   - emulator-5558 (API 26, en-US; AVD Dayflow_API_26, created for this task);
   - emulator-5554 (API 36). It holds the owner's app data, so install only the test APK, never clear data, and uninstall `app.dayflow.composeapp.test` afterwards.

   Record each device's system locale. All 4 tests must pass on each device, including the en-US input text `12/11/2026`, the save, and the reopen showing Dec 11 and `12/11/2026`.
4. **Full harness.** Run the whole androidDeviceTest harness once on emulator-5556 (filter by package `app.dayflow.acceptance`, not `connectedAndroidDeviceTest`) to show the locale hook has no side effects.
5. **Clean-up.** Uninstall the test APK from emulator-5556 and emulator-5558 at the end too.

Ownership: `MondayFirstLocaleTest.kt` only. No production code; if a product defect appears, report it.

Save the logs (instrument output per device, host XML for `MondayFirstLocaleTest`, the build log) and screenshots in the scratchpad, and report the paths.

Return:
- the file change;
- the results per step, with exact counts;
- each device's system locale;
- confirmation of the uninstalls;
- any defect.
