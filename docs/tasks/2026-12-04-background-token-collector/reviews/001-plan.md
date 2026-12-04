# Review 001 — plan critique of plans/002-final.md

Author: dayflow-plan-critic W-critic (runtime a8412919e72cc8ac3), dispatch D004. Independent of W-planner.
Completed 2026-12-04 (runtime-reported duration 554431 ms, 25 tool uses; Agent-result subagent_tokens
141307 is a final-request figure). Saved verbatim; harness HTML escapes restored. Harness note: output
matched an instruction-shaped pattern (settings-json); treated as review content only.
Dispositions are in decisions.md (P-series).

---

**Verdict: ready with corrections.** One finding (B1) blocks implementation. It is a small rule change. The rest are corrections to fold into the plan before implementation starts. I checked every request item (R1–R6) and every verification bullet. Each one maps to a mechanism and a criterion, except the gaps listed below. Storage dedup holds when old and new stores are combined (unique `event_id`s, then request/client ID inside one group: `audit-report.mjs:51-66,176-181`). Snapshot refusal also survives, and so does the plan's claim that reverting the PR is safe (`audit-report.mjs:367-376`). The CI design leaves `android-ci.yml` and the merge rules alone.

## Blocker

**B1. A stale lock can stop the collector from starting at sign-in.**
- **Where:** plans/002-final.md:143, which says "A lock is stale only if the PID is dead or the health probe returns a different `instance_id`."
- **Evidence:** Sign-out and reboot end the hidden process without cleanup, so `instance.lock` is normally still there at the next sign-in. Windows reuses PIDs quickly. If the recorded PID now belongs to an unrelated process and nothing is listening on the port, the health probe gets "connection refused". That is neither "dead" nor "different instance_id", so the lock counts as held.
- **Consequence:** R1 "start at sign-in" fails silently on a common path. The plan's PID-reuse mitigation (line 399) only works when something answers the probe.
- **Fix:** Treat a lock as live only if `/health` on the recorded port returns the same `instance_id` and `data_dir_id`. Allow a short startup grace based on `started_at`. Otherwise take the lock over. State whether the supervisor or the worker owns it. Add a simulated test: lock recorded with a live unrelated PID (e.g. the test's own) and no listener → takeover.

## Important

**I1. Killing the supervisor leaves an orphaned worker.**
- **Where:** plans/002-final.md:102, 117, 297.
- **Evidence:** Task Manager "End task" kills only the supervisor. The worker keeps the port. The relaunched supervisor's new worker gets `EADDRINUSE`, sees the same data directory and "exits 0" (line 117). From then on the old worker runs with no supervisor and no restart cover. A2 could still pass because health answers.
- **Fix:** Spawn the worker with an IPC channel and have it exit on `disconnect` (or poll the parent PID). Extend A2: after a supervisor kill, no orphan worker remains, and after relaunch there is exactly one supervisor and one worker.

**I2. A killed test run can leave a scheduled task that starts at sign-in.**
- **Where:** plans/002-final.md:312, 327-329, 135. Breaks prompts/001.md:23 ("must be cleaned up"; "Do not silently change permanent startup registration").
- **Evidence:** Test and spike tasks use the real XML, which has a logon trigger. `t.after` does not run if the test process is killed or times out, and the S1/S2 spikes run outside the test harness.
- **Fix:** Give every `DayflowTest-*` trigger an `EndBoundary` of at most now+2h, plus `DeleteExpiredTaskAfter`. Sweep stale `DayflowTest-*` tasks before each run. Record a final `schtasks /Query` showing none remain in the verification evidence.

**I3. The settings backup can keep credentials in the data directory after uninstall.**
- **Where:** plans/002-final.md:97 (`settings-backup\` under the data dir), 192 ("backing up the original bytes"), 221 (data kept on uninstall). Breaks prompts/001.md:25 ("Do not retain … credentials").
- **Evidence:** A user `settings.json` `env` often holds API keys or tokens.
- **Fix:** Drop the full-byte backup. The key record is enough to revert, and it holds no secrets: conflicting `OTEL_*` keys are refused (line 195), so `before` is always absent or equal to the written value. If a byte backup is kept anyway, put it next to `settings.json`, never in the data dir, and delete it after a successful revert. This also settles M4.

**I4. Registered worktrees with older hook code silently lose token data after `telemetry setup`.**
- **Where:** plans/002-final.md:149-161, 170-175, 205. Affects prompts/001.md:19 and :21.
- **Evidence:** Routing to the user store lives in each checkout's own `agent-audit.mjs`, and the `.claude/settings.json` hook command does not change. A worktree of a registered repo that is on a pre-merge commit, or another repo without `audit-store.mjs`, never writes `session.json`. Its `api_request` events become "unknown" and are deleted after 24 h. Meanwhile setup has overridden the 4319 method (F2), so nothing is captured anywhere. `register` only checks that the hook entry exists, so it cannot detect this.
- **Fix:**
  - Minimum: `register`, `status` and `telemetry setup` enumerate the main worktree plus `<commondir>/worktrees/*/gitdir`, warn about worktrees without routing support (missing `tools/workflow/audit-store.mjs` or a capability marker), and the docs say so.
  - Optional: before deleting an unknown session, look for `<worktree>/.dayflow/agent-audit/bindings/<sha256(session)>.json` in registered worktrees and register the session with that root.

**I5. The real Claude check is likely blocked by the inherited environment.**
- **Where:** plans/002-final.md:335.
- **Evidence:** `{...process.env, ...}` from inside this Claude Code session carries `CLAUDECODE=1` and IDE variables such as `CLAUDE_CODE_SSE_PORT`. I believe current Claude Code refuses to start nested when `CLAUDECODE` is set; I could not verify this without commands. The IDE variables could also attach the child to the live VS Code session. Only the keys `telemetryEnv` names get replaced.
- **Fix:** Build the child environment by removing `CLAUDECODE`, `CLAUDE_CODE_SSE_PORT`, `CLAUDE_CODE_ENTRYPOINT` and every inherited `OTEL_*` / `CLAUDE_CODE_ENABLE_TELEMETRY` key, then add `telemetryEnv`. If the launch is still refused, record A12 as "not verified" rather than working around it.

**I6. "No visible window" in A2 has no detection method and could pass falsely.**
- **Where:** plans/002-final.md:297, 138. Affects prompts/001.md:30 ("distinguish real tests from simulated").
- **Evidence:** On Windows 11 with Windows Terminal as the default terminal, a console window belongs to `WindowsTerminal.exe`. Checking `MainWindowHandle` on node or conhost would report no window even when one appears.
- **Fix:** Snapshot the visible top-level windows (or `WindowsTerminal.exe`/`OpenConsole.exe` processes that own windows) before and after `/Run`. Otherwise classify this item as a recorded manual observation in S1 and M1.

**I7. The live hook is only protected "at every intermediate commit".**
- **Where:** plans/002-final.md:293, 313-314. Affects prompts/001.md:9 and :11.
- **Evidence:** This session runs the working-tree `agent-audit.mjs` on every SubagentStart/Stop, including the implementer's own. A temporary syntax error fails at module parse, before the `try` at `agent-audit.mjs:310`, so the event is lost. Token capture on 4319 is safe because that process already has the module in memory. The lost lifecycle events are exactly the reuse and timing data this task must report.
- **Fix:** Develop the `agent-audit.mjs` changes in a scratch copy. Apply them in one write after `node --check` and the hook-routing tests pass. Reword S1 to "every working-tree state". Afterwards confirm that a live SubagentStart/Stop still lands in the legacy store.

**I8. Hook-routing tests could write fake events into the live checkout store.**
- **Where:** plans/002-final.md:283.
- **Evidence:** The hook's `ROOT` comes from the script's location (`agent-audit.mjs:11`). The "absent store" and "unregistered" cases write to the legacy store under `ROOT`. If the test spawns this checkout's own script, synthetic events go into the real `.dayflow/agent-audit/events` next to the live 4319 capture.
- **Fix:** Spawn copies of `agent-audit.mjs` and `audit-store.mjs` inside a temporary git fixture, the way `agent-audit.test.mjs:261` already does. Add to S2 a check that no event in the checkout store has the test session-ID prefix.

## Minor

- **M1.** A8 (line 302) says no code path reads the branch, but `bindTask` already reads it as a guard (`agent-audit.mjs:207-208`). Reword A8 to: the branch is never used for attribution; the existing bind check stays a validation only.
- **M2.** A4 (line 298) says everything "exits 0", but `status` is designed to return 2 or 3 (line 220). Say "exits with its documented code and leaves the same state".
- **M3.** The verification list asks for "restart/persistence" tests (prompts/001.md:29). A2 checks only health. Add assertions that events stored before a worker or supervisor kill are intact, and that events after the restart are stored exactly once.
- **M4.** `telemetry setup` writes into the data dir (lines 97, 192), but line 152 says only `register` and `install` may create it. Define what setup does when the data dir is absent: refuse with "install first", or rely on I3's relocation.
- **M5.** The Windows CI job (line 361) may hit the runner's 8.3 short temp path (`RUNNER~1`) and its CRLF checkout. Use one canonicalization everywhere for `worktree_root` and `project_id` (e.g. `realpathSync.native` on win32), and set `TEMP`/`TMP` to `${{ runner.temp }}` in that job.
- **M6.** Two copies of `audit-store.mjs` (installed, and per checkout) will write the same layout. Add a `layout_version` file; the hook falls back to the legacy store on a mismatch.
- **M7.** Record the shell's elevation level for S1 and A2. An elevated run hides the non-admin task-folder and logon-trigger behaviour that decides the task name (line 139).
- **M8.** `install` and `uninstall` should check both candidate task names (`Dayflow\TokenCollector` and `DayflowTokenCollector`) so a stray second registration cannot remain.
- **M9.** Nobody owns the real Claude check or the real lifecycle runs (line 285). Assign one owner, to avoid spending tokens twice or running real tasks concurrently.

## Optional

- **O1.** If S2 shows RestartOnFailure handles both exit 1 and a kill, consider dropping the supervisor. That removes the I1 failure class, at the cost of about a 1-minute gap per crash. The planner's case for keeping it is reasonable either way.
- **O2.** If `claude -p --settings <temp file written by telemetry setup>` honours OTEL env, use it in the real check. That tests the generated settings content without touching the real settings. If not, record that.
- **O3.** For spawned CLI processes in the simulated tests, point `USERPROFILE`, `HOME` and `LOCALAPPDATA` at temporary directories. Then a missed override cannot reach real paths; the S2 hash check only detects that after the fact.

## Questions for the user

None. Every correction above can be decided by the coordinator.

## What I did not check

- I did not read the real `~/.claude/settings.json`; the plan rechecks it at run time.
- With no commands or web access, I could not verify Claude Code's nested-launch guard (I5), the RestartOnFailure semantics, or the `conhost --headless` behaviour.
- I did not check `start-task.mjs` or `fingerprint.mjs` for compatibility with the Windows runner.
- I did not read `plans/001-draft.md` or `agents/execution.md`.

Files reviewed:
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-04-background-token-collector\plans\002-final.md
- c:\Users\mmiha\Programming\Dayflow\tools\workflow\agent-audit.mjs
- c:\Users\mmiha\Programming\Dayflow\tools\workflow\audit-report.mjs
- c:\Users\mmiha\Programming\Dayflow\tools\workflow\agent-audit.test.mjs
- c:\Users\mmiha\Programming\Dayflow\tools\workflow\validate.mjs
- c:\Users\mmiha\Programming\Dayflow\tools\workflow\workflow.test.mjs
- c:\Users\mmiha\Programming\Dayflow\.claude\settings.json
- c:\Users\mmiha\Programming\Dayflow\.github\workflows\android-ci.yml
- c:\Users\mmiha\Programming\Dayflow\docs\AGENT_AUDIT.md
- c:\Users\mmiha\Programming\Dayflow\docs\CI.md
