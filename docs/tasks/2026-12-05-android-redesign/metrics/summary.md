# Agent execution and token snapshot

Generated: 2026-12-05T13:12:57.357Z. Report: 215bbb31-b011-4505-ac2e-4f8c6e0d5f6b. **Provisional.**

Observed API requests: 499. Total tokens with all fields present: 89874777.

Observed event span: 6702603 ms. API-request time: 5332556 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-05-android-redesign / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 1221236 | 56 | 120 | 112159 | 9790021 | 1069971 | stopped | unavailable |
| docs/tasks/2026-12-05-android-redesign / dayflow-docs-updater | claude-sonnet-5-5 | medium | 74718 | 11 | 24 | 11311 | 327910 | 97036 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-test-writer | claude-sonnet-5-5 | high | 472530 | 24 | 56 | 19353 | 989683 | 177397 | stopped | unavailable |
| docs/tasks/2026-12-05-android-redesign / dayflow-plan-critic | claude-opus-5-5 | xhigh | 286149 | 5 | 10 | 28987 | 124802 | 56421 | stopped | unavailable |
| docs/tasks/2026-12-05-android-redesign / dayflow-planner | claude-opus-5-5 | high | 339209 | 20 | 42 | 32896 | 1016830 | 188557 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-implementer | claude-opus-5-5 | high | unavailable | 129 | 266 | 105121 | 21781750 | 815243 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / compaction | claude-opus-5-5 | high | unavailable | 1 | 5369 | 6245 | 363628 | 101 | request_observations | compact |
| docs/tasks/2026-12-05-android-redesign / coordinator | claude-opus-5-5 | high | unavailable | 244 | 524 | 183939 | 50792101 | 556459 | request_observations | sdk |
| docs/tasks/2026-12-05-android-redesign / unattributed | claude-haiku-5-5 | medium | unavailable | 2 | 4059 | 47 | 0 | 0 | request_observations | generate_session_title |
| docs/tasks/2026-12-05-android-redesign / unattributed | claude-opus-5-5 | high | unavailable | 7 | 3542 | 109 | 1211833 | 855 | request_observations | prompt_suggestion |

## Unidentified lifecycle observations

8 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a005d628b6746837c | 2026-12-05T13:04:48.417Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a296ab7b05b699e24 | 2026-12-05T12:40:36.158Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a440e11a57653efc4 | 2026-12-05T12:38:35.581Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a468ce10b6d5732e8 | 2026-12-05T13:05:28.769Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a7427c51d717213c4 | 2026-12-05T12:41:04.140Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a7a2e097ae67d4a25 | 2026-12-05T11:42:40.437Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | ac7762c140db4a56b | 2026-12-05T11:40:15.896Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | ae986e3e79a6142a6 | 2026-12-05T13:08:35.013Z | unavailable |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a005d628b6746837c: No per-request token telemetry captured; token values are unavailable.
- a005d628b6746837c: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a296ab7b05b699e24: No per-request token telemetry captured; token values are unavailable.
- a296ab7b05b699e24: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a440e11a57653efc4: No per-request token telemetry captured; token values are unavailable.
- a440e11a57653efc4: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a468ce10b6d5732e8: No per-request token telemetry captured; token values are unavailable.
- a468ce10b6d5732e8: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a7427c51d717213c4: No per-request token telemetry captured; token values are unavailable.
- a7427c51d717213c4: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a7a2e097ae67d4a25: No per-request token telemetry captured; token values are unavailable.
- a7a2e097ae67d4a25: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ac7762c140db4a56b: No per-request token telemetry captured; token values are unavailable.
- ac7762c140db4a56b: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ae986e3e79a6142a6: No per-request token telemetry captured; token values are unavailable.
- ae986e3e79a6142a6: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af363ab9fbfc4140e: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
