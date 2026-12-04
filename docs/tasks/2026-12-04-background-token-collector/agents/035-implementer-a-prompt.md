D035 — W-impl-A (RESUME). Two optional review findings accepted (reviews/007-x1-repair-review.md; decisions.md 11:01Z). Ownership: tools/workflow/claude-settings.mjs only.
- O1: in planRevert, a drifted entry kept in the next record must not keep `previous` (keep `{ before, written }` only), so status does not show an un-clearable pending warning after a drifted revert.
- O3: writeRecord must remove its temporary file if the rename fails (same unlink-on-error pattern as replaceIfUnchanged), then rethrow.
No other changes. W-tests is writing tests for both concurrently (do not edit tests). Run only `node --check` and `node --test --test-name-pattern "X1|A10|A6|telemetry|settings" tools/workflow/collector.test.mjs` once you are done; failures in brand-new tests may just mean W-tests is mid-edit — report them, don't chase them.
Return: diff summary, focused results, sha256.
