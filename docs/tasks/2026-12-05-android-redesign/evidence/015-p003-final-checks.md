# 015 Prompt 003 final checks (D040, W-tests, verify, repair round 1 recheck)

Result: PASS. No failures, no skipped checks in scope. Per decision P3-15 the device evidence was rerun on this exact snapshot.

## Environment

- Date 2026-12-05 (local clock 19:08-19:19, FLEST), Windows 11 (10.0.26300), Git Bash.
- JDK openjdk 25.0.4.1; Node v26.13.1; Gradle 9.8.1 (wrapper). Working directory `apps/mobile`.
- Device: emulator-5554 only (`adb -s emulator-5554`, `MSYS_NO_PATHCONV=1`), Android API 36, 1080x2400 at 420 dpi, Gboard as the default keyboard.

## Fingerprint (frozen snapshot, manifest `evidence/014-content.json`)

| Point | Value |
| --- | --- |
| Before the build | `529493386edf93e8deb912a3e617f1854ae5145a811e2ee0f9cdfb9401af8eb9` |
| Before the device runs | `529493386edf93e8deb912a3e617f1854ae5145a811e2ee0f9cdfb9401af8eb9` (printed at the top of each saved output) |
| After everything | `529493386edf93e8deb912a3e617f1854ae5145a811e2ee0f9cdfb9401af8eb9` |
| `--compare 014-content.json` | exit 0, unchanged, added/removed/changed all empty |

All three equal the expected value, so the evidence is valid for this snapshot.

## Build

`./gradlew.bat --no-daemon --stacktrace --continue build --rerun-tasks`, exit 0. **BUILD SUCCESSFUL in 3m 59s, 156 of 156 actionable tasks executed.** Log: `.dayflow/p003-evidence/015-build-rerun.log` (ignored local file).

- Scope: `checkSharedSources`, `testAndroidHostTest`, lint, debug and release assembly, and `assembleAndroidDeviceTest` (through `check`).
- Host tests, summed from `composeApp/build/test-results/testAndroidHostTest/*.xml`: 23 result files, **326 tests, 0 failures, 0 errors, 0 skipped**.
- Lint (`androidApp/build/reports/lint-results-debug.xml`): 0 errors, 2 warnings (the 2 known warnings).
- Schema status: `git status --short --untracked-files=all -- composeApp/schemas` printed nothing. The committed schemas still match.
- Device-test APK `composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk`, built 19:14 by this build, is the one installed for the device runs.

## Dex check

`androidApp/build/outputs/apk/debug/androidApp-debug.apk`, rebuilt in this run. Its 9 `classes*.dex` files were searched as raw strings:

- `FakeTaskOperations`: 0 matches
- `app/dayflow/acceptance`: 0 matches
- `app/dayflow/testing`: 0 matches
- Control `WeeklyPlannerViewModel`: 23 matches, so the search method works.

## Device runs

Installed with `adb -s emulator-5554 install -r -t`, run with `am instrument -w -r -e class ...` once each. `/sdcard/Download/dayflow-acceptance` was cleared before each run and again after pulling. 21 screenshots are in `.dayflow/p003-evidence/screens/`. The four saved outputs `{R,V}-instrument.txt` and `{R,V}-logcat.txt` start with `fingerprint=529493386edf...8eb9`.

### R, `RetryAcceptanceTest`, font 1.0, portrait: OK (6 tests)

R1, R2, R3, R4a, R4b and R5 passed. Each shows one Retry, exactly one further call, success and whole `Task` values equal. R5 excludes only `completedAt` and `updatedAt`.

Retry before the scroll (documentation, no assertion): R2, R3 and R4a each measured Retry at window y 479-584, fully visible (105 of 105 px), form viewport top 248. R2's banner position is intermittent (see `R-logcat-r2-intermittent.txt`, written during repair round 1: Retry 16 of 105 px visible in one earlier run). It was fully visible in this run.

### V, `EditorValidationAcceptanceTest`, font 2.0, landscape, Gboard: OK (2 tests)

The environment check logged fontScale=2.0, orientation=2 (landscape), Gboard as the default IME, density 420.

Key bounds (px, window 2400x1080):

| | V1 (both Saves) | V2 (both rejections) |
| --- | --- | --- |
| IME | visible, top 394 | hidden after the rejection (closed within 4 s), top 1080 |
| Bottom limit (window height minus the larger of the IME and navigation-bar insets) | 394 | 1017 |
| Status bar bottom | 74 | 74 |
| Top bar bottom | scrolled away (about -28613) | scrolled away (-628) |
| Error text | y 170-254 | y 170-254 |
| Cancel and Save | y 254-394 | y 877-1017 |
| Category field | n/a | clipped y 74-254 (height 180), window y -36 to 254, so partly visible |

- V1: real taps on Save moved focus from Title back to Notes twice, with `createCalls == 0`; the error is complete and sits between 74 and 254. Cancel opened "Discard changes?" with Gboard open.
- V2: Gboard was visible before each real Save tap. It closed after both rejections because Category is read-only (an interpretation per P3-5, not a pass criterion). `createCalls` was 1 then 2 with nothing stored; Save and Cancel were tapped with the keyboard open after reopening it through Title, and Cancel opened "Discard changes?".

## Restored settings and cleanup

- font_scale 1.0, user_rotation 0, accelerometer_rotation 1, default IME still Gboard.
- Test package `app.dayflow.composeapp.test` uninstalled; only `app.dayflow` remains.
- `/sdcard/Download/dayflow-acceptance` removed.

## Not run

- The Node workflow tooling checks, because no workflow tooling changed.
- Release APK dex check (accepted in P3-8; built from the same main sources).
