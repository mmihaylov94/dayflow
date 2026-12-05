**Outcome:** Patches for six files, drafted read-only. No file was written and no command was run. `V1_SPEC.md` needs no change: it has no "not verified on device" notes, and its two right-to-left mentions are the swipe directions. The facts come from the 034 and 035 results, P3-8 and P3-9, the prompt, and the current doc text. I did not read the source files or the diff, so the `AcceptanceSupport.kt` precondition checks and the test class names rest on those results. The `assembleAndroidDeviceTest` task name appears in 034's task list.

Shared replacement sentence, used in several files below and called **S**:

> A committed test-only harness (`composeApp` `androidDeviceTest`, see the README) also verified Retry for load, save (create and edit), delete (editor and list) and completion, and the Notes and Category validation errors at 200% text in landscape with Gboard, on the same emulator. Dayflow stays left-to-right under a per-app Arabic locale and system Force RTL (P-15 C8). A spoken TalkBack walkthrough is still outstanding (owner, manual).

### 1. `docs/DECISIONS.md`

**D-31 (line 39).** Replace the tail:
- Old: `including AC-17 with the keyboard open; a spoken TalkBack walkthrough, Retry on a device and right-to-left layout are still outstanding. |`
- New: `including AC-17 with the keyboard open. A committed test-only harness (see the README) also verified Retry for load, save (create and edit), delete (editor and list) and completion, and the Notes and Category validation errors at 200% text in landscape with Gboard, on the same emulator. Dayflow stays left-to-right under a per-app Arabic locale and system Force RTL (P-15 C8). A spoken TalkBack walkthrough is still outstanding (owner, manual). |`

**P-15 C8 (line 51).** Replace the sentence:
- Old: `**C8:** directions are physical (right-to-left deletes, left-to-right toggles completion); the app only uses a left-to-right layout.`
- New: `**C8:** directions are physical (right-to-left deletes, left-to-right toggles completion); the app only uses a left-to-right layout. Confirmed by the owner on 2026-12-05. Checked on a Pixel 8 emulator (Android 16) with a per-app Arabic locale and with system Force RTL: the planner, editor and category menu kept the left-to-right layout, and the swipe reveals kept their physical sides. The manifest has no \`supportsRtl\` attribute.`

**P-16 (line 52).** Insert after "the owner may revisit this." (end of the cell):
- New: ` Notes and Category validation were also checked at 200% text in landscape with Gboard by the committed device harness. In the Notes case Gboard stays open, and focus, the complete error, Cancel and Save are reachable. In the Category case Gboard was open when Save was tapped, but it closes when focus moves to the read-only Category field. This is an interpretation for the owner, not a pass of "keyboard open" for that field.`

Reason: it records the verified results and keeps the Category caveat. The existing limit and "taller keyboard not checked" text stay unchanged.

### 2. `docs/DESIGN.md` line 5

- Old: `including AC-17 with the keyboard open; a spoken TalkBack walkthrough, Retry on a device and right-to-left layout are still outstanding (task audit:`
- New: `including AC-17 with the keyboard open. A committed test-only harness also verified Retry for load, save, delete and completion and the Notes and Category validation errors at 200% text in landscape with Gboard (for Category, Gboard closes when focus moves to the read-only field). Dayflow stays left-to-right under Arabic locale and Force RTL. A spoken TalkBack walkthrough is still outstanding (owner, manual) (task audit:`

Reason: it replaces the stale outstanding list and keeps the "taller keyboard was not checked" sentence later in the line.

### 3. `docs/IMPLEMENTATION_PLAN.md`

**Header (line 3).**
- Old: `The D-31 Damson/Iris redesign was implemented on 2026-12-05 with device checks still outstanding.`
- New: `The D-31 Damson/Iris redesign was implemented on 2026-12-05 and checked on an emulator, including a committed test-only device harness for Retry and editor validation; spoken TalkBack remains outstanding.`

**Line 52 (deletion, not verified).**
- Old: `Failure and Retry paths are host-tested only.`
- New: `Failure and Retry paths were host-tested and, on 2026-12-05, exercised on the emulator by the device harness (see the D-31 bullet).`

**Line 55 (D-31).** Replace the tail:
- Old: `including AC-17 with the keyboard open; a spoken TalkBack walkthrough, Retry on a device and right-to-left layout are still outstanding.`
- New: `including AC-17 with the keyboard open. **S** The harness's six Retry tests and two validation tests passed on that emulator. The validation tests ran at font 2.0, landscape, with Gboard. In the Category case Gboard was open when Save was tapped but closed once focus moved to the read-only Category field, which is an interpretation for the owner. CI compiles the device-test APK through \`build\` but does not run it.`

(Here "S" means the shared sentence above, omitting its repeated harness clause. If you want shorter text, use: "Retry (load, save, delete, completion) and Notes/Category validation at 200% in landscape with Gboard were verified by the harness. Dayflow stays left-to-right (P-15 C8). Spoken TalkBack is outstanding.")

**Line 56 (Remaining).**
- Old: `Automated UI and accessibility tests (none exist, and the refinements deliberately added no UI-test dependency; rendering, labels, large text and dark theme need a manual check).`
- New: `Automated UI and accessibility coverage is limited to the test-only device acceptance harness (\`composeApp/src/androidDeviceTest\`: Retry and editor validation, with \`FakeTaskOperations\` injecting failures through a host activity). It adds test-only Compose UI-test and AndroidX test dependencies, is run manually on an emulator and is not run by CI. Rendering, labels, dark theme and spoken TalkBack still need a manual check.`
- Also append to the "Remaining" bullet: ` Spoken TalkBack is outstanding (owner, manual).`

Reason: it removes the stale "no UI-test dependency" claim. The harness does not touch production code, and the dex check found no test classes in the debug APK.

### 4. `README.md`

**Status (line 5).** Replace the last sentence:
- Old: `a spoken TalkBack walkthrough, Retry on a device and right-to-left layout are still outstanding.`
- New: `Retry, editor validation at 200% text in landscape with Gboard and left-to-right layout under Arabic/Force RTL were also checked on the emulator (see [Device acceptance harness](#device-acceptance-harness)). A spoken TalkBack walkthrough is still outstanding (owner, manual).`

**Line 60.** After `It does not run device UI tests.`, add: ` \`build\` compiles the device-test APK but does not run it.`

**Project layout (line 132).** Append to the `composeApp` bullet: ` Test-only device acceptance tests are in \`src/androidDeviceTest\`.`

**New section** after "Running the database tests", before "Shared-code check":

````markdown
### Device acceptance harness

`composeApp/src/androidDeviceTest` holds test-only instrumented tests that run the real Dayflow UI in a host activity (`AcceptanceHostActivity`) with `FakeTaskOperations` failure controls. Nothing from it is in the debug or release APK. `build` compiles the test APK (`assembleAndroidDeviceTest`) but does not run it, and CI does not run it either. It runs manually on an emulator or device. The test APK also contains the shared `commonTest` tests, so always filter by class.

```powershell
.\gradlew.bat :composeApp:assembleAndroidDeviceTest   # APK: composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk
adb -s <serial> install -r -t composeApp\build\outputs\apk\androidTest\composeApp-androidTest.apk
adb -s <serial> shell am instrument -w -r -e class app.dayflow.acceptance.<Class> app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner
adb -s <serial> uninstall app.dayflow.composeapp.test
```

- **Classes.** `RetryAcceptanceTest` (load, save create and edit, delete from the editor and the list, completion; run at font scale 1.0 in portrait), `EditorValidationAcceptanceTest` (Notes with 10,001 characters and a scripted Category rejection) and `HarnessSmokeTest`.
- **Preconditions for `EditorValidationAcceptanceTest`.** Font scale 2.0, landscape, and Gboard as the default keyboard. The test asserts this setup first and fails if it does not hold. Set and restore the font scale and rotation yourself, for example with `adb shell settings put system font_scale 2.0`.
- **Name the device.** Use `-s <serial>` when more than one is connected.
- **Verified.** On 2026-12-05 on a Pixel 8 emulator (Android 16), the six Retry tests and the two validation tests passed. In the Category case Gboard was open when Save was tapped, but it closes when focus moves to the read-only Category field.
````

Reason: it gives the build and run recipe. The `settings put` line is my suggestion; 035 only says the environment is asserted and later restored, so delete that example if you want only verified commands. The `-r -e class` form and APK path come from 034.

### 5. `docs/CI.md` "Checks" (after line 32, in the paragraph "This runs shared ...")

- Old: `check, Android lint and debug/release assembly.`
- New: `check, Android lint, debug/release assembly and compilation of the device-test APK (\`assembleAndroidDeviceTest\`). CI does not run the device tests, which need an emulator and are run manually (see the README).`

- Also in line 35-36, no change; it already says the checks do not replace device acceptance.

Reason: `check` now depends on `assembleAndroidDeviceTest`, and 034 shows `build` ran it. The workflow runs `build`, which includes `check`.

### 6. `docs/ARCHITECTURE.md` source set tree (after line 74)

- Add: `      androidDeviceTest/ # Test-only instrumented acceptance tests (host activity, FakeTaskOperations); compiled by build, run manually`

### Remaining ambiguity

- **Category caveat:** "Gboard open when Save was tapped" is wording the owner must interpret, as P3-5 says. The patches state it as an interpretation, not a pass.
- **Test counts:** the patches say six R and two V tests. I took those from 035, not from a source count.
- **Evidence screenshots:** `evidence/p003/` is not yet committed, so none of these patches link to it. Add a link once the coordinator curates it.
- **Dates:** I used 2026-12-05 for the device runs, matching today's date. Correct it if the runs happened on another date.
- **Host-test count:** it is 326 per 034. The README line 89 figure is unchanged and still correct.
