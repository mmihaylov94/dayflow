Assignment: D006, dayflow-test-writer, W-test, RESUME of D003, phase Fix (group G3, parallel with D005 implementer)

Goal and done condition: Add guard tests for the gaps the investigator found (D004) to
tools/workflow/agent-audit.test.mjs, against the settled contract. PREPARE: write only; do not treat
production code as stable while W-impl edits it.

Delta since your last assignment: Investigator CONFIRMED your RED (minimal failure is at L388, not
L387). Plan plans/001-fix.md written. W-impl is now changing tools/workflow/audit-report.mjs per
DEC-1/DEC-2 (coordinator iff no agent_id and query_source 'sdk' | 'repl_main_thread' |
starts with 'repl_main_thread:'; groupName 'coordinator:' + source). Gaps to cover:
1. Near-miss labels stay unattributed under their own label: 'repl_main_threadX', 'sdk-helper'
   (and e.g. 'sdk:x' if cheap).
2. `hook_agent` without agent_id stays unattributed.
3. One session with both exact 'repl_main_thread' and 'sdk' → two coordinator rows, one per label.
4. Per-task re-export across the scope change: an existing saved snapshot with an
   `unattributed | sdk` row for a session whose raw events are still available locally, refreshed
   via the existing export/refresh path, ends with only the `coordinator | sdk` row for that session
   and identical request count, token totals and field coverage. Reuse the existing refresh test
   setup (temporary repo/store helpers near the existing agent-row refresh test); no fixtures under
   docs/tasks.

Binding: keep the original RED tests L381–L503 byte-for-byte intact (they are the regression).
Append new tests after them. Synthetic prompt-free metadata only.

Ownership: write ONLY tools/workflow/agent-audit.test.mjs. Do not touch production code.

Checks: PREPARE ONLY — no test runs while W-impl is writing. The coordinator will assign the
integrated GREEN run after both of you finish.

Return: tests added (names, line ranges); confirmation that L381–L503 are unchanged; resulting
`git hash-object tools/workflow/agent-audit.test.mjs`; any contract question.
