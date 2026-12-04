# Agent execution and token snapshot

Generated: 2026-12-04T08:24:52.431Z. Report: ad38e288-5bad-48cd-b0be-be7126c29d6d. **Provisional.**

Observed API requests: 511. Total tokens with all fields present: 83841739.

Observed event span: 8812608 ms. API-request time: 9431978 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| docs/tasks/2026-12-04-background-token-collector / dayflow-docs-updater | claude-sonnet-5-5 | medium | 304716 | 8 | 18 | 15955 | 315596 | 149121 | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 1182142 | 45 | 2734 | 109880 | 7707144 | 997136 | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / dayflow-plan-critic | claude-opus-5-5 | xhigh | 554190 | 13 | 26 | 55668 | 766694 | 119090 | stopped |
| docs/tasks/2026-12-04-background-token-collector / dayflow-implementer | claude-opus-5-5 | high | 2289680 | 84 | 174 | 159640 | 14487011 | 599196 | stopped |
| docs/tasks/2026-12-04-background-token-collector / dayflow-implementer | claude-opus-5-5 | high | 1299906 | 52 | 106 | 80844 | 6711543 | 342217 | stopped |
| docs/tasks/2026-12-04-background-token-collector / claude-code-guide | claude-haiku-5-5 | medium | 119132 | 19 | 388649 | 39399 | 479484 | 80794 | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / dayflow-planner | claude-opus-5-5 | high | 793030 | 14 | 32 | 79264 | 758319 | 284979 | stopped |
| docs/tasks/2026-12-04-background-token-collector / dayflow-test-writer | claude-sonnet-5-5 | high | 3478575 | 127 | 2313 | 334160 | 20232308 | 1224427 | stopped |
| docs/tasks/2026-12-04-background-token-collector / agent | unavailable | unavailable | unavailable | 0 | unavailable | unavailable | unavailable | unavailable | stopped |
| docs/tasks/2026-12-04-background-token-collector / compaction | claude-opus-5-5 | high | unavailable | 1 | 2213 | 8035 | 358541 | 3145 | request_observations |
| docs/tasks/2026-12-04-background-token-collector / unattributed | claude-haiku-5-5 | medium | unavailable | 2 | 5505 | 36 | 0 | 0 | request_observations |
| docs/tasks/2026-12-04-background-token-collector / unattributed | claude-opus-5-5 | high | unavailable | 11 | 5566 | 341 | 2315220 | 1912 | request_observations |
| docs/tasks/2026-12-04-background-token-collector / unattributed | claude-opus-5-5 | high | unavailable | 135 | 310 | 228284 | 23901369 | 487341 | request_observations |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a0baf2599c8db41cb: No per-request token telemetry captured; token values are unavailable.
- a0baf2599c8db41cb: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a198ec574a228befa: No per-request token telemetry captured; token values are unavailable.
- a198ec574a228befa: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a2ade874c5260aa69: No per-request token telemetry captured; token values are unavailable.
- a2ade874c5260aa69: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a3c43303b2082f5c2: No per-request token telemetry captured; token values are unavailable.
- a3c43303b2082f5c2: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a424280f6bbc5ef26: No per-request token telemetry captured; token values are unavailable.
- a424280f6bbc5ef26: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a44ce3e5a860562fc: No per-request token telemetry captured; token values are unavailable.
- a44ce3e5a860562fc: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a55bc2b568897b3ee: No per-request token telemetry captured; token values are unavailable.
- a55bc2b568897b3ee: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a5dda12d929b15dea: No per-request token telemetry captured; token values are unavailable.
- a5dda12d929b15dea: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a6839934900b43621: No per-request token telemetry captured; token values are unavailable.
- a6839934900b43621: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a7cad669082e0bebc: No per-request token telemetry captured; token values are unavailable.
- a7cad669082e0bebc: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aaeb6fca1bf7fed7d: No per-request token telemetry captured; token values are unavailable.
- aaeb6fca1bf7fed7d: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ab574188fb6956855: No per-request token telemetry captured; token values are unavailable.
- ab574188fb6956855: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ad5c45e04524e6af8: No per-request token telemetry captured; token values are unavailable.
- ad5c45e04524e6af8: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aee8eae040ac3ae74: No per-request token telemetry captured; token values are unavailable.
- aee8eae040ac3ae74: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
