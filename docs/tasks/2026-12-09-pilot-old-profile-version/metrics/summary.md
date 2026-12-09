# Agent execution and token snapshot

Generated: 2026-12-09T16:22:06.696Z. Report: a5a49593-68a6-4b46-95ea-f8d5bab36216. **Provisional.**

Observed API requests: 261. Total tokens with all fields present: 26426640.

Observed event span: 3988709 ms. API-request time: 1888656 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-09-pilot-old-profile-version / kordrun:planner | claude-opus-5-5 | high | unavailable | 31 | 64 | 22322 | 1856956 | 96119 | stopped | agent:custom |
| docs/tasks/2026-12-09-pilot-old-profile-version / kordrun:implementer | claude-opus-5-5 | high | 548490 | 39 | 80 | 19629 | 1867918 | 149441 | stopped | agent:custom |
| docs/tasks/2026-12-09-pilot-old-profile-version / kordrun:test-writer | claude-sonnet-5-5 | high | 51637 | 10 | 22 | 7712 | 210765 | 71682 | stopped | agent:custom |
| docs/tasks/2026-12-09-pilot-old-profile-version / kordrun:code-reviewer | claude-opus-5-5 | xhigh | 349206 | 46 | 94 | 29930 | 3336526 | 239420 | stopped | agent:custom |
| docs/tasks/2026-12-09-pilot-old-profile-version / kordrun:docs-updater | claude-sonnet-5-5 | medium | 30913 | 5 | 10 | 3189 | 59608 | 27376 | stopped | agent:custom |
| docs/tasks/2026-12-09-pilot-old-profile-version / kordrun:plan-critic | claude-opus-5-5 | xhigh | unavailable | 26 | 54 | 18575 | 1089255 | 62847 | stopped | agent:custom |
| docs/tasks/2026-12-09-pilot-old-profile-version / coordinator | claude-opus-5-5 | high | unavailable | 104 | 224 | 74519 | 16954379 | 227924 | request_observations | sdk |

## Dispatch profiles

Configured values come from the recorded profile evidence. "To send" values are runtime-computed; maxTurns and full model IDs are installed-definition-file values read from disk. Sent values are the Agent call input observed by the hook. Observed models and request effort come from telemetry; stop-hook effort is shown separately. Observed requests are not proof of cap enforcement. Telemetry is attributed to a dispatch only when its runtime ID belongs to that dispatch alone; a runtime ID used by several dispatches (an original call and its resumes) or by a resume is reported once under Shared runtime telemetry and is never split by dispatch or time. Several activations under one runtime ID, such as an automatic continuation without a dispatch record, are likewise reported once there and never split by activation or time. Unknown means not attributable.

| Dispatch | Worker | Mode | Role | Config record | Configured | To send (runtime-computed) | Installed definition file | Sent (hook) | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Outcome |
| --- | --- | --- | --- | ---: | --- | --- | --- | --- | --- | --- | --- | ---: | --- |
| D001 | W-planner | new | kordrun:planner | 1 | model opus, effort high, maxTurns 30 | model opus (parameter), effort high (parameter), maxTurns 30 (installed definition file) | model opus, effort high, maxTurns 30 | model opus, effort high | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D002 | W-planner | resume | kordrun:planner | 1 | model opus, effort high, maxTurns 30 | nothing sent (resume); in effect from D001 | model opus, effort high, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D003 | W-critic | new | kordrun:plan-critic | 1 | model opus, effort xhigh, maxTurns 25 | model opus (parameter), effort xhigh (parameter), maxTurns 25 (installed definition file) | model opus, effort xhigh, maxTurns 25 | model opus, effort xhigh | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D004 | W-critic | resume | kordrun:plan-critic | 1 | model opus, effort xhigh, maxTurns 25 | nothing sent (resume); in effect from D003 | model opus, effort xhigh, maxTurns 25 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D005 | W-impl | new | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | model opus (parameter), effort high (parameter), maxTurns 80 (installed definition file) | model opus, effort high, maxTurns 80 | model opus, effort high | unknown | unknown | unknown | unknown | completed |
| D006 | W-tests | new | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | model sonnet (parameter), effort high (parameter), maxTurns 60 (installed definition file) | model sonnet, effort high, maxTurns 60 | model sonnet, effort high | unknown | unknown | unknown | unknown | completed |
| D007 | W-review | new | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | model opus (parameter), effort xhigh (parameter), maxTurns 40 (installed definition file) | model opus, effort xhigh, maxTurns 40 | model opus, effort xhigh | unknown | unknown | unknown | unknown | completed |
| D008 | W-docs | new | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | model sonnet (parameter), effort medium (parameter), maxTurns 30 (installed definition file) | model sonnet, effort medium, maxTurns 30 | model sonnet, effort medium | claude-sonnet-5-5 | medium | medium | 5 | completed |
| D009 | W-tests | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D006 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D010 | W-impl | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D005 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D011 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D007 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |

| Dispatch | Sent vs prescribed: model | Sent vs prescribed: effort | Observed vs expected model | Prescribed vs observed request effort | Warnings, reason and notes |
| --- | --- | --- | --- | --- | --- |
| D001 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D002; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D002 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D001; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D003 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D004; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D004 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D003; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D005 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D010; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D006 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D009; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D007 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D011; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D008 | sent as prescribed | sent as prescribed | consistent (alias family) | matches | none |
| D009 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D010 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D005; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D011 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D007; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |

### Shared runtime telemetry

Each runtime row below is used by several dispatches, by a resume or by several activations (for example an automatic continuation). Its values are counted once and are not split by dispatch, activation or time; activations are task-wide, requests follow the export scope; a recorded dispatch or result does not establish what ran.

| Runtime ID | Dispatches | In scope | Activations | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Hook configured |
| --- | --- | --- | ---: | --- | --- | --- | ---: | --- |
| a7b31609aa314afe0 | D001, D002 | D001, D002 | 2 | claude-opus-5-5 | high | high | 31 | model opus, effort high |
| af929ae1bd07ebdc9 | D003, D004 | D003, D004 | 2 | claude-opus-5-5 | xhigh | xhigh | 26 | model opus, effort xhigh |
| a94a82f2d1b65f97e | D005, D010 | D005, D010 | 2 | claude-opus-5-5 | high | high | 39 | model opus, effort high |
| aa2e943a53848a14f | D006, D009 | D006, D009 | 2 | claude-sonnet-5-5 | high | high | 10 | model sonnet, effort high |
| ac727727f589bc05e | D007, D011 | D007, D011 | 2 | claude-opus-5-5 | xhigh | xhigh | 46 | model opus, effort xhigh |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- a7b31609aa314afe0: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af929ae1bd07ebdc9: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
