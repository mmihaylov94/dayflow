D033 — W-reviewer (RESUME; READ ONLY). Independent review of the X1 repair (repair round 2).

Read: docs/tasks/2026-12-04-background-token-collector/reviews/006-external-settings-update.md (finding), agents/029-implementer-a-result.md (design), agents/030-implementer-a-result.md (implementation report), agents/028-test-writer-result.md (regression). Delta vs reviewed head 6111ccd: .dayflow/review/x1-delta-d030.patch (claude-settings.mjs + collector.test.mjs). Production file frozen at sha256 597d4523…63af. W-tests is concurrently adding tests for RECORD_NOT_FINALIZED/record_pending and then running the full suite + validator; you'll receive those results and the test delta before your gate closes.

Check at least:
- The fix covers a failed AND an interrupted settings replacement (before and after the settings rename), retry and revert; unrelated settings preserved; no foreign values ever stored in `previous`.
- Successful update/no-op behavior and record shape unchanged; backward compatibility with schema-1 records without `previous`.
- Interactions: drifted revert keeps `previous` (does status then misreport "pending"?); `before: 'same'` keys; repeated failures to different ports; RECORD_NOT_FINALIZED surfaced by the CLI (tools/workflow/collector.mjs telemetry setup ~L960–1010, uninstall path) without a misleading message.
- Whether the regression tests genuinely reproduce the reported bug (they failed on the pre-fix code per D028) and whether the EPERM injection (fs.renameSync + syncBuiltinESMExports) is sound on Linux CI too.
- Smallest-fix scope; no unrelated changes.

Return: verdict (approve / approve with fixes / changes required), prioritized findings with file:line evidence, must-fix vs optional. Write nothing.
