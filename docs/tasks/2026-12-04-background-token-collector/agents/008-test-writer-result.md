# D008 result — dayflow-test-writer W-tests (PREPARE)

Runtime ID aed3dde0f00325966. Completed 2026-12-04 (runtime-reported duration 1077948 ms, 27 tool uses;
Agent-result subagent_tokens 238163 is a final-request figure). Saved verbatim; harness HTML escapes restored.

---

Both files are written, and `node --check` passes on both. I ran no tests. They also won't pass until the implementation lands, since they import all six new modules statically.

## Files written
- `c:\Users\mmiha\Programming\Dayflow\tools\workflow\collector.test.mjs` has 79 simulated tests. It is CI-safe and the last test is the S2/I8 final assertion.
- `c:\Users\mmiha\Programming\Dayflow\tools\workflow\collector-lifecycle.test.mjs` is the real, opt-in file.
  - The `isolatedClaudeEnv` scrub test always runs.
  - The real Windows lifecycle test needs `DAYFLOW_REAL_LIFECYCLE=1` on win32. Its supervisor-kill step and the 6.5-minute no-relaunch wait need `DAYFLOW_REAL_LIFECYCLE_SLOW=1`.
  - The real Claude check needs `DAYFLOW_REAL_CLAUDE=1`.

Both helpers from §5 are in the lifecycle file. `isolatedClaudeEnv` takes an extra `telemetry:false` option for attempt 1. `visibleWindowSnapshot` returns handles and process names, never titles. I added `watchNewWindows`, which uses one PowerShell process to poll every 200 ms. Before the install step, a deliberately visible `cmd` window checks that detection works; if it isn't seen, A2(a) is recorded as a manual observation.

## Test names to acceptance rows (test titles carry the row tags)
- **S1:**
  - Every module passes `node --check`, and `agent-audit.mjs` has no static non-`node:` import.
  - With no store the hook writes exactly one legacy event and creates nothing.
  - Invalid stdin exits 0 and records nothing.
  - A throwing, broken or absent store module falls back to legacy.
  - `bind` registers a session only after validating its root, and does not create the data directory.
- **S2:**
  - The CLI refuses default data and settings paths under the guard, with a positive control.
  - The scheduler refuses non-`DayflowTest-` names without calling the OS.
  - The final test checks `%LOCALAPPDATA%\Dayflow`, the real settings hash and that no `dayflow-test-` session is in this checkout's store.
  - The real lifecycle repeats the first two checks.
- **A1/A17:**
  - The task XML tests cover trigger, principal, IgnoreNew, PT0S, battery, no idle stop and one restart mechanism.
  - They also cover escaping of paths with spaces and `&`, an EndBoundary on every trigger for test tasks, and no EndBoundary for production tasks.
  - Launcher and scheduler argument arrays are tested, including the UTF-16LE BOM and the `list(prefix)` filter.
- **A4:**
  - Port conflict exits 3 for both a foreign HTTP and a silent TCP listener, and 3 for another data directory on the same port.
  - A second collector exits 0.
  - `probeHealth` and the `telemetry setup` exit-2 case (M4) are covered.
  - The lifecycle test covers repeated install, start, stop, status and uninstall.
- **A6/A10:**
  - Setup tests cover merge and key order, no secrets or settings copy on disk, idempotence and a port change.
  - Conflicts are refused with key names only, including `OTEL_EXPORTER_OTLP_HEADERS`, `otelHeadersHelper` and a managed file. Invalid JSON is refused. Environment overrides and unknown managed settings only warn.
  - Revert tests cover drift and retry, removing an `env` object setup created, and a "same" key.
  - `planRevert` is tested directly.
- **A7:**
  - Worktree enumeration and `routingSupport`, store registration, a cross-process registration race and sweep (TTL by last activity, event and byte caps, registered data kept, counts only).
  - Two registered worktrees plus an unregistered project hooked in parallel, a conflicting root, and a detached HEAD (A8).
  - A live collector with out-of-order arrival and `/health` free of session IDs.
  - `register` listing worktrees and showing the unrouted-worktree warning.
- **A9:**
  - Combined export equals single-store export, a request ID shared across stores counts once, no `dataDir` means legacy only.
  - Unbound, unregistered and foreign-root sessions are excluded, with a `foreign_root_sessions` note.
  - `--all` includes bound user-store events, `--saved` is unchanged, and a refresh does not double count and still refuses after a lost event.
- **A11:**
  - Allowlist tests for `sanitizeEvent`, the store and a live collector, with a scan of all stored files for secrets.
  - Missing fields stay null.
  - The `startServer` `sink` and `health` options.
- **A14/B1:** acquire, heartbeat and release; takeover with a live unrelated PID; matching health means held; wrong instance or data-dir ID means takeover; grace means wait; a replaced owner never deletes the new lock; and a race. A real collector also takes over a stale lock.
- **A15/M6:** layout stamp and mismatch in the store, the hook falling back to legacy, and the collector exiting 4.
- **A16:** only `candidateTaskNames` is tested.
- **A2/M3:** `restartDelay` and `dataDirId` are tested in the simulated file. A crash and restart on a real collector process checks byte-identical files, exactly-once storage after the restart, and a replayed batch counted once at export. The full A2 checks are in the lifecycle file.
- **A12:** the real Claude test with both attempts (`--settings`, then environment variables). If Claude can't run, or the user settings define `env`, it records "not verified" through `t.skip`.

## Assumptions beyond §5 (please confirm with the implementers)
1. **Units and shapes.**
   - `sweep({now})` and `acquireLock({now})` take epoch milliseconds.
   - Lock files hold ISO timestamps, at `<data>/collector/instance.lock`.
   - The `probe` option of `acquireLock` returns a health object or `null`.
   - `restartDelay(crashTimes, now)` takes millisecond timestamps.
   - Its first delay is 1 s, expressed as 1 or 1000, and it doubles each time.
   - It gives up at six crashes within 5 minutes.
2. **Store.**
   - The store layout follows §4: `sessions/<sha256(session)>/events/<event_id>.json` and `session.json` with `{session_id, project_id, worktree_root, source, first_seen_at}`.
   - `openStore` is always called with an explicit second argument.
   - `store.writeEvent` accepts unknown sessions.
   - `readSessionEvents` returns `[]` for unknown or removed sessions.
   - `diagnostics()` returns an object.
   - `sweep` reads last activity from either `recorded_at` or file mtime; the tests set both.
3. **Scheduler and launcher.**
   - `createScheduler` methods take positional names: `create(name, xml)`, `run(name)`, `list(prefix)` and so on.
   - Its fake `exec` is called as `(file, args, options)` and returns a string.
   - `taskXml`'s `args` is an array.
   - `<Command>` may be quoted.
   - `StopOnIdleEnd=false` is emitted explicitly.
   - `hiddenLauncher().files` entries carry the script text in a string-valued property.
   - `candidateTaskNames('DayflowTest-x')` returns two root-level names that start with that base.
4. **Settings.**
   - `applySetup` and `applyRevert` may be sync or async, and may refuse by throwing or by returning `conflicts`.
   - `removed` and `drifted` may be arrays or objects.
   - `planSetup`'s `managed` is `undefined` for "unknown".
   - The key record has `schema`, `port`, `settings_path` and `keys`.
5. **CLI.**
   - `collector.mjs run --data-dir D --port P` works without `--config`, and a data directory must already exist for `run`.
   - Overrides can be given by environment variable.
   - `register <path>`, `unregister <path>` and `projects` exist.
   - `install` auto-adds an EndBoundary for `DayflowTest-` names, with no extra flag.
   - `install --task-name DayflowTest-<id>` registers exactly one name starting with that base.
   - `--install-dir` and `--data-dir` are accepted on `install` only; later commands take both from the environment.
   - `install.json` is at `<installDir>/install.json`, and `app/collector.mjs` runs standalone.
   - `uninstall --delete-data --yes` also works when already uninstalled.
6. **Health.** `/health` carries `stored_events`, `received_batches` (the test accepts 4 or 5), `rejected_batches`, `unknown_sessions`, `last_event_at`, `instance_id` and `data_dir_id`.

## Interface gaps I could not test
- `taskXml` has no task-name parameter, so "throws if a DayflowTest- name has no endBoundary" is untested. The scheduler prefix guard is tested instead.
- A "settings file changed between read and rename" test needs a seam in `applySetup`, so I skipped it.
- `status` output wording (A4/A11 "no events received", stale install, missing node, layout mismatch) is not asserted; the lifecycle test only checks exit codes.
- The worker IPC-disconnect test with a fake parent is not written, because `runWorker`'s options aren't in the contract.
- There is no CLI-level non-test-task-name refusal test. A broken guard would register a real default task, so only the in-process scheduler guard is tested.

## Remaining after integration
- Read the integrated code and reconcile the assumptions above.
- Fake-scheduler tests for `install`, `uninstall` and `status`, covering A4, A6 and A16, once the `deps` shape is known.
- The IPC and ppid worker test.
- Run in this order: `node --test` on the three CI files, `validate.mjs`, the lifecycle file, then the real Claude check. Real runs wait for the implementer's `schtasks` query to show no `DayflowTest-*` tasks.
