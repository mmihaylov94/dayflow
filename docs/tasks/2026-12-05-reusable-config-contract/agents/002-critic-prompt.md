Assignment: D002, dayflow-plan-critic, W-critic, new, plan critique (one pass)
Goal and done condition: Independently critique the final plan for roadmap step 3 (reusable project configuration contract) for requirement gaps against the brief, overengineering, data/audit risks, unsafe permission/gate/secret semantics, and missing or weak verification. Done when you return prioritized, actionable findings (blocker/major/minor) with evidence, or explicitly state none at a level.
State: branch feat/2026-12-05-reusable-config-contract, base 53f6178, WRITING (audit only; no deliverable files exist yet).
Decisions (binding):
- Brief is authoritative: docs/tasks/2026-12-05-reusable-config-contract/prompts/001-brief.md. Design only — no loader, no runtime tooling refactor, no app change, no new repo, no collector/global-settings change, no packages, no PostgreSQL. No artificial tests or production code.
- User answer (clarifications.md Q1): task overrides narrow only; profile changes only on explicit user instruction, recorded as requested overrides; raising caps/removing gates needs a reviewed shared-defaults change.
- Final plan = draft (decisions.md D-02): agents/001-planner-result.md. Planner routine choices are listed at its end and are open to challenge.
Read: the brief; the plan; then verify specific claims you judge material against source — e.g. tools/workflow/start-task.mjs, fingerprint.mjs, validate.mjs, .claude/agents/*.md frontmatter, .github/workflows/*.yml, docs/CI.md, docs/AGENT_AUDIT.md, docs/WORKFLOW_PLATFORM_ROADMAP.md (steps 3–5 and F-01..F-05). Do not do broad historical-audit discovery.
Budget: at most 12 read/search tool calls; reserve turns for the report. Report unverified claims as gaps, not findings or a clean pass.
Ownership: READ ONLY.
Dependencies: none; sole active worker. The planner will be resumed only for accepted findings that change the plan.
Checks: NO COMMANDS.
Return: outcome; numbered findings each with severity, evidence (file:line or brief/plan section), concrete recommended change; gaps you could not verify; tool calls used.
