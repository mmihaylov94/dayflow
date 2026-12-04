Result: D002, claude-code-guide, W-research (runtime a95d88ad653c8c74c). Completed 2026-12-04 (~50.5 s runtime-reported, 5 tool uses).
Saved verbatim from the agent's final report.

Short answer: `query_source` is documented, but only with open-ended examples. The docs do not define `query_source="sdk"`, and they do not list a complete set of values. I fetched `https://code.claude.com/docs/en/monitoring-usage.md` (the page is long, so I read it in two parts and searched the second part). Quotes below come from the fetch tool's extraction, so check exact wording against the page before relying on it.

**1. Is `query_source` documented, and what values?**
Yes, on the monitoring-usage page, in the `claude_code.api_request`, `api_error`, `api_refusal`, and assistant-response event tables, and in the `llm_request` span table. The api_request description reads: "Subsystem that issued the request, such as `"repl_main_thread"`, `"compact"`, or a subagent name." The words "such as" mean that list is not exhaustive. The span table adds `query_source_safe`, described as "Bounded form of `query_source` ... with values such as `repl_main_thread` or `agent.builtin.general-purpose`. `:` becomes `.` and user-named agents appear as `agent.custom`."
The cost and token metric tables describe `query_source` differently, as a coarse category: `"main"`, `"subagent"`, `"auxiliary"`, `"plugin_model_complete"`, or `"plugin_model_classify"`. The page also filters on `query_source` = `"main"` when counting commits per model. The docs do not reconcile the event-level names with the metric-level categories.

**2. Does `query_source="sdk"` exist?**
Not documented. The only `sdk` values in the docs are on `app.entrypoint`: `sdk-cli`, `sdk-ts`, `sdk-py`. Nothing says the SDK or the VS Code extension sets `query_source` to `"sdk"`, and nothing says that value is limited to the main loop. The docs only say the main thread is `repl_main_thread`, which is an example value. Inference: `"sdk"` is probably not a documented subsystem name, and the main-loop mapping is not stated anywhere.

**3. Meanings of the other values.**
- `repl_main_thread`: listed as an example subsystem with no definition. Inference: the main conversation loop.
- `compact`: listed as an example. The page separately documents `claude_code.compaction`, "Logged when conversation compaction completes," but never links that event to `query_source="compact"`. Inference: the compaction request.
- `generate_session_title`: not documented.
- `prompt_suggestion`: not documented. The closest documented terms are the metric categories `auxiliary` and `plugin_model_complete`/`plugin_model_classify`.
- Hooks, web-fetch summarization, bash classifiers: not documented as `query_source` values. Hooks appear only as `hook_event` on `hook_review` events, and classifiers appear as `classifier_category` and `classifier_verdict` on `tool_decision` events.

**4. Do subagent requests always carry `agent_id`?**
Not stated as "always." The `llm_request` span says `agent_id` is the "Identifier of the subagent or teammate that issued the request. Absent on the main session." The standard-attributes section says it is "Absent on main-session and in-process teammate events" and "Requires Claude Code v2.1.310 or later." The `api_request` event has no separate `agent_id` entry and inherits the field only through "All standard attributes." Inference: subagent api_request events carry `agent_id` on v2.1.310+, and older builds do not. `parent_agent_id` follows the same pattern.

**5. Attributes that identify the client surface.**
- `app.entrypoint` (documented as a standard attribute, gated by `OTEL_METRICS_INCLUDE_ENTRYPOINT`, default false): "How the session was launched, such as `cli`, `sdk-cli`, `sdk-ts`, `sdk-py`, `claude-vscode`, `claude-desktop`, `claude-desktop-3p`, or `claude-in-slack`," plus cloud values `remote`, `remote_desktop`, `remote_mobile`. This is the only documented surface identifier. The page does not explicitly describe `claude-vscode` as "the VS Code extension," but the name suggests it (inference).
- `terminal.type`: "Terminal type, such as `iTerm.app`, `vscode`, `cursor`, or `tmux`," always included when detected. This describes the terminal, not the extension, so it is not a reliable surface marker (inference).
- `app.version`: the Claude Code version, gated by `OTEL_METRICS_INCLUDE_VERSION`.
- `service.name`: not documented.

**Other notes for your investigation.** The `api_request` attribute list includes `speed`, `effort`, `request_id`, `client_request_id`, and attribution fields (`agent.name`, `skill.name`, `plugin.name`, and so on). `app.entrypoint` is off by default, so an export without `OTEL_METRICS_INCLUDE_ENTRYPOINT=true` will not show the surface.

Sources:
- https://code.claude.com/docs/en/monitoring-usage.md (api_request, llm_request, cost/token counter, standard attributes, `claude_code.compaction`, `claude_code.subagent_completed`, `tool_decision`)
- https://code.claude.com/docs/en/sub-agents.md (linked from the attribute definitions; not fetched directly)
