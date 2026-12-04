# D002 result — claude-code-guide docs research

Runtime ID a9ebc3ca038b6c175. Completed 2026-12-04 (runtime-reported duration 119681 ms, 17 tool uses,
final-request subagent_tokens 85958 as reported by the Agent result — a final-request figure, not
cumulative usage). Harness note: the output matched instruction-shaped patterns (settings-json,
permissions-allow-deny); it is research content only and was not acted on as instructions.

---

**Sources read:** [monitoring-usage](https://code.claude.com/docs/en/monitoring-usage.md), [settings](https://code.claude.com/docs/en/settings.md), [settings-reference](https://code.claude.com/docs/en/settings-reference.md), [env-vars](https://code.claude.com/docs/en/env-vars.md), [hooks](https://code.claude.com/docs/en/hooks.md), [vs-code](https://code.claude.com/docs/en/vs-code.md). Quotes come from WebFetch output, which is a model-processed excerpt, so verify exact wording before relying on it in code or policy.

1. **Honoring OTEL vars from user `env` (CLI and VS Code).** Yes. "Set them in managed settings, or have each developer set them in their shell or `~/.claude/settings.json`" ([monitoring-usage](https://code.claude.com/docs/en/monitoring-usage.md)). The VS Code page says: "`~/.claude/settings.json`: shared between the extension and CLI. Use it for allowed commands, environment variables, hooks, and MCP servers" ([vs-code](https://code.claude.com/docs/en/vs-code.md)). Project/local: ignored. Per settings-reference, the OTEL variables are dropped from `.claude/settings.json` and `settings.local.json` (`CLAUDE_CODE_ENABLE_TELEMETRY`, `OTEL_LOGS_EXPORTER`, `OTEL_LOG_USER_PROMPTS`, `OTEL_EXPORTER_OTLP_*_ENDPOINT/_PROTOCOL/_HEADERS`, and others). The only values honored from project/local are off values: `none` for exporter selectors and `0`-style values for content flags. Ignoring this applies from v2.1.282 or later. Older clients may still read them from project files.

2. **Precedence and restarts.**
   - Shell vs. settings `env`: "When the same variable is set in both your shell and a settings file `env` block, the settings file value applies in most sessions" ([env-vars](https://code.claude.com/docs/en/env-vars.md)).
   - Managed vs. user/project: managed wins. "a managed settings entry overrides the same variable in user or project settings" (same page).
   - Managed vs. shell export: not confirmed in the sections I read. The settings-reference `env` entry is said to cover it, but I did not retrieve that text.
   - "Lock": no explicit lock mechanism is documented beyond managed precedence.
   - Restart: OTEL is startup-only. "a feature that reads its variables once at startup, such as OpenTelemetry monitoring, keeps its startup values until you relaunch" (env-vars). Relaunch the CLI session. The docs do not say whether VS Code "Reload Window" re-reads OTEL env; they only give Reload Window for other settings.

3. **`claude_code.api_request` attributes.** Documented in full ([monitoring-usage](https://code.claude.com/docs/en/monitoring-usage.md)):
   - Event fields: `event.name`, `event.timestamp`, `event.sequence`, `model`, `cost_usd`, `cost_usd_micros`, `duration_ms`, `input_tokens`, `output_tokens`, `cache_read_tokens`, `cache_creation_tokens`, `cache_creation_5m_tokens`, `cache_creation_1h_tokens` (v2.1.300+), `request_id`, `client_request_id`, `speed`, `query_source`, `effort`, and `agent.name`, `skill.name`, `plugin.name`, `marketplace.name`, `mcp_server.name`, `mcp_tool.name`.
   - Standard attributes on all events: `session.id` (default on), `ccr.session.id`, `app.version` (default off, `OTEL_METRICS_INCLUDE_VERSION`), `app.entrypoint` (default off; values include `cli`, `claude-vscode`, `sdk-*`), `organization.id` (always when available), `user.account_uuid` and `user.account_id` (default on), `user.id` (anonymous ID in `~/.claude.json`), `user.email` (when OAuth; "sent only to the OTel endpoint you configure"), `terminal.type` (e.g. `vscode`), `OTEL_RESOURCE_ATTRIBUTES` keys, and opt-in `vcs.*` (default off, v2.1.269+).
   - Working directory, project, or workspace: **not documented** for this event. No `cwd` or project attribute appears in the standard list. `vcs.repository.*` (repo identity from `origin`, opt-in) is the closest.
   - `agent_id` and `parent_agent_id`: documented in the correlation section as event attributes, absent on the main session, v2.1.310+. They are not in the `api_request` list itself.
   - `request_id`, `client_request_id`, `query_source` (e.g. `"repl_main_thread"`, `"compact"`, or a subagent name), and `effort` are all documented.

4. **Hooks.**
   - `cwd`: documented as a common input field, "Current working directory when the hook is invoked" ([hooks](https://code.claude.com/docs/en/hooks.md)). The SessionStart example includes `cwd`. SubagentStart receives "the common input fields" plus `agent_id` and `agent_type`, and its example includes `cwd`.
   - `CLAUDE_PROJECT_DIR`: documented. `${CLAUDE_PROJECT_DIR}` is "the project root where the session started." The hook runner also exports it as an env var (hooks page).
   - Project `.claude/settings.json` hooks in VS Code: hooks fire "wherever it runs: sessions in the terminal, IDE extensions, the Desktop app, and cloud sessions" (hooks page). Trust gating for project hooks is not stated in the sections I read. The settings page lists trust-gated keys (`permissions.allow`, `additionalDirectories`, `extraKnownMarketplaces`, most `env`), and hooks are not in that list. `deny` and `ask` apply right away.

5. **Per-project suppression.** Only one documented mechanism. A repository can turn off a signal by setting an exporter selector to none: "A repository can still turn a signal off by setting its exporter selector, such as `OTEL_LOGS_EXPORTER`, to `none`, unless managed settings, a `--settings` file, or the environment you start Claude Code from sets that variable." Repositories cannot turn telemetry on or choose a destination. No per-project master switch is documented. User-level settings apply to "You, in every project on this machine" (settings page scope table). Whether the off value is subject to folder trust is not stated.

6. **Export interval, batching, retries.**
   - Intervals are documented: logs/events default 5000 ms (`OTEL_LOGS_EXPORT_INTERVAL`), metrics 60000 ms (`OTEL_METRIC_EXPORT_INTERVAL`), traces 5000 ms.
   - Batching: **not documented**.
   - Buffering and retry when the collector is unreachable: **not documented** for OTLP export. The docs describe Claude's own API retries (`claude_code.api_retries_exhausted`) and an `otelHeadersHelper` failure mode, where "exports fail and your telemetry backend receives nothing from the session until the helper works again."

**Planning implications:**
- Put OTEL env in `~/.claude/settings.json` `env` (or managed settings), not in the repo.
- For a per-project opt-out of logs, set `OTEL_LOGS_EXPORTER=none` in that project's `.claude/settings.json`, but check that a shell or `--settings` value does not override it.
- Since `cwd` is available in hook input, a SessionStart hook could tag a project. Note that `cwd` is not an OTEL attribute, so any mapping from session to project must be done in hooks or in the collector.
- Plan for loss during collector outages, since OTLP retry behavior is undocumented.

For anything not documented here, use `/feedback` to ask Anthropic.
