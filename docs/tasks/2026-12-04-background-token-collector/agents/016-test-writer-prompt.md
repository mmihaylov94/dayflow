Assignment: D016, dayflow-test-writer, logical worker W-tests, RESUME (fourth assignment; after D008, D010, D011), phase Repair round 1 — tests (group G8, parallel with D014 W-impl-A and D015 W-impl-B)
Goal and done condition: Fix your test bugs and add tests for the repair contract, written against the contracts in agents/014-implementer-a-prompt.md and agents/015-implementer-b-prompt.md (read both in full). Done when your two test files implement the items below; you will be resumed to run checks on the new frozen snapshot.
State: WRITING — implementers are editing source in parallel. Do not treat their files as stable; write to the contract. You may run `node --check` on your files only; do not run test suites now.
Delta since your last assignment: review reviews/002-code.md; dispositions decisions.md R-series. Your items:
- D011 test bug: listTestTasks (collector-lifecycle.test.mjs:361-367) dedupes names (one schtasks row per trigger).
- R8: set process.env.DAYFLOW_REQUIRE_OVERRIDES='1' at the top of collector.test.mjs so in-process main() tests are guarded too; adjust tests that relied on unguarded defaults. Add: `run --config` with port 4319/4320 refused under the guard.
- R1: in-process/CLI tests now must set DAYFLOW_AUDIT_HOME equal to the data dir passed to install (install refuses otherwise); add tests: mismatched or unset DAYFLOW_AUDIT_HOME under the guard → install exit 1 naming DAYFLOW_AUDIT_HOME, nothing installed; status note containing "DAYFLOW_AUDIT_HOME" when install.json data_dir differs.
- R3/R9: acquireLock read I/O error → 'wait' (simulate via an injected or OS-level unreadable lock if feasible; otherwise document why not testable); corrupt content → takeover; own instance_id → acquired; two concurrent acquirers on the same stale lock (yielding probe) → exactly one 'acquired'; heartbeat with lock deleted → republished, returns true. Keep the existing retry only if still justified; the review showed it cannot mask a wrong outcome — say so in a comment.
- R2: /health unknown_sessions reflects the last sweep's cached count (e.g. creating an unknown session after startup does not change it until the next sweep).
- R4: tombstone sweep — no `.sweep-*` directory counted as a session; a session whose session.json appears before deletion survives (use a deterministic seam if the store offers one; otherwise test restore logic via a pre-created tombstone containing session.json, or document).
- R5: rollback after a failing scheduler.create on first install leaves no install.json (status exit 2); on an update, the previous task is run again.
- R6: telemetry setup with a missing settings parent dir → SETTINGS_DIR_MISSING, CLI message mentions "--settings", nothing written.
- R7: applySetup with a record for another settings path → RECORD_MISMATCH, nothing written.
- R10: restartDelay first delay asserted as exactly 1000; mentions() boundary (`…\collector2\…` not ours) via verifySupervisor/ownership seam if exported; CLAUDE_CONFIG_DIR warning present; bind non-conflict registerSession failure → exit 0 with warning (spawned copy in temp fixture).
Safety: unchanged (temp homes, guard, never real paths/ports/settings/non-DayflowTest names).
Ownership: tools/workflow/collector.test.mjs, tools/workflow/collector-lifecycle.test.mjs only.
Checks: PREPARE — node --check only.
Return: tests added/changed mapped to R-items, any item judged untestable with reason, assumptions beyond the two contracts.
