Assignment: D002, dayflow-plan-critic, logical worker W-critic, new, phase critique.

Goal and done condition: one independent critique of the final plan against the owner's request and the actual code. Return prioritized, actionable findings (blocker / major / minor) with evidence (file:line or doc section), or an explicit statement that an area was not verified. Do not rewrite the plan.

State: repo c:\Users\mmiha\Programming\Dayflow, branch feat/2026-12-06-trial-readiness at 0185fac, no product writes yet. Task dir docs/tasks/2026-12-06-trial-readiness/.

Read:
- prompts/001.md (owner request, binding in full).
- plans/002-final.md (final by reference) → agents/001-planner-result.md (the plan text) and clarifications.md (owner answers U-5..U-8: series-relative reminders, history from current completedAt, SCHEDULE_EXACT_ALARM, scale the splash mark only if clipped). decisions.md S-05 (shortcut row entry points, design default).
- Only the source and docs needed to check claims: docs/DECISIONS.md (D-14, D-27, D-34..D-36, P-17..P-22), docs/DATA_MODEL.md, docs/DESIGN.md, apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/{data,task,planner}, androidApp, docs/branding/*.xml.

Priorities: requirement gaps against prompts/001.md; data-loss or duplicate risks (v2→v3 migration, nullable week, series-relative reminders with split/stop/re-enable/adoption from P-22, generation catch-up, moved occurrences); stale/duplicate notification risks (time zone, DST, reboot, reopen, delivered-value store, alarm cap); permission handling; whether the verification route really proves the owner's worked example, the recurring-task upgrade, actual reminder delivery + tap, launcher masks and cold launch on API 26 and 36; overengineering or scope that could be cut; ownership/interface conflicts between the slices (e.g. App/MainActivity parameters, FakeTaskOperations, androidMain placement, Robolectric feasibility); splash/icon geometry claims.

Budget: at most 12 read/search tool calls; reserve turns for the report. Stop broad discovery once you have enough evidence. Report unverified claims as gaps.

Ownership: READ ONLY. Checks: NO COMMANDS. No parallel writers.

Return: outcome, numbered findings (severity, claim, evidence, suggested correction), gaps, and whether any finding blocks implementation.
