**Outcome:** RED reproduced. The new test fails on unfixed production code because plain `status` omits the pending-update warning. I did not run any other suite.

**Test:** `[A10][X1] plain status shows the pending-update warning exactly once while a telemetry setup update is pending, and not after setup is rerun`. It is in `tools/workflow/collector.test.mjs`, starting at line 2850, right after the R6 telemetry-setup test. That is the only file I changed.

**Command:**
`node --test --test-name-pattern "plain status shows the pending-update warning" tools/workflow/collector.test.mjs`

**Result:** 1 test, 0 pass, 1 fail, about 0.3 s.

**Failing assertion** (`collector.test.mjs:2874`):
```
AssertionError [ERR_ASSERTION]: plain status must show the pending-update warning exactly once:
  ...
  Telemetry: settings ok, configured=true, effective=unknown (managed settings unchecked)
  ...
  Exit: 0
0 !== 1
```
This is the bug. Before reaching that assertion, the setup steps in the test succeeded:
- The injected EPERM fired on the final record write.
- Setup threw `RECORD_NOT_FINALIZED`.
- The pending state was real.

It is not a setup or compilation failure.

**How the test works:**
- It uses `fakeWorld` and `w.run(['status'])`.
- It runs `telemetry setup` on port A, then an update to the installed port with `failNextRenameTo(t, recordPath, { skip: 1 })`.
- It counts occurrences of the exact warning string rather than matching the whole warnings list.
- It removes inherited `CLAUDE_CODE_ENABLE_TELEMETRY`, `CLAUDE_CONFIG_DIR` and `OTEL_*` variables for the run and restores them afterwards.

**After the fix, it should assert:**
- The warning appears once while pending.
- The warning is not on stderr.
- The exit code equals the clean-state status exit code.
- The `status --json` output contains the warning.
- Neither the pending nor the post-rerun output contains `secret-marker`.
- The warning count is 0 after a successful setup rerun.

**Environment:** Windows 11 (10.0.26300), Node v26.13.1, branch `bug/2026-12-04-plain-status-pending` at 93d6c3f. Production code is unchanged.

**Fingerprint:** `cd9bbd2450e02173f6f0aed32c73f39e4b5dd5369b27f6af01da67ac81902dca`. It was the same after the run. I only recorded it after adding the test, because the test file was already modified by then, so there is no pre-edit value.

**Deviations:** None. I did not import the warning text because it is not exported. The test holds it as a literal.
