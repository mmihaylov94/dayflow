# D009 result — dayflow-implementer W-impl-B (resume of D007; collector implementation)

Runtime ID a8ae73b3c78319f62 (same instance as D007). Completed 2026-12-04 (runtime-reported duration
927764 ms, 37 tool uses; Agent-result subagent_tokens 283123 is a final-request figure). Saved verbatim;
harness HTML escapes restored.

---

I finished step 2. The collector CLI and core, the finished `collector-windows.mjs`, the validator and fixture update, and the new CI workflow are all in place. The existing test suites pass, and the guarded foreground `run` smoke showed health and stored one synthetic OTLP request. I ran no real scheduled tasks and no Claude processes.

## Changed paths
- `c:\Users\mmiha\Programming\Dayflow\tools\workflow\collector.mjs` (new): supervisor and worker, lock, health and control, sweep, and the commands install, start, stop, status, uninstall, register, unregister, projects, `telemetry setup|revert|status` and run.
- `c:\Users\mmiha\Programming\Dayflow\tools\workflow\collector-windows.mjs`: J0 two-trigger task XML, conhost launcher with wscript as the fallback, `candidateTaskNames`, `createScheduler`.
- `c:\Users\mmiha\Programming\Dayflow\tools\workflow\validate.mjs`: adds 7 required files (`audit-store.mjs`, `claude-settings.mjs`, `collector.mjs`, `collector-windows.mjs`, `collector.test.mjs`, `collector-lifecycle.test.mjs`, `.github/workflows/workflow-tools.yml`). The file stays CRLF.
- `c:\Users\mmiha\Programming\Dayflow\tools\workflow\workflow.test.mjs`: the same 7 paths added to both fixture lists (lines 276 and 538) and nothing else.
- `c:\Users\mmiha\Programming\Dayflow\.github\workflows\workflow-tools.yml` (new). `android-ci.yml` is unchanged (`git diff --exit-code` is clean).

## Interfaces and differences from §5 / J0 (W-tests needs these)
**Tests that will fail until W-tests updates them:** `collector.test.mjs` lines about 1265, 1300 and 1314 still pass `restart: { kind: 'onFailure' }`. Per J0-2, `taskXml` now throws for that.

**`collector-windows.mjs`**
- **`taskXml`**
  - Takes `{taskName, userId, command, args, workingDirectory, description, restart = {kind:'repetition', interval:'PT5M'}, startBoundary = now, endBoundary, deleteExpiredTaskAfter}`.
  - It emits a `LogonTrigger` plus a `TimeTrigger` with `StartBoundary`, `Repetition` and `StopAtDurationEnd false`.
  - `endBoundary` goes on both triggers, so a test task has 2 `EndBoundary` elements. There is no RestartOnFailure.
  - It throws for a `DayflowTest-` name without `endBoundary`, and when `endBoundary` is not after `startBoundary`.
- **`candidateTaskNames(base?)`:** with no base it returns `['Dayflow\\TokenCollector','DayflowTokenCollector']`; with a base, `[base-a, base-b]`.
  - `install` registers index 1. The other name is only a cleanup candidate (M8).
  - So `--task-name <base>` is a base, and install registers `<base>-b`.
- **`hiddenLauncher`:** `mode` defaults to `'conhost'`. For wscript, `launcherPath` defaults to a file next to the script. It also takes `systemRoot`.
- **`createScheduler`:** `query(name)` returns `{exists, enabled, actionCommand, state?, lastResult?}`. `list(prefix)` returns names without the leading `\`. Under `requirePrefix`, names containing `\` are also refused.
- **Other exports:** `NORMAL_LAST_RESULTS` (includes `-2147020576` = `0x800710E0`, per J0-6), `TEST_PREFIX`, `quoteArg`, `commandLine`.

**`collector.mjs` exports**
- **Constants and helpers:** `EXIT`, `dataDirId`, `collectorVersion(dir?)`, `restartDelay` (milliseconds: 1000, 2000, … up to 60000; more than 5 crashes in 5 minutes returns `'give-up'`).
- **`acquireLock`:** returns `{status:'acquired', info, path, heartbeat(at?)→bool, release()→bool}`, `{status:'held', lock}` or `{status:'wait', retryAfterMs}`.
- **Process functions:**
  - `probeHealth`: no keep-alive connection, so CLI commands exit promptly.
  - `runWorker({dataDir, port, instanceId, version, supervisorPid})`.
  - `supervise({dataDir, port, version, script, out, err})`.
  - `verifySupervisor`, `stopInstance`, `readInstall`, `collectorTaskXml`.
- **Commands:**
  - `install(opts, deps)` takes injectable `scheduler`, `probe`, `exec`, `platform`, `waitMs` and so on.
  - `status(opts, deps)` returns `{code, report}` and does not print.
  - `main(argv, deps)` returns the exit code.
- **`/health` fields:** the plan's fields plus `pid`, `supervisor_pid`, `store` (counts cached at startup and each sweep) and `last_sweep`.
  - `stored_events` and the batch counters count only the current instance.
  - `unknown_sessions` is a cheap scan of session directories, not the full `diagnostics()` scan.
- **Control:** `POST /control/stop` with header `x-dayflow-control-token`. The token is in `<data>\collector\control.token`.

**Where locations come from**
- Install dir: `--install-dir`, then `DAYFLOW_COLLECTOR_HOME`, then the default.
- Data dir: `--data-dir`, then `DAYFLOW_AUDIT_HOME`, then `install.json`, then the default.
- Settings: `--settings`, then `install.json`, then the default. `telemetry revert` uses `--settings` or the record's path.
- Commands after `install` read everything else from `<installDir>\install.json`.

**Guard (`DAYFLOW_REQUIRE_OVERRIDES=1`):** refuses default install, data and settings paths, ports 4319 and 4320, and task names outside `DayflowTest-`. `install` needs `--task-name`. An uninstall with no install record touches no task.

**Stop fallback (J0-5), one wording difference:** the supervisor's own command line cannot contain the instance ID, because the supervisor creates the ID after it starts. A PID counts as ours if either:
- health matches the lock on instance ID, data-dir ID and `supervisor_pid`; or
- on Windows, its command line contains `<installDir>\app\collector.mjs`, and either a child (worker) command line contains the lock's instance ID or the process was created no later than the lock's `started_at` + 5 s.

**Exit codes:** `install` returns 3 if the collector is not healthy within 15 s. On non-Windows, install, start and stop exit 1, and uninstall skips the task steps.

## CLI output samples (guarded, temp directories, port 60955)
```
--- status (not installed) (exit 2)
Dayflow token collector
  Installed: no (no install.json in …\dayflow-smoke-TqARVG\collector)
  Data: …\dayflow-smoke-TqARVG\audit (missing)
  Exit: 2
--- status --port (not installed, foreground collector running) (exit 2)
  Health: healthy on 127.0.0.1:60955 (version 1.0.0+4018baa96720, started 2026-12-04T07:05:38.447Z)
  Counters: received_batches=1 stored_events=1 rejected_batches=0 unknown_sessions=1
  Data: …\audit (layout ok)
  Note: Last event 0 s ago. Running does not prove events are arriving.
```
In the same smoke run:
- POST returned 200, and one event file was stored (`api_request`, model and tokens present, the email marker dropped).
- A second `run` on the same data dir exited 0 ("already running").
- After the worker was killed, a replacement was healthy in 1212 ms with the same instance.
- Control stop gave 403 for a bad token and 200 for the right one. The supervisor then exited 0 and released the lock.

A fake-scheduler run in the same process (scratch only, no real tasks) also exited as documented:

| Command | Exit |
|---|---|
| install | 0 |
| repeat install (no-op) | 0 |
| status (healthy) | 0 |
| stop | 0 |
| status after stop | 3 |
| start | 0 |
| telemetry setup | 0 |
| telemetry status | 0 |
| uninstall (keys reverted, settings back to original) | 0 |
| uninstall again | 0 |
| status (not installed) | 2 |
| `uninstall --delete-data --yes` | 0 |

That run also showed the M8 cleanup candidate being removed.

## Checks run
- `node --check` on `collector.mjs`, `collector-windows.mjs`, `validate.mjs` and `workflow.test.mjs`: pass.
- `node tools/workflow/validate.mjs`: "Workflow definitions and required files are valid." (exit 0).
- `node --test tools/workflow/agent-audit.test.mjs tools/workflow/workflow.test.mjs`: 63 pass, 0 fail.
- Guarded smoke: `node …\scratchpad\smoke\run-smoke.mjs`; fake-scheduler flow: `node …\scratchpad\smoke\fake-install.mjs`. Both passed and their temp directories were removed.
- Safety:
  - `schtasks /Query /FO CSV /NH | grep -i dayflow` gives no output (exit 1).
  - `%LOCALAPPDATA%\Dayflow` is absent.
  - Ports 4319 and 4320 and the real settings file were not used.
- **Not run:**
  - `collector.test.mjs` and `collector-lifecycle.test.mjs` (owned by W-tests).
  - actionlint (not installed).
  - The CI workflow itself (it only runs on a PR).

## setup-node pin
`actions/setup-node@8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce # v7.2.0`. I checked it with:
- `gh api repos/actions/setup-node/releases/latest`: v7.2.0, published 2026-12-02, not a draft or prerelease, `immutable=true`.
- `gh api repos/actions/setup-node/git/ref/tags/v7.2.0`: the tag points directly at that commit.

`action.yml` at that SHA has `node-version` and `package-manager-cache`, and runs on node24. Checkout reuses android-ci's `3d3c42e5…` (v7.0.1). TEMP/TMP on Windows are set through `$GITHUB_ENV`, because the `runner` context is not available in job-level `env`.

## Risks and gaps
- No real Task Scheduler run of the integrated install, start, stop or uninstall yet; W-tests owns that. Standard-user behaviour is still unverified.
- With no officially verified managed-settings path, telemetry status always reports managed settings as "unknown" (a warning).
- The Windows stop fallback uses a PowerShell CIM query, which takes a few seconds and is only used after the 10 s graceful wait.
- The new `.mjs` files have LF line endings. With `autocrlf=true`, git normalizes them at commit.
- If `USERDOMAIN` or `USERNAME` is missing, the task user falls back to `os.userInfo().username` without a domain.
