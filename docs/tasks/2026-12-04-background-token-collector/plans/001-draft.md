# Plan 001 — draft

Author: dayflow-planner W-planner (runtime ae86d80ba29f637ab), dispatch D001. Saved by the coordinator
2026-12-04 verbatim from the agent report. Transport note: the harness HTML-escaped `<`, `>` and `&` in
the returned text; they are restored here as plain characters. Status: DRAFT, not approved.

---

# D001 draft plan: persistent background token collector (Windows first)

This is a draft. No files were written and no commands were run. V1_SPEC does not apply because this is development tooling, not the Android app. The acceptance criteria below map to the request items in `docs/tasks/2026-12-04-background-token-collector/prompts/001.md` (R1–R6, plus V for its verification list).

## 1. Goal and exclusions

**Goal.** Build one collector that runs per Windows account under Task Scheduler. It starts hidden at sign-in, restarts after failure and refuses duplicate instances. It is installed to a stable location outside the checkout and accepts loopback OTLP from all Claude sessions. It keeps only sessions from registered projects and attributes them by actual session and agent IDs. Raw data goes in a user-level directory, and the existing exports keep working. A separate command sets up and reverts the user-level telemetry settings.

**Explicitly excluded:**
- Any app change, the separate workflow repo, PostgreSQL, a dashboard, or permission-profile changes.
- Linux service installation. The core stays portable for that later task.
- Changing the real `~/.claude/settings.json` or permanent startup registration during development.
- Stopping or reusing the live receiver on port 4319.

## 2. Current behaviour

- **Hooks and storage:** `tools/workflow/agent-audit.mjs`.
  - Every store path comes from `ROOT`, which is derived from `import.meta.url` (lines 11–12). An installed copy outside the checkout would therefore write to the wrong place, so the store has to become an explicit parameter.
  - `writeEvent` writes one file per event, `events/<uuid>.json`, using an allowlisted schema v1 (173–190).
  - `bindTask` makes an immutable binding by hard link and checks the branch only at bind time (200–228).
  - `startServer` checks Origin, media type and body size, and only writes to `ROOT` (245–294).
  - `serve` defaults to port 4319 (325). `run` sets environment variables for a child process only (335–362).
  - The hook writes to the current checkout's `.dayflow/agent-audit` and never fails the session (309–315).
- **Reports:** `tools/workflow/audit-report.mjs`.
  - `aggregate` attributes only explicitly bound sessions, drops duplicate `event_id`s, and drops duplicate requests by request or client ID per session and agent (51–66, 144–227).
  - `exportReport` handles snapshot history and refuses to replace a snapshot when earlier `source_event_ids` are missing (367–448).
  - `--all` and `--saved` write to `.dayflow/agent-audit/reports` (418–448, 560–585).
- **Hook configuration:** `.claude/settings.json` runs the checkout's `agent-audit.mjs hook`. `tools/workflow/validate.mjs:59-78` requires those hooks exactly. Lines 79–83 list required files, which are mirrored in `tools/workflow/workflow.test.mjs:275,537`.
- **CI:** `.github/workflows/android-ci.yml` has a single job, `Android checks`. It has no Node or tooling job.
- **What is missing today:** per-checkout storage, a separate receiver per worktree, and the manual VS Code launch procedure (`docs/AGENT_AUDIT.md:50-75`). `.dayflow/` is gitignored.

## 3. Architecture

### Modules

All modules use only Node 22+ built-ins.

| File | Role |
|---|---|
| `tools/workflow/audit-store.mjs` (new, portable) | User-level data directory, project registry, session registry, event writes and reads per session, retention sweep, diagnostics, and link-safe directory helpers |
| `tools/workflow/collector.mjs` (new, portable) | CLI, supervisor and worker, instance lock, health and control endpoints, install/start/stop/status/uninstall orchestration through a platform adapter |
| `tools/workflow/collector-windows.mjs` (new) | Pure Task Scheduler XML builder and a `schtasks.exe` wrapper. The wrapper calls `execFileSync` without a shell and accepts an injectable exec for tests |
| `tools/workflow/claude-settings.mjs` (new) | Pure functions to plan, apply, revert and detect conflicts in telemetry settings, plus file I/O on a path that can be injected |
| `agent-audit.mjs` (modified) | Changes listed in section 4 |
| `audit-report.mjs` (modified) | Reads both stores. Report formats are unchanged |

### Install and data locations

- **Install:** `%LOCALAPPDATA%\Dayflow\collector\`.
  - `app\` holds copies of the runtime modules.
  - `install.json` records version (a constant plus a hash of the copied files), source commit and dirty flag, absolute `node.exe` path (version 22 or later is checked), port, data directory, task name, and install time.
  - Tests override this with `--install-dir` or `DAYFLOW_COLLECTOR_HOME`.
- **Data:** `%LOCALAPPDATA%\Dayflow\agent-audit\`.
  - On Linux later: `$XDG_DATA_HOME/dayflow/agent-audit`. Tests override with `--data-dir` or `DAYFLOW_AUDIT_HOME`.
  - `projects\<id>.json`: repository root, git common directory, registration time.
  - `sessions\<sha256(session)>\session.json`: immutable `{session_id, project_id, root, source: hook|bind, first_seen_at}`.
  - `sessions\<digest>\events\<event_id>.json`: the unchanged v1 event schema, so the allowlist does not change.
  - `collector\`: lock, `state.json` (counters, last start and exit reason, last event time; no payloads), a bounded rotating log, and settings backups.

### Process model

1. The scheduled task starts `collector.mjs run --config <install.json>` through a hidden launcher.
2. That process is a **supervisor**. It spawns a **worker** with `windowsHide` and restarts it with backoff from 1 s to 60 s.
3. If the worker crashes more than 5 times in 5 minutes, the supervisor exits non-zero.
4. A port conflict with a foreign process counts as fatal and uses a long backoff.
5. On a requested stop, the worker exits 0 and the supervisor exits.

### Scheduled task (XML, written as UTF-16LE with BOM, `schtasks /Create /F /XML`)

- Logon trigger for the current user, plus a repetition trigger every 5 minutes. Combined with the `IgnoreNew` instance policy, the repetition relaunches a supervisor that died without starting a duplicate.
- `InteractiveToken` (no stored password), `MultipleInstancesPolicy=IgnoreNew`, `ExecutionTimeLimit=PT0S`.
- `DisallowStartIfOnBatteries=false` and `StopIfGoingOnBatteries=false`, so it keeps running on a laptop.
- No idle stop, `StartWhenAvailable`, and `RestartOnFailure` (PT1M) as a further layer.
- **Hidden launcher, chosen by a real isolated spike:** first `conhost.exe --headless`, which is built in but undocumented; otherwise a `wscript.exe //B` JScript launcher using `Run(...,0,true)`. S4U is ruled out unless a non-elevated registration works.
- **Task name:** `Dayflow\TokenCollector`, or a root-level name if non-admin users cannot create the folder. Tests use `DayflowTest-<uuid>`.

### Single instance and port conflicts

- An exclusive lock file `{pid, instance_id, version, port, started_at}` per data directory. A stale lock means the PID is dead, or a health probe does not return the matching `instance_id`.
- Only one process can bind the port. On `EADDRINUSE` the collector probes `/health`:
  - The same service with the same data directory: exit 0 ("already running").
  - Anything else: record "port held by another process" and have `status` suggest `install --port N`.
- Default port: a dedicated one, proposed **4320** and overridable. This avoids 4318 (the standard OTLP port) and 4319 (the manual receiver and `serve` default).

### Registration and session association

- `register [path]` records a repository by its git common directory. The directory is resolved by reading `.git` and `commondir` files, without spawning git.
- The hook in a checkout (unchanged command) behaves differently depending on registration:
  - **Data directory exists and repository registered:** publish `session.json` (immutable; a different root for the same session is a conflict that is recorded and never assigned) and write hook events to the user store **only**.
  - **Otherwise:** keep today's behaviour and write to the checkout store only.
  - The hook **never creates** the user data directory.
- `bindTask` keeps its checkout binding and branch check. It also publishes `session.json` if missing, which covers a failed hook. If the session is registered to a different root, binding fails.
- Telemetry carries no project path (to be confirmed by D002). Project attribution therefore comes only from hooks or `bind`, never from the branch or from timing.

### Events before binding and unknown sessions

- The collector writes every `api_request` to `sessions\<digest>\events`. No move or promotion step is needed.
- A session without `session.json` is **unknown**. If a hook or `bind` registers it later, it is attributed automatically. Task attribution still needs an explicit bind and happens at export time, as it does now.
- The sweep runs every 60 s and at startup. It deletes unknown sessions older than **24 h**, and deletes the oldest first once unknown data exceeds **20,000 events or 50 MB**. Only counts are recorded.
- Registered but unbound sessions are kept.

### Old and new storage, without double counting

- Each hook event goes to exactly one store.
- Export reads checkout events plus user-store events for the sessions bound in that checkout. Those sessions must be registered to this checkout's root; otherwise they are excluded with a coverage note.
- `aggregate` already drops duplicate `event_id`s and duplicate request or client IDs, so the combined input is safe.
- Legacy data is not migrated. The JSON, CSV and Markdown formats, snapshots and refusal logic stay unchanged.

### Telemetry setup, revert and conflict detection

- `telemetry setup [--port]` merges the `telemetryEnv(port)` keys into `env`.
  - Unrelated keys and key order are preserved, and the file is written atomically.
  - The original bytes are backed up, along with a per-key record of the previous value or "absent".
  - It refuses invalid JSON.
  - It refuses if a managed key, or `OTEL_EXPORTER_OTLP_ENDPOINT` / `OTEL_EXPORTER_OTLP_PROTOCOL`, already holds a different value.
  - It reports read-only conflicts: managed settings, user or process environment variables, and a port that differs from the installed one.
  - It prints which sessions are collected, and that Claude and VS Code must be restarted.
- `telemetry revert` restores only keys whose value still matches what setup wrote. It reports any key that has since changed and leaves it alone, and removes an `env` object it created.
- `telemetry status` reports the configured state.

### CLI and output

`node tools/workflow/collector.mjs` supports:

| Command | Behaviour |
|---|---|
| `install [--port] [--task-name] [--install-dir] [--data-dir]` | Stage, stop the old instance, swap with rollback, create or update the task, start, wait for health. Repeating it with the same version is a no-op that makes sure the task is registered and running |
| `start` | Enable the task and run it |
| `stop` | Graceful loopback stop using a token from the data directory, then disable the task (see Q4), with `/End` as a fallback |
| `status [--json]` | See below |
| `uninstall [--delete-data --yes]` | Removes the task and install directory. Data is kept unless deletion is explicitly requested |
| `register` / `unregister` / `projects` | Manage registered repositories |
| `telemetry setup` / `revert` / `status` | As described above |
| `run` | Portable foreground supervisor |

`status` reports:
- Installed version versus the checkout, and whether `node.exe` exists and its version.
- Whether the task exists and is enabled.
- Process health: version, `instance_id`, port, data directory.
- Counters: last event time, unknown, dropped and conflicting sessions.
- Telemetry configuration and conflicts.
- An explicit line saying "running ≠ events arriving".
- Distinct exit codes for "not installed" and "unhealthy".

## 4. File-level changes (one implementer recommended)

- **New source:** `audit-store.mjs`, `collector.mjs`, `collector-windows.mjs`, `claude-settings.mjs`.
- **`agent-audit.mjs`:**
  - `startServer({ root, port, sink })`. Leaving out `sink` keeps today's checkout write path.
  - `/health` gains an optional `version` and `instance_id`.
  - Store routing in the hook.
  - `bindTask` publishes `session.json`.
  - The existing signatures stay, so the current tests keep passing.
- **`audit-report.mjs`:** `exportReport(root, taskPath, { dataDir })` merges the two sources.
- **`validate.mjs`:** add the new required files. **`workflow.test.mjs`:** update the fixtures at lines 275 and 537 to match. The `.claude/settings.json` hooks stay unchanged.
- **New tests:** `tools/workflow/collector.test.mjs` (simulated) and `tools/workflow/collector-lifecycle.test.mjs` (real; runs only when `DAYFLOW_REAL_LIFECYCLE=1` on win32). `agent-audit.test.mjs` gets tests for combined stores.
- **New CI:** `.github/workflows/workflow-tools.yml`, described in section 5. `android-ci.yml` is not touched.
- **Docs** (docs-updater):
  - `docs/AGENT_AUDIT.md`: install and usage, locations, what is collected, legacy behaviour, manual checks.
  - `docs/CI.md`: the new workflow.
  - Test commands in `docs/CLAUDE_WORKFLOW.md:270` and `.claude/skills/dayflow-test/SKILL.md:44`.
  - Receiver wording in `.claude/skills/dayflow-task/SKILL.md:50-52`, and the corresponding line in `dayflow-bug`.
  - README links.

**Order:**
1. Spike: hidden launcher and task folder, using an isolated task and cleaning up afterwards.
2. `audit-store`.
3. `agent-audit` hook, bind and sink.
4. `audit-report` merge.
5. Collector core: lock, supervisor, health, sweep.
6. Windows adapter and install lifecycle.
7. `claude-settings`.
8. Validator and CI.
9. Docs.

**Parallel work:** after step 2 settles the interfaces, a test-writer can write the simulated tests in parallel. They would own the new test files and the additions to `agent-audit.test.mjs`. The implementer owns all source. The two join before the review gate.

**Settled interfaces for that split:**
- `openStore(dataDir, { create })` returning `{ registerProject, projectFor, registerSession, writeEvent, readSessionEvents, sweep({ now, unknownTtlMs, maxUnknownEvents, maxUnknownBytes }), diagnostics }`
- `taskXml(options)`
- `createScheduler({ exec })`
- `planTelemetry(settings, port, environment)` and `revertTelemetry(settings, backup)`

## 5. Testable acceptance criteria, tests and CI

### Acceptance criteria

| # | Criterion | Maps to |
|---|---|---|
| AC1 | The generated task XML has a logon trigger and a repetition trigger, `IgnoreNew`, PT0S time limit, battery settings off, restart-on-failure, the current user and `InteractiveToken`. Paths with spaces or `&` are escaped | R1 |
| AC2 | A real isolated task starts hidden. After the worker is killed, a new worker answers health within 10 s. After the supervisor is killed, the task relaunches it within 6 minutes. Starting a second instance leaves exactly one process | R1 |
| AC3 | Each command can be repeated safely (exit 0 and the same state). `status` reports version and health and gives actionable failures for a missing task, a missing node, a port conflict or a stale install | R2 |
| AC4 | `uninstall` keeps data. `--delete-data --yes` removes it | R2 |
| AC5 | The installed copy runs after the checkout files are changed or deleted | R2 |
| AC6 | Concurrent sessions from two registered worktrees and one unregistered project are attributed per session root. Telemetry that arrives before SessionStart is attributed once the hook arrives. A conflicting root is never assigned. Unknown sessions are deleted after the TTL or cap, with counts recorded | R3 |
| AC7 | No path derives identity from the branch or from timing | R3 |
| AC8 | Exports from combined legacy and user stores are identical to an export from a single store containing the same events. The same request ID across stores counts once. Existing snapshots refresh, or refuse, exactly as they do today. All existing `agent-audit.test.mjs` tests pass unchanged | R4 |
| AC9 | Telemetry setup keeps unrelated keys and order, is idempotent, refuses on conflicts, and reverts only unchanged keys. Tests prove the real `~/.claude/settings.json` hash is unchanged | R5 |
| AC10 | The stored event schema equals the v1 allowlist. Missing fields stay null and are never counted as zero. A healthy collector with no events reports "no events received" | R6 |
| AC11 | The hook never creates the user data directory | R6 |

### Simulated tests (`collector.test.mjs`, temporary directories, ephemeral ports, fake exec and clock)

- XML builder; argument arrays for the `schtasks` wrapper, with no shell.
- Stale and live lock handling; a foreign server or our own instance holding the port.
- Supervisor backoff and crash-loop exit using a fake worker.
- Out-of-order and duplicate OTLP; racing hook processes.
- Sweep caps.
- Combined-store export and snapshot compatibility.
- Install staging, swap, rollback and idempotency with a fake scheduler.
- Settings merge, conflicts, revert and drift.

### Real Windows tests (`collector-lifecycle.test.mjs`, opt-in)

- Isolated resources: task `DayflowTest-<uuid>`, temporary install and data directories, an ephemeral port that is never 4319 or 4320, and a temporary settings path.
- Sequence: install → status → install again → synthetic OTLP POST stored → kill worker → kill supervisor → stop → start → uninstall → uninstall with data deletion.
- `t.after` always deletes `DayflowTest-*` tasks and kills recorded PIDs.

### Optional real Claude check

Run `claude.exe -p` in this checkout with process-level OTLP environment variables pointing at the isolated port and `DAYFLOW_AUDIT_HOME` pointing at a temporary store with the repository registered there. Real user settings stay untouched. This depends on A2 below.

### Manual device checks for the user (record as untested until done)

- Run the finished `install` and `telemetry setup` on the real account.
- Sign out and back in: no visible window, and `status` is healthy.
- Open VS Code normally, start a new conversation, and confirm the session is registered and requests are counted.
- Reboot, and run on battery.

### CI

New workflow "Workflow tooling CI" with a stable job "Workflow tooling checks":
- Same `pull_request` triggers and types as `android-ci.yml`, no path filters, `contents: read`.
- Matrix: `ubuntu-24.04` and `windows-2025`.
- Pinned checkout (same SHA as `android-ci.yml`), pinned `setup-node` on Node 22. The implementer must verify the real `setup-node` SHA rather than guess one.
- Runs `node --test` over the workflow, audit and collector tests, then `validate.mjs`.
- The real lifecycle test is not run in CI unless it proves stable locally.
- `Android checks` and the merge rules are unchanged, and the new job is not made required.

## 6. Risks and rollback

**Risks:**
- The hidden launcher may not work: `conhost --headless` is undocumented, and WSH can be disabled by policy.
- Non-admin users may not be able to create a task folder.
- Task Scheduler's restart-on-failure does not fire on a non-zero exit, which is why the supervisor and repetition trigger exist.
- The recorded `node.exe` path breaks after a Node upgrade or nvm switch. `status` will flag it; reinstalling fixes it.
- Settings pointing at a stopped collector (depends on A5).
- Claude writing `settings.json` at the same moment as setup.
- Many small event files over time.
- PID reuse; this is mitigated by the `instance_id` check.
- Antivirus may flag a hidden `node` process.
- Hosted Windows runners can be flaky.
- Node 22 versus 26 API drift; CI on Node 22 catches it.

**Rollback:** `telemetry revert`, `uninstall` (keeps data) and `unregister`, which brings back legacy checkout capture. Reverting the PR is safe: old export code refuses to overwrite a snapshot whose events now live only in the user store.

## 7. Material questions (recommendation in bold)

**Q1. Registration granularity.**
- (a) **Per repository through the git common directory; all worktrees are captured automatically.**
- (b) Each worktree registered explicitly. New worktrees are silently not captured until registered.

**Q2. Which projects can be associated.**
- (a) **Only projects whose checked-in `.claude/settings.json` has the Dayflow audit hooks. `register` warns otherwise.**
- (b) Also install a user-level SessionStart hook, so any registered project works. This changes real user hooks beyond telemetry settings and makes the change wider.

**Q3. Uninstall and telemetry settings.**
- (a) **Uninstall also reverts the telemetry keys it wrote if they are unchanged, and lists what it changed.**
- (b) Leave the settings alone and warn. Claude then keeps exporting to a dead port until `revert` is run.

**Q4. What `stop` means.**
- (a) **Stopped until `start`: the task is disabled, so it does not autostart at sign-in.**
- (b) Stopped only for the current sign-in session. Note that the 5-minute repetition trigger would restart it unless it is disabled.

Proposed defaults to record, not treat as approved: port 4320; unknown-session TTL of 24 h with caps of 20,000 events or 50 MB; registered sessions kept indefinitely; legacy data read but not migrated; `--all` stays scoped to the checkout.

## 8. Assumptions that depend on D002

- **A1.** User-settings `env` OTEL values are honoured by both the CLI and the VS Code extension after a restart.
- **A2.** Precedence between settings `env` and process environment. This affects the `run` wrapper, conflict detection and the optional real Claude check.
- **A3.** The Windows managed-settings path, and whether managed settings override exporters.
- **A4.** `api_request` carries `session.id`, `request_id` / `client_request_id`, `agent_id`, `parent_agent_id`, `query_source`, `effort` and token attributes. If a cwd or workspace attribute exists, association could avoid relying on hooks.
- **A5.** What the exporter does when the endpoint is down (retry, buffer or drop), and whether users see errors.
- **A6.** SessionStart and the other hooks fire in VS Code extension sessions, including a resume with the same `session_id`.
- **A7.** `OTEL_LOGS_EXPORT_INTERVAL` and the content-suppression flags are honoured when set through settings `env`.

**Single next action:** save this draft, combine it with D002's findings, then ask the user Q1–Q4 in one batch before resuming W-planner to finalize.
