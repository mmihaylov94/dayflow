# Agent execution and token snapshot

Generated: 2026-12-05T17:22:03.205Z. Report: 82906cdc-73a4-4003-bb23-9af2b6d60ca6. **Provisional.**

Observed API requests: 1118. Total tokens with all fields present: 183829894.

Observed event span: 21645362 ms. API-request time: 11850577 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-05-android-redesign / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 1221236 | 56 | 120 | 112159 | 9790021 | 1069971 | stopped | unavailable |
| docs/tasks/2026-12-05-android-redesign / dayflow-docs-updater | claude-sonnet-5-5 | medium | 74718 | 11 | 24 | 11311 | 327910 | 97036 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-test-writer | claude-sonnet-5-5 | high | 472530 | 24 | 56 | 19353 | 989683 | 177397 | stopped | unavailable |
| docs/tasks/2026-12-05-android-redesign / dayflow-plan-critic | claude-opus-5-5 | xhigh | 286149 | 5 | 10 | 28987 | 124802 | 56421 | stopped | unavailable |
| docs/tasks/2026-12-05-android-redesign / dayflow-planner | claude-opus-5-5 | high | 339209 | 20 | 42 | 32896 | 1016830 | 188557 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-implementer | claude-opus-5-5 | high | unavailable | 129 | 266 | 105121 | 21781750 | 815243 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / compaction | claude-opus-5-5 | high | unavailable | 2 | 7559 | 11085 | 615972 | 314 | request_observations | compact |
| docs/tasks/2026-12-05-android-redesign / coordinator | claude-opus-5-5 | high | unavailable | 253 | 544 | 187274 | 53031669 | 563711 | request_observations | sdk |
| docs/tasks/2026-12-05-android-redesign / unattributed | claude-haiku-5-5 | medium | unavailable | 2 | 4059 | 47 | 0 | 0 | request_observations | generate_session_title |
| docs/tasks/2026-12-05-android-redesign / unattributed | claude-opus-5-5 | high | unavailable | 10 | 5060 | 154 | 1964353 | 2128 | request_observations | prompt_suggestion |
| docs/tasks/2026-12-05-android-redesign / dayflow-implementer | claude-opus-5-5 | high | 3204920 | 74 | 148 | 32603 | 5554419 | 204914 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-test-writer | claude-sonnet-5-5 | high | 2465185 | 76 | 158 | 83192 | 13088263 | 255432 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-planner | claude-opus-5-5 | high | 431073 | 17 | 34 | 42098 | 927502 | 105610 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-docs-updater | claude-sonnet-5-5 | medium | 47287 | 7 | 14 | 6932 | 233113 | 51831 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-plan-critic | claude-opus-5-5 | xhigh | 305986 | 5 | 10 | 30686 | 81225 | 48433 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 759950 | 47 | 98 | 66163 | 5783097 | 590229 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / coordinator | claude-opus-5-5 | high | unavailable | 99 | 222 | 107211 | 16859707 | 256811 | request_observations | sdk |
| docs/tasks/2026-12-05-android-redesign / unattributed | claude-haiku-5-5 | medium | unavailable | 1 | 1558 | 31 | 0 | 0 | request_observations | generate_session_title |
| docs/tasks/2026-12-05-android-redesign / unattributed | claude-opus-5-5 | high | unavailable | 3 | 1518 | 95 | 644953 | 190 | request_observations | prompt_suggestion |
| docs/tasks/2026-12-05-android-redesign / dayflow-test-writer | claude-sonnet-5-5 | high | 291324 | 9 | 20 | 5426 | 133540 | 45547 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-implementer | claude-opus-5-5 | high | 283569 | 22 | 50 | 20815 | 802861 | 157831 | stopped | unavailable |
| docs/tasks/2026-12-05-android-redesign / dayflow-docs-updater | claude-sonnet-5-5 | medium | 48484 | 8 | 16 | 3988 | 118578 | 21648 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 728189 | 40 | 84 | 65686 | 4135095 | 176646 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-planner | claude-opus-5-5 | high | 164601 | 9 | 18 | 15245 | 202400 | 41360 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / dayflow-plan-critic | claude-opus-5-5 | xhigh | 260143 | 6 | 12 | 26157 | 152646 | 46922 | stopped | agent:custom |
| docs/tasks/2026-12-05-android-redesign / compaction | claude-opus-5-5 | high | unavailable | 1 | 2062 | 5575 | 334960 | 615 | request_observations | compact |
| docs/tasks/2026-12-05-android-redesign / coordinator | claude-opus-5-5 | high | unavailable | 171 | 370 | 114613 | 36277861 | 301389 | request_observations | sdk |
| docs/tasks/2026-12-05-android-redesign / unattributed | claude-haiku-5-5 | medium | unavailable | 2 | 3291 | 47 | 0 | 0 | request_observations | generate_session_title |
| docs/tasks/2026-12-05-android-redesign / unattributed | claude-opus-5-5 | high | unavailable | 9 | 4554 | 107 | 2410254 | 3210 | request_observations | prompt_suggestion |

## Unidentified lifecycle observations

26 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a005d628b6746837c | 2026-12-05T13:04:48.417Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a296ab7b05b699e24 | 2026-12-05T12:40:36.158Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a440e11a57653efc4 | 2026-12-05T12:38:35.581Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a468ce10b6d5732e8 | 2026-12-05T13:05:28.769Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a7427c51d717213c4 | 2026-12-05T12:41:04.140Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a7a2e097ae67d4a25 | 2026-12-05T11:42:40.437Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | a9fa3f63197d5fc56 | 2026-12-05T13:13:53.706Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | abbf2efa9868c6ee3 | 2026-12-05T14:55:57.970Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | ac7762c140db4a56b | 2026-12-05T11:40:15.896Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | ac9362ff23ad69bd9 | 2026-12-05T13:16:56.609Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | ae986e3e79a6142a6 | 2026-12-05T13:08:35.013Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 2e2a60a0-fed0-422f-8800-c58e913b2557 | af08a908c0632358a | 2026-12-05T14:01:18.190Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 31d47a64-fd0f-4121-a6ab-b1fd42882615 | a1fd1fcf95ca8ee10 | 2026-12-05T16:51:17.961Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 31d47a64-fd0f-4121-a6ab-b1fd42882615 | a3d86cc65d88fb1fc | 2026-12-05T17:11:17.936Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | 31d47a64-fd0f-4121-a6ab-b1fd42882615 | a9fa91c034a809197 | 2026-12-05T16:55:24.984Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | ed21d8c1-89a9-472d-8791-7a930fd67d43 | a1ed664177ccdee53 | 2026-12-05T15:53:52.580Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | ed21d8c1-89a9-472d-8791-7a930fd67d43 | a2f4c925013605b99 | 2026-12-05T14:07:38.460Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | ed21d8c1-89a9-472d-8791-7a930fd67d43 | a5225f33d740e8ba7 | 2026-12-05T14:33:23.245Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | ed21d8c1-89a9-472d-8791-7a930fd67d43 | a535c6d2e7c533211 | 2026-12-05T14:53:19.232Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | ed21d8c1-89a9-472d-8791-7a930fd67d43 | a72f2b0e4e816c636 | 2026-12-05T14:15:09.750Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | ed21d8c1-89a9-472d-8791-7a930fd67d43 | a7dd99aa34c278a92 | 2026-12-05T14:36:02.587Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | ed21d8c1-89a9-472d-8791-7a930fd67d43 | a80d1e9c446064f8e | 2026-12-05T14:59:15.647Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | ed21d8c1-89a9-472d-8791-7a930fd67d43 | aa80e55a5ea85d227 | 2026-12-05T14:34:28.049Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | ed21d8c1-89a9-472d-8791-7a930fd67d43 | aaa7d11648eb0d5c3 | 2026-12-05T14:44:20.313Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | ed21d8c1-89a9-472d-8791-7a930fd67d43 | aace4e659c89f9011 | 2026-12-05T14:23:48.760Z | unavailable |
| docs/tasks/2026-12-05-android-redesign | ed21d8c1-89a9-472d-8791-7a930fd67d43 | ad6c3c8862a3cd699 | 2026-12-05T14:56:19.378Z | unavailable |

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
- a9fa3f63197d5fc56: No per-request token telemetry captured; token values are unavailable.
- a9fa3f63197d5fc56: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- abbf2efa9868c6ee3: No per-request token telemetry captured; token values are unavailable.
- abbf2efa9868c6ee3: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ac7762c140db4a56b: No per-request token telemetry captured; token values are unavailable.
- ac7762c140db4a56b: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ac9362ff23ad69bd9: No per-request token telemetry captured; token values are unavailable.
- ac9362ff23ad69bd9: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ae986e3e79a6142a6: No per-request token telemetry captured; token values are unavailable.
- ae986e3e79a6142a6: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af08a908c0632358a: No per-request token telemetry captured; token values are unavailable.
- af08a908c0632358a: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af363ab9fbfc4140e: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- a1fd1fcf95ca8ee10: No per-request token telemetry captured; token values are unavailable.
- a1fd1fcf95ca8ee10: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a3d86cc65d88fb1fc: No per-request token telemetry captured; token values are unavailable.
- a3d86cc65d88fb1fc: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a9fa91c034a809197: No per-request token telemetry captured; token values are unavailable.
- a9fa91c034a809197: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- a1ed664177ccdee53: No per-request token telemetry captured; token values are unavailable.
- a1ed664177ccdee53: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a2f4c925013605b99: No per-request token telemetry captured; token values are unavailable.
- a2f4c925013605b99: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a5225f33d740e8ba7: No per-request token telemetry captured; token values are unavailable.
- a5225f33d740e8ba7: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a535c6d2e7c533211: No per-request token telemetry captured; token values are unavailable.
- a535c6d2e7c533211: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a72f2b0e4e816c636: No per-request token telemetry captured; token values are unavailable.
- a72f2b0e4e816c636: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a7dd99aa34c278a92: No per-request token telemetry captured; token values are unavailable.
- a7dd99aa34c278a92: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a80d1e9c446064f8e: No per-request token telemetry captured; token values are unavailable.
- a80d1e9c446064f8e: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aa80e55a5ea85d227: No per-request token telemetry captured; token values are unavailable.
- aa80e55a5ea85d227: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aaa7d11648eb0d5c3: No per-request token telemetry captured; token values are unavailable.
- aaa7d11648eb0d5c3: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aace4e659c89f9011: No per-request token telemetry captured; token values are unavailable.
- aace4e659c89f9011: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ad6c3c8862a3cd699: No per-request token telemetry captured; token values are unavailable.
- ad6c3c8862a3cd699: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
