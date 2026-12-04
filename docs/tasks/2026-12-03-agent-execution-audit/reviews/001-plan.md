# Independent plan critique

2026-12-03. Codex workflow_plan_critique.

Three risks to address; the overall design fits the requested scope.

1. High — Missing agent identity must remain unattributed. The schema allows agent_id: null, but the reporting plan distinguishes coordinator from subagents. A missing ID alone cannot establish that a request belongs to the coordinator. Classify requests only from documented attribution fields; otherwise retain an unattributed bucket and expose its token total and coverage. Never assign events by timing or the currently active agent.

2. Medium — Specify deduplication when request IDs are missing. The plan makes both request IDs nullable. Do not deduplicate all null-ID events together or use model/token counts as a substitute identity. Use a valid documented request identifier when available; retain unidentified observations separately and mark their duplicate status uncertain. Test legitimate identical requests as well as duplicate deliveries.

3. Medium — Define receiver shutdown and report finalization. Export can occur while Claude is still running and telemetry is buffered. Keep in-session exports explicitly provisional, allow a bounded drain after the child exits, and document a final export command after capture stops. Do not label totals complete merely because a stop hook was observed. This matters particularly for comparing short runs, where the final requests may represent much of the usage.

The separation of configured versus observed profiles, token-only storage, immutable session binding, concurrent event files, and explicit CLI/VS Code setup are good choices. No dashboard or broader telemetry framework is needed.
