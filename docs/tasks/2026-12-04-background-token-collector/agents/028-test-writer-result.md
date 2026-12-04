D028 result — W-tests (aed3dde0f00325966). Saved from the task notification text. Runtime 158289 ms, 7 tool uses, subagent_tokens 248830 (as reported by the notification). Coordinator check: collector.test.mjs sha256 matches the reported value.

I wrote the X1 regression. Run against the current code, two of the three new tests fail for the reported reason, the third (successful updates) passes, and nothing else changed. Only `tools/workflow/collector.test.mjs` is modified. I touched no production files, and the tests use the temporary sandbox only (the guard is already on).

**What was added** (`tools/workflow/collector.test.mjs`)
- **Imports (lines 20-22):** `fs` default import and `syncBuiltinESMExports` from `node:module`.
- **Helpers (about lines 1211-1255):** `failNextRenameTo`, `configureThenFailUpdate`, `leftoversIn`.
- **Tests (lines 1257-1305):** three tests tagged `[A10][X1]`.
  1. **Retry then revert (line 1257):** after the failed update, retrying 51235 must succeed. Settings must hold the 51235 values with unrelated keys, key order and the secret-marker value preserved, and `telemetryStatus` must report configured. A full revert must remove all managed keys with no drift, restore `original()` exactly, and remove the record.
  2. **Revert straight after the failure (line 1278):** revert must report no drift, remove all managed keys and equal `original()`, and a second revert is a no-op.
  3. **Successful updates (line 1292):** 51234 to 51235 to 51236 with no fault, then revert restores `original()`. This is the control, and it passes today.
- **Interruption variant:** (g) is the same state as the injected failure, because the EPERM hits the settings rename after the record rename on the current code. The test name and a comment say so.
- **Existing assertions:** the existing record-shape assertions (about L1206-1208 before my insert) are untouched.

**Injection method:** the helper patches `fs.renameSync` on the default `node:fs` object and calls `syncBuiltinESMExports()`, so the named `renameSync` binding that `claude-settings.mjs` imports sees it. It fails once, with `EPERM`, only for a rename whose destination is the settings path. The record rename and temporary-file renames are not touched. It is restored right after the call and again in `t.after`. This works the same on Windows and Linux. I have only run it on Windows.

**Failing assertions on current code**
- **Test 1:** `the retry is not blocked by a conflict: ["OTEL_EXPORTER_OTLP_LOGS_ENDPOINT"]`, with `false !== true` on `retry.applied`.
- **Test 2:** `the first port's values still in the file are not reported as drift`. Actual `drifted` is `['OTEL_EXPORTER_OTLP_LOGS_ENDPOINT']` and expected is `[]`.

Both tests passed the shared setup assertions first: the EPERM surfaced, the injection fired once, the settings bytes were unchanged, and there were no `.tmp` leftovers next to the settings or the record. The failures are therefore the reported defect, not setup problems.

**Counts:** the full `node --test tools/workflow/collector.test.mjs` run gives 126 tests, 124 pass, 2 fail (the two X1 tests), 0 skipped. Before this change it was 123 tests, all passing.

**Fix-contract notes**
- **Record fields:** the new tests assert behavior only: retry outcome, revert outcome, `drifted` and `removed`, restored settings, record gone, no temp files. They do not read any record field or depend on write order.
- **Behavior the fix must keep:**
  - `applySetup` must throw the injected `EPERM` unchanged.
  - A failed replacement must leave no temp file.
  - `applyRevert` must report an empty `drifted` list and a `removed` list equal to all managed keys, even right after the failed update.
- **Existing assertion at L1208:** it expects `before: 'absent'` and `written: <new port value>` for the new port's keys. A fix that changes that shape would need that assertion updated.

**sha256 of `collector.test.mjs`:** `3bbc64a04bac2596c4bdd1485befc9f1ff65c71da0d686f48c514750c593c3ac`
