Assignment: D009, dayflow-code-reviewer, logical worker W-review, new, phase review (code review 001).

Goal and done condition: an independent, prioritized review of the complete uncommitted diff on branch feat/2026-12-06-trial-readiness against base 0185fac and plan 003, with evidence (file:line). Content is frozen: fingerprint c494fc0c9edf23e9992f5f9796189d2b1fb3aacbcaedef9a48f531ebb9d32f29, captured by `node tools/workflow/fingerprint.mjs --manifest`. Report findings by severity: blocker, major, minor, nit. A clean area needs no prose.

Scope: everything under apps/mobile changed or added since 0185fac (git status shows the set). That includes commonMain task/, data/, reminder/, planner/, App.kt; androidMain reminder/ and planner/TimeFormat.android.kt; androidApp manifest, DayflowApplication, MainActivity, res/**; gradle files; schemas 3.json; and all new or changed tests. Out of scope: docs/ (not yet updated) and docs/branding/ (approved assets; check only that the res copies of dayflow_launcher_foreground.xml and dayflow_splash_mark.xml are byte-identical to docs/branding/).

Read: AGENTS.md; the plan (docs/tasks/2026-12-06-trial-readiness/agents/001-planner-result.md plus the delta 003-planner-result.md, where the delta wins); decisions.md (U-5..U-9, S-05, S-08, C-1..C-14); the four implementation/test results agents/004..008-*-result.md for claimed behaviour and deviations; docs/DESIGN.md for the Iris/I2 conformance of the new screens; docs/DATA_MODEL.md and DECISIONS P-17..P-22 for series semantics.

Focus on:
1. Data safety: the AutoMigration 2→3 keeps every row, ID and series field; destructive fallback is off; the moveTasks transaction and preconditions throw before any write; the D-17 no-op; C-2, C-7 and C-8.
2. Reminder correctness: stale or duplicate notifications (C-4 mutex, delivered record, tag); the C-5 rule as built (a late post only if updatedAt ≤ reminder time); the 24 h window only for Boot/TimeZoneChanged/TimeChanged; the forget entries now kept in the scheduled record (A's deviation; the KDoc in task/Reminder.kt is known to be stale and is a planned repair, so confirm its wording); DST resolution; the daily wake present only while a template is active; the 50 cap; PendingIntent flags and identity; exported components (the dayflow:// VIEW filter is exported: check it cannot be abused to do more than open an editor); no INTERNET; goAsync use.
3. The notification tap under C-6, and the boundary between MainActivity and App.
4. The UI against the plan and DESIGN.md: the weekly planner stays home; the AC-15 fast path is unchanged; due-today stays inline; history rows are tap-only; review checkboxes are never completion controls; accessibility names; copy in PlannerText.
5. Splash and icon config: core-splashscreen with no keep-on-screen condition and no second splash; adaptive plus monochrome icons; the themes.
6. Whether the tests prove the ACs (AC-34..AC-56) or merely exercise code. Name the missing or weak tests.
7. The planner's two extensions (C-14) and implementer A's C-5 side effect: confirm or challenge them.

Ownership: READ ONLY. Checks: no commands; the coordinator runs `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest` on this content in parallel, and its result will be given to you if needed.

Return: an outcome line, then numbered findings (severity, file:line, evidence, consequence, smallest fix), what you checked and found correct (brief), and the gaps you didn't check.
