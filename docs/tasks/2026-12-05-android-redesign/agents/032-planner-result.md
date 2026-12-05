**D032 plan for prompt 003 (planner replacement, read-only; no commands run, no files written)**

## Outcome

The plan is ready to finalize, with one question for the owner (Q1). The harness is feasible without touching production code: `App(tasks: TaskOperations, backHandler)` in `App.kt:25` already accepts any `TaskOperations`, so a device test can host the real root composable, the real ViewModel and the real screens around `FakeTaskOperations`.

For RTL, neither the manifest nor Compose forces left-to-right explicitly. The merged debug manifest has no `supportsRtl` attribute, so it defaults to false and Android Views resolve to LTR. Whether Compose also stays LTR under an RTL locale is not proven and needs a device check. If it did mirror, there is a concrete defect: the swipe reveal icons would be hidden.

## 1. Goal and exclusions

**Goal**
- A test-only instrumented harness on emulator-5554 that proves:
  - Retry works for load, save (create and edit), delete (editor and list) and completion.
  - Notes and Category validation work at 200% text, in landscape, with Gboard open.
- Reconcile the RTL item with P-15 C8 using device evidence.
- Record the results on PR #17, push, check CI on the new head, and do not merge.

**Excluded**
- Any fake or failure injection in production source sets or APKs.
- Spoken TalkBack (stays pending for the owner).
- RTL support.
- Changing the P-16 known limit (Save tapped with the keyboard closed).
- Running device tests in CI.
- The physical device.
- New product behavior.

## 2. Current behavior

- **Fake:** `FakeTaskOperations` is in `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\testing\FakeTaskOperations.kt`.
  - Failure controls: `failObserve` (sticky until cleared), and one-shot queues `saveFailures`, `deleteFailures`, `changeFailures`, `scriptedRejections`.
  - Counters and records: `observedWeeks`, `createCalls`, `editCalls`, `completeCalls`, `reopenCalls`, `deleteCalls`, `deletedIds`, `savedDrafts`, `tasks`.
  - Its mutable state is not thread-safe, so the test must touch it only on the main thread.
- **Build:** `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\build.gradle.kts` has `withHostTest {}` but no device-test source set and no UI-test dependencies.
  - `checkSharedSources` skips source sets whose names start with `android`, so `androidDeviceTest` may use `android.*`.
  - CI runs `build` only (`docs/CI.md`). An ordinary `build` does not compile device-test APKs.
- **Production host:** `C:\Users\mmiha\Programming\Dayflow\apps\mobile\androidApp\src\main\AndroidManifest.xml` sets `adjustResize` and theme `Theme.Dayflow` (parent `android:Theme.Material.Light.NoActionBar`), and has no `supportsRtl`. `MainActivity.kt` calls `enableEdgeToEdge(SystemBarStyle.dark(TRANSPARENT))`, then `App(repository, BackHandler)`. `App.kt:27` creates the ViewModel with `Clock.System` and the system time zone, so the current week comes from the device date.
- **Retry paths in `WeeklyPlannerViewModel.kt`:**
  - Load: `retryLoading` (83–87) re-publishes the week, which makes one `observeWeek` call.
  - Save: the banner Retry calls `save` (198–246). Notes over the limit are rejected client-side, so no repository call is made.
  - Editor delete: `retryEditorDelete` (301–307).
  - List delete and completion: snackbar Retry through `onMessageAction` (310–330).
  - Field focus: `focusRequestFor` (588–589).
- **Editor (`TaskEditorScreen.kt`):**
  - Focus effect: lines 149–174.
  - Category is a read-only `OutlinedTextField` with error semantics (531–549). Focusing a read-only field probably closes Gboard. This is likely but not verified.
  - Notes has an error requester (307), `minLines = 4` and no `maxLines`, so 10,001 characters make a very tall field.
  - Error texts: "Notes are too long: 10,001 of 10,000 characters." and "Choose a category." (`PlannerText.kt:93–95`).
- **Prior evidence:** `docs/tasks/.../evidence/002-ui-review.md:39–40` records "Retry … Not exercised: there is no fault-injection hook" and "Right-to-left layout … Not run". Line 107 says Category and Notes were checked in code only (P2-6). `IMPLEMENTATION_PLAN.md:48, 52, 56` say the same, plus "deliberately added no UI-test dependency".
- **RTL risk in code:** `SwipeActionRow.kt:116, 123` places the reveal icons with `Alignment.CenterEnd` and `CenterStart`, which mirror in RTL, while the row moves with `absoluteOffset`, which does not (132). If Compose resolved RTL, each icon would sit under the sliding row. `PlannerIcons` chevrons and Back use `autoMirror`.

## 3. Acceptance criteria

These criteria are confirmed requirements unless marked otherwise.

**Constraints (C)**
- **C1:** No fake, harness or failure control in `commonMain`, `androidMain`, `androidApp` or any production APK.
  - Evidence: the diff touches only `androidDeviceTest`, the build files and docs (plus the optional manifest line in step 6).
  - Evidence: the debug and release APK dex files do not contain `FakeTaskOperations` or `app.dayflow.acceptance`.
- **C2:** `checkSharedSources` passes, and `commonTest` stays free of `android.*`.
- **C3:** The harness hosts `App(fake, BackHandler)` in a test-only activity that copies MainActivity's `adjustResize`, edge-to-edge dark status bar and light theme parent. The remaining differences from production are recorded as a limitation: no `DayflowApplication`, and no night-theme resource.

**Retry (R), automated on emulator-5554 at default settings**

All fake access goes through `runOnIdle`. For each scenario, "one Retry, one further call, success, data preserved" is asserted and screenshots are taken before and after Retry.

- **R1, load (AC-01, DESIGN acceptance item 3):**
  - Setup: seed task A in the current week; set `failObserve`.
  - Before Retry: "Couldn't load tasks for this week." and "Try again" are shown; `observedWeeks.size == 1`.
  - Retry: clear `failObserve`, then tap "Try again" once.
  - After: `observedWeeks.size == 2` (both the current week), `activeObservers == 1`, row A is shown, the failure text is gone, `tasks == [A]`.
- **R2, save on create (AC-11, AC-04):**
  - Setup: queue one `saveFailures` entry; use Add task, a category, a title and notes.
  - First Save: the banner shows "Couldn't save the task. Your changes are still here.", `createCalls == 1`, `tasks` is empty, and the fields keep their values.
  - Retry once: `createCalls == 2`, `savedDrafts[1] == savedDrafts[0]`, `tasks.size == 1` with the matching title, category, notes and week. The editor closes and the row is shown.
- **R3, save on edit (AC-06, AC-11):**
  - Setup: seed A, open it, change the title, queue one failure.
  - First Save: `editCalls == 1` and the stored A is unchanged.
  - Retry once: `editCalls == 2`, `createCalls == 0`, one task with the same id and `createdAt` and the new title. The planner shows the new title, not the old one.
- **R4a, delete from the editor (AC-09, P-15 C3):**
  - Setup: seed A and B; queue one failure; tap trash, then Delete.
  - First attempt: the delete-failure banner shows, `deleteCalls == 1`, A is still stored and the editor fields are intact.
  - Retry once (no dialog): `deleteCalls == 2`, `deletedIds == [A, A]`, `tasks == [B]`, the editor is closed, A's row is gone and B is shown.
- **R4b, delete from the list:** the same as R4a, but started by swiping left and confirming. The snackbar reads "Couldn't delete “A”.", and its Retry produces the same counters and data.
- **R5, completion (AC-07):**
  - Setup: queue one `changeFailures` entry; tap A's checkbox.
  - First attempt: the snackbar shows "Couldn't mark “A” complete." with Retry, `completeCalls == 1` and A is incomplete.
  - Retry once: `completeCalls == 2`, `reopenCalls == 0`, A is completed, the checkbox label is now "Reopen “A”", and the header count reads 1/1.

**Validation (V), automated, preconditions asserted**

The test fails, rather than skips, unless font scale is 2.0, the orientation is landscape, the default IME is Gboard, and the IME becomes visible after focusing a text field (polled for up to 5 s). The mapping is AC-04, D-29, AC-17, DESIGN "Task editor" and acceptance item 2, with P-16 as the accepted limit.

- **V1, Notes, New task:**
  - Setup: valid title; tap Notes so Gboard opens; set the notes to 10,001 characters; tap Save.
  - Repository and focus: `createCalls == 0`, and the Notes node is focused and carries the error semantics.
  - Error text: the node for "Notes are too long: 10,001 of 10,000 characters." is completely visible. Its clipped bounds equal its unclipped bounds, its top is at or below the status-bar inset, and its bottom is at or above the tops of Cancel and Save.
  - Cancel and Save: enabled, at least 48 dp high, fully on screen and above the IME top.
  - Real taps: a second Save sent with `input tap` keeps `createCalls == 0` and the error. Cancel sent with `input tap` opens "Discard changes?".
  - A visible label is not required (P-16).
- **V2, Category, New task:**
  - Setup: queue two `scriptedRejections` of `CategoryUnknown`; the keyboard is open on Title when Save is tapped.
  - Result: `createCalls == 1`, nothing stored, the Category node is focused with "Choose a category.", the error is completely visible, and Cancel and Save are visible and enabled.
  - Real taps: Save sent with `input tap` gives `createCalls == 2` with the error still shown; Cancel sent with `input tap` opens the discard dialog.
  - IME state after the focus moves is recorded, not asserted. It is probably closed because the field is read-only. The geometry check uses the IME top when the keyboard is open and the navigation inset when it is closed.

**RTL (L)**
- **L1:** Record the resolved `supportsRtl` value from the merged debug and release manifests.
- **L2:** Install the production debug APK on emulator-5554 and set the per-app locale to Arabic: `adb -s emulator-5554 shell cmd locale set-app-locales app.dayflow --locales ar`. Fall back to the developer option Force RTL if needed.
- **L3:** Take screenshots of the planner header, the category sheet, both editors, and a held swipe in each direction (`input motionevent DOWN/MOVE`, screencap, then `UP`).
  - Pass means an LTR layout: previous on the left, Cancel on the left, the trash revealed at the right edge on a right-to-left drag, and the check revealed at the left edge.
  - Restore the locale afterwards and verify.

**Docs (D)**
- **D1:** The open items for Retry, the Category and Notes device check, and RTL are closed or updated with what actually ran. TalkBack stays open.

## 4. Questions and interpretations

- **Q1 (material, repository contents): how should screenshots appear on the PR?** Until now they stayed in ignored `.dayflow/`.
  - Recommendation: commit a curated set of about 10–14 PNGs under `docs/tasks/2026-12-05-android-redesign/evidence/p003/` (V1, V2, before and after for each Retry, RTL) and link them from the PR comment.
  - Consequence: a few MB of binaries in history. The alternative keeps the repository light, but the owner cannot see the images on the PR.
- **Interpretation, not asked:** prompt 003 is the owner's own text and calls LTR the "confirmed v1 left-to-right scope (P-15 C8)". Record C8 as confirmed by the owner on 2026-12-05 (prompt 003). The rest of P-15 stays proposed.
- **Decided:** the harness is committed. `check` depends on the device-test APK assemble task, so local `build` and CI's `build` compile it. CI does not run it, so `docs/CI.md` and the workflow file stay unchanged apart from one sentence.

## 5. Implementation steps

Each step is labeled as a confirmed requirement or a reasonable implementation choice.

1. **Build wiring (choice).** Files: `composeApp/build.gradle.kts` and `gradle/libs.versions.toml`.
   - Add `withDeviceTest { instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }`.
   - Put the device test in the `"test"` source-set tree, so `androidDeviceTest` sees `commonTest`: the fake, `TestClock`, and `testTask`.
   - Add these `androidDeviceTest` dependencies:
     - `androidx.test:runner`
     - `androidx.test.ext:junit`
     - Compose `ui-test-junit4`: prefer `org.jetbrains.compose.ui:ui-test-junit4` at the Compose Multiplatform version, falling back to the androidx artifact at the version Compose Multiplatform 1.13.0 resolves to
     - `androidx.activity:activity-compose`
   - Wire `check` to the device-test assemble task.
   - Confirm the exact DSL and task names for AGP 9.4.1 (`connectedAndroidDeviceTest`, `assembleAndroidDeviceTest`) with `tasks --all`.
   - Fallback if pulling in `commonTest` causes trouble: a small shared test-fixture source set that both `commonTest` and `androidDeviceTest` depend on.
   - The 300+ `commonTest` tests will also be packaged in the test APK. Device runs filter to the harness package.
2. **Test-only host (choice).** Files under `composeApp/src/androidDeviceTest/`:
   - `AndroidManifest.xml`: `AcceptanceHostActivity`, `adjustResize`, `@android:style/Theme.Material.Light.NoActionBar`.
   - `kotlin/app/dayflow/acceptance/AcceptanceHostActivity.kt`: calls `enableEdgeToEdge(SystemBarStyle.dark(TRANSPARENT))` in `onCreate` and does not call `setContent`.
   - Fallback if a device-test manifest is unsupported: `ui-test-manifest`'s `ComponentActivity`, with the same window settings applied before `setContent`.
3. **Support API, settled interface (choice).** File: `acceptance/AcceptanceSupport.kt`.
   ```kotlin
   fun AndroidComposeTestRule<*, AcceptanceHostActivity>.startApp(fake: FakeTaskOperations) // setContent { App(fake) { e, b -> BackHandler(e, b) } }
   fun <T> AndroidComposeTestRule<*, *>.onFake(fake: FakeTaskOperations, block: FakeTaskOperations.() -> T): T // runOnIdle
   fun currentWeek(): WeekStart                       // WeekStart.current(Clock.System, TimeZone.currentSystemDefault())
   fun captureScreen(name: String)                    // uiAutomation.executeShellCommand("screencap -p /sdcard/Download/dayflow-acceptance/$name.png"), read to EOF
   fun Activity.imeVisible(): Boolean; fun Activity.imeTopPx(): Int; fun Activity.statusBarBottomPx(): Int // root WindowInsetsCompat
   fun SemanticsNodeInteraction.assertCompletelyVisible(minTopPx: Int, maxBottomPx: Int) // clipped == unclipped bounds, within range
   fun SemanticsNodeInteraction.realTap()             // "input tap x y" at the on-screen centre, through the window manager
   fun logBounds(name: String, node: SemanticsNodeInteraction) // Log.i("DayflowAcceptance", px bounds)
   ```
   - Screenshots are taken only after the step's assertions pass. The test thread holds the state, because nothing changes until the next action.
   - `screencap` runs as the shell user and captures the full display, Gboard included.
   - Files go to `/sdcard/Download/dayflow-acceptance/`, so they survive uninstalling the test APK.
4. **Tests (confirmed).**
   - `acceptance/RetryAcceptanceTest.kt`: R1, R2, R3, R4a, R4b, R5.
   - `acceptance/EditorValidationAcceptanceTest.kt`: V1, V2.
5. **Local verification**, then **device run** (section 6).
6. **RTL result (conditional).**
   - If L3 shows LTR: no behavior change. Optionally add `android:supportsRtl="false"` to `C:\Users\mmiha\Programming\Dayflow\apps\mobile\androidApp\src\main\AndroidManifest.xml`. It is one line, does not change behavior, and makes C8 explicit (reasonable choice).
   - If L3 shows mirroring: the owner has already stated LTR scope, so the smallest fix is `CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr)` around the content in `App.kt`. It is shared and needs no `android.*`, and dialogs and sheets inherit it. Re-run L3 afterwards. No question is needed.
7. **Docs (docs updater; exact patch after the results are in):**
   - `docs/IMPLEMENTATION_PLAN.md` lines 48, 52, 55, 56: the harness, the test-only dependencies (this replaces "no UI-test dependency"), what was verified, and the host-activity limitation.
   - `docs/DECISIONS.md` D-31 (line 39) and P-15 C8 (line 51): the result and the owner confirmation of C8.
   - `docs/DESIGN.md` line 5.
   - `README.md`: how to build and run the harness on a named emulator, and dependency compatibility notes.
   - `docs/CI.md` "Checks": `build` compiles but does not run the device tests.
   - Task audit: `decisions.md`; a new evidence file `docs/tasks/2026-12-05-android-redesign/evidence/012-p003-device.md` in the 002 format (snapshot, device, method, data, results table, restored settings); status open items updated through the recorder.

**Ownership**
- Default: one implementer (W-impl) for steps 1–4 and 6.
- Optional parallel split, with disjoint files:
  - W-impl owns `build.gradle.kts`, `libs.versions.toml`, the device-test manifest, `AcceptanceHostActivity.kt`, `AcceptanceSupport.kt`, and the `androidApp` manifest or `App.kt` if step 6 applies.
  - W-tests owns the two test classes and drafts them against the interface above.
  - Join condition: the device-test APK compiles. Fixes happen after the join.
- W-docs runs read-only until the device results are in.
- The coordinator runs the device steps and the evidence.

## 6. Verification, risks and rollback

**Local**
- From `apps/mobile`, run `.\gradlew.bat --no-daemon --stacktrace --continue build`. It covers `checkSharedSources`, host tests, lint, debug and release assembly, and now the device-test APK.
- Check the schema status as `docs/CI.md` describes.
- Inspect the APK dex for C1: `apkanalyzer dex packages`, or a string search of `classes*.dex`, on `androidApp` debug and release.

**Device (emulator-5554 only; every adb call uses `-s emulator-5554`)**
- Prefer explicit adb over `connectedAndroidDeviceTest`, which targets every attached device unless `ANDROID_SERIAL` is honored:
  1. `adb -s emulator-5554 install -r -t <device-test APK>`
  2. `adb -s emulator-5554 shell am instrument -w -r -e class app.dayflow.acceptance.RetryAcceptanceTest <testPkg>/androidx.test.runner.AndroidJUnitRunner`
  3. Save the output and `logcat -d -s DayflowAcceptance` to `.dayflow/p003-evidence/`.
- Set up for V:
  - `settings put system font_scale 2.0`
  - `settings put system accelerometer_rotation 0`
  - `settings put system user_rotation 1`
  - `ime set com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME`
  - Confirm the AVD still has `hw.keyboard=no`; otherwise set `show_ime_with_hard_keyboard 1`.
- Run `EditorValidationAcceptanceTest` the same way.
- Pull the screenshots: `adb -s emulator-5554 pull /sdcard/Download/dayflow-acceptance .dayflow/p003-evidence/`.
- Restore the settings and uninstall the test package.
- For L, install the production debug APK with `-r`, which keeps app data, and run the L2/L3 checks.
- The AVD `hw.keyboard` restore from backup is still the end-of-task follow-up.
- After pushing, check that CI is green on the new PR #17 head and post the PR comment.

**Risks**
- **Harness fidelity:** the host activity is not MainActivity. Mitigated by copying its window settings; recorded as a limitation.
- **Wrong device:** handled by explicit `-s` adb runs.
- **Compose clicks bypass window stacking:** `performClick` cannot show that the IME is not covering a button, so reachability rests on `input tap` plus bounds checks.
- **Keyboard after Category rejection:** Gboard probably closes when focus moves to the read-only Category field. This is recorded honestly and is not a defect.
- **Timing:** Gboard opened 1.2–1.9 s after focus in P002, so the harness polls. The snackbar has a 10 s window.
- **Unconfirmed names:** the AGP 9.4.1 device-test DSL and task names.
- **`commonTest` on device:** it may not compile cleanly in the device tree; the fixture source set is the fallback.
- **Large text field:** layout cost of a 10,001-character field at 200%.
- **CI time:** a modest increase from assembling the test APK.

**Rollback**
- Reverting the harness commit removes only test code, test dependencies and the `check` wiring.
- There is no schema or data impact. Production app data is untouched, because the test runs in its own package.
- The optional manifest line or `App.kt` change reverts on its own.

## Next action

Record the owner's answer to Q1, or adopt the recommendation of committing curated screenshots. Then dispatch W-impl for steps 1–4 with the settled support interface above.
