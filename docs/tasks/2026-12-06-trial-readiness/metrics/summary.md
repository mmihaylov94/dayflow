# Agent execution and token snapshot

Generated: 2026-12-06T10:42:10.228Z. Report: b9d41d88-6d72-4b28-a2d7-9a7fffaf3f68. **Provisional.**

Observed API requests: 802. Total tokens with all fields present: 164115524.

Observed event span: 12917925 ms. API-request time: 9894797 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-06-trial-readiness / dayflow-test-writer | claude-sonnet-5-5 | high | 2724439 | 110 | 11932 | 232901 | 19220616 | 805335 | stopped | agent:custom |
| docs/tasks/2026-12-06-trial-readiness / dayflow-docs-updater | claude-sonnet-5-5 | medium | 614990 | 51 | 106 | 74845 | 7966278 | 423792 | stopped | agent:custom |
| docs/tasks/2026-12-06-trial-readiness / dayflow-implementer | claude-opus-5-5 | high | 3293548 | 116 | 238 | 170448 | 25378227 | 1301481 | stopped | agent:custom |
| docs/tasks/2026-12-06-trial-readiness / dayflow-planner | claude-opus-5-5 | high | 873094 | 22 | 46 | 85053 | 2081846 | 362941 | stopped | agent:custom |
| docs/tasks/2026-12-06-trial-readiness / dayflow-code-reviewer | claude-opus-5-5 | xhigh | unavailable | 60 | 124 | 60626 | 12349984 | 612339 | stopped | agent:custom |
| docs/tasks/2026-12-06-trial-readiness / dayflow-implementer | claude-opus-5-5 | high | unavailable | 91 | 186 | 138092 | 22238072 | 636630 | stopped | agent:custom |
| docs/tasks/2026-12-06-trial-readiness / dayflow-plan-critic | claude-opus-5-5 | xhigh | 508328 | 5 | 10 | 51369 | 153852 | 92095 | stopped | unavailable |
| docs/tasks/2026-12-06-trial-readiness / compaction | claude-opus-5-5 | high | unavailable | 2 | 5081 | 16549 | 606237 | 1845 | request_observations | compact |
| docs/tasks/2026-12-06-trial-readiness / coordinator | claude-opus-5-5 | high | unavailable | 344 | 738 | 226113 | 68060553 | 746131 | request_observations | sdk |
| docs/tasks/2026-12-06-trial-readiness / unattributed | claude-haiku-5-5 | medium | unavailable | 1 | 2790 | 23 | 0 | 0 | request_observations | generate_session_title |

## Unidentified lifecycle observations

3 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-06-trial-readiness | c7f0aa2c-463e-443f-be67-afcdfe9ddcf3 | a2308b6a6737d36e0 | 2026-12-06T10:05:00.641Z | unavailable |
| docs/tasks/2026-12-06-trial-readiness | c7f0aa2c-463e-443f-be67-afcdfe9ddcf3 | a2ad96d79b337fd63 | 2026-12-06T08:35:16.042Z | unavailable |
| docs/tasks/2026-12-06-trial-readiness | c7f0aa2c-463e-443f-be67-afcdfe9ddcf3 | a93eb5d633106d61b | 2026-12-06T07:46:47.580Z | unavailable |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a2308b6a6737d36e0: No per-request token telemetry captured; token values are unavailable.
- a2308b6a6737d36e0: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a2ad96d79b337fd63: No per-request token telemetry captured; token values are unavailable.
- a2ad96d79b337fd63: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a93eb5d633106d61b: No per-request token telemetry captured; token values are unavailable.
- a93eb5d633106d61b: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aee708f220e4e7e0c: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af6a78f9fb95c3351: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
