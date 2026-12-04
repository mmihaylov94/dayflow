# Plan 003 — critique corrections (amends plans/002-final.md)

Author: dayflow-planner W-planner (runtime ae86d80ba29f637ab), dispatch D005 (third assignment of the same
instance). Saved by the coordinator 2026-12-04 verbatim; harness HTML escapes restored. Revision reason:
accepted critique findings reviews/001-plan.md per decisions.md P-series. The effective plan is
plans/002-final.md as amended here. Status: FINAL (effective plan = 002 + 003).

---

# D005 plan revision 003 (critique corrections to `plans/002-final.md`)

This revision folds the accepted critique findings into plan 002. Only the changed or added parts are below, marked REPLACES or ADDS under 002's section numbers. **Every section and subsection of 002 not listed here stands unchanged.**

The interface changes are settled in section 5, so the implementer and test writer can start in parallel.

**Blocking questions: none.** One conditional escalation from 002 §12 still applies: if no hidden launcher works, the user chooses.

## Revision note

| Finding | Change | Where |
|---|---|---|
| B1 | A lock is live only if `/health` on the recorded port returns the same `instance_id` and `data_dir_id`, or if its heartbeat or start time falls inside a 15 s grace. A grace-only lock means wait, then recheck. Otherwise the new process takes the lock over. The supervisor owns the lock. A simulated takeover test is added | §4, §5, A14 |
| I1 | The worker needs an IPC channel and exits when it disconnects. A2 now asserts no orphan, and exactly one supervisor and one worker after a relaunch | §4, §5, A2 |
| I2 | Test and spike tasks get `EndBoundary` no later than now+2h and `DeleteExpiredTaskAfter`. Under the guard, the scheduler only accepts `DayflowTest-` names. Stale test tasks are swept before each run, and a final query is recorded as evidence | §4, §5, §9, A17 |
| I3 | No byte backup of settings anywhere. Only a key record with no secrets, at `<data>\collector\telemetry-setup.json` | §4, §5, A6, A10 |
| I4 (minimum) | `register`, `status` and `telemetry setup` list all worktrees and warn about those without routing support. Docs explain the gap. Rescue-by-binding is deferred | §4, §5, A7, §11 |
| I5 | The real Claude check scrubs `CLAUDECODE`, `CLAUDE_CODE_SSE_PORT`, `CLAUDE_CODE_ENTRYPOINT` and every inherited `OTEL_*` and `CLAUDE_CODE_ENABLE_TELEMETRY` variable. If Claude still refuses to start, A12 is recorded as "not verified" | §9, A12 |
| I6 | Visible top-level windows, including terminal hosts, are polled before and after `/Run`. If that method is unreliable, the result is recorded as a manual observation | §9, A2, M1 |
| I7 | `agent-audit.mjs` changes are built in a scratch copy and applied in one write after `node --check` and the routing tests pass. S1 now covers every working-tree state. A live hook check follows the write | §8, S1 |
| I8 | Routing tests spawn copies inside a temporary git fixture with session IDs prefixed `dayflow-test-`. S2 asserts none of those IDs reach the checkout store | §9, S2 |
| M1 | A8 reworded: the branch is never used for attribution. The existing bind check stays a validation only | A8 |
| M2 | A4 reworded: each command exits with its documented code | A4 |
| M3 | Assertions added that stored data survives restarts and that events after a restart are stored exactly once | A2, §9 |
| M4 | `telemetry setup` refuses with exit 2 ("install first") when there is no installed collector or no data directory | §4, A10 |
| M5 | One way to canonicalize paths (`realpathSync.native`, case-folded key on win32). The Windows CI job sets `TEMP`/`TMP` and disables autocrlf | §4, §5, §10 |
| M6 | A `layout.json` version file. The hook falls back to the legacy store on a mismatch, and the collector refuses to start (exit 4) | §4, §5, A15 |
| M7 | The elevation level is recorded for spikes and real runs. Elevated runs are labelled not representative | §9, A2 |
| M8 | `install` and `uninstall` check both candidate task names | §4, §5, A16 |
| M9 | Owners named: the implementer runs S1/S2 before integration; the test writer is the single runner of real lifecycle runs and the real Claude check after integration | §6 |
| O1 | Decided at the S2 join. The supervisor stays unless S2 shows RestartOnFailure covers both exit 1 and a kill within about 1 minute. The result is recorded either way | §4, §8 |
| O2 | The real Claude check first tries `--settings <temp file written by setup>` and records the outcome | §9, A12 |
| O3 | Spawned CLI processes in simulated tests get temporary `USERPROFILE`, `HOME` and `LOCALAPPDATA` | §9, S2 |

---

## §4 Architecture: amended subsections

### §4 Locations — REPLACES the `collector\` bullet and adds one bullet

- `collector\`: `instance.lock` (owned by the supervisor), `control.token`, `state.json` (counters only), a rotating log (2 × 1 MB, no payloads), and `telemetry-setup.json` (key record only; see Telemetry settings). **There is no `settings-backup\` directory.**
- ADDS: `layout.json` in the data-directory root, containing `{"layout_version": 1}`. Only `install` and `register` write it, through `openStore(dir, {create: true})`.

### §4 Path canonicalization — ADDS

- Stored paths use `canonicalPath(p) = realpathSync.native(p)`. On win32 this expands 8.3 short names and resolves junctions.
- Comparisons and IDs use `pathKey(p)`, which is the canonical path lowercased on win32 and unchanged elsewhere.
- `project_id` is `sha256(pathKey(gitCommonDir))` truncated to 20 hex characters. `data_dir_id` is `sha256(pathKey(dataDir))` truncated to 20.
- `worktree_root` in `session.json` and the export-side root comparison both use these functions. No other normalization exists.

### §4 Process model and restart justification — REPLACES the "Process model" paragraph and adds the I1 and O1 rules

- **Supervisor.** The task runs `collector.mjs run --config <install.json>`, which is the supervisor. It:
  - acquires and holds `instance.lock` and refreshes `heartbeat_at` every 5 s;
  - spawns the worker with `windowsHide` and `stdio: ['ignore', 'ignore', 'ignore', 'ipc']`, passing `instance_id`, port and data directory as arguments;
  - releases the lock on a requested stop.
- **Worker.** The worker:
  - refuses to start without an IPC channel (exit 1);
  - on `disconnect` (supervisor gone), closes its server and exits 0;
  - also exits if `process.ppid` disappears, checked every 5 s as a backstop.

  The worker serves health, control, the OTLP sink and the sweep. It does not own the lock.
- **Exit codes:** 0 for a requested stop or "already running"; 1 for a crash or giving up; 3 for a port held by a foreign process; 4 for a layout mismatch.
- **O1.** S2 records whether Task Scheduler RestartOnFailure relaunches after exit 1 and after a kill, and how long it takes. The coordinator decides at the S2 join and defaults to keeping the supervisor. If the supervisor is dropped, `run` runs the worker directly. The worker then owns the lock and the IPC rules do not apply. The interfaces support both.

### §4 Scheduled task — ADDS (test tasks, I2) and amends the task-name rule (M8)

- **Test and spike tasks.**
  - Every trigger in a `DayflowTest-*` task has `EndBoundary` set no later than now+2h, and the task has `DeleteExpiredTaskAfter` = `PT0S`. S1 verifies that `PT0S` is accepted; if not, the smallest accepted value is used.
  - `taskXml` throws if a `DayflowTest-` name has no `endBoundary`.
  - Under `DAYFLOW_REQUIRE_OVERRIDES=1`, the scheduler refuses any name not starting with `DayflowTest-`.
  - Real tests use root-level names only.
  - S1's single folder probe (`\DayflowTest-<uuid>\Probe`) records the leftover empty folder and removes it as a recorded manual cleanup step.
- **Task names (M8).** The candidates are `Dayflow\TokenCollector` and `DayflowTokenCollector`.
  - `install` registers the name chosen by S1. If the other candidate exists and its action points into our install directory, `install` deletes it; if it is not ours, `install` warns.
  - `uninstall` removes every candidate that is ours.
  - Tests use `DayflowTest-<uuid>-a` and `DayflowTest-<uuid>-b` as the candidate pair.

### §4 Single instance and ports — REPLACES the lock bullet (B1)

`instance.lock` is created with `wx`. It contains `{owner: "supervisor", pid, instance_id, data_dir_id, version, port, started_at, heartbeat_at}`. When a starting supervisor finds an existing lock:

1. **Live by health:** `GET /health` on the recorded port (1 s timeout) returns the same `instance_id` and `data_dir_id`. The new process exits 0 ("already running").
2. **Live by grace only:** no matching health, but now − max(`started_at`, `heartbeat_at`) is under 15 s. The new process waits until the grace ends, up to 15 s, then re-evaluates from step 1.
3. **Otherwise the lock is stale**, whatever the PID is doing. The new process takes it over: it writes a temporary file, renames it over the lock, re-reads it, and continues only if the `instance_id` is its own.

Binding the port stays the final arbiter. A loser that gets `EADDRINUSE` probes health and exits 0 if it finds the same data directory. PID liveness is never used to decide.

### §4 Registration and attribution — ADDS (I4 minimum, M6)

- **Worktree enumeration.** `listWorktrees(commonDir)` returns the main worktree (the parent of `commonDir` when it is named `.git`) plus `dirname(read(<commonDir>/worktrees/*/gitdir))`.
- **Routing support check.** A worktree has routing support if `tools/workflow/audit-store.mjs` exists and contains the marker line `// dayflow-audit-layout: 1`. The file is read as text, never imported.
- `register`, `status` and `telemetry setup` list each worktree as routing-capable or not. They warn: "sessions in these worktrees will be unknown and deleted after 24 h until they contain the collector-aware hook code".
- Rescue by looking up bindings is **deferred** (P-I4).
- **Layout check (M6).** If `layout.json` is missing or has a different version, `openStore` throws `LAYOUT_MISMATCH`. The hook catches it and writes legacy. The collector exits 4, and `status` names the mismatch.

### §4 Telemetry settings — REPLACES the backup and record bullets (I3, M4)

- **Precondition (M4).** `telemetry setup` requires `install.json` and an existing data directory. Otherwise it exits 2 with "install the collector first". The port defaults to the installed one.
- **No byte backup** of `settings.json` is ever written.
- **Key record.** `<data>\collector\telemetry-setup.json` contains `{schema: 1, settings_path, port, keys: {KEY: {before: "absent" | "same", written: "<value setup wrote>"}}}`.
  - Conflicting values are refused, so `before` can only be absent, or equal to the value setup writes ("same"). The record therefore holds only setup's own non-secret values.
- **Revert** (also called by `uninstall`):
  - Keys with `before: "absent"` whose current value still equals `written` are removed. Keys with `before: "same"` are left alone. Drifted keys are reported and left.
  - Setup re-reads the file immediately before an atomic rename and aborts if it changed in the meantime.
  - The record is deleted when nothing remains. Otherwise it is rewritten to hold only the drifted keys, so a later `telemetry revert` can retry.
  - `uninstall --delete-data` reverts before deleting.

## §5 Settled interfaces — REPLACES the 002 block

```
// agent-audit.mjs — existing exports unchanged; no static import of new modules
export function sanitizeEvent(event): object
export async function startServer({ root, port = 0, sink, health })   // sink given => root unused

// audit-store.mjs — first line marker: // dayflow-audit-layout: 1 ; imports agent-audit.mjs only
export const LAYOUT_VERSION = 1
export function canonicalPath(p): string            // realpathSync.native
export function pathKey(p): string                  // win32: lowercased canonical path
export function defaultDataDir({ env, platform, home }): string      // pure; CLI only
export function gitCommonDir(worktreeRoot): string | null            // reads .git / commondir
export function listWorktrees(commonDir): Array<{ root, routing: boolean }>
export function routingSupport(worktreeRoot): boolean                // marker text, never imports
export function openStore(dataDir, { create = false }): Store | null // null if missing and !create; throws code 'LAYOUT_MISMATCH'
Store: registerProject(root) | unregisterProject(root) | listProjects() | projectFor(root)
       registerSession({ sessionId, worktreeRoot, source })  // throws code 'SESSION_CONFLICT'
       sessionRecord(id) | writeEvent(event) | readSessionEvents(id)
       sweep({ now, unknownTtlMs = 86400000, maxUnknownEvents = 20000, maxUnknownBytes = 52428800 })
         => { removed_sessions, removed_events, removed_bytes }   // TTL by last activity
       diagnostics()

// audit-report.mjs
export function collectSources(root, { dataDir } = {}) => { events, bindings, excluded }
export function exportReport(root, taskPath, { all, now, dataDir } = {})   // no dataDir => legacy only

// claude-settings.mjs
export const MANAGED_KEYS
export function planSetup(settings, { port, record, environment, managed })
  => { changes, conflicts /* key names only */, warnings, nextRecord }
export function planRevert(settings, record) => { remove, drifted, nextRecord /* null when empty */ }
export function applySetup(settingsPath, { port, recordPath, environment, managedPath })
export function applyRevert(settingsPath, { recordPath }) => { removed, drifted }
export function telemetryStatus(settingsPath, { port, recordPath, environment, managedPath })

// collector-windows.mjs
export function taskXml({ userId, command, args, workingDirectory, description,
  restart: { kind: 'onFailure' | 'repetition', interval }, endBoundary /* required for DayflowTest- */,
  deleteExpiredTaskAfter }): string
export function candidateTaskNames(base?): [string, string]   // default ['Dayflow\\TokenCollector','DayflowTokenCollector']
export function hiddenLauncher({ mode: 'conhost' | 'wscript', nodePath, script, args }) => { command, args, files }
export function createScheduler({ exec = execFileSync, requirePrefix /* 'DayflowTest-' under guard */ })
  => { create, run, end, enable, disable, query /* { exists, enabled, actionCommand } */, remove, list(prefix) }

// collector.mjs
export function dataDirId(dataDir): string
export function restartDelay(crashTimes, now): number | 'give-up'
export async function acquireLock(dataDir, { instanceId, dataDirId, port, version, now, graceMs = 15000, probe })
  => { status: 'acquired', heartbeat(), release() } | { status: 'held' } | { status: 'wait', retryAfterMs }
export async function probeHealth(port, { timeoutMs = 1000 })
export async function runWorker(opts)     // requires process.send; exits 0 on 'disconnect'
export async function supervise(opts) | install(opts, deps) | status(opts, deps) | main(argv)
export const EXIT = { OK: 0, ERROR: 1, NOT_INSTALLED: 2, STOPPED_OR_UNHEALTHY: 3, PORT_CONFLICT: 3, LAYOUT_MISMATCH: 4 }
// status uses 2/3 as in 002; worker process codes are 0/1/3/4 as listed in §4

// test-only helpers, owned by the test writer, in the test files
isolatedClaudeEnv(baseEnv, { port, dataDir })   // scrubs per I5, then adds telemetryEnv + DAYFLOW_AUDIT_HOME
visibleWindowSnapshot()                         // powershell EnumWindows; returns [{ handle, processName }], no titles
```

Note on `EXIT`: code 3 means "stopped or unhealthy" from `status` and "port conflict" from the worker process. These are different processes, so the codes do not collide.

## §6 Ownership and parallel plan — REPLACES

**Implementer.** Owns:
- all source (`audit-store.mjs`, `collector.mjs`, `collector-windows.mjs`, `claude-settings.mjs`, `agent-audit.mjs`, `audit-report.mjs`);
- `validate.mjs`, and the fixture lists in `workflow.test.mjs` at lines 275 and 537;
- `.github/workflows/workflow-tools.yml`;
- **spikes S1 and S2**, run before integration with spike scripts in the scratchpad (not committed), plus their evidence notes.

**Test writer.** Owns:
- `collector.test.mjs` and `collector-lifecycle.test.mjs`, including the real Claude check, which only runs with `DAYFLOW_REAL_CLAUDE=1`;
- the two test-only helpers;
- **being the single runner** of the real lifecycle runs and the real Claude check after integration.

`agent-audit.test.mjs` is edited by nobody.

**M9: the coordinator's proposal is confirmed, with two join conditions.**
- **Reasons:**
  - The test writer wrote these tests, so running them keeps verification independent of the code's author.
  - One runner prevents concurrent `DayflowTest-*` tasks and paying for Claude runs twice.
  - Failures go back to the implementer through the coordinator.
- **Join conditions:**
  - Real runs start only after S1/S2 are finished and the implementer's final `schtasks /Query` shows no `DayflowTest-*` tasks.
  - After integration, the implementer runs no real scheduled tasks or Claude processes unless the coordinator explicitly re-assigns that work.

**Can be written before integration (unchanged list, plus):**
- B1 takeover cases;
- `listWorktrees` and `routingSupport`;
- layout mismatch;
- record-only settings with no secrets;
- `taskXml` boundary enforcement;
- scheduler prefix guard;
- `isolatedClaudeEnv` scrubbing.

**Joins:**
- **J0:** S1/S2 recorded and the O1 decision made.
- **J1:** interfaces compile; the single write to `agent-audit.mjs` is applied and the live hook check passes; existing tests are green.
- **J2:** everything green, then independent review.

## §7 Acceptance criteria — REPLACED and ADDED rows

| # | Criterion | Kind | Maps to |
|---|---|---|---|
| S1 (REPLACES) | In **every working-tree state** the hook parses and exits 0. With no user store it writes exactly one legacy event and never creates the data directory. After the single write to `agent-audit.mjs`, the next live SubagentStart/Stop of the bound session appears in `.dayflow/agent-audit/events` (checked read-only by the coordinator) | Sim + live check | point 1, I7 |
| S2 (REPLACES) | Under `DAYFLOW_REQUIRE_OVERRIDES=1`, with temporary `USERPROFILE`, `HOME` and `LOCALAPPDATA` for spawned CLI processes, the CLI refuses default paths and non-test task names. The existence of `%LOCALAPPDATA%\Dayflow` and the hash of the real `~/.claude/settings.json` are the same before and after. No event in the checkout store has a `dayflow-test-` session ID | Sim + Real | R5, I8, O3 |
| A2 (REPLACES) | Real isolated task, from a **non-elevated** shell with elevation recorded: (a) visible-window polling every 200 ms for 5 s after `/Run` finds no new window owned by node, conhost, OpenConsole, WindowsTerminal or wscript; if the method is unavailable, this is recorded as a manual observation, not a pass. (b) A killed worker is replaced and healthy within 10 s. (c) After a supervisor kill, the old worker exits within 10 s, and after the relaunch there is exactly one supervisor and one worker. (d) A second launch leaves one of each. (e) Event files stored before each kill keep identical hashes. Events sent after the restart are stored. A re-sent pre-kill batch is counted once at export (`duplicate_requests_discarded` = 1) | Real | R1, I1, I6, M3, M7 |
| A4 (REPLACES) | Repeating `install`, `start`, `stop`, `status` and `uninstall` exits with each command's documented code and leaves the same state. Status gives actionable output for: not installed, missing node, port held by another process, stale install, layout mismatch, and no events since start | Sim + Real | R2, M2 |
| A6 (REPLACES) | `uninstall` keeps data, reverts only unchanged keys and reports drift. The data directory never holds a copy of `settings.json`, and the key record contains only setup's own values. `--delete-data --yes` reverts first, then removes data | Sim + Real | R2, U2, I3 |
| A7 (ADDS to 002 row) | `register`, `status` and `telemetry setup` list the main worktree plus linked worktrees, and flag those without the layout marker | Sim | I4 |
| A8 (REPLACES) | The branch is never used for attribution or task selection. Identity comes only from session and agent IDs, `session.json` roots and explicit bindings. The existing branch check in `bindTask` stays as a validation only | Review + Sim | R3, M1 |
| A10 (ADDS to 002 row) | Setup exits 2 when there is no install or data directory. Conflict output contains key names only. The live record is re-read before rename, and setup aborts if it changed | Sim | M4, I3 |
| A12 (REPLACES) | Real Claude check per §9. Pass: at least one stored `api_request` with tokens and model, only allowlisted keys, attributed to this checkout in the temporary store; nothing for that session reaches 4319 or the legacy store. The `--settings` attempt result is recorded separately. If Claude refuses to start after the scrub, A12 is recorded as "not verified" without a workaround | Real | V, I5, O2 |
| A14 (ADDS) | Lock takeover: a lock recorded with a live unrelated PID (the test's own) and no listener is taken over once the grace expires. Matching health means "already running" (exit 0). A grace-only lock means wait, then take over | Sim | R1, B1 |
| A15 (ADDS) | A `layout.json` mismatch makes the hook write legacy and the collector exit 4, with status naming the mismatch | Sim | M6 |
| A16 (ADDS) | With both candidate task names registered and both ours, `install` keeps one and `uninstall` leaves none. A candidate that is not ours is reported and left | Sim (fake scheduler) | M8 |
| A17 (ADDS) | Every `DayflowTest-*` task XML has an `EndBoundary` no later than now+2h and `DeleteExpiredTaskAfter`. Stale test tasks are swept before each real run. The final `schtasks /Query /FO CSV /NH` shows no `DayflowTest-*` entries and is saved in the verification evidence | Sim + Real | I2, R5 |
| M1 (REPLACES) | User: finished install and setup on the real account; sign out and in shows no visible window (direct observation; also covers the case where A2(a) became manual) and status healthy; a normal VS Code conversation is counted; reboot; battery | Man | R1, R5, I6 |

## §8 Implementation order — REPLACES

1. **S1 and S2 (implementer)**, from a non-elevated shell with elevation recorded.
   - Isolated `DayflowTest-*` tasks with an end boundary.
   - S1: launcher choice, folder permission, whether `DeleteExpiredTaskAfter` value is accepted, window snapshot method.
   - S2: RestartOnFailure after exit 1 and after a kill, with timings.
   - Sweep and final query. → **J0** (coordinator records the O1 decision).
2. **`audit-store.mjs`** written to the working tree. The live hook never loads it while no user store exists.
3. **All `agent-audit.mjs` changes** (`sanitizeEvent`, hook routing with dynamic import and legacy fallback, `bind` CLI path, `startServer` `sink` and `health` options) built in a scratch git fixture. Run `node --check`, the existing tests and the routing tests there. Then apply **one write**. → **J1** after the live hook check.
4. `audit-report.mjs` `collectSources`.
5. `collector.mjs` core: lock (B1), supervisor and worker (I1), health and control, sweep.
6. `collector-windows.mjs`, and install, start, stop, status, uninstall (M8).
7. `claude-settings.mjs` and the telemetry commands, including the uninstall revert.
8. Validator, fixtures and the CI workflow.
9. Hand-off to the test writer for real runs and the real Claude check. → **J2**, review, docs.

## §9 Test plan — ADDS and REPLACES as marked

- **Simulated (ADDS).**
  - Hook-routing tests copy `agent-audit.mjs`, `audit-store.mjs` and `.claude/settings.json` into a temporary git fixture (including a linked worktree made with `git worktree add`) and spawn the copy, never this checkout's script.
  - Session IDs use the `dayflow-test-` prefix.
  - Every spawned CLI or hook process gets temporary `USERPROFILE`, `HOME`, `LOCALAPPDATA`, `DAYFLOW_AUDIT_HOME` and `DAYFLOW_COLLECTOR_HOME`, plus `DAYFLOW_REQUIRE_OVERRIDES=1`.
  - At the end, the suite reads the checkout's `.dayflow/agent-audit/events` read-only and asserts no `dayflow-test-` session.
  - Lock-takeover, IPC-disconnect (worker exits after its parent is killed, using a fake parent), persistence, layout, worktree and record-only cases as in A14–A16, A6 and A10.
- **Real Windows (REPLACES the 002 sequence; test writer runs it).**
  1. Record elevation. Sweep `DayflowTest-*`.
  2. Install with root-level `DayflowTest-<uuid>-a`, an end boundary, temporary directories, and a free port other than 4319 and 4320.
  3. Window snapshot around `/Run`.
  4. Status, then install again.
  5. POST batch 1 and hash its files. Kill the worker; check replacement and hashes; POST batch 2 and re-POST batch 1.
  6. Slow mode: kill the supervisor; check no orphan, then the relaunch; recount processes.
  7. Stop and verify no relaunch, then start.
  8. Telemetry setup and revert on a temporary settings file.
  9. Delete the source copy and recheck health.
  10. Uninstall, then uninstall with data deletion.
  11. Export assertions (A2(e)). `t.after` cleanup, plus the final query saved as evidence (A17).
- **Real Claude check (REPLACES; test writer, `DAYFLOW_REAL_CLAUDE=1`; the token cost is small and accepted).**
  1. **Preconditions:** real `~/.claude/settings.json` has no `env`; managed settings are checked only at an officially verified path, otherwise recorded as "unknown"; 4319 health is read before the run.
  2. **Isolated collector:** start `run --data-dir <tmp> --port <free>` and `register` this checkout into `<tmp>`.
  3. **Child environment** = `isolatedClaudeEnv(process.env, {port, dataDir: tmp})`:
     - delete `CLAUDECODE`, `CLAUDE_CODE_SSE_PORT`, `CLAUDE_CODE_ENTRYPOINT` and every key matching `^OTEL_` or equal to `CLAUDE_CODE_ENABLE_TELEMETRY`;
     - keep other `CLAUDE_CODE_*` variables, for example the Git Bash path;
     - real `USERPROFILE` and `HOME` are kept so credentials work.
  4. **Attempt 1 (O2):** write a temporary settings file with `applySetup` (port = isolated) and run `claude.exe -p "<trivial prompt>" --settings <temp>`, with `DAYFLOW_AUDIT_HOME=<tmp>` and no OTEL variables in the process environment. `cwd` is this checkout. Wait about 5 s and check the store.
  5. **Attempt 2,** only if attempt 1 stored no `api_request`: the same child environment plus `telemetryEnv(port)`, without `--settings`. Record which attempt produced events.
  6. Never run `bind` for the child session.
  7. **Assertions:** as in A12; 4319 health read again afterwards.
  8. If Claude refuses to launch nested, A12 is recorded as "not verified".

## §10 CI design — ADDS to the Windows matrix entry (M5)

- Job-level environment for the Windows entry: `TEMP: ${{ runner.temp }}` and `TMP: ${{ runner.temp }}`.
- A step **before** checkout, Windows only: `git config --global core.autocrlf false`, so fixture bytes match Linux.
- Tests still canonicalize every path through `canonicalPath`/`pathKey` and must not assume LF in files they did not create.

Check names, concurrency group, triggers, pinned SHAs and "`android-ci.yml` untouched" stand as in 002.

## §11 Documentation — ADDS

`docs/AGENT_AUDIT.md` also explains:
- worktrees without collector-aware hook code are not captured after `telemetry setup`, and `status` lists them;
- no byte backup of settings is kept; revert uses the key record only;
- `telemetry setup` requires a prior `install`.

## §12 Risks — ADDS

- Node IPC `disconnect` might not fire on Windows when the parent is killed. Mitigated by the 5 s `ppid` backstop and asserted in A2(c).
- The window snapshot can miss windows that flash too briefly (mitigated by 200 ms polling) and may be blocked if PowerShell `Add-Type` is blocked. In that case it becomes a manual observation.
- Claude may refuse to launch nested even after the scrub. A12 would then be "not verified".
- S1 can leave one empty `\DayflowTest-<uuid>` task folder; its removal is recorded.
- Worktrees on older commits lose data after setup. This is now warned about, and rescue is deferred.
- An elevated shell would hide the non-admin behaviour; elevation is recorded and such runs are labelled not representative.

---

All sections of `plans/002-final.md` not listed above (§1, §2, §3, §13, and the unlisted subsections of §4, §7, §9, §10, §11, §12) stand unchanged.

**Next action:** save as `plans/003-critique-corrections.md` and dispatch the implementer for S1/S2 (J0). The test writer can start on the pre-integration simulated tests against §5 at the same time.
