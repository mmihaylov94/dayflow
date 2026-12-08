# Agent execution and token snapshot

Generated: 2026-12-08T15:39:25.155Z. Report: 8cc1fa09-11d9-44cd-b383-27bdd5d745d6. **Provisional.**

Follow-up: F001. Window [2026-12-08T11:11:00.992Z, 2026-12-08T15:39:17.167Z). Recorded elapsed: 16096175 ms. **Observed window only; not exact round attribution or active time.**

Observed API requests: 457. Total tokens with all fields present: 79605292.

Observed event span: 16084762 ms. API-request time: 4670269 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:docs-updater | claude-sonnet-5-5 | medium | 62050 | 10 | 24 | 9181 | 1192635 | 313483 | stopped | agent:custom |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:code-reviewer | claude-opus-5-5 | xhigh | 1047928 | 49 | 3566 | 96330 | 7209721 | 797576 | stopped | agent:custom |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:implementer | claude-opus-5-5 | high | 4231439 | 133 | 3470 | 118071 | 19282173 | 921359 | stopped | agent:custom |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:test-writer | claude-sonnet-5-5 | high | 6912062 | 90 | 5177 | 100888 | 10711866 | 1006565 | stopped | agent:custom |
| docs/tasks/2026-12-08-planner-shortcuts / compaction | claude-opus-5-5 | high | unavailable | 1 | 4000 | 7594 | 362861 | 2116 | request_observations | compact |
| docs/tasks/2026-12-08-planner-shortcuts / coordinator | claude-opus-5-5 | high | unavailable | 174 | 392 | 139342 | 37001192 | 315710 | request_observations | sdk |

## Unidentified lifecycle observations

4 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-08-planner-shortcuts | d8d7b0d7-1592-4971-b160-a3946102d05f | a68d7b0aecdc5950a | 2026-12-08T14:39:43.854Z | unavailable |
| docs/tasks/2026-12-08-planner-shortcuts | d8d7b0d7-1592-4971-b160-a3946102d05f | acda99dbcdb1beb67 | 2026-12-08T14:39:18.266Z | unavailable |
| docs/tasks/2026-12-08-planner-shortcuts | d8d7b0d7-1592-4971-b160-a3946102d05f | acfcbc19c572d9a6f | 2026-12-08T11:44:56.743Z | unavailable |
| docs/tasks/2026-12-08-planner-shortcuts | d8d7b0d7-1592-4971-b160-a3946102d05f | adca360ca588d37e4 | 2026-12-08T12:24:25.041Z | unavailable |

## Dispatch profiles

Configured values come from the recorded profile evidence. "To send" values are runtime-computed; maxTurns and full model IDs are installed-definition-file values read from disk. Sent values are the Agent call input observed by the hook. Observed models and request effort come from telemetry; stop-hook effort is shown separately. Observed requests are not proof of cap enforcement. Telemetry is attributed to a dispatch only when its runtime ID belongs to that dispatch alone; a runtime ID used by several dispatches (an original call and its resumes) or by a resume is reported once under Shared runtime telemetry and is never split by dispatch or time. Several activations under one runtime ID, such as an automatic continuation without a dispatch record, are likewise reported once there and never split by activation or time. Unknown means not attributable.

| Dispatch | Worker | Mode | Role | Config record | Configured | To send (runtime-computed) | Installed definition file | Sent (hook) | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Outcome |
| --- | --- | --- | --- | ---: | --- | --- | --- | --- | --- | --- | --- | ---: | --- |
| D017 | W-tests | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D006 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D018 | W-impl | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D005 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D019 | W-tests | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D006 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D020 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D010 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D021 | W-impl | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D005 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D022 | W-tests | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D006 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D023 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D010 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D024 | W-docs | resume | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume); in effect from D011 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D025 | W-impl | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D005 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D026 | W-tests | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D006 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D027 | W-docs | resume | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume); in effect from D011 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |

| Dispatch | Sent vs prescribed: model | Sent vs prescribed: effort | Observed vs expected model | Prescribed vs observed request effort | Warnings, reason and notes |
| --- | --- | --- | --- | --- | --- |
| D017 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D009, D014, D019, D022, D026; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D018 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D005, D008, D013, D021, D025; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D019 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D009, D014, D017, D022, D026; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D020 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D010, D012, D016, D023; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D021 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D005, D008, D013, D018, D025; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D022 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D009, D014, D017, D019, D026; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D023 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D010, D012, D016, D020; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D024 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D011, D015, D027; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D025 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D005, D008, D013, D018, D021; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D026 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D009, D014, D017, D019, D022; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D027 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D011, D015, D024; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |

### Shared runtime telemetry

Each runtime row below is used by several dispatches, by a resume or by several activations (for example an automatic continuation). Its values are counted once and are not split by dispatch, activation or time; activations are task-wide, requests follow the export scope; a recorded dispatch or result does not establish what ran.

| Runtime ID | Dispatches | In scope | Activations | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Hook configured |
| --- | --- | --- | ---: | --- | --- | --- | ---: | --- |
| a9d50da2da5231445 | D005, D008, D013, D018, D021, D025 | D018, D021, D025 | 8 | claude-opus-5-5 | high | high | 133 | model opus, effort high |
| af718629bfa55adf5 | D006, D007, D009, D014, D017, D019, D022, D026 | D017, D019, D022, D026 | 16 | claude-sonnet-5-5 | high | high | 90 | model sonnet, effort high |
| a9bac42c674efdb9d | D010, D012, D016, D020, D023 | D020, D023 | 5 | claude-opus-5-5 | xhigh | xhigh | 49 | model opus, effort xhigh |
| a293f70a86439fc82 | D011, D015, D024, D027 | D024, D027 | 4 | claude-sonnet-5-5 | medium | medium | 10 | model sonnet, effort medium |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- Follow-up F001: observed requests in the recorded window for explicitly bound parent sessions. This is not exact per-round attribution or active work time.
- Entry requests, boundary-crossing calls, clock differences and delayed/missing telemetry limit this window. Late observations use their event timestamp; missing timestamps are excluded. Cumulative task totals remain authoritative observed totals.
- a68d7b0aecdc5950a: No per-request token telemetry captured; token values are unavailable.
- a68d7b0aecdc5950a: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- acda99dbcdb1beb67: No per-request token telemetry captured; token values are unavailable.
- acda99dbcdb1beb67: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- acfcbc19c572d9a6f: No per-request token telemetry captured; token values are unavailable.
- acfcbc19c572d9a6f: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- adca360ca588d37e4: No per-request token telemetry captured; token values are unavailable.
- adca360ca588d37e4: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
