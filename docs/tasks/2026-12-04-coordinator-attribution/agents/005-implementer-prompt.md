Assignment: D005, dayflow-implementer, logical worker W-impl, new, phase Fix (group G3, parallel with D006 test writer)

Goal and done condition: Implement plans/001-fix.md step 3 in tools/workflow/audit-report.mjs so
VS Code main-thread requests are attributed to the coordinator. Done when the original RED tests in
tools/workflow/agent-audit.test.mjs (L381–L503, test-file hash 59fb9452b0b323b38e22545b0894573f59392b60)
pass unchanged and the existing tests still pass.

State: branch bug/2026-12-04-coordinator-attribution, HEAD b31ce85; audit-report.mjs unfixed
(d934080d8a1a1cbcad3fee422b5783605731bcd6). The file uses CRLF line endings — preserve them.

Decisions (binding, docs/tasks/2026-12-04-coordinator-attribution/decisions.md):
- DEC-1: after the `agent_id` branch (agent_id always wins), coordinator iff `query_source` is exactly
  'sdk', exactly 'repl_main_thread', or starts with 'repl_main_thread:' (colon required). 'compact'
  stays compaction. Every other or missing label stays unattributed with groupName
  'unattributed:' + (source ?? 'unknown'). Never use model, timing, cwd or missing agent_id alone.
- DEC-2: coordinator groupName = 'coordinator:' + source (one row per session + label).
- DEC-3: do not change saved-row validation, aggregateSaved, savedRow, re-export or the scope set.
Keep request-ID dedup, row schema, warnings and outputs as they are. A small named predicate
(e.g. `isCoordinatorSource`) with a one-line comment citing Claude Code's main-thread labels is fine;
no other refactor.

Read: plans/001-fix.md; audit-report.mjs aggregate() ~L145-210; RED tests L381–L503.

Ownership: write ONLY tools/workflow/audit-report.mjs. Do not edit tests (W-test owns
agent-audit.test.mjs and is concurrently adding guard tests to it), docs, task records, collector
data or settings.

Dependencies: W-test (D006) writes additional tests in parallel against the same contract; do not
read its in-progress edits as stable. Join: both finish, then the coordinator assigns integrated checks.

Checks: you may run `node --test tools/workflow/agent-audit.test.mjs` once after your edit as a
smoke check; note that the test file may be mid-edit by W-test, so report which test names ran.
No other commands that write.

Return: diff summary with line numbers; `git hash-object tools/workflow/audit-report.mjs`; smoke
check outcome; any contract question instead of guessing.
