# Agent execution and token snapshot

Generated: 2026-12-04T18:55:10.943Z. Report: 8a607b4d-3dac-4007-b013-d96805d66ed6. **Provisional.**

Observed API requests: 328. Total tokens with all fields present: 49756856.

Observed event span: 5260517 ms. API-request time: 4335931 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-04-task-deletion-swipe / dayflow-planner | claude-opus-5-5 | high | 378202 | 20 | 44 | 38067 | 1090300 | 299323 | stopped | agent:custom |
| docs/tasks/2026-12-04-task-deletion-swipe / dayflow-plan-critic | claude-opus-5-5 | xhigh | unavailable | 26 | 54 | 43569 | 2022868 | 138974 | stopped | agent:custom |
| docs/tasks/2026-12-04-task-deletion-swipe / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 941359 | 42 | 88 | 90681 | 6311801 | 678305 | stopped | agent:custom |
| docs/tasks/2026-12-04-task-deletion-swipe / dayflow-test-writer | claude-sonnet-5-5 | high | 588503 | 39 | 88 | 52900 | 3475981 | 358438 | stopped | agent:custom |
| docs/tasks/2026-12-04-task-deletion-swipe / dayflow-docs-updater | claude-sonnet-5-5 | medium | 99729 | 6 | 12 | 15259 | 240364 | 78074 | stopped | agent:custom |
| docs/tasks/2026-12-04-task-deletion-swipe / dayflow-implementer | claude-opus-5-5 | high | 649874 | 53 | 108 | 60499 | 5250059 | 302183 | stopped | agent:custom |
| docs/tasks/2026-12-04-task-deletion-swipe / compaction | claude-opus-5-5 | high | unavailable | 1 | 8770 | 8130 | 358877 | 187 | request_observations | compact |
| docs/tasks/2026-12-04-task-deletion-swipe / coordinator | claude-opus-5-5 | high | unavailable | 133 | 304 | 152247 | 26995065 | 399804 | request_observations | sdk |
| docs/tasks/2026-12-04-task-deletion-swipe / unattributed | claude-haiku-5-5 | medium | unavailable | 2 | 4015 | 44 | 0 | 0 | request_observations | generate_session_title |
| docs/tasks/2026-12-04-task-deletion-swipe / unattributed | claude-opus-5-5 | high | unavailable | 6 | 3036 | 196 | 1277547 | 595 | request_observations | prompt_suggestion |

## Unidentified lifecycle observations

7 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-04-task-deletion-swipe | 77f195dc-d186-4bea-94e1-f28df75f69ce | a2e8e8595e27b7a84 | 2026-12-04T18:20:44.515Z | unavailable |
| docs/tasks/2026-12-04-task-deletion-swipe | 77f195dc-d186-4bea-94e1-f28df75f69ce | a96d4acafbcc7a28c | 2026-12-04T18:36:37.144Z | unavailable |
| docs/tasks/2026-12-04-task-deletion-swipe | 77f195dc-d186-4bea-94e1-f28df75f69ce | ac6311054df6672ae | 2026-12-04T18:35:12.339Z | unavailable |
| docs/tasks/2026-12-04-task-deletion-swipe | 77f195dc-d186-4bea-94e1-f28df75f69ce | acb2f4fdb46a3e283 | 2026-12-04T18:06:36.052Z | unavailable |
| docs/tasks/2026-12-04-task-deletion-swipe | 77f195dc-d186-4bea-94e1-f28df75f69ce | ad3999472d6ca0c83 | 2026-12-04T18:12:17.845Z | unavailable |
| docs/tasks/2026-12-04-task-deletion-swipe | 77f195dc-d186-4bea-94e1-f28df75f69ce | adb23cdbea31d577d | 2026-12-04T18:23:19.814Z | unavailable |
| docs/tasks/2026-12-04-task-deletion-swipe | 77f195dc-d186-4bea-94e1-f28df75f69ce | afa62b0a915af3653 | 2026-12-04T18:53:49.420Z | unavailable |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a2e8e8595e27b7a84: No per-request token telemetry captured; token values are unavailable.
- a2e8e8595e27b7a84: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a64fb0f505b438736: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a96d4acafbcc7a28c: No per-request token telemetry captured; token values are unavailable.
- a96d4acafbcc7a28c: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ac6311054df6672ae: No per-request token telemetry captured; token values are unavailable.
- ac6311054df6672ae: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- acb2f4fdb46a3e283: No per-request token telemetry captured; token values are unavailable.
- acb2f4fdb46a3e283: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ad3999472d6ca0c83: No per-request token telemetry captured; token values are unavailable.
- ad3999472d6ca0c83: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- adb23cdbea31d577d: No per-request token telemetry captured; token values are unavailable.
- adb23cdbea31d577d: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- afa62b0a915af3653: No per-request token telemetry captured; token values are unavailable.
- afa62b0a915af3653: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
