Assignment: D003, dayflow-test-writer, logical worker W-test, new, phase Prove (RED regression)

Goal and done condition: Add a minimal focused regression in tools/workflow/agent-audit.test.mjs that
fails on the UNFIXED production code because VS Code main-thread requests (`query_source:'sdk'`, no
agent_id) are classified `unattributed` instead of `coordinator`. Run it and report the exact failing
assertion. Do not modify production code.

State: branch bug/2026-12-04-coordinator-attribution at b31ce85 (origin/main); production code unchanged.

Decisions (binding; docs/tasks/2026-12-04-coordinator-attribution/decisions.md):
- DEC-1 coordinator = bound session, no agent_id, query_source exactly 'sdk', exactly
  'repl_main_thread', or starting with 'repl_main_thread:'. 'compact' → compaction. Everything else
  (generate_session_title, prompt_suggestion, unknown labels, missing label) stays unattributed under
  its own label. agent_id always wins.
- DEC-2 coordinator rows are one per (session, source label); a row's query_source is that label.
- DEC-3 saved rows are never reclassified.

Read: diagnosis.md and agents/001-investigator-result.md "Smallest RED regression cases" in the task
dir; tools/workflow/audit-report.mjs aggregate() (~L145-210), toCsv/markdown writers, aggregateSaved/
savedRow (~L470-560); existing tests near agent-audit.test.mjs L366-436 and their `api(...)`/binding helpers.

Write (new test(s) beside L366, reusing existing helpers; synthetic prompt-free metadata only):
1. Minimal RED: one bound `sdk` request without agent_id → scope 'coordinator', summary.coordinator_rows 1.
2. Mixed session: sdk (opus, high), generate_session_title (haiku), prompt_suggestion (opus, high —
   same model/effort as sdk), unknown-background, compact, repl_main_thread:outputStyle:Explanatory,
   and an agent request with agent_id + query_source 'sdk'. Assert scopes/labels per DEC-1/DEC-2,
   precedence of agent_id, and that total request count, every token total and token_field_coverage
   equal the sums of the inputs (classification moves rows only).
3. Isolation: sdk in two sessions bound to the same task → two coordinator rows with distinct
   session_ids; an sdk session bound to a different task is excluded from this task's report.
4. Dedup guard: same request_id delivered as 'sdk' and as 'prompt_suggestion' counted once.
5. Output consistency: CSV row for the sdk request has scope 'coordinator'; Markdown shows it as
   coordinator; aggregateSaved(report) keeps coordinator_rows and totals.
6. Saved guard: a saved snapshot row with scope 'unattributed', query_source 'sdk' still validates and
   is reported unchanged (not reclassified).
Keep it tight; cases that already pass on unfixed code are guards — label them as such in your report.

Ownership: write only tools/workflow/agent-audit.test.mjs. No fixtures under docs/tasks. Do not touch
production code, collector data, settings or snapshots.

Checks (you own the check slot): `node --test tools/workflow/agent-audit.test.mjs`, and if the repo
uses it, `DAYFLOW_REQUIRE_OVERRIDES=1 node --test tools/workflow/agent-audit.test.mjs`. Record
`git rev-parse HEAD`, `git hash-object tools/workflow/agent-audit.test.mjs tools/workflow/audit-report.mjs`,
node version and OS.

Return: tests added (names, line range); exact command(s); which tests fail and the verbatim failing
assertion messages; which pass (guards); environment/hashes; any product defect beyond the diagnosis.
