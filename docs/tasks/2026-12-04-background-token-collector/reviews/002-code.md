# Review 002 — independent code review (frozen snapshot 29abbfd3…52d6)

Author: dayflow-code-reviewer W-reviewer (runtime a7603ba44a020ef65), dispatch D012. Independent of all
implementers, the test writer, planner and plan critic. Completed 2026-12-04 (runtime-reported duration
774559 ms, 40 tool uses; Agent-result subagent_tokens 280197 is a final-request figure). Saved verbatim.
Dispositions in decisions.md (R-series).

---

**Verdict: changes required.** The fixes are small and targeted. After them, a targeted follow-up review is enough.

Scope: snapshot 29abbfd3…52d6, read against prompts/001.md, clarifications U1–U3, decisions.md, plans 002+003 and the D007/D010 results. Commands were not run (read-only). All check results are still pending.

## Findings, by severity

**1. Must-fix (data loss). A non-default `--data-dir` silently loses all token data.**
- **Where:**
  - `c:\Users\mmiha\Programming\Dayflow\tools\workflow\agent-audit.mjs:324-333`: the hook and `bind` look only at `DAYFLOW_AUDIT_HOME` or the default location.
  - `c:\Users\mmiha\Programming\Dayflow\tools\workflow\audit-report.mjs:631-634`: export does the same.
  - `c:\Users\mmiha\Programming\Dayflow\tools\workflow\collector.mjs:773-774`: the CLI also uses `install.json` `data_dir`.
  - `collector.mjs:563` and `:941`: `install --data-dir` is accepted and advertised in the usage text.
- **Failure scenario:**
  - `install --data-dir D:\audit` then `register`: the collector stores telemetry in `D:\audit`, and the project is registered there.
  - Hooks and `bind` in Claude's environment resolve `%LOCALAPPDATA%\Dayflow\agent-audit`. It is absent, so they write to the legacy store.
  - No `session.json` is ever written in `D:\audit`. Every session stays "unknown" and is swept after 24 h.
  - Export reads the default store, so no tokens are reported.
- **Smallest fix:**
  - Outside the guard, refuse (or require explicit confirmation for) a data directory whose `pathKey` differs from `process.env.DAYFLOW_AUDIT_HOME || defaultDataDir()`.
  - Have `status` add a note when the installed `data_dir` differs from the directory hooks resolve.
  - Docs must say a non-default directory needs a user-level `DAYFLOW_AUDIT_HOME`.

**2. Must-fix (capture degrades over time). Periodic full scans of retained data block the worker.**
- **Where:**
  - `c:\Users\mmiha\Programming\Dayflow\tools\workflow\audit-store.mjs:252-276`: `scan()` runs `lstat` on every event file of every session, including registered ones.
  - It is called twice a minute: by `sweep` (`:291`) and `diagnostics` (`:308`), from `collector.mjs:272-281,317`.
  - `collector.mjs:136-144,295`: `countUnknownSessions` also walks every session directory on each `/health` request. The comment at `:279` ("never per /health request") is misleading.
- **Failure scenario:**
  - Registered sessions are kept forever (C3). Heavy agent use adds thousands of event files a day.
  - After weeks to months, each scan blocks the single worker event loop for seconds. This is an estimate; it depends on per-file `stat` cost.
  - During a scan, OTLP POSTs and health probes stall. The probe timeouts are 1 s in `status`/`waitHealthy` and 0.5 s in `collectorRunning`.
  - Exporter timeouts then lose events (F4). Status falsely reports unhealthy or a port conflict, and `stop` falls back to a kill.
- **Smallest fix:**
  - In `scan()`, check `session.json` first and skip per-file stats for registered sessions.
  - Make `diagnostics` count registered sessions only, or compute registered event counts on demand in `status`.
  - Serve `unknown_sessions` in `/health` from the counts cached at the last sweep.

**3. Must-fix (deviates from P-B1). Transient lock-file I/O errors are treated as a stale or lost lock.**
- **Where:**
  - `collector.mjs:97-105`: `readSmallJson` returns `{invalid:true}` for any error other than ENOENT (EPERM/EBUSY included).
  - `:229`: an invalid lock skips both the health probe and the grace window and is taken over immediately.
  - `:203,206-210` with `:356`: `ours()` returns false on a read error, so `heartbeat` reports the lock lost and the healthy supervisor stops itself ("lock taken over").
- **Failure scenario:**
  - D010 already saw transient Windows file errors on this exact lock path.
  - If one hits a heartbeat read, the collector stops silently until the 5-minute trigger relaunches it.
  - If one hits a newcomer's read, it takes over a live lock without probing. Two owners result: the loser's worker exits 0 on "port already served", its supervisor releases (unlinks) the lock, and the winner's next heartbeat sees no lock and stops too. Nothing runs until the next trigger.
- **Smallest fix:**
  - Separate I/O errors (treat as "unknown": heartbeat keeps the lock; `acquireLock` returns `wait`) from parse errors (corrupt, so stale).
  - Treat `current.instance_id === instanceId` as acquired.
  - When the lock is missing at heartbeat, republish it with `linkSync` instead of stopping.

**4. Minor. The sweep re-check is check-then-act, not race-safe.**
- `audit-store.mjs:282-286`: `existsSync(session.json)` followed by a recursive `rmSync`.
- A hook's `registerSession` can publish between the two steps, so a just-registered session and its earlier events get deleted.
- On Windows, an open temp file can also make `rmSync` throw part-way, leaving a partial deletion.
- **Fix:** rename the directory to a tombstone, re-check for `session.json`, then delete; restore it if present.

**5. Minor. Install rollback leaves the collector stopped.**
- `collector.mjs:598-611`: when the swap or `scheduler.create` fails, the old app and record are restored, but the stopped previous collector is not restarted. It stays down until the 5-minute trigger.
- On a first install, `install.json` is left pointing at a missing app (`:608` only restores it when there was a previous install).
- **Fix:** best-effort `scheduler.run(previous.task_name)` after rollback; delete `install.json` when there was no previous install.

**6. Minor (the test writer's ENOENT observation). `telemetry setup` with no `~/.claude` folder gives an unhelpful error.**
- Chain: `c:\Users\mmiha\Programming\Dayflow\tools\workflow\claude-settings.mjs:120-124` → `:127-138` → `:170` → `collector.mjs:838`.
- Through the CLI this is not a stack trace: `collector.mjs:1040-1044` prints "command failed (ENOENT): …\.claude\.<uuid>.tmp". It is still not actionable.
- Nothing is left half-written: the temp write fails before the record write and the rename.
- **Fix:** in `applySetup`, check `existsSync(dirname(path))` and fail with a named code and message ("start Claude once or pass --settings"). Add a test.

**7. Minor. A setup record for another settings file is replaced without warning the user enough.**
- `claude-settings.mjs:159-161`: `applySetup` silently replaces such a record, with only a warning.
- The keys written into the earlier settings file can then no longer be reverted by the tool.
- **Fix:** refuse with `RECORD_MISMATCH` until that file has been reverted.

**8. Optional. Gaps in the guard and test isolation.**
- `collector.mjs:954-964`: `run --config` and `worker` skip the `context()` guard, so there is no 4319/4320 refusal there.
- `collector.mjs:770-777`: explicit overrides that equal the real default paths are accepted.
- `c:\Users\mmiha\Programming\Dayflow\tools\workflow\collector.test.mjs:1957-1963`: the in-process `collectorMain` tests rely on explicit flags, with no guard set in the test process.
- **Fix:** add the guarded-port check to `run --config`; set `process.env.DAYFLOW_REQUIRE_OVERRIDES='1'` at the top of `collector.test.mjs`.

**9. Optional (your question about the retried lock test). The retry does not mask a wrong outcome, but a real race is untested.**
- The retry at `collector.test.mjs:1545-1553` repeats a real product path: a failed takeover rename returns `wait`, and `supervise` (`collector.mjs:339-344`) also sleeps and retries.
- The other transient mode is a read failure after a successful rename. There the retry would not help: with `now` fixed, the second attempt sees its own young lock and keeps answering `wait`. So the retry cannot turn a broken product into a pass.
- The test's `Promise.all` part only exercises the fresh-lock `link` path. Two acquirers taking over the same stale lock can both get `acquired`, because rename-over is not exclusive. That race is untested and leads to the double-exit described in finding 3.
- `supervise` also never logs repeated `wait` answers, so a persistent rename failure (for example an ACL problem) hangs startup with no clue.
- **Fix:** make takeover exclusive (rename the stale lock to a unique name, then `link`). Add a test with a yielding probe and two acquirers. Log after N waits.

**10. Nits.**
- `agent-audit.mjs:393-395`: `bind` persists the binding and then exits 1 if `registerSession` throws. A rerun works because it is idempotent.
- `collector.mjs:503`: `mentions()` matches by substring, so `…\collector2\…` would count as ours. Use a path-boundary match.
- `collector.test.mjs:1443`: accepts a 1 ms first delay; the product returns 1000.
- `state.json` from plan §4 is not implemented. Counters reset on restart. Docs must not claim it.
- If `CLAUDE_CONFIG_DIR` is honoured by Claude (needs verifying), setup would edit a settings file Claude does not read.

## Areas checked with no blocking issue
- **Hook safety:** only `node:` imports; a dynamic import inside `try`; never creates the data dir; exactly one destination per event.
- **Privacy allowlist:** events, logs, `/health`, key record and conflict output hold no prompts, responses, email, account IDs, cost or credentials.
- **Attribution:** by session ID and `session.json` root only. The branch check in `bindTask` stays a validation.
- **Out-of-order and duplicate events:** handled; duplicates are removed by event ID and request ID at export.
- **Export:** `--all` and `--saved` behave as planned; snapshot refusal is preserved.
- **Windows lifecycle:** two-trigger XML with no RestartOnFailure; `stop` disables the task first (U3); a PID is verified before any kill (J0-5); uninstall reverts only unchanged keys and keeps data (U2).
- **Settings:** key order is kept, the write is atomic, the file is re-read before the rename, and no byte backup exists.
- **CI:** separate concurrency group and the same pinned checkout SHA as Android CI; `android-ci.yml` is untouched per the freeze baseline.
- **Scope:** no significant overengineering. The unused wscript launcher and the unused `end`/`list` scheduler methods are small.

## Acceptance rows still unverified (pending check results)
- **D011 simulated run on the frozen snapshot:** S1, S2, A1, A4/A6 (simulated), A7–A11, A14–A16, the validator and the 63 existing tests. The 63 tests are the A9 compatibility proof.
- **Real lifecycle run:** A2 (a)–(e), A3, the real parts of A4/A6, A5, the A17 final query, S2 (real).
- **Real Claude check:** A12.
- **CI:** A13 runs only after publication. The `actions/setup-node@8fccf151…` (v7.2.0) SHA still needs checking against the official release. actionlint was not available.
- **J1 live hook check:** confirm `agent-audit.mjs` has not changed since the J1 check. Redo the live check if a fix touches it.

## Needs the user
- M1: real install, sign-in, reboot, battery and a normal VS Code conversation.
- Making the new CI checks required is a separate user action.
- The finding-1 policy (refuse vs. support a non-default data directory) can be decided by the coordinator. Refusing unless `DAYFLOW_AUDIT_HOME` matches is the smallest option.
