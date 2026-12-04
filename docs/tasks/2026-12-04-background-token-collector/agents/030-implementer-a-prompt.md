D030 — W-impl-A (RESUME). Implement your D029 design for X1. The regression now fails on unchanged production code (D028: collector.test.mjs, tests tagged [A10][X1] ~L1257–1305; 126 tests, 124 pass, 2 fail — retry conflict on OTEL_EXPORTER_OTLP_LOGS_ENDPOINT; revert reports it drifted).

Ownership (write): tools/workflow/claude-settings.mjs only. Do not edit tests; if a test looks wrong, report it.

Design accepted as proposed (decisions.md, X1), with two notes:
- If the clean-record write after a successful settings rename fails, let the error surface, but the settings are already applied and a rerun finalizes the record — make sure the thrown error/message does not claim "nothing was changed".
- Keep `telemetryStatus` additions minimal (record_pending + one warning) and keep the managed-values-only rule: `previous` holds only setup's own earlier values.
Update the module's doc comments (applySetup "none of them writes anything" etc.) to match.

Then run focused checks only: `node --check tools/workflow/claude-settings.mjs`; `node --test --test-name-pattern "X1|A10|telemetry|settings" tools/workflow/collector.test.mjs`. W-tests is the full check runner afterwards; don't run the whole suite repeatedly.

Return (compact): diff summary, focused results (counts + the X1 tests), sha256 of claude-settings.mjs, any test concerns.
