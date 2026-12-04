D035 result — W-impl-A (a9828225c609fca36). Saved from the task notification text. Runtime 33093 ms, 4 tool uses, subagent_tokens 217584 (as reported).

Both fixes are in `tools\workflow\claude-settings.mjs`, and the focused run passes 32/32. Nothing else changed.

**Diff summary:**
- **O1 (`planRevert`):** when a revert leaves a drifted key in the record, that entry now keeps only `{ before, written }` and drops `previous`. So status no longer shows a pending-update warning that can't be cleared after a drifted revert. Entries without drift are unchanged.
- **O3 (`writeRecord`):** if renaming the temporary record file fails, the temporary file is deleted and the error is rethrown. This is the same pattern `replaceIfUnchanged` uses.

**Checks:**
- `node --check tools/workflow/claude-settings.mjs`: OK.
- `node --test --test-name-pattern "X1|A10|A6|telemetry|settings" tools/workflow/collector.test.mjs`: 32 tests, 32 pass, 0 fail. That includes six X1 tests, three of them new from W-tests (pending-record status, an interruption after the settings replacement, and revert while the record is not finalized).
- I saw no test named for O1 or O3 in this run. W-tests may still be adding them.

**sha256:** `72e8f26b8ad1b49d9bb0e1a3277b448168e551af887ea5588ac55208feb12024`
