# Agent execution and token snapshot

Generated: 2026-12-04T15:08:38.431Z. Report: a25efba7-5c64-48e8-8163-acd7975e9c4b. **Provisional.**

Observed API requests: 200. Total tokens with all fields present: 21493163.

Observed event span: 2907804 ms. API-request time: 1969650 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| docs/tasks/2026-12-04-coordinator-attribution / dayflow-implementer | claude-opus-5-5 | high | 63057 | 9 | 18 | 4174 | 158872 | 25134 | stopped |
| docs/tasks/2026-12-04-coordinator-attribution / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 298349 | 25 | 52 | 28031 | 1494543 | 96804 | stopped |
| docs/tasks/2026-12-04-coordinator-attribution / dayflow-test-writer | claude-sonnet-5-5 | high | 362111 | 20 | 46 | 19344 | 1036935 | 134248 | stopped |
| docs/tasks/2026-12-04-coordinator-attribution / dayflow-docs-updater | claude-sonnet-5-5 | medium | 40765 | 10 | 26 | 5578 | 152731 | 21998 | stopped |
| docs/tasks/2026-12-04-coordinator-attribution / claude-code-guide | claude-haiku-5-5 | medium | 50067 | 7 | 76279 | 13275 | 136021 | 39458 | stopped |
| docs/tasks/2026-12-04-coordinator-attribution / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-coordinator-attribution / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-coordinator-attribution / dayflow-bug-investigator | claude-opus-5-5 | xhigh | 999438 | 43 | 88 | 51001 | 3729788 | 265004 | stopped |
| docs/tasks/2026-12-04-coordinator-attribution / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-coordinator-attribution / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-coordinator-attribution / coordinator | claude-opus-5-5 | high | unavailable | 80 | 192 | 92247 | 12917064 | 219931 | request_observations |
| docs/tasks/2026-12-04-coordinator-attribution / unattributed | claude-haiku-5-5 | medium | unavailable | 2 | 5122 | 253 | 0 | 0 | request_observations |
| docs/tasks/2026-12-04-coordinator-attribution / unattributed | claude-opus-5-5 | high | unavailable | 4 | 2024 | 101 | 766525 | 256 | request_observations |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- aa313c7a01dba6f11: No per-request token telemetry captured; token values are unavailable.
- aa313c7a01dba6f11: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aaa90d2c232d36a72: No per-request token telemetry captured; token values are unavailable.
- aaa90d2c232d36a72: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- abfd93c5d36f27850: No per-request token telemetry captured; token values are unavailable.
- abfd93c5d36f27850: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- adbb89bf7e975960a: No per-request token telemetry captured; token values are unavailable.
- adbb89bf7e975960a: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
