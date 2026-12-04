Assignment: D005, dayflow-test-writer, W-test-writer, resume, fix (prepare tests, parallel with implementer)
Goal and done condition: Harden the RED regression's preconditions without weakening or removing its core plain-output assertions, per the investigator's confirmation (docs/tasks/2026-12-04-plain-status-pending/agents/003-investigator-result.md, weaknesses 1-3).
Delta since your last assignment: diagnosis CONFIRMED; fix plan at docs/tasks/2026-12-04-plain-status-pending/plans/001-fix.md. The implementer will export the warning text from tools/workflow/claude-settings.mjs as a named constant and print `  Warning: <text>` once in plain status. Keep the test's own literal (do not import the constant: this keeps the regression independent of the fix and avoids reading changing files).
Changes to make:
1. Before the plain-output warning-count assertion, run `status --json` in the same pending state and assert `telemetry.record_pending === true` and the warning appears exactly once in the JSON stdout (guards against a fix that also adds it to report.notes).
2. Replace `w.port + 1` with an existing free-port helper (e.g. `await freePort()` if present in the file).
Keep: exact-once plain count while pending, 0 after successful setup rerun, unchanged exit code vs clean status, not on stderr, no `secret-marker`.
Ownership: tools/workflow/collector.test.mjs only. Implementer concurrently owns collector.mjs and claude-settings.mjs; do not read them as a stable snapshot.
Checks: NO test runs now (production is changing); `node --check tools/workflow/collector.test.mjs` is allowed. You will run checks in the verification wave.
Return: outcome, changed lines summary, deviations; about 100-200 words.
