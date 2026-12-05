**Verdict: CONFIRMED.** The new regression fails because of the diagnosed cause, not because of how the test is set up.

**What I checked**
- **Snapshot:** `node tools/workflow/fingerprint.mjs` gives `cd9bbd24…dca` before and after my runs. Only `tools/workflow/collector.test.mjs` has changed, and production code is untouched.
- **Official run, once:** 1 test, 1 fail, at `collector.test.mjs:2874:10` with `0 !== 1`. The plain output shows `Telemetry: settings ok, configured=true, effective=unknown (managed settings unchecked)` and `Exit: 0`, with no pending text. Everything before line 2874 passed: the injected EPERM fired once on the final record write and setup threw `RECORD_NOT_FINALIZED`. That error is only raised after the pending record has been written (`claude-settings.mjs:211-215`).
- **Pending state in the same fixture:** the test's own JSON check (`:2877`) runs after the failing line, so it never executes on RED. I ran a scratch copy with one logging statement added just before the failing assertion. It printed: `json.exit=0 json.telemetry.record_pending=true json.pendingCount=1 telemetryStatus.record_pending=true ts.pendingCount=1 plain.pendingCount=0 plain.code=0 clean.code=0`. It then failed at the same assertion, shifted three lines.

**Weaknesses (none invalidates the RED result)**
1. Move the JSON precondition before line 2874 and assert `telemetry.record_pending === true`.
2. `includes(PENDING)` would still pass if a fix also added the warning to `report.notes`, which would change the JSON output. Asserting a count of exactly 1 in the JSON would catch that.
3. `portA = w.port + 1` fails if `w.port` is 65535, about a 1-in-16k chance on Windows. `await freePort()` avoids it.
4. The exit-code check compares against the clean run (0 both times). That is sound.
5. The environment save and restore is safe because the file has no concurrency option, so its tests run one at a time. The warning-count assertions don't depend on it.
6. Only the record-not-finalized interruption is covered. That is acceptable, since both interruption modes set the same flag.

The scratch copy is `C:\Users\mmiha\AppData\Local\Temp\claude\s\102500334858\scratchpad\diag-collector.test.mjs`. Logs are `red-run.txt` and `diag-run.txt` in the same folder. Test sandboxes were cleaned up.
