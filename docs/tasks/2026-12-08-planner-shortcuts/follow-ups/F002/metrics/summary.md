# Agent execution and token snapshot

Generated: 2026-12-08T19:56:56.548Z. Report: e72e5866-6faa-4a1e-806b-2f15ed542c62. **Provisional.**

Follow-up: F002. Window [2026-12-08T16:21:41.462Z, 2026-12-08T19:56:44.668Z). Recorded elapsed: 12903206 ms. **Observed window only; not exact round attribution or active time.**

Observed API requests: 354. Total tokens with all fields present: 72473277.

Observed event span: 12863339 ms. API-request time: 3458424 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:docs-updater | claude-sonnet-5-5 | medium | 76129 | 12 | 28 | 9978 | 1692704 | 348927 | stopped | agent:custom |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:code-reviewer | claude-opus-5-5 | xhigh | 947818 | 51 | 106 | 86132 | 10176653 | 497603 | stopped | agent:custom |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:implementer | claude-opus-5-5 | high | 822029 | 38 | 82 | 45532 | 9114748 | 819996 | stopped | agent:custom |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:test-writer | claude-sonnet-5-5 | high | 9187145 | 93 | 192 | 78242 | 20519453 | 732880 | stopped | unavailable |
| docs/tasks/2026-12-08-planner-shortcuts / compaction | claude-opus-5-5 | high | unavailable | 1 | 2174 | 8384 | 258899 | 6378 | request_observations | compact |
| docs/tasks/2026-12-08-planner-shortcuts / coordinator | claude-opus-5-5 | high | unavailable | 159 | 342 | 121219 | 27668127 | 284498 | request_observations | sdk |

## Unidentified lifecycle observations

1 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-08-planner-shortcuts | d8d7b0d7-1592-4971-b160-a3946102d05f | a5de0e013abe7e734 | 2026-12-08T18:07:03.205Z | unavailable |

## Dispatch profiles

Configured values come from the recorded profile evidence. "To send" values are runtime-computed; maxTurns and full model IDs are installed-definition-file values read from disk. Sent values are the Agent call input observed by the hook. Observed models and request effort come from telemetry; stop-hook effort is shown separately. Observed requests are not proof of cap enforcement. Telemetry is attributed to a dispatch only when its runtime ID belongs to that dispatch alone; a runtime ID used by several dispatches (an original call and its resumes) or by a resume is reported once under Shared runtime telemetry and is never split by dispatch or time. Several activations under one runtime ID, such as an automatic continuation without a dispatch record, are likewise reported once there and never split by activation or time. Unknown means not attributable.

| Dispatch | Worker | Mode | Role | Config record | Configured | To send (runtime-computed) | Installed definition file | Sent (hook) | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Outcome |
| --- | --- | --- | --- | ---: | --- | --- | --- | --- | --- | --- | --- | ---: | --- |
| D028 | W-tests | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D006 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D029 | W-impl | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D005 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D030 | W-impl | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D005 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D031 | W-tests | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D006 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D032 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D010 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D033 | W-impl | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D005 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D034 | W-tests | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D006 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D035 | W-docs | resume | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume); in effect from D011 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D036 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D010 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D037 | W-docs | resume | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume); in effect from D011 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |

| Dispatch | Sent vs prescribed: model | Sent vs prescribed: effort | Observed vs expected model | Prescribed vs observed request effort | Warnings, reason and notes |
| --- | --- | --- | --- | --- | --- |
| D028 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D009, D014, D017, D019, D022, D026, D031, D034; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D029 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D005, D008, D013, D018, D021, D025, D030, D033; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D030 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D005, D008, D013, D018, D021, D025, D029, D033; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D031 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D009, D014, D017, D019, D022, D026, D028, D034; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D032 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D010, D012, D016, D020, D023, D036; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D033 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D005, D008, D013, D018, D021, D025, D029, D030; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D034 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D009, D014, D017, D019, D022, D026, D028, D031; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D035 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D011, D015, D024, D027, D037; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D036 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D010, D012, D016, D020, D023, D032; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D037 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D011, D015, D024, D027, D035; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |

### Shared runtime telemetry

Each runtime row below is used by several dispatches, by a resume or by several activations (for example an automatic continuation). Its values are counted once and are not split by dispatch, activation or time; activations are task-wide, requests follow the export scope; a recorded dispatch or result does not establish what ran.

| Runtime ID | Dispatches | In scope | Activations | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Hook configured |
| --- | --- | --- | ---: | --- | --- | --- | ---: | --- |
| a9d50da2da5231445 | D005, D008, D013, D018, D021, D025, D029, D030, D033 | D029, D030, D033 | 11 | claude-opus-5-5 | high | high | 38 | model opus, effort high |
| af718629bfa55adf5 | D006, D007, D009, D014, D017, D019, D022, D026, D028, D031, D034 | D028, D031, D034 | 19 | claude-sonnet-5-5 | high | high | 93 | model sonnet, effort high |
| a9bac42c674efdb9d | D010, D012, D016, D020, D023, D032, D036 | D032, D036 | 7 | claude-opus-5-5 | xhigh | xhigh | 51 | model opus, effort xhigh |
| a293f70a86439fc82 | D011, D015, D024, D027, D035, D037 | D035, D037 | 6 | claude-sonnet-5-5 | medium | medium | 12 | model sonnet, effort medium |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- Follow-up F002: observed requests in the recorded window for explicitly bound parent sessions. This is not exact per-round attribution or active work time.
- Entry requests, boundary-crossing calls, clock differences and delayed/missing telemetry limit this window. Late observations use their event timestamp; missing timestamps are excluded. Cumulative task totals remain authoritative observed totals.
- a5de0e013abe7e734: No per-request token telemetry captured; token values are unavailable.
- a5de0e013abe7e734: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
