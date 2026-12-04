Assignment: D002, claude-code-guide (auxiliary read-only research, not a dayflow role), logical worker W-research, new, phase Draft (group G1, parallel with D001 planner)
Goal: Establish facts from official Claude Code documentation (code.claude.com/docs) for planning a local OTLP telemetry collector. Cite the doc page for each answer. Mark anything the docs do not state as "not documented"; do not guess.

Questions:
1. Does Claude Code honor OpenTelemetry variables (CLAUDE_CODE_ENABLE_TELEMETRY, OTEL_LOGS_EXPORTER, OTEL_EXPORTER_OTLP_LOGS_ENDPOINT, OTEL_EXPORTER_OTLP_LOGS_PROTOCOL, OTEL_LOG_USER_PROMPTS and similar) when set in the user-level `~/.claude/settings.json` `env` object? Does the docs say this applies equally to the CLI and the VS Code extension? Are any of these ignored in project/local settings?
2. Precedence: if the same variable is set both in the process environment and in user settings `env`, which wins? Can managed settings override or lock them? Is a restart of Claude/VS Code required for changes?
3. List the attributes of the `claude_code.api_request` log event (and any standard resource/common attributes such as session.id, user/account/org IDs, terminal type, app version). Is there any attribute identifying the working directory, project or workspace? Are agent_id / parent_agent_id / request_id / client_request_id / query_source / effort documented?
4. Hook input common fields: is `cwd` and/or project directory supplied to SessionStart/SubagentStart hooks? Is `CLAUDE_PROJECT_DIR` available? Are hooks from project `.claude/settings.json` run in VS Code extension sessions?
5. Any documented option to suppress telemetry export for particular projects (for example a project setting that disables telemetry), or does user-level enabling apply to every session on the machine?
6. Default OTLP export interval/batching and whether events are buffered and retried when the endpoint is unreachable.

Return a concise numbered answer list with source URLs and direct short quotations where precision matters.
