D036 — W-tests (RESUME). Tests for accepted optional findings (reviews/007-x1-repair-review.md; decisions.md 11:01Z). Ownership: tools/workflow/collector.test.mjs only. W-impl-A is concurrently changing claude-settings.mjs (contract below); write against the contract, do NOT run the suite until I tell you the product change has landed (you'll get a follow-up).
Contract:
- O1: after a failed update (pending record) followed by the user editing one setup key to a foreign value and `applyRevert`, the drifted key is kept and reported; the remaining record entry has no `previous`; telemetryStatus then reports record_pending=false (no pending warning).
- O3: when a record write's rename fails (e.g. the RECORD_NOT_FINALIZED scenario), no `.tmp` file is left next to the record; extend the existing interruption test or add one.
- O4: repeated failures to different ports: 51234 ok → 51235 fails (EPERM on settings) → 51236 fails (EPERM on settings) → retry 51236 succeeds; and a separate path where after two failures revert removes the 51234 values with no drift; unrelated settings preserved.
Return when written (no runs): test names + lines.
