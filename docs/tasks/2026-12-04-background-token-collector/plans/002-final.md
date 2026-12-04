# Plan 002 — final

Author: dayflow-planner W-planner (runtime ae86d80ba29f637ab), dispatch D003 (resume of D001).
Saved by the coordinator 2026-12-04 verbatim from the agent report; harness HTML escapes (`<`, `>`, `&`)
restored as plain characters. Revision reason: user answers U1-U3, coordinator choices C1-C4, D002 facts
F1-F4 and coordinator points 1-6. Status: FINAL, pending independent critique.

---

# D003 final plan: persistent background token collector (Windows first)

To be saved as `plans/002-final.md`. Read-only planning: no files were written and no commands were run. V1_SPEC does not apply because this is development tooling, not the Android app. Criteria map to the request items in `prompts/001.md` (R1–R6, V for its verification list) and to decisions U1–U3, C1–C4 and facts F1–F4.

**Blocking questions: none.** One conditional escalation is described in section 12.

## Revision note: changes from `plans/001-draft.md`

1. **Answers applied.**
   - U1: only projects whose checked-in hooks run the Dayflow audit hook are attributed; no user-level hook.
   - U2: uninstall reverts the telemetry keys setup wrote, only where unchanged.
   - U3: `stop` disables the task until `start`.
   - C1–C4 adopted: per-repository registration, port 4320, the unknown-session caps, legacy store read but not migrated.
2. **D002 facts applied.**
   - Once setup has run, user-settings `env` overrides the manual 4319 / `run` / `env` approach (F2). Setup, status and docs say so.
   - The managed-settings location is unknown, so it is checked only at a path verified in official docs; otherwise status reports "unknown".
   - The project comes only from hooks or `bind`; telemetry carries no project (F3).
   - A test now asserts that `user.email`, account IDs and `cost_usd*` are dropped.
   - Status and docs say that collector outages may lose data (F4).
   - Instructions call for a full VS Code restart, because whether Reload Window re-reads OTEL settings is not documented.
3. **Live-session safety (coordinator point 1).**
   - `agent-audit.mjs` never statically imports the new modules. The user-store route is loaded inside the hook's `try` with a dynamic import, and falls back to the legacy write on any failure.
   - Library functions never resolve default paths; only CLI entry points do.
   - A test guard (`DAYFLOW_REQUIRE_OVERRIDES=1`) makes the CLI refuse real default paths, the real task name and the real settings path.
   - The suite asserts that `%LOCALAPPDATA%\Dayflow` is in the same state before and after.
4. **`--all` reads the user store** for sessions bound in this checkout (point 2). `--saved` is unchanged.
5. **Exact CI check names.** The new workflow uses its own concurrency group, because sharing Android's would cancel its runs. `android-ci.yml` is untouched (point 3).
6. **Restart design justified (point 4).** The supervisor stays. The draft's "repetition trigger plus RestartOnFailure" becomes *one* Task Scheduler mechanism, chosen by spike S2. The disable step explains why a stopped collector is never relaunched.
7. **Real Claude check specified** with an explicit environment override (point 5).
8. **Ownership split and shared interfaces specified** (point 6). `agent-audit.test.mjs` stays unedited as compatibility proof; new tests go in new files.
9. **Smaller changes.**
   - `bindTask` keeps its synchronous signature; registering the session moves to the `bind` CLI path.
   - No user-level bindings.
   - Conflict output never prints values, because header settings can be secrets.
   - Retention uses last activity, not first event.

## 1. Goal and exclusions

**Goal:** one collector per Windows account, run hidden by Task Scheduler.
- It starts at sign-in, keeps running independently of VS Code, restarts after failure and never runs twice.
- It is installed outside the checkout.
- It receives loopback OTLP from every Claude session using the user-level telemetry settings.
- It keeps sessions only from registered repositories that have the hooks, and attributes them by actual session and agent IDs.
- Raw measurements go to a user-level data directory. Exports and snapshots are unchanged.
- Telemetry setup is an explicit command and can be reverted.

**Excluded:** app changes; extracting the workflow repo; PostgreSQL; a dashboard; permission profiles; Linux service installation (the core stays portable); user-level hooks (U1); changing real user settings or permanent startup registration during development; stopping or reusing the 4319 receiver.

## 2. Current behaviour (unchanged from the draft and rechecked)

- **`tools/workflow/agent-audit.mjs`:**
  - `ROOT` and the store come from the script location (lines 11–12).
  - Allowlisted v1 `writeEvent` (173–190); synchronous `bindTask` with a branch check (200–228).
  - Loopback `startServer` (245–294).
  - The hook never fails: there is a `try` around normalize and write (309–315). Static imports are only Node built-ins (3–9).
  - `normalizeOtlp` picks specific attributes only, so email, account and cost are already dropped (143–171).
- **`tools/workflow/audit-report.mjs`:**
  - `exportReport` reads `readEvents(root)` and `readBindings(root)` only (429).
  - Duplicate `event_id`s and request/client IDs are dropped (51–66, 156–162).
  - Snapshot history and refusal logic (367–448).
  - `--saved` reads only snapshots (560–585).
- **Validator and CI:**
  - `tools/workflow/validate.mjs:59-83` requires the exact hooks and a list of required files.
  - That list is mirrored in `tools/workflow/workflow.test.mjs:275,537`.
  - `.github/workflows/android-ci.yml` has one job, `Android checks`, with group `dayflow-ci-pr-<n>`.

## 3. Confirmed requirements, choices and facts

| Kind | Items |
|---|---|
| Confirmed (request and user) | R1–R6, V; U1 (attribute only projects with checked-in Dayflow hooks); U2 (uninstall reverts unchanged keys only and reports drift); U3 (`stop` = stop the process and disable the task until `start`) |
| Coordinator and agent choices | C1 per-repository registration through the git common directory, recording the exact worktree root per session; C2 port 4320; C3 unknown sessions kept 24 h, capped at 20,000 events or 50 MB, counts only; C4 legacy store read and not migrated |
| Implementation choices (this plan) | Supervisor and worker process; per-session directories; stop sequence; test guard; version string `1.0.0+<hash12>`; launcher picked by spike S1, restart mechanism by spike S2 |
| Facts (D002) | F1 user `env` OTEL applies to CLI and VS Code, read at startup only; F2 settings `env` overrides process variables in most sessions, managed settings override user settings; F3 no cwd or project attribute in telemetry, hooks carry `cwd` and `CLAUDE_PROJECT_DIR`; F4 exporter retry when the endpoint is down is undocumented |

## 4. Architecture

### Locations

- **Install:** `%LOCALAPPDATA%\Dayflow\collector\`.
  - `app\` holds copies of `agent-audit.mjs`, `audit-store.mjs`, `collector.mjs`, `collector-windows.mjs` and `claude-settings.mjs`.
  - `install.json` records: version, source commit and dirty flag (a dirty tree gives a warning), the absolute `node.exe` path (version 22+ is checked), port, data directory, task name, settings path and install time.
  - The installed copy never calls `ROOT`-based functions.
- **Data:** `%LOCALAPPDATA%\Dayflow\agent-audit\`. On Linux later: `$XDG_DATA_HOME/dayflow/agent-audit`.
  - `projects\<project_id>.json`, where `project_id` is the first 20 hex characters of the sha256 of the case-folded real path of the git common directory.
  - `sessions\<sha256(session)>\session.json`: immutable, published by hard link, `{session_id, project_id, worktree_root, source, first_seen_at}`.
  - `sessions\<digest>\events\<event_id>.json`: the unchanged v1 schema.
  - `collector\`: `instance.lock`, `control.token`, `state.json` (counters only), a rotating log (2 × 1 MB, no payloads) and `settings-backup\`.
- **Overrides:** `--install-dir` / `DAYFLOW_COLLECTOR_HOME`, `--data-dir` / `DAYFLOW_AUDIT_HOME`, `--settings`, `--task-name`.

### Process model and restart justification (point 4)

**Process model.** The task runs `collector.mjs run --config <install.json>` (the **supervisor**). The supervisor spawns a **worker** with `windowsHide`. The worker runs the OTLP sink, the health and control endpoints, and a sweep every 60 s and at startup.

**Failures to cover:**

| Failure | Covered by |
|---|---|
| F-a: the worker crashes (most likely) | Supervisor |
| F-b: the whole process is killed (Task Manager, OOM) | One Task Scheduler mechanism (below) |
| F-c: sign-out and sign-in | Logon trigger |

**Why Task Scheduler alone is not enough.**
- Microsoft describes RestartOnFailure only as restarting "if the task fails". Whether a non-zero exit or a killed process counts as a failure is unverified.
- Its minimum interval is 1 minute. Every crash would lose at least a minute of telemetry, and F4 means that loss is real.
- So the supervisor stays. It is about 40 lines and restarts in seconds.
- Backoff: 1, 2, 4 … up to 60 s. It gives up and exits 1 after more than 5 crashes in 5 minutes.
- A port held by a foreign process exits 3, which is treated as fatal. Another instance with the same data directory exits 0.

**Covering F-b: exactly one mechanism, chosen by real spike S2 on an isolated task.**
- If RestartOnFailure (PT1M) relaunches after the supervisor exits 1 or is killed, use it alone.
- Otherwise use a 5-minute repetition trigger with `IgnoreNew`.
- The draft's "both" is dropped.

**Stop (U3).** Sequence:
1. `schtasks /Change /DISABLE`.
2. `POST /control/stop` with the token from the data directory.
3. The worker and then the supervisor exit 0, without respawning.
4. After 10 s, `schtasks /End` as a fallback.

A disabled task fires no logon or repetition trigger and gets no restart-on-failure, and disabling happens *before* the process ends. A stopped collector therefore stays off across sign-ins until `start` (`/Change /ENABLE` then `/Run`).

### Scheduled task

- XML written as UTF-16LE with BOM and passed to `schtasks /Create /F /XML`.
- Logon trigger for the current `DOMAIN\user`, `InteractiveToken`, `MultipleInstancesPolicy=IgnoreNew`, `ExecutionTimeLimit=PT0S`.
- `DisallowStartIfOnBatteries=false`, `StopIfGoingOnBatteries=false`, no idle stop, `StartWhenAvailable`.
- Plus the S2 mechanism.
- **Hidden launcher (spike S1):** `conhost.exe --headless "<node>" ...` first; otherwise `wscript.exe //B //Nologo launcher.js` with `Run(cmd,0,true)`, which waits so `IgnoreNew` still works.
- **Task name:** `Dayflow\TokenCollector`, or root-level `DayflowTokenCollector` if a non-admin user cannot create the folder (part of S1). Tests use `DayflowTest-<uuid>`.

### Single instance and ports

- A per-data-directory `instance.lock` (`wx`) holding `{pid, instance_id, version, port, started_at}`. A lock is stale only if the PID is dead or the health probe returns a different `instance_id`.
- Binding to `127.0.0.1` provides exclusion. On `EADDRINUSE` the collector probes `/health`: our own service with the same data-directory ID exits 0; anything else is recorded as a conflict, and `status` suggests `install --port N`.
- `/health` returns: `{service, schema_version, collector_version, instance_id, data_dir_id, port, started_at, received_batches, stored_events, rejected_batches, last_event_at, unknown_sessions}`. It never returns session IDs.

### Registration and attribution (U1, C1, F3)

**`register [path]`:**
- Records the repository by its git common directory, read from `.git` and `commondir` files without spawning git.
- Warns if the checked-in `.claude/settings.json` does not contain the Dayflow audit hook.
- Creates the data directory; this is the only command besides `install` that can.

**Hook routing** (the command in `.claude/settings.json` is unchanged; inside the existing `try`):
1. Normalize the event, as today.
2. If the data directory (`DAYFLOW_AUDIT_HOME` or the default) **does not exist**, write legacy, as today.
3. Otherwise dynamically import `audit-store.mjs` and `openStore(dir, {create: false})`. If `projectFor(ROOT)` returns null, write legacy.
4. Otherwise call `registerSession({sessionId, worktreeRoot: ROOT, source: 'hook'})`, which is idempotent, then `store.writeEvent`.
5. On a session-root conflict, or any exception before the user-store write, write legacy instead.

A `written` flag guarantees exactly one destination. `ROOT` is the real path of `${CLAUDE_PROJECT_DIR}`, so the branch is never used.

**Bind** (the `bind` CLI path; the exported `bindTask` is unchanged):
1. If the store exists and the repository is registered, check the session record first. A different root is an error before anything is written.
2. `bindTask`.
3. `registerSession({source: 'bind'})`. This covers a missed hook.

**Collector:** writes every `api_request` to `sessions\<digest>\events`. A session without `session.json` is **unknown**. It is attributed automatically if a hook or bind registers it later, so out-of-order arrival is safe. Task attribution remains an explicit binding applied at export time.

**Sweep (C3):**
- Removes unknown sessions whose *last* event is older than 24 h.
- Then removes the oldest unknown sessions while unknown data exceeds 20,000 events or 50 MB.
- Rechecks that `session.json` is still absent before each delete.
- Records counts only.
- Registered sessions are kept.

### Export (C4, point 2)

`collectSources(root, {dataDir})` returns:
- the checkout bindings;
- legacy checkout events;
- user-store events for each *bound* session whose `session.json.worktree_root` equals this checkout's real path (case-folded on win32).

Sessions bound here but registered to a different root are excluded with a coverage note (`foreign_root_sessions`). Unregistered sessions contribute legacy events only.

Both task export and `--all` use this. `--saved` is unchanged. The `event_id` and request/client-ID deduplication already prevents double counting. Output formats, snapshot provenance and refusal logic are unchanged.

### Telemetry settings (F1, F2, U2)

**`telemetry setup [--port]`:**
- Merges the `telemetryEnv(port)` keys into `env`, keeping unrelated keys and key order.
- Writes atomically after backing up the original bytes and a record `{settings_path, port, keys: {key: {before | absent, written}}}`.
- Refuses on invalid JSON.
- Refuses on conflicts, printing key names only and never values:
  - any existing `CLAUDE_CODE_ENABLE_TELEMETRY` or `OTEL_*` key in user `env` that differs from what setup would write and is not setup's own previous write;
  - a top-level `otelHeadersHelper`;
  - a managed settings file at an officially verified path that sets OTEL keys.
- Warns, without blocking:
  - process or user environment `OTEL_*` variables, which are overridden after setup (F2);
  - managed-settings status "unknown" when no verified path exists;
  - a port different from the installed one;
  - telemetry configured with no registered projects.
- Prints:
  - "All Claude CLI and VS Code sessions started after a full restart under this account export token metadata to 127.0.0.1:<port>."
  - "Sessions from registered repositories with Dayflow hooks are retained (listed); others are deleted within 24 h, counts only."
  - "This overrides the manual 4319 `serve`/`env`/`run` method."
  - "Collector downtime may lose events."
- Running it again is a no-op. Running it with a new port updates only values setup itself wrote.

**`telemetry revert`:** restores the previous value, or removes the key, only where the current value still equals what setup wrote. It reports drifted keys and leaves them. It removes an `env` object setup created.

**`telemetry status`:** reports the configured and effective state with the same conflict checks.

### CLI (`node tools/workflow/collector.mjs ...`)

| Command | Behaviour |
|---|---|
| `install [--port 4320] [--task-name] [--install-dir] [--data-dir]` | Stage to `app.new`; stop the old instance gracefully; swap `app` / `app.old` with rollback; create or update the task; enable it; run it; wait up to 10 s for health with a matching version. The same version again is a no-op that makes sure the task is enabled and running. Prints next steps (`register`, `telemetry setup`, restart) |
| `start` / `stop` | As described above |
| `status [--json]` | Installed versus checkout version, `node.exe` path and version, task existence and enabled state, health, counters, telemetry state and conflicts. Always includes "running ≠ events arriving" and the time since the last event. Exit codes: 0 healthy, 2 not installed, 3 installed but stopped or unhealthy, 1 error |
| `uninstall [--delete-data --yes]` | Disable, stop, delete the task, revert telemetry (U2, reporting drift), remove the install directory. Data is kept unless `--delete-data --yes` is given, which is applied after the revert |
| `register` / `unregister` / `projects` | Manage registered repositories |
| `telemetry setup` / `revert` / `status` | As described above |
| `run` | Portable foreground supervisor |

## 5. Settled interfaces (shared by implementer and test writer)

```
// agent-audit.mjs (existing exports unchanged; no static import of new modules)
export function sanitizeEvent(event): object                  // allowlist extracted from writeEvent
export async function startServer({ root, port = 0, sink, health }) // sink(event) => void; health() => extra fields; no root use when sink given

// audit-store.mjs (imports agent-audit.mjs; never the reverse statically)
export function defaultDataDir({ env, platform, home }): string    // pure, never creates; CLI-only use
export function gitCommonDir(worktreeRoot): string | null
export function openStore(dataDir, { create = false }): Store | null
Store: registerProject(root) | unregisterProject(root) | listProjects() | projectFor(root)
       registerSession({ sessionId, worktreeRoot, source }) // throws err.code === 'SESSION_CONFLICT'
       sessionRecord(id) | writeEvent(event) | readSessionEvents(id)
       sweep({ now, unknownTtlMs, maxUnknownEvents, maxUnknownBytes }) => { removed_sessions, removed_events, removed_bytes }
       diagnostics()

// audit-report.mjs
export function collectSources(root, { dataDir } = {}) => { events, bindings, excluded }
export function exportReport(root, taskPath, { all, now, dataDir } = {})   // no dataDir => legacy-only (current behaviour)

// claude-settings.mjs
export const MANAGED_KEYS
export function planSetup(settings, { port, priorRecord, environment, managed }) => { changes, conflicts, warnings }
export function planRevert(settings, record) => { restore, drifted }
export function applySetup(path, { port, backupDir, environment, managedPath }) / applyRevert(path, { backupDir }) / telemetryStatus(...)

// collector-windows.mjs
export function taskXml({ userId, command, args, workingDirectory, description, restart: { kind: 'onFailure'|'repetition', interval } }): string
export function hiddenLauncher({ mode: 'conhost'|'wscript', nodePath, script, args }) => { command, args, files }
export function createScheduler({ exec = execFileSync }) => { create, run, end, enable, disable, query, remove, list(prefix) }

// collector.mjs
export function restartDelay(crashTimes, now): number | 'give-up'
export function acquireLock(dataDir, info) => { release } | { held }
export async function probeHealth(port, { timeoutMs }), runWorker(opts), supervise(opts), install(opts, deps), status(opts, deps), main(argv)
```

## 6. File ownership and parallel plan (point 6)

**Implementer (one).** Owns all source and configuration:
- `tools/workflow/audit-store.mjs`, `collector.mjs`, `collector-windows.mjs`, `claude-settings.mjs` (new);
- `tools/workflow/agent-audit.mjs` and `audit-report.mjs` (modified);
- `tools/workflow/validate.mjs`: adds the new required files;
- `tools/workflow/workflow.test.mjs`: only the fixture lists at lines 275 and 537;
- `.github/workflows/workflow-tools.yml` (new);
- spike notes in the task record.

**Test writer (parallel).** Owns `tools/workflow/collector.test.mjs` (simulated) and `tools/workflow/collector-lifecycle.test.mjs` (real, opt-in).
- `agent-audit.test.mjs` is edited by **nobody**. Its unchanged pass is the compatibility proof; a failure is a source bug.

**Can be written before integration** (against the section 5 interfaces, temporary directories, fake exec and clock):
- XML builder and launcher arguments; scheduler argument arrays with a fake exec.
- `planSetup` and `planRevert` cases.
- Store: registration, conflicts, racing `registerSession` across processes, sweep TTL and caps, allowlist (email, account and cost dropped).
- `restartDelay`, lock and stale-lock handling, port-conflict probe using a foreign server.
- `collectSources` and export across combined stores, foreign-root exclusion, `--all`.
- Hook routing by spawning the hook with `DAYFLOW_AUDIT_HOME` set to a temporary directory: absent store, unregistered repo, registered repo, conflict, forced import failure.

**After integration:** install, swap, rollback and idempotency with a fake scheduler; CLI end-to-end; the real lifecycle test; the real Claude check.

**Joins:** J1 when the interfaces compile and the existing tests are green; J2 when everything is green before independent review. The docs-updater works after review.

## 7. Acceptance criteria (Real = isolated Windows run; Sim = simulated; Man = user device check)

| # | Criterion | Kind | Maps to |
|---|---|---|---|
| S1 | At every intermediate commit the hook exits 0. With no user store it writes exactly one legacy event, as today. It never creates the data directory | Sim, plus the live session staying unbroken | point 1 |
| S2 | With `DAYFLOW_REQUIRE_OVERRIDES=1` the CLI refuses default install, data and settings paths and the default task name. `%LOCALAPPDATA%\Dayflow` existence and the real `~/.claude/settings.json` hash are the same before and after the whole suite and the real tests | Sim + Real | R5, point 1 |
| A1 | The generated XML matches section 4 (trigger, principal, `IgnoreNew`, PT0S, battery, one restart mechanism) and escapes paths containing spaces or `&` | Sim | R1 |
| A2 | Real isolated task: no visible window; a killed worker is replaced and healthy within 10 s; a killed supervisor is relaunched by the S2 mechanism within its interval plus 60 s; a second launch leaves one supervisor | Real | R1 |
| A3 | `stop` leaves the task disabled and no process. Running the S2 trigger or waiting does not relaunch. `start` re-enables it and it becomes healthy | Real | U3 |
| A4 | Repeating `install`, `start`, `stop`, `status` and `uninstall` exits 0 and leaves the same state. Status gives actionable output for: not installed, missing node, port held by another process, stale install, no events since start | Sim + Real | R2 |
| A5 | The installed copy runs after the source checkout is deleted (temporary checkout) | Real | R2 |
| A6 | `uninstall` keeps data and reverts only unchanged keys, reporting drift. `--delete-data --yes` removes data | Sim + Real | R2, U2 |
| A7 | Two registered worktrees plus one unregistered project running at once: events attributed to each session's exact worktree root. Telemetry before the hook is attributed once the hook arrives. A conflicting root is never assigned. Unknown sessions are removed by TTL and caps, with counts | Sim | R3, C1, C3 |
| A8 | No code path reads the branch or uses timing for identity | Review + Sim | R3 |
| A9 | Combined legacy and user-store export equals a single-store export of the same events. The same request ID across stores counts once. `--all` includes user-store events of bound sessions. `--saved` output is unchanged. Snapshot refresh and refusal behave as before. Existing `agent-audit.test.mjs` passes unedited | Sim | R4, C4 |
| A10 | Setup keeps unrelated keys and order and is idempotent; refuses on conflicts and invalid JSON without printing values; warns about environment overrides and unknown managed settings. Revert restores only unchanged keys | Sim | R5, F2 |
| A11 | Stored events contain only allowlisted keys: no email, account or cost; prompts and responses never stored. Missing fields stay null. A healthy collector with no events reports "no events received" | Sim + Real | R6, F3 |
| A12 | A real `claude.exe -p` session produces at least one stored `api_request` with tokens and model, attributed to this checkout in the temporary store. Nothing reaches 4319 or the legacy store for that session | Real (section 9) | V |
| A13 | Both tooling CI checks and `Android checks` pass on the PR head. `android-ci.yml` is byte-identical to `origin/main` | CI | V, point 3 |
| M1 | User: finished install and setup on the real account; sign out and in shows no window and status healthy; a normal VS Code conversation is counted; reboot; battery | Man | R1, R5 |

## 8. Implementation order

1. **Spikes S1 and S2** with isolated `DayflowTest-*` tasks, temporary directories and an ephemeral port; delete them afterwards. Record the results.
2. **`audit-store.mjs`** complete, plus `sanitizeEvent` extracted in `agent-audit.mjs` (pure refactor; existing tests green).
3. **Hook routing and `bind` CLI** with dynamic import and legacy fallback. Then the `startServer` `sink` and `health` options. → J1; the test writer starts integration tests.
4. **`audit-report.mjs`** `collectSources`, used by task export and `--all`.
5. **`collector.mjs` core:** lock, worker, supervisor, health and control, sweep.
6. **`collector-windows.mjs`** and install, start, stop, status, uninstall.
7. **`claude-settings.mjs`** and the telemetry commands, plus uninstall revert.
8. **Validator, fixtures and CI workflow.**
9. **Real tests and the Claude check.** → J2, review, then docs.

## 9. Test plan

**Simulated** (`collector.test.mjs`, CI on both operating systems): everything listed under "can be written before integration", plus the post-integration fake-scheduler tests. Ports are ephemeral (0). The harness sets `DAYFLOW_REQUIRE_OVERRIDES=1`, plus temporary `DAYFLOW_AUDIT_HOME` and `DAYFLOW_COLLECTOR_HOME`.

**Real Windows** (`collector-lifecycle.test.mjs`, runs only with `DAYFLOW_REAL_LIFECYCLE=1` on win32; the supervisor-kill case also needs `DAYFLOW_REAL_LIFECYCLE_SLOW=1`):
- Isolated resources: task `DayflowTest-<uuid>`; temporary install, data and settings paths; a free port that is never 4319 or 4320.
- Sequence: install → status → install again → synthetic OTLP POST stored → kill worker → (slow) kill supervisor → stop and verify no relaunch → start → telemetry setup and revert on the temporary settings file → delete the source copy and recheck health → uninstall → uninstall with data deletion.
- `t.after` always deletes `DayflowTest-*` tasks and kills recorded PIDs.

**Real Claude check** (point 5; feasible because user settings currently have no `env`, so F2 does not override the process environment):
1. Before starting, confirm `~/.claude/settings.json` still has no `env`. Check managed settings only at a verified path; if unverifiable, record "unknown".
2. Start an isolated collector with `run --data-dir <tmp> --port <free>` under the override guard, and `register` this checkout into `<tmp>`.
3. Spawn `claude.exe -p "<trivial prompt>"` with `cwd` set to this checkout.
   - Environment: `{...process.env, ...telemetryEnv(<free>), DAYFLOW_AUDIT_HOME: <tmp>}`. This explicitly replaces every inherited 4319 OTEL variable.
   - Do **not** run `bind`. The child's new session ID must never be bound to this task.
4. Wait about 5 s after exit, then assert:
   - `<tmp>` has `session.json` with this checkout as root and at least one `api_request` containing token fields, model and allowlisted keys only;
   - the legacy store has no event for that session;
   - `GET 127.0.0.1:4319/health` still answers (read-only).
5. Stop the isolated collector and remove `<tmp>`.

This costs a small number of tokens.

**Commands to run:**
```
node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs
node tools/workflow/validate.mjs
DAYFLOW_REAL_LIFECYCLE=1 [DAYFLOW_REAL_LIFECYCLE_SLOW=1] node --test tools/workflow/collector-lifecycle.test.mjs
git diff --exit-code origin/main -- .github/workflows/android-ci.yml apps/
```
Also: `actionlint` on the new workflow if installed (otherwise record that it was not available), and the 4319 health check before and after.

M1 stays pending for the user. Record sign-in, reboot, battery and VS Code behaviour as untested until the user runs them, and follow the workflow's draft/readiness rules.

## 10. CI design (point 3)

New file `.github/workflows/workflow-tools.yml`, workflow name **Workflow tooling CI**:
- Same `pull_request` trigger, branches and types as Android CI; no path filters; `permissions: contents: read`.
- **Separate** concurrency group `dayflow-tooling-pr-${{ github.event.pull_request.number }}`, with cancel-in-progress.
- One matrix job, `name: Workflow tooling checks (${{ matrix.label }})`, with `include` entries `{label: Linux, os: ubuntu-24.04}` and `{label: Windows, os: windows-2025}`.
  - Exact check names: **`Workflow tooling checks (Linux)`** and **`Workflow tooling checks (Windows)`**.
- Steps:
  - checkout at the same pinned SHA as `android-ci.yml`, with `ref: pull_request.head.sha` and `persist-credentials: false`;
  - `actions/setup-node`, pinned to a SHA the implementer verifies from the official release, with Node 22;
  - the three-file `node --test` command, then `validate.mjs`;
  - `shell: bash`, 15-minute timeout.
- The real lifecycle test is not run in CI (it is slow and needs the interactive scheduler); it stays local and opt-in.

`android-ci.yml` and the `Android checks` name are untouched, and no ruleset change is made. Making the new checks required is a separate user action, documented in `docs/CI.md`.

## 11. Documentation (docs-updater, after review)

- `docs/AGENT_AUDIT.md`:
  - install and usage;
  - locations;
  - what is collected and retained, including per-repository opt-out with `OTEL_LOGS_EXPORTER=none` (D002);
  - that setup overrides the manual 4319 method;
  - that a full VS Code restart is needed;
  - that outages may lose events;
  - legacy behaviour;
  - manual checks.
- `docs/CI.md`: the new workflow and check names.
- Test commands in `docs/CLAUDE_WORKFLOW.md:270` and `.claude/skills/dayflow-test/SKILL.md:44`.
- Receiver wording in the `dayflow-task` skill (lines 50–52) and the `dayflow-bug` equivalent.
- README links.

## 12. Risks and rollback

**Risks:**
- **Hidden launcher fails (S1).** If both launchers fail, either a console window is visible or S4U needs elevation. This is the only possible blocker: escalate to the user with the two options rather than choosing silently.
- Task-folder permissions.
- RestartOnFailure semantics (S2).
- The recorded `node.exe` path breaks after a Node upgrade (status flags it; reinstall).
- Telemetry pointing at a stopped collector loses events (F4; status and docs say so).
- Claude writing `settings.json` at the same time as setup (atomic rename; re-read and compare before writing).
- File count growth for registered sessions (no prune in this task).
- A session resumed after more than 24 h idle can lose earlier unknown events (documented).
- PID reuse (mitigated by `instance_id`).
- Antivirus flagging a hidden node process.
- Node 22 versus 26 drift (CI on 22, local on 26).
- **Live-session regression from hook edits** (mitigated by S1 ordering, the dynamic import and the legacy fallback).

**Rollback:**
- `telemetry revert`; `stop` / `uninstall`, which keeps data and reverts unchanged keys; `unregister`, which brings back legacy checkout capture.
- Reverting the PR is safe. Old export code never sees user-store events and refuses to overwrite snapshots whose `event_id`s it cannot find. No legacy data is moved.

## 13. Remaining questions

None blocking. The only conditional escalation is the hidden-launcher fallback in section 12.

**Next action:** save this as `plans/002-final.md`, then dispatch the independent critique.
