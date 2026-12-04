D032 — W-tests (RESUME). X1 fix landed (D030, W-impl-A; result docs/tasks/2026-12-04-background-token-collector/agents/030-implementer-a-result.md). Production file is frozen: tools/workflow/claude-settings.mjs sha256 597d4523…63af. Delta vs 6111ccd: .dayflow/review/x1-delta-d030.patch.

Ownership (write): tools/workflow/collector.test.mjs only.

1. Add the missing coverage (behavior-focused, temporary sandbox only):
   a. Interruption AFTER the settings rename (clean-record write fails, e.g. inject EPERM on the record rename that follows the settings rename): applySetup throws code RECORD_NOT_FINALIZED, message does not contain "nothing was changed"; settings hold the new values; telemetryStatus reports record_pending=true and the pending warning; rerun of setup finalizes (record_pending false, status configured) and a further rerun writes nothing (record + settings bytes unchanged); revert then restores original() with no drift.
   b. Status after the EPERM-on-settings failure (D028 scenario) reports record_pending=true; after the successful retry it is false.
   c. A pre-fix record without `previous` still behaves as before (covered by existing tests? if yes, cite them instead of adding).
2. Then, on stable content (no further edits), be the single check runner:
   - `node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs` (same set as CI)
   - `node tools/workflow/validate.mjs`
   Record sha256 of claude-settings.mjs and collector.test.mjs before and after the run (must be identical). Do not run the opt-in real lifecycle/Claude tests (X1 touches no scheduler/process code); state that.
3. Safety: no port 4319/4320, no real settings/data dir, no scheduled tasks.

Return (compact): new tests (names, lines), exact counts per command, validator result, hashes before/after, product defects (if any) reported separately, not fixed.
