# Decisions

2026-12-03: User clarification excludes credits and dollars; only tokens measured. Current audit contains briefs/reports and configured profiles but lacks structured runtime usage/timing.

## Accepted plan critique
P1, P2, P3 in reviews/001-plan.md accepted. Attribution never guessed; missing identifiers retain uncertainty; exports keep explicit cutoff/coverage and receiver drains after child exit.

## Sources and scope
Official Claude hooks expose agent IDs, runtime model and wall duration. Hook effort is event-context effort, so a parent's Agent-result hook must not be used as the child's effort. SubagentStop provides child's event-time effort. Per-request OpenTelemetry supplies actual request effort and tokens. Agent-result usage/totalTokens is final-request context only and is discarded for accounting.
Sources checked 2026-12-03:
- https://code.claude.com/docs/en/hooks#common-input-fields
- https://code.claude.com/docs/en/hooks#agent
- https://code.claude.com/docs/en/monitoring-usage#api-request-event
- https://code.claude.com/docs/en/skills (CLAUDE_SESSION_ID substitution)

No raw transcript parsing, external service, financial data, global settings modification or mobile dependency. Hooks are observation-only and fail open with a warning. A separate local receiver is necessary for cumulative token capture because Claude ignores exporter settings in project/local settings.

## Execution provenance
This change is developed by Codex with independent research, plan critique, implementation, tests and review. No retroactive Claude model/token/timing metrics will be invented for these Codex agents. Runtime capture applies to future instrumented Claude sessions.

## Test/review corrections
- T1 ACCEPTED: POSIX path containment fixed before delivery; Windows tests alone do not prove Linux execution.
- T2 ACCEPTED: duration values may be fractional; report duration sums now preserve them while token counts remain integers.
- C1 ACCEPTED: exporter must retain earlier session evidence from another machine and refuse unsafe overlapping replacement. Focused regression tests requested.
- C2 ACCEPTED: binding now uses the same lowercase/hyphen task-ID validation as export and the launcher.
- Cross-machine analysis uses explicit --saved over committed snapshots, distinct from --all local raw capture. No silent mixing.
## Final correction outcomes
C1 and C2 independently rechecked and resolved. Source-event identities preserve earlier session coverage; unsafe overlapping refresh refuses before writing. Snapshot identity is opaque and assigned once, avoiding self-referential content hashes. Independent audit suite has 28 passing tests; final combined verification is recorded separately.