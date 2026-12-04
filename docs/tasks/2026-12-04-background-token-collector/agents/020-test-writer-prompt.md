Assignment: D020, dayflow-test-writer, logical worker W-tests, RESUME (fifth assignment), phase Verify repaired snapshot 2 (group G9, parallel with D021 W-reviewer READ ONLY)
Goal and done condition: Be the single check runner for snapshot 2 and produce delivery-grade evidence. Done when every check below has an outcome on stable content with fingerprints recorded.
State: FROZEN 2026-12-04T07:56:46Z. Base 1a5ed50; fingerprint 87dc51083c8b8c79e3c7b64614df689ae7d4cc657d181ebd5633d8c67e3d00e2 (node tools/workflow/fingerprint.mjs). Full diff .dayflow/review/collector-g9-diff.patch; repair delta vs G7 .dayflow/review/collector-g8-repair-delta.patch. Implementers idle; no product writes allowed.
Delta since your last assignment: D014/D015 implemented the repair contract (results agents/014-implementer-a-result.md, agents/015-implementer-b-result.md; relays 018/019 you already received). Your D016 tests were written without reading the live source.
Rules for this wave:
- First run the simulated suites. If a failure is a TEST bug (your expectation vs the contract/relays), you may fix it in your two test files only; if it is a PRODUCT defect (product contradicts the 014/015 contract or relays), do NOT work around it — report file:line, contract item and evidence, and continue the other checks.
- Once your test files are final, record the new fingerprint and run the FULL set below on that content without further edits; report fingerprints before and after the final run. Earlier partial runs are diagnostic only.
Checks (final run):
1. node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs tools/workflow/collector-lifecycle.test.mjs (simulated).
2. node tools/workflow/validate.mjs.
3. REAL: DAYFLOW_REAL_LIFECYCLE=1 DAYFLOW_REAL_LIFECYCLE_SLOW=1 lifecycle from the repository content itself (no patched copy). Report A2(a)-(e), A3, A5, A6, A17 sub-results.
4. REAL: DAYFLOW_REAL_CLAUDE=1 real Claude check.
5. Run the new Windows-only lock I/O-error test explicitly and report it is not skipped.
Safety: unchanged — temp homes, guard on, DayflowTest-* tasks only (bounded, cleaned up), never real %LOCALAPPDATA%\Dayflow, real ~/.claude/settings.json, ports 4319/4320; read-only GETs on 4319 only. Your R8 test that passes real default paths: keep it only if it asserts refusal before any read and that real locations are unchanged. Post-run cleanup report: Dayflow tasks, %LOCALAPPDATA%\Dayflow, settings hash prefix (baseline 38690bb2114bd92e), leftover processes/temp dirs, legacy store has no event whose session_id starts with dayflow-test-.
Ownership: tools/workflow/collector.test.mjs, collector-lifecycle.test.mjs (test-bug fixes only).
Return: table (check, real/simulated, UTC, outcome with counts), fingerprints, test-bug fixes made (file, test, reason), product defects (file:line, contract item, evidence), skips with reasons, cleanup report.
