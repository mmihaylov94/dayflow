Assignment: D004, dayflow-implementer, W-implementer, new, fix
Goal and done condition: Implement plan docs/tasks/2026-12-04-plain-status-pending/plans/001-fix.md steps 2-3 so plain `node tools/workflow/collector.mjs status` prints the existing pending-update warning exactly once when `report.telemetry.record_pending` is true, and nothing new otherwise.
State: branch bug/2026-12-04-plain-status-pending, base 93d6c3f; RED test already added in tools/workflow/collector.test.mjs (~2850) by the test writer; diagnosis in docs/tasks/2026-12-04-plain-status-pending/diagnosis.md. WRITING.
Decisions (binding):
- In tools/workflow/claude-settings.mjs export the existing text 'A previous telemetry setup update did not complete; rerun telemetry setup or telemetry revert.' as a named constant (e.g. PENDING_UPDATE_WARNING) and use it at the existing push site (:257). No wording change.
- In tools/workflow/collector.mjs import it and, in printStatus (:834-838), when telemetry has no error and record_pending is true, print one line `  Warning: <text>` right after the `Telemetry:` line.
- Plain rendering only: do not add to report.notes or change the report object (JSON unchanged); do not print the whole warnings list; exit-code logic (:806), setup/revert and `telemetry status` unchanged. Print no settings values.
- Do not install/restart/reconfigure the running collector or touch real Claude settings.
Read: the plan; collector.mjs printStatus/status; claude-settings.mjs telemetryStatus.
Ownership: tools/workflow/collector.mjs and tools/workflow/claude-settings.mjs only. The test writer concurrently owns tools/workflow/collector.test.mjs (hardening the RED test's preconditions); do not edit it.
Dependencies: parallel peer W-test-writer (test file only). Join: both finish, then integrated checks run in a separate verification wave.
Checks: NO COMMANDS that run tests now (the test file is changing). You may run `node --check` on your two files.
Return: outcome, changed paths with a short diff summary, any risk or deviation; about 150-250 words.
