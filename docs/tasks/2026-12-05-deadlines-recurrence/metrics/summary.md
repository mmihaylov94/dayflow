# Agent execution and token snapshot

Generated: 2026-12-05T21:24:31.176Z. Report: 01f31190-6d2d-4226-a7eb-5291f4914227. **Provisional.**

Observed API requests: 730. Total tokens with all fields present: 134594950.

Observed event span: 11890216 ms. API-request time: 9769252 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-implementer | claude-opus-5-5 | high | 2649633 | 160 | 3733 | 238234 | 25108188 | 1691419 | stopped | agent:custom |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-plan-critic | claude-opus-5-5 | xhigh | 263945 | 5 | 10 | 26781 | 123291 | 71215 | stopped | agent:custom |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-docs-updater | claude-sonnet-5-5 | medium | 401052 | 23 | 48 | 65399 | 2497756 | 301260 | stopped | agent:custom |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-test-writer | claude-sonnet-5-5 | high | 2894476 | 161 | 8013 | 276485 | 27224115 | 1474081 | stopped | agent:custom |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-planner | claude-opus-5-5 | high | 559658 | 21 | 44 | 55732 | 1458712 | 267025 | stopped | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 1501435 | 67 | 3155 | 142706 | 10657232 | 1348223 | stopped | agent:custom |
| docs/tasks/2026-12-05-deadlines-recurrence / compaction | claude-opus-5-5 | high | unavailable | 2 | 8478 | 13708 | 730065 | 330 | request_observations | compact |
| docs/tasks/2026-12-05-deadlines-recurrence / coordinator | claude-opus-5-5 | high | unavailable | 278 | 612 | 285280 | 57130470 | 764288 | request_observations | sdk |
| docs/tasks/2026-12-05-deadlines-recurrence / unattributed | claude-haiku-5-5 | medium | unavailable | 2 | 5917 | 50 | 0 | 0 | request_observations | generate_session_title |
| docs/tasks/2026-12-05-deadlines-recurrence / unattributed | claude-opus-5-5 | high | unavailable | 11 | 5566 | 67 | 2604950 | 2312 | request_observations | prompt_suggestion |

## Unidentified lifecycle observations

16 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a1e83ef3a093f650e | 2026-12-05T19:01:54.849Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a28742cc39cbc5e17 | 2026-12-05T19:39:38.697Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a2e09d7c57570b5a6 | 2026-12-05T18:08:12.384Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a36b96ba5d186724c | 2026-12-05T18:55:29.005Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a49276e716dde9681 | 2026-12-05T20:30:23.640Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a551d2edb43d10e71 | 2026-12-05T20:28:22.244Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a58cedb839b8136fe | 2026-12-05T20:39:12.036Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a6ad38ad9a12e3f56 | 2026-12-05T19:56:00.679Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a6d60b9f792d2a28e | 2026-12-05T19:41:44.336Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a749450f4fc746a01 | 2026-12-05T20:15:00.556Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a77e79f3346bc6bad | 2026-12-05T20:48:25.857Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a86a7c975a282fe0b | 2026-12-05T18:46:47.990Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a9e533ac32d751a81 | 2026-12-05T20:36:05.722Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | aa6364cc8d0b6cd9b | 2026-12-05T18:43:56.142Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | aa7bd978b84b14219 | 2026-12-05T20:34:15.124Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | aa818e9b228cbd8be | 2026-12-05T20:05:12.823Z | unavailable |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a1e83ef3a093f650e: No per-request token telemetry captured; token values are unavailable.
- a1e83ef3a093f650e: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a28742cc39cbc5e17: No per-request token telemetry captured; token values are unavailable.
- a28742cc39cbc5e17: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a2e09d7c57570b5a6: No per-request token telemetry captured; token values are unavailable.
- a2e09d7c57570b5a6: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a36b96ba5d186724c: No per-request token telemetry captured; token values are unavailable.
- a36b96ba5d186724c: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a49276e716dde9681: No per-request token telemetry captured; token values are unavailable.
- a49276e716dde9681: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a551d2edb43d10e71: No per-request token telemetry captured; token values are unavailable.
- a551d2edb43d10e71: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a58cedb839b8136fe: No per-request token telemetry captured; token values are unavailable.
- a58cedb839b8136fe: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a6ad38ad9a12e3f56: No per-request token telemetry captured; token values are unavailable.
- a6ad38ad9a12e3f56: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a6d60b9f792d2a28e: No per-request token telemetry captured; token values are unavailable.
- a6d60b9f792d2a28e: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a749450f4fc746a01: No per-request token telemetry captured; token values are unavailable.
- a749450f4fc746a01: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a77e79f3346bc6bad: No per-request token telemetry captured; token values are unavailable.
- a77e79f3346bc6bad: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a86a7c975a282fe0b: No per-request token telemetry captured; token values are unavailable.
- a86a7c975a282fe0b: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a9e533ac32d751a81: No per-request token telemetry captured; token values are unavailable.
- a9e533ac32d751a81: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aa6364cc8d0b6cd9b: No per-request token telemetry captured; token values are unavailable.
- aa6364cc8d0b6cd9b: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aa7bd978b84b14219: No per-request token telemetry captured; token values are unavailable.
- aa7bd978b84b14219: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aa818e9b228cbd8be: No per-request token telemetry captured; token values are unavailable.
- aa818e9b228cbd8be: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
