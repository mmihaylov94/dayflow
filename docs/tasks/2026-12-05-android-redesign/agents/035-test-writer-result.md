**Outcome:** All 8 acceptance tests pass on emulator-5554, 6 R and 2 V. The product failed no criterion, so there is nothing to record under P3-6. No product code was touched.

**Changed paths** (all under `apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/`):
- `RetryAcceptanceTest.kt` is new.
- `EditorValidationAcceptanceTest.kt` is new.
- `AcceptanceSupport.kt` has harness additions only: `windowBounds()` for unclipped bounds, `awaitText`, `awaitNoText`, `editorField(hint)`, `awaitFieldFocus`, `editableText()` and `openNewTaskEditor(category)`.

**Final runs** (each run twice; the last pair is the saved evidence):
- **R, `RetryAcceptanceTest`, font 1.0 portrait:** OK (6 tests). R1, R2, R3, R4a, R4b and R5 each show one Retry, exactly one further call, success, and whole `Task` values equal. R5 compares everything except `completedAt` and `updatedAt`.
- **V, `EditorValidationAcceptanceTest`, font 2.0, landscape, Gboard:** OK (2 tests). The environment is asserted before each test.

**Measured px bounds** (window 2400x1080, status bar bottom 74):

| | V1 (both Saves) | V2 (both rejections) |
| --- | --- | --- |
| IME top | 394, visible | 1080, IME closed |
| Error | 170–254 | 170–254 |
| Cancel and Save | 254–394 | 877–1017 |
| Top bar bottom | about -28613 | -628 |

- The top bar has scrolled out in both, so the lower bound used was the status bar's 74.
- V1: the error bottom (254) equals the Cancel/Save top (254), which passes `<=`. Cancel and Save are above the IME top, and a real Save tap from Title returned focus to Notes twice. A real Cancel tap opened "Discard changes?".
- V2 IME state: closed after both rejections, as predicted for a read-only Category field. Per P3-5 this is an interpretation for the owner, not a pass. Gboard was asserted visible before each real tap, including after reopening it through Title.

**Screenshots** (18, in `.dayflow/p003-evidence/screens/`):
- R: `r1`, `r2`, `r3`, `r4a`, `r4b`, `r5`, each as `-before-retry` and `-after-retry`.
- V: `v1-notes-error-gboard`, `v1-discard-dialog`, `v2-category-error-ime-closed`, `v2-second-save-category-error`, `v2-title-gboard-before-cancel`, `v2-discard-dialog`.

Logs are `R-instrument.txt`, `V-instrument.txt`, `R-logcat.txt` and `V-logcat.txt` in `.dayflow/p003-evidence/`.

**Findings:**
- **Not a defect:** after a failed create Save with Notes focused and Gboard open, the failure banner and its Retry sit scrolled above the form's viewport. Notes is scrolled to, and the banner is at the top of the scroll. R2, R3 and R4a scroll Retry into view first, as a user would.
- **Test environment:** my first R run showed "Pixel Launcher isn't responding" dialogs over the screenshots. The emulator had just booted and was overloaded. I dismissed the dialogs, let the load settle and reran. The final evidence is clean.

**Restored:** font_scale 1.0, user_rotation 0, accelerometer_rotation 1, default IME is still Gboard, test package uninstalled, and only `app.dayflow` remains. Six screenshots are still on the device in `/sdcard/Download/dayflow-acceptance`; they are already pulled.

**Not done:** I did not mutate product code to check that the V tests would catch the original defect.

**Next action:** the coordinator can write evidence 012 and choose the curated PNGs for `evidence/p003/`.
