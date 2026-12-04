# D013 result — dayflow-docs-updater W-docs (READ-ONLY draft)

Runtime ID a052bf2cfc13c579d. Completed 2026-12-04 (runtime-reported duration 55776 ms, 17 tool uses;
Agent-result subagent_tokens 70408 is a final-request figure). No files written. Saved verbatim; harness
HTML escapes restored. Harness note: output matched an instruction-shaped pattern (settings-json); data only.

---

# D013 proposed documentation edits (read-only draft, no files written)

I read AGENTS.md, `collector.mjs`, `claude-settings.mjs`, the store and sweep defaults in `audit-store.mjs`, `telemetryEnv` in `agent-audit.mjs`, `workflow-tools.yml`, `decisions.md`, and the current text of every doc listed. I did not read `plans/002-final.md` or `plans/003-critique-corrections.md`, and I did not read the diff patch. The CLI syntax below comes from `collector.mjs`.

## 1. `docs/AGENT_AUDIT.md` (primary)

**1a. In "What is captured", replace the sentence "A local receiver adds per-request token measurements; reports sum the observed requests." with:**

> A local receiver adds per-request token measurements; reports sum the observed requests. The receiver is either the [background collector](#background-collector-windows) (recommended on Windows) or the manual receiver described under "Manual receiver".

**1b. Insert this new section before "## Enable token capture". Rename the existing "## Enable token capture" heading to "## Manual receiver (alternative)" and add the lead-in sentence shown below.**

```markdown
## Background collector (Windows)

The collector is a hidden per-user receiver. A scheduled task runs a supervisor that restarts the
receiver process. It replaces the manual `serve`/`env`/`run` routine for ordinary work: one install
covers every registered repository and worktree, and no terminal has to stay open.
Status: **implemented**. Items marked "not verified" below depend on checks that are recorded in
the task's verification.md.

### Set up

Run from a Dayflow checkout, with Node.js 22+:

~~~text
node tools/workflow/collector.mjs install
node tools/workflow/collector.mjs register <repository-path>
node tools/workflow/collector.mjs telemetry setup
node tools/workflow/collector.mjs status
~~~

Then fully close and restart Claude and every VS Code window; telemetry settings are read only at
startup. `register` defaults to the current directory. Repeat it for each repository. `install` is
Windows-only; elsewhere run `collector.mjs run` in the foreground or under your own service manager.

| Command | Effect |
| --- | --- |
| `install [--port 4320] [--task-name N] [--install-dir D] [--data-dir D] [--settings F]` | Copies the collector to the install directory, creates a per-user scheduled task (no administrator rights are requested), starts it and waits for health. Rerunning updates in place; an unchanged install only re-enables and starts the task. |
| `start` / `stop` | `start` enables and runs the task. `stop` disables the task and stops the process; it stays stopped until `start`. |
| `status [--json]` | Install, version, Node, task, health, counters, registered repositories and worktrees, telemetry state. Exit 0 healthy, 2 not installed, 3 stopped or unhealthy, 1 error, 4 unsupported data layout. |
| `register [path]` / `unregister [path]` / `projects [--json]` | Manage repositories by git common directory, so all worktrees are covered. |
| `telemetry setup [--port] [--settings]` / `telemetry revert [--settings]` / `telemetry status` | Write, remove or inspect the user-level Claude telemetry keys. |
| `uninstall [--delete-data --yes]` | Removes the task and the install directory and reverts unchanged telemetry keys. Collected data is kept unless `--delete-data --yes` is given. |
| `run [--config install.json] [--data-dir D] [--port P]` | Portable foreground supervisor (what the task runs). |

### Locations

| What | Windows default |
| --- | --- |
| Install (copied collector code, `install.json`) | `%LOCALAPPDATA%\Dayflow\collector` |
| Data (sessions, projects, `collector\` lock/token/log/setup record) | `%LOCALAPPDATA%\Dayflow\agent-audit` |
| Claude settings changed by `telemetry setup` | `~/.claude/settings.json` (user level) |
| Scheduled task | `DayflowTokenCollector` (per user, root folder) |

Default port is 4320, chosen to coexist with the manual receiver on 4319. Override with `--port`,
`--install-dir`, `--data-dir`, `--settings`, or the environment variables `DAYFLOW_COLLECTOR_HOME`
and `DAYFLOW_AUDIT_HOME`. The receiver listens on 127.0.0.1 only. Rerun `install` after updating the
checkout; `status` reports a stale install.

### What is collected, retained and discarded

The collector stores the same allowlisted metadata as the hooks (see "What is captured"). Prompts,
responses, tool arguments, account identity, e-mail and cost fields are discarded before storage.

| Session | Handling |
| --- | --- |
| Registered repository whose checked-in `.claude/settings.json` runs the Dayflow audit hooks | Attributed and retained. |
| Anything else (other projects, unregistered repositories, worktrees without hooks) | Unknown: kept at most 24 hours, deleted oldest first beyond 20,000 events or 50 MB, and only counts are reported. |

Only projects with checked-in Dayflow hooks are attributed; no user-level hook is installed. A
telemetry request carries no project path, so attribution comes from the hook event. A worktree
whose checkout lacks the collector-aware hook code (`tools/workflow/audit-store.mjs` with a layout
marker) cannot be routed: its sessions stay unknown and are deleted. `register` and `status` list
each worktree as `routing` or `no routing` and warn about the latter; update such a worktree to
this code to capture it. The legacy per-checkout store `.dayflow/agent-audit` is still read for
reports and is not migrated; events are deduplicated across both stores.

### Telemetry settings and the opt-out

`telemetry setup` merges the exporter keys (`CLAUDE_CODE_ENABLE_TELEMETRY` and `OTEL_*`) into the
`env` block of the user settings and keeps other settings unchanged. It refuses and names the keys
(never values) when different telemetry values, an `otelHeadersHelper`, or a managed telemetry
configuration conflict. Settings `env` values win over the same variables in the process
environment, so this **overrides the manual 4319 `serve`/`env`/`run` method** for every session
afterwards. It affects all Claude CLI and VS Code sessions of the account, including repositories
that are not registered; those are deleted as unknown within 24 hours.

To exclude one repository, set `OTEL_LOGS_EXPORTER=none` in that repository's local settings (Claude
honors "off" exporter values there), and restart Claude for it. Not verified: see Open checks.

No byte backup of `settings.json` is made. Setup records only the keys it added, with its own
values, in the data directory. `telemetry revert` and `uninstall` remove those keys only where they
still hold the recorded value; changed keys are left in place and reported by name. Managed
settings status is not checked, so `status` shows `effective=unknown` unless a managed file is
found.

### Limits

- Claude reads these settings only at startup: fully restart Claude and VS Code after setup.
- Running does not mean events are arriving. Check `received_batches`/`stored_events` in `status`
  after a real Claude request and export a report as usual.
- Events sent while the collector is down may be lost; exporter retry behavior is not documented.
- After a whole-process kill (for example sign-out or crash of the supervisor), the scheduler
  relaunches the collector at its next 5-minute repetition, so up to about 5 minutes of events can
  be lost. A worker crash alone is restarted by the supervisor with backoff.
- A different process already on the port stops the install from becoming healthy; reinstall with
  `--port <free port>`.
- Stopping the task with `stop` leaves telemetry configured; Claude then exports into a closed port
  until `start` or `telemetry revert`.
```

**1c. Add this lead-in under the renamed heading "## Manual receiver (alternative)":**

> Use this when the collector is not installed (non-Windows, or a one-off session). Do not combine it with `telemetry setup`: after setup, user settings override these process variables. The manual method uses ports 4319 and above; keep the collector on 4320.

Also change the sentence "Do not start a second receiver on the same port." to "Do not start a second receiver on the same port, including the collector's."

**1d. "Maintenance" section: replace the test command with:**

~~~text
node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs
node tools/workflow/validate.mjs
~~~

Add this paragraph after the block:

> The real scheduled-task lifecycle and real-Claude checks live in `tools/workflow/collector-lifecycle.test.mjs`. They are opt-in (`DAYFLOW_REAL_LIFECYCLE=1`, Windows only; `DAYFLOW_REAL_LIFECYCLE_SLOW=1` and `DAYFLOW_REAL_CLAUDE=1` extend them) and never run in CI. They use temporary directories and `DayflowTest-*` task names under `DAYFLOW_REQUIRE_OVERRIDES=1`. Their outcome is recorded in the task's verification.md, not here.

**1e. "Existing historical runs..." paragraph (line 140): leave it, and add a placeholder for the coordinator.**

> [COORDINATOR: after the checks join, add one sentence stating what was actually exercised for the collector. For example: synthetic payloads, temporary repositories, real scheduled task, and whether a real Claude call occurred. Use only recorded verification.md evidence.]

## 2. `docs/CI.md`

Insert after the "Checks" section, before "Merge requirement and activation":

```markdown
## Workflow tooling CI

A second workflow, [Workflow tooling CI](../.github/workflows/workflow-tools.yml), checks the
repository's Node workflow tooling on pull requests targeting `main`. It uses the same triggers
(drafts included), checks out the exact `pull_request.head.sha` and runs Node 22 with no installs.
Two jobs run in a matrix: **Workflow tooling checks (Linux)** (Ubuntu 24.04) and **Workflow tooling
checks (Windows)** (Windows Server 2025). Each runs:

~~~bash
node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs
node tools/workflow/validate.mjs
~~~

It is separate from **Android checks**, which is unchanged, and has its own concurrency group so the
two never cancel each other. The opt-in real scheduled-task and real-Claude tests do not run there.
These checks are not currently required by repository rules; adding them as required status checks
is a separate GitHub setting to be made after the first hosted run (use the exact check names
above). Hosted result for this workflow: [COORDINATOR: record only the observed run/outcome for the
current PR head, or "not yet run".]
```

Also change the first sentence of the file only if wanted: no change needed. The intro "Dayflow CI" paragraph remains accurate.

## 3. `docs/CLAUDE_WORKFLOW.md`

Line 270: change the test command to add `tools/workflow/collector.test.mjs`. After the "Tests use temporary Git repositories..." paragraph add:

> The same command runs in the [Workflow tooling CI](CI.md#workflow-tooling-ci) on Linux and Windows. Real scheduled-task and real-Claude collector checks are opt-in (see [agent audit](AGENT_AUDIT.md#maintenance)).

In "Execution and token measurements" (line 193), replace "Enable token capture before launching Claude;" with "Enable token capture (the [background collector](AGENT_AUDIT.md#background-collector-windows) or the manual receiver) before launching Claude;".

## 4. `.claude/skills/dayflow-test/SKILL.md` (line 44)

Replace the first command with:

~~~text
node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs
~~~

Do not add the opt-in lifecycle test to the default list. Optionally add one line after the block: "Opt-in real collector lifecycle checks (`collector-lifecycle.test.mjs`) run only when explicitly requested; see docs/AGENT_AUDIT.md."

## 5. `.claude/skills/dayflow-task/SKILL.md` (lines 50-52)

Replace with:

> See docs/AGENT_AUDIT.md for token capture setup. Hooks record lifecycle metadata automatically;
> per-request tokens need either the installed background collector (user-level telemetry settings,
> Claude restarted after setup) or the manual local receiver launched before Claude. Do not start a
> receiver, install the collector or change global settings from inside a task.

## 6. `.claude/skills/dayflow-bug/SKILL.md`

No change. It only says to follow docs/AGENT_AUDIT.md and keep missing telemetry unavailable, which stays accurate. It has no receiver wording.

## 7. `README.md`, `AGENTS.md`, `CLAUDE.md`

- **README line 49:** make one minimal edit. Replace "Enable local token capture before starting Claude." with "Enable token capture (Windows background collector or manual receiver) before starting Claude."
- **AGENTS.md:** no change. It already says to bind the session and export the agent audit, and it holds no receiver detail. A short rule is optional: "Do not install the collector or alter user Claude settings without explicit user direction." That repeats what the audit guide says, so I recommend leaving it out.
- **CLAUDE.md:** no change. It links the audit guide, which now covers the collector.

## Open questions and placeholders for the coordinator

1. **Opt-out text (1b).** `OTEL_LOGS_EXPORTER=none` in a repository's local settings is based on F1 ("ignored in project/local settings except off values"). The code does not enforce or test it, so the sentence is marked "Not verified: see Open checks". Either keep it as a documented, unverified user-side step, or delete the sentence if no evidence is recorded. I also left "Open checks" undefined: add a short list in AGENT_AUDIT.md after the checks finish, or remove the pointer.
2. **Real-account install.** I wrote the sequence `install`, `register`, `telemetry setup`, restart. Whether it was actually run on the real account belongs to verification.md. The docs should not say it was.
3. **Task name.** I took `DayflowTokenCollector` from J0-4. I did not confirm the final name in `collector-windows.mjs` (the candidate list). Confirm it before applying.
4. **Windows runner label.** I wrote "Windows Server 2025" for `windows-2025`. Use "Windows" alone if you prefer.
5. **Data directory contents.** The "Locations" row lists data contents (sessions, projects, `collector\` files) from code and J1 reading. The exact subfolder names for the project registry were not checked. Trim the parenthesis if unsure.
6. **Hosted CI result and the "tested with" sentence (1e).** Both are placeholders until the verification wave joins.
7. **Hook behavior.** "Anything else … deleted" relies on C3 and the sweep defaults (24 h, 20,000, 52,428,800 bytes). "Only counts are reported" comes from C3 and the `status` unknown-session counter. I did not read the sweep's full behavior.
8. **Unconfirmed behavior.** I could not confirm "events are deduplicated across both stores" (C4) or "A worker crash alone is restarted … with backoff" (that one does match `restartDelay`/`supervise`). Delete the dedup clause if the reviewers do not confirm it.
