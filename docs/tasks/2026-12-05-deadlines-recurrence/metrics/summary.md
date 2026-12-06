# Agent execution and token snapshot

Generated: 2026-12-06T06:12:43.132Z. Report: a84af5c1-2ed9-4f59-b7ae-19b3a1f6e4e5. **Provisional.**

Observed API requests: 1569. Total tokens with all fields present: 294760743.

Observed event span: 43578766 ms. API-request time: 18276561 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-bug-investigator | claude-opus-5-5 | xhigh | unavailable | 51 | 104 | 39103 | 3325122 | 109937 | stopped | agent:custom |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-implementer | claude-opus-5-5 | high | 890287 | 64 | 134 | 49953 | 6442960 | 634938 | stopped | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-implementer | claude-opus-5-5 | high | 3705337 | 217 | 3849 | 291438 | 34186019 | 2079975 | stopped | agent:custom |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-plan-critic | claude-opus-5-5 | xhigh | 918717 | 18 | 38 | 93930 | 1620894 | 414240 | stopped | agent:custom |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-docs-updater | claude-sonnet-5-5 | medium | 668106 | 47 | 102 | 106169 | 7086747 | 1307326 | stopped | agent:custom |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-test-writer | claude-sonnet-5-5 | high | 5875925 | 281 | 10393 | 416172 | 49606026 | 3282031 | stopped | agent:custom |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-planner | claude-opus-5-5 | high | 1007515 | 34 | 72 | 97651 | 3569691 | 709810 | stopped | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence / dayflow-code-reviewer | claude-opus-5-5 | xhigh | 2613817 | 139 | 3307 | 237780 | 25401807 | 2778328 | stopped | agent:custom |
| docs/tasks/2026-12-05-deadlines-recurrence / compaction | claude-opus-5-5 | high | unavailable | 4 | 16068 | 28344 | 1456936 | 1029 | request_observations | compact |
| docs/tasks/2026-12-05-deadlines-recurrence / coordinator | claude-opus-5-5 | high | unavailable | 690 | 1504 | 591962 | 142316050 | 1716372 | request_observations | sdk |
| docs/tasks/2026-12-05-deadlines-recurrence / unattributed | claude-haiku-5-5 | medium | unavailable | 3 | 7417 | 72 | 0 | 0 | request_observations | generate_session_title |
| docs/tasks/2026-12-05-deadlines-recurrence / unattributed | claude-opus-5-5 | high | unavailable | 21 | 10626 | 111 | 4703727 | 4479 | request_observations | prompt_suggestion |

## Unidentified lifecycle observations

30 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a0b935b3b88f0100f | 2026-12-05T22:38:02.785Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a1e83ef3a093f650e | 2026-12-05T19:01:54.849Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a260b48b3d97d6ba8 | 2026-12-05T21:45:31.125Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a28742cc39cbc5e17 | 2026-12-05T19:39:38.697Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a2e09d7c57570b5a6 | 2026-12-05T18:08:12.384Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a36b96ba5d186724c | 2026-12-05T18:55:29.005Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a3d944ece265b5fb4 | 2026-12-05T22:18:13.823Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a3fbf2c8f59df722a | 2026-12-05T22:41:28.616Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a40943e9880b55577 | 2026-12-05T21:31:20.314Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a49276e716dde9681 | 2026-12-05T20:30:23.640Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a551d2edb43d10e71 | 2026-12-05T20:28:22.244Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a56ec6993908e1157 | 2026-12-06T05:49:20.554Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a58cedb839b8136fe | 2026-12-05T20:39:12.036Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a6ad38ad9a12e3f56 | 2026-12-05T19:56:00.679Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a6d60b9f792d2a28e | 2026-12-05T19:41:44.336Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a749450f4fc746a01 | 2026-12-05T20:15:00.556Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a77e79f3346bc6bad | 2026-12-05T20:48:25.857Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a86a7c975a282fe0b | 2026-12-05T18:46:47.990Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a959377a20f36b749 | 2026-12-05T22:11:21.949Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a9954ae87a43ef798 | 2026-12-05T21:47:33.294Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a9a4db8debc8e8a20 | 2026-12-05T22:15:24.560Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | a9e533ac32d751a81 | 2026-12-05T20:36:05.722Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | aa257ec5f5c65ab5b | 2026-12-05T21:51:49.238Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | aa6364cc8d0b6cd9b | 2026-12-05T18:43:56.142Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | aa6b6bc58b7e82aec | 2026-12-05T23:03:33.098Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | aa7bd978b84b14219 | 2026-12-05T20:34:15.124Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | aa818e9b228cbd8be | 2026-12-05T20:05:12.823Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | ad2a4c96978f91160 | 2026-12-06T05:27:00.447Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | ae5e1a8c5562261f2 | 2026-12-05T22:40:06.773Z | unavailable |
| docs/tasks/2026-12-05-deadlines-recurrence | 03fddde0-4698-4d98-94bb-550a1948fe45 | aea23500ac4de67cf | 2026-12-05T22:08:17.157Z | unavailable |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a0b935b3b88f0100f: No per-request token telemetry captured; token values are unavailable.
- a0b935b3b88f0100f: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a11a6ffd474954005: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a1e83ef3a093f650e: No per-request token telemetry captured; token values are unavailable.
- a1e83ef3a093f650e: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a260b48b3d97d6ba8: No per-request token telemetry captured; token values are unavailable.
- a260b48b3d97d6ba8: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a28742cc39cbc5e17: No per-request token telemetry captured; token values are unavailable.
- a28742cc39cbc5e17: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a2e09d7c57570b5a6: No per-request token telemetry captured; token values are unavailable.
- a2e09d7c57570b5a6: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a36b96ba5d186724c: No per-request token telemetry captured; token values are unavailable.
- a36b96ba5d186724c: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a3d944ece265b5fb4: No per-request token telemetry captured; token values are unavailable.
- a3d944ece265b5fb4: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a3fbf2c8f59df722a: No per-request token telemetry captured; token values are unavailable.
- a3fbf2c8f59df722a: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a40943e9880b55577: No per-request token telemetry captured; token values are unavailable.
- a40943e9880b55577: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a49276e716dde9681: No per-request token telemetry captured; token values are unavailable.
- a49276e716dde9681: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a551d2edb43d10e71: No per-request token telemetry captured; token values are unavailable.
- a551d2edb43d10e71: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a56ec6993908e1157: No per-request token telemetry captured; token values are unavailable.
- a56ec6993908e1157: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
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
- a959377a20f36b749: No per-request token telemetry captured; token values are unavailable.
- a959377a20f36b749: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a9954ae87a43ef798: No per-request token telemetry captured; token values are unavailable.
- a9954ae87a43ef798: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a9a4db8debc8e8a20: No per-request token telemetry captured; token values are unavailable.
- a9a4db8debc8e8a20: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a9e533ac32d751a81: No per-request token telemetry captured; token values are unavailable.
- a9e533ac32d751a81: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aa257ec5f5c65ab5b: No per-request token telemetry captured; token values are unavailable.
- aa257ec5f5c65ab5b: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aa6364cc8d0b6cd9b: No per-request token telemetry captured; token values are unavailable.
- aa6364cc8d0b6cd9b: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aa6b6bc58b7e82aec: No per-request token telemetry captured; token values are unavailable.
- aa6b6bc58b7e82aec: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aa7bd978b84b14219: No per-request token telemetry captured; token values are unavailable.
- aa7bd978b84b14219: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aa818e9b228cbd8be: No per-request token telemetry captured; token values are unavailable.
- aa818e9b228cbd8be: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ad2a4c96978f91160: No per-request token telemetry captured; token values are unavailable.
- ad2a4c96978f91160: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ae5e1a8c5562261f2: No per-request token telemetry captured; token values are unavailable.
- ae5e1a8c5562261f2: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- aea23500ac4de67cf: No per-request token telemetry captured; token values are unavailable.
- aea23500ac4de67cf: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
