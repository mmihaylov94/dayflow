# Agent execution and token audit

The audit answers which agents ran, their configured and observed models/effort, how long they took,
and how many tokens were observed. It collects no dollar or credit amounts.

## What is captured

Repository hooks automatically record session/agent lifecycle and Agent-result metadata in ignored
`.dayflow/agent-audit/`. A local receiver adds per-request token measurements; reports sum the observed requests. Nothing is
sent to an external analytics service by these helpers. Only allowlisted metadata is saved; prompts,
responses, tool arguments, transcript contents, account identity and financial fields are discarded.

| Measurement | Source and meaning |
| --- | --- |
| Agent identity and role | Claude session/agent IDs and lifecycle hooks |
| Configured model/effort | Agent definition, distinct from an explicit invocation override |
| Observed model | Agent result and API request events; model changes remain visible |
| Observed effort | API request effort; SubagentStop records the setting at stop time separately |
| Duration | Hook intervals and reported run duration; API time is a separate measurement |
| Tokens | Input, output, cache-read and cache-write from each observed API request |
| Capture coverage | Missing fields, unknown attribution, missing stops and uncertain duplicates |

Claude's Agent result `usage` and `totalTokens` describe the **final request**, not the whole agent run.
The audit never treats those values as cumulative usage. Tokens are observed request totals, not a
claim that every possible request was captured. A missing measurement is unavailable, not zero.
Totals include input, output, cache-read and cache-write tokens. A grand total is only reported when
all four fields are present for every observed request; otherwise known fields remain partial subtotals.
The report's `stopped` state means a stop/result was observed. It does not mean the task passed review,
acceptance checks, or complete telemetry capture.

## Enable token capture

The helpers require Node.js 22+ and use its built-in modules; no package installation is needed.
Lifecycle hooks work without a receiver. Per-request token capture needs telemetry enabled **before Claude
starts**. Claude ignores exporter settings in project/local settings, so this repository does not put
them there or silently change your user settings.

For terminal work, wrap the normal launcher:

~~~text
node tools/workflow/agent-audit.mjs run -- node tools/workflow/start-task.mjs category-picker --prompt-file .dayflow/task.md
~~~

This starts a receiver on an available loopback port, passes its settings to the child, waits briefly
for buffered events when the child exits, and stops the receiver. It also works with a native
`claude` executable (`claude.exe` on Windows) for an interactive/resumed session.
The wrapper does not run through a shell; Windows `.cmd`/`.bat` launchers need a separate native
executable or the extension setup below.

For the **VS Code extension on Windows**, finish active work and close all VS Code windows first.
From the chosen repository/worktree, keep this running in one terminal:

~~~text
node tools/workflow/agent-audit.mjs serve --port 4319
~~~

In another PowerShell terminal in the same checkout:

~~~powershell
$dayflowAuditEnv = node tools/workflow/agent-audit.mjs env --port 4319 | ConvertFrom-Json
$dayflowAuditEnv.PSObject.Properties | ForEach-Object {
    [Environment]::SetEnvironmentVariable($_.Name, [string]$_.Value, 'Process')
}
code --new-window .
~~~

Start a fresh Claude conversation in that window. An already-running VS Code process can retain its
old environment even when another window opens; close it fully before launching this way.
These settings apply to the current terminal and processes launched from it; they do not persist in
user/global settings. Keep the receiver open throughout the session and allow buffered events to arrive
before stopping it.
For Linux, the same native-process wrapper can launch `code --new-window --wait .` after closing
existing VS Code processes. Alternatively use `env` output to configure the launching shell.
Do not start a second receiver on the same port. Different concurrent worktrees need distinct receivers
and ports, with each editor launched from its matching checkout.

Managed settings can override exporters. Hooks or telemetry can also be disabled by the runtime.
Do not assume capture succeeded because configuration exists: after the first real agent completes,
export its report and verify that request counts and observed model/effort are present. Missing tokens
mean capture needs checking; they do not mean the agent used no tokens.

## Associate a session with a task

The feature and bug skills bind their actual `${CLAUDE_SESSION_ID}` to the task before delegation:

~~~text
node tools/workflow/agent-audit.mjs bind docs/tasks/YYYY-MM-DD-task --session ACTUAL_SESSION_ID
~~~

The binding is immutable and checks the task's branch. A resumed task in a new session gets another
binding to the same task. Never copy a reserved/generated ID or guess the session from the current
branch. A session already assigned to another task requires a fresh conversation.
Unbound events remain local and are not silently assigned to a task.

## Export and analyze

~~~text
node tools/workflow/audit-report.mjs docs/tasks/YYYY-MM-DD-task
node tools/workflow/audit-report.mjs --all
node tools/workflow/audit-report.mjs --saved
~~~

A task export creates `metrics/agents.json`, `metrics/agents.csv` and `metrics/summary.md` beneath its
audit directory. Review and commit these sanitized snapshots with the task. JSON retains detail;
CSV is suitable for a spreadsheet or grouped comparisons; Markdown gives a quick readable summary.

Re-export preserves earlier sessions that have no local observations, with their original source IDs
and cutoffs. With no local observations at all, an existing task snapshot stays unchanged. Refreshing
the same session requires all previously recorded source event IDs to be available locally; missing
history or legacy provenance causes a refusal before files are overwritten. Export from the original
capture in that case; do not delete the saved snapshot to bypass the check. New sessions can be added
without reconstructing absent earlier raw events. JSON records session provenance; rows retain their
source report ID and cutoff.

`--all` compares raw observations from locally captured, explicitly bound sessions. `--saved` reads
saved per-task snapshots in the current checkout, including committed snapshots pulled from the Linux VM
when this machine has no raw capture. It also reads uncommitted snapshot edits, so review their diff.
Neither comparison command changes the per-task snapshots. Results go under ignored
`.dayflow/agent-audit/reports/`: `--all` writes `agents.json`, `agents.csv` and `summary.md`;
`--saved` writes `saved-agents.json`, `saved-agents.csv` and `saved-summary.md`.
Raw local observations and saved snapshots are not silently mixed in comparison reports.

The same actions are available with `/dayflow-audit <task-dir>`, `/dayflow-audit --all` and
`/dayflow-audit --saved`. Analysis should compare similar tasks/roles and review outcomes alongside
tokens; fewer tokens alone do not establish a better workflow. It does not automatically change models.

Every report records its generation time, source cutoff and coverage. All reports remain marked
provisional because late, dropped or disabled telemetry cannot be ruled out. During a live session,
later requests—including delivery/documentation work—can arrive after export. Once Claude and buffered
telemetry delivery finish, export again for the last observed snapshot; this still cannot certify
lossless capture. Keep matching report IDs together when comparing JSON, CSV and Markdown.
Avoid an endless commit loop: later closure observations can live in the PR/report.

Do not add parallel agent durations together and call that task wall time. Resumed agents retain their
identity and activation history; idle gaps, active intervals and request durations have different meanings.
Requests without an agent ID or recognized coordinator/compaction source stay unattributed. Only
documented request IDs (or client IDs) are deduplicated; requests with neither remain separate
observations with duplicate uncertainty.

Existing historical runs cannot be reconstructed from their prose audits. This implementation was
tested with synthetic payloads, temporary repositories and a real local receiver, not an actual
Claude model call. No measurements are invented for earlier Codex-assisted work.

## Reuse and parallel execution

The [execution protocol](WORKFLOW_EXECUTION.md) adds coordinator-recorded `agents/execution.md` entries
and exact prompt/result files for every initial assignment and resumed message. This records the
logical worker, actual known runtime handle, phase/group, dependencies, ownership, snapshot, requested
profile and result, including replacement reasons. The ledger is not automatically imported into
metrics and is not proof of runtime usage.

Current Claude can resume a worker through `SendMessage` without a new `Agent` call. The existing
Agent/Task result hook does not capture those message bodies or dispatches; the coordinator records
them in the textual audit. Lifecycle/request events still contribute when emitted. Lifecycle counts
are observed `SubagentStart` events, not a guaranteed count of assignments/resumes. Missing start/stop
pairs remain incomplete, and messages never supply invented durations or tokens. Resumed context and
prompt cache reuse are different things; report new input, cache-read/cache-write and output separately.

Use the dispatch ledger to distinguish workers from assignments and planned overlap from actual
execution. Compare elapsed timestamps and review/rework outcomes alongside measured tokens. Do not
sum worker durations into task wall time, infer shared cache between separate agents, or claim savings
without a comparable live run. Full task history remains stored even when only a compact delta is sent.

## Maintenance

~~~text
node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs
node tools/workflow/validate.mjs
~~~

Sources checked 2026-12-03: [hook fields](https://code.claude.com/docs/en/hooks#common-input-fields),
[Agent result semantics](https://code.claude.com/docs/en/hooks#agent),
[request telemetry](https://code.claude.com/docs/en/monitoring-usage#api-request-event) and
[skill session substitution](https://code.claude.com/docs/en/skills).
