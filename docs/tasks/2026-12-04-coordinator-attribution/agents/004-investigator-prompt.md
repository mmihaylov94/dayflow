Assignment: D004, dayflow-bug-investigator, W-investigator, RESUME of D001, phase Prove (RED confirmation)

Goal and done condition: Confirm that the new RED regression fails because of the diagnosed cause
(exact-match `repl_main_thread` coordinator rule in audit-report.mjs aggregate()), not a setup,
helper or fixture problem. Verdict CONFIRMED / NOT CONFIRMED with evidence.

State: HEAD b31ce85, audit-report.mjs unchanged (hash d934080d8a1a1cbcad3fee422b5783605731bcd6);
tools/workflow/agent-audit.test.mjs modified by W-test (hash 59fb9452b0b323b38e22545b0894573f59392b60),
new tests L381–L503. Stable: no writer active.

Delta since your last assignment: coordinator recorded DEC-1 (your criterion: no agent_id and
query_source 'sdk' | 'repl_main_thread' | 'repl_main_thread:*'; compact → compaction; else
unattributed), DEC-2 (one coordinator row per session + source label), DEC-3 (saved rows never
reclassified). Docs research: `sdk` undocumented; `agent_id` "Absent on main-session ... events".
W-test result (docs/tasks/2026-12-04-coordinator-attribution/agents/003-test-writer-result.md):
`node --test tools/workflow/agent-audit.test.mjs` → 34 tests, 30 pass, 4 fail (tests at L385, L395,
L443, L474); guards L460, L489 pass; minimal failure `'unattributed'` !== `'coordinator'` at L387.

Read: the new tests L381–L503 and their helpers; rerun the command yourself.

Ownership: READ ONLY (scratchpad only). Checks: `node --test tools/workflow/agent-audit.test.mjs`.

Return: verdict; for each failing test, whether the failure is caused by the diagnosed rule; any test
assertion that over-specifies beyond DEC-1..3 or could pass for the wrong reason; gaps.
