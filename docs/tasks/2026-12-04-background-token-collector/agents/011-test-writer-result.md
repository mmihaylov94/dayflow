# D011 result — dayflow-test-writer W-tests (third assignment; frozen-snapshot check runner)

Runtime ID aed3dde0f00325966. Completed 2026-12-04 (final notification; two interim notifications preceded
it — summarized in agents/execution.md). Runtime-reported duration 958910 ms, 12 tool uses (final segment);
Agent-result subagent_tokens 111734 is a final-request figure. Saved verbatim; harness HTML escapes restored.

---

All the real checks have an outcome. Check 3 fails on the frozen snapshot because of a test bug, and the same run on a patched copy outside the repo passes. The real Claude check passes. I made no repo edits, and the fingerprint was `29abbfd3c4a3f8756f70811ab192d769e47b6ec3a9cb2644ab32f14168e952d6` before and after every check.

Node was v26.13.1 and the shell was non-elevated for everything.

| # | Check | Real or simulated | UTC | Result |
|---|---|---|---|---|
| 1 | `node --test` on workflow, agent-audit, collector and collector-lifecycle tests | Simulated | 07:28:18–07:29:42 | PASS, exit 0: 165 tests, 163 pass, 0 fail, 2 skipped (the opt-in real tests) |
| 2 | `node tools/workflow/validate.mjs` | Simulated | 07:29:47 | PASS, exit 0 |
| 3 | Real lifecycle, slow mode, run on the snapshot | Real | 07:29:52–07:30:32 | FAIL, exit 1: 3 pass, 2 fail, 10 skipped (step 3 failed, so steps 4 to 11 were skipped) |
| 3b | Same real lifecycle from a patched copy outside the repo | Real | 07:31:24–07:43:25 | PASS, exit 0: 14 pass, 0 fail, 1 skipped (the Claude check, not enabled in this run) |
| 4 | `DAYFLOW_REAL_CLAUDE=1`, pattern "real Claude check" | Real | 07:43:34–07:43:47 | PASS, exit 0: 1 pass |

Check 3b is not a snapshot check. The copy's collector sources are byte-identical to the frozen snapshot, and its only change is a one-line dedupe in `listTestTasks`. It does not satisfy the delivery gate on its own. Re-run check 3 on the snapshot once the test fix lands.

**Check 3 failure (test bug, not a product defect)**
- **Where:** `collector-lifecycle.test.mjs:361-367` (`listTestTasks`) and the assertion at `:489`. The assertion failed with `2 !== 1` on `DayflowTest-478f5b21-b,DayflowTest-478f5b21-b`.
- **Cause:** `schtasks /Query /FO CSV /NH` prints one row per trigger, and the task has two triggers. The product's own `list` dedupes with a `Set` (`collector-windows.mjs:206`).
- **Fix to apply after the wave:** add `.filter((n, i, all) => all.indexOf(n) === i)` to `listTestTasks`.

**Real lifecycle sub-results (check 3b)**
| Item | Result |
|---|---|
| A2(a), no visible window | PASS, automated. The window control step detected WindowsTerminal and PING, so detection was reliable. No manual observation was needed. |
| A2(b), killed worker replaced within 10 s | PASS |
| A2(c), killed supervisor leaves no orphan and the scheduler relaunches one pair | PASS, supervisor relaunched as pid 18724. The step took 263 s. |
| A2(d), one supervisor and one worker, install is a no-op | PASS |
| A2(e), stored events byte-identical and replays counted once | PASS |
| A3, stop and start | PASS. The stop step took 393 s because it includes the 6.5-minute wait that proves a disabled task is not relaunched. |
| A5, installed copy runs after the source is deleted | PASS |
| A6, telemetry setup and revert, then uninstall reverting only setup's keys | PASS |
| A17, bounded test task, no leftovers | PASS. The final `schtasks /Query /FO CSV /NH` showed no `DayflowTest-*` lines. |

**Real Claude check (check 4)**
- **Events:** attempt 1 (the `--settings` file written by setup) produced the events. It stored 2 `api_request` events, so the environment-variable attempt never ran.
- **What the test asserted, and passed:**
  - Model and token fields are present.
  - The events are attributed to this checkout in the temp store.
  - Only allowlisted keys are stored.
  - The child session is not in this checkout's legacy store.
  - The 4319 receiver kept its state.
  - The real settings hash is unchanged.
  - The child session is not bound.
- **4319:** answering before and after, and I only did read-only GETs on it.
- **Cost:** not visible. The test reports no token or cost figure, and the run took 13 s.
- **Noise:** Claude printed a warning about the permission deny rule `Bash(git push * :*)` in the checkout's `.claude/settings.json`. It did not affect the result.

**Cleanup after all checks (07:43:51Z)**
- `schtasks` shows 0 Dayflow tasks.
- `%LOCALAPPDATA%\Dayflow` is absent.
- The `~/.claude/settings.json` hash prefix is `38690bb2114bd92e`, the same as the baseline.
- No leftover collector or test node processes, and no leftover `dayflow-lifecycle-test-*` or `dayflow-collector-test-*` temp directories.
- `git status` still shows 12 entries.
- The legacy store `.dayflow/agent-audit/events` has no event with a `dayflow-test-` session ID. A substring search finds 10 files, but they are real agent events whose `agent_type` is `dayflow-test-writer` (the J1 finding). The file count went from 370 to 371 during my runs, which I attribute to this session's own hooks, not the tests.
- My scratch files are all outside the repo, in `C:\Users\mmiha\AppData\Local\Temp\claude\s\012134097605\scratchpad`. The patched copy is in `g7copy` there, and the outputs are `check1.txt`, `check3.txt`, `check3b.txt` and `check4.txt`.
