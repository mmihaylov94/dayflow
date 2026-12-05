Assignment: D007, dayflow-code-reviewer, W-reviewer, new, verify (independent review)
Goal and done condition: Independently review the fix and its regression against the requirements below; return prioritized findings with evidence, or a clean verdict with stated limits. Checks are running in parallel and are PENDING; do not assume they pass — results will be sent to you afterwards.
State: branch bug/2026-12-04-plain-status-pending, base 93d6c3f, FROZEN fingerprint 5d2be7ce05831c137431f3e852887779235f0065087600b882e8680b559599d3. Full diff: docs/tasks/2026-12-04-plain-status-pending/evidence/001-diff.patch (tools/workflow/claude-settings.mjs, collector.mjs, collector.test.mjs).
Requirements (user acceptance):
- Plain `node tools/workflow/collector.mjs status` displays the existing actionable pending-update warning exactly once when configuration is pending (telemetryStatus record_pending), and not when configuration is complete.
- Existing JSON output (`status --json`), exit-code semantics, `telemetry status`, and setup/revert recovery behavior are preserved.
- Diagnostic output exposes no configuration secrets.
- Fix is focused; a regression exercises the actual plain-text output with isolated fixtures and must have failed before the fix.
Evidence: diagnosis docs/tasks/2026-12-04-plain-status-pending/diagnosis.md; plan plans/001-fix.md; RED evidence agents/002-test-writer-result.md and agents/003-investigator-result.md.
Read: the diff; printStatus/status in collector.mjs; telemetryStatus in claude-settings.mjs; the new test (~collector.test.mjs:2850) and helpers it uses (fakeWorld, failNextRenameTo, freePort). Look for: duplicate warning paths, error/invalid-record branches, plain output of other commands, env leakage in the test, test robustness on Linux/Windows CI.
Ownership: READ ONLY.
Return: verdict (approve / changes required); numbered findings with severity (blocker/major/minor/nit), file:line and evidence; gaps you could not verify; about 250-400 words.
