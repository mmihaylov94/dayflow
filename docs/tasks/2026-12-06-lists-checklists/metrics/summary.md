# Agent execution and token snapshot

Generated: 2026-12-06T17:34:29.275Z. Report: 6a3e6d46-9c14-4dee-a091-a6754887e306. **Provisional.**

Observed API requests: 553. Total tokens with all fields present: 101570794.

Observed event span: 11193021 ms. API-request time: 7151329 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-06-lists-checklists / dayflow-implementer | claude-opus-5-5 | high | 1345175 | 76 | 154 | 122140 | 17130740 | 621451 | stopped | agent:custom |
| docs/tasks/2026-12-06-lists-checklists / dayflow-test-writer | claude-sonnet-5-5 | high | unavailable | 100 | 2266 | 193260 | 15399213 | 484387 | stopped | agent:custom |
| docs/tasks/2026-12-06-lists-checklists / dayflow-docs-updater | claude-sonnet-5-5 | medium | 478429 | 28 | 58 | 77189 | 4279788 | 458544 | stopped | agent:custom |
| docs/tasks/2026-12-06-lists-checklists / dayflow-implementer | claude-opus-5-5 | high | 569445 | 32 | 64 | 54151 | 2730700 | 127605 | stopped | agent:custom |
| docs/tasks/2026-12-06-lists-checklists / dayflow-plan-critic | claude-opus-5-5 | xhigh | 233994 | 7 | 14 | 23774 | 229642 | 55484 | stopped | agent:custom |
| docs/tasks/2026-12-06-lists-checklists / dayflow-planner | claude-opus-5-5 | high | 710262 | 22 | 48 | 72506 | 1845495 | 541711 | stopped | unavailable |
| docs/tasks/2026-12-06-lists-checklists / dayflow-code-reviewer | claude-opus-5-5 | xhigh | unavailable | 55 | 114 | 54484 | 10046613 | 630334 | stopped | agent:custom |
| docs/tasks/2026-12-06-lists-checklists / compaction | claude-opus-5-5 | high | unavailable | 1 | 2111 | 10680 | 350325 | 202 | request_observations | compact |
| docs/tasks/2026-12-06-lists-checklists / coordinator | claude-opus-5-5 | high | unavailable | 223 | 488 | 222263 | 43406547 | 576021 | request_observations | sdk |
| docs/tasks/2026-12-06-lists-checklists / unattributed | claude-haiku-5-5 | medium | unavailable | 2 | 4811 | 48 | 0 | 0 | request_observations | generate_session_title |
| docs/tasks/2026-12-06-lists-checklists / unattributed | claude-opus-5-5 | high | unavailable | 7 | 3542 | 63 | 1811197 | 567 | request_observations | prompt_suggestion |

## Unidentified lifecycle observations

10 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-06-lists-checklists | 97b480d1-9961-4880-9c0b-9049329f41a4 | a5050c9b7f0930d56 | 2026-12-06T16:54:14.434Z | unavailable |
| docs/tasks/2026-12-06-lists-checklists | 97b480d1-9961-4880-9c0b-9049329f41a4 | a5546d3c29fad8328 | 2026-12-06T16:54:56.851Z | unavailable |
| docs/tasks/2026-12-06-lists-checklists | 97b480d1-9961-4880-9c0b-9049329f41a4 | a6f85504898b8c9d1 | 2026-12-06T16:08:26.268Z | unavailable |
| docs/tasks/2026-12-06-lists-checklists | 97b480d1-9961-4880-9c0b-9049329f41a4 | a8f57d9f52ee0a740 | 2026-12-06T16:09:00.921Z | unavailable |
| docs/tasks/2026-12-06-lists-checklists | 97b480d1-9961-4880-9c0b-9049329f41a4 | a95ba260949e02bd5 | 2026-12-06T16:29:33.548Z | unavailable |
| docs/tasks/2026-12-06-lists-checklists | 97b480d1-9961-4880-9c0b-9049329f41a4 | a9b0ab35f8085e025 | 2026-12-06T17:14:47.667Z | unavailable |
| docs/tasks/2026-12-06-lists-checklists | 97b480d1-9961-4880-9c0b-9049329f41a4 | a9d7cb2aa1614219e | 2026-12-06T16:24:15.469Z | unavailable |
| docs/tasks/2026-12-06-lists-checklists | 97b480d1-9961-4880-9c0b-9049329f41a4 | ad25fbeef335e5b22 | 2026-12-06T16:52:44.615Z | unavailable |
| docs/tasks/2026-12-06-lists-checklists | 97b480d1-9961-4880-9c0b-9049329f41a4 | aece667e429a614d0 | 2026-12-06T16:18:15.384Z | unavailable |
| docs/tasks/2026-12-06-lists-checklists | 97b480d1-9961-4880-9c0b-9049329f41a4 | af1318c321b264fae | 2026-12-06T17:27:42.081Z | unavailable |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a16e56510fdc561fa: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a5050c9b7f0930d56: No per-request token telemetry captured; token values are unavailable.
- a5050c9b7f0930d56: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a5546d3c29fad8328: No per-request token telemetry captured; token values are unavailable.
- a5546d3c29fad8328: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a6f85504898b8c9d1: No per-request token telemetry captured; token values are unavailable.
- a6f85504898b8c9d1: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a8f57d9f52ee0a740: No per-request token telemetry captured; token values are unavailable.
- a8f57d9f52ee0a740: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a95ba260949e02bd5: No per-request token telemetry captured; token values are unavailable.
- a95ba260949e02bd5: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a9b0ab35f8085e025: No per-request token telemetry captured; token values are unavailable.
- a9b0ab35f8085e025: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a9d7cb2aa1614219e: No per-request token telemetry captured; token values are unavailable.
- a9d7cb2aa1614219e: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ad25fbeef335e5b22: No per-request token telemetry captured; token values are unavailable.
- ad25fbeef335e5b22: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aece667e429a614d0: No per-request token telemetry captured; token values are unavailable.
- aece667e429a614d0: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af1318c321b264fae: No per-request token telemetry captured; token values are unavailable.
- af1318c321b264fae: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af43ca1e6bb507ec4: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
