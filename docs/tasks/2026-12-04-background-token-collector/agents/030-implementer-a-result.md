D030 result — W-impl-A (a9828225c609fca36). Saved from the task notification text. Runtime 93352 ms, 14 tool uses, subagent_tokens 215026 (as reported). Coordinator check: claude-settings.mjs sha256 597d4523…63af matches.

I've implemented the X1 fix in `tools/workflow/claude-settings.mjs` and nothing else. The three X1 regression tests now pass, along with the rest of the focused settings run (24/24).

**Diff summary** (+40/−10):
- **Owned values:** a new helper, `ownedValues(record, key)`, returns `written` plus any `previous` values, for keys setup added (`before: 'absent'`). Only strings, no duplicates. It replaces `previousWrite`.
  - `planSetup` uses it for the conflict check and for `before`.
  - `planRevert` removes a key when its current value is one of these owned values. A drifted entry keeps its `previous`.
- **`applySetup` now writes the record in two phases:**
  - Before the settings rename it writes a pending record: the clean record, with `previous` (setup's earlier values, minus the new one) added on each updated key.
  - After the rename succeeds it writes the clean record. That second write is skipped when nothing has `previous`.
  - The no-op path is unchanged: a repeat setup on the same port writes nothing. A rerun with no changes over a pending record writes the clean record, which finalizes it.
  - If the clean-record write fails, it throws code `RECORD_NOT_FINALIZED`: "Claude settings were updated, but the setup record could not be finalized; rerun telemetry setup." The original error is kept as `cause`, and the message does not say "nothing was changed".
- **`telemetryStatus`:** adds `record_pending` (true when a key has `previous`) and one warning: "A previous telemetry setup update did not complete; rerun telemetry setup or telemetry revert."
- **Compatibility:** the record stays `schema: 1`, and `previous` is optional, so existing records behave exactly as before. A clean record after a successful setup is still `{ before, written }` per key.
- **Doc comments** on `applySetup` and `planRevert` now describe this. The "none of them writes anything" line is gone.

**Checks run:**
- `node --check tools/workflow/claude-settings.mjs`: OK.
- `node --test --test-name-pattern "X1|A10|telemetry|settings" tools/workflow/collector.test.mjs`: 24 tests, 24 pass, 0 fail. The X1 tests:
  - ✔ after an EPERM on the settings replacement, a retry succeeds and revert restores the original
  - ✔ reverting right after a failed replacement removes the values in the file and keeps unrelated settings
  - ✔ a successful port update keeps working (51234 → 51235 → 51236), then revert restores the original
- Smoke script for the case where the process stops after the settings rename, using temp files only: `C:\Users\mmiha\AppData\Local\Temp\claude\s\012134097605\scratchpad\x1-smoke.mjs` passes. It checks:
  - `RECORD_NOT_FINALIZED` is thrown without "nothing was changed";
  - the pending record holds the old endpoint in `previous`;
  - status shows `record_pending=true` with the warning;
  - a rerun finalizes the record, and the next rerun writes nothing;
  - revert reports no drift and restores the original settings.
- I didn't run the full suite; W-tests is the full check runner.

**sha256 of `claude-settings.mjs`:** `597d452313d895d9180860a446d35ad1f53aa489c5fd5298d301d29af4a663af`. The pre-change copy is at `C:\Users\mmiha\AppData\Local\Temp\claude\s\012134097605\scratchpad\claude-settings.before-d030.mjs` (sha256 `c46d8e98…`).

**Test concerns:** none; the tests look right. No suite test covers `RECORD_NOT_FINALIZED` or `record_pending`; only my scratch smoke script does. W-tests may want to add one.
