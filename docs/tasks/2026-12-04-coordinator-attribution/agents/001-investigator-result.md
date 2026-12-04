Result: D001, dayflow-bug-investigator, W-investigator (runtime ab488177b42f2db4a). Completed 2026-12-04 ~14:42Z
(745160 ms runtime-reported, 42 tool uses). Saved verbatim from the agent's final report (HTML entities
in the notification rendered as plain characters).

**Verdict: CONFIRMED.** This is a defect in the application's report code, not a test or setup failure. I made no product, repository or store changes. `git status` still shows only the untracked task directory.

## Environment and reproduction
- Branch `bug/2026-12-04-coordinator-attribution` at b31ce85, on Windows 11. Local time is UTC+2.
- The CLI on the machine is 2.1.334. VS Code sessions run the extension's own bundled binary, which is 2.1.336. That extension was installed at 13:44Z, before this session's first event at 14:19:51Z. VS Code settings point to no other binary. Both versions give the same results for everything below.
- **How I reproduced it:** I ran a read-only script that calls the unmodified `collectSources` and `aggregate` on the real stores. It writes nothing:
  `node C:\Users\mmiha\AppData\Local\Temp\claude\s\355658740379\scratchpad\repro.mjs C:/Users/mmiha/Programming/Dayflow "%LOCALAPPDATA%\Dayflow\agent-audit"`
- **Expected:** VS Code main-thread requests appear under coordinator usage.
- **Actual:** both bound tasks show `coordinator_rows=0`. The coordinator requests sit in an `unattributed | sdk` row with the warning "No agent ID or recognized coordinator source". CSV shows scope `unattributed` and Markdown has 0 coordinator rows.
  - This task: 17 requests, 1,519,520 tokens.
  - Collector task: 269 requests, 47,931,079 tokens.
- **Smallest synthetic case** (`C:\Users\mmiha\AppData\Local\Temp\claude\s\355658740379\scratchpad\minimal.mjs`): one bound request with `agent_id:null, query_source:'sdk'` gets scope `unattributed`.
- Baseline: `DAYFLOW_REQUIRE_OVERRIDES=1 node --test tools/workflow/agent-audit.test.mjs` passes 28/28. No existing test covers `sdk`.

## Root cause
- **Where:** `c:\Users\mmiha\Programming\Dayflow\tools\workflow\audit-report.mjs` L172, `else if (source === 'repl_main_thread')`. The coordinator is recognized only by the exact label that the interactive terminal uses.
- **Why VS Code misses it:** Claude Code labels main-thread requests `sdk` when it runs in SDK/stream-json mode. The extension starts its binary in exactly that mode, so every VS Code coordinator request falls through to L174 and becomes `unattributed:sdk`.
- **Where the rule is pinned:** the test at `agent-audit.test.mjs` L366-379 and `docs/AGENT_AUDIT.md` L260.
- **Normalization is not the cause.** `normalizeOtlp` (`agent-audit.mjs` L160-163) and the `sanitizeEvent` allowlist (L180-184) both keep `query_source`, `agent_id` and `parent_agent_id`. The identifier check allows `:`, so variant labels survive too.
- **What normalization does drop:** non-`api_request` events (L154), and the attributes `speed`, `ttft_ms`, cost, `cache_creation_5m/1h`, `agent.name`/`skill.name`/`plugin.name`, `prompt.id` and `event.sequence`. In the attribute builder (`function FYe(`), none of these marks the main thread. I did not check whether `prompt.id` is shared with side requests.
- **Secondary instance of the same exact-match problem (from source only, never captured):** with an output style set, the terminal emits `repl_main_thread:outputStyle:<style>` or `repl_main_thread:outputStyle:custom`. The emitted label is only normalized for `agent:custom:*`. Today this also lands in unattributed. No `outputStyle` key is set in the project or user settings.

## Captured evidence (metadata only, read-only)
| Session / source | Requests without `agent_id` by `query_source` (model, effort) | With `agent_id` |
|---|---|---|
| e8bfb1b4 (this task, VS Code 2.1.336, live) | sdk 15→17 (opus high); generate_session_title 2 (haiku); prompt_suggestion 0→1 | 15 (agent:custom, agent:builtin:claude-code-guide, web_fetch_apply) |
| 964dc76f (collector task, VS Code, checkout store) | sdk 269 (opus high); prompt_suggestion 21 (opus high); compact 3; generate_session_title 2 (haiku) | 430 (agent:custom 409, web_fetch_apply 10, builtin guide 9, compact 2) |
| 380f6818 / 62f4f236 / 990e199a (unbound smoke sessions) | sdk 1/1/2; generate_session_title 1/1/1 | 0 |
| Committed `docs/tasks/2026-12-04-background-token-collector/metrics/agents.json` | `coordinator_rows=0`; unattributed sdk 244 requests, 42,988,484 of 115,038,388 tokens (37.4%); prompt_suggestion 19 requests, 3,915,066 tokens | agent 430 requests |

The other three committed snapshots contain 0 requests.

Across all 906 captured events:
- No request is labelled `repl_main_thread`.
- No `sdk` request has an `agent_id`.
- No request has a `parent_agent_id`.
- Every request has a `request_id`.

`prompt_suggestion` uses the same model and effort as the coordinator (Opus, high), so only `query_source` can tell them apart.

## query_source semantics in the installed code
Each citation is a search string found in both binaries unless noted.
- **Claude Code's own classifier:** `if(e.startsWith("repl_main_thread")||e==="sdk")return"main";if(e.startsWith("agent:")||e==="hook_agent")return"subagent";return"auxiliary"`. A second mapping exists: `if(e==="sdk")return w("sdk");if(e.startsWith("repl_main_thread"))return w("main");…if(e==="compact")return w("compact");return w("side")`. Main thread is also defined as having no agent: `de=M.startsWith("repl_main_thread")||M==="sdk",Te=de&&!e.toolUseContext.agentId`.
- **Where `"sdk"` is set:** there are 4 literal `querySource:"sdk"` sites per binary.
  - Two are main-loop query submissions: `fallbackModel:e.fallbackModel,querySource:"sdk",maxTurns:e.maxTurns` and `repeatsUsageLimitAlert:C?.repeatsUsageLimitAlert,querySource:"sdk",origin:C?.origin`.
  - Two never send a request; they only compute parameters: `tf([...],{querySource:"sdk",…agentId:void 0})?.callIds` (cache key) and `fdt(fe,{…querySource:"sdk"})` (effort).
  - `w("sdk")` is analytics only.
  - I found no title, suggestion, hook, tool or background path that uses `"sdk"`.
- **Terminal label builder (2.1.334):** `if(t===rG)return"repl_main_thread";return Object.hasOwn(Ice,t)?`repl_main_thread:outputStyle:${t}`:"repl_main_thread:outputStyle:custom"`.
- **Emitted label:** `query_source:mLe(H)` in 2.1.336 and `query_source:cMe(H)` in 2.1.334. The function only maps `agent:custom:*` to `agent:custom`.
- **Side requests have their own labels:**
  - `querySource:"prompt_suggestion",forkLabel:"prompt_suggestion"` is a fork that reuses the main thread's cache parameters, which explains Opus with large cache reads.
  - `querySource:"generate_session_title"` is a tool-free helper.
  - `querySource:"held_turn",forkLabel:"held_turn",maxTurns:1` is new in 2.1.336.
  - Others include `resume_cache_warm`, `away_summary`, `hook_prompt`, `hook_agent`, `auto_mode` and `web_fetch_apply`.
- **Extension launch:** `extension.js` passes `["--output-format","stream-json","--verbose","--input-format","stream-json"]`, runs `resources/native-binary/claude.exe`, and sets `CLAUDE_CODE_ENTRYPOINT="claude-vscode"`.

## Proposed coordinator criterion and its limits
**Criterion:** the session is explicitly bound to the task, the request has no `agent_id`, and `query_source` is `sdk`, exactly `repl_main_thread`, or starts with `repl_main_thread:`. This matches Claude Code's own "main" class. `compact` stays compaction. Every other label, and a missing label, stays unattributed.

**Limits:**
- `sdk` means "main thread in SDK or headless mode", not "VS Code". `claude -p` and Agent SDK apps emit it too. Within a bound session it is still that session's main thread.
- The label list is an internal list that Claude Code can change at any time. Unknown future labels would stay unattributed, which is the safe outcome. Whether these labels are documented is D002's question.
- SDK main-thread turns triggered by task notifications, auto-continuation or scheduled wake-ups cannot be separated out, because the request's origin is not in the telemetry.
- These stay unattributed by design:
  - `hook_agent` without an `agent_id`: Claude Code calls it a subagent, but no agent can be identified.
  - A main-thread `web_fetch_apply`: a tool helper.
  - All other side labels listed above.
- `repl_main_thread` is backed only by source and the existing test, and the output-style variants by source alone. There is no real terminal capture of either.

## Impact on saved snapshots and re-export
- Saved rows keep the scope they were written with. `savedRow` and `aggregateSaved` never reclassify, so `--saved` will keep showing the committed `unattributed | sdk` row until that snapshot is refreshed.
- `savedRow` L483-486 accepts only {agent, coordinator, compaction, unattributed}. Staying inside that set keeps old and new snapshots readable by both old and new code. A new scope would break that.
- A saved row's identity (L542) is `[task, session, scope, agent_id ?? query_source]`, so a row that moves from unattributed to coordinator gets a new identity. The supported paths still don't double count: a refresh replaces every row of a locally available session (L378), and `exportSaved` reads one snapshot per task.
- A refresh of the committed collector snapshot would pass the provenance check (L373-376): all 811 saved event IDs are still available locally.
  - But that session kept running after the snapshot (697→725 requests, 115,038,388→120,604,417 tokens). A refresh would change totals for reasons other than attribution and would rewrite a merged historical record.
  - To show a classification-only change, compare results on the same event set, filtered by the snapshot's `source_event_ids`.
- Risk for the fix: a row's `query_source` comes from the first event in its group (L183), and events load in file-name (UUID) order, not time order. If one coordinator row merges several labels (`sdk` plus `repl_main_thread`, or output-style variants), its label and therefore its saved identity and sort position could change between exports.

## Smallest RED regression cases (`tools/workflow/agent-audit.test.mjs`, beside L366)
1. `api(1,{agent_id:null,query_source:'sdk'})` should give scope `coordinator` and `summary.coordinator_rows===1`. Fails today with `unattributed`. This is the minimal case.
2. One session containing sdk, generate_session_title (haiku), prompt_suggestion (opus high), unknown-background and compact. Only `sdk` should be coordinator; the side requests stay unattributed under their own labels; compact is compaction; request and token totals and field coverage are unchanged. Fails today.
3. Agent precedence: `{agent_id:'a1',query_source:'sdk'}` stays `agent`. Passes today; guard.
4. `repl_main_thread` stays coordinator (passes today; guard). Optionally, `repl_main_thread:outputStyle:Explanatory` should be coordinator (fails today), if source-only evidence is accepted.
5. Isolation: `sdk` in two bound sessions gives two coordinator rows with different `session_id`s, and a session bound to another task is excluded. Fails today.
6. One `request_id` delivered once as `sdk` and once as `prompt_suggestion` is counted once, with a conflict recorded, like the case at L427-436. Guard.
7. Output consistency: the `sdk` row shows scope `coordinator` in CSV and `/ coordinator` in Markdown, and `aggregateSaved(report)` keeps `coordinator_rows` and the totals. Fails today.
8. An old saved row with `unattributed` and `sdk` still validates and is not silently changed. Guard, depending on the coordinator's decision.

**Automation obstacles:** none for unit tests. Live verification depends on a live session whose counts keep growing; capturing a real terminal `repl_main_thread` request would need a paid real CLI call through the shared collector.

## Open gaps
- Whether `query_source` values are documented (D002).
- No real terminal capture; the output-style variant has not been observed.
- The Claude Code version of earlier sessions is unknown, because `app.version` is dropped at normalization. Their labels match, though.
- The binary analysis was string search over minified code, not full decompilation.
- The RED regression has not been written yet, so I could not confirm its failure; I'll do that on resume once it exists.

Read-only scratch scripts are in `C:\Users\mmiha\AppData\Local\Temp\claude\s\355658740379\scratchpad\`:
- `count.mjs`
- `saved.mjs`
- `repro.mjs`
- `refresh.mjs`
- `minimal.mjs`
