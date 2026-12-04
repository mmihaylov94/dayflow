# D015 result — dayflow-implementer W-impl-B (third assignment; repair round 1)

Runtime ID a8ae73b3c78319f62. Two notifications: part 1 (D015 report; 334127 ms, 32 tool uses, subagent_tokens
332707) and part 2 (auto-resume with the D017 relay; cumulative 343654 ms, 32 tool uses, subagent_tokens 333681).
subagent_tokens are final-request figures. Saved verbatim; harness HTML escapes restored.

---

## Part 1 — D015 report

All the R-series fixes in my files are done. Only `c:\Users\mmiha\Programming\Dayflow\tools\workflow\collector.mjs` changed; `collector-windows.mjs`, the validator, the test fixtures and the CI workflow did not need changes. Existing suites pass, and I ran no real scheduled tasks or Claude processes.

### Behaviour against the contract
- **R1 (data dir must match hooks):**
  - New exported `hookDataDir(env)` resolves the directory the way the hook does: `DAYFLOW_AUDIT_HOME` if absolute, `null` if relative, otherwise `defaultDataDir()`. Under the guard it uses `DAYFLOW_AUDIT_HOME` only.
  - `install` checks this before anything is written. It exits 1 and creates neither the data dir nor the install dir. Its message contains "Dayflow hooks would not find the data", names `DAYFLOW_AUDIT_HOME` and ends "Nothing was installed".
  - `install(opts, deps)` takes a new optional `deps.env` (default `process.env`).
  - `status` adds a note containing `DAYFLOW_AUDIT_HOME` and sets `report.hook_data_dir` when `install.json` `data_dir` differs from the hook directory. It reads `deps.env` too.
  - The usage text now says `--data-dir` must match `DAYFLOW_AUDIT_HOME`, else the default.
- **R2 (cached counts):**
  - `/health` `unknown_sessions` now comes from `storeCounts`, refreshed only by the startup sweep and the 60 s sweep. The startup sweep now runs synchronously right after listening, before the first request.
  - `store` gains a `counted_at` field. The per-request directory walk is gone, and the misleading comment is fixed.
  - **W-tests needs to know:** right after a POST, `unknown_sessions` can lag until the next sweep. The old assertion expecting 1 immediately after posting no longer holds.
- **R3 + R9 (lock):**
  - **Read errors versus corrupt content:**
    - A read I/O error makes `acquireLock` return `{status:'wait', retryAfterMs:250}`, and `heartbeat` keeps the lock and returns true.
    - Corrupt content (bad JSON, not an object, not a regular file, oversize) counts as stale and is taken over.
  - **Own and foreign locks:** a lock whose `instance_id` is ours counts as acquired. `heartbeat` returns false only when another instance's lock is in place. `release` deletes only a readable lock that is ours.
  - **Exclusive takeover:**
    - The stale lock is renamed to `.stale-<uuid>.lock`. If another acquirer moved it first (ENOENT), the lock is re-evaluated.
    - The moved file is checked against what was judged stale. If a fresh lock was moved by mistake, it is put back with a link and the result is `wait`.
    - Our lock is then published with `linkSync`; EEXIST means re-evaluate. Up to 4 rounds, then `wait`.
  - **Missing lock at heartbeat:** it is republished by link instead of stopping.
  - **Logging:** `supervise` logs "instance lock not acquired after N consecutive waits; still retrying" every 5 waits (no payloads).
- **R5 (rollback):** after a failed swap or `scheduler.create`:
  - Both the new `app` and `app.new` are removed and the old app is restored.
  - With a previous install, `install.json` is restored and `scheduler.run(previous.task_name)` is tried; if that fails, it warns "run start".
  - On a first install, `install.json` is deleted, so status reports "not installed".
- **R8 (guard gaps):**
  - `run --config` refuses guarded ports (4319/4320) and a real default data dir under the guard.
  - The `worker` path does the same for `--port` and `--data-dir`.
  - Under the guard, overrides that equal a real default install, data or settings path are refused (GUARD, exit 1). This applies to flags, `DAYFLOW_COLLECTOR_HOME`/`DAYFLOW_AUDIT_HOME`, and the `install.json` settings path.
  - "Real default" is computed from both the environment and `os.userInfo().homedir`, so a redirected `USERPROFILE`/`HOME` cannot hide the real profile.
- **R10 (path ownership):**
  - New exported `mentionsPath(text, path, platform?)` matches only whole paths: the match must start the text or follow a quote or space, and end it or be followed by a separator, quote or space.
  - It is case-insensitive on win32, and is used for task ownership and the stop-fallback command-line check. `…\collector2\…` no longer counts as ours.
- **Task listing:** `list` still removes duplicates; unchanged.

**Interface additions for W-tests:** exports `hookDataDir`, `mentionsPath`; `deps.env` on `install` and `status`; `/health` `store.counted_at`. There are no deviations from the contract.

### Checks
- `node --check` on `collector.mjs` and `collector-windows.mjs`: pass.
- `node tools/workflow/validate.mjs`: valid.
- `node --test tools/workflow/agent-audit.test.mjs tools/workflow/workflow.test.mjs`: 63 pass, 0 fail.
- New in-process repair smoke, `C:\Users\mmiha\AppData\Local\Temp\claude\s\012134097605\scratchpad\smoke\repair-smoke.mjs`: 11 of 11 pass.
  - Two acquirers on one stale lock with a yielding probe give exactly one acquired, over 20 rounds, with no leftover files.
  - Corrupt-lock takeover, own-instance acquire, and young-foreign-lock wait behave as specified.
  - Heartbeat republishes a missing lock and returns false for a foreign one; `release` leaves a foreign lock alone.
  - `mentionsPath` boundaries and `hookDataDir` behave as specified.
  - R1 refuses and creates nothing, including under the guard without `DAYFLOW_AUDIT_HOME`.
  - First-install rollback removes `install.json`; the status mismatch note appears.
  - `run --config` with port 4320 and a real default data dir are refused.
- Guarded foreground smoke (`run-smoke.mjs`): health OK, one synthetic event stored, second run exits 0, a killed worker was replaced in 1326 ms, control stop gave 403 then 200, and the supervisor exited 0 with the lock released.
- Fake-scheduler full flow (`fake-install.mjs`): every exit code is unchanged from before.
- Safety: `schtasks` lists 0 Dayflow tasks; `%LOCALAPPDATA%\Dayflow` is absent.
- **Not run:** `collector.test.mjs` and `collector-lifecycle.test.mjs` (owned by W-tests).

### Risks and gaps
- I could not reproduce a real EPERM/EBUSY lock read on Windows, so the I/O-error branches are checked by reading the code, not by a test. A test would need an injection point.
- The R5 path that restarts the previous task after a rollback was not exercised; only the first-install rollback was.
- `install` and `status` judge the mismatch from the CLI's own environment. If Claude/VS Code were started with a different `DAYFLOW_AUDIT_HOME`, the check cannot see that. The docs should say a non-default directory needs a user-level variable.
- `/health` counts can now lag new unknown sessions by up to 60 s, which is intended under R2.

## Part 2 — reply to D017 relay

No code change was needed for this relay. The R2 work I already reported uses the new interface as you describe:

- **Cached counts:** at startup and after each 60 s sweep, the worker calls `store.sweep()` and then `store.diagnostics()` once with no arguments. It caches the result as `storeCounts` with a `counted_at` time. `/health` serves `unknown_sessions` and `store` from that cached copy, so no request walks the directories.
- **`store.registered_events` in `/health`:** this is `null` now. The re-run foreground smoke showed exactly that: `"registered_sessions":0,"registered_events":null,...,"counted_at":...`.
- **`status`:** it calls `diagnostics()` neither way and shows only the counters from `/health`. I did not add a `diagnostics({ registeredEvents: true })` count there because the R-series contract does not ask for it. If you want status to show registered event counts on demand, it is a few lines in `status()` in `collector.mjs`.
- **Tombstones:** `collector.mjs` no longer reads the sessions folder itself; I removed `countUnknownSessions`. That leaves all counting, and the handling of `sessions/.sweep-<digest>.<uuid>` tombstones, to `audit-store.mjs`.

The results from my previous report still apply (63/63 existing tests, validator valid, 11/11 repair smoke, guarded foreground smoke and fake-scheduler flow passing). No real scheduled tasks or Claude processes were run.
