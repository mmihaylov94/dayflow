Assignment: D007, dayflow-test-writer, W-test, RESUME of D006, phase Verify (group G4, parallel with D008 reviewer and D009 docs draft). You are the single check runner (dayflow-test).

Goal and done condition: Run the GREEN verification on the frozen snapshot and the live
before/after attribution comparison. Report exact outcomes; no edits.

State: STABLE freeze 2026-12-04T14:53:09Z, fingerprint
ab4d3462632f30c9c6aea2035d9810a17c8af47c3e752baaa3a70f0445769669, base b31ce85.
audit-report.mjs c6e78a4be57720e240fd6164a1da63faf54cdf73; agent-audit.test.mjs
06fedc5187ea06930aa70120d01fbec059edd18f. RED block verified byte-identical by the coordinator.

Delta since your last assignment: W-impl implemented DEC-1/DEC-2 (+4/−1 in aggregate(); predicate
isCoordinatorSource). Its smoke run (38/38) was preliminary on moving files — not evidence.

Checks (in order, from repo root; record fingerprint immediately before and after the whole set):
1. `node tools/workflow/fingerprint.mjs`
2. `node --test tools/workflow/agent-audit.test.mjs` — original RED tests (L381–L503) must pass; list them.
3. `node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs`
4. `node tools/workflow/validate.mjs`
5. Live comparison (READ ONLY on real stores; outputs only in scratchpad):
   S=C:/Users/mmiha/AppData/Local/Temp/claude/s/355658740379/scratchpad
   `node $S/attribution-evidence.mjs C:/Users/mmiha/Programming/Dayflow C:/Users/mmiha/Programming/Dayflow "$LOCALAPPDATA/Dayflow/agent-audit" docs/tasks/2026-12-04-coordinator-attribution $S/frozen-ids.json $S/after.json`
   (frozen-ids.json already exists, so the same 97 event IDs are reused; before.json was produced
   by the unfixed b31ce85 module at $S/base). Compare before.json vs after.json: api_request_count,
   total_tokens, per-field tokens and field_coverage must be identical; report how scopes moved.
6. `node tools/workflow/fingerprint.mjs`
Do not run any task export into docs/tasks, do not touch collector data/settings.

Ownership: READ ONLY (scratchpad outputs only).

Return: per command: exit status, counts, failures verbatim; RED test names passing; fingerprints
before/after; Node/OS; before/after comparison table; limitations.
