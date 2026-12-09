# Agent execution and token snapshot

Generated: 2026-12-09T16:13:13.411Z. Report: b50a429a-976b-4cc5-ac0b-47a47940c8b8. **Provisional.**

Observed API requests: 177. Total tokens with all fields present: 22940442.

Observed event span: 2767144 ms. API-request time: 1207944 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-09-pilot-new-profile-version / kordrun:code-reviewer | claude-opus-5-5 | xhigh | unavailable | 47 | 98 | 23539 | 3972247 | 303908 | stopped | agent:custom |
| docs/tasks/2026-12-09-pilot-new-profile-version / kordrun:implementer | claude-opus-5-5 | high | 695078 | 48 | 98 | 24139 | 3199860 | 212076 | stopped | agent:custom |
| docs/tasks/2026-12-09-pilot-new-profile-version / coordinator | claude-opus-5-5 | high | unavailable | 82 | 180 | 57871 | 14908544 | 237882 | request_observations | sdk |

## Dispatch profiles

Configured values come from the recorded profile evidence. "To send" values are runtime-computed; maxTurns and full model IDs are installed-definition-file values read from disk. Sent values are the Agent call input observed by the hook. Observed models and request effort come from telemetry; stop-hook effort is shown separately. Observed requests are not proof of cap enforcement. Telemetry is attributed to a dispatch only when its runtime ID belongs to that dispatch alone; a runtime ID used by several dispatches (an original call and its resumes) or by a resume is reported once under Shared runtime telemetry and is never split by dispatch or time. Several activations under one runtime ID, such as an automatic continuation without a dispatch record, are likewise reported once there and never split by activation or time. Unknown means not attributable.

| Dispatch | Worker | Mode | Role | Config record | Configured | To send (runtime-computed) | Installed definition file | Sent (hook) | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Outcome |
| --- | --- | --- | --- | ---: | --- | --- | --- | --- | --- | --- | --- | ---: | --- |
| D001 | W-implementer | new | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | model opus (parameter), effort high (parameter), maxTurns 80 (installed definition file) | model opus, effort high, maxTurns 80 | model opus, effort high | unknown | unknown | unknown | unknown | completed |
| D002 | W-reviewer | new | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | model opus (parameter), effort xhigh (parameter), maxTurns 40 (installed definition file) | model opus, effort xhigh, maxTurns 40 | model opus, effort xhigh | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D003 | W-reviewer | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D002 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D004 | W-implementer | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D001 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D005 | W-reviewer | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D002 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |

| Dispatch | Sent vs prescribed: model | Sent vs prescribed: effort | Observed vs expected model | Prescribed vs observed request effort | Warnings, reason and notes |
| --- | --- | --- | --- | --- | --- |
| D001 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D004; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D002 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D003, D005; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D003 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D002, D005; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D004 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D001; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D005 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D002, D003; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |

### Shared runtime telemetry

Each runtime row below is used by several dispatches, by a resume or by several activations (for example an automatic continuation). Its values are counted once and are not split by dispatch, activation or time; activations are task-wide, requests follow the export scope; a recorded dispatch or result does not establish what ran.

| Runtime ID | Dispatches | In scope | Activations | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Hook configured |
| --- | --- | --- | ---: | --- | --- | --- | ---: | --- |
| a843ee1fd23ca7684 | D001, D004 | D001, D004 | 2 | claude-opus-5-5 | high | high | 48 | model opus, effort high |
| a44db2e88bfa2a961 | D002, D003, D005 | D002, D003, D005 | 3 | claude-opus-5-5 | xhigh | xhigh | 47 | model opus, effort xhigh |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- a44db2e88bfa2a961: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
