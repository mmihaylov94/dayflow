# Diagnosis: plain collector status omits the pending-update warning

## 2026-12-04 — reproduction and root cause (D001, CONFIRMED)

Evidence: [agents/001-investigator-result.md](agents/001-investigator-result.md).

- Symptom reproduced with isolated fixtures (temporary HOME/profile, fake scheduler/health/exec,
  injected rename failure). `status --json` reports `telemetry.record_pending: true` and the warning;
  `telemetry status` reports it; plain `status` prints only the `Telemetry:` line and `Exit: 0`.
- Root cause: `status()` stores the full `telemetryStatus()` result in `report.telemetry`
  (tools/workflow/collector.mjs:801-805), but `printStatus()` (:834-838) renders only settings,
  configured, effective and conflicts; it never reads `record_pending` or `warnings`.
- Warning source: tools/workflow/claude-settings.mjs:257 (pushed once, de-duplicated at :271).
- Previously known and deferred (finding O2 of the background-token-collector task); documented in
  docs/AGENT_AUDIT.md:121-122 and docs/WORKFLOW_PLATFORM_ROADMAP.md:24.
- Rejected alternatives: missing data (JSON shows it), test guard interference (existing X1/status
  tests pass, none asserts the plain pending output).

## 2026-12-04 — RED regression (D002) and cause confirmation (D003, CONFIRMED)

Evidence: [agents/002-test-writer-result.md](agents/002-test-writer-result.md),
[agents/003-investigator-result.md](agents/003-investigator-result.md).

- Test: `[A10][X1] plain status shows the pending-update warning exactly once while a telemetry setup
  update is pending, and not after setup is rerun` (tools/workflow/collector.test.mjs ~2850).
- Command: `node --test --test-name-pattern "plain status shows the pending-update warning" tools/workflow/collector.test.mjs`
- RED: 1 fail at collector.test.mjs:2874, `0 !== 1` (warning count in plain stdout) after the
  injected EPERM produced `RECORD_NOT_FINALIZED`.
- Environment: Windows 11 10.0.26300, Node v26.13.1, base 93d6c3f, production unchanged.
- Fingerprint: cd9bbd2450e02173f6f0aed32c73f39e4b5dd5369b27f6af01da67ac81902dca (stable across both runs).
- Investigator confirmed in the same fixture that JSON and telemetryStatus show `record_pending=true`
  with one warning while plain shows zero, and noted non-invalidating test hardening items.
