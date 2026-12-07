# Agent execution and token snapshot

Generated: 2026-12-07T16:56:03.130Z. Report: 9a274be9-5370-4873-b813-55b34b2c7477. **Provisional.**

Observed API requests: 1362. Total tokens with all fields present: 275910463.

Observed event span: 20921162 ms. API-request time: 15479556 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-07-task-flows / agent | claude-sonnet-5-5 | medium | unavailable | 36 | 74 | 125189 | 6207293 | 562702 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-opus-5-5 | xhigh | unavailable | 79 | 4787 | 102309 | 13461525 | 871748 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-opus-5-5 | high | unavailable | 252 | 5728 | 308971 | 53118944 | 1672787 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-opus-5-5 | high | unavailable | 283 | 4606 | 322671 | 51762133 | 1287090 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-opus-5-5 | xhigh | unavailable | 16 | 32 | 40050 | 922405 | 99835 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-opus-5-5 | high | unavailable | 159 | 2428 | 156679 | 27938570 | 559970 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-sonnet-5-5 | high | unavailable | 132 | 268 | 149879 | 27917042 | 720428 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-opus-5-5 | high | unavailable | 39 | 84 | 74520 | 4038053 | 632290 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / compaction | claude-opus-5-5 | high | unavailable | 2 | 8277 | 19753 | 700612 | 328 | request_observations | compact |
| docs/tasks/2026-12-07-task-flows / coordinator | claude-opus-5-5 | high | unavailable | 362 | 802 | 317472 | 80706491 | 1078424 | request_observations | sdk |
| docs/tasks/2026-12-07-task-flows / unattributed | claude-haiku-5-5 | medium | unavailable | 2 | 6807 | 407 | 0 | 0 | request_observations | generate_session_title |

## Dispatch profiles

Configured values come from the recorded profile evidence. "To send" values are runtime-computed; maxTurns and full model IDs are installed-definition-file values read from disk. Sent values are the Agent call input observed by the hook. Observed models and request effort come from telemetry; stop-hook effort is shown separately. Observed requests are not proof of cap enforcement. Telemetry is attributed to a dispatch only when its runtime ID belongs to that dispatch alone; a runtime ID used by several dispatches (an original call and its resumes) or by a resume is reported once under Shared runtime telemetry and is never split by dispatch or time. Several activations under one runtime ID, such as an automatic continuation without a dispatch record, are likewise reported once there and never split by activation or time. Unknown means not attributable.

| Dispatch | Worker | Mode | Role | Config record | Configured | To send (runtime-computed) | Installed definition file | Sent (hook) | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Outcome |
| --- | --- | --- | --- | ---: | --- | --- | --- | --- | --- | --- | --- | ---: | --- |
| D001 | W-planner | new | kordrun:planner | 1 | model opus, effort high, maxTurns 30 | model opus (parameter), effort high (parameter), maxTurns 30 (installed definition file) | model opus, effort high, maxTurns 30 | not observed | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D002 | W-planner | resume | kordrun:planner | 1 | model opus, effort high, maxTurns 30 | nothing sent (resume); in effect from D001 | model opus, effort high, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D003 | W-planner | resume | kordrun:planner | 1 | model opus, effort high, maxTurns 30 | nothing sent (resume); in effect from D001 | model opus, effort high, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D004 | W-critic | new | kordrun:plan-critic | 1 | model opus, effort xhigh, maxTurns 25 | model opus (parameter), effort xhigh (parameter), maxTurns 25 (installed definition file) | model opus, effort xhigh, maxTurns 25 | not observed | claude-opus-5-5 | xhigh | not observed | 16 | completed |
| D005 | W-planner | resume | kordrun:planner | 1 | model opus, effort high, maxTurns 30 | nothing sent (resume); in effect from D001 | model opus, effort high, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D006 | W-impl-A | new | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | model opus (parameter), effort high (parameter), maxTurns 80 (installed definition file) | model opus, effort high, maxTurns 80 | not observed | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D007 | W-impl-A | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D006 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D008 | W-impl-A | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D006 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D009 | W-impl-B | new | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | model opus (parameter), effort high (parameter), maxTurns 80 (installed definition file) | model opus, effort high, maxTurns 80 | not observed | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D010 | W-impl-B | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D009 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D011 | W-impl-A | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D006 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D012 | W-test | new | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | model sonnet (parameter), effort high (parameter), maxTurns 60 (installed definition file) | model sonnet, effort high, maxTurns 60 | not observed | unknown | unknown | unknown | unknown | completed |
| D013 | W-impl-A | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D006 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D014 | W-impl-C | new | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | model opus (parameter), effort high (parameter), maxTurns 80 (installed definition file) | model opus, effort high, maxTurns 80 | not observed | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D015 | W-test | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D012 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D016 | W-impl-C | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D014 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D017 | W-test | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D012 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D018 | W-review | new | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | model opus (parameter), effort xhigh (parameter), maxTurns 40 (installed definition file) | model opus, effort xhigh, maxTurns 40 | not observed | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D019 | W-docs | new | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | model sonnet (parameter), effort medium (parameter), maxTurns 30 (installed definition file) | model sonnet, effort medium, maxTurns 30 | not observed | unknown | unknown | unknown | unknown | completed |
| D020 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D018 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D021 | W-impl-A | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D006 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D022 | W-impl-C | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D014 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D023 | W-impl-B | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D009 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D024 | W-impl-C | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D014 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D025 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D018 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D026 | W-impl-A | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D006 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D027 | W-impl-C | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D014 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D028 | W-docs | resume | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume); in effect from D019 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D029 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D018 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |

| Dispatch | Sent vs prescribed: model | Sent vs prescribed: effort | Observed vs expected model | Prescribed vs observed request effort | Warnings, reason and notes |
| --- | --- | --- | --- | --- | --- |
| D001 | not observed | not observed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D002, D003, D005; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D002 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D001, D003, D005; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D003 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D001, D002, D005; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D004 | not observed | not observed | consistent (alias family) | matches | no lifecycle evidence; an automatic continuation cannot be ruled out |
| D005 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D001, D002, D003; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D006 | not observed | not observed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D007, D008, D011, D013, D021, D026; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D007 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D008, D011, D013, D021, D026; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D008 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D011, D013, D021, D026; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D009 | not observed | not observed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D010, D023; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D010 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D009, D023; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D011 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D008, D013, D021, D026; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D012 | not observed | not observed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D015, D017; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D013 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D008, D011, D021, D026; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D014 | not observed | not observed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D016, D022, D024, D027; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D015 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D012, D017; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D016 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D014, D022, D024, D027; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D017 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D012, D015; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D018 | not observed | not observed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D020, D025, D029; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D019 | not observed | not observed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D028; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D020 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D018, D025, D029; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D021 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D008, D011, D013, D026; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D022 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D014, D016, D024, D027; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D023 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D009, D010; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D024 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D014, D016, D022, D027; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D025 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D018, D020, D029; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D026 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D008, D011, D013, D021; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D027 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D014, D016, D022, D024; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D028 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D019; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D029 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D018, D020, D025; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |

### Shared runtime telemetry

Each runtime row below is used by several dispatches, by a resume or by several activations (for example an automatic continuation). Its values are counted once and are not split by dispatch, activation or time; activations are task-wide, requests follow the export scope; a recorded dispatch or result does not establish what ran.

| Runtime ID | Dispatches | In scope | Activations | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Hook configured |
| --- | --- | --- | ---: | --- | --- | --- | ---: | --- |
| af792e8c3b3963c7b | D001, D002, D003, D005 | D001, D002, D003, D005 | unknown | claude-opus-5-5 | high | not observed | 39 | model none, effort none |
| a12f1ee1c47c2483a | D006, D007, D008, D011, D013, D021, D026 | D006, D007, D008, D011, D013, D021, D026 | unknown | claude-opus-5-5 | high | not observed | 252 | model none, effort none |
| ac5120bd9799d7263 | D009, D010, D023 | D009, D010, D023 | unknown | claude-opus-5-5 | high | not observed | 159 | model none, effort none |
| adb6f797408241751 | D012, D015, D017 | D012, D015, D017 | unknown | claude-sonnet-5-5 | high | not observed | 132 | model none, effort none |
| a42a73eed11845de0 | D014, D016, D022, D024, D027 | D014, D016, D022, D024, D027 | unknown | claude-opus-5-5 | high | not observed | 283 | model none, effort none |
| a0d23a474a20c69a1 | D018, D020, D025, D029 | D018, D020, D025, D029 | unknown | claude-opus-5-5 | xhigh | not observed | 79 | model none, effort none |
| a00037416d355843f | D019, D028 | D019, D028 | unknown | claude-sonnet-5-5 | medium | not observed | 36 | model none, effort none |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- a00037416d355843f: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a0d23a474a20c69a1: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a12f1ee1c47c2483a: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a42a73eed11845de0: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a4a0677c121d6815a: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ac5120bd9799d7263: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- adb6f797408241751: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af792e8c3b3963c7b: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
