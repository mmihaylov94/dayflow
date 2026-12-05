# Agent execution and token snapshot

Generated: 2026-12-05T07:30:32.967Z. Report: f8b626d0-e16a-4fc1-bf0e-a6b76c1b5e65. **Provisional.**

Observed API requests: 262. Total tokens with all fields present: 41150362.

Observed event span: 4997429 ms. API-request time: 4185221 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-05-reusable-config-contract / dayflow-plan-critic | claude-opus-5-5 | xhigh | 246624 | 5 | 10 | 25441 | 103478 | 51253 | stopped | unavailable |
| docs/tasks/2026-12-05-reusable-config-contract / dayflow-planner | claude-opus-5-5 | high | 387141 | 19 | 40 | 36498 | 821279 | 158406 | stopped | agent:custom |
| docs/tasks/2026-12-05-reusable-config-contract / dayflow-test-writer | claude-sonnet-5-5 | high | 1473074 | 63 | 132 | 207968 | 13973006 | 643206 | stopped | agent:custom |
| docs/tasks/2026-12-05-reusable-config-contract / dayflow-implementer | claude-opus-5-5 | high | 652917 | 39 | 82 | 70267 | 3493596 | 380583 | stopped | agent:custom |
| docs/tasks/2026-12-05-reusable-config-contract / dayflow-docs-updater | claude-sonnet-5-5 | medium | 15855 | 3 | 6 | 2264 | 25047 | 18406 | stopped | agent:custom |
| docs/tasks/2026-12-05-reusable-config-contract / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 552505 | 46 | 94 | 50875 | 6184556 | 419284 | stopped | agent:custom |
| docs/tasks/2026-12-05-reusable-config-contract / coordinator | claude-opus-5-5 | high | unavailable | 82 | 194 | 108366 | 13691373 | 239475 | request_observations | sdk |
| docs/tasks/2026-12-05-reusable-config-contract / unattributed | claude-haiku-5-5 | medium | unavailable | 2 | 2707 | 38 | 0 | 0 | request_observations | generate_session_title |
| docs/tasks/2026-12-05-reusable-config-contract / unattributed | claude-opus-5-5 | high | unavailable | 3 | 1518 | 179 | 440603 | 132 | request_observations | prompt_suggestion |

## Unidentified lifecycle observations

3 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-05-reusable-config-contract | 2607a917-baad-4b5e-9120-b8f5cd0c8544 | a13aff35270be3694 | 2026-12-05T06:35:18.872Z | unavailable |
| docs/tasks/2026-12-05-reusable-config-contract | 2607a917-baad-4b5e-9120-b8f5cd0c8544 | a2cb36ac28ddc63f0 | 2026-12-05T07:14:29.153Z | unavailable |
| docs/tasks/2026-12-05-reusable-config-contract | 2607a917-baad-4b5e-9120-b8f5cd0c8544 | a76b09df73d69b217 | 2026-12-05T06:14:22.385Z | unavailable |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a13aff35270be3694: No per-request token telemetry captured; token values are unavailable.
- a13aff35270be3694: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a2cb36ac28ddc63f0: No per-request token telemetry captured; token values are unavailable.
- a2cb36ac28ddc63f0: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a76b09df73d69b217: No per-request token telemetry captured; token values are unavailable.
- a76b09df73d69b217: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
