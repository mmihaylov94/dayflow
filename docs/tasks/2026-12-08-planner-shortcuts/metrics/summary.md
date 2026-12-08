# Agent execution and token snapshot

Generated: 2026-12-08T19:56:52.180Z. Report: aae43042-52df-45db-bc14-223dd784efa1. **Provisional.**

Observed API requests: 1518. Total tokens with all fields present: 280974408.

Observed event span: 45063585 ms. API-request time: 14944634 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:docs-updater | claude-sonnet-5-5 | medium | 377605 | 50 | 110 | 56288 | 5097464 | 891692 | stopped | agent:custom |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:plan-critic | claude-opus-5-5 | xhigh | unavailable | 26 | 54 | 27472 | 2250119 | 155752 | stopped | agent:custom |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:code-reviewer | claude-opus-5-5 | xhigh | unavailable | 177 | 3830 | 250674 | 29129477 | 1706267 | stopped | agent:custom |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:implementer | claude-opus-5-5 | high | unavailable | 276 | 3772 | 281023 | 49497241 | 2379796 | stopped | agent:custom |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:test-writer | claude-sonnet-5-5 | high | unavailable | 350 | 8295 | 440233 | 64819384 | 3725923 | stopped | agent:custom |
| docs/tasks/2026-12-08-planner-shortcuts / kordrun:planner | claude-opus-5-5 | high | 598628 | 33 | 68 | 60340 | 2410148 | 275793 | stopped | unavailable |
| docs/tasks/2026-12-08-planner-shortcuts / compaction | claude-opus-5-5 | high | unavailable | 3 | 8359 | 23611 | 987649 | 8828 | request_observations | compact |
| docs/tasks/2026-12-08-planner-shortcuts / coordinator | claude-opus-5-5 | high | unavailable | 602 | 1328 | 440467 | 114914692 | 1116206 | request_observations | sdk |
| docs/tasks/2026-12-08-planner-shortcuts / unattributed | claude-haiku-5-5 | medium | unavailable | 1 | 2025 | 28 | 0 | 0 | request_observations | generate_session_title |

## Unidentified lifecycle observations

7 stop-only rows have no role, start, completed-call evidence or captured API requests. They do not establish additional dispatched workers. Token usage and active duration are unavailable, not zero. The original agent rows remain in JSON/CSV; agent_rows is an observation count, not a workflow worker count.

| Task | Session | Observed agent ID | Last observed | Tokens / active duration |
| --- | --- | --- | --- | --- |
| docs/tasks/2026-12-08-planner-shortcuts | d8d7b0d7-1592-4971-b160-a3946102d05f | a09928b35571a2aec | 2026-12-08T08:04:52.958Z | unavailable |
| docs/tasks/2026-12-08-planner-shortcuts | d8d7b0d7-1592-4971-b160-a3946102d05f | a20f5a892c85b296f | 2026-12-08T10:07:54.720Z | unavailable |
| docs/tasks/2026-12-08-planner-shortcuts | d8d7b0d7-1592-4971-b160-a3946102d05f | a5de0e013abe7e734 | 2026-12-08T18:07:03.205Z | unavailable |
| docs/tasks/2026-12-08-planner-shortcuts | d8d7b0d7-1592-4971-b160-a3946102d05f | a68d7b0aecdc5950a | 2026-12-08T14:39:43.854Z | unavailable |
| docs/tasks/2026-12-08-planner-shortcuts | d8d7b0d7-1592-4971-b160-a3946102d05f | acda99dbcdb1beb67 | 2026-12-08T14:39:18.266Z | unavailable |
| docs/tasks/2026-12-08-planner-shortcuts | d8d7b0d7-1592-4971-b160-a3946102d05f | acfcbc19c572d9a6f | 2026-12-08T11:44:56.743Z | unavailable |
| docs/tasks/2026-12-08-planner-shortcuts | d8d7b0d7-1592-4971-b160-a3946102d05f | adca360ca588d37e4 | 2026-12-08T12:24:25.041Z | unavailable |

## Dispatch profiles

Configured values come from the recorded profile evidence. "To send" values are runtime-computed; maxTurns and full model IDs are installed-definition-file values read from disk. Sent values are the Agent call input observed by the hook. Observed models and request effort come from telemetry; stop-hook effort is shown separately. Observed requests are not proof of cap enforcement. Telemetry is attributed to a dispatch only when its runtime ID belongs to that dispatch alone; a runtime ID used by several dispatches (an original call and its resumes) or by a resume is reported once under Shared runtime telemetry and is never split by dispatch or time. Several activations under one runtime ID, such as an automatic continuation without a dispatch record, are likewise reported once there and never split by activation or time. Unknown means not attributable.

| Dispatch | Worker | Mode | Role | Config record | Configured | To send (runtime-computed) | Installed definition file | Sent (hook) | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Outcome |
| --- | --- | --- | --- | ---: | --- | --- | --- | --- | --- | --- | --- | ---: | --- |
| D001 | W-planner | new | kordrun:planner | 1 | model opus, effort high, maxTurns 30 | model opus (parameter), effort high (parameter), maxTurns 30 (installed definition file) | model opus, effort high, maxTurns 30 | model opus, effort high | unknown | unknown | unknown | unknown | completed |
| D002 | W-critic | new | kordrun:plan-critic | 1 | model opus, effort xhigh, maxTurns 25 | model opus (parameter), effort xhigh (parameter), maxTurns 25 (installed definition file) | model opus, effort xhigh, maxTurns 25 | model opus, effort xhigh | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D003 | W-critic | resume | kordrun:plan-critic | 1 | model opus, effort xhigh, maxTurns 25 | nothing sent (resume); in effect from D002 | model opus, effort xhigh, maxTurns 25 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D004 | W-planner | resume | kordrun:planner | 1 | model opus, effort high, maxTurns 30 | nothing sent (resume); in effect from D001 | model opus, effort high, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D005 | W-impl | new | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | model opus (parameter), effort high (parameter), maxTurns 80 (installed definition file) | model opus, effort high, maxTurns 80 | model opus, effort high | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D006 | W-tests | new | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | model sonnet (parameter), effort high (parameter), maxTurns 60 (installed definition file) | model sonnet, effort high, maxTurns 60 | model sonnet, effort high | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D007 | W-tests | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D006 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D008 | W-impl | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D005 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D009 | W-tests | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D006 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D010 | W-review | new | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | model opus (parameter), effort xhigh (parameter), maxTurns 40 (installed definition file) | model opus, effort xhigh, maxTurns 40 | model opus, effort xhigh | unknown | unknown | unknown | unknown | partial (reported); cap reach not established by hooks |
| D011 | W-docs | new | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | model sonnet (parameter), effort medium (parameter), maxTurns 30 (installed definition file) | model sonnet, effort medium, maxTurns 30 | model sonnet, effort medium | unknown | unknown | unknown | unknown | completed |
| D012 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D010 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D013 | W-impl | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D005 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D014 | W-tests | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D006 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D015 | W-docs | resume | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume); in effect from D011 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D016 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D010 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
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
| D001 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D004; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D002 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D003; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D003 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D002; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D004 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D001; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D005 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D008, D013, D018, D021, D025, D029, D030, D033; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D006 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D007, D009, D014, D017, D019, D022, D026, D028, D031, D034; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D007 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D009, D014, D017, D019, D022, D026, D028, D031, D034; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D008 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D005, D013, D018, D021, D025, D029, D030, D033; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D009 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D014, D017, D019, D022, D026, D028, D031, D034; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D010 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D012, D016, D020, D023, D032, D036; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D011 | sent as prescribed | sent as prescribed | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D015, D024, D027, D035, D037; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D012 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D010, D016, D020, D023, D032, D036; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D013 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D005, D008, D018, D021, D025, D029, D030, D033; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D014 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D009, D017, D019, D022, D026, D028, D031, D034; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D015 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D011, D024, D027, D035, D037; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D016 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D010, D012, D020, D023, D032, D036; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D017 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D009, D014, D019, D022, D026, D028, D031, D034; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D018 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D005, D008, D013, D021, D025, D029, D030, D033; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D019 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D009, D014, D017, D022, D026, D028, D031, D034; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D020 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D010, D012, D016, D023, D032, D036; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D021 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D005, D008, D013, D018, D025, D029, D030, D033; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D022 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D009, D014, D017, D019, D026, D028, D031, D034; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D023 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D010, D012, D016, D020, D032, D036; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D024 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D011, D015, D027, D035, D037; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D025 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D005, D008, D013, D018, D021, D029, D030, D033; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D026 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D009, D014, D017, D019, D022, D028, D031, D034; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D027 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D011, D015, D024, D035, D037; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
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
| af87c98547de0200d | D001, D004 | D001, D004 | 2 | claude-opus-5-5 | high | high | 33 | model opus, effort high |
| a97ccbf4aadb37dc6 | D002, D003 | D002, D003 | 2 | claude-opus-5-5 | xhigh | xhigh | 26 | model opus, effort xhigh |
| a9d50da2da5231445 | D005, D008, D013, D018, D021, D025, D029, D030, D033 | D005, D008, D013, D018, D021, D025, D029, D030, D033 | 11 | claude-opus-5-5 | high | high | 276 | model opus, effort high |
| af718629bfa55adf5 | D006, D007, D009, D014, D017, D019, D022, D026, D028, D031, D034 | D006, D007, D009, D014, D017, D019, D022, D026, D028, D031, D034 | 19 | claude-sonnet-5-5 | high | high | 350 | model sonnet, effort high |
| a9bac42c674efdb9d | D010, D012, D016, D020, D023, D032, D036 | D010, D012, D016, D020, D023, D032, D036 | 7 | claude-opus-5-5 | xhigh | xhigh | 177 | model opus, effort xhigh |
| a293f70a86439fc82 | D011, D015, D024, D027, D035, D037 | D011, D015, D024, D027, D035, D037 | 6 | claude-sonnet-5-5 | medium | medium | 50 | model sonnet, effort medium |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- 3 unbound event records are excluded; bind their actual sessions before exporting.
- a09928b35571a2aec: No per-request token telemetry captured; token values are unavailable.
- a09928b35571a2aec: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a20f5a892c85b296f: No per-request token telemetry captured; token values are unavailable.
- a20f5a892c85b296f: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a5de0e013abe7e734: No per-request token telemetry captured; token values are unavailable.
- a5de0e013abe7e734: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a68d7b0aecdc5950a: No per-request token telemetry captured; token values are unavailable.
- a68d7b0aecdc5950a: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a97ccbf4aadb37dc6: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a9bac42c674efdb9d: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a9d50da2da5231445: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- acda99dbcdb1beb67: No per-request token telemetry captured; token values are unavailable.
- acda99dbcdb1beb67: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- acfcbc19c572d9a6f: No per-request token telemetry captured; token values are unavailable.
- acfcbc19c572d9a6f: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- adca360ca588d37e4: No per-request token telemetry captured; token values are unavailable.
- adca360ca588d37e4: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- af718629bfa55adf5: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
