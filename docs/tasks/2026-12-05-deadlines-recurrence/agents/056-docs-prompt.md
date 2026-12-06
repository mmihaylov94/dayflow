Assignment: D056, dayflow-docs-updater, W-docs, resume, APPLY (prompt 003)
Apply your D054 draft (agents/054-docs-result.md) to README.md, docs/DECISIONS.md, docs/DESIGN.md, docs/V1_SPEC.md, docs/ARCHITECTURE.md and docs/IMPLEMENTATION_PLAN.md, with these changes:

1. Confirmed facts: "636 host tests across 41 suites, 0 failures, 0 skipped; lint 0 errors with the two expected warnings" is correct for the prompt 003 snapshot (agents/052-test-writer-result.md). Keep it, and keep "the prompt 003 snapshot".
2. IMPLEMENTATION_PLAN, the prompt 003 bullet: replace "Manual emulator acceptance on API 32: PENDING: evidence/019." with:
   "Manual acceptance on API 32 (emulator, 2026-12-06), using the real system locale, passed for both pickers (task audit `evidence/p003/019`). In en-US the calendar starts on Monday, Dec 11 shows as 12/11/2026, and it saves and reopens with Dec 11 selected. In en-GB the same holds with 11/12/2026. The system locale was restored to en-US afterwards."
   Use a relative link to `tasks/2026-12-05-deadlines-recurrence/evidence/p003/019-api32-manual-acceptance.md` the same way the neighbouring bullets link task evidence.
3. Date the device runs 2026-12-06 wherever your draft left the date out.
4. Everything else is exactly as drafted. Do not change other docs or any code.

Return: the list of files changed, plus any place where an old string did not match.
