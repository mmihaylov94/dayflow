# Agent execution and token snapshot

Generated: 2026-12-04T22:57:20.104Z. Report: 0c1e76e4-745b-4d55-9d85-5dbc5c1b9299. **Provisional.**

Observed API requests: 156. Total tokens with all fields present: 13122085.

Observed event span: 1906706 ms. API-request time: 1154533 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-04-plain-status-pending / dayflow-test-writer | claude-sonnet-5-5 | high | 181991 | 19 | 42 | 9965 | 739202 | 53310 | stopped | agent:custom |
| docs/tasks/2026-12-04-plain-status-pending / dayflow-docs-updater | claude-sonnet-5-5 | medium | 13048 | 4 | 8 | 1635 | 33191 | 14414 | stopped | agent:custom |
| docs/tasks/2026-12-04-plain-status-pending / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 218592 | 25 | 52 | 19991 | 1140589 | 84161 | stopped | agent:custom |
| docs/tasks/2026-12-04-plain-status-pending / dayflow-bug-investigator | claude-opus-5-5 | xhigh | 546694 | 38 | 78 | 28228 | 2663862 | 106113 | stopped | agent:custom |
| docs/tasks/2026-12-04-plain-status-pending / dayflow-implementer | claude-opus-5-5 | high | 30365 | 5 | 10 | 2635 | 57920 | 18224 | stopped | agent:custom |
| docs/tasks/2026-12-04-plain-status-pending / coordinator | claude-opus-5-5 | high | unavailable | 58 | 142 | 49171 | 7236160 | 151575 | request_observations | sdk |
| docs/tasks/2026-12-04-plain-status-pending / unattributed | claude-haiku-5-5 | medium | unavailable | 2 | 3590 | 42 | 0 | 0 | request_observations | generate_session_title |
| docs/tasks/2026-12-04-plain-status-pending / unattributed | claude-opus-5-5 | high | unavailable | 5 | 2530 | 116 | 704804 | 325 | request_observations | prompt_suggestion |

## Unidentified lifecycle observations

5 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-04-plain-status-pending | 9149d7fd-cc7e-490f-813c-95bff7615866 | a5f9691b37b9167d0 | 2026-12-04T22:46:26.092Z | unavailable |
| docs/tasks/2026-12-04-plain-status-pending | 9149d7fd-cc7e-490f-813c-95bff7615866 | a6a34f1097098fbf6 | 2026-12-04T22:39:48.501Z | unavailable |
| docs/tasks/2026-12-04-plain-status-pending | 9149d7fd-cc7e-490f-813c-95bff7615866 | a8e4194fd5235247b | 2026-12-04T22:52:35.463Z | unavailable |
| docs/tasks/2026-12-04-plain-status-pending | 9149d7fd-cc7e-490f-813c-95bff7615866 | ac32cd8f6f2de3770 | 2026-12-04T22:49:48.573Z | unavailable |
| docs/tasks/2026-12-04-plain-status-pending | 9149d7fd-cc7e-490f-813c-95bff7615866 | aee05a6b973c6bb6c | 2026-12-04T22:48:00.678Z | unavailable |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a5f9691b37b9167d0: No per-request token telemetry captured; token values are unavailable.
- a5f9691b37b9167d0: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a6a34f1097098fbf6: No per-request token telemetry captured; token values are unavailable.
- a6a34f1097098fbf6: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a8e4194fd5235247b: No per-request token telemetry captured; token values are unavailable.
- a8e4194fd5235247b: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ac32cd8f6f2de3770: No per-request token telemetry captured; token values are unavailable.
- ac32cd8f6f2de3770: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aee05a6b973c6bb6c: No per-request token telemetry captured; token values are unavailable.
- aee05a6b973c6bb6c: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
