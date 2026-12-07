Assignment: D003, dayflow-plan-critic, W-critic, new, critique

Goal and done condition: Independently critique the finalized plan against the owner's request and the actual code. The finalized plan is plans/002-final.md, which amends plans/001-draft.md; sections 2, 4 and 5 of 001-draft remain in force. Report prioritized, actionable findings with evidence (file:line or plan section), each tagged blocker / major / minor, covering: requirement gaps against prompts/001.md (every numbered section and the walkthrough); data-loss or migration risks (v5→v6, Room 2.8.5 AutoMigration with the retained trip entities, checklist orphan paths, generation copying); correctness of the completion semantics (U-1 flags, auto-complete/reopen, retries, reminders, linked List items); the week-bounded deadline write boundary and recurrence interaction; overengineering or unrequested scope; missing or weak verification; feasibility of the ownership split and the J1/J2 joins. Done when the report is complete within budget. Do not rewrite the plan.

State: branch feat/2026-12-06-navigation-task-checklists, base 5292be1, snapshot WRITING (no code changes yet).

Decisions (binding; do not reopen): owner answers U-1 to U-4 and coordinator decisions C-1, C-2 in docs/tasks/2026-12-06-navigation-task-checklists/decisions.md (clarifications.md has the verbatim questions/answers). The owner approved this as a pre-trial scope change that supersedes earlier decisions where they conflict. Navigation placement is an agent default pending owner review (no reference app exists in the repo). You may flag if a decision creates a concrete risk, but do not re-argue preferences.

Read: prompts/001.md; plans/002-final.md; plans/001-draft.md sections 2, 4, 5 (and others only for context); decisions.md; AGENTS.md architecture rules; then only the code needed to verify specific claims under apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/ (e.g. data/DayflowDatabase.kt, data/TaskRepository.kt delete/generation paths, data/ListDao.kt, data/TaskOperations.kt, planner/WeeklyPlannerViewModel.kt) and composeApp/schemas/.

Budget: at most 12 read/search tool calls; reserve turns for the report. Prioritize data and requirement risks and the verification route. Report unverified claims as gaps, not findings.

Ownership: READ ONLY. Checks: NO COMMANDS. Dependencies: none; you are the only active worker; you have not seen the planner's conversation.
Return: outcome; numbered findings (severity, evidence, recommended correction); gaps you could not verify within budget.
