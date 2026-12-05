Task directory: docs/tasks/2026-12-05-deadlines-recurrence (relative paths below are inside it unless repo-rooted).

Assignment: D002, dayflow-plan-critic, W-critic, new, critique
Goal and done condition: Independently critique the final plan (plans/001-draft.md, canonical text agents/001-planner-result.md) against the binding request prompts/001.md and the user answers in clarifications.md (U-1..U-4 in decisions.md). Return numbered findings (severity blocker/major/minor, plan step/file, evidence, consequence, smallest fix), or "No blocking findings" with inspection limits.
State: branch feat/2026-12-05-deadlines-recurrence at origin/main 776bda4; no implementation started.
Decisions: User answers: 7-day catch-up; "This and following" replaces later unfinished occurrences (completed kept); editor order Title, Category, Notes, Week, Due date, Repeat, delete last; roadmap "v1.1: Trial readiness", only Today removed from v2. Plan accepted as final by reference (C-1). Scope: Inbox, unfinished-task review, completion history, reminders are follow-ups only.
Focus (priority order): (1) data safety of schema v2 / Migration(1,2) vs Room schema validation and the unique (series_id, occurrence_date) design; (2) recurrence correctness: duplicates, high-water mark vs catch-up, split/stop/delete semantics vs prompt section 4, the "each later occurrence appears in its due week even if an earlier one is unfinished" rule, bounded generation and long absence; (3) overview/category consistency (same occurrence, single completion, counts by assigned week) and date-change refresh (midnight, resume, time zone) incl. the Android receiver approach; (4) header requirements (wrap between dates at 200%, accessible name, no-op on current week); (5) verification adequacy for prompt section 5 incl. the emulator steps (device clock changes, upgrade-in-place); (6) overengineering or missing pieces.
Read: the plan; prompts/001.md; relevant code in apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/{data,task,planner}, androidMain AndroidTaskStorage.kt, apps/mobile/androidApp/.../MainActivity.kt, schemas/.../1.json, commonTest FakeTaskOperations.kt. Consult docs only where a finding depends on them.
Ownership: READ ONLY.
Dependencies: sole active worker.
Checks: NO COMMANDS.
Budget: at most 12 read/search calls; reserve turns for the report. Report unverified claims as gaps.
Return: outcome first, numbered findings, gaps, and the single next action.
