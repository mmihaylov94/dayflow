# Verification

Environment for all runs: Windows 11 Home 10.0.26300, Node v26.13.1, Git Bash (MINGW64), repository
root `C:\Users\mmiha\Programming\Dayflow`, branch bug/2026-12-04-coordinator-attribution, base
b31ce8519bc6e9a21c75641e4427ecdd04cb8ab3. No Android checks: the change touches only Node workflow
tooling and its docs (dayflow-test: "Claude helpers → Node workflow tests and tooling validator").

## RED reproduction (unfixed production code) — D003, confirmed by D004

| Item | Value |
| --- | --- |
| Command | `node --test tools/workflow/agent-audit.test.mjs` (also with `DAYFLOW_REQUIRE_OVERRIDES=1`) |
| Content | audit-report.mjs d934080d8a1a1cbcad3fee422b5783605731bcd6 (unfixed); agent-audit.test.mjs 59fb9452b0b323b38e22545b0894573f59392b60 |
| Outcome | 34 tests: 30 pass, **4 fail** (L385 minimal sdk, L395 mixed session, L443 isolation, L474 CSV/Markdown/saved) |
| Minimal failure | L388: `+ 'unattributed'  - 'coordinator'` |
| Cause confirmation | D004 mutation runs: rule-only fix 33/1, rule + per-label grouping 34/0, over-broad rule and broken precedence each caught |

This is reproduction evidence, not a delivery check.

## GREEN on the frozen snapshot — D007

Snapshot 2026-12-04T14:53:09Z, fingerprint `ab4d3462632f30c9c6aea2035d9810a17c8af47c3e752baaa3a70f0445769669`
before and after the run (unchanged). audit-report.mjs c6e78a4be57720e240fd6164a1da63faf54cdf73;
agent-audit.test.mjs 06fedc5187ea06930aa70120d01fbec059edd18f (RED block byte-identical to 59fb9452
lines 1–503 and tail; L504–L569 added guards — coordinator check against the investigator's
preserved copy).

| Command | Exit | Result |
| --- | --- | --- |
| `node --test tools/workflow/agent-audit.test.mjs` | 0 | 38/38 pass, incl. all six original RED tests and four new guards |
| `node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs` | 0 | 205/205 pass |
| `node tools/workflow/validate.mjs` | 0 | "Workflow definitions and required files are valid." |

## Live attribution evidence (real request from this VS Code task)

Read-only scratch script `attribution-evidence.mjs` (scratchpad, not committed) classifies a frozen
set of 97 event IDs of this task's bound session e8bfb1b4-70c1-4396-9c57-7ae86b818355 from the
collector store (localhost:4320 capture) with (a) the unfixed b31ce85 `tools/workflow` extracted by
`git archive` and (b) the fixed checkout. No task export, store or settings write.

| Measure | Before (b31ce85) | After (fix) |
| --- | --- | --- |
| api_request_count | 85 | 85 |
| total_tokens | 7,048,428 | 7,048,428 |
| input / output / cache_read / cache_creation | 82,069 / 94,009 / 6,410,263 / 462,087 | identical |
| field coverage (each field) | 85 | 85 |
| coordinator / agent / other rows | 0 / 4 / 3 | 1 / 4 / 2 |
| `unattributed \| sdk` | 28 requests, 2,932,834 tokens | — |
| `coordinator \| sdk` | — | 28 requests, 2,932,834 tokens |
| `unattributed \| generate_session_title` (Haiku) | 2 requests, 5,375 | unchanged |
| `unattributed \| prompt_suggestion` (Opus, same model/effort as coordinator) | 1 request, 108,336 | unchanged |
| agent rows | 4 rows, 54 requests, 4,001,883 | unchanged |
| CSV scope of sdk row / Markdown coordinator lines | unattributed / 0 | coordinator / 1 |

Only scopes move; observed counts, totals and field coverage are unchanged.

## Limitations

- `repl_main_thread` and its `:outputStyle:*` variants are verified by synthetic tests and Claude Code
  source strings only; no real terminal capture exists in the stores.
- Label semantics come from string search of the minified 2.1.334/2.1.336 bundles and the official
  docs' example list; Claude Code may change these internal labels.
- The live comparison covers one session and a frozen subset (97 events); the live stream keeps growing.
- Historical committed snapshots (e.g. 2026-12-04-background-token-collector) were not refreshed
  (DEC-3); they still show `unattributed | sdk` until a supported per-task re-export.

## GREEN on final content before the review-repair prose delta — D012

Final freeze 2026-12-04T14:59:49Z, fingerprint `c674f19a9d2dc1851833c63e80e902e94d7634afd0033291bd7b32871458ea1a`
before and after (unchanged); code/test hashes c6e78a4b / 06fedc51 unchanged.

| Command | Exit | Result |
| --- | --- | --- |
| `node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs` | 0 | 205/205 pass |
| `node tools/workflow/validate.mjs` | 0 | valid |

## Reviewed prose-only delta after D012 (D014, repair round 1)

2026-12-04T15:02:38Z. Only docs/AGENT_AUDIT.md changed (three wording fixes from reviews/002-code-gate.md,
DEC-6). Code and test hashes re-read: audit-report.mjs c6e78a4be57720e240fd6164a1da63faf54cdf73,
agent-audit.test.mjs 06fedc5187ea06930aa70120d01fbec059edd18f (unchanged). New fingerprint
`8c9aa34fdb5cd8cad63bd52b2a1af0159a33b7a0369b444bd2ed8ac148210773`. Coordinator ran
`node tools/workflow/validate.mjs` → exit 0, valid. The 205/205 behavior evidence is retained for this
delta: no workflow test reads AGENT_AUDIT.md content (reviewer: workflow.test.mjs:273-279, :538-544
replace it with a placeholder; validate.mjs:79-86 checks existence only). CI reruns the suite on the PR head.

## Fresh task report with the fix (in-session, provisional)

2026-12-04T15:03:00Z: `node tools/workflow/audit-report.mjs docs/tasks/2026-12-04-coordinator-attribution`
→ exit 0, report 0c5e8dc8-8174-4c68-be56-3c57ae67eef3 (metrics/). 189 observed requests, all four
token fields present on every request, 18,826,444 tokens; no duplicate/conflicting/identity-less requests.

| Row | Requests | Tokens |
| --- | ---: | ---: |
| `coordinator \| sdk` (this VS Code session's main thread, Opus high) | 70 | 10,811,645 |
| `unattributed \| prompt_suggestion` (Opus high) | 3 | 519,976 |
| `unattributed \| generate_session_title` (Haiku) | 2 | 5,375 |
| six dispatched agents (investigator, test writer, implementer, reviewer, docs updater, docs research) | 114 | 7,489,448 |

Three further agent IDs (aa313c7a…, aaa90d2c…, abfd93c5…) have lifecycle events only and no request
telemetry; they are not dispatches recorded in agents/execution.md and were not investigated
(pre-existing reporting behavior, unrelated to this fix). 3 unbound event records excluded. This
export is provisional: later delivery/CI work in this session is not included.

## Historical reports

Not refreshed (DEC-3). The committed 2026-12-04-background-token-collector snapshot still shows
244 `unattributed | sdk` requests. A supported per-task re-export with the fixed code would move them
to `coordinator | sdk`; for that task it would also add requests its session logged after the
snapshot (697 → 725 observed by the investigator), so it is left to an explicit user decision.
`--saved` comparisons keep each snapshot's exported scopes.

## Closure re-export (supersedes the committed metrics files of 62e9a68)

2026-12-04T15:09Z: re-export for the audit closure commit → report a25efba7-5c64-48e8-8163-acd7975e9c4b,
200 observed requests, 21,493,163 tokens (all fields present). `coordinator | sdk` 80 requests /
13,229,434; `unattributed | prompt_suggestion` 4 / 768,906; `unattributed | generate_session_title`
2 / 5,375. The growth over report 0c5e8dc8 is delivery/CI work in this session. Still provisional;
later requests from this live session are not included.
