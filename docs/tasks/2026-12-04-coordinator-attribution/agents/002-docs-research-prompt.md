Assignment: D002, claude-code-guide, logical worker W-research, new, phase Diagnose (group G1, parallel with D001 investigator). READ ONLY, no repository access needed.

Question: In Claude Code's OpenTelemetry `claude_code.api_request` log event, what are the documented
values and meaning of the `query_source` attribute (also any related attributes such as agent_id,
parent_agent_id, entrypoint / terminal.type / app identifiers on events or resources)?

Specifically:
1. Is `query_source` documented at all (https://code.claude.com/docs/en/monitoring-usage and related
   pages)? List every documented value.
2. What does `query_source="sdk"` mean — is it the main conversation loop when Claude Code runs
   through the Agent SDK / VS Code extension, and is it documented to be used only for that?
3. What do `repl_main_thread`, `compact`, `generate_session_title`, `prompt_suggestion` mean, if
   documented? Any other auxiliary sources (e.g. hooks, web fetch summarization, bash classifiers)?
4. Are subagent requests documented to always carry `agent_id`?
5. Any documented attribute that identifies the client surface (VS Code extension vs CLI)?

Return: a short answer per point with exact source URLs and quoted phrases; explicitly say "not
documented" where that is the case. Do not speculate beyond the sources; mark inference as inference.
