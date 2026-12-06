# Agent execution and token snapshot

Generated: 2026-12-06T11:41:12.376Z. Report: d59b655e-f60d-4394-9c9a-3ca2cf20d97c. **Provisional.**

Observed API requests: 983. Total tokens with all fields present: 209849434.

Observed event span: 16460357 ms. API-request time: 11724849 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-06-trial-readiness / dayflow-test-writer | claude-sonnet-5-5 | high | 2941225 | 127 | 11972 | 254106 | 22533838 | 1279945 | stopped | agent:custom |
| docs/tasks/2026-12-06-trial-readiness / dayflow-docs-updater | claude-sonnet-5-5 | medium | 762150 | 69 | 146 | 87931 | 12440792 | 699255 | stopped | agent:custom |
| docs/tasks/2026-12-06-trial-readiness / dayflow-implementer | claude-opus-5-5 | high | 3941054 | 153 | 3480 | 202251 | 30561151 | 1731309 | stopped | agent:custom |
| docs/tasks/2026-12-06-trial-readiness / dayflow-planner | claude-opus-5-5 | high | 873094 | 22 | 46 | 85053 | 2081846 | 362941 | stopped | agent:custom |
| docs/tasks/2026-12-06-trial-readiness / dayflow-code-reviewer | claude-opus-5-5 | xhigh | unavailable | 73 | 3111 | 82400 | 15907315 | 1012992 | stopped | unavailable |
| docs/tasks/2026-12-06-trial-readiness / dayflow-implementer | claude-opus-5-5 | high | unavailable | 91 | 186 | 138092 | 22238072 | 636630 | stopped | agent:custom |
| docs/tasks/2026-12-06-trial-readiness / dayflow-plan-critic | claude-opus-5-5 | xhigh | 716172 | 11 | 24 | 71286 | 725699 | 224990 | stopped | unavailable |
| docs/tasks/2026-12-06-trial-readiness / compaction | claude-opus-5-5 | high | unavailable | 2 | 5081 | 16549 | 606237 | 1845 | request_observations | compact |
| docs/tasks/2026-12-06-trial-readiness / coordinator | claude-opus-5-5 | high | unavailable | 434 | 944 | 289792 | 94678228 | 871086 | request_observations | sdk |
| docs/tasks/2026-12-06-trial-readiness / unattributed | claude-haiku-5-5 | medium | unavailable | 1 | 2790 | 23 | 0 | 0 | request_observations | generate_session_title |

## Unidentified lifecycle observations

5 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-06-trial-readiness | c7f0aa2c-463e-443f-be67-afcdfe9ddcf3 | a16cc60015a1c33c6 | 2026-12-06T11:18:30.589Z | unavailable |
| docs/tasks/2026-12-06-trial-readiness | c7f0aa2c-463e-443f-be67-afcdfe9ddcf3 | a2308b6a6737d36e0 | 2026-12-06T10:05:00.641Z | unavailable |
| docs/tasks/2026-12-06-trial-readiness | c7f0aa2c-463e-443f-be67-afcdfe9ddcf3 | a2ad96d79b337fd63 | 2026-12-06T08:35:16.042Z | unavailable |
| docs/tasks/2026-12-06-trial-readiness | c7f0aa2c-463e-443f-be67-afcdfe9ddcf3 | a93eb5d633106d61b | 2026-12-06T07:46:47.580Z | unavailable |
| docs/tasks/2026-12-06-trial-readiness | c7f0aa2c-463e-443f-be67-afcdfe9ddcf3 | ae7fb6ac6fe7f31f8 | 2026-12-06T11:04:36.752Z | unavailable |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a16cc60015a1c33c6: No per-request token telemetry captured; token values are unavailable.
- a16cc60015a1c33c6: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a2308b6a6737d36e0: No per-request token telemetry captured; token values are unavailable.
- a2308b6a6737d36e0: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a2ad96d79b337fd63: No per-request token telemetry captured; token values are unavailable.
- a2ad96d79b337fd63: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a93eb5d633106d61b: No per-request token telemetry captured; token values are unavailable.
- a93eb5d633106d61b: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ae7fb6ac6fe7f31f8: No per-request token telemetry captured; token values are unavailable.
- ae7fb6ac6fe7f31f8: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aee708f220e4e7e0c: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af6a78f9fb95c3351: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
