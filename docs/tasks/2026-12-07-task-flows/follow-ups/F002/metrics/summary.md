# Agent execution and token snapshot

Generated: 2026-12-07T22:16:08.146Z. Report: 43f6ba25-18a2-4606-b7cf-d85a8667ccf7. **Provisional.**

Follow-up: F002. Window [2026-12-07T21:22:07.140Z, 2026-12-07T22:16:02.880Z). Recorded elapsed: 3235740 ms. **Observed window only; not exact round attribution or active time.**

Observed API requests: 193. Total tokens with all fields present: 45817706.

Observed event span: 3226104 ms. API-request time: 1623097 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-07-task-flows / agent | claude-sonnet-5-5 | medium | unavailable | 9 | 22 | 5887 | 1099225 | 138107 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-opus-5-5 | xhigh | unavailable | 18 | 38 | 19363 | 4672568 | 616938 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-opus-5-5 | high | unavailable | 26 | 60 | 16413 | 5111691 | 442928 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-sonnet-5-5 | high | unavailable | 26 | 56 | 26487 | 5076239 | 441319 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / compaction | claude-opus-5-5 | high | unavailable | 1 | 2332 | 6451 | 364949 | 977 | request_observations | compact |
| docs/tasks/2026-12-07-task-flows / coordinator | claude-opus-5-5 | high | unavailable | 109 | 234 | 63244 | 26252775 | 216880 | request_observations | sdk |
| docs/tasks/2026-12-07-task-flows / unattributed | claude-opus-5-5 | high | unavailable | 4 | 2750 | 162 | 1239169 | 442 | request_observations | prompt_suggestion |

## Dispatch profiles

Configured values come from the recorded profile evidence. "To send" values are runtime-computed; maxTurns and full model IDs are installed-definition-file values read from disk. Sent values are the Agent call input observed by the hook. Observed models and request effort come from telemetry; stop-hook effort is shown separately. Observed requests are not proof of cap enforcement. Telemetry is attributed to a dispatch only when its runtime ID belongs to that dispatch alone; a runtime ID used by several dispatches (an original call and its resumes) or by a resume is reported once under Shared runtime telemetry and is never split by dispatch or time. Several activations under one runtime ID, such as an automatic continuation without a dispatch record, are likewise reported once there and never split by activation or time. Unknown means not attributable.

| Dispatch | Worker | Mode | Role | Config record | Configured | To send (runtime-computed) | Installed definition file | Sent (hook) | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Outcome |
| --- | --- | --- | --- | ---: | --- | --- | --- | --- | --- | --- | --- | ---: | --- |
| D042 | W-test | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D012 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D043 | A | new | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | model opus (parameter), effort high (parameter), maxTurns 80 (installed definition file) | model opus, effort high, maxTurns 80 | unknown | unknown | unknown | unknown | unknown | cancelled |
| D044 | W-impl-A | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D006 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D045 | W-impl-A | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D006 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D046 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D018 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D047 | W-docs | resume | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume); in effect from D019 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D048 | W-test | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D012 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D049 | W-docs | resume | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume); in effect from D019 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D050 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D018 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |

| Dispatch | Sent vs prescribed: model | Sent vs prescribed: effort | Observed vs expected model | Prescribed vs observed request effort | Warnings, reason and notes |
| --- | --- | --- | --- | --- | --- |
| D042 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D012, D015, D017, D030, D034, D048; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D043 | unknown (no attributable telemetry) | unknown (no attributable telemetry) | unknown (no attributable telemetry) | unknown (no attributable telemetry) | runtime ID not recorded; observations cannot be joined |
| D044 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D008, D011, D013, D021, D026, D031, D038, D045; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D045 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D008, D011, D013, D021, D026, D031, D038, D044; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D046 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D018, D020, D025, D029, D035, D040, D050; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D047 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D019, D028, D036, D041, D049; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D048 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D012, D015, D017, D030, D034, D042; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D049 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D019, D028, D036, D041, D047; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D050 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D018, D020, D025, D029, D035, D040, D046; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |

### Shared runtime telemetry

Each runtime row below is used by several dispatches, by a resume or by several activations (for example an automatic continuation). Its values are counted once and are not split by dispatch, activation or time; activations are task-wide, requests follow the export scope; a recorded dispatch or result does not establish what ran.

| Runtime ID | Dispatches | In scope | Activations | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Hook configured |
| --- | --- | --- | ---: | --- | --- | --- | ---: | --- |
| a12f1ee1c47c2483a | D006, D007, D008, D011, D013, D021, D026, D031, D038, D044, D045 | D044, D045 | unknown | claude-opus-5-5 | high | not observed | 26 | model none, effort none |
| adb6f797408241751 | D012, D015, D017, D030, D034, D042, D048 | D042, D048 | unknown | claude-sonnet-5-5 | high | not observed | 26 | model none, effort none |
| a0d23a474a20c69a1 | D018, D020, D025, D029, D035, D040, D046, D050 | D046, D050 | unknown | claude-opus-5-5 | xhigh | not observed | 18 | model none, effort none |
| a00037416d355843f | D019, D028, D036, D041, D047, D049 | D047, D049 | unknown | claude-sonnet-5-5 | medium | not observed | 9 | model none, effort none |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- Follow-up F002: observed requests in the recorded window for explicitly bound parent sessions. This is not exact per-round attribution or active work time.
- Entry requests, boundary-crossing calls, clock differences and delayed/missing telemetry limit this window. Late observations use their event timestamp; missing timestamps are excluded. Cumulative task totals remain authoritative observed totals.
- a00037416d355843f: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a0d23a474a20c69a1: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a12f1ee1c47c2483a: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- adb6f797408241751: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
