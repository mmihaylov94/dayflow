# Agent execution and token snapshot

Generated: 2026-12-07T06:11:50.092Z. Report: 7aaeb8fa-1ab3-4921-9ca6-125f4b7a7e6e. **Provisional.**

Observed API requests: 975. Total tokens with all fields present: 187980650.

Observed event span: 43162543 ms. API-request time: 10482292 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-06-navigation-task-checklists / dayflow-plan-critic | claude-opus-5-5 | xhigh | 321446 | 4 | 8 | 32254 | 125411 | 76760 | stopped | agent:custom |
| docs/tasks/2026-12-06-navigation-task-checklists / dayflow-implementer | claude-opus-5-5 | high | unavailable | 138 | 2511 | 159513 | 24210879 | 629160 | stopped | agent:custom |
| docs/tasks/2026-12-06-navigation-task-checklists / dayflow-implementer | claude-opus-5-5 | high | unavailable | 108 | 2703 | 152097 | 19825535 | 650358 | stopped | agent:custom |
| docs/tasks/2026-12-06-navigation-task-checklists / dayflow-planner | claude-opus-5-5 | high | 1158378 | 30 | 64 | 121783 | 3751890 | 630180 | stopped | agent:custom |
| docs/tasks/2026-12-06-navigation-task-checklists / dayflow-docs-updater | claude-sonnet-5-5 | medium | unavailable | 45 | 94 | 115120 | 8950375 | 323982 | stopped | agent:custom |
| docs/tasks/2026-12-06-navigation-task-checklists / dayflow-test-writer | claude-sonnet-5-5 | high | unavailable | 270 | 6224 | 371094 | 48578018 | 1914626 | stopped | agent:custom |
| docs/tasks/2026-12-06-navigation-task-checklists / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 772687 | 71 | 148 | 64417 | 12643857 | 1002276 | stopped | agent:custom |
| docs/tasks/2026-12-06-navigation-task-checklists / compaction | claude-opus-5-5 | high | unavailable | 1 | 4411 | 6625 | 289782 | 0 | request_observations | compact |
| docs/tasks/2026-12-06-navigation-task-checklists / coordinator | claude-opus-5-5 | high | unavailable | 286 | 636 | 173577 | 58628904 | 566222 | request_observations | sdk |
| docs/tasks/2026-12-06-navigation-task-checklists / unattributed | claude-haiku-5-5 | medium | unavailable | 2 | 6995 | 244 | 0 | 0 | request_observations | generate_session_title |
| docs/tasks/2026-12-06-navigation-task-checklists / unattributed | claude-opus-5-5 | high | unavailable | 20 | 12533 | 167 | 3946692 | 2525 | request_observations | prompt_suggestion |

## Unidentified lifecycle observations

25 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a1f4a390ce786b277 | 2026-12-06T20:43:47.731Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a26e0dc781284f714 | 2026-12-07T05:12:43.613Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a367a4a711936f66a | 2026-12-07T05:15:07.561Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a492cc49f44a6d01b | 2026-12-07T04:55:47.839Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a4c26fb2c5dd1feae | 2026-12-06T19:38:29.434Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a4d61b0d19c0d0e6b | 2026-12-06T19:45:02.061Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a4efd563df166d3ca | 2026-12-07T04:50:10.370Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a5235197cb07bb303 | 2026-12-06T21:38:37.706Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a5b37bad8e67ac363 | 2026-12-07T05:03:18.126Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a61e0e1631bbfa4b0 | 2026-12-06T18:15:01.774Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a882b0df50164b5db | 2026-12-06T19:21:02.676Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a98fbd2d1393bb3f4 | 2026-12-06T19:09:03.930Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a9948c173fdffefa3 | 2026-12-06T20:03:34.037Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | a9d54ca296eb11294 | 2026-12-06T19:40:12.297Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | aa66f41b1e0e5d0df | 2026-12-06T18:30:34.377Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | aa880fd31c37738e7 | 2026-12-07T04:59:28.967Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | adae4ee6e7a25edf5 | 2026-12-07T05:03:46.133Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | addea397cbb8f14e5 | 2026-12-06T19:47:08.026Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | ae12ca9edf03b3d37 | 2026-12-07T05:00:23.118Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | ae4a59d263e4c7520 | 2026-12-06T19:39:46.885Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | ae61c41c7bdc034a9 | 2026-12-07T05:02:40.447Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | aeab6bdb66daf1b9e | 2026-12-06T19:35:58.934Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | af34584256df5bc21 | 2026-12-07T04:57:38.491Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | af45264535fced5b9 | 2026-12-06T19:35:25.282Z | unavailable |
| docs/tasks/2026-12-06-navigation-task-checklists | 6508f563-55ba-4055-be1c-0a04f063342e | af929ce30fbd37213 | 2026-12-06T18:41:27.326Z | unavailable |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a1f4a390ce786b277: No per-request token telemetry captured; token values are unavailable.
- a1f4a390ce786b277: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a26e0dc781284f714: No per-request token telemetry captured; token values are unavailable.
- a26e0dc781284f714: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a367a4a711936f66a: No per-request token telemetry captured; token values are unavailable.
- a367a4a711936f66a: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a492cc49f44a6d01b: No per-request token telemetry captured; token values are unavailable.
- a492cc49f44a6d01b: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a4c26fb2c5dd1feae: No per-request token telemetry captured; token values are unavailable.
- a4c26fb2c5dd1feae: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a4d61b0d19c0d0e6b: No per-request token telemetry captured; token values are unavailable.
- a4d61b0d19c0d0e6b: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a4efd563df166d3ca: No per-request token telemetry captured; token values are unavailable.
- a4efd563df166d3ca: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a5235197cb07bb303: No per-request token telemetry captured; token values are unavailable.
- a5235197cb07bb303: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a5b37bad8e67ac363: No per-request token telemetry captured; token values are unavailable.
- a5b37bad8e67ac363: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a61e0e1631bbfa4b0: No per-request token telemetry captured; token values are unavailable.
- a61e0e1631bbfa4b0: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a882b0df50164b5db: No per-request token telemetry captured; token values are unavailable.
- a882b0df50164b5db: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a98fbd2d1393bb3f4: No per-request token telemetry captured; token values are unavailable.
- a98fbd2d1393bb3f4: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a9948c173fdffefa3: No per-request token telemetry captured; token values are unavailable.
- a9948c173fdffefa3: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a9d54ca296eb11294: No per-request token telemetry captured; token values are unavailable.
- a9d54ca296eb11294: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aa66f41b1e0e5d0df: No per-request token telemetry captured; token values are unavailable.
- aa66f41b1e0e5d0df: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aa880fd31c37738e7: No per-request token telemetry captured; token values are unavailable.
- aa880fd31c37738e7: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aacd227522bbf547e: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ab0f1c8f932b551af: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ac7098b5888a170f8: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ad59d570ca8f847e4: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- adae4ee6e7a25edf5: No per-request token telemetry captured; token values are unavailable.
- adae4ee6e7a25edf5: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- addea397cbb8f14e5: No per-request token telemetry captured; token values are unavailable.
- addea397cbb8f14e5: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ae12ca9edf03b3d37: No per-request token telemetry captured; token values are unavailable.
- ae12ca9edf03b3d37: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ae4a59d263e4c7520: No per-request token telemetry captured; token values are unavailable.
- ae4a59d263e4c7520: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ae61c41c7bdc034a9: No per-request token telemetry captured; token values are unavailable.
- ae61c41c7bdc034a9: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aeab6bdb66daf1b9e: No per-request token telemetry captured; token values are unavailable.
- aeab6bdb66daf1b9e: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af34584256df5bc21: No per-request token telemetry captured; token values are unavailable.
- af34584256df5bc21: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af45264535fced5b9: No per-request token telemetry captured; token values are unavailable.
- af45264535fced5b9: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af929ce30fbd37213: No per-request token telemetry captured; token values are unavailable.
- af929ce30fbd37213: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
