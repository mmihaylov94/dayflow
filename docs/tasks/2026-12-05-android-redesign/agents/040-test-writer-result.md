**Outcome:** PASS on the frozen snapshot. The report is `docs/tasks/2026-12-05-android-redesign/evidence/015-p003-final-checks.md`.

**Fingerprints:** `529493386edf93e8deb912a3e617f1854ae5145a811e2ee0f9cdfb9401af8eb9` before the build, before the device runs (it heads each saved output), and after everything. `--compare 014-content.json` exited 0 with no changes.

**Build:** `build --rerun-tasks` succeeded in 3m 59s with 156 of 156 tasks executed. The 326 host tests had 0 failures and 0 skipped. Lint showed 0 errors and the 2 known warnings. The schema status is empty.

**Dex check:** the debug APK has 0 matches for `FakeTaskOperations`, `app/dayflow/acceptance` and `app/dayflow/testing`. The control `WeeklyPlannerViewModel` gives 23 matches.

**Device runs on emulator-5554:**
- **R:** OK, 6 of 6 tests. R2, R3 and R4a each had Retry fully visible before the scroll (479–584 against a viewport top of 248).
- **V:** OK, 2 of 2 tests.
  - V1: IME top 394, error 170–254, Cancel and Save 254–394.
  - V2: Gboard closed after both rejections; error 170–254, Cancel and Save 877–1017 against a bottom limit of 1017. The Category field's clipped bounds are y 74–254 (height 180).
- Outputs and logs are overwritten with the fingerprint prefix. Screenshots (21) are replaced, and the remote directory was cleared before and after.

**Restored:** font_scale 1.0, user_rotation 0, accelerometer_rotation 1, Gboard still the default keyboard. The test package is uninstalled and only `app.dayflow` remains.

**Not run:** the Node workflow tooling checks, because no tooling changed.
