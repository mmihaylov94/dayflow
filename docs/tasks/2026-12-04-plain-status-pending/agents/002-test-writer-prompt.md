Assignment: D002, dayflow-test-writer, W-test-writer, new, prove (RED)
Goal and done condition: Add one minimal regression in tools/workflow/collector.test.mjs that fails on the current, unfixed production code because plain `status` output omits the pending-update warning. Done when you have run it, it fails for that reason (not setup), and you report command, failing assertion, environment and fingerprint.
State: branch bug/2026-12-04-plain-status-pending at 93d6c3f; production code unchanged; diagnosis CONFIRMED in docs/tasks/2026-12-04-plain-status-pending/agents/001-investigator-result.md (read it).
Binding facts/constraints:
- Root cause: printStatus (tools/workflow/collector.mjs:834-838) ignores report.telemetry.record_pending / warnings; JSON and `telemetry status` already include them.
- Exact warning (claude-settings.mjs:257): 'A previous telemetry setup update did not complete; rerun telemetry setup or telemetry revert.'
- Use existing isolated helpers: fakeWorld (collector.test.mjs:2582) with w.run(['status']); create the pending state with failNextRenameTo(t, recordPath, { skip: 1 }) (:1218), the case where plain output is otherwise identical. Follow how existing X1/status tests set up setup + interruption.
- Assert on the actual plain-text stdout: pending warning appears exactly once while pending; after a successful rerun of telemetry setup it is absent; exit code is the same as without the pending state (unchanged semantics); no `secret-marker` (or the fixture's secret) in the output. Count occurrences of the warning string rather than matching the whole warnings list (inherited CLAUDE_CODE_ENABLE_TELEMETRY may add an unrelated warning).
- Optionally import the warning text if it is exported; do not edit production files to export it (the implementer owns production code).
- Never touch real Claude settings, and do not install/restart/stop the running collector.
Read: the investigator result above; collector.test.mjs helpers named above and nearby X1 tests.
Ownership: tools/workflow/collector.test.mjs only. No production, docs or audit edits.
Dependencies: none active; implementation waits for this RED.
Checks: run `node --test --test-name-pattern "<your test name>" tools/workflow/collector.test.mjs` and record `node tools/workflow/fingerprint.mjs` before/after the run. Do not run other suites now.
Return: outcome; test name and location; exact command; failing assertion message (verbatim excerpt); environment (OS/Node); fingerprint; any deviation; about 250 words.
