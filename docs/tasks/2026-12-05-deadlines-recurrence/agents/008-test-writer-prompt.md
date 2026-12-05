Assignment: D008, dayflow-test-writer, W-test, resume, integration check (J2a)
Goal and done condition: Reconcile your tests with the now-stable data/task code from D006 (report: agents/006-implementer-result.md), apply the implementer's requested fake changes, then run the host suite once and report. Product code is frozen: the implementer is idle until your report.
State: J2a join. Product files (commonMain/androidMain/schemas) stable as of D006; you are the only writer (tests only) and the sole check runner.
Delta since your last assignment:
- D006 applied C-7 (repeatsAfter via next grid date) and C-6 (trimmed comparison) — your note that they were missing was a moving-snapshot read; re-check.
- AutoMigration(1,2) was chosen; Room's generated SQL rebuilds tasks (copy into _new_tasks). TaskMigrationTest must stay approach-agnostic.
- Schema/names: see TaskSeriesEntity.kt, TaskEntity.kt, TaskDao.kt and schemas/.../2.json; fix RecurrenceTestSupport.kt raw SQL to match.
- New symbols: TaskDueOrder, formatDueLabel(due, today, completed), PlannerText.DUE_TODAY/dueOn()/overdueSince().
- Repository choices to cover: completed row on the new anchor date stays in the old series on split; moved completed rows keep updated_at; deleteTask reads in a transaction; ids from newTaskId lambda (check whether inside the transaction before relying on it).
- Requested fake changes: (1) editTask C-8 order: check "This occurrence changed the repeat" as soon as the stored row exists, before scriptedRejections and validation; (2) use TaskDueOrder in observeUnfinishedDueThrough.
Ownership: commonTest/**, androidHostTest/**, androidDeviceTest/** only. Never edit product code; report product defects with the failing test, assertion, expected/actual.
Checks: sole check slot. Run `./gradlew :composeApp:checkSharedSources :composeApp:testAndroidHostTest --console=plain` from apps/mobile (see .claude/skills/dayflow-test/SKILL.md). This is an integration check, not the final verification wave; no manifest needed. Do not weaken assertions to pass. You may fix test-side errors (compile errors, wrong test premise) and rerun; distinguish those from product defects.
Return: outcome, test counts (total/failed), product defects (test, assertion, expected/actual, suspected cause/file), test-side fixes made, next action. Keep the log path, not the log.
