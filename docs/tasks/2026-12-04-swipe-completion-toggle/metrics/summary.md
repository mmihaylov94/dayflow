# Agent execution and token snapshot

Generated: 2026-12-04T20:30:22.070Z. Report: 5609841c-b612-439e-beee-38b1012bd015. **Provisional.**

Observed API requests: 322. Total tokens with all fields present: 44402079.

Observed event span: 3609947 ms. API-request time: 3023646 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-04-swipe-completion-toggle / dayflow-planner | claude-opus-5-5 | high | 436835 | 33 | 70 | 43212 | 2450371 | 238696 | stopped | agent:custom |
| docs/tasks/2026-12-04-swipe-completion-toggle / dayflow-docs-updater | claude-sonnet-5-5 | medium | 61239 | 4 | 8 | 9461 | 95595 | 51936 | stopped | unavailable |
| docs/tasks/2026-12-04-swipe-completion-toggle / dayflow-test-writer | claude-sonnet-5-5 | high | 590997 | 46 | 106 | 38274 | 3828974 | 248640 | stopped | unavailable |
| docs/tasks/2026-12-04-swipe-completion-toggle / dayflow-plan-critic | claude-opus-5-5 | xhigh | unavailable | 26 | 54 | 25137 | 2192625 | 128699 | stopped | unavailable |
| docs/tasks/2026-12-04-swipe-completion-toggle / dayflow-implementer | claude-opus-5-5 | high | 303419 | 34 | 76 | 23346 | 2053109 | 250097 | stopped | agent:custom |
| docs/tasks/2026-12-04-swipe-completion-toggle / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 651266 | 40 | 84 | 61958 | 5303272 | 419277 | stopped | agent:custom |
| docs/tasks/2026-12-04-swipe-completion-toggle / coordinator | claude-opus-5-5 | high | unavailable | 130 | 302 | 101747 | 24782213 | 273358 | request_observations | sdk |
| docs/tasks/2026-12-04-swipe-completion-toggle / unattributed | claude-opus-5-5 | high | unavailable | 9 | 4554 | 147 | 1775762 | 919 | request_observations | prompt_suggestion |

## Unidentified lifecycle observations

9 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-04-swipe-completion-toggle | 224afd29-4693-4668-871b-c91d122d8fe2 | a06e96ceb472dbfbe | 2026-12-04T19:51:34.254Z | unavailable |
| docs/tasks/2026-12-04-swipe-completion-toggle | 224afd29-4693-4668-871b-c91d122d8fe2 | a12d12fb8ebc9a81a | 2026-12-04T20:22:09.768Z | unavailable |
| docs/tasks/2026-12-04-swipe-completion-toggle | 224afd29-4693-4668-871b-c91d122d8fe2 | a331d5fea88d534e6 | 2026-12-04T19:58:04.229Z | unavailable |
| docs/tasks/2026-12-04-swipe-completion-toggle | 224afd29-4693-4668-871b-c91d122d8fe2 | a63bcdb0d85d0e65f | 2026-12-04T19:48:24.453Z | unavailable |
| docs/tasks/2026-12-04-swipe-completion-toggle | 224afd29-4693-4668-871b-c91d122d8fe2 | a80898972032b6d08 | 2026-12-04T20:11:51.889Z | unavailable |
| docs/tasks/2026-12-04-swipe-completion-toggle | 224afd29-4693-4668-871b-c91d122d8fe2 | a82e5781b3fac7c76 | 2026-12-04T20:13:25.364Z | unavailable |
| docs/tasks/2026-12-04-swipe-completion-toggle | 224afd29-4693-4668-871b-c91d122d8fe2 | a9cf0a16183ef9c6d | 2026-12-04T20:17:17.553Z | unavailable |
| docs/tasks/2026-12-04-swipe-completion-toggle | 224afd29-4693-4668-871b-c91d122d8fe2 | adce7fee4b0690896 | 2026-12-04T19:36:57.663Z | unavailable |
| docs/tasks/2026-12-04-swipe-completion-toggle | 224afd29-4693-4668-871b-c91d122d8fe2 | ae25797291249624d | 2026-12-04T19:44:33.511Z | unavailable |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a06e96ceb472dbfbe: No per-request token telemetry captured; token values are unavailable.
- a06e96ceb472dbfbe: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a12d12fb8ebc9a81a: No per-request token telemetry captured; token values are unavailable.
- a12d12fb8ebc9a81a: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a331d5fea88d534e6: No per-request token telemetry captured; token values are unavailable.
- a331d5fea88d534e6: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a63bcdb0d85d0e65f: No per-request token telemetry captured; token values are unavailable.
- a63bcdb0d85d0e65f: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a80898972032b6d08: No per-request token telemetry captured; token values are unavailable.
- a80898972032b6d08: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a82e5781b3fac7c76: No per-request token telemetry captured; token values are unavailable.
- a82e5781b3fac7c76: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a9cf0a16183ef9c6d: No per-request token telemetry captured; token values are unavailable.
- a9cf0a16183ef9c6d: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ab6586424a3d91229: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- adce7fee4b0690896: No per-request token telemetry captured; token values are unavailable.
- adce7fee4b0690896: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ae25797291249624d: No per-request token telemetry captured; token values are unavailable.
- ae25797291249624d: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
