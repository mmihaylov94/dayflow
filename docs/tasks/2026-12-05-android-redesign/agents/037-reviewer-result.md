**Outcome:** I found no must-fix problems in the reviewed scope (`git diff 8d9b8ea -- apps/mobile` plus `androidDeviceTest/**`, fingerprint 71637bfb). No fake or failure injection can reach the production app. The build wiring is minimal. The tests prove the prompt 003 claims, with three should-fix items: two need the evidence and PR to say more, and one is a test check that is weaker than the plan. The gate is still open until the checks listed at the end come back.

## Findings

**1. Should-fix (record it, don't fix it now): the failure banner and its Retry can be off screen.** This answers check (5).
- **Code:** the banner is the first child of the scrolling form (`TaskEditorScreen.kt:247-253`). A storage failure only sets `failure` and asks for no focus or scroll (`WeeklyPlannerViewModel.kt:243,585`). The delete failure is the same (`:475`). The banner is a polite live region (`TaskEditorScreen.kt:497`), so TalkBack announces it, but nothing scrolls it into view.
- **Seen by tests:** R2 had to scroll Retry into view in portrait at default text size with Gboard open (`RetryAcceptanceTest.kt:112-113`), which is the most common setup. R3 and R4a do the same (`:161-162`, `:204-205`).
- **Classification:**
  - Prompt 003 changed no product code, so this is not a regression from it.
  - It was already seen and left for the owner in `docs/tasks/2026-12-03-weekly-planner-ui-refinements/plans/002-final.md:305`. No decision was ever recorded.
  - AC-11 is met as written: contents are kept and an error is provided. DESIGN.md "Task editor" only says "Keep entered values through retryable failures"; it has no rule about the banner being visible. D-29's "error must be visible" covers validation errors only.
  - It is still a real problem for sighted users: after Save, the only visible change is the content jumping down.
- **Smallest action:** record it as an existing open item for the owner in evidence 012 and on the PR, not as "Not a defect" (test-writer result line 32).
- **Evidence gap:** no bounds or screenshot was captured before the scroll. The off-screen claim rests on the test writer's description, and the r2, r3 and r4a screenshots show the state after scrolling. Logging Retry's bounds before `performScrollTo` would document it at no cost.

**2. Should-fix: V2's check with the keyboard closed is weaker than the plan.**
- `EditorValidationAcceptanceTest.kt:149` checks Cancel and Save against `imeTopPx()`, which is the window bottom (1080) when the keyboard is closed (`AcceptanceSupport.kt:74-77`). Plan 032 line 104 said to use the navigation inset when the keyboard is closed.
- **Failure scenario:** if Save ever slid under the gesture bar (roughly 1017–1080 px), the test would still pass.
- **Observed:** Save's bottom is at 1017 (`V-logcat.txt:36-37`), and the gesture handle sits below the buttons in `v2-category-error-ime-closed.png`. So nothing actually failed.
- **Fix:** take the larger of the keyboard and navigation-bar bottom insets, and correct the KDoc at `:105-108`. V would then need another device run. If the coordinator won't rerun, the evidence should name this deviation instead.

**3. Should-fix (evidence wording): V2's final state is not described accurately.**
- Gboard was open at Save (form viewport 74–254), so the focus scroll placed the error at 170–254. Then the keyboard closed because Category is read-only. The viewport grew to 877, but nothing scrolled again (`TaskEditorScreen.kt:149-174`, `V-logcat.txt:34`).
- **Result:** the field's value "Work Tasks" is cut in half under the status-bar strip, while about 620 px of empty Notes field shows below it (`v2-category-error-ime-closed.png`).
- P2-3 allows this when the field plus its error didn't fit at scroll time, which was true. P-16 only describes the opposite case (keyboard opens after Save). In real use this only happens if storage rejects the category (D-27).
- The tests check that the error is visible, not the field, so V2 is not evidence that the field is "brought into view".
- **Smallest action:** record this next to the P3-5 interpretation. Optionally, assert that the field's visible height is above 0 (P2-3's "partly visible").

**4. Nit: the host activity's differences from production are incomplete.** This answers check (4).
- **Matches MainActivity:** `App(fake, BackHandler)`, edge-to-edge with a dark transparent status bar set before `super.onCreate`, `adjustResize`, and the light Material NoActionBar parent.
- **The KDoc (`AcceptanceHostActivity.kt:9-12`) lists only:** no `DayflowApplication` and no night launch theme.
- **It also leaves out:**
  - The rule sets the content after the activity has resumed, not in `onCreate`.
  - The fake returns at once, so the in-flight states (saving, deleting) never show.
  - The v2 rule runs Compose effects and animations on a test clock, while Gboard's animation runs in real time.
- So the V tests prove end states, not production timing between the scroll and the keyboard (the P2-8 class of timing). Add one line to the KDoc and to evidence 012.

**5. Nit: possible flaky timing.**
- `awaitImeSettled` (`AcceptanceSupport.kt:98-115`, used at `EditorValidationAcceptanceTest.kt:112`) returns once the keyboard position has been stable for 500 ms. If Gboard starts hiding later than that (prompt 002 saw show delays of 1.2–1.9 s), V2 could record "open" and measure in the middle of the transition.
- This would cause a flaky failure, not a false pass. In the recorded run, the closed position was reached about 2.1 s after the tap (`V-logcat.txt:32-33`).
- **Optional fix:** for V2, wait up to a few seconds for the keyboard to close before waiting for it to settle.

**6. Nit (for the pending docs stage):**
- `connectedAndroidDeviceTest` runs about 326 commonTest tests plus V1 and V2. The V tests fail by design outside the 200%, landscape, Gboard setup. The README should give the `-e class` route.
- The KDoc at `EditorValidationAcceptanceTest.kt:40-42` leaves out `ime set` for Gboard.
- `Measured`'s KDoc (`:90`) describes a check, but it only holds values, and several of its fields are unused.

## Answers to checks (1)–(4)

**(1) Production isolation: clean.**
- Only `androidDeviceTest/**`, `composeApp/build.gradle.kts` and `libs.versions.toml` changed.
- The `checkSharedSources` filter is unchanged (`build.gradle.kts:122`). The new source set's name starts with `android`, so it is excluded, and commonTest is still scanned.
- The implementer's string search of the debug APK found 0 matches, with `WeeklyPlannerViewModel` as a positive control.
- The release APK was not dex-checked, which P3-8 accepted; it is built from the same main sources.

**(2) Build wiring: correct and minimal.**
- It uses the device-test builder with `sourceSetTreeName = "test"`, the AndroidJUnitRunner, and targetSdk 36 from the version catalog. The smoke test asserts targetSdk 36, and the logs record it.
- There are four test-only dependencies (`:64-69`), and `check` depends on `assembleAndroidDeviceTest` (`:129-133`).
- **CI impact:**
  - The "Android checks" job's `build` now also compiles commonTest and the device tests for the device variant, packages the test APK, and downloads the new test dependencies on its first run.
  - Nothing runs on a device, and the workflow file is unchanged.
  - Local full builds took 3m48s to 4m47s.
  - A green CI does not prove the acceptance results.

**(3) Do the tests prove the claims? Yes, apart from finding 2.**
- **Retry (R1–R5):** each test asserts one Retry, exactly one further call, success, and the whole stored `Task`. R5 excludes only `completedAt` and `updatedAt`.
- **Time waits:** the 700 ms `settle()` only gives an unexpected extra call time to show up. Every other wait checks a condition.
- **V1:** focus starts on Title with Gboard asserted open. A real tap on Save moves focus to Notes twice, and the complete error sits between the status bar (74) and the buttons (254), which are above the keyboard top (394). A real tap on Cancel opens the discard dialog. None of these is true by construction: the field is scrolled away before each Save, and the tap coordinates are inside Save's bounds (`V-logcat.txt:9-10`).
- **V2:** this follows P3-5. The product code never hides the keyboard itself, which supports the read-only explanation for why it closes.

## Gate status

Pending:
- **Full build on 71637bfb:** `.dayflow/p003-evidence/013-build-rerun.log` shows BUILD SUCCESSFUL, including `assembleAndroidDeviceTest`. I can't tie that log to this fingerprint, so I'm waiting for the test writer's report.
- **CI** on the pushed head.
- **Device evidence:** neither the R nor the V logs record a source fingerprint. The coordinator should confirm that no `androidDeviceTest` file changed after the 18:44–18:47 runs.
- **Spoken TalkBack:** waiting for your manual result.

## Next action

The coordinator decides on findings 1–3 (record or fix) and sends the build results. If finding 2 is fixed, V needs another device run, and I'll review only that change.

Files referenced:
- C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\EditorValidationAcceptanceTest.kt
- C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\AcceptanceSupport.kt
- C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\AcceptanceHostActivity.kt
- C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\RetryAcceptanceTest.kt
- C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt
- C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt
- C:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-03-weekly-planner-ui-refinements\plans\002-final.md
- C:\Users\mmiha\Programming\Dayflow\.dayflow\p003-evidence\V-logcat.txt
- C:\Users\mmiha\Programming\Dayflow\.dayflow\p003-evidence\screens\v2-category-error-ime-closed.png
