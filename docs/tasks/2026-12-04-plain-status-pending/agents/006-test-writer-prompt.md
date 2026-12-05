Assignment: D006, dayflow-test-writer, W-test-writer, resume, verify (sole check runner)
Goal and done condition: On the frozen snapshot, run the original regression GREEN and the scoped workflow-tooling checks via the dayflow-test approach; record fingerprint before/after each command.
State: FROZEN snapshot fingerprint 5d2be7ce05831c137431f3e852887779235f0065087600b882e8680b559599d3; manifest docs/tasks/2026-12-04-plain-status-pending/evidence/001-content.json; diff evidence/001-diff.patch. Implementer exported PENDING_UPDATE_WARNING (claude-settings.mjs) and prints `  Warning: <text>` in printStatus when record_pending is true.
Ownership: READ ONLY (no file edits). If a test fails, report it; do not fix.
Checks (in order, one runner, no Gradle):
1. `node --test --test-name-pattern "plain status shows the pending-update warning" tools/workflow/collector.test.mjs`
2. `node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs`
3. `node tools/workflow/validate.mjs`
Constraints: isolated fixtures only; do not install/restart/stop the running collector or touch real Claude settings. Opt-in real scheduled-task/real-Claude checks stay off.
Parallel peers: independent code reviewer and read-only docs updater; nobody writes.
Return: per command — exit code, pass/fail/skip counts, duration, any failure excerpt verbatim; fingerprint before/after; environment (OS/Node, relevant env such as DAYFLOW_* opt-ins unset); about 200 words.
