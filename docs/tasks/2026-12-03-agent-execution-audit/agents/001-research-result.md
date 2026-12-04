Current Claude Code supports useful automatic measurements, but subscription credits per agent are not exposed as authoritative billing data.

SubagentStart/Stop: session/agent IDs and role; receipt timestamps for lifecycle; stop effort is the setting at hook time.
PostToolUse Agent: agentId, resolvedModel, optional modelsUsed, totalDurationMs and totalToolUseCount. Background launches lack completion usage.
Agent result usage/totalTokens: final API request only, never cumulative.
OpenTelemetry api_request: actual request model/effort, input/output/cache tokens, estimated cost, duration and request ID. agent_id joins lifecycle records.
Transcript parsing is unnecessary; writes may lag and schema is not a stable accounting API.

Local http/json receiver is supported. Repo/local settings cannot enable exporters; terminal environment or fresh VSCode/user configuration is required. No detailed/beta tracing required.
Sources: https://code.claude.com/docs/en/hooks#agent ; https://code.claude.com/docs/en/hooks#common-input-fields ; https://code.claude.com/docs/en/monitoring-usage

Coordinator note: User subsequently explicitly excluded financial data; only token, model/effort and timing metadata is implemented.
