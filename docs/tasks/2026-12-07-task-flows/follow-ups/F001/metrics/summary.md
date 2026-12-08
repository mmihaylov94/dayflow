# Agent execution and token snapshot

Generated: 2026-12-07T20:48:48.856Z. Report: 44b76440-47e3-46ad-8d55-025e418f9387. **Provisional.**

Follow-up: F001. Window [2026-12-07T17:19:30.167Z, 2026-12-07T20:48:20.092Z). Recorded elapsed: 12529925 ms. **Observed window only; not exact round attribution or active time.**

Observed API requests: 639. Total tokens with all fields present: 120172052.

Observed event span: 12501719 ms. API-request time: 5746771 ms. These are not summed agent/task wall time.

| Task / role | Runtime models | Request effort | Active ms | Requests | Input | Output | Cache read | Cache write | State | Source |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| docs/tasks/2026-12-07-task-flows / agent | claude-sonnet-5-5 | medium | unavailable | 49 | 2470 | 54722 | 4845563 | 560179 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-opus-5-5 | xhigh | unavailable | 31 | 66 | 43233 | 5269067 | 481459 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-opus-5-5 | high | unavailable | 75 | 2563 | 79200 | 9309840 | 695418 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-opus-5-5 | high | unavailable | 59 | 122 | 42658 | 12476886 | 491113 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-opus-5-5 | high | unavailable | 89 | 182 | 83210 | 19635009 | 583072 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / agent | claude-sonnet-5-5 | high | unavailable | 52 | 2264 | 55614 | 5890461 | 671409 | lifecycle_missing | agent:custom |
| docs/tasks/2026-12-07-task-flows / compaction | claude-opus-5-5 | high | unavailable | 2 | 5925 | 17155 | 728149 | 2587 | request_observations | compact |
| docs/tasks/2026-12-07-task-flows / coordinator | claude-opus-5-5 | high | unavailable | 273 | 574 | 168191 | 54809817 | 522115 | request_observations | sdk |
| docs/tasks/2026-12-07-task-flows / unattributed | claude-opus-5-5 | high | unavailable | 9 | 5276 | 204 | 2634454 | 1825 | request_observations | prompt_suggestion |

## Dispatch profiles

Configured values come from the recorded profile evidence. "To send" values are runtime-computed; maxTurns and full model IDs are installed-definition-file values read from disk. Sent values are the Agent call input observed by the hook. Observed models and request effort come from telemetry; stop-hook effort is shown separately. Observed requests are not proof of cap enforcement. Telemetry is attributed to a dispatch only when its runtime ID belongs to that dispatch alone; a runtime ID used by several dispatches (an original call and its resumes) or by a resume is reported once under Shared runtime telemetry and is never split by dispatch or time. Several activations under one runtime ID, such as an automatic continuation without a dispatch record, are likewise reported once there and never split by activation or time. Unknown means not attributable.

| Dispatch | Worker | Mode | Role | Config record | Configured | To send (runtime-computed) | Installed definition file | Sent (hook) | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Outcome |
| --- | --- | --- | --- | ---: | --- | --- | --- | --- | --- | --- | --- | ---: | --- |
| D030 | W-test | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D012 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D031 | W-impl-A | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D006 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D032 | W-impl-B | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D009 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D033 | W-impl-C | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D014 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D034 | W-test | resume | kordrun:test-writer | 1 | model sonnet, effort high, maxTurns 60 | nothing sent (resume); in effect from D012 | model sonnet, effort high, maxTurns 60 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D035 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D018 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D036 | W-docs | resume | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume); in effect from D019 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D037 | W-impl-C | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D014 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D038 | W-impl-A | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D006 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D039 | W-impl-B | resume | kordrun:implementer | 1 | model opus, effort high, maxTurns 80 | nothing sent (resume); in effect from D009 | model opus, effort high, maxTurns 80 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D040 | W-review | resume | kordrun:code-reviewer | 1 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume); in effect from D018 | model opus, effort xhigh, maxTurns 40 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |
| D041 | W-docs | resume | kordrun:docs-updater | 1 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume); in effect from D019 | model sonnet, effort medium, maxTurns 30 | nothing sent (resume) | unknown | unknown | unknown | unknown | completed |

| Dispatch | Sent vs prescribed: model | Sent vs prescribed: effort | Observed vs expected model | Prescribed vs observed request effort | Warnings, reason and notes |
| --- | --- | --- | --- | --- | --- |
| D030 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D012, D015, D017, D034; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D031 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D008, D011, D013, D021, D026, D038; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D032 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D009, D010, D023, D039; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D033 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D014, D016, D022, D024, D027, D037; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D034 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D012, D015, D017, D030; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D035 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D018, D020, D025, D029, D040; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D036 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D019, D028, D041; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D037 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D014, D016, D022, D024, D027, D033; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D038 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D006, D007, D008, D011, D013, D021, D026, D031; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D039 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D009, D010, D023, D032; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D040 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D018, D020, D025, D029, D035; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |
| D041 | not applicable (resume sends nothing) | not applicable (resume sends nothing) | unknown (shared runtime telemetry) | unknown (shared runtime telemetry) | runtime ID shared with D019, D028, D036; telemetry is reported once under Shared runtime telemetry, not split by dispatch or time |

### Shared runtime telemetry

Each runtime row below is used by several dispatches, by a resume or by several activations (for example an automatic continuation). Its values are counted once and are not split by dispatch, activation or time; activations are task-wide, requests follow the export scope; a recorded dispatch or result does not establish what ran.

| Runtime ID | Dispatches | In scope | Activations | Observed models | Observed request effort | Stop-hook effort | Observed requests (not proof of cap enforcement) | Hook configured |
| --- | --- | --- | ---: | --- | --- | --- | ---: | --- |
| a12f1ee1c47c2483a | D006, D007, D008, D011, D013, D021, D026, D031, D038 | D031, D038 | unknown | claude-opus-5-5 | high | not observed | 75 | model none, effort none |
| ac5120bd9799d7263 | D009, D010, D023, D032, D039 | D032, D039 | unknown | claude-opus-5-5 | high | not observed | 89 | model none, effort none |
| adb6f797408241751 | D012, D015, D017, D030, D034 | D030, D034 | unknown | claude-sonnet-5-5 | high | not observed | 52 | model none, effort none |
| a42a73eed11845de0 | D014, D016, D022, D024, D027, D033, D037 | D033, D037 | unknown | claude-opus-5-5 | high | not observed | 59 | model none, effort none |
| a0d23a474a20c69a1 | D018, D020, D025, D029, D035, D040 | D035, D040 | unknown | claude-opus-5-5 | xhigh | not observed | 31 | model none, effort none |
| a00037416d355843f | D019, D028, D036, D041 | D036, D041 | unknown | claude-sonnet-5-5 | medium | not observed | 49 | model none, effort none |

Missing token fields remain unavailable; known fields can be partial subtotals. See JSON/CSV for per-field coverage and configured/requested profiles.

- Provisional snapshot: late, dropped or disabled telemetry may be missing; a stop hook does not prove complete capture.
- Tokens are sums of observed API requests, including cache tokens. Agent-result final-request token counts are not used.
- Request effort is separate from stop-hook effort settings. Configured/requested profiles are not proof of runtime selection.
- Agent active time, observed event span and API-request time are different measures. Parallel durations are not task wall time.
- Stopped means a lifecycle/result event was observed, not that review or task acceptance passed.
- Follow-up F001: observed requests in the recorded window for explicitly bound parent sessions. This is not exact per-round attribution or active work time.
- Entry requests, boundary-crossing calls, clock differences and delayed/missing telemetry limit this window. Late observations use their event timestamp; missing timestamps are excluded. Cumulative task totals remain authoritative observed totals.
- a00037416d355843f: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a0d23a474a20c69a1: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a12f1ee1c47c2483a: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- a42a73eed11845de0: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- ac5120bd9799d7263: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- adb6f797408241751: Lifecycle timing is incomplete or ambiguous; no complete active-duration total is claimed.
- unattributed: No agent ID or recognized coordinator source; usage is not assigned by timing.

Re-export after work and telemetry delivery finish. Keep snapshot IDs together when comparing JSON, CSV and Markdown.
