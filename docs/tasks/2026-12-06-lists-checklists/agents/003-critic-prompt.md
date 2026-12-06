Assignment: D003, dayflow-plan-critic, W-critic, new, critique

Goal and done condition: Independently critique final plan 002 against the owner's request and the actual code. Done when you return prioritized, actionable findings (blocker / major / minor), each with evidence (file:line or quoted requirement) and a concrete correction, plus explicitly unverified claims listed as gaps. One pass. Budget: at most 12 read/search tool calls; reserve turns for the report. Prioritize requirement gaps, data/migration risks, link/deletion correctness, trip persistence semantics, overengineering, and whether the verification would actually catch failures.

State: branch feat/2026-12-06-lists-checklists, base 2885467, no code changes yet. Snapshot WRITING (plan only).

Read:
- Owner request: docs/tasks/2026-12-06-lists-checklists/prompts/001.md (binding).
- Owner answers: docs/tasks/2026-12-06-lists-checklists/clarifications.md (Q1–Q6, binding).
- Plan under review: docs/tasks/2026-12-06-lists-checklists/agents/002-planner-result.md (the full text of plan 002).
- Source to check claims against, as needed: apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/{TaskRepository,TaskDao,DayflowDatabase}.kt, planner/{WeeklyPlannerViewModel,PlannerUiState}.kt, App.kt; docs/DESIGN.md and docs/DECISIONS.md (D-30, P-15, P-17, P-24, P-29) only where a finding depends on them.

Do not read the planner's draft or any conversation; start from the request and code.

Ownership: READ ONLY. Checks: NO COMMANDS.
Return: outcome; numbered findings with severity, evidence and correction; gaps you could not verify within budget; whether any finding is a blocker to starting implementation.
