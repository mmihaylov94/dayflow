# Plan 002 — agent execution and token audit

2026-12-03. Coordinator: Codex. Branch: feat/workflow-branches-bugs, continuing open PR #5 in its isolated worktree. No active UI checkout changes.

## User requirements
Audit which agents ran, requested/observed models and effort, token usage and duration so workflows can be compared. Follow-up explicitly excludes dollars and credits. No additional product questions needed.

## Design
- Local Claude command hooks capture allowlisted lifecycle and Agent-result metadata. No transcript parsing, prompts, responses, commands, credentials or identity fields. Read configured role model/effort separately from runtime evidence. PostToolUse effort belongs to the caller, not the child.
- SubagentStart/Stop produce lifecycle timing; PostToolUse Agent supplies resolvedModel/modelsUsed and run duration/tool count. Its usage/totalTokens is FINAL REQUEST ONLY and is never used as cumulative usage.
- A dependency-free Node HTTP receiver bound to 127.0.0.1 accepts OTLP JSON api_request events only. Save request model/effort, input/output/cache-read/cache-write tokens and request duration. Deduplicate request IDs per session+agent. No cost/credit collection.
- Persist sanitized events as separate uniquely named JSON files under ignored .dayflow/agent-audit/events (concurrent writers cannot corrupt shared JSONL). Session bindings under ignored bindings/ explicitly associate sessions with a task; never guess from current branch or latest folder.
- Bind via node tools/workflow/agent-audit.mjs bind <task-dir> --session <id>. Claude skills pass their supported substituted CLAUDE_SESSION_ID before delegation, including resumes. Binding is immutable and checks real paths/task branch. New sessions may bind to same task.
- Export via node tools/workflow/audit-report.mjs <task-dir>. Write task metrics/agents.json, agents.csv and summary.md; --all exports a cross-task view under ignored .dayflow/agent-audit/reports. No dashboards/dependencies.
- Rows group session+agent identity, preserve multiple activations/resumes and observed profiles. Separate agent active wall duration, task elapsed span and API-request time; overlapping work is never summed as task wall time. Report main/coordinator and other nonagent requests separately to avoid understating total usage.
- Missing tokens/timing are null/unavailable, not zero. Partial/incomplete/unknown capture flags and field coverage accompany observed totals; no promise of lossless telemetry. Preserve only actual observed data and record export cutoff.
- Usage exporter cannot be enabled from repository/local Claude settings. Provide a run wrapper that starts the receiver and supplies environment to a native child process (no shell), plus serve/env commands for VSCode setup. CLI example wraps existing start-task; VSCode needs freshly launched process/user setup and receiver running. No user-global changes made automatically.
- Existing runs are not retroactively invented. This Codex task has independent review audit but no measured Claude-agent telemetry.

## Ownership and implementation
1. Implementer owns tools/workflow/agent-audit.mjs: normalization, storage, safe task/session binding, hook CLI, local server, env/run wrapper.
2. Coordinator/second implementer owns tools/workflow/audit-report.mjs: aggregation and JSON/CSV/Markdown export.
3. Independent test writer owns tools/workflow/agent-audit.test.mjs and narrow existing-test fixture updates.
4. Coordinator owns hooks settings, validator, task/bug/test/commit skills, concise guide integration and all task audit.
5. Independent critique and code review, relevant docs review, bounded fixes. No nested agent trees.

## Shared implementation interface
agent-audit.mjs exports writeEvent(root,event), normalizeHook(root,payload,nowISO), normalizeOtlp(payload,nowISO), bindTask(root,taskPath,sessionId), startServer({root,port=0}), telemetryEnv(port), readEvents(root), readBindings(root).
writeEvent stamps schema_version=1, recorded_at and event_id and stores one JSON atomically.
Normalized fields: kind='hook'|'api_request', event (hook name), session_id, agent_id nullable, agent_type nullable, timestamp ISO, tool_use_id nullable, configured_model/configured_effort nullable, requested_model/requested_effort nullable, observed_model nullable, models_used array, observed_effort nullable, runtime_duration_ms nullable, tool_count nullable.
API adds request_id nullable, client_request_id nullable, query_source nullable, input_tokens/output_tokens/cache_read_tokens/cache_creation_tokens nullable and duration_ms nullable. Never include cost, token total from Agent result or raw payload.
Binding: {schema_version:1,session_id,task_path (repo relative),branch,bound_at}. read helpers return arrays.

## Verification
Real temporary folders/repos, hook payload fixtures and actual loopback HTTP JSON requests; test concurrent writes, path traversal/symlinks, idempotent binding, duplicate request exports, background/resumed/missing stop, mixed models/effort, missing token fields, coordinator separation and formula-safe CSV. Test child environment without a model call. Run existing workflow suite, new audit tests, validator and staged diff review. No Gradle for tooling changes.
Publish reviewed updates to existing PR #5 after returning it to draft. Final checks tied to head; no merge.

## Accepted critique
- P1: Missing agent_id never implies coordinator. Only repl_main_thread identifies coordinator; other documented subsystems separate, unknown attribution stays unattributed.
- P2: Deduplicate documented request IDs within session+agent; missing IDs are retained as separate observations with duplicate uncertainty, not collapsed by equal tokens/timestamp.
- P3: Exports are provisional snapshots with a cutoff, even after stop hooks. Drain briefly after child exit; final manual export after capture ends. Do not promise lossless delivery.
