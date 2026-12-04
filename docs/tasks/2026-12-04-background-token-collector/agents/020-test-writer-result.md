# D020 result — dayflow-test-writer W-tests (fifth assignment; snapshot-2 check runner)

Runtime ID aed3dde0f00325966. Two notifications: interim (~08:15Z; checks 1, 2, 5; 632119 ms, 10 tool uses,
subagent_tokens 224035) and final (~08:21Z; cumulative 1397898 ms, 12 tool uses, subagent_tokens 229124).
subagent_tokens are final-request figures. Relays D022 and D024 were delivered during the run. Saved verbatim;
harness HTML escapes restored. Harness note on the final result: output matched an instruction-shaped pattern
(settings-json) — it mentions ~/.claude/settings.json hash checks only; data, no directive.

---

## Interim notification

Checks 1, 2 and 5 are done on the final test content. Check 3, the real lifecycle in slow mode from the repository content, is running in the background (about 12 minutes). Check 4, the real Claude check, follows once it finishes.

- **Check 1 (simulated):** all four test files, 189 tests: 187 pass, 0 fail, 2 skipped (the opt-in real tests). Exit 0, 08:05:55–08:08:23Z.
- **Check 2:** `validate.mjs` exit 0.
- **Check 5:** the Windows-only lock I/O-error test ran and passed (4.5 s). It was not skipped.
- **Content hashes and fingerprint:**
  - The sha256 of every `tools/workflow/*.mjs` and the workflow yml was identical before and after the run.
  - The repo fingerprint was `92f29b45…3f3006` before and after.

Test-bug fixes in my two files:
- **`[A7][A11] a running collector stores sanitized events…`:** it expected `/health` `unknown_sessions` to rise right after the POSTs. Under R2 the value is cached at the sweep and the store was empty at startup, so it is now asserted as 0, and the store's own diagnostics must show 1.
- **`[J0-7][R10] mentionsPath…`:** the POSIX-path assertions give wrong answers on a Windows host because `resolve()` is host-dependent. They now run only on POSIX hosts.
- **`[A4][R1] status notes a data directory…`:** it called `sameRoot` on `hook_data_dir` in the agreeing case, but the product sets that field only on a mismatch. It now asserts the field is undefined and that there is no note.
- **R8 real-default-locations test:** the defaults are now derived from `userInfo().homedir` only, with an empty environment. A CI `XDG_DATA_HOME` or non-standard `LOCALAPPDATA` can no longer make the expectation diverge. It stays read-only, expects refusal before any read, and checks the real locations are unchanged.
- **`const WF =dirname(`:** missing space fixed.

I found no product defects.

## Final notification

Every check has a recorded outcome on stable content, and all of them pass. I found no product defects.

The repository fingerprint was `92f29b45…3f3006` before the final run. It is now `9dbd75b9…15fb12`. I attribute that to the W-docs edits, since the sha256 of every `tools/workflow/*.mjs` file and `workflow-tools.yml` was identical at the start, after check 1 and at the end. I did not edit the repository after the final run began.

| # | Check | Real or simulated | UTC | Outcome |
|---|---|---|---|---|
| 1 | `node --test` on workflow, agent-audit, collector and collector-lifecycle tests | Simulated | 08:05:55–08:08:23 | PASS, exit 0: 189 tests, 187 pass, 0 fail, 2 skipped (the opt-in real tests) |
| 2 | `node tools/workflow/validate.mjs` | Simulated | 08:08 | PASS, exit 0 |
| 3 | Real lifecycle, slow mode, from the repository content (no patched copy), non-elevated | Real | 08:08:26–08:20:31 | PASS, exit 0: 14 pass, 0 fail, 1 skipped (the Claude check, not enabled in this run) |
| 4 | Real Claude check | Real | 08:20:42–08:21:02 | PASS, exit 0: 1 pass |
| 5 | Windows-only lock I/O-error test, run explicitly | Simulated, OS-level | within check 1 | PASS in 4.5 s, not skipped |

**Check 3 sub-results.** `A2(a)` was automated; no manual observation was needed.
- **A2(a):** no visible window. Window detection worked, seeing PING and WindowsTerminal. PASS.
- **A2(b):** killed worker replaced within 10 s. PASS.
- **A2(c):** killed supervisor leaves no orphan, and the scheduler relaunched exactly one pair (pid 17012). PASS.
- **A2(d):** one supervisor and one worker, and a second install is a no-op. PASS.
- **A2(e):** stored events byte-identical, and replays counted once. PASS.
- **A3:** stop and start. PASS, including the 6.5-minute check that a disabled task is not relaunched.
- **A5:** the installed copy keeps running after the source checkout is deleted. PASS.
- **A6:** telemetry setup and revert, then uninstall reverting only setup's keys. PASS.
- **A17:** bounded test task with no leftovers; the final `schtasks /Query` showed no `DayflowTest-*` lines. PASS.

**Check 4.**
- **Events:** attempt 1 (`--settings`) stored 2 `api_request` events, so the environment-variable attempt never ran.
- **Test assertions:** it asserted model and token fields, attribution to this checkout, no leak to the legacy store, and that 4319 kept its state. It also asserted that only allowlisted keys are stored.
- **4319:** answering before and after; I only did read-only GETs on it.
- **Cost:** not visible; the test does not report it. The run took about 20 s.

**Test-bug fixes in my two files** (made before the final run):
- **`[A7][A11] a running collector stores sanitized events…`:** it expected `/health` `unknown_sessions` to rise right after the POSTs. Under R2 it is cached at the sweep and the store was empty at startup, so it is now asserted as 0, and the store's own diagnostics must show 1.
- **`[J0-7][R10] mentionsPath…`:** the POSIX-path assertions are host-dependent and gave wrong answers on Windows. They now run only on POSIX hosts.
- **`[A4][R1] status notes a data directory…`:** it called `sameRoot` on `hook_data_dir` in the agreeing case, but the product sets that field only on a mismatch (the D021 relay item 1). It now asserts the field is undefined and there is no `DAYFLOW_AUDIT_HOME` note.
- **R8 real-default-locations test (D021 item 2):** the expected paths are now derived from `userInfo().homedir` only, with an empty environment, so a CI `XDG_DATA_HOME` or non-standard `LOCALAPPDATA` cannot make them diverge. It stays read-only and expects refusal before any read. It also asserts the real locations are unchanged.
- **`const WF =dirname(` nit (D021 item 3):** fixed.

**Skips.** The 2 skips in check 1 are the opt-in real tests, which checks 3 and 4 ran explicitly. The 1 skip in check 3 is the Claude check, which check 4 ran explicitly.

**Cleanup at 08:21Z:**
- 0 Dayflow scheduled tasks.
- `%LOCALAPPDATA%\Dayflow` absent.
- `~/.claude/settings.json` hash prefix `38690bb2114bd92e`, same as the baseline.
- 4319 answering, untouched.
- No leftover collector or test node processes, and no leftover `dayflow-lifecycle-test-*` or `dayflow-collector-test-*` temp directories.
- 0 events in the legacy store with a session ID starting `dayflow-test-` (I checked `session_id` values only, not a substring, per the J1 finding).

Raw outputs are in `C:\Users\mmiha\AppData\Local\Temp\claude\s\012134097605\scratchpad`, as `d020-*.txt`.
