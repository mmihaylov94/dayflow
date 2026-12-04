# Diagnosis

## 2026-12-04T14:43Z — investigation (D001, D002)

Status: **root cause CONFIRMED** by the investigator (agents/001-investigator-result.md); RED regression pending.

### Symptom (reproduced)
A read-only script calling the unmodified `collectSources` + `aggregate` on the real stores shows
`coordinator_rows=0` for both bound VS Code tasks. Main-thread requests appear as one
`unattributed | sdk` row with the warning "No agent ID or recognized coordinator source".
This task at that moment: 17 such requests; collector task session 964dc76f: 269. The committed
collector snapshot has 244 `unattributed | sdk` requests (37.4% of its observed tokens) and 0
coordinator rows. Minimal synthetic case: one bound request `{agent_id:null, query_source:'sdk'}`
→ scope `unattributed`.

### Root cause
`tools/workflow/audit-report.mjs` `aggregate()` (L172 on b31ce85) recognizes the coordinator only
by the exact label `repl_main_thread`. The VS Code extension runs Claude Code in stream-json SDK
mode, where main-loop requests are labelled `query_source="sdk"`. They fall through to the
`unattributed` branch (L174). Pinned by the existing test (`agent-audit.test.mjs` ~L366) and
`docs/AGENT_AUDIT.md` ~L260.

Rejected hypotheses:
- Normalization drops the label — rejected: `normalizeOtlp` and the `sanitizeEvent` allowlist keep
  `query_source`, `agent_id`, `parent_agent_id`; identifiers may contain `:`.
- Session binding/registration misroutes events — rejected: the events are in the bound session;
  only the scope is wrong.

Secondary instance of the same exact match (source evidence only, never captured): the terminal
emits `repl_main_thread:outputStyle:<style>` / `repl_main_thread:outputStyle:custom` when an output
style is configured; these also fall through to unattributed today.

### Source semantics (evidence for the identification criterion)
- Official docs (D002): `query_source` is "Subsystem that issued the request, such as
  `repl_main_thread`, `compact`, or a subagent name"; the list is non-exhaustive and `sdk` is not
  documented. `agent_id` is "Absent on main-session ... events" (v2.1.310+). `app.entrypoint` (the
  only documented surface marker) is opt-in and not captured by our normalization.
- Installed Claude Code 2.1.334 (CLI) and 2.1.336 (VS Code bundled binary), string search of the
  shipped bundles (D001): Claude Code's own classifier is
  `startsWith("repl_main_thread") || === "sdk"` → "main"; `agent:*`/`hook_agent` → subagent; else
  auxiliary. The literal `querySource:"sdk"` is used only for the two main-loop query submissions
  (plus two parameter computations that send no request). Title generation, prompt suggestions,
  held turns, hooks, web-fetch, cache warm, away summary etc. have their own labels.
- The extension launches `claude.exe --output-format stream-json --input-format stream-json` with
  `CLAUDE_CODE_ENTRYPOINT=claude-vscode`.

### Captured evidence (aggregated metadata only)
Across 906 captured events: no `repl_main_thread`; no `sdk` request with `agent_id`; no
`parent_agent_id`; every request has a `request_id`. `prompt_suggestion` shares the coordinator's
model and effort (Opus, high), so model cannot distinguish them — only `query_source` can.

### Impact on saved data
`savedRow`/`aggregateSaved` never reclassify saved rows, so committed snapshots keep their original
scopes until a supported per-task refresh. Staying within the existing scope set
{agent, coordinator, compaction, unattributed} keeps old and new snapshots mutually readable. The
committed collector snapshot could be refreshed (all its source event IDs are available) but its
session continued after the snapshot, so a refresh would change totals for non-attribution reasons
and rewrite a merged historical record. Risk: a group's `query_source` is taken from its first event
in file order, so mixing labels in one coordinator row would make the label (and saved identity)
nondeterministic.

### Automation
No obstacle: unit tests in `tools/workflow/agent-audit.test.mjs` can reproduce with synthetic,
prompt-free events.

## 2026-12-04T14:48Z — RED regression (D003)

Command: `node --test tools/workflow/agent-audit.test.mjs` (also with `DAYFLOW_REQUIRE_OVERRIDES=1`).
Environment: Windows 11 10.0.26300, Node v26.13.1, Git Bash. HEAD b31ce8519bc6e9a21c75641e4427ecdd04cb8ab3.
Content: `tools/workflow/agent-audit.test.mjs` 59fb9452b0b323b38e22545b0894573f59392b60 (new tests
L381–L503); `tools/workflow/audit-report.mjs` d934080d8a1a1cbcad3fee422b5783605731bcd6 (unfixed).
Outcome: 34 tests, 30 pass, **4 fail** (minimal sdk case L385, mixed session L395, isolation L443,
CSV/Markdown/saved consistency L474); guards L460 (dedup) and L489 (saved row not reclassified) pass.
Minimal failing assertion (L387): `+ 'unattributed'  - 'coordinator'`.
Investigator confirmation pending (D004).

## 2026-12-04T14:55Z — RED confirmation (D004)

Investigator reran (34/30/4) and CONFIRMED that all four failures stem from the exact-match rule:
minimal failure at L388 (`agents.length` at L387 passes). Mutation runs on scratch copies: rule-only
fix → 33/1 (only the per-label DEC-2 assertion fails); rule + per-label grouping → 34/0; over-broad
rule fails the existing L374 test; broken agent precedence fails L420. Gaps recorded for guard tests.
Diagnosis complete; fix plan: plans/001-fix.md.
